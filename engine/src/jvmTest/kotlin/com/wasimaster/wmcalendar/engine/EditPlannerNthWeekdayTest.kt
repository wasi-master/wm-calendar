package com.wasimaster.wmcalendar.engine

import com.wasimaster.wmsuite.calendar.RRuleCodec
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.YearMonth
import kotlinx.datetime.toInstant
import kotlinx.datetime.toJavaLocalDateTime
import kotlinx.datetime.toLocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Random
import kotlin.time.Duration

/** Series on "the 2nd Tuesday" or "the last Friday", dragged to another day. */
class EditPlannerNthWeekdayTest {
    private val far = LocalDateTime.of(2200, 1, 1, 0, 0)

    private fun occ(item: Item) = Expansion.recurrenceSet(item).occurrences().takeWhile { it < far }.take(5000).toList()

    private fun opened(master: Item, t: LocalDateTime): Item {
        val s = master.start.withLocal(t)
        return master.copy(start = s, end = s.plus(master.duration))
    }

    private fun dragged(master: Item, k: LocalDateTime, to: LocalDateTime): Item =
        opened(master, k).let { it.copy(start = it.start.withLocal(to), end = it.start.withLocal(to).plus(master.duration)) }

    // ---- the slow model: walk the month's days ----

    /** The [n]th [day] of [month] (from the end when negative), found by listing them all. */
    private fun slowNth(month: YearMonth, n: Int, day: DayOfWeek): LocalDate? {
        val all = (1..month.lengthOfMonth()).map(month::atDay).filter { it.dayOfWeek == day }
        return if (n > 0) all.getOrNull(n - 1) else all.getOrNull(all.size + n)
    }

    /** Which of its weekday in its month [d] is: 1 for the first, or -1 for the last when [back]. */
    private fun slowPlace(d: LocalDate, back: Boolean): Int {
        val all = (1..d.lengthOfMonth()).map { d.withDayOfMonth(it) }.filter { it.dayOfWeek == d.dayOfWeek }
        val i = all.indexOf(d)
        return if (back) i - all.size else i + 1
    }

    private val days = listOf("MO", "TU", "WE", "TH", "FR", "SA", "SU")
    private val stamp = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")

    /** A series on one place-in-the-month weekday, starting on one of its own days. */
    private fun series(r: Random): Item {
        val n = listOf(1, 2, 3, 4, -1, -2)[r.nextInt(6)]
        val dow = dayOfWeekOf(1 + r.nextInt(7))
        val month = yearMonthFrom(PropGen.date(r)).plusMonths((r.nextInt(25) - 12).toLong())
        val yearly = r.nextInt(4) == 0
        val date = slowNth(month, n, dow)!!
        val time = PropGen.time(r)
        val start: TimeSpec = when (r.nextInt(4)) {
            0 -> TimeSpec.Floating(date.atTime(time))
            else -> TimeSpec.Zoned(date.atTime(time), PropGen.ZONES[r.nextInt(PropGen.ZONES.size)])
        }
        val parts = ArrayList<String>()
        parts += if (yearly) "FREQ=YEARLY;BYMONTH=${month.monthValue}" else "FREQ=MONTHLY"
        if (!yearly && r.nextInt(3) == 0) parts += "INTERVAL=" + (2 + r.nextInt(2))
        parts += "BYDAY=$n${days[dow.value - 1]}"
        val item = Item(id = 1, collectionId = 1, uid = "u", start = start, end = start.plus(Duration.ofHours(1)), rules = listOf(RRuleCodec.parse((parts + "COUNT=${2 + r.nextInt(14)}").joinToString(";"))))
        if (r.nextBoolean()) return item
        // The same occurrences, ended by an UNTIL a little after the last one.
        val last = occ(item).last().plusMinutes(r.nextInt(120).toLong())
        val until = when (start) {
            is TimeSpec.Zoned -> stamp.format(last.atZone(start.zone).withZoneSameInstant(TimeZone.UTC).toLocalDateTime().toJavaLocalDateTime()) + "Z"
            else -> stamp.format(last.toJavaLocalDateTime())
        }
        return item.copy(rules = listOf(RRuleCodec.parse((parts + "UNTIL=$until").joinToString(";"))))
    }

