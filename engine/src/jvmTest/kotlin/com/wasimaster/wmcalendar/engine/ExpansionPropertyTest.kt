package com.wasimaster.wmcalendar.engine

import com.wasimaster.wmsuite.calendar.RRuleCodec
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toJavaLocalDateTime
import kotlinx.datetime.toLocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.format.DateTimeFormatter
import java.util.Random
import kotlin.time.Duration

/** Random series for the property tests: DST-heavy zones, awkward times of day, every kind of end. */
internal object PropGen {
    val ZONES: List<TimeZone> = listOf(
        "America/New_York", "Europe/London", "Australia/Lord_Howe", "Asia/Kathmandu", "Pacific/Apia",
        "America/Santiago", "UTC", "Asia/Dhaka", "Pacific/Chatham", "America/St_Johns",
    ).map { TimeZone.of(it) }

    /** Days around clock changes (and Apia's lost day), so windows and series straddle them. */
    val PIVOTS: List<LocalDate> = listOf(
        "2025-03-09", "2025-11-02", "2025-03-30", "2025-10-26", "2025-04-06", "2025-10-05", "2025-09-07",
        "2011-12-30", "2024-02-29", "2025-12-31", "2026-01-01", "2020-12-31",
    ).map { LocalDate.parse(it) }

    private val TIMES = listOf(
        LocalTime.MIDNIGHT, LocalTime.of(0, 30), LocalTime.of(1, 30), LocalTime.of(2, 0), LocalTime.of(2, 30),
        LocalTime.of(3, 0), LocalTime.of(9, 0), LocalTime.of(23, 0), LocalTime.of(23, 30), LocalTime.of(12, 15),
    )
    private val DAYS = listOf("MO", "TU", "WE", "TH", "FR", "SA", "SU")
    private val UTC_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
    private val DATE_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd")

    fun <T> Random.pick(list: List<T>): T = list[nextInt(list.size)]

    fun date(r: Random): LocalDate = r.pick(PIVOTS).plusDays((r.nextInt(21) - 10).toLong())

    fun time(r: Random): LocalTime = if (r.nextInt(4) == 0) LocalTime.of(r.nextInt(24), r.nextInt(4) * 15) else r.pick(TIMES)

    /** A start of one of the three kinds. */
    fun start(r: Random, near: LocalDate): TimeSpec = when (r.nextInt(5)) {
        0 -> TimeSpec.AllDay(near)
        1 -> TimeSpec.Floating(near.atTime(time(r)))
        else -> TimeSpec.Zoned(near.atTime(time(r)), r.pick(ZONES))
    }

    fun duration(r: Random, start: TimeSpec): Duration = if (start.isAllDay) {
        Duration.ofDays((1 + r.nextInt(3)).toLong())
    } else {
        when (r.nextInt(6)) {
            0 -> Duration.ZERO
            1 -> Duration.ofHours((24 + r.nextInt(50)).toLong())
            else -> Duration.ofMinutes((15 * (1 + r.nextInt(16))).toLong())
        }
    }

    fun rule(r: Random, start: TimeSpec, allowEndless: Boolean = true): String {
        val parts = ArrayList<String>()
        val freq = if (!start.isAllDay && r.nextInt(12) == 0) "HOURLY" else r.pick(listOf("DAILY", "WEEKLY", "WEEKLY", "MONTHLY", "YEARLY"))
        parts += "FREQ=$freq"
        if (r.nextInt(3) == 0) parts += "INTERVAL=" + (if (freq == "HOURLY") 5 + r.nextInt(20) else 2 + r.nextInt(2))
        when (freq) {
            "WEEKLY" -> if (r.nextBoolean()) parts += "BYDAY=" + DAYS.shuffled(r).take(1 + r.nextInt(3)).joinToString(",")
            "MONTHLY" -> when (r.nextInt(3)) {
                0 -> parts += "BYMONTHDAY=" + r.pick(listOf("1", "15", "29", "30", "31", "-1", "1,-1"))
                1 -> parts += "BYDAY=" + r.pick(listOf("1", "2", "4", "-1")) + r.pick(DAYS)
            }
            "YEARLY" -> if (r.nextInt(3) == 0) parts += "BYMONTH=" + (1 + r.nextInt(12)) + ";BYMONTHDAY=" + r.pick(listOf("1", "29", "-1"))
        }
        if (r.nextInt(4) == 0) parts += "WKST=" + r.pick(listOf("SU", "SA", "MO"))
        val ends = if (allowEndless) r.nextInt(3) else 1 + r.nextInt(2)
        when (ends) {
            1 -> parts += "COUNT=" + (1 + r.nextInt(if (freq == "HOURLY") 60 else 30))
            2 -> {
                val last = start.local.plusDays(r.nextInt(if (freq == "YEARLY") 3000 else 400).toLong()).plusMinutes(r.nextInt(1440).toLong())
                parts += "UNTIL=" + when (start) {
                    is TimeSpec.AllDay -> DATE_STAMP.format(last.toJavaLocalDateTime())
                    is TimeSpec.Floating -> UTC_STAMP.format(last.toJavaLocalDateTime())
                    is TimeSpec.Zoned -> UTC_STAMP.format(LocalDateTime.ofInstant(last.atZone(start.zone).toInstant(), TimeZone.UTC).toJavaLocalDateTime()) + "Z"
                }
            }
        }
        return parts.joinToString(";")
    }

