package com.wasimaster.wmcalendar.engine

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * A wake-up alarm set by the day's first event: [lead] before it, never later than [latest],
 * and none on a day with nothing on. Events before [dayBegins] belong to the night before.
 */
object Wake {
    data class Plan(val at: LocalDateTime, val first: Instance)

    fun plan(day: LocalDate, instances: List<Instance>, lead: Duration, latest: LocalTime, dayBegins: LocalTime = LocalTime.of(4, 0)): Plan? {
        val first = instances.asSequence()
            .filter { !it.allDay && !it.isTask && it.busy && it.status != Status.CANCELLED && it.selfPartstat != Partstat.DECLINED }
            .filter { it.startLocal.toLocalDate() == day && !it.startLocal.toLocalTime().isBefore(dayBegins) }
            .minByOrNull { it.startLocal } ?: return null
        val at = minOf(first.startLocal.minus(lead), day.atTime(latest))
        return Plan(maxOf(at, day.atTime(dayBegins)), first)
    }
}
