package com.wasimaster.wmcalendar.shared.ui.common

import com.wasimaster.wmsuite.platform.dayName
import com.wasimaster.wmsuite.platform.monthName
import com.wasimaster.wmsuite.platform.regionFirstDayOfWeek
import com.wasimaster.wmsuite.platform.uses24HourClock
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime

/**
 * How the shared app writes days and times, in one place, so every screen says "Tue 3 Dec"
 * and "14:00" the same way. [h24] and [weekStart] come from the settings (`S.timeFormat`,
 * `S.firstDay`): the theme sets [Fmt.config] whenever they change, through [Fmt.configure].
 */
object Fmt {
    data class Config(val h24: Boolean = uses24HourClock(), val weekStart: DayOfWeek = regionFirstDayOfWeek())

    var config: Config = Config()
        private set

    /** [timeFormat] is "system", "12" or "24"; [firstDay] "locale" or a DayOfWeek name. */
    fun configure(timeFormat: String, firstDay: String) {
        config = Config(
            h24 = when (timeFormat) { "24" -> true; "12" -> false; else -> uses24HourClock() },
            weekStart = runCatching { DayOfWeek.valueOf(firstDay) }.getOrElse { regionFirstDayOfWeek() },
        )
    }

    /** "14:00" or "2:00 PM"; "2 PM" when [compact] and on the hour. */
    fun time(t: LocalTime, compact: Boolean = false): String {
        val mm = t.minute.toString().padStart(2, '0')
        if (config.h24) return "${t.hour.toString().padStart(2, '0')}:$mm"
        val h = (t.hour % 12).let { if (it == 0) 12 else it }
        val ap = if (t.hour < 12) "AM" else "PM"
        return if (compact && t.minute == 0) "$h $ap" else "$h:$mm $ap"
    }

    fun time(t: LocalDateTime, compact: Boolean = false): String = time(t.time, compact)

    /** "14–15:30", "2–3:30 PM": a range on one day. */
    fun timeRange(a: LocalTime, b: LocalTime): String = "${time(a, compact = true)} – ${time(b, compact = true)}"

    /** "Tue 3 Dec"; with the year when it is not [thisYear]. */
    fun dayShort(d: LocalDate, thisYear: Int? = null): String =
        "${dayName(d.dayOfWeek, short = true)} ${d.day} ${monthName(d.month, short = true)}" + if (thisYear != null && d.year != thisYear) " ${d.year}" else ""

    /** "Tuesday, 3 December 2026". */
    fun dayLong(d: LocalDate): String = "${dayName(d.dayOfWeek)}, ${d.day} ${monthName(d.month)} ${d.year}"

    /** "December 2026". */
    fun monthYear(d: LocalDate): String = "${monthName(d.month)} ${d.year}"

    /** "Tue 3 Dec, 14:00". */
    fun dayTime(t: LocalDateTime, thisYear: Int? = null): String = "${dayShort(t.date, thisYear)}, ${time(t.time)}"

    /** "1 h 30 min", "45 min", "2 days". */
    fun minutes(total: Long): String = when {
        total >= 1440 && total % 1440 == 0L -> (total / 1440).let { if (it == 1L) "1 day" else "$it days" }
        total >= 60 -> "${total / 60} h" + (total % 60).let { if (it == 0L) "" else " $it min" }
        else -> "$total min"
    }

    /** The seven weekdays in the order the week starts on. */
    fun weekDays(): List<DayOfWeek> = (0 until 7).map { DayOfWeek((config.weekStart.ordinal + it) % 7 + 1) }
}
