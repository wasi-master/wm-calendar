package com.wasimaster.wmcalendar.data

import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.EditScope
import com.wasimaster.wmcalendar.engine.Expansion
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.ItemType
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmcalendar.engine.ics.IcsCodec
import com.wasimaster.wmcalendar.engine.ics.IcsSeries
import com.wasimaster.wmcalendar.engine.ics.ImportMode
import com.wasimaster.wmsuite.calendar.RRuleCodec
import com.wasimaster.wmsuite.time.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Instant

/** A big, realistic calendar for timing the store's hot paths. */
object BigCalendar {
    val zone: TimeZone = zoneOf("America/New_York")
    val today: LocalDate = LocalDate.of(2026, 11, 23)
    private val zones = listOf(zone, zoneOf("Asia/Dhaka"), zoneOf("Europe/London"))
    private val words = listOf("Standup", "Lunch", "Dentist", "Review", "Gym", "Call", "Planning", "Retro", "Dinner", "Flight", "Yoga", "Class", "Meeting", "Sync", "Party")

    fun series(oneOffs: Int, recurring: Int, tasks: Int, seed: Int = 7): List<IcsSeries> {
        val r = Random(seed)
        val out = ArrayList<IcsSeries>()
        fun title() = words[r.nextInt(words.size)] + " " + words[r.nextInt(words.size)] + " " + r.nextInt(1000)
        for (n in 0 until oneOffs) {
            val day = LocalDate.of(2021, 1, 1).plusDays(r.nextLong(3650))
            val z = zones[r.nextInt(zones.size)]
            val start: TimeSpec = if (r.nextInt(8) == 0) TimeSpec.AllDay(day) else TimeSpec.Zoned(day.atTime(7 + r.nextInt(12), 15 * r.nextInt(4)), z)
            val end = if (start.isAllDay) start.plus(Duration.ofDays(1L + r.nextInt(2))) else start.plus(Duration.ofMinutes(30L + 15 * r.nextInt(8)))
            out += IcsSeries(Item(collectionId = 0, uid = "one-$n@big", title = title(), location = "Room ${r.nextInt(40)}", start = start, end = end))
        }
        val freqs = listOf("FREQ=DAILY", "FREQ=DAILY;BYDAY=MO,TU,WE,TH,FR", "FREQ=WEEKLY", "FREQ=WEEKLY;BYDAY=MO,WE", "FREQ=WEEKLY;INTERVAL=2",
            "FREQ=MONTHLY", "FREQ=MONTHLY;BYDAY=2TU", "FREQ=YEARLY", "FREQ=DAILY;COUNT=400", "FREQ=WEEKLY;UNTIL=20280101T000000Z")
        for (n in 0 until recurring) {
            // Some started thirty years ago.
            val day = if (n % 20 == 0) LocalDate.of(1996, 3, 4).plusDays(r.nextLong(300)) else LocalDate.of(2016, 1, 1).plusDays(r.nextLong(3650))
            val z = zones[r.nextInt(zones.size)]
            val start = TimeSpec.Zoned(day.atTime(8 + r.nextInt(10), 0), z)
            val rule = RRuleCodec.parse(freqs[n % freqs.size])
            val master0 = Item(collectionId = 0, uid = "rec-$n@big", title = title(), start = start, end = start.plus(Duration.ofMinutes(45)), rules = listOf(rule))
            val set = com.wasimaster.wmcalendar.engine.Expansion.recurrenceSet(master0).occurrences().take(400).toList()
            val ex = List(5) { set[r.nextInt(set.size)] }.distinct().map { start.withLocal(it) }
            val rd = List(2) { start.withLocal(day.plusDays(3L + r.nextInt(900)).atTime(20, 0)) }
            val master = master0.copy(exdates = ex, rdates = rd)
            val overrides = if (n % 40 == 0) set.filter { it !in ex.map { e -> e.local } }.take(60).map { t ->
                val s = start.withLocal(t)
                master.copy(rules = emptyList(), exdates = emptyList(), rdates = emptyList(), recurrenceId = s, start = s.plus(Duration.ofHours(1)), end = s.plus(Duration.ofMinutes(105)), title = master.title + " (moved)")
            } else emptyList()
            out += IcsSeries(master, overrides)
        }
        for (n in 0 until tasks) {
            val day = today.minusDays(400).plusDays(r.nextLong(800))
            out += IcsSeries(Item(collectionId = 0, uid = "task-$n@big", type = ItemType.TASK, title = "Do " + title(), start = TimeSpec.AllDay(day), due = TimeSpec.AllDay(day), busy = false))
        }
        return out
    }

