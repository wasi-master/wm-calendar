package com.wasimaster.wmcalendar.engine

import com.wasimaster.wmsuite.calendar.Freq
import com.wasimaster.wmsuite.calendar.WeekdayNum
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters

/**
 * Habits a repeating event has picked up: a weekly meeting that keeps being moved to the same
 * other slot, and a series the person keeps declining or never answers.
 */
object SeriesPatterns {
    /** A weekly series moved to the same day and time [moved] times out of its last [of]. */
    data class Drift(val day: DayOfWeek, val time: LocalTime, val moved: Int, val of: Int)

    /** The past occurrences of [master] up to [now], newest last, at most [last] of them. */
    private fun pastOccurrences(master: Item, now: LocalDateTime, last: Int): List<LocalDateTime> {
        val from = now.minusDays(400)
        return Expansion.recurrenceSet(master).occurrences(from).takeWhile { it < now }.toList().takeLast(last)
    }

    /**
     * The other slot the series keeps going to, when at least [threshold] of the last [last]
     * occurrences were moved there, the most recent among them. Weekly series on one weekday only:
     * those are the ones a person can move with one change.
     */
    fun drift(master: Item, overrides: List<Item>, now: LocalDateTime, last: Int = 6, threshold: Int = 4): Drift? {
        if (master.isAllDay || master.rules.size != 1) return null
        val rule = master.rules.single()
        if (rule.freq != Freq.WEEKLY || rule.byDay.size > 1) return null
        val past = pastOccurrences(master, now, last)
        if (past.size < threshold) return null
        val byRid = overrides.associateBy { Expansion.wallInSeries(master, it.recurrenceId!!) }
        val moves = past.mapNotNull { t ->
            val o = byRid[t] ?: return@mapNotNull null
            if (o.status == Status.CANCELLED) return@mapNotNull null
            val s = Expansion.wallInSeries(master, o.start)
            if (s == t) null else t to (s.dayOfWeek to s.toLocalTime())
        }
        val best = moves.groupBy { it.second }.maxByOrNull { it.value.size } ?: return null
        val (slot, hits) = best
        if (hits.size < threshold) return null
        // The latest occurrence went there too, so this is where it lives now, not a phase that passed.
        if (moves.lastOrNull()?.first != past.last() || moves.last().second != slot) return null
        val home = master.start.local
        if (slot.first == home.dayOfWeek && slot.second == home.toLocalTime()) return null
        return Drift(slot.first, slot.second, hits.size, past.size)
    }

    /**
     * The series as it would be with [drift] taken in, from the occurrence at [from] on: start
     * moved to the new day and time in that same week, the weekday of the rule changed with it.
     */
    fun applyDrift(master: Item, from: LocalDateTime, drift: Drift, weekStart: DayOfWeek = DayOfWeek.MONDAY): Item {
        val week = from.toLocalDate().with(TemporalAdjusters.previousOrSame(weekStart))
        val day = week.with(TemporalAdjusters.nextOrSame(drift.day))
        val start = master.start.withLocal(day.atTime(drift.time))
        val rules = master.rules.map { r -> if (r.byDay.isEmpty()) r else r.copy(byDay = listOf(WeekdayNum(0, drift.day))) }
        return master.copy(start = start, end = start.plus(master.duration), rules = rules)
    }

    /**
     * How many of the latest past occurrences of an invited series in a row the person declined
     * or never answered; null for their own series, which have no answer to read.
     */
    fun skipped(master: Item, overrides: List<Item>, mine: Set<String>, now: LocalDateTime, look: Int = 12): Int? {
        if (!master.isRecurring || Invites.self(master, mine) == null || Invites.isOrganizer(master, mine)) return null
        val past = pastOccurrences(master, now, look)
        if (past.isEmpty()) return null
        val byRid = overrides.associateBy { Expansion.wallInSeries(master, it.recurrenceId!!) }
        var run = 0
        for (t in past.asReversed()) {
            val o = byRid[t]
            if (o?.status == Status.CANCELLED) continue
            val answer = Invites.self(o ?: master, mine)?.partstat ?: Invites.self(master, mine)?.partstat
            if (answer == Partstat.DECLINED || answer == Partstat.NEEDS_ACTION) run++ else break
        }
        return run
    }
}