    /** A series, with some EXDATEs (some written in UTC) and RDATEs taken from its own occurrences. */
    fun series(r: Random, allowEndless: Boolean = true, extras: Boolean = true): Item {
        val start = start(r, date(r).minusDays(r.nextInt(400).toLong()))
        val base = Item(
            id = 1, collectionId = 1, uid = "u", title = "t", start = start, end = start.plus(duration(r, start)),
            rules = listOf(RRuleCodec.parse(rule(r, start, allowEndless))),
        )
        if (!extras) return base
        val first = Expansion.recurrenceSet(base).occurrences().take(40).toList()
        val ex = first.drop(1).filter { r.nextInt(6) == 0 }.map { t ->
            val spec = start.withLocal(t)
            if (spec is TimeSpec.Zoned && r.nextBoolean()) TimeSpec.Zoned(spec.local.atZone(spec.zone).withZoneSameInstant(TimeZone.UTC).toLocalDateTime(), TimeZone.UTC) else spec
        }
        val rd = if (r.nextInt(4) == 0) listOf(start.withLocal(start.local.plusDays((1 + r.nextInt(60)).toLong()).plusHours(r.nextInt(3).toLong()))) else emptyList()
        return base.copy(exdates = ex, rdates = rd)
    }

    val collection = Collection(id = 1, accountId = 1, source = SourceKind.LOCAL, name = "c", color = 0)
}

class ExpansionPropertyTest {
    private fun keys(list: List<Instance>) = list.map { it.key.occurrence }.sorted()

    /** What a window should hold, worked out the slow way: every occurrence from the start, each tested. */
    private fun expected(master: Item, window: DayRange, view: TimeZone): List<LocalDateTime> {
        val (a, b) = window.instants(view)
        val horizon = window.last.plusDays(3).atStartOfDay()
        return Expansion.recurrenceSet(master).occurrences().takeWhile { it < horizon }.filter { t ->
            val s = master.start.withLocal(t)
            val e = s.plus(master.duration)
            if (s.isAllDay) {
                !s.date.isAfter(window.last) && e.date.isAfter(window.first)
            } else {
                val si = s.instant(view)
                val ei = maxOf(si, e.instant(view))
                si < b && (ei > a || (ei == si && si >= a))
            }
        }.toList().sorted()
    }

    @Test fun windowHoldsExactlyTheOccurrencesThatTouchIt() {
        val r = Random(20261125)
        repeat(1500) { n ->
            val master = PropGen.series(r)
            val view = with(PropGen) { r.pick(ZONES) }
            val first = PropGen.date(r)
            val window = DayRange(first, first.plusDays(r.nextInt(35).toLong()))
            val got = Expansion.occurrences(master, emptyList(), window, view, PropGen.collection)
            val want = expected(master, window, view)
            assertEquals("case $n: ${master.start} ${master.end} ${master.rules} ex=${master.exdates} rd=${master.rdates} in $window $view", want, keys(got))
            assertEquals("duplicates in case $n", got.size, got.map { it.key }.toSet().size)
            val (a, b) = window.instants(view)
            for (i in got) {
                assertTrue(i.end >= i.start)
                if (i.allDay) assertTrue(i.days.overlaps(window)) else assertTrue("case $n: $i outside $window", i.start < b && i.end >= a)
            }
        }
    }