    fun store(sql: Sql = JdbcSql(), clock: () -> Instant = { Instant.parse("2026-11-23T15:00:00Z") }): CalendarStore =
        CalendarStore(sql, clock = clock, io = Dispatchers.Unconfined, today = { today })

    /** [series] spread over six calendars of one store. */
    fun fill(s: CalendarStore, series: List<IcsSeries>): List<Long> = runBlocking {
        val acct = s.localAccount("Phone")
        val cals = (0 until 6).map { s.saveCollection(Collection(accountId = acct, source = SourceKind.LOCAL, name = "Cal $it", color = 0xFF000000.toInt() + it)) }
        series.withIndex().groupBy { it.index % cals.size }.forEach { (k, list) -> s.import(cals[k], list.map { it.value }, ImportMode.SKIP_EXISTING, "Fill") }
        cals
    }
}


/**
 * A calendar that freezes on a big calendar is broken: 20,000 events over ten years, 2,000
 * series (some thirty years old, some with sixty changed occurrences), 2,000 tasks, read
 * through the paths the views take. Time bounds are generous; what they catch is work that
 * grows with the square of the calendar, or a read of a whole table.
 */
class ScaleTest {
    private fun ms(t0: Long) = (System.nanoTime() - t0) / 1_000_000

    companion object {
        /** The big calendar, made once for the class: the file it came from, and the store. */
        private val file by lazy { IcsCodec.encode(BigCalendar.series(20_000, 2_000, 2_000), now = Instant.EPOCH) }
        private var importMs = 0L
        private val big by lazy {
            val s = BigCalendar.store()
            val t = System.nanoTime()
            BigCalendar.fill(s, IcsCodec.decode(file).series)
            importMs = (System.nanoTime() - t) / 1_000_000
            s
        }
    }

    @Test fun aFiveMegabyteFileImportsWithoutGoingQuadratic() {
        assertTrue(file.length > 5_000_000)
        big
        // Each series looked its UID up with a read of every item: about a quarter of an hour for this file.
        assertTrue("$importMs ms", importMs < 90_000)
        val t = System.nanoTime()
        runBlocking { big.import(big.collections.value.last().id, IcsCodec.decode(file).series.take(3000), ImportMode.SKIP_EXISTING, "Again") }
        assertTrue(ms(t) < 30_000)
    }

    @Test fun viewsOfABigCalendarStayQuick() {
        val z = BigCalendar.zone
        val d = BigCalendar.today
        big.queryInstances(DayRange(d.minusDays(7), d.plusDays(42)), z)
        val t = System.nanoTime()
        for (k in 0 until 10) {
            val day = d.plusDays(k.toLong())
            big.queryInstances(DayRange.of(day), z)
            big.queryInstances(DayRange(day, day.plusDays(6)), z)
            val month = DayRange(day.minusDays(6), day.plusDays(35))
            big.digestsOf(month, big.queryInstances(month, z), z)
        }
        big.runSearch("meeting", z)
        com.wasimaster.wmcalendar.engine.Availability.free({ day -> big.queryInstances(DayRange.of(day), z) }, d, 14, 9 * 60, 17 * 60, Duration.ofMinutes(30), d.atTime(8, 0), z)
        big.tasks()
        // About a second when written; each view read the index from its first row and each series' changes one by one.
        assertTrue("${ms(t)} ms", ms(t) < 30_000)
    }

