package com.wasimaster.wmcalendar.data

import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.EditScope
import com.wasimaster.wmcalendar.engine.Expansion
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.ItemType
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmcalendar.engine.UndoToken
import com.wasimaster.wmsuite.calendar.RRuleCodec
import com.wasimaster.wmsuite.time.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * Random runs of changes against the store, checked after every step against what the store
 * itself must agree with: the database under it, the expansion of every series without the
 * time index, and the undo journal.
 */
class CalendarStoreFuzzTest {
    private val zones = listOf("UTC", "Asia/Dhaka", "America/New_York", "Pacific/Kiritimati", "Pacific/Pago_Pago", "Asia/Kathmandu", "Australia/Lord_Howe", "Europe/London")
        .map { zoneOf(it) }
    private val words = listOf("alpha", "alps", "beta", "gamma", "delta", "del", "échec", "Über", "日本", "x1", "o'neil", "a-b", "e@f", "50%", "_x_")
    private val rules = listOf("FREQ=DAILY", "FREQ=DAILY;COUNT=3", "FREQ=WEEKLY;BYDAY=MO,TH", "FREQ=MONTHLY;COUNT=4", "FREQ=DAILY;INTERVAL=2;COUNT=20", "FREQ=YEARLY")
    private val day = LocalDate.of(2026, 11, 23)

    private fun Random.zone() = zones[nextInt(zones.size)]

    private fun Random.wall(): LocalDateTime = day.minusDays(20).plusDays(nextInt(60).toLong()).atTime(nextInt(24), listOf(0, 15, 30, 45)[nextInt(4)])

    private fun Random.times(): Pair<TimeSpec, TimeSpec> {
        val w = wall()
        val start: TimeSpec = when (nextInt(3)) {
            0 -> TimeSpec.AllDay(w.toLocalDate())
            1 -> TimeSpec.Floating(w)
            else -> TimeSpec.Zoned(w, zone())
        }
        val length = when (nextInt(6)) {
            0 -> Duration.ZERO
            1 -> Duration.ofMinutes(1)
            2 -> Duration.ofMinutes(30)
            3 -> Duration.ofHours(nextInt(30).toLong())
            4 -> Duration.ofDays(1 + nextInt(4).toLong())
            else -> Duration.ofMinutes(-nextInt(120).toLong())
        }
        val endWall = start.local.plus(length)
        // Now and then the end is written in another way than the start.
        val end = if (nextInt(8) == 0) when (nextInt(3)) {
            0 -> TimeSpec.AllDay(endWall.toLocalDate())
            1 -> TimeSpec.Floating(endWall)
            else -> TimeSpec.Zoned(endWall, zone())
        } else start.withLocal(endWall)
        return start to end
    }

    private fun <T> List<T>.randomOrNull(r: Random): T? = if (isEmpty()) null else this[r.nextInt(size)]

    private fun Random.title() = List(1 + nextInt(3)) { words[nextInt(words.size)] }.joinToString(" ")

    private fun Random.item(cal: Long): Item {
        val (s, e) = times()
        return Item(
            collectionId = cal, uid = "", title = title(), start = s, end = e,
            rules = if (nextInt(3) == 0) listOf(RRuleCodec.parse(rules[nextInt(rules.size)])) else emptyList(),
            type = if (nextInt(10) == 0) ItemType.TASK else ItemType.EVENT,
        )
    }

    private class Env(val sql: JdbcSql, val store: CalendarStore)

    private fun env(seed: Long): Env {
        val sql = JdbcSql()
        val s = CalendarStore(sql, clock = { Instant.parse("2026-11-23T03:00:00Z").plusMillis(seed) }, io = Dispatchers.Unconfined, today = { day })
        s.foldDuplicates = false
        s.ensureStarterCalendar("On this phone", "Personal", 1)
        return Env(sql, s)
    }

