package com.wasimaster.wmcalendar.engine

import com.wasimaster.wmsuite.calendar.Freq
import com.wasimaster.wmsuite.calendar.RecurrenceRule
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.DayOfWeek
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
import kotlin.time.Instant

class TasksHabitsTest {
    private val today = LocalDate.of(2026, 11, 23) // a Monday
    private val now = Instant.parse("2026-11-23T05:00:00Z")

    @Test fun tasksFallIntoTheirGroups() {
        fun t(day: LocalDate?) = Tasks.new(1, "x", day, today = today)
        assertEquals(Tasks.Group.OVERDUE, Tasks.group(t(today.minusDays(1)), today))
        assertEquals(Tasks.Group.TODAY, Tasks.group(t(today), today))
        assertEquals(Tasks.Group.TOMORROW, Tasks.group(t(today.plusDays(1)), today))
        assertEquals(Tasks.Group.WEEK, Tasks.group(t(today.plusDays(5)), today))
        assertEquals(Tasks.Group.LATER, Tasks.group(t(today.plusDays(30)), today))
        assertEquals(Tasks.Group.SOMEDAY, Tasks.group(t(null), today))
        assertEquals(Tasks.Group.DONE, Tasks.group(Tasks.complete(t(today), now), today))
        assertNull(Tasks.whenOf(t(null)))
    }

    @Test fun aRepeatingTaskMovesOnUntilItsLast() {
        val weekly = Tasks.new(1, "Bins", today, today = today).copy(rules = listOf(RecurrenceRule(Freq.WEEKLY, count = 2)))
        val next = Tasks.complete(weekly, now)
        assertFalse(next.isDone)
        assertEquals(today.plusWeeks(1), next.due!!.date)
        assertEquals(today.plusWeeks(1), next.start.date)
        val last = Tasks.complete(next, now)
        assertTrue(last.isDone)
    }

    @Test fun anUndatedTaskIsNotOnAnyDay() {
        val c = Collection(id = 1, accountId = 1, source = SourceKind.LOCAL, name = "Tasks", color = 0, type = CollectionType.TASKS)
        val t = Tasks.new(1, "Someday", null, today = today).copy(id = 5)
        assertTrue(Expansion.occurrences(t, emptyList(), DayRange(today.minusDays(3), today.plusDays(3)), TimeZone.UTC, c).isEmpty())
        val dated = Tasks.withDate(t, today, LocalTime.of(9, 0), null, today)
        assertEquals(1, Expansion.occurrences(dated, emptyList(), DayRange(today, today), TimeZone.UTC, c).size)
        assertTrue(Tasks.NO_DATE !in dated.extra)
    }

    @Test fun priorityThenDateOrder() {
        val a = Tasks.new(1, "a", today.plusDays(2), today = today)
        val b = Tasks.new(1, "b", today, today = today)
        val c = Tasks.new(1, "c", null, today = today, priority = 1)
        assertEquals(listOf("c", "b", "a"), listOf(a, b, c).sortedWith(Tasks.order).map { it.title })
    }

    private val daily = Habit(id = 1, name = "Walk", color = 0, created = today.minusDays(30))

    @Test fun anOpenTodayDoesNotBreakAStreak() {
        val log = (1..5).associate { today.minusDays(it.toLong()) to 1 }
        assertEquals(5, Habits.streak(daily, log, today).length)
        assertEquals(6, Habits.streak(daily, log + (today to 1), today).length)
        // A missed day ends it.
        assertEquals(2, Habits.streak(daily, log - today.minusDays(3), today).length)
        assertEquals(5, Habits.best(daily, log, today))
    }

    @Test fun daysOffTheScheduleAreSkipped() {
        val weekdays = daily.copy(schedule = HabitSchedule.OnDays(setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY)))
        // Fri 20th, Wed 18th, Mon 16th done; the weekend between does not count against it.
        val log = mapOf(LocalDate.of(2026, 11, 20) to 1, LocalDate.of(2026, 11, 18) to 1, LocalDate.of(2026, 11, 16) to 1)
        assertEquals(3, Habits.streak(weekdays, log, today).length)
        assertEquals("days:1,3,5", weekdays.schedule.encode())
        assertEquals(weekdays.schedule, HabitSchedule.decode("days:1,3,5"))
    }

    @Test fun timesPerWeekCountsWeeks() {
        val gym = daily.copy(schedule = HabitSchedule.PerWeek(2))
        val log = listOf(9, 11, 16, 19).associate { LocalDate.of(2026, 11, it) to 1 }
        val s = Habits.streak(gym, log, today)
        assertTrue(s.inWeeks)
        assertEquals(2, s.length)
    }

    @Test fun aTargetAboveOneNeedsThatMany() {
        val water = daily.copy(target = 8)
        assertEquals(0, Habits.streak(water, mapOf(today.minusDays(1) to 5), today).length)
        assertEquals(1, Habits.streak(water, mapOf(today.minusDays(1) to 8), today).length)
    }

    @Test fun milestonesAreCrossedOnce() {
        assertEquals(7, Habits.milestone(6, 7))
        assertNull(Habits.milestone(7, 8))
        assertEquals(100, Habits.milestone(99, 100))
    }

    @Test fun countdownsRollYearly() {
        val bday = Countdown(title = "Birthday", target = LocalDateTime.of(2000, 3, 1, 0, 0), color = 0, yearly = true)
        val n = LocalDateTime.of(2026, 11, 23, 10, 0)
        assertEquals(LocalDate.of(2027, 3, 1), Countdowns.next(bday, n).toLocalDate())
        assertEquals(98, Countdowns.remaining(bday, n).days)
        val trip = Countdown(title = "Trip", target = LocalDateTime.of(2026, 11, 24, 18, 30), allDay = false, color = 0)
        val r = Countdowns.remaining(trip, n)
        assertEquals(1L to 8L, r.days to r.hours)
        assertEquals(30, r.minutes)
        assertTrue(Countdowns.remaining(trip.copy(target = LocalDateTime.of(2026, 11, 1, 0, 0)), n).past)
    }
}

class PlannerTest {
    private fun t(h: Int, m: Int = 0) = LocalDateTime.of(2026, 11, 23, h, m)

    @Test fun gapsAreTheTimeBetweenEvents() {
        val busy = listOf(t(9) to t(10), t(9, 30) to t(11), t(13) to t(14))
        val g = Planner.gaps(busy, t(8), t(17))
        assertEquals(listOf(t(8) to t(9), t(11) to t(13), t(14) to t(17)), g.map { it.start to it.end })
    }

    @Test fun tasksFillTheFirstRoomThatFits() {
        val gaps = Planner.gaps(listOf(t(9) to t(10, 10)), t(8, 40), t(12))
        val placed = Planner.fit(listOf(1L to Duration.ofMinutes(30), 2L to Duration.ofMinutes(60), 3L to Duration.ofMinutes(90)), gaps)
        assertEquals(t(10, 15), placed[1])
        assertEquals(t(10, 45), placed[2])
        assertNull(placed[3])
        assertEquals(t(8, 45), Planner.fit(listOf(9L to Duration.ofMinutes(15)), gaps)[9])
    }
}
