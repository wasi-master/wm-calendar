package com.wasimaster.wmcalendar.shared.ui.calendar

import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.shared.ui.grids.clock
import com.wasimaster.wmsuite.calendar.Freq
import com.wasimaster.wmsuite.calendar.RecurrenceRule
import com.wasimaster.wmsuite.calendar.Until
import com.wasimaster.wmsuite.platform.dayName
import com.wasimaster.wmsuite.platform.monthName
import com.wasimaster.wmsuite.time.atTime
import com.wasimaster.wmsuite.time.plusMinutes
import com.wasimaster.wmsuite.time.withNano
import com.wasimaster.wmsuite.time.withSecond
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.YearMonth
import kotlinx.datetime.toLocalDateTime

/** "Tuesday, 24 November": a date the long way, in the person's language. */
fun longDate(d: LocalDate): String = "${dayName(d.dayOfWeek)}, ${d.day} ${monthName(d.month)}"

/** "Tue 24 Nov", with the year when it is not this one. */
internal fun shortDate(d: LocalDate, thisYear: Int? = null): String =
    "${dayName(d.dayOfWeek, short = true)} ${d.day} ${monthName(d.month, short = true)}" + if (thisYear != null && thisYear != d.year) " ${d.year}" else ""

/** "November" in this year, "November 2027" in any other. */
fun monthTitle(m: YearMonth, today: LocalDate): String {
    val name = monthName(m.month).replaceFirstChar { it.titlecase() }
    return if (m.year == today.year) name else "$name ${m.year}"
}

/** The next quarter hour on [day] if it is today, else 9:00 on that day. */
fun nextSlot(day: LocalDate, now: LocalDateTime): LocalDateTime =
    if (day == now.date) now.withSecond(0).withNano(0).plusMinutes((15 - now.minute % 15).toLong()) else day.atTime(9, 0)

/** When an occurrence is, in one line: "Tue 24 Nov, 9 AM – 10 AM". */
internal fun timeRange(i: Instance, use24: Boolean): String = when {
    i.allDay && i.endDay == i.startDay -> shortDate(i.startDay)
    i.allDay -> shortDate(i.startDay) + " – " + shortDate(i.endDay)
    i.endDay == i.startDay -> shortDate(i.startDay) + ", " + clock(i.startLocal.hour * 60 + i.startLocal.minute, use24) + " – " + clock(i.endLocal.hour * 60 + i.endLocal.minute, use24)
    else -> shortDate(i.startDay) + ", " + clock(i.startLocal.hour * 60 + i.startLocal.minute, use24) + " – " + shortDate(i.endLocal.date) + ", " + clock(i.endLocal.hour * 60 + i.endLocal.minute, use24)
}

/** A reminder in words. All-day events count from midnight, so -540 reads as "On the day at 9 AM". */
internal fun alarmLabel(minutes: Int, allDay: Boolean, use24: Boolean): String = when {
    allDay -> {
        // Whole days count from midnight at the start: 900 is 15 hours before, the day before at 9:00.
        val days = (minutes + 1439).floorDiv(1440)
        val at = clock(days * 1440 - minutes, use24)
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

private fun days(list: List<DayOfWeek>) = list.joinToString(", ") { dayName(it) }

/** How a series repeats, in words: "Every week on Monday, Wednesday; after 10 times". */
internal fun describeRules(item: Item, zone: TimeZone): String = item.rules.joinToString("; ") { describe(it, item.start.date, zone) }

internal fun describe(r: RecurrenceRule, start: LocalDate, zone: TimeZone): String {
    val weekdays = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)
    val every = when {
        r.freq == Freq.DAILY && r.interval == 1 && r.byDay.isEmpty() -> "Every day"
        r.freq == Freq.WEEKLY && r.interval == 1 && r.byDay.map { it.day }.toSet() == weekdays -> "Every weekday"
        r.freq == Freq.WEEKLY -> {
            val on = days(r.byDay.map { it.day }.ifEmpty { listOf(start.dayOfWeek) })
            if (r.interval > 1) "Every ${r.interval} weeks, $on" else "Every week on $on"
        }
        r.freq == Freq.MONTHLY && r.byDay.size == 1 && r.byDay[0].ordinal != 0 ->
            "Every month on the ${ordinalWord(r.byDay[0].ordinal)} ${dayName(r.byDay[0].day)}"
        r.freq == Freq.MONTHLY && r.byDay.isEmpty() -> "Every month on day ${r.byMonthDay.firstOrNull() ?: start.day}"
        r.freq == Freq.YEARLY && r.byDay.isEmpty() -> "Every year on ${start.day} ${monthName(start.month)}"
        r.freq == Freq.DAILY -> "Every ${r.interval} days"
        else -> r.freq.name.lowercase().replaceFirstChar { it.titlecase() }
    }
    val withInterval = if (r.interval > 1 && (r.freq == Freq.MONTHLY || r.freq == Freq.YEARLY)) {
        "Every ${r.interval} ${if (r.freq == Freq.MONTHLY) "months" else "years"} · $every"
    } else every
    val end = when (val u = r.until) {
        null -> r.count?.let { "After $it times" }
        is Until.OnDate -> "On ${shortDate(u.date, 0)}"
        is Until.Floating -> "On ${shortDate(u.dateTime.date, 0)}"
        is Until.AtInstant -> "On ${shortDate(u.instant.toLocalDateTime(zone).date, 0)}"
    }
    return if (end == null) withInterval else "$withInterval; $end"
}