    @Test fun aLongCountedRuleGivesTheSameOccurrencesAsCountingFromTheStart() {
        // Past 63, a COUNT is read once as the last occurrence it reaches; it must name the same ones.
        val r = Random(64)
        repeat(400) { n ->
            val m0 = PropGen.series(r, allowEndless = false)
            val text = com.wasimaster.wmsuite.calendar.RRuleCodec.format(m0.rules.single()).replace(Regex("""COUNT=\d+"""), "COUNT=${64 + r.nextInt(400)}").replace(Regex(""";?UNTIL=[^;]+"""), "")
            val rule = RRuleCodec.parse(if ("COUNT=" in text) text else "$text;COUNT=${64 + r.nextInt(400)}")
            val m = m0.copy(rules = listOf(rule))
            val plain = com.wasimaster.wmsuite.calendar.RecurrenceSet(
                start = m.start.local, zone = Expansion.seriesZone(m), rules = m.rules,
                rdates = m.rdates.map { Expansion.wallInSeries(m, it) }, exdates = m.exdates.map { Expansion.wallInSeries(m, it) }.toSet(),
            ).occurrences().take(2000).toList()
            // Twice: the second read comes from what the first one kept.
            repeat(2) { assertEquals("case $n: ${m.start} $rule", plain, Expansion.recurrenceSet(m).occurrences().take(2000).toList()) }
        }
    }

    @Test fun oneOffsShowOnTheDaysTheyTouch() {
        val r = Random(7)
        repeat(3000) { n ->
            val start = PropGen.start(r, PropGen.date(r))
            val end = if (start is TimeSpec.Zoned && r.nextInt(4) == 0) {
                // Ends in another zone, as a flight does.
                val z = with(PropGen) { r.pick(ZONES) }
                TimeSpec.Zoned(start.local.atZone(start.zone).plus(PropGen.duration(r, start)).withZoneSameInstant(z).toLocalDateTime(), z)
            } else {
                start.plus(PropGen.duration(r, start))
            }
            val item = Item(id = 1, collectionId = 1, uid = "u", start = start, end = end)
            val view = with(PropGen) { r.pick(ZONES) }
            val day = start.date.plusDays((r.nextInt(8) - 2).toLong())
            // Apia's 2011-12-30 never happened there, so nothing can be on it.
            if (view.id == "Pacific/Apia" && day == LocalDate.of(2011, 12, 30) && !start.isAllDay) return@repeat
            val got = Expansion.occurrences(item, emptyList(), DayRange.of(day), view, PropGen.collection)
            val i = Expansion.occurrences(item, emptyList(), DayRange(start.date.minusDays(3), start.date.plusDays(10)), view, PropGen.collection).single()
            // Shown on a day exactly when the day is one of the days it touches.
            assertEquals("case $n: $start-$end on $day in $view (${i.startLocal}..${i.endLocal})", day in i.days, got.isNotEmpty())
        }
    }

    @Test fun aZeroLengthEventAtMidnightShowsOnItsDay() {
        val zone = TimeZone.of("Europe/London")
        val day = LocalDate.of(2026, 3, 10)
        val at = TimeSpec.Zoned(day.atStartOfDay(), zone)
        val item = Item(id = 1, collectionId = 1, uid = "u", start = at, end = at)
        assertEquals(1, Expansion.occurrences(item, emptyList(), DayRange.of(day), zone, PropGen.collection).size)
        assertEquals(0, Expansion.occurrences(item, emptyList(), DayRange.of(day.minusDays(1)), zone, PropGen.collection).size)
        // And as a repeating one, every day.
        val daily = item.copy(rules = listOf(RRuleCodec.parse("FREQ=DAILY")))
        assertEquals(7, Expansion.occurrences(daily, emptyList(), DayRange(day, day.plusDays(6)), zone, PropGen.collection).size)
    }

    @Test fun anEventEndingAtMidnightIsNotOnTheNextDay() {
        val zone = TimeZone.of("America/Santiago")
        // 2025-09-07 has no midnight in Santiago: the clocks go from 00:00 to 01:00.
        val item = Item(id = 1, collectionId = 1, uid = "u", start = TimeSpec.Zoned(LocalDateTime.of(2025, 9, 6, 22, 0), zone), end = TimeSpec.Zoned(LocalDateTime.of(2025, 9, 7, 0, 0), zone))
        val next = Expansion.occurrences(item, emptyList(), DayRange.of(LocalDate.of(2025, 9, 7)), zone, PropGen.collection)
        assertEquals(0, next.size)
    }

