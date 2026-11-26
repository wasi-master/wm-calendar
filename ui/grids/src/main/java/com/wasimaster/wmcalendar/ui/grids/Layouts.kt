package com.wasimaster.wmcalendar.ui.grids

import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmsuite.time.atStartOfDay
import com.wasimaster.wmsuite.time.isAfter
import com.wasimaster.wmsuite.time.isBefore
import com.wasimaster.wmsuite.time.minutesBetween
import com.wasimaster.wmsuite.time.plusDays
import com.wasimaster.wmsuite.time.previousOrSame
import com.wasimaster.wmsuite.time.toEpochDay
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime

/** How events that overlap in time share a day's column. */
enum class OverlapLayout {
    /** Side by side, each as wide as the free space to its right allows. */
    SIDE_BY_SIDE,

    /** Stacked like cards, each later one inset a little, so every title keeps most of the width. */
    CASCADE,

    /** At most a few columns; the rest gathered behind a "+N" block that lists them. */
    COLLAPSE,
}

/** One event's place in a day column: minutes from midnight, and a horizontal share. */
data class Placed(
    val instance: Instance,
    val day: LocalDate,
    val startMin: Int,
    val endMin: Int,
    /** Left edge and width as fractions of the column. */
    val left: Float,
    val width: Float,
    /** Drawn above lower layers; cascade uses it. */
    val layer: Int = 0,
    /** For [OverlapLayout.COLLAPSE]: the events this block stands for when it is the "+N" block. */
    val hidden: List<Instance> = emptyList(),
    val continuesBefore: Boolean = false,
    val continuesAfter: Boolean = false,
)

/** The pure arithmetic of laying out a day's timed events. */
object TimelineLayout {
    /** The shortest an event is drawn, in minutes, so a five-minute call can still be tapped. */
    const val MIN_MINUTES = 20

    /** [instances] cut to [day] (an overnight event becomes two pieces), timed ones only. */
    fun pieces(instances: List<Instance>, day: LocalDate): List<Triple<Instance, Int, Int>> {
        val start = day.atStartOfDay()
        val end = day.plusDays(1).atStartOfDay()
        return instances.filter { !it.allDay && it.startLocal < end && (it.endLocal > start || it.startLocal == it.endLocal && it.startLocal >= start) }
            .map { i ->
                val s = maxOf(i.startLocal, start)
                val e = minOf(maxOf(i.endLocal, i.startLocal), end)
                val sm = start.minutesBetween(s).toInt()
                val em = start.minutesBetween(e).toInt()
                Triple(i, sm, em)
            }
    }

    fun layout(instances: List<Instance>, day: LocalDate, mode: OverlapLayout, maxColumns: Int = 3): List<Placed> {
        val dayStart = day.atStartOfDay()
        val dayEnd = day.plusDays(1).atStartOfDay()
        val items = pieces(instances, day).map { (i, s, e) ->
            Triple(i, s, maxOf(e, s + MIN_MINUTES).coerceAtMost(24 * 60).let { if (it <= s) s + 1 else it })
        }.sortedWith(compareBy({ it.second }, { -(it.third - it.second) }, { it.first.title }))
        val out = ArrayList<Placed>()
        // Clusters: runs of events joined by overlaps. Each cluster is laid out on its own.
        var cluster = ArrayList<Triple<Instance, Int, Int>>()
        var clusterEnd = -1
        fun flush() {
            if (cluster.isNotEmpty()) out += layoutCluster(cluster, day, mode, maxColumns, dayStart, dayEnd)
            cluster = ArrayList()
            clusterEnd = -1
        }
        for (it in items) {
            if (cluster.isNotEmpty() && it.second >= clusterEnd) flush()
            cluster += it
            clusterEnd = maxOf(clusterEnd, it.third)
        }
        flush()
        return out
    }

    private fun layoutCluster(
        cluster: List<Triple<Instance, Int, Int>>,
        day: LocalDate,
        mode: OverlapLayout,
        maxColumns: Int,
        dayStart: LocalDateTime,
        dayEnd: LocalDateTime,
    ): List<Placed> {
        fun placed(t: Triple<Instance, Int, Int>, left: Float, width: Float, layer: Int = 0, hidden: List<Instance> = emptyList()) =
            Placed(t.first, day, t.second, t.third, left, width, layer, hidden, (t.first.startLocal < dayStart), (t.first.endLocal > dayEnd))

        if (cluster.size == 1) return listOf(placed(cluster[0], 0f, 1f))
        // Greedy columns: each event takes the first column free at its start.
        val columnEnds = ArrayList<Int>()
        val column = IntArray(cluster.size)
        cluster.forEachIndexed { idx, t ->
            var c = columnEnds.indexOfFirst { it <= t.second }
            if (c < 0) {
                columnEnds += t.third
                c = columnEnds.size - 1
            } else {
                columnEnds[c] = t.third
            }
            column[idx] = c
        }
        val cols = columnEnds.size
        return when (mode) {
            OverlapLayout.SIDE_BY_SIDE -> cluster.mapIndexed { idx, t ->
                // Stretch right across columns that stay free for the whole event.
                var span = 1
                while (column[idx] + span < cols && cluster.indices.none { j ->
                        column[j] == column[idx] + span && cluster[j].second < t.third && cluster[j].third > t.second
                    }
                ) span++
                placed(t, column[idx] / cols.toFloat(), span / cols.toFloat())
            }
            OverlapLayout.CASCADE -> {
                val step = (0.5f / cols).coerceAtMost(0.16f)
                cluster.mapIndexed { idx, t -> placed(t, column[idx] * step, 1f - column[idx] * step, layer = idx) }
            }
            OverlapLayout.COLLAPSE -> {
                if (cols <= maxColumns) {
                    cluster.mapIndexed { idx, t -> placed(t, column[idx] / cols.toFloat(), 1f / cols) }
                } else {
                    val shown = maxColumns - 1
                    val w = 1f / maxColumns
                    val visible = cluster.indices.filter { column[it] < shown }
                    val rest = cluster.indices.filter { column[it] >= shown }
                    val s = rest.minOf { cluster[it].second }
                    val e = rest.maxOf { cluster[it].third }
                    visible.map { placed(cluster[it], column[it] * w, w) } +
                        Placed(cluster[rest.first()].first, day, s, e, shown * w, w, 0, rest.map { cluster[it].first })
                }
            }
        }
    }