    @Test fun farYearsAreReadWithoutWideningTheIndex() {
        val z = BigCalendar.zone
        val before = big.meta("horizon_start") to big.meta("horizon_end")
        val t = System.nanoTime()
        for (r in listOf(DayRange(LocalDate.of(9999, 12, 1), LocalDate.of(9999, 12, 31)), DayRange(LocalDate.of(1, 1, 1), LocalDate.of(1, 1, 31)),
            DayRange(LocalDate.of(1999, 3, 1), LocalDate.of(1999, 4, 10)), DayRange(LocalDate.of(2045, 6, 1), LocalDate.of(2045, 7, 10)))) {
            val list = big.queryInstances(r, z)
            // The series begun thirty years ago are there.
            if (r.first.year == 1999) assertTrue(list.isNotEmpty())
        }
        // Widening to 9999 indexed every series for eight thousand years: minutes, and millions of rows.
        assertTrue("${ms(t)} ms", ms(t) < 20_000)
        assertEquals(before, big.meta("horizon_start") to big.meta("horizon_end"))
    }

    @Test fun hotPathsNeverReadAWholeTable() = runBlocking {
        val sql = ExplainingSql()
        val s = BigCalendar.store(sql)
        val cals = BigCalendar.fill(s, BigCalendar.series(300, 60, 40))
        val z = BigCalendar.zone
        val d = BigCalendar.today
        sql.watching = true
        s.queryInstances(DayRange(d, d.plusDays(30)), z)
        s.queryInstances(DayRange(LocalDate.of(1990, 1, 1), LocalDate.of(1990, 2, 1)), z)
        s.runSearch("meeting", z)
        s.tasks()
        s.changesSince(Instant.EPOCH)
        s.changesSince(Instant.EPOCH, afterMark = 3)
        s.moments()
        s.lastUndoable()
        s.history("one-1@big")
        val m = s.queryInstances(DayRange(d, d.plusDays(30)), z).first { it.recurring }
        val (_, tok) = s.create(Item(collectionId = cals[0], uid = "", title = "x", start = TimeSpec.Zoned(d.atTime(10, 0), z)))
        s.edit(m.masterId, m.key.occurrence, s.item(m.masterId)!!.copy(title = "y"), EditScope.THIS)
        s.canUndo(tok)
        s.undo(tok)
        s.import(cals[1], BigCalendar.series(30, 5, 0, seed = 9), ImportMode.SKIP_EXISTING, "Again")
        s.replaceContents(cals[2], BigCalendar.series(30, 5, 0, seed = 9), "Sub")
        s.deleteCollection(cals[3])
        s.instancesBefore(s.moments().last().group, DayRange(d, d.plusDays(6)), z)
        val from = Instant.parse("2026-11-23T00:00:00Z")
        s.ledger.sync(s.ledger.plan(from, from.plus(Duration.ofDays(7)), z, com.wasimaster.wmcalendar.engine.AlertLevel.NOTIFY), from)
        // Newest first with a LIMIT: these stop after the rows they need.
        val stopEarly = listOf("GROUP BY grp ORDER BY grp DESC LIMIT", "ORDER BY id DESC LIMIT 1")
        val scans = sql.scans.filter { (q, _) -> stopEarly.none { it in q } }
        assertTrue(scans.joinToString("\n") { "${it.second} <- ${it.first}" }, scans.isEmpty())
    }

    // ---- right at scale ----

    private fun brute(s: CalendarStore, range: DayRange, zone: TimeZone): List<String> = runBlocking {
        val colls = s.collections.value.associateBy { it.id }
        s.exportSeries(colls.keys).flatMap { x -> Expansion.occurrences(x.master, x.overrides, range, zone, colls[x.master.collectionId]!!) }.map(::key).sorted()
    }