    @Test fun aSeriesEndingInAnotherZoneKeepsItsRealLength() {
        // A weekly flight: 10:00 in New York, landing 22:00 in London, seven hours later.
        val ny = TimeZone.of("America/New_York")
        val london = TimeZone.of("Europe/London")
        val flight = Item(
            id = 1, collectionId = 1, uid = "u", start = TimeSpec.Zoned(LocalDateTime.of(2026, 6, 1, 10, 0), ny),
            end = TimeSpec.Zoned(LocalDateTime.of(2026, 6, 1, 22, 0), london), rules = listOf(RRuleCodec.parse("FREQ=WEEKLY;COUNT=3")),
        )
        val got = Expansion.occurrences(flight, emptyList(), DayRange(LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 30)), london, PropGen.collection)
        assertEquals(3, got.size)
        got.forEach { assertEquals(7 * 60L, it.durationMinutes) }
    }

    @Test fun anAllDayEventOnApiasLostDayStaysOnItsDate() {
        val apia = TimeZone.of("Pacific/Apia")
        val lost = LocalDate.of(2011, 12, 30)
        val item = Item(id = 1, collectionId = 1, uid = "u", start = TimeSpec.AllDay(lost))
        assertEquals(1, Expansion.occurrences(item, emptyList(), DayRange.of(lost), apia, PropGen.collection).size)
        assertEquals(0, Expansion.occurrences(item, emptyList(), DayRange.of(lost.plusDays(1)), apia, PropGen.collection).size)
    }

    @Test fun overridesMoveInAndOutOfTheWindow() {
        val r = Random(99)
        repeat(400) { n ->
            val master = PropGen.series(r, extras = false)
            val all = Expansion.recurrenceSet(master).occurrences().take(30).toList()
            val moved = all.filter { r.nextInt(3) == 0 }.map { t ->
                val s = master.start.withLocal(t.plusDays((r.nextInt(5) - 2).toLong()))
                master.copy(id = 100L + n, rules = emptyList(), recurrenceId = master.start.withLocal(t), masterId = 1, start = s, end = s.plus(master.duration))
            }
            val view = with(PropGen) { r.pick(ZONES) }
            val first = all.first().toLocalDate().plusDays(r.nextInt(60).toLong())
            val window = DayRange(first, first.plusDays(r.nextInt(20).toLong()))
            val got = Expansion.occurrences(master, moved, window, view, PropGen.collection)
            val rids = moved.map { it.recurrenceId!!.local }.toSet()
            assertEquals("case $n", got.size, got.map { it.key }.toSet().size)
            for (i in got) if (i.key.occurrence in rids) assertTrue(i.itemId != 1L)
        }
    }

    @Test fun unboundedRulesDoNotHang() {
        val r = Random(3)
        val t0 = System.nanoTime()
        repeat(200) {
            val start = PropGen.start(r, LocalDate.of(1995, 1, 1).plusDays(r.nextInt(500).toLong()))
            val item = Item(id = 1, collectionId = 1, uid = "u", start = start, rules = listOf(RRuleCodec.parse(PropGen.rule(r, start).replace(Regex(";(COUNT|UNTIL)=[^;]+"), ""))))
            val day = LocalDate.of(2090, 1, 1).plusDays(r.nextInt(365).toLong())
            Expansion.occurrences(item, emptyList(), DayRange(day, day.plusDays(41)), TimeZone.of("UTC"), PropGen.collection)
        }
        assertTrue("took ${(System.nanoTime() - t0) / 1_000_000} ms", System.nanoTime() - t0 < Duration.ofSeconds(10).inWholeNanoseconds)
    }

    @Test fun wallMillisRoundTrips() {
        val r = Random(11)
        repeat(2000) {
            val t = PropGen.date(r).atTime(PropGen.time(r)).plusNanos(r.nextInt(1000) * 1_000_000L).minusYears(r.nextInt(3000).toLong())
            assertEquals(t, wallOf(t.wallMillis()))
        }
    }
}