    /** Every item, as the database holds it, by id. */
    private fun Env.rows(): Map<Long, Item> = sql.query("SELECT id, json FROM item WHERE deleted = 0") { it.long(0) to ItemCodec.decode(it.string(1)!!) }.toMap()

    /** The occurrences [range] shows, worked out from every series directly, not through the index. */
    private fun Env.expected(range: DayRange, zone: TimeZone): Set<Triple<Long, LocalDateTime, Instant>> {
        val shown = store.collections.value.filter { it.visible && it.route == com.wasimaster.wmcalendar.engine.Route.ACTIVE }.associateBy { it.id }
        val rows = rows()
        val out = HashSet<Triple<Long, LocalDateTime, Instant>>()
        for (m in rows.values.filter { it.masterId == null }) {
            val coll = shown[m.collectionId] ?: continue
            val overrides = if (m.isRecurring) rows.values.filter { it.masterId == m.id } else emptyList()
            Expansion.occurrences(m, overrides, range, zone, coll).forEach { out += Triple(it.masterId, it.key.occurrence, it.start) }
        }
        return out
    }

    private fun Env.check(r: Random, step: Int) {
        // What is cached is what is stored.
        val rows = rows()
        for ((id, item) in rows) assertEquals("step $step item $id", item, store.itemNow(id))
        // The time index finds everything the expansion finds.
        repeat(3) {
            val first = day.minusDays(30).plusDays(r.nextInt(80).toLong())
            val range = DayRange(first, first.plusDays(r.nextInt(15).toLong()))
            val zone = r.zone()
            val got = store.queryInstances(range, zone, policy = null).map { Triple(it.masterId, it.key.occurrence, it.start) }.toSet()
            val want = expected(range, zone)
            val detail = (want - got).map { it.first }.toSet().joinToString("\n") { m ->
                "${rows[m]} index=" + sql.query("SELECT item_id, timed, t0, t1 FROM instance WHERE master_id = ?", m) { "${it.long(0)}/${it.long(1)}/${java.time.Instant.ofEpochMilli(it.long(2))}..${java.time.Instant.ofEpochMilli(it.long(3))}" }
            }
            assertEquals("step $step range $range in $zone\n$detail\n", want, got)
        }
        // Search finds what it should and nothing deleted.
        val w = words[r.nextInt(words.size)]
        val hits = store.runSearch(w, zoneOf("UTC")).map { it.masterId }.toSet()
        assertTrue("step $step search $w found deleted $hits", hits.all { it in rows })
        // Every series with a word starting with a plain one is found.
        val plain = listOf("alpha", "alps", "alp", "beta", "del", "delta", "x1", "gam")
        val q = plain[r.nextInt(plain.size)]
        val active = store.collections.value.filter { it.route == com.wasimaster.wmcalendar.engine.Route.ACTIVE }.map { it.id }.toSet()
        val want = rows.values.filter { it.collectionId in active && it.title.lowercase().split(Regex("[^a-z0-9]+")).any { t -> t.startsWith(q) } }
            .map { it.masterId ?: it.id }.filter { rows[it]?.collectionId in active }.toSet()
        val found = store.runSearch(q, zoneOf("UTC")).map { it.masterId }.toSet()
        val missing = (want - found).map { id -> rows[id]!!.let { m -> "${m.id} ${m.title} ${m.start} ${m.end} ${m.rules} ${m.exdates}" } }
        assertEquals("step $step search $q", emptyList<String>(), missing)
    }

