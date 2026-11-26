package com.wasimaster.wmcalendar.engine

import com.wasimaster.wmsuite.calendar.RRuleCodec
import com.wasimaster.wmsuite.calendar.RecurrenceExpander
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration

/** Third pass: series at scale and at the ends of time, and clocks that change. */
class ScaleAndClockTest {
    private val ny = TimeZone.of("America/New_York")
    private val coll = Collection(id = 1, accountId = 1, source = SourceKind.LOCAL, name = "C", color = 0)

    private fun series(rule: String, start: LocalDateTime, zone: TimeZone? = ny) = (if (zone == null) TimeSpec.Floating(start) else TimeSpec.Zoned(start, zone)).let { s ->
        Item(id = 1, collectionId = 1, uid = "s", start = s, end = s.plus(Duration.ofMinutes(30)), rules = listOf(RRuleCodec.parse(rule)))
    }

    private fun days(m: Item, range: DayRange) = Expansion.occurrences(m, emptyList(), range, ny, coll).map { it.key.occurrence }.sorted()

    /** What the rule itself names in [range], counted from DTSTART as the expander does. */
    private fun direct(m: Item, range: DayRange): List<LocalDateTime> {
        val from = range.first.minusDays(2).atStartOfDay()
        val to = range.last.plusDays(2).atStartOfDay()
        return RecurrenceExpander.expand(m.rules.single(), m.start.local, Expansion.seriesZone(m)).dropWhile { it < from }.takeWhile { it < to }
            .filter { t -> m.start.withLocal(t).instant(ny).let { it < range.instants(ny).second && it.plus(m.duration) > range.instants(ny).first } }.toList()
    }

    @Test fun aCountedSeriesThirtyYearsOldIsFoundWithoutCountingFromItsStart() {
        val m = series("FREQ=DAILY;COUNT=100000", LocalDateTime.of(1996, 3, 4, 9, 0))
        // The same days as counting from DTSTART, in its first, a middle and its last year, and none after.
        for (d in listOf(LocalDate.of(1996, 3, 4), LocalDate.of(2026, 11, 23), LocalDate.of(2269, 12, 16), LocalDate.of(2269, 12, 17), LocalDate.of(2300, 1, 1))) {
            val r = DayRange(d, d.plusDays(2))
            assertEquals("$d", direct(m, r), days(m, r))
        }
        assertEquals(LocalDateTime.of(2269, 12, 17, 9, 0), Expansion.lastStart(m))
        // Every redraw used to walk eleven thousand days from 1996; 3000 of them took many seconds.
        val t = System.nanoTime()
        for (k in 0 until 3000) days(m, DayRange.of(LocalDate.of(2026, 1, 1).plusDays(k.toLong())))
        val ms = (System.nanoTime() - t) / 1_000_000
        assertTrue("$ms ms", ms < 4000)
    }

    @Test fun aCountedSeriesKeepsItsExdatesAndAnOddStart() {
        // DTSTART on a Sunday that the rule does not name still counts toward COUNT.
        val m0 = series("FREQ=WEEKLY;BYDAY=MO;COUNT=200", LocalDateTime.of(2020, 3, 1, 9, 0))
        val m = m0.copy(exdates = listOf(m0.start.withLocal(LocalDateTime.of(2021, 3, 1, 9, 0))))
        val all = Expansion.recurrenceSet(m).occurrences().toList()
        assertEquals(199, all.size)
        assertEquals(LocalDateTime.of(2020, 3, 1, 9, 0), all.first())
        assertFalse(LocalDateTime.of(2021, 3, 1, 9, 0) in all)
        assertEquals(RecurrenceExpander.expand(m.rules.single(), m.start.local, ny).last(), all.last())
    }

    @Test fun theLastOccurrenceIsBoundedOrEndless() {
        assertNull(Expansion.lastStart(series("FREQ=WEEKLY", LocalDateTime.of(2020, 1, 6, 9, 0))))
        assertEquals(LocalDateTime.of(2020, 1, 10, 9, 0), Expansion.lastStart(series("FREQ=DAILY;COUNT=5", LocalDateTime.of(2020, 1, 6, 9, 0))))
        assertEquals(LocalDateTime.of(2021, 1, 1, 0, 0), Expansion.lastStart(series("FREQ=DAILY;UNTIL=20201231", LocalDateTime.of(2020, 1, 6, 9, 0), zone = null)))
    }

    @Test fun eventsAtTheEndsOfTheCalendar() {
        val y9999 = series("FREQ=YEARLY", LocalDateTime.of(9990, 12, 31, 22, 0))
        assertEquals(listOf(LocalDateTime.of(9999, 12, 31, 22, 0)), days(y9999, DayRange.of(LocalDate.of(9999, 12, 31))))
        val y1 = series("FREQ=MONTHLY;COUNT=12", LocalDateTime.of(1, 1, 1, 12, 0), zone = null)
        assertEquals(listOf(LocalDateTime.of(1, 6, 1, 12, 0)), days(y1, DayRange.of(LocalDate.of(1, 6, 1))))
        val one = Item(id = 2, collectionId = 1, uid = "o", start = TimeSpec.AllDay(LocalDate.of(9999, 12, 31)))
        assertEquals(1, Expansion.occurrences(one, emptyList(), DayRange.of(LocalDate.of(9999, 12, 31)), ny, coll).size)
    }