    private fun key(i: Instance) = "${i.key} ${i.itemId} ${i.start} ${i.end} ${i.title}"

    /** A calendar with every kind of awkward row: long and floating events, wide and ended series, ones at the ends of time. */
    private fun awkward(today: () -> LocalDate = { BigCalendar.today }): CalendarStore {
        val s = CalendarStore(JdbcSql(), clock = { Instant.parse("2026-11-23T15:00:00Z") }, io = Dispatchers.Unconfined, today = today)
        s.foldDuplicates = false
        val series = BigCalendar.series(400, 120, 30, seed = 3).toMutableList()
        val z = BigCalendar.zone
        fun one(uid: String, start: TimeSpec, end: TimeSpec, rule: String? = null) =
            IcsSeries(Item(collectionId = 0, uid = uid, title = uid, start = start, end = end, rules = listOfNotNull(rule?.let(RRuleCodec::parse))))
        series += one("trip", TimeSpec.Zoned(LocalDateTime.of(2026, 10, 1, 9, 0), z), TimeSpec.Zoned(LocalDateTime.of(2027, 2, 1, 9, 0), z))
        series += one("sabbatical", TimeSpec.AllDay(LocalDate.of(2026, 6, 1)), TimeSpec.AllDay(LocalDate.of(2027, 6, 1)))
        series += one("floating", TimeSpec.Floating(LocalDateTime.of(2026, 11, 24, 23, 30)), TimeSpec.Floating(LocalDateTime.of(2026, 11, 25, 0, 30)))
        series += one("y9999", TimeSpec.Zoned(LocalDateTime.of(9999, 12, 31, 22, 0), z), TimeSpec.Zoned(LocalDateTime.of(9999, 12, 31, 23, 0), z))
        series += one("y1", TimeSpec.AllDay(LocalDate.of(1, 1, 1)), TimeSpec.AllDay(LocalDate.of(1, 1, 2)))
        series += one("yearly9990", TimeSpec.Zoned(LocalDateTime.of(9990, 12, 31, 8, 0), z), TimeSpec.Zoned(LocalDateTime.of(9990, 12, 31, 9, 0), z), "FREQ=YEARLY")
        series += one("count100k", TimeSpec.Zoned(LocalDateTime.of(1996, 3, 4, 7, 0), z), TimeSpec.Zoned(LocalDateTime.of(1996, 3, 4, 7, 30), z), "FREQ=DAILY;COUNT=100000")
        series += one("ended", TimeSpec.Zoned(LocalDateTime.of(2016, 1, 4, 7, 0), z), TimeSpec.Zoned(LocalDateTime.of(2016, 1, 4, 8, 0), z), "FREQ=DAILY;UNTIL=20250101T000000Z")
        series += one("hourly", TimeSpec.Floating(LocalDateTime.of(2026, 11, 20, 0, 0)), TimeSpec.Floating(LocalDateTime.of(2026, 11, 20, 0, 10)), "FREQ=HOURLY;COUNT=3000")
        BigCalendar.fill(s, series)
        return s
    }

    @Test fun theIndexFindsWhatExpandingEverySeriesFinds() {
        val s = awkward()
        val r = Random(11)
        val z = BigCalendar.zone
        val windows = listOf(DayRange.of(BigCalendar.today), DayRange(LocalDate.of(9999, 12, 25), LocalDate.of(9999, 12, 31)), DayRange.of(LocalDate.of(1, 1, 1)),
            DayRange(LocalDate.of(2269, 12, 10), LocalDate.of(2269, 12, 20)), DayRange(LocalDate.of(1996, 3, 1), LocalDate.of(1996, 3, 10))) +
            List(25) { val d = LocalDate.of(2019, 1, 1).plusDays(r.nextLong(4500)); DayRange(d, d.plusDays(listOf(0L, 6L, 41L)[r.nextInt(3)])) }
        for (w in windows) for (zone in listOf(z, zoneOf("Asia/Dhaka"))) {
            assertEquals("$w $zone", brute(s, w, zone), s.queryInstances(w, zone, policy = null).map(::key).sorted())
        }
        assertTrue(s.queryInstances(DayRange.of(LocalDate.of(9999, 12, 31)), z).map { it.title }.containsAll(listOf("y9999", "yearly9990")))
        assertEquals(listOf("y1"), s.queryInstances(DayRange.of(LocalDate.of(1, 1, 1)), z).map { it.title })
    }

