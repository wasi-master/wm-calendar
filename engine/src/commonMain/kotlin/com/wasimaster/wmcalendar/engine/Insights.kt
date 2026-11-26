package com.wasimaster.wmcalendar.engine

import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlin.time.Duration

/**
 * Where the time went over a range of days: hours of events per calendar, per weekday and per
 * hour of the day. Counts timed events the person keeps busy, so free-time markers, cancelled
 * events and invitations they declined are left out; whole-day events are counted, not timed.
 */
object Insights {
    data class Report(
        val range: DayRange,
        val busyMinutes: Long,
        val events: Int,
        val withGuests: Int,
        val allDay: Int,
        val tasksDone: Int,
        /** Minutes per calendar id. */
        val byCalendar: Map<Long, Long>,
        /** Minutes per weekday, every weekday present. */
        val byWeekday: Map<DayOfWeek, Long>,
        /** Minutes per weekday (0 = Monday) and hour of the day: 7 rows of 24. */
        val heat: List<List<Long>>,
        val busiestDay: Pair<LocalDate, Long>?,
    )

    private fun counts(i: Instance) =
        !i.isTask && !i.allDay && i.busy && i.status != Status.CANCELLED && i.selfPartstat != Partstat.DECLINED

    fun report(instances: List<Instance>, range: DayRange): Report {
        val from = range.first.atStartOfDay()
        val to = range.last.plusDays(1).atStartOfDay()
        val heat = List(7) { LongArray(24) }
        val byCal = HashMap<Long, Long>()
        val byDay = HashMap<LocalDate, Long>()
        var busy = 0L
        var events = 0
        var guests = 0
        val seen = HashSet<InstanceKey>()
        for (i in instances) {
            if (!seen.add(i.key) || !counts(i)) continue
            val s = maxOf(i.startLocal, from)
            // Its real length from the start: across a clock going back, the wall end comes before the start.
            val e = minOf(maxOf(i.endLocal, i.startLocal.plus(Duration.between(i.start, i.end))), to)
            if (!e.isAfter(s)) continue
            events++
            if (i.attendeeCount > 0) guests++
            val total = Duration.between(s, e).toMinutes()
            busy += total
            byCal[i.collectionId] = (byCal[i.collectionId] ?: 0L) + total
            // Spread across the hours it covers.
            var t = s
            while (t < e) {
                val next = minOf(t.toLocalDate().atTime(t.hour, 0).plusHours(1), e)
                val m = Duration.between(t, next).toMinutes()
                heat[t.dayOfWeek.value - 1][t.hour] += m
                byDay[t.toLocalDate()] = (byDay[t.toLocalDate()] ?: 0L) + m
                t = next
            }
        }
        // Once each, as the timed ones: a list gathered day by day holds a three-day event three times.
        val once = instances.distinctBy { it.key }
        val allDay = once.count { it.allDay && !it.isTask && it.status != Status.CANCELLED && it.startDay <= range.last && it.endDay >= range.first }
        val done = once.count { it.isTask && it.done && it.startDay in range.first..range.last }
        return Report(
            range = range, busyMinutes = busy, events = events, withGuests = guests, allDay = allDay, tasksDone = done,
            byCalendar = byCal,
            byWeekday = DayOfWeek.entries.associateWith { d -> heat[d.value - 1].sum() },
            heat = heat.map { it.toList() },
            busiestDay = byDay.maxByOrNull { it.value }?.toPair(),
        )
    }

    /** The same length of time just before [range], to compare against. */
    fun previous(range: DayRange): DayRange {
        val days = range.last.toEpochDay() - range.first.toEpochDay() + 1
        return DayRange(range.first.minusDays(days), range.first.minusDays(1))
    }
}