    // ---- clocks that change ----

    private fun inst(start: LocalDateTime, zone: TimeZone): Instance {
        val s = start.atZone(zone).toInstant()
        return Instance(
            key = InstanceKey(1, start), itemId = 1, masterId = 1, collectionId = 1, title = "e", location = "", color = 0, allDay = false,
            start = s, end = s.plus(Duration.ofHours(1)), startLocal = start, endLocal = start.plusHours(1), recurring = false, status = Status.CONFIRMED, busy = true,
        )
    }

    @Test fun theWakeUpLeadIsRealTimeAcrossTheClocksGoingBack() {
        // 1 November 2026, New York: 02:00 is 01:00 again. Six hours before 06:00 is 01:00, not midnight.
        val day = LocalDate.of(2026, 11, 1)
        val plan = Wake.plan(day, listOf(inst(day.atTime(6, 0), ny)), Duration.ofHours(6), LocalTime.of(10, 0), dayBegins = LocalTime.MIDNIGHT, zone = ny)!!
        assertEquals(day.atTime(1, 0), plan.at)
        // Spring forward, 8 March: two hours before 03:30 is 00:30.
        val spring = LocalDate.of(2026, 3, 8)
        assertEquals(spring.atTime(0, 30), Wake.plan(spring, listOf(inst(spring.atTime(3, 30), ny)), Duration.ofHours(2), LocalTime.of(10, 0), LocalTime.MIDNIGHT, ny)!!.at)
    }

    @Test fun aCountdownCountsRealHoursButCalendarDays() {
        val c = Countdown(title = "Launch", target = LocalDateTime.of(2026, 3, 8, 3, 30), allDay = false, color = 0)
        // 00:30 to 03:30 on the night the clocks spring forward is two hours.
        val r = Countdowns.remaining(c, LocalDateTime.of(2026, 3, 8, 0, 30), ny)
        assertEquals(0, r.days); assertEquals(2, r.hours); assertEquals(0, r.minutes)
        // Noon to noon over it is still one day, not 23 hours.
        val d = Countdowns.remaining(c.copy(target = LocalDateTime.of(2026, 3, 8, 12, 0)), LocalDateTime.of(2026, 3, 7, 12, 0), ny)
        assertEquals(1, d.days); assertEquals(0, d.hours)
        val past = Countdowns.remaining(c, LocalDateTime.of(2026, 3, 9, 4, 0), ny)
        assertTrue(past.past); assertEquals(1, past.days)
    }

    // ---- a yearly date dragged into another month ----

    private fun dragAll(m: Item, from: LocalDateTime, to: LocalDateTime): Item {
        val edited = m.copy(start = m.start.withLocal(to), end = m.start.withLocal(to).plus(m.duration))
        return (EditPlanner.planEdit(m, emptyList(), from, edited, EditScope.ALL).ops.single() as ItemOp.Update).item
    }

    @Test fun aYearlyDateDraggedIntoTheNextMonthTakesItsMonth() {
        val m = series("FREQ=YEARLY;BYMONTH=3;BYMONTHDAY=30", LocalDateTime.of(2026, 3, 30, 9, 0))
        val moved = dragAll(m, LocalDateTime.of(2027, 3, 30, 9, 0), LocalDateTime.of(2027, 4, 2, 9, 0))
        assertEquals(listOf(4), moved.rules.single().byMonth)
        assertEquals(listOf(2), moved.rules.single().byMonthDay)
        assertEquals(listOf(2026, 2027, 2028).map { LocalDateTime.of(it, 4, 2, 9, 0) }, Expansion.recurrenceSet(moved).occurrences().take(3).toList())
        // A whole month on: 15 March to 15 April.
        val m2 = series("FREQ=YEARLY;BYMONTH=3;BYMONTHDAY=15", LocalDateTime.of(2026, 3, 15, 9, 0))
        val moved2 = dragAll(m2, LocalDateTime.of(2026, 3, 15, 9, 0), LocalDateTime.of(2026, 4, 15, 9, 0))
        assertEquals(LocalDateTime.of(2027, 4, 15, 9, 0), Expansion.recurrenceSet(moved2).occurrences().drop(1).first())
        // Over the new year: 30 December to 2 January.
        val m3 = series("FREQ=YEARLY;BYMONTH=12;BYMONTHDAY=30", LocalDateTime.of(2026, 12, 30, 9, 0))
        val moved3 = dragAll(m3, LocalDateTime.of(2026, 12, 30, 9, 0), LocalDateTime.of(2027, 1, 2, 9, 0))
        assertEquals(listOf(1), moved3.rules.single().byMonth)
        assertEquals(LocalDateTime.of(2028, 1, 2, 9, 0), Expansion.recurrenceSet(moved3).occurrences().drop(1).first())
        // Within the month it is the day that moves, as before.
        val within = dragAll(m2, LocalDateTime.of(2026, 3, 15, 9, 0), LocalDateTime.of(2026, 3, 20, 9, 0))
        assertEquals(listOf(3), within.rules.single().byMonth)
        assertEquals(listOf(20), within.rules.single().byMonthDay)
    }
}