    /** Snaps a minute to the nearest [step]. */
    fun snap(minute: Int, step: Int): Int = ((minute + step / 2).floorDiv(step)) * step

    /**
     * The events of a day's [placed] blocks that the hours shown leave out: wholly before
     * [firstHour], and wholly from [lastHour] on. The grid cannot scroll to them, so it marks them.
     */
    fun outsideHours(placed: List<Placed>, firstHour: Int, lastHour: Int): Pair<List<Instance>, List<Instance>> {
        if (firstHour <= 0 && lastHour >= 24) return emptyList<Instance>() to emptyList()
        val before = ArrayList<Instance>()
        val after = ArrayList<Instance>()
        for (p in placed) {
            // A "+N" block stands for every event folded into it.
            val all = p.hidden.ifEmpty { listOf(p.instance) }
            if (firstHour > 0 && p.endMin <= firstHour * 60) before += all
            else if (lastHour < 24 && p.startMin >= lastHour * 60) after += all
        }
        return before.distinctBy { it.key } to after.distinctBy { it.key }
    }
}

/**
 * The days of [i] from [first] to [last], both included, or null when it touches none: an event
 * running for years costs a view only the days it shows, not one step for each day it lasts.
 */
fun daysWithin(i: Instance, first: LocalDate, last: LocalDate): com.wasimaster.wmcalendar.engine.DayRange? {
    val a = maxOf(i.startDay, first)
    val b = minOf(i.days.last, last)
    return if (b.isBefore(a)) null else com.wasimaster.wmcalendar.engine.DayRange(a, b)
}

/** One bar in a week row: an event over one or more days, on a lane. */
data class SpanBar(val instance: Instance, val firstCol: Int, val lastCol: Int, val lane: Int, val startsBefore: Boolean, val endsAfter: Boolean)

/** How a week's events stack into lanes, for the month view and the all-day strip. */
object WeekSpanLayout {
    /**
     * Lanes for the week starting [weekStart]. Events spanning days, and whole-day events, take
     * lanes first so a bar stays straight across the days it covers; the rest fill under them.
     * With [spansOnly] the timed one-day events are left out (the time grid's all-day strip).
     */
    fun layout(instances: List<Instance>, weekStart: LocalDate, days: Int = 7, spansOnly: Boolean = false): List<SpanBar> {
        val weekEnd = weekStart.plusDays(days.toLong() - 1)
        val touching = instances.filter { !it.endDay.isBefore(weekStart) && !it.startDay.isAfter(weekEnd) }
        val spans = touching.filter { it.allDay || it.spansDays }
            .sortedWith(compareBy<Instance>({ maxOf(it.startDay, weekStart) }, { -(it.endDay.toEpochDay() - it.startDay.toEpochDay()) }, { it.title }))
        val singles = if (spansOnly) emptyList() else touching.filter { !it.allDay && !it.spansDays }.sortedWith(compareBy({ it.startLocal }, { it.title }))
        val lanes = ArrayList<BooleanArray>()
        val out = ArrayList<SpanBar>()
        fun place(i: Instance) {
            val a = (maxOf(i.startDay, weekStart).toEpochDay() - weekStart.toEpochDay()).toInt()
            // Never before [a]: an end before the start (a wall clock turned back an hour) still gets one cell.
            val b = maxOf(a, (minOf(i.endDay, weekEnd).toEpochDay() - weekStart.toEpochDay()).toInt())
            var lane = lanes.indexOfFirst { row -> (a..b).none { row[it] } }
            if (lane < 0) {
                lanes += BooleanArray(days)
                lane = lanes.size - 1
            }
            for (c in a..b) lanes[lane][c] = true
            out += SpanBar(i, a, b, lane, i.startDay.isBefore(weekStart), i.endDay.isAfter(weekEnd))
        }
        spans.forEach(::place)
        singles.forEach(::place)
        return out
    }

    /** The first day of the week holding [date], weeks starting on [firstDay]. */
    fun weekStart(date: LocalDate, firstDay: DayOfWeek): LocalDate = date.previousOrSame(firstDay)
}