    private fun run(seed: Long, steps: Int) = runTest {
        val r = Random(seed)
        val e = env(seed)
        val s = e.store
        val acc = s.localAccount("On this phone")
        val second = s.saveCollection(Collection(accountId = acc, source = SourceKind.LOCAL, name = "Work", color = 2))
        // Before each undoable step, the database as it stood, to compare once the step is undone.
        val undo = ArrayList<Pair<UndoToken, Map<Long, Item>>>()
        fun snapshot() = e.rows().mapValues { it.value.copy(modified = null) }
        fun masters() = e.rows().values.filter { it.masterId == null }
        for (step in 0 until steps) {
            val cals = s.collections.value.map { it.id }
            val before = snapshot()
            val pick = masters().takeIf { it.isNotEmpty() }?.let { it[r.nextInt(it.size)] }
            val token: UndoToken? = when (if (pick == null) 0 else r.nextInt(12)) {
                0, 1 -> s.create(r.item(cals[r.nextInt(cals.size)])).second
                2 -> {
                    val (st, en) = r.times()
                    s.put(pick!!.copy(title = r.title(), start = st, end = en), "Change")
                }
                3 -> s.deleteAll(listOf(pick!!.id), "Delete")
                4 -> {
                    val occ = s.queryInstances(DayRange(day.minusDays(30), day.plusDays(40)), zoneOf("UTC"), policy = null).filter { it.masterId == pick!!.id }
                    if (occ.isEmpty()) null else {
                        val o = occ[r.nextInt(occ.size)]
                        val shift = Duration.ofMinutes(r.nextInt(3000).toLong() - 1500)
                        val st = pick!!.start.withLocal(o.key.occurrence.plus(shift))
                        s.edit(pick.id, o.key.occurrence, pick.copy(title = r.title(), start = st, end = st.plus(pick.duration)), EditScope.entries[r.nextInt(3)])
                    }
                }
                5 -> s.move(pick!!.id, cals[r.nextInt(cals.size)])
                6 -> undo.removeLastOrNull()?.let { (t, was) ->
                    s.undo(t)
                    assertEquals("step $step undo", was, snapshot())
                    null
                }
                7 -> {
                    s.setVisible(second, r.nextBoolean()); null
                }
                8 -> s.duplicate(pick!!.id).second
                9 -> {
                    val occ = s.queryInstances(DayRange(day.minusDays(30), day.plusDays(40)), zoneOf("UTC"), policy = null)
                    if (occ.isEmpty()) null else s.shiftAll(List(1 + r.nextInt(3)) { occ[r.nextInt(occ.size)] }.map { it.masterId to it.key.occurrence }, Duration.ofMinutes(r.nextInt(600).toLong() - 300), "Shift")
                }
                10 -> s.collections.value.filter { it.id != cals.first() }.randomOrNull(r)?.let { s.deleteCollection(it.id) }
                else -> {
                    // A subscription refresh: not undoable, so what came before cannot be undone to a snapshot either.
                    val feed = s.collections.value.firstOrNull { it.name == "Feed" }?.id
                        ?: s.saveCollection(Collection(accountId = acc, source = SourceKind.ICS_URL, name = "Feed", color = 3))
                    val series = List(r.nextInt(5)) { com.wasimaster.wmcalendar.engine.ics.IcsSeries(r.item(0).copy(uid = "feed${r.nextInt(6)}")) }
                    s.replaceContents(feed, series, "Refresh")
                    val again = s.replaceContents(feed, series, "Refresh")
                    assertEquals("step $step refresh settles", 0, again.added + again.updated + again.removed)
                    undo.clear()
                    null
                }
            }
            if (token != null) undo += token to before
            e.check(r, step)
        }
        // Everything undone, newest first, leaves the store as it began.
        while (undo.isNotEmpty()) {
            val (t, was) = undo.removeLast()
            s.undo(t)
            assertEquals(was, snapshot())
        }
        e.check(r, steps)
    }

    @Test fun seed1() = run(1, 120)
    @Test fun seed2() = run(2, 120)
    @Test fun seed3() = run(3, 120)
    @Test fun seed4() = run(4, 120)
    @Test fun seed5() = run(5, 120)
    @Test fun seed6() = run(6, 250)
    @Test fun seed7() = run(7, 250)
    @Test fun seed8() = run(8, 250)
}
