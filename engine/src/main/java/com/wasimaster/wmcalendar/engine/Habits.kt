package com.wasimaster.wmcalendar.engine

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters

/** How often a habit is meant to happen. */
sealed interface HabitSchedule {
    data object Daily : HabitSchedule
    data class OnDays(val days: Set<DayOfWeek>) : HabitSchedule
    data class PerWeek(val times: Int) : HabitSchedule

    fun encode(): String = when (this) {
        Daily -> "daily"
        is OnDays -> "days:" + days.sorted().joinToString(",") { it.value.toString() }
        is PerWeek -> "week:$times"
    }

    companion object {
        fun decode(s: String): HabitSchedule = when {
            s.startsWith("days:") -> OnDays(s.removePrefix("days:").split(",").mapNotNull { it.toIntOrNull()?.takeIf { d -> d in 1..7 }?.let(DayOfWeek::of) }.toSet().ifEmpty { DayOfWeek.entries.toSet() })
            s.startsWith("week:") -> PerWeek(s.removePrefix("week:").toIntOrNull()?.coerceIn(1, 7) ?: 3)
            else -> Daily
        }
    }
}

data class Habit(
    val id: Long = 0,
    val name: String,
    val icon: String? = null,
    val color: Int,
    val schedule: HabitSchedule = HabitSchedule.Daily,
    /** Check-ins that make a day count: 1 for most, 8 for glasses of water. */
    val target: Int = 1,
    val remindAt: LocalTime? = null,
    val archived: Boolean = false,
    val order: Int = 0,
    val created: LocalDate,
)

/** A run of periods kept: days for daily habits and set weekdays, weeks for "n times a week". */
data class Streak(val length: Int, val inWeeks: Boolean)

object Habits {
    /** Streak lengths that are marked when reached, once each. */
    val MILESTONES = listOf(7, 14, 21, 30, 50, 100, 150, 200, 365, 500, 1000)

    fun isDue(h: Habit, day: LocalDate): Boolean = when (val s = h.schedule) {
        HabitSchedule.Daily, is HabitSchedule.PerWeek -> true
        is HabitSchedule.OnDays -> day.dayOfWeek in s.days
    }

    fun met(h: Habit, log: Map<LocalDate, Int>, day: LocalDate) = (log[day] ?: 0) >= h.target

    private fun weekStart(d: LocalDate, first: DayOfWeek) = d.with(TemporalAdjusters.previousOrSame(first))

    private fun weekMet(h: HabitSchedule.PerWeek, habit: Habit, log: Map<LocalDate, Int>, start: LocalDate) =
        (0 until 7).count { met(habit, log, start.plusDays(it.toLong())) } >= h.times

    /**
     * The current streak. Today (or this week) still open does not break it: a habit done
     * every day up to yesterday has a streak even before today's check-in.
     */
    fun streak(h: Habit, log: Map<LocalDate, Int>, today: LocalDate, firstDay: DayOfWeek = DayOfWeek.MONDAY): Streak {
        val s = h.schedule
        if (s is HabitSchedule.PerWeek) {
            var w = weekStart(today, firstDay)
            var n = 0
            if (weekMet(s, h, log, w)) n++
            w = w.minusWeeks(1)
            while (!w.isBefore(weekStart(h.created, firstDay)) && weekMet(s, h, log, w)) { n++; w = w.minusWeeks(1) }
            return Streak(n, inWeeks = true)
        }
        var d = today
        var n = 0
        if (isDue(h, d)) { if (met(h, log, d)) n++ }
        d = d.minusDays(1)
        while (!d.isBefore(h.created)) {
            if (isDue(h, d)) { if (met(h, log, d)) n++ else break }
            d = d.minusDays(1)
        }
        return Streak(n, inWeeks = false)
    }

    /** The longest streak there has been. */
    fun best(h: Habit, log: Map<LocalDate, Int>, today: LocalDate, firstDay: DayOfWeek = DayOfWeek.MONDAY): Int {
        val s = h.schedule
        var best = 0; var run = 0
        if (s is HabitSchedule.PerWeek) {
            var w = weekStart(h.created, firstDay)
            while (!w.isAfter(today)) {
                if (weekMet(s, h, log, w)) { run++; best = maxOf(best, run) } else if (w.plusDays(6).isBefore(today)) run = 0
                w = w.plusWeeks(1)
            }
            return best
        }
        var d = h.created
        while (!d.isAfter(today)) {
            if (isDue(h, d)) {
                if (met(h, log, d)) { run++; best = maxOf(best, run) } else if (d != today) run = 0
            }
            d = d.plusDays(1)
        }
        return best
    }

    /** Share of the due days in [from]..[to] that were met, 0 to 1. */
    fun rate(h: Habit, log: Map<LocalDate, Int>, from: LocalDate, to: LocalDate): Float {
        var due = 0; var done = 0
        var d = maxOf(from, h.created)
        while (!d.isAfter(to)) {
            if (isDue(h, d)) { due++; if (met(h, log, d)) done++ }
            d = d.plusDays(1)
        }
        if (h.schedule is HabitSchedule.PerWeek) {
            val weeks = ((java.time.temporal.ChronoUnit.DAYS.between(maxOf(from, h.created), to) + 1) / 7.0).coerceAtLeast(1.0)
            return (done / ((h.schedule as HabitSchedule.PerWeek).times * weeks)).toFloat().coerceIn(0f, 1f)
        }
        return if (due == 0) 0f else done.toFloat() / due
    }

    /** The milestone crossed going from streak [before] to [after], if one was. */
    fun milestone(before: Int, after: Int): Int? = MILESTONES.firstOrNull { it in (before + 1)..after }
}