    /** Where each occurrence [t] should go when [k] is dragged to [to], worked out by the slow model. */
    private fun expected(master: Item, k: LocalDateTime, to: LocalDateTime): (LocalDateTime) -> LocalDateTime {
        val n = master.rules.single().byDay.single().ordinal
        var place = slowPlace(to.toLocalDate(), n < 0)
        if (kotlin.math.abs(place) == 5) place = slowPlace(to.toLocalDate(), n > 0)
        val day = to.dayOfWeek
        val months = ChronoUnit.MONTHS.between(java.time.YearMonth.from(k.toJavaLocalDateTime()), java.time.YearMonth.from(to.toJavaLocalDateTime()))
        val dayShift = k.toLocalDate().daysBetween(to.toLocalDate())
        val clock = Duration.between(k, to).minusDays(dayShift)
        return { t -> slowNth(yearMonthFrom(t.toLocalDate()).plusMonths(months), place, day)!!.atTime(t.toLocalTime()).plus(clock) }
    }

    @Test fun aWholeSeriesDraggedToAnotherPlaceInTheMonthGoesThereEveryMonth() {
        val r = Random(20261110)
        repeat(1200) { c ->
            val master = series(r)
            val before = occ(master)
            val k = before[r.nextInt(before.size)]
            val to = k.plusDays((r.nextInt(25) - 12).toLong()).plusMinutes(listOf(0L, 30L, -60L, 90L)[r.nextInt(4)])
            if (to.toLocalDate() == k.toLocalDate()) return@repeat
            val updated = (EditPlanner.planEdit(master, emptyList(), k, dragged(master, k, to), EditScope.ALL).ops[0] as ItemOp.Update).item
            val want = before.map(expected(master, k, to))
            assertEquals("case $c: ${master.start} ${master.rules} dragged $k -> $to gave ${updated.start} ${updated.rules}", want, occ(updated))
            assertTrue(to in occ(updated))
        }
    }

    @Test fun fromHereOnTheTailGoesToTheNewPlaceAndTheHeadStays() {
        val r = Random(5546)
        repeat(800) { c ->
            val master = series(r)
            val before = occ(master)
            if (before.size < 2) return@repeat
            val k = before[1 + r.nextInt(before.size - 1)]
            val to = k.plusDays((r.nextInt(25) - 12).toLong())
            if (to.toLocalDate() == k.toLocalDate()) return@repeat
            val plan = EditPlanner.planEdit(master, emptyList(), k, dragged(master, k, to), EditScope.FOLLOWING)
            val head = (plan.ops[0] as ItemOp.Update).item
            val tail = (plan.ops[1] as ItemOp.Insert).item
            val msg = "case $c: ${master.start} ${master.rules} dragged $k -> $to: tail ${tail.start} ${tail.rules}"
            assertEquals(msg, before.filter { it < k }, occ(head))
            assertEquals(msg, before.filter { it >= k }.map(expected(master, k, to)), occ(tail))
        }
    }

    // ---- minimized ----

    private val ny = TimeZone.of("America/New_York")

    private fun monthly(rule: String, start: LocalDateTime, zone: TimeZone = ny) =
        Item(id = 1, collectionId = 1, uid = "u", start = TimeSpec.Zoned(start, zone), end = TimeSpec.Zoned(start.plusHours(1), zone), rules = listOf(RRuleCodec.parse(rule)))

    private fun all(master: Item, k: LocalDateTime, to: LocalDateTime, overrides: List<Item> = emptyList()) =
        EditPlanner.planEdit(master, overrides, k, dragged(master, k, to), EditScope.ALL)

    @Test fun theSecondTuesdayDraggedToTheThirdThursday() {
        // 2nd Tuesdays from November 2026; the December one is dragged to 17 December, the 3rd Thursday.
        val m = monthly("FREQ=MONTHLY;BYDAY=2TU;COUNT=4", LocalDateTime.of(2026, 11, 10, 9, 0))
        val updated = (all(m, LocalDateTime.of(2026, 12, 8, 9, 0), LocalDateTime.of(2026, 12, 17, 9, 0)).ops[0] as ItemOp.Update).item
        assertEquals("FREQ=MONTHLY;COUNT=4;BYDAY=3TH", RRuleCodec.format(updated.rules.single()))
        assertEquals(listOf(LocalDate.of(2026, 11, 19), LocalDate.of(2026, 12, 17), LocalDate.of(2027, 1, 21), LocalDate.of(2027, 2, 18)).map { it.atTime(9, 0) }, occ(updated))
    }

