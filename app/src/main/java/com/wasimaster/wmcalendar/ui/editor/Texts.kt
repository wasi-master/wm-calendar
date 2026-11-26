package com.wasimaster.wmcalendar.ui.editor

import android.content.Context
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.ui.grids.clock
import com.wasimaster.wmsuite.calendar.Freq
import com.wasimaster.wmsuite.calendar.RecurrenceRule
import com.wasimaster.wmsuite.calendar.Until
import com.wasimaster.wmsuite.time.atZone
import com.wasimaster.wmsuite.time.toLocalDate
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toJavaDayOfWeek
import kotlinx.datetime.toJavaLocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

/** Where an editor opens: on an occurrence of an existing event, or on a new one. */
sealed interface EditorTarget {
    fun route(): String

    data class Existing(val masterId: Long, val occurrence: kotlinx.datetime.LocalDateTime) : EditorTarget {
        override fun route() = "editor?master=$masterId&occ=$occurrence"
    }

    data class New(val start: kotlinx.datetime.LocalDateTime?, val end: kotlinx.datetime.LocalDateTime?, val allDay: Boolean, val prefill: Boolean = false) : EditorTarget {
        override fun route() = "editor?" + listOfNotNull(start?.let { "start=$it" }, end?.let { "end=$it" }, "allDay=$allDay", if (prefill) "prefill=true" else null).joinToString("&")
    }
}

private val dayFormat get() = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(Locale.getDefault())
private val fullFormat get() = DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault())

fun shortDate(d: LocalDate): String = d.toJavaLocalDate().format(fullFormat)

/** "Tue 24 Nov, 9 AM – 10 AM", or a range of days for whole-day and multi-day events. */
fun timeRange(i: Instance, use24: Boolean): String = when {
    i.allDay && i.endDay == i.startDay -> shortDate(i.startDay)
    i.allDay -> shortDate(i.startDay) + " – " + shortDate(i.endDay)
    i.endDay == i.startDay -> shortDate(i.startDay) + ", " + clock(i.startLocal.hour * 60 + i.startLocal.minute, use24) + " – " + clock(i.endLocal.hour * 60 + i.endLocal.minute, use24)
    else -> shortDate(i.startDay) + ", " + clock(i.startLocal.hour * 60 + i.startLocal.minute, use24) + " – " + shortDate(i.endLocal.toLocalDate()) + ", " + clock(i.endLocal.hour * 60 + i.endLocal.minute, use24)
}

/** A reminder in words. All-day events count from midnight, so -540 reads as "the day before at 9". */
fun alarmLabel(context: Context, minutes: Int, allDay: Boolean): String = when {
    allDay -> {
        // Whole days count from midnight at the start: 900 is 15 hours before, the day before at 9:00.
        val days = Math.floorDiv(minutes + 1439, 1440)
        val at = clock(days * 1440 - minutes, android.text.format.DateFormat.is24HourFormat(context))
        when (days) {
            0 -> context.getString(R.string.allday_same, at)
            1 -> context.getString(R.string.allday_before, at)
            else -> context.getString(R.string.allday_days, days, at)
        }
    }
    minutes == 0 -> context.getString(R.string.at_start)
    minutes == 1440 -> context.getString(R.string.one_day_before)
    minutes % 1440 == 0 -> context.getString(R.string.days_before, minutes / 1440)
    minutes % 60 == 0 -> context.getString(R.string.hours_before, minutes / 60)
    else -> context.getString(R.string.minutes_before, minutes)
}

private fun ordinalWord(context: Context, n: Int) = when (n) {
    1 -> context.getString(R.string.ordinal_1)
    2 -> context.getString(R.string.ordinal_2)
    3 -> context.getString(R.string.ordinal_3)
    4 -> context.getString(R.string.ordinal_4)
    else -> context.getString(R.string.ordinal_last)
}

private fun dayName(d: DayOfWeek) = d.toJavaDayOfWeek().getDisplayName(TextStyle.FULL, Locale.getDefault())

/** A series' rules in plain words. Rules too unusual to say simply fall back to their text. */
fun describeRules(context: Context, item: Item): String = item.rules.joinToString("; ") { describe(context, it, item.start.date) }

fun describe(context: Context, r: RecurrenceRule, start: LocalDate): String {
    val every = when {
        r.freq == Freq.DAILY && r.interval == 1 && r.byDay.isEmpty() -> context.getString(R.string.repeat_daily)
        r.freq == Freq.WEEKLY && r.interval == 1 && r.byDay.map { it.day }.toSet() == setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY) ->
            context.getString(R.string.repeat_weekdays)
        r.freq == Freq.WEEKLY -> {
            val days = r.byDay.ifEmpty { listOf(com.wasimaster.wmsuite.calendar.WeekdayNum(0, start.dayOfWeek)) }.joinToString(", ") { dayName(it.day) }
            val base = context.getString(R.string.repeat_weekly, days)
            if (r.interval > 1) "${context.getString(R.string.repeat_every)} ${r.interval} ${context.getString(R.string.freq_week)}s, $days" else base
        }
        r.freq == Freq.MONTHLY && r.byDay.size == 1 && r.byDay[0].ordinal != 0 ->
            context.getString(R.string.repeat_monthly_nth, ordinalWord(context, r.byDay[0].ordinal), dayName(r.byDay[0].day))
        r.freq == Freq.MONTHLY && r.byDay.isEmpty() -> context.getString(R.string.repeat_monthly_day, r.byMonthDay.firstOrNull() ?: start.day)
        r.freq == Freq.YEARLY && r.byDay.isEmpty() -> context.getString(R.string.repeat_yearly, start.toJavaLocalDate().format(DateTimeFormatter.ofPattern("d MMMM", Locale.getDefault())))
        r.freq == Freq.DAILY -> "${context.getString(R.string.repeat_every)} ${r.interval} ${context.getString(R.string.freq_day)}s"
        else -> r.toString()
    }
    val withInterval = if (r.interval > 1 && r.freq in setOf(Freq.MONTHLY, Freq.YEARLY)) {
        "${context.getString(R.string.repeat_every)} ${r.interval} ${context.getString(if (r.freq == Freq.MONTHLY) R.string.freq_month else R.string.freq_year)}s · $every"
    } else every
    val end = when (val u = r.until) {
        null -> r.count?.let { context.getString(R.string.repeat_after, it) }
        is Until.OnDate -> context.getString(R.string.repeat_until, u.date.toJavaLocalDate().format(dayFormat))
        is Until.Floating -> context.getString(R.string.repeat_until, u.dateTime.date.toJavaLocalDate().format(dayFormat))
        is Until.AtInstant -> context.getString(R.string.repeat_until, u.instant.atZone(TimeZone.currentSystemDefault()).toLocalDate().toJavaLocalDate().format(dayFormat))
    }
    return if (end != null) "$withInterval, ${end.replaceFirstChar { it.lowercase() }}" else withInterval
}