    @Test fun theIndexFollowsTodayAndStaysRight() = runBlocking {
        var today = BigCalendar.today
        val s = awkward { today }
        val z = BigCalendar.zone
        val start = s.meta("horizon_end")
        for (years in listOf(3L, 6L, 25L)) {
            today = BigCalendar.today.plusYears(years)
            val w = DayRange(today.minusDays(3), today.plusDays(30))
            assertEquals("$years", brute(s, w, z), s.queryInstances(w, z, policy = null).map(::key).sorted())
            // Edits after a move are indexed over the new span too.
            val m = s.queryInstances(w, z).first { it.recurring && !it.readOnly }
            s.edit(m.masterId, m.key.occurrence, s.item(m.masterId)!!.copy(title = "moved $years"), EditScope.ALL)
            assertEquals("$years edited", brute(s, w, z), s.queryInstances(w, z, policy = null).map(::key).sorted())
            assertFalse(s.meta("horizon_end") == start)
            assertTrue(LocalDate.parse(s.meta("horizon_end")!!) >= today.plusYears(2))
        }
    }

    @Test fun yearsOfHabitCheckInsKeepATapCheap() {
        val habits = HabitStore(JdbcSql().also { Schema.migrate(it) })
        val start = LocalDate.of(2024, 1, 1)
        val ids = (0 until 10).map { habits.save(com.wasimaster.wmcalendar.engine.Habit(name = "H$it", color = 0, created = start)) }
        val t = System.nanoTime()
        // Each tap re-read every check-in of every habit: ten thousand taps read fifty million rows.
        for (id in ids) for (d in 0 until 1000) habits.set(id, start.plusDays(d.toLong()), 1)
        assertTrue("${ms(t)} ms", ms(t) < 30_000)
        assertEquals(1000, habits.log.value[ids[3]]!!.size)
        habits.reload()
        assertEquals(1000, habits.log.value[ids[3]]!!.size)
        val h = habits.habits.value.first()
        assertEquals(1000, com.wasimaster.wmcalendar.engine.Habits.best(h, habits.log.value[h.id]!!, start.plusDays(999)))
    }

    // ---- the journal ----

    @Test fun thousandsOfEditsKeepEachOneCheap() = runBlocking {
        val s = awkward()
        val z = BigCalendar.zone
        val d = BigCalendar.today
        val ids = s.queryInstances(DayRange(d, d.plusDays(60)), z).filter { !it.recurring }.map { it.masterId }.distinct()
        val n = 6000
        val times = LongArray(2)
        for (k in 0 until n) {
            val t = System.nanoTime()
            s.put(s.itemNow(ids[k % ids.size])!!.copy(title = "edit $k"), "Edit", actor = if (k % 3 == 0) "sync" else "you")
            if (k < 1000) times[0] += System.nanoTime() - t
            if (k >= n - 1000) times[1] += System.nanoTime() - t
        }
        // The last thousand edits cost about what the first thousand did, however long the journal.
        assertTrue("${times.toList()}", times[1] < times[0] * 4 + 2_000_000_000L)
        val t = System.nanoTime()
        repeat(20) {
            s.moments(); s.lastUndoable(); s.changesSince(Instant.EPOCH, afterMark = s.changesMark() - 50); s.history(s.itemNow(ids[0])!!.uid)
            s.instancesBefore(s.moments()[5].group, DayRange(d, d.plusDays(6)), z)
        }
        assertTrue("${ms(t)} ms", ms(t) < 20_000)
    }
}
