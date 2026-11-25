package com.wasimaster.wmcalendar.ui.grids

import androidx.compose.runtime.saveable.SaverScope
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.engine.InstanceKey
import com.wasimaster.wmcalendar.engine.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.random.Random

/** Layouts on the days the clocks change, "+N" in the month, and the grid's saved state. */
class GridPropertiesTest {
    private var nextId = 1L

    private fun ev(start: LocalDateTime, end: LocalDateTime, allDay: Boolean = false, startI: Instant = start.toInstant(ZoneOffset.UTC), endI: Instant = end.toInstant(ZoneOffset.UTC)): Instance {
        val id = nextId++
        return Instance(
            key = InstanceKey(id, start), itemId = id, masterId = id, collectionId = 1, title = "e$id", location = "",
            color = 0xFF3366CC.toInt(), allDay = allDay, start = startI, end = endI, startLocal = start, endLocal = end,
            recurring = false, status = Status.CONFIRMED, busy = true,
        )
    }

    /** Days in 2026 when [zone] moves its clocks: a 23-hour or a 25-hour day (or 23.5 and 24.5 on Lord Howe). */
    private fun changeDays(zone: ZoneId): List<LocalDate> {
        var t = zone.rules.nextTransition(Instant.parse("2026-01-01T00:00:00Z"))
        val out = ArrayList<LocalDate>()
        while (t != null && t.instant < Instant.parse("2027-01-01T00:00:00Z")) {
            out += t.dateTimeBefore.toLocalDate()
            out += t.dateTimeAfter.toLocalDate()
            t = zone.rules.nextTransition(t.instant)
        }
        // Only the days that are really short or long: a change at midnight leaves one of the two dates a plain day.
        return out.distinct().filter { d -> Duration.between(d.atStartOfDay(zone), d.plusDays(1).atStartOfDay(zone)).toMinutes() != 24 * 60L }
    }

    @Test
    fun layoutsHoldOnDaysTheClocksChange() {
        val zones = listOf("America/New_York", "Europe/London", "Australia/Lord_Howe", "America/Havana", "America/Santiago", "Asia/Beirut").map(ZoneId::of)
        val rnd = Random(2026_11_25)
        val days = zones.associateWith { changeDays(it) }
        assertTrue(days.values.sumOf { it.size } >= 10)
        for (zone in zones) for (day in days.getValue(zone)) {
            val dayStart = day.atStartOfDay(zone).toInstant()
            repeat(150) { round ->
                val list = List(rnd.nextInt(1, 20)) {
                    // Instants around the change, seen on the wall clock, as the engine hands them over.
                    val s = dayStart.plusSeconds(rnd.nextLong(-6 * 3600L, 30 * 3600L) / 300 * 300)
                    val e = s.plusSeconds(listOf(0L, 15 * 60L, 3600L, 90 * 60L, 5 * 3600L, 26 * 3600L)[rnd.nextInt(6)])
                    ev(LocalDateTime.ofInstant(s, zone), LocalDateTime.ofInstant(e, zone), startI = s, endI = e)
                }
                val ctx = "$zone $day round $round"
                val pieces = TimelineLayout.pieces(list, day)
                for (mode in OverlapLayout.entries) {
                    val out = TimelineLayout.layout(list, day, mode, 3)
                    assertEquals(ctx, pieces.size, out.count { it.hidden.isEmpty() } + out.sumOf { it.hidden.size })
                    for (p in out) {
                        assertTrue(ctx, p.startMin in 0 until 24 * 60 && p.endMin in p.startMin + 1..24 * 60)
                        assertTrue(ctx, p.left >= -1e-4f && p.width > 0f && p.left + p.width <= 1f + 1e-4f)
                    }
                    if (mode == OverlapLayout.CASCADE) continue
                    for (i in out.indices) for (j in i + 1 until out.size) {
                        val a = out[i]
                        val b = out[j]
                        val inTime = a.startMin < b.endMin && b.startMin < a.endMin
                        val inSpace = a.left < b.left + b.width - 1e-4f && b.left < a.left + a.width - 1e-4f
                        assertFalse("$ctx $mode: $a / $b", inTime && inSpace)
                    }
                }
                // The week around it: every event that touches it gets exactly one bar, and no two share a cell.
                val week = WeekSpanLayout.weekStart(day, DayOfWeek.MONDAY)
                val bars = WeekSpanLayout.layout(list, week)
                val touching = list.filter { !it.endDay.isBefore(week) && !it.startDay.isAfter(week.plusDays(6)) }
                assertEquals(ctx, touching.map { it.key }.toSet(), bars.map { it.instance.key }.toSet())
                assertEquals(ctx, touching.size, bars.size)
                for (i in bars.indices) for (j in i + 1 until bars.size) {
                    val a = bars[i]
                    val b = bars[j]
                    assertFalse(ctx, a.lane == b.lane && a.firstCol <= b.lastCol && b.firstCol <= a.lastCol)
                }
            }
        }
    }

    @Test
    fun monthPlusNNeverSitsOnAChip() {
        // Where a day ends in "+N", its last lane holds no chip: the words and a tap there are the "+N"'s alone.
        val rnd = Random(11)
        val week = LocalDate.of(2026, 11, 23)
        repeat(1500) { round ->
            val list = List(rnd.nextInt(1, 25)) {
                val d = week.plusDays(rnd.nextLong(-2, 8))
                if (rnd.nextBoolean()) ev(d.atStartOfDay(), d.plusDays(rnd.nextLong(1, 6)).atStartOfDay(), allDay = true)
                else d.atTime(rnd.nextInt(24), 0).let { ev(it, it.plusMinutes(rnd.nextLong(0, 3000))) }
            }
            val bars = WeekSpanLayout.layout(list, week)
            for (lanes in 1..5) {
                val shown = shownBars(bars, lanes)
                for (col in 0 until 7) {
                    val hidden = bars.count { b -> col in b.firstCol..b.lastCol && shown.none { it === b } }
                    assertEquals("round $round lanes $lanes col $col", hidden > 0, foldsInto(bars, lanes, col))
                    if (hidden > 0) assertTrue("round $round lanes $lanes col $col", shown.none { it.lane == lanes - 1 && col in it.firstCol..it.lastCol })
                }
                // Every event of the week is a chip or counted in a "+N" on each day it covers.
                for (b in bars) assertTrue(shown.any { it === b } || (b.firstCol..b.lastCol).all { foldsInto(bars, lanes, it) })
            }
        }
    }

    @Test
    fun gridStateSurvivesSaving() {
        val s = TimeGridState(LocalDate.of(2026, 3, 8), 3, 90f, 7f)
        s.hourHeightDp = 133f
        s.scrollY = 456f
        val saved = with(TimeGridState.Saver) { SaverScope { true }.save(s) }!!
        val r = TimeGridState.Saver.restore(saved)!!
        assertEquals(s.position.value, r.position.value, 0f)
        assertEquals(3f, r.daysVisible.value, 0f)
        assertEquals(133f, r.hourHeightDp, 0f)
        assertEquals(456f, r.scrollY, 0f)
        assertEquals(7f, r.scrollToHour, 0f)
        assertEquals(LocalDate.of(2026, 3, 8), r.leftDay)
    }
}
