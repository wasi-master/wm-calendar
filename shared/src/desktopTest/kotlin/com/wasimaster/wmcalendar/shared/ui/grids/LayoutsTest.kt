package com.wasimaster.wmcalendar.shared.ui.grids

import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.engine.InstanceKey
import com.wasimaster.wmcalendar.engine.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.wasimaster.wmsuite.time.atStartOfDay
import com.wasimaster.wmsuite.time.atTime
import com.wasimaster.wmsuite.time.minusDays
import com.wasimaster.wmsuite.time.of
import com.wasimaster.wmsuite.time.plusDays
import com.wasimaster.wmsuite.time.plusHours
import com.wasimaster.wmsuite.time.plusMinutes
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.random.Random

class LayoutsTest {
    private val day = LocalDate.of(2026, 3, 10)
    private var nextId = 1L

    private fun ev(start: LocalDateTime, end: LocalDateTime, title: String = "e${nextId}", allDay: Boolean = false): Instance {
        val id = nextId++
        return Instance(
            key = InstanceKey(id, start),
            itemId = id,
            masterId = id,
            collectionId = 1,
            title = title,
            location = "",
            color = 0xFF3366CC.toInt(),
            allDay = allDay,
            start = start.toInstant(TimeZone.UTC),
            end = end.toInstant(TimeZone.UTC),
            startLocal = start,
            endLocal = end,
            recurring = false,
            status = Status.CONFIRMED,
            busy = true,
        )
    }

    private fun at(h: Int, m: Int = 0, d: LocalDate = day) = d.atTime(h, m)

    private fun byTitle(out: List<Placed>) = out.associateBy { it.instance.title }

    @Test
    fun chainOfOverlapsSharesTwoColumns() {
        // A overlaps B, B overlaps C, A does not overlap C.
        val out = byTitle(
            TimelineLayout.layout(
                listOf(ev(at(9), at(10), "A"), ev(at(9, 30), at(10, 30), "B"), ev(at(10), at(11), "C")),
                day, OverlapLayout.SIDE_BY_SIDE,
            ),
        )
        assertEquals(0.5f, out.getValue("A").width, 1e-4f)
        assertEquals(0.5f, out.getValue("B").width, 1e-4f)
        assertEquals(0.5f, out.getValue("C").width, 1e-4f)
        assertEquals(0f, out.getValue("A").left, 1e-4f)
        assertEquals(0.5f, out.getValue("B").left, 1e-4f)
        assertEquals(0f, out.getValue("C").left, 1e-4f)
    }

    @Test
    fun backToBackEventsDoNotOverlap() {
        val out = TimelineLayout.layout(listOf(ev(at(9), at(10)), ev(at(10), at(11))), day, OverlapLayout.SIDE_BY_SIDE)
        assertEquals(2, out.size)
        out.forEach {
            assertEquals(0f, it.left, 0f)
            assertEquals(1f, it.width, 0f)
        }
    }

    @Test
    fun identicalIntervalsGetTheirOwnColumns() {
        val out = TimelineLayout.layout(List(3) { ev(at(14), at(15)) }, day, OverlapLayout.SIDE_BY_SIDE)
        assertEquals(3, out.size)
        assertEquals(3, out.map { it.left }.toSet().size)
        out.forEach { assertEquals(1f / 3f, it.width, 1e-4f) }
    }

    @Test
    fun zeroLengthEventIsDrawnTallEnoughToTap() {
        val p = TimelineLayout.layout(listOf(ev(at(10), at(10))), day, OverlapLayout.SIDE_BY_SIDE).single()
        assertEquals(600, p.startMin)
        assertEquals(600 + TimelineLayout.MIN_MINUTES, p.endMin)
        // At the last minutes of the day it is cut at midnight, still with some height.
        val late = TimelineLayout.layout(listOf(ev(at(23, 59), at(23, 59))), day, OverlapLayout.SIDE_BY_SIDE).single()
        assertTrue(late.endMin in late.startMin + 1..24 * 60)
    }

    @Test
    fun zeroLengthEventAtMidnightBelongsToTheDayItStarts() {
        val e = ev(day.plusDays(1).atStartOfDay(), day.plusDays(1).atStartOfDay())
        assertTrue(TimelineLayout.layout(listOf(e), day, OverlapLayout.SIDE_BY_SIDE).isEmpty())
        assertEquals(1, TimelineLayout.layout(listOf(e), day.plusDays(1), OverlapLayout.SIDE_BY_SIDE).size)
    }

    @Test
    fun overnightEventIsCutAtMidnight() {
        val e = ev(at(22), at(2, d = day.plusDays(1)))
        val mon = TimelineLayout.layout(listOf(e), day, OverlapLayout.SIDE_BY_SIDE).single()
        assertEquals(22 * 60, mon.startMin)
        assertEquals(24 * 60, mon.endMin)
        assertFalse(mon.continuesBefore)
        assertTrue(mon.continuesAfter)
        val tue = TimelineLayout.layout(listOf(e), day.plusDays(1), OverlapLayout.SIDE_BY_SIDE).single()
        assertEquals(0, tue.startMin)
        assertEquals(120, tue.endMin)
        assertTrue(tue.continuesBefore)
        assertFalse(tue.continuesAfter)
    }

