package com.wasimaster.wmcalendar.engine

import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.LocalDateTime
import kotlin.time.Duration

/** Free time between busy events, and tasks placed into it. */
object Planner {
    data class Gap(val start: LocalDateTime, val end: LocalDateTime) {
        val length: Duration get() = Duration.between(start, end)
    }

    /** The free stretches of [from]..[to] not covered by [busy] spans, each at least [min] long. */
    fun gaps(busy: List<Pair<LocalDateTime, LocalDateTime>>, from: LocalDateTime, to: LocalDateTime, min: Duration = Duration.ofMinutes(15)): List<Gap> {
        val out = ArrayList<Gap>()
        var cursor = from
        // A span of no length (or one ending before it starts) holds no time.
        for ((s, e) in busy.filter { it.second > it.first && it.second > from && it.first < to }.sortedBy { it.first }) {
            if (s > cursor) out += Gap(cursor, minOf(s, to))
            if (e > cursor) cursor = e
        }
        if (cursor < to) out += Gap(cursor, to)
        return out.filter { it.length >= min }
    }

    /**
     * Places [tasks] (with their lengths) into [gaps] in the order given, first fit, each
     * starting on a [step] boundary. Returns the start for each task that found room.
     */
    fun fit(tasks: List<Pair<Long, Duration>>, gaps: List<Gap>, step: Duration = Duration.ofMinutes(15)): Map<Long, LocalDateTime> {
        val free = gaps.map { it.start to it.end }.toMutableList()
        val out = LinkedHashMap<Long, LocalDateTime>()
        for ((id, length) in tasks) {
            val i = free.indexOfFirst { (s, e) -> !round(s, step).plus(length).isAfter(e) }
            if (i < 0) continue
            val (s, e) = free[i]
            val start = round(s, step)
            out[id] = start
            free[i] = start.plus(length) to e
        }
        return out
    }

    private fun round(t: LocalDateTime, step: Duration): LocalDateTime {
        val m = step.toMinutes().coerceAtLeast(1)
        val base = t.withSecond(0).withNano(0)
        val extra = (m - base.minute % m) % m
        return if (extra == 0L && t == base) base else base.plusMinutes(if (extra == 0L) m else extra)
    }
}