    @Test fun theLastFridayDraggedIntoTheNextMonthIsItsFirstTuesday() {
        val m = monthly("FREQ=MONTHLY;BYDAY=-1FR;UNTIL=20270130T000000Z", LocalDateTime.of(2026, 10, 30, 18, 0))
        val updated = (all(m, LocalDateTime.of(2026, 11, 27, 18, 0), LocalDateTime.of(2026, 12, 1, 18, 0)).ops[0] as ItemOp.Update).item
        assertEquals("1TU", RRuleCodec.format(updated.rules.single()).substringAfter("BYDAY="))
        // October's to January's last Fridays, each now the next month's first Tuesday: the UNTIL went along.
        assertEquals(listOf(LocalDate.of(2026, 11, 3), LocalDate.of(2026, 12, 1), LocalDate.of(2027, 1, 5), LocalDate.of(2027, 2, 2)).map { it.atTime(18, 0) }, occ(updated))
    }

    @Test fun aFourthThursdayDraggedToAFifthIsTheLastThursday() {
        // A "5th Thursday" would skip most months.
        val m = monthly("FREQ=MONTHLY;BYDAY=4TH;COUNT=3", LocalDateTime.of(2026, 10, 22, 9, 0))
        val updated = (all(m, LocalDateTime.of(2026, 10, 22, 9, 0), LocalDateTime.of(2026, 10, 29, 9, 0)).ops[0] as ItemOp.Update).item
        assertEquals("-1TH", RRuleCodec.format(updated.rules.single()).substringAfter("BYDAY=").substringBefore(';'))
        assertEquals(listOf(LocalDate.of(2026, 10, 29), LocalDate.of(2026, 11, 26), LocalDate.of(2026, 12, 31)).map { it.atTime(9, 0) }, occ(updated))
    }

    @Test fun thanksgivingDraggedIntoDecemberIsInDecember() {
        val m = monthly("FREQ=YEARLY;BYMONTH=11;BYDAY=4TH;COUNT=3", LocalDateTime.of(2026, 11, 26, 15, 0))
        val updated = (all(m, LocalDateTime.of(2026, 11, 26, 15, 0), LocalDateTime.of(2026, 12, 3, 15, 0)).ops[0] as ItemOp.Update).item
        assertEquals(listOf(12), updated.rules.single().byMonth)
        assertEquals(listOf(LocalDate.of(2026, 12, 3), LocalDate.of(2027, 12, 2), LocalDate.of(2028, 12, 7)).map { it.atTime(15, 0) }, occ(updated))
    }

    @Test fun changedAndSkippedOccurrencesGoToTheNewPlaceToo() {
        val m = monthly("FREQ=MONTHLY;BYDAY=2TU;COUNT=4", LocalDateTime.of(2026, 11, 10, 9, 0))
            .copy(exdates = listOf(TimeSpec.Zoned(LocalDateTime.of(2027, 1, 12, 14, 0), TimeZone.UTC)))
        // February's has a new title, its id written in UTC.
        val o = opened(m, LocalDateTime.of(2027, 2, 9, 9, 0)).copy(id = 7, rules = emptyList(), masterId = 1, title = "renamed", recurrenceId = TimeSpec.Zoned(LocalDateTime.of(2027, 2, 9, 14, 0), TimeZone.UTC))
        val plan = all(m, LocalDateTime.of(2026, 12, 8, 9, 0), LocalDateTime.of(2026, 12, 17, 9, 0), listOf(o))
        val updated = (plan.ops[0] as ItemOp.Update).item
        assertEquals(listOf(LocalDate.of(2026, 11, 19), LocalDate.of(2026, 12, 17), LocalDate.of(2027, 2, 18)).map { it.atTime(9, 0) }, occ(updated))
        val moved = (plan.ops[1] as ItemOp.Update).item
        assertEquals(LocalDateTime.of(2027, 2, 18, 9, 0), Expansion.wallInSeries(updated, moved.recurrenceId!!))
        assertEquals(LocalDateTime.of(2027, 2, 18, 9, 0), moved.start.local)
        val shown = Expansion.occurrences(updated, listOf(moved), DayRange(LocalDate.of(2027, 2, 1), LocalDate.of(2027, 2, 28)), ny, PropGen.collection)
        assertEquals(listOf("renamed"), shown.map { it.title })
    }

    @Test fun aWeeklyOrDailySeriesStillMovesByTheSameTime() {
        // Places mean nothing in a weekly rule: BYDAY=2TU there is every Tuesday.
        val m = monthly("FREQ=WEEKLY;BYDAY=TU;COUNT=3", LocalDateTime.of(2026, 11, 10, 9, 0))
        val updated = (all(m, LocalDateTime.of(2026, 11, 17, 9, 0), LocalDateTime.of(2026, 11, 19, 9, 0)).ops[0] as ItemOp.Update).item
        assertEquals(listOf(12, 19, 26).map { LocalDateTime.of(2026, 11, it, 9, 0) }, occ(updated))
    }
}
