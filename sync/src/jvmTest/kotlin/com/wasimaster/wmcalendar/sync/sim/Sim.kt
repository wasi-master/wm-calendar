package com.wasimaster.wmcalendar.sync.sim

import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.data.SyncRun
import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.EditScope
import com.wasimaster.wmcalendar.engine.Expansion
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmcalendar.engine.ics.IcsSeries
import com.wasimaster.wmcalendar.sync.JdbcSql
import com.wasimaster.wmsuite.calendar.RRuleCodec
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import com.wasimaster.wmsuite.time.atTime
import com.wasimaster.wmsuite.time.now
import com.wasimaster.wmsuite.time.plusDays
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import java.util.Random
import kotlin.time.Clock
import kotlin.time.Instant

/** One series as it shows: the calendar it is in (by index) and each day's title and reminders. */
data class Shown(val cal: Int, val days: Map<LocalDate, String>)

/** What every calendar of one side shows, by series name, and the names seen more than once. */
data class View(val series: Map<String, Shown>, val dups: List<String>)

/** A server held in memory that a simulation drives. */
interface SimServer {
    /** Chance that a request meets a fault. */
    var faults: Double
    /** Changes the server took (writes that reached it). */
    var writes: Int
    /** One random change made on the server, as another device would. */
    fun change(rnd: Random, n: Int)
    fun view(): View
}

/**
 * Multi-round simulation of one two-way account: random edits here and on the server, rounds
 * with faults, then a quiet round after which both sides must agree. Edits made on one side
 * only must survive; where both sides changed a series, what shows must come from one or the
 * other, day by day; nothing may show twice; and a quiet round after a good one writes nothing.
 */
object Sim {
    val zone: TimeZone = TimeZone.of("Asia/Dhaka")
    val today: LocalDate = LocalDate.now(zone)
    val window = DayRange(today, today.plusDays(150))
    val now: Instant = Clock.System.now()
    private val nowhere = Collection(id = 1, accountId = 0, source = SourceKind.LOCAL, name = "x", color = 0)

    fun store() = CalendarStore(JdbcSql(), clock = { now }, io = Dispatchers.Unconfined, today = { today })

    fun base(title: String) = title.substringBefore(' ')

    /** A day for a new event: the series it starts stay inside [window]. */
    fun day(rnd: Random): LocalDate = today.plusDays(3L + rnd.nextInt(60))

    /** Adds [series] in calendar [cal] to [out]; a name seen again goes in [dups]. */
    fun show(series: List<IcsSeries>, cal: Int, out: MutableMap<String, Shown>, dups: MutableList<String>) {
        for (s in series) {
            val name = base(s.master.title)
            val days = LinkedHashMap<LocalDate, String>()
            for (i in Expansion.occurrences(s.master.copy(id = 1), s.overrides, window, zone, nowhere)) {
                val item = if (i.itemId == 1L) s.master else s.overrides.firstOrNull { it.id == i.itemId } ?: s.master
                val text = i.title + "|" + item.alarms.map { it.minutesBefore }.sorted().joinToString(",")
                if (days.put(i.startDay, text) != null) dups += "$name on ${i.startDay}"
            }
            if (out.put(name, Shown(cal, days)) != null) dups += name
        }
    }

    suspend fun localView(s: CalendarStore, colls: List<Long>): View {
        val out = LinkedHashMap<String, Shown>()
        val dups = ArrayList<String>()
        colls.forEachIndexed { i, c ->
            // Overrides keep their ids so each day's reminders are read from the right item.
            show(s.exportSeries(listOf(c)).map { IcsSeries(it.master, it.overrides.mapIndexed { k, o -> o.copy(id = 100L + k) }) }, i, out, dups)
        }
        return View(out, dups)
    }

    /** Overrides numbered so [show] can tell them apart. */
    fun numbered(s: IcsSeries) = IcsSeries(s.master, s.overrides.mapIndexed { k, o -> o.copy(id = 100L + k) })

    fun event(cid: Long, uid: String, title: String, day: LocalDate, weekly: Boolean) = Item(
        collectionId = cid, uid = uid, title = title,
        start = TimeSpec.Zoned(day.atTime(9, 0), zone), end = TimeSpec.Zoned(day.atTime(10, 0), zone),
        rules = if (weekly) listOf(RRuleCodec.parse("FREQ=WEEKLY;COUNT=5")) else emptyList(),
    )

