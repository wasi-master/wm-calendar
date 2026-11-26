package com.wasimaster.wmcalendar.engine

import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime

/**
 * What a repeating event does on a day off: nothing, skip it, or move to the working day
 * after or before. Written into the series as plain EXDATEs and changed occurrences, so every
 * other calendar shows the same thing without knowing about holidays.
 */
data class SkipRule(val mode: Mode, val holidays: Boolean = true, val weekends: Boolean = false) {
    enum class Mode { SKIP, NEXT, PREVIOUS }

    fun encode(): String = mode.name.lowercase() + ":" + (if (holidays) "h" else "") + (if (weekends) "w" else "")

    companion object {
        /** Where a series keeps its rule. */
        const val KEY = "X-WM-SKIP"

        /** The occurrences the rule took out, so a new holiday list can put them back. */
        const val SKIPPED = "X-WM-SKIPPED"

        /** Marks a changed occurrence the rule made, as against one the person made. */
        const val MOVED = "X-WM-MOVED"

        fun decode(s: String?): SkipRule? {
            if (s.isNullOrBlank()) return null
            val mode = runCatching { Mode.valueOf(s.substringBefore(':').uppercase()) }.getOrNull() ?: return null
            val days = s.substringAfter(':', "")
            return SkipRule(mode, 'h' in days, 'w' in days).takeIf { it.holidays || it.weekends }
        }
    }
}

object Workdays {
    /**
     * The series [master] with [overrides] after applying its [SkipRule] to occurrences up to
     * [until]: earlier work of the rule undone first, then each occurrence on a day off skipped
     * or moved. Occurrences the person changed by hand are left alone.
     */
    fun apply(master: Item, overrides: List<Item>, isOff: (LocalDate) -> Boolean, until: LocalDateTime): Pair<Item, List<Item>> {
        val rule = SkipRule.decode(master.extra[SkipRule.KEY])
        val previouslySkipped = master.extra[SkipRule.SKIPPED]?.split(',')?.filter { it.isNotBlank() }?.mapNotNull { runCatching { LocalDateTime.parse(it) }.getOrNull() }?.toSet().orEmpty()
        // Undo: the rule's EXDATEs come out, its moved occurrences go.
        // In the series' own clock: a server may have written the EXDATEs back in UTC.
        var clean = master.copy(exdates = master.exdates.filter { Expansion.wallInSeries(master, it) !in previouslySkipped }, extra = master.extra - SkipRule.SKIPPED)
        val kept = overrides.filter { it.extra[SkipRule.MOVED] == null }
        if (rule == null || !master.isRecurring) return clean to kept
        val byHand = kept.mapNotNull { o -> o.recurrenceId?.let { Expansion.wallInSeries(master, it) } }.toSet()
        val skipped = ArrayList<LocalDateTime>()
        val moved = ArrayList<Item>()
        val duration = master.duration
        for (t in Expansion.recurrenceSet(clean).occurrences(master.start.local).takeWhile { it < until }) {
            if (t in byHand) continue
            val day = t.toLocalDate()
            if (!isOff(day)) continue
            when (rule.mode) {
                SkipRule.Mode.SKIP -> skipped += t
                SkipRule.Mode.NEXT, SkipRule.Mode.PREVIOUS -> {
                    val step = if (rule.mode == SkipRule.Mode.NEXT) 1L else -1L
                    var target = day.plusDays(step)
                    var n = 0
                    while (isOff(target) && n++ < 21) target = target.plusDays(step)
                    if (isOff(target)) {
                        skipped += t; continue
                    }
                    val start = master.start.withLocal(target.atTime(t.toLocalTime()))
                    moved += master.copy(
                        id = 0, masterId = master.id, recurrenceId = master.start.withLocal(t), start = start, end = start.plus(duration),
                        rules = emptyList(), rdates = emptyList(), exdates = emptyList(),
                        extra = CollectionKeys.unbound(master.extra) - SkipRule.KEY - SkipRule.SKIPPED + (SkipRule.MOVED to "1"),
                    )
                }
            }
        }
        clean = clean.copy(
            exdates = clean.exdates + skipped.map { master.start.withLocal(it) },
            extra = if (skipped.isEmpty()) clean.extra else clean.extra + (SkipRule.SKIPPED to skipped.joinToString(",")),
        )
        return clean to kept + moved
    }
}