    @Test
    fun eventLongerThanADayFillsTheDaysBetween() {
        val e = ev(at(22, d = day.minusDays(1)), at(2, d = day.plusDays(1)))
        val p = TimelineLayout.layout(listOf(e), day, OverlapLayout.SIDE_BY_SIDE).single()
        assertEquals(0, p.startMin)
        assertEquals(24 * 60, p.endMin)
        assertTrue(p.continuesBefore && p.continuesAfter)
    }

    @Test
    fun endingAtMidnightDoesNotSpillIntoTheNextDay() {
        val e = ev(at(23), day.plusDays(1).atStartOfDay())
        assertTrue(TimelineLayout.layout(listOf(e), day.plusDays(1), OverlapLayout.SIDE_BY_SIDE).isEmpty())
    }

    @Test
    fun wallClockMinutesOnADaylightSavingDay() {
        // 8 March 2026 skips 02:00 to 03:00 in New York; positions stay on the wall clock, as the hour lines are.
        val dst = LocalDate.of(2026, 3, 8)
        val p = TimelineLayout.layout(listOf(ev(dst.atTime(1, 30), dst.atTime(3, 30))), dst, OverlapLayout.SIDE_BY_SIDE).single()
        assertEquals(90, p.startMin)
        assertEquals(210, p.endMin)
    }

    @Test
    fun endBeforeStartDoesNotBreakLayouts() {
        // On the night the clocks go back, 01:30 (first) to 01:15 (second) reads as an end before the start.
        val e = ev(at(1, 30), at(1, 15))
        val p = TimelineLayout.layout(listOf(e), day, OverlapLayout.SIDE_BY_SIDE).single()
        assertTrue(p.endMin > p.startMin)
        val week = WeekSpanLayout.weekStart(day, DayOfWeek.MONDAY)
        val bars = WeekSpanLayout.layout(listOf(ev(at(23), at(1, d = day.plusDays(1))), ev(day.plusDays(1).atTime(1, 30), day.atTime(23, 0))), week)
        bars.forEach { assertTrue(it.firstCol <= it.lastCol) }
    }

    @Test
    fun collapseKeepsEveryEvent() {
        val list = List(6) { ev(at(9), at(10)) }
        val out = TimelineLayout.layout(list, day, OverlapLayout.COLLAPSE, maxColumns = 3)
        val more = out.single { it.hidden.isNotEmpty() }
        assertEquals(4, more.hidden.size)
        assertEquals(6, out.count { it.hidden.isEmpty() } + more.hidden.size)
    }

    @Test
    fun snapRoundsToTheNearestStep() {
        assertEquals(0, TimelineLayout.snap(7, 15))
        assertEquals(15, TimelineLayout.snap(8, 15))
        assertEquals(-15, TimelineLayout.snap(-8, 15))
    }

    @Test
    fun clockWrapsIntoOneDay() {
        assertEquals("00:00", clock(24 * 60, true))
        assertEquals("23:30", clock(-30, true))
        assertEquals("12 AM", clock(0, false))
        assertEquals("1:05 PM", clock(13 * 60 + 5, false))
    }

    @Test
    fun foldedBarsAreNotShown() {
        // Four one-day events on the first day; three lanes leave two chips and a "+2".
        val list = List(4) { ev(at(9 + it, d = WeekSpanLayout.weekStart(day, DayOfWeek.MONDAY)), at(10 + it, d = WeekSpanLayout.weekStart(day, DayOfWeek.MONDAY))) }
        val bars = WeekSpanLayout.layout(list, WeekSpanLayout.weekStart(day, DayOfWeek.MONDAY))
        val shown = shownBars(bars, 3)
        assertEquals(2, shown.size)
        assertTrue(shown.all { it.lane < 2 })
    }