    /** One random change made here, the way the app's screens make it. */
    suspend fun localChange(s: CalendarStore, colls: List<Long>, rnd: Random, n: Int) {
        val all = s.exportSeries(colls)
        val pick = all.takeIf { it.isNotEmpty() }?.let { it[rnd.nextInt(it.size)] }
        val recurring = all.filter { it.master.isRecurring }.takeIf { it.isNotEmpty() }?.let { it[rnd.nextInt(it.size)] }
        when (rnd.nextInt(10)) {
            0, 1 -> s.create(event(colls[rnd.nextInt(colls.size)], "L$n@wm", "L$n", day(rnd), false), "you")
            2 -> s.create(event(colls[rnd.nextInt(colls.size)], "L$n@wm", "L$n", day(rnd), true), "you")
            3, 4 -> pick?.master?.let { m -> s.edit(m.id, m.start.local, m.copy(title = base(m.title) + " v$n"), EditScope.ALL, "you") }
            5 -> pick?.master?.let { m -> s.delete(m.id, m.start.local, EditScope.ALL, "you") }
            6, 7 -> recurring?.let { (m, overrides) ->
                val occ = occurrences(s, m, overrides).takeIf { it.isNotEmpty() }?.let { it[rnd.nextInt(it.size)] } ?: return
                // As the editor builds it: the changed occurrence if there is one, else the series' own fields at that time.
                val o = overrides.firstOrNull { Expansion.wallInSeries(m, it.recurrenceId!!) == occ }
                val item = (o ?: m.copy(start = m.start.withLocal(occ), end = m.start.withLocal(occ).plus(m.duration))).copy(rules = m.rules, rdates = m.rdates, exdates = m.exdates)
                s.edit(m.id, occ, item.copy(title = base(m.title) + " o$n"), EditScope.THIS, "you")
            }
            8 -> recurring?.let { (m, overrides) ->
                val occ = occurrences(s, m, overrides).takeIf { it.isNotEmpty() }?.let { it[rnd.nextInt(it.size)] } ?: return
                s.delete(m.id, occ, EditScope.THIS, "you")
            }
            9 -> if (colls.size > 1) pick?.master?.let { m -> s.move(m.id, colls.first { it != m.collectionId }, "you") }
        }
    }

    private suspend fun occurrences(s: CalendarStore, m: Item, overrides: List<Item>) =
        Expansion.occurrences(m, overrides, window, zone, s.collection(m.collectionId)!!).map { it.key.occurrence }

    /** Fails unless [obs] is what [agreed], [local] and [remote] allow; see [Sim]. */
    private fun check(what: String, agreed: Shown?, local: Shown?, remote: Shown?, obs: Shown?, wholeOnly: Boolean) {
        fun msg() = "$what\n agreed=$agreed\n local=$local\n remote=$remote\n now=$obs"
        when {
            local == agreed && remote == agreed -> assertEquals(msg(), agreed, obs)
            remote == agreed -> assertEquals(msg(), local, obs)
            local == agreed -> assertEquals(msg(), remote, obs)
            local == remote -> assertEquals(msg(), local, obs)
            obs == local || obs == remote -> {}
            // Moved on one side, changed on the other: both kept.
            obs != null && local != null && remote != null && (obs == local.copy(cal = remote.cal) || obs == remote.copy(cal = local.cal)) -> {}
            // Both changed it: day by day, what shows came from one side or the other.
            wholeOnly || obs == null || local == null || remote == null -> fail(msg())
            else -> {
                assertTrue(msg(), obs.cal == local.cal || obs.cal == remote.cal)
                for (d in obs.days.keys + local.days.keys + remote.days.keys) assertTrue(msg() + "\n day $d", obs.days[d] == local.days[d] || obs.days[d] == remote.days[d])
            }
        }
    }

    /**
     * Runs [cycles] of: edits on both sides, up to two rounds with faults, one quiet round
     * (checked), and another quiet round that must write nothing and change nothing.
     * [wholeOnly]: the server keeps a series as one thing, so a conflict goes one way whole.
     */
    suspend fun run(seed: Long, cycles: Int, s: CalendarStore, colls: List<Long>, server: SimServer, wholeOnly: Boolean, sync: suspend () -> SyncRun) {
        val rnd = Random(seed)
        var n = 0
        server.faults = 0.0
        sync().let { assertTrue("seed $seed first sync: ${it.message}", it.ok) }
        var agreed = localView(s, colls).series
        for (cycle in 1..cycles) {
            val where = "seed $seed cycle $cycle"
            repeat(rnd.nextInt(4)) { localChange(s, colls, rnd, ++n) }
            repeat(rnd.nextInt(4)) { server.change(rnd, ++n) }
            val local = localView(s, colls).series
            val remote = server.view().series
            repeat(rnd.nextInt(3)) {
                server.faults = 0.2
                sync()
            }
            server.faults = 0.0
            val run = sync()
            assertTrue("$where: quiet round failed: ${run.message}", run.ok)
            val mine = localView(s, colls)
            val theirs = server.view()
            assertEquals("$where: shown twice here", emptyList<String>(), mine.dups)
            assertEquals("$where: shown twice on the server", emptyList<String>(), theirs.dups)
            for (k in (mine.series.keys + theirs.series.keys).sorted()) assertEquals("$where: $k differs", theirs.series[k], mine.series[k])
            for (k in (agreed.keys + local.keys + remote.keys + mine.series.keys).sorted()) check("$where: $k", agreed[k], local[k], remote[k], mine.series[k], wholeOnly)
            server.writes = 0
            val again = sync()
            assertTrue("$where: second quiet round failed: ${again.message}", again.ok)
            assertEquals("$where: a quiet round wrote to the server", 0, server.writes)
            assertEquals("$where: a quiet round changed what shows", mine.series, localView(s, colls).series)
            agreed = mine.series
        }
    }
}
