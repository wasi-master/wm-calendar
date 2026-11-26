package com.wasimaster.wmcalendar.engine

import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.time.Duration

/**
 * A wake-up alarm set by the day's first event: [lead] before it, never later than [latest],
 * and none on a day with nothing on. Events before [dayBegins] belong to the night before.
 */
object Wake {
    data class Plan(val at: LocalDateTime, val first: Instance)

    /** [zone] is the one the instances' wall times are in: the lead is real time, so across a clock change it is not an hour off. */
    fun plan(day: LocalDate, instances: List<Instance>, lead: Duration, latest: LocalTime, dayBegins: LocalTime = LocalTime.of(4, 0), zone: TimeZone = TimeZone.systemDefault()): Plan? {
        val first = instances.asSequence()
            .filter { !it.allDay && !it.isTask && it.busy && it.status != Status.CANCELLED && it.selfPartstat != Partstat.DECLINED }
            .filter { it.startLocal.toLocalDate() == day && !it.startLocal.toLocalTime().isBefore(dayBegins) }
            .minByOrNull { it.startLocal } ?: return null
        val at = minOf(first.start.minus(lead).atZone(zone).toLocalDateTime(), day.atTime(latest))
        return Plan(maxOf(at, day.atTime(dayBegins)), first)
    }
}