    @Test
    fun fuzzTimeline() {
        val rnd = Random(20261125)
        repeat(2000) { round ->
            val base = day.atStartOfDay()
            val n = rnd.nextInt(1, 25)
            val list = ArrayList<Instance>()
            repeat(n) {
                val start = when (rnd.nextInt(4)) {
                    0 -> base.plusMinutes(rnd.nextLong(-24 * 60L, 48 * 60L))
                    1 -> base.plusHours(rnd.nextLong(-2L, 26L))
                    2 -> list.randomOrNull(rnd)?.startLocal ?: base.plusMinutes(rnd.nextLong(0, 24 * 60L))
                    else -> list.randomOrNull(rnd)?.endLocal ?: base.plusMinutes(rnd.nextLong(0, 24 * 60L))
                }
                val len = when (rnd.nextInt(6)) {
                    0 -> 0L
                    1 -> rnd.nextLong(1, 20)
                    2 -> rnd.nextLong(20, 180)
                    3 -> 60L
                    4 -> rnd.nextLong(180, 3 * 24 * 60L)
                    else -> -rnd.nextLong(1, 60)
                }
                list += ev(start, start.plusMinutes(len))
            }
            val pieces = TimelineLayout.pieces(list, day)
            for (mode in OverlapLayout.entries) {
                val maxCols = rnd.nextInt(1, 7)
                val out = TimelineLayout.layout(list, day, mode, maxCols)
                val ctx = "round $round, $mode, max $maxCols"
                for (p in out) {
                    assertTrue(ctx, p.left.isFinite() && p.width.isFinite())
                    assertTrue(ctx, p.left >= -1e-4f && p.width > 0f && p.left + p.width <= 1f + 1e-4f)
                    assertTrue(ctx, p.startMin in 0 until 24 * 60)
                    assertTrue(ctx, p.endMin in p.startMin + 1..24 * 60)
                    assertEquals(ctx, day, p.day)
                }
                val drawn = out.count { it.hidden.isEmpty() } + out.sumOf { it.hidden.size }
                assertEquals(ctx, pieces.size, drawn)
                if (mode == OverlapLayout.CASCADE) continue
                for (i in out.indices) for (j in i + 1 until out.size) {
                    val a = out[i]
                    val b = out[j]
                    val inTime = a.startMin < b.endMin && b.startMin < a.endMin
                    val inSpace = a.left < b.left + b.width - 1e-4f && b.left < a.left + a.width - 1e-4f
                    assertFalse("$ctx: $a\n$b", inTime && inSpace)
                }
            }
        }
    }

    @Test
    fun fuzzWeekSpans() {
        val rnd = Random(7)
        val week = WeekSpanLayout.weekStart(day, DayOfWeek.SUNDAY)
        repeat(1000) { round ->
            val list = List(rnd.nextInt(1, 30)) {
                val start = week.atStartOfDay().plusMinutes(rnd.nextLong(-3 * 1440L, 9 * 1440L))
                if (rnd.nextInt(3) == 0) {
                    val d = start.date
                    ev(d.atStartOfDay(), d.plusDays(rnd.nextLong(1, 5)).atStartOfDay(), allDay = true)
                } else {
                    ev(start, start.plusMinutes(rnd.nextLong(-60, 4 * 1440L)))
                }
            }
            val bars = WeekSpanLayout.layout(list, week)
            for (b in bars) assertTrue("round $round", b.firstCol in 0..6 && b.lastCol in b.firstCol..6 && b.lane >= 0)
            for (i in bars.indices) for (j in i + 1 until bars.size) {
                val a = bars[i]
                val b = bars[j]
                assertFalse("round $round: $a / $b", a.lane == b.lane && a.firstCol <= b.lastCol && b.firstCol <= a.lastCol)
            }
            for (lanes in 0..5) {
                val shown = shownBars(bars, lanes)
                assertTrue(shown.all { it.lane < lanes })
            }
        }
    }

    @Test
    fun eventsOutsideTheHoursShownAreFoundForTheirMarks() {
        val placed = TimelineLayout.layout(
            listOf(
                ev(at(5), at(6), "early"),
                // Runs into the first hour: drawn at the top, so not marked.
                ev(at(6, 30), at(7, 30), "into"),
                ev(at(12), at(13), "noon"),
                ev(at(20), at(21), "evening"),
                ev(at(21), at(22), "late"),
            ),
            day, OverlapLayout.SIDE_BY_SIDE,
        )
        val (before, after) = TimelineLayout.outsideHours(placed, firstHour = 7, lastHour = 21)
        assertEquals(listOf("early"), before.map { it.title })
        assertEquals(listOf("late"), after.map { it.title })
        // The whole day shown: nothing to mark.
        val (b2, a2) = TimelineLayout.outsideHours(placed, 0, 24)
        assertTrue(b2.isEmpty() && a2.isEmpty())
    }

    @Test
    fun aFoldedBlockOutsideTheHoursMarksEveryEventInIt() {
        val list = (0 until 5).map { ev(at(22), at(23), "n$it") }
        val placed = TimelineLayout.layout(list, day, OverlapLayout.COLLAPSE, maxColumns = 2)
        val (_, after) = TimelineLayout.outsideHours(placed, 0, 22)
        assertEquals(list.map { it.title }.toSet(), after.map { it.title }.toSet())
        assertEquals(after.size, after.distinctBy { it.key }.size)
    }

    @Test
    fun daysWithinCutsALongEventToTheDaysShown() {
        val years = ev(at(0, d = LocalDate.of(2020, 1, 1)), at(0, d = LocalDate.of(2030, 1, 1)), "decade", allDay = true)
        val r = daysWithin(years, LocalDate.of(2026, 3, 2), LocalDate.of(2026, 4, 5))!!
        assertEquals(LocalDate.of(2026, 3, 2), r.first)
        assertEquals(LocalDate.of(2026, 4, 5), r.last)
        val short = ev(at(9), at(10), "short")
        assertEquals(com.wasimaster.wmcalendar.engine.DayRange.of(day), daysWithin(short, day.minusDays(3), day.plusDays(3)))
        assertEquals(null, daysWithin(short, day.plusDays(1), day.plusDays(3)))
    }
}
