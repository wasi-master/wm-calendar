package com.wasimaster.wmcalendar.engine.ics

import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.offsetAt
import kotlin.time.Instant

/**
 * A zone's changes of offset, found by asking it for its offset at one moment after another:
 * kotlinx-datetime gives a zone's offset at an instant and nothing of its rules. Sampled a day
 * apart and narrowed to the second, which finds every change but two within one day of each
 * other, and no zone has those any more.
 */
internal object ZoneProbe {
    const val DAY = 86_400L

    /** 1800-01-01T00:00Z: before every zone's first change from local mean time. */
    const val FLOOR = -5_364_662_400L

    /** One change: at [at] (epoch seconds) the offset goes from [before] to [after] seconds. */
    class Change(val at: Long, val before: Int, val after: Int) {
        /** The wall time the change happens at, on the clock before it: java.time's dateTimeBefore. */
        val wallBefore: LocalDateTime get() = LocalDateTime.ofEpochSecondUtc(at + before)
    }

    fun offset(zone: TimeZone, epochSecond: Long): Int = zone.offsetAt(Instant.fromEpochSeconds(epochSecond)).totalSeconds

    /** The changes after [from] up to [to] (epoch seconds), oldest first, at most [limit]. */
    fun changes(zone: TimeZone, from: Long, to: Long, limit: Int = Int.MAX_VALUE): List<Change> {
        val out = ArrayList<Change>()
        var t = from
        var o = offset(zone, t)
        while (t < to && out.size < limit) {
            val next = minOf(t + DAY, to)
            val o2 = offset(zone, next)
            if (o2 == o) {
                t = next
                continue
            }
            // The first second with another offset.
            var lo = t
            var hi = next
            while (hi - lo > 1) {
                val mid = lo + (hi - lo) / 2
                if (offset(zone, mid) == o) lo = mid else hi = mid
            }
            val after = offset(zone, hi)
            out += Change(hi, o, after)
            t = hi
            o = after
        }
        return out
    }

    /** The latest change at or before [before] and after [floor] (epoch seconds), or null. */
    fun previous(zone: TimeZone, before: Long, floor: Long = FLOOR): Change? {
        var t = before
        val o = offset(zone, t)
        while (t > floor) {
            val prev = maxOf(t - DAY, floor)
            val o2 = offset(zone, prev)
            if (o2 == o) {
                t = prev
                continue
            }
            // The last second still on another offset is just before the change.
            var lo = prev
            var hi = t
            while (hi - lo > 1) {
                val mid = lo + (hi - lo) / 2
                if (offset(zone, mid) == o) hi = mid else lo = mid
            }
            return Change(hi, offset(zone, lo), o)
        }
        return null
    }

    /**
     * A change that comes back every year: on the [dow] on or after day [dom] of [month] (a day
     * past the month's end runs into the next), or on or before its [dom]th day from the end
     * when [dom] is negative (-1 the last day), or on day [dom] itself when [dow] is null; at
     * [time] on the clock before it, from offset [before] to [after].
     */
    class Yearly(val month: Int, val dom: Int, val dow: DayOfWeek?, val time: LocalTime, val before: Int, val after: Int) {
        /** The wall date of this change in [year]. */
        fun date(year: Int): LocalDate = when {
            dow == null -> LocalDate(year, month, 1).plusDays(dom - 1)
            dom > 0 -> LocalDate(year, month, 1).plusDays(dom - 1).nextOrSame(dow)
            else -> LocalDate(year, month, monthLength(year, month) + 1 + dom).previousOrSame(dow)
        }
    }

    /**
     * The zone's changes as yearly rules, read from [years] years from [firstYear] on: the same
     * number of changes each year, each at the same wall time and between the same offsets, on
     * a day one rule names in every one of those years. Null when the zone does not change, or
     * changes in a way no yearly rule describes (Morocco's months of Ramadan).
     */
    fun yearly(zone: TimeZone, firstYear: Int, years: Int = 28): List<Yearly>? {
        fun start(year: Int) = LocalDate(year, 1, 1).atStartOfDay().toEpochSecondUtc()
        // A year with no change in it: no yearly rule, and no need to look further.
        if (changes(zone, start(firstYear) - 2 * DAY, start(firstYear + 1) + 2 * DAY, limit = 1).isEmpty()) return null
        val all = changes(zone, start(firstYear) - 2 * DAY, start(firstYear + years) + 2 * DAY)
        val byYear = all.groupBy { it.wallBefore.year }
        val perYear = (firstYear until firstYear + years).map { y -> byYear[y] ?: return null }
        val count = perYear.first().size
        if (count < 2 || perYear.any { it.size != count }) return null
        return (0 until count).map { j ->
            val slot = perYear.map { it[j] }
            val first = slot.first()
            val time = first.wallBefore.time
            if (slot.any { it.before != first.before || it.after != first.after || it.wallBefore.time != time }) return null
            val dates = slot.map { it.wallBefore.date }
            val (month, dom, dow) = dayRule(dates) ?: return null
            Yearly(month, dom, dow, time, first.before, first.after)
        }
    }

    /**
     * The rule [dates] (one a year) follow, as (month, dom, dow) for [Yearly]: a weekday on or
     * after a day of the month where one fits, else a weekday counted from the month's end (the
     * last Sunday of February moves with leap years), else a fixed date.
     */
    private fun dayRule(dates: List<LocalDate>): Triple<Int, Int, DayOfWeek?>? {
        fun fits(month: Int, dom: Int, dow: DayOfWeek?): Boolean {
            val r = Yearly(month, dom, dow, LocalTime(0, 0), 0, 0)
            return dates.all { d -> runCatching { r.date(d.year) == d }.getOrDefault(false) }
        }
        val dow = dates.first().dayOfWeek
        if (dates.all { it.dayOfWeek == dow }) {
            val month = dates.minOf { it.monthValue }
            val fromStart = dates.map { LocalDate(it.year, month, 1).daysBetween(it) }
            if (fromStart.max() - fromStart.min() <= 6) {
                val dom = fromStart.min().toInt() + 1
                if (fits(month, dom, dow)) return Triple(month, dom, dow)
            }
            if (dates.all { it.monthValue == month }) {
                val fromEnd = dates.map { it.daysBetween(it.lastDayOfMonth()) }
                if (fromEnd.max() - fromEnd.min() <= 6) {
                    val dom = -(fromEnd.min().toInt() + 1)
                    if (fits(month, dom, dow)) return Triple(month, dom, dow)
                }
            }
        }
        val first = dates.first()
        if (dates.all { it.monthValue == first.monthValue && it.day == first.day } && fits(first.monthValue, first.day, null)) {
            return Triple(first.monthValue, first.day, null)
        }
        return null
    }
}
