package com.wasimaster.wmcalendar.engine

import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlin.time.Duration

data class Countdown(
    val id: Long = 0,
    val title: String,
    val target: LocalDateTime,
    val allDay: Boolean = true,
    val color: Int,
    val icon: String? = null,
    /** Birthdays and anniversaries: once passed, it counts to the next year's. */
    val yearly: Boolean = false,
    /** The event it follows, if made from one. */
    val itemUid: String? = null,
    val order: Int = 0,
    val showOnWidget: Boolean = true,
)

/** Time to a countdown's date, broken down the way people say it. */
data class Remaining(val past: Boolean, val days: Long, val hours: Long, val minutes: Long, val weeks: Long, val months: Long)

object Countdowns {
    /** The date counted to from [now]: a yearly one rolls to its next anniversary. */
    fun next(c: Countdown, now: LocalDateTime): LocalDateTime {
        if (!c.yearly) return c.target
        val passed = { x: LocalDateTime -> if (c.allDay) x.toLocalDate().isBefore(now.toLocalDate()) else x.isBefore(now) }
        // Counted from the target each time, so a 29 February comes back on leap years.
        var years = 0L
        var t = c.target
        while (passed(t)) t = c.target.plusYears(++years)
        return t
    }

    /** [zone] is the clock [now] and the target are read on: hours count real time, so a clock change between is not an hour off. */
    fun remaining(c: Countdown, now: LocalDateTime, zone: TimeZone = TimeZone.systemDefault()): Remaining {
        val t = next(c, now)
        if (c.allDay) {
            val days = now.toLocalDate().daysBetween(t.toLocalDate())
            val a = minOf(now.toLocalDate(), t.toLocalDate()); val b = maxOf(now.toLocalDate(), t.toLocalDate())
            return Remaining(days < 0, kotlin.math.abs(days), 0, 0, kotlin.math.abs(days) / 7, a.monthsBetween(b))
        }
        // Whole days by the calendar (three days to go is three, clock change or not), and what
        // is left in real time: by wall time the night the clocks change was an hour off.
        val a = minOf(now, t)
        val b = maxOf(now, t)
        var days = wholeDays(a, b)
        fun rest() = Duration.between(a.plusDays(days).atZone(zone).toInstant(), b.atZone(zone).toInstant())
        var rest = rest()
        while (rest.isNegative() && days > 0) { days--; rest = rest() }
        rest = rest.coerceAtLeast(Duration.ZERO)
        days += rest.toDays()
        return Remaining(t.isBefore(now), days, rest.toHours() % 24, rest.toMinutes() % 60, days / 7, wholeMonths(a, b))
    }

    /**
     * The day [b] is counted to from [a], as java.time counts whole days and months between
     * wall times: a day not yet complete by the time of day (10:00 to 09:00 the next day) is
     * not counted.
     */
    private fun endDay(a: LocalDateTime, b: LocalDateTime): LocalDate {
        val end = b.toLocalDate()
        return when {
            end > a.toLocalDate() && b.toLocalTime() < a.toLocalTime() -> end.minusDays(1)
            end < a.toLocalDate() && b.toLocalTime() > a.toLocalTime() -> end.plusDays(1)
            else -> end
        }
    }

    /** ChronoUnit.DAYS.between for wall times. */
    private fun wholeDays(a: LocalDateTime, b: LocalDateTime): Long = a.toLocalDate().daysBetween(endDay(a, b))

    /** ChronoUnit.MONTHS.between for wall times. */
    private fun wholeMonths(a: LocalDateTime, b: LocalDateTime): Long = a.toLocalDate().monthsBetween(endDay(a, b))

    /** Which of yearly countdown's years this is: 30 for a 30th birthday. Null when not yearly. */
    fun yearsAt(c: Countdown, now: LocalDateTime, since: LocalDate?): Int? = if (!c.yearly || since == null) null else next(c, now).year - since.year
}
