package com.wasimaster.wmcalendar.engine

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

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

    fun remaining(c: Countdown, now: LocalDateTime): Remaining {
        val t = next(c, now)
        if (c.allDay) {
            val days = ChronoUnit.DAYS.between(now.toLocalDate(), t.toLocalDate())
            val a = minOf(now.toLocalDate(), t.toLocalDate()); val b = maxOf(now.toLocalDate(), t.toLocalDate())
            return Remaining(days < 0, kotlin.math.abs(days), 0, 0, kotlin.math.abs(days) / 7, ChronoUnit.MONTHS.between(a, b))
        }
        val d = Duration.between(now, t)
        val abs = d.abs()
        return Remaining(d.isNegative, abs.toDays(), abs.toHours() % 24, abs.toMinutes() % 60, abs.toDays() / 7, ChronoUnit.MONTHS.between(minOf(now, t), maxOf(now, t)))
    }

    /** Which of yearly countdown's years this is: 30 for a 30th birthday. Null when not yearly. */
    fun yearsAt(c: Countdown, now: LocalDateTime, since: LocalDate?): Int? = if (!c.yearly || since == null) null else next(c, now).year - since.year
}
