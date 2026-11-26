package com.wasimaster.wmcalendar.engine

import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlin.time.Duration

/**
 * The person's free times over the next days, to send to someone: within working hours, not
 * on days off, each at least as long as the meeting, written in the other person's zone too.
 */
object Availability {
    data class Slot(val start: ZonedDateTime, val end: ZonedDateTime)

    fun free(
        busy: (LocalDate) -> List<Instance>,
        from: LocalDate,
        days: Int,
        workStart: Int,
        workEnd: Int,
        min: Duration,
        now: LocalDateTime,
        zone: TimeZone,
        daysOff: Set<DayOfWeek> = emptySet(),
        perDay: Int = 3,
    ): List<Slot> {
        val out = ArrayList<Slot>()
        for (d in 0 until days) {
            val day = from.plusDays(d.toLong())
            if (day.dayOfWeek in daysOff) continue
            val open = maxOf(day.atStartOfDay().plusMinutes(workStart.toLong()), roundUp(now.plusMinutes(30)))
            val close = day.atStartOfDay().plusMinutes(workEnd.toLong())
            if (open >= close) continue
            val taken = busy(day).filter { !it.allDay && it.busy && it.status != Status.CANCELLED && it.selfPartstat != Partstat.DECLINED }
                // Its real length from the start: across a clock going back, the wall end comes before the start.
                .map { it.startLocal to maxOf(it.endLocal, it.startLocal.plus(Duration.between(it.start, it.end))) }
            for (g in Planner.gaps(taken, open, close, min).take(perDay)) out += Slot(g.start.atZone(zone), g.end.atZone(zone))
        }
        return out
    }

    /** The next quarter hour. */
    private fun roundUp(t: LocalDateTime): LocalDateTime {
        val base = t.withSecond(0).withNano(0)
        val r = base.minute % 15
        return if (r == 0) base else base.plusMinutes((15 - r).toLong())
    }

    /** [slot] in [zone], the zone the other person reads it in. */
    fun inZone(slot: Slot, zone: TimeZone): Slot = Slot(slot.start.withZoneSameInstant(zone), slot.end.withZoneSameInstant(zone))
}
