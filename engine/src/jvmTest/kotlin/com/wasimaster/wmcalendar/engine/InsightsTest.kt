package com.wasimaster.wmcalendar.engine

import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class InsightsTest {
    private var n = 0L
    private fun inst(start: LocalDateTime, minutes: Long, cal: Long = 1, busy: Boolean = true, guests: Int = 0, partstat: Partstat? = null, allDay: Boolean = false, task: Boolean = false, done: Boolean = false): Instance {
        val end = start.plusMinutes(minutes)
        n++
        return Instance(
            key = InstanceKey(n, start), itemId = n, masterId = n, collectionId = cal, title = "e$n", location = "", color = 0,
            allDay = allDay, start = start.toInstant(TimeZone.UTC), end = end.toInstant(TimeZone.UTC), startLocal = start, endLocal = end,
            recurring = false, status = Status.CONFIRMED, busy = busy, isTask = task, done = done, attendeeCount = guests, selfPartstat = partstat,
        )
    }

    @Test fun hoursGoWhereTheyWereSpent() {
        val week = DayRange(LocalDate.of(2026, 11, 23), LocalDate.of(2026, 11, 29))
        val mon = LocalDate.of(2026, 11, 23)
        val r = Insights.report(listOf(
            inst(mon.atTime(9, 30), 90, cal = 1, guests = 3),
            inst(mon.atTime(13, 0), 60, cal = 2),
            inst(mon.plusDays(2).atTime(23, 0), 120, cal = 1), // runs past midnight into Thursday
            inst(mon.atTime(15, 0), 60, busy = false),            // marked free: not counted
            inst(mon.atTime(16, 0), 60, partstat = Partstat.DECLINED),
            inst(mon.plusDays(6).atTime(23, 0), 120),             // clipped at the end of the range
            inst(mon.atStartOfDay(), 1440, allDay = true),
            inst(mon.atTime(8, 0), 0, task = true, done = true),
        ), week)
        assertEquals(90 + 60 + 120 + 60L, r.busyMinutes)
        assertEquals(4, r.events)
        assertEquals(1, r.withGuests)
        assertEquals(1, r.allDay)
        assertEquals(1, r.tasksDone)
        assertEquals(mapOf(1L to 270L, 2L to 60L), r.byCalendar)
        assertEquals(150L, r.byWeekday[DayOfWeek.MONDAY])
        assertEquals(60L, r.byWeekday[DayOfWeek.WEDNESDAY])
        assertEquals(60L, r.byWeekday[DayOfWeek.THURSDAY])
        assertEquals(30L, r.heat[0][9])
        assertEquals(60L, r.heat[0][10])
        assertEquals(mon to 150L, r.busiestDay)
        assertEquals(DayRange(LocalDate.of(2026, 11, 16), LocalDate.of(2026, 11, 22)), Insights.previous(week))
    }
}
