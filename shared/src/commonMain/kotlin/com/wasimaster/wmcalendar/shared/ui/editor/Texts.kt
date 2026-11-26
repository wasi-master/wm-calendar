package com.wasimaster.wmcalendar.shared.ui.editor

import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.shared.ui.common.Fmt
import com.wasimaster.wmsuite.calendar.Freq
import com.wasimaster.wmsuite.calendar.RecurrenceRule
import com.wasimaster.wmsuite.calendar.Until
import com.wasimaster.wmsuite.calendar.WeekdayNum
import com.wasimaster.wmsuite.platform.dayName
import com.wasimaster.wmsuite.platform.monthName
import com.wasimaster.wmsuite.time.Math2
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/** "Tue 3 Dec". */
fun shortDate(d: LocalDate): String = Fmt.dayShort(d)

/** "3 Dec 2026". */
fun mediumDate(d: LocalDate): String = "${d.day} ${monthName(d.month, short = true)} ${d.year}"

/** "3 December". */
fun dayMonth(d: LocalDate): String = "${d.day} ${monthName(d.month)}"

/** "Tuesday 3 December". */
fun weekdayDayMonth(d: LocalDate): String = "${dayName(d.dayOfWeek)} ${d.day} ${monthName(d.month)}"

/** "Tue 24 Nov, 9 AM – 10 AM", or a range of days for whole-day and multi-day events. */
fun timeRange(i: Instance): String = when {
    i.allDay && i.endDay == i.startDay -> shortDate(i.startDay)
    i.allDay -> shortDate(i.startDay) + " – " + shortDate(i.endDay)
    i.endDay == i.startDay -> shortDate(i.startDay) + ", " + Fmt.time(i.startLocal.time) + " – " + Fmt.time(i.endLocal.time)
    else -> shortDate(i.startDay) + ", " + Fmt.time(i.startLocal.time) + " – " + shortDate(i.endLocal.date) + ", " + Fmt.time(i.endLocal.time)
}

/** A reminder in words. All-day events count from midnight, so -540 reads as "the day before at 9". */
fun alarmLabel(minutes: Int, allDay: Boolean): String = when {
    allDay -> {
        // Whole days count from midnight at the start: 900 is 15 hours before, the day before at 9:00.
        val days = Math2.floorDiv(minutes + 1439, 1440)
        val at = clockText(days * 1440 - minutes)
        when (days) {
            0 -> "On the day at $at"
            1 -> "The day before at $at"
            else -> "$days days before at $at"
        }
    }
    minutes == 0 -> "At the start"
    minutes == 1440 -> "1 day before"
    minutes % 1440 == 0 -> "${minutes / 1440} days before"
    minutes % 60 == 0 -> "${minutes / 60} h before"
    else -> "$minutes min before"
}

private fun ordinalWord(n: Int) = when (n) {
    1 -> "first"
    2 -> "second"
    3 -> "third"
    4 -> "fourth"
    else -> "last"
}

private val WEEKDAYS = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)

/** A series' rules in plain words. Rules too unusual to say simply fall back to their text. */
fun describeRules(item: Item): String = item.rules.joinToString("; ") { describe(it, item.start.date) }

fun describe(r: RecurrenceRule, start: LocalDate): String {
    val every = when {
        r.freq == Freq.DAILY && r.interval == 1 && r.byDay.isEmpty() -> "Every day"
        r.freq == Freq.WEEKLY && r.interval == 1 && r.byDay.map { it.day }.toSet() == WEEKDAYS -> "Every weekday"
        r.freq == Freq.WEEKLY -> {
            val days = r.byDay.ifEmpty { listOf(WeekdayNum(0, start.dayOfWeek)) }.joinToString(", ") { dayName(it.day) }
            if (r.interval > 1) "Every ${r.interval} weeks, $days" else "Every week on $days"
        }
        r.freq == Freq.MONTHLY && r.byDay.size == 1 && r.byDay[0].ordinal != 0 -> "Every month on the ${ordinalWord(r.byDay[0].ordinal)} ${dayName(r.byDay[0].day)}"
        r.freq == Freq.MONTHLY && r.byDay.isEmpty() -> "Every month on day ${r.byMonthDay.firstOrNull() ?: start.day}"
        r.freq == Freq.YEARLY && r.byDay.isEmpty() -> "Every year on ${dayMonth(start)}"
        r.freq == Freq.DAILY -> "Every ${r.interval} days"
        else -> r.toString()
    }
    val withInterval = if (r.interval > 1 && (r.freq == Freq.MONTHLY || r.freq == Freq.YEARLY)) {
        "Every ${r.interval} ${if (r.freq == Freq.MONTHLY) "month" else "year"}s · $every"
    } else every
    val end = when (val u = r.until) {
        null -> r.count?.let { "After $it times" }
        is Until.OnDate -> "On " + mediumDate(u.date)
        is Until.Floating -> "On " + mediumDate(u.dateTime.date)
        is Until.AtInstant -> "On " + mediumDate(u.instant.toLocalDateTime(TimeZone.currentSystemDefault()).date)
    }
    return if (end != null) "$withInterval, ${end.replaceFirstChar { it.lowercase() }}" else withInterval
}
