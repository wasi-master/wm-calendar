package com.wasimaster.wmcalendar.sync

import com.wasimaster.wmcalendar.engine.Expansion
import com.wasimaster.wmcalendar.engine.Item

/** A series' occurrence as the series itself has it, for putting back one whose change was taken away. */
object Plain {
    /**
     * Series [m]'s own occurrence where [gone] (a changed occurrence no longer here) was; null
     * when the series no longer has that day (skipped, or a new rule) or [overrides] change it again.
     */
    fun occurrence(m: Item, gone: Item, overrides: List<Item>): Item? {
        val rid = gone.recurrenceId ?: return null
        if (!m.isRecurring) return null
        val wall = Expansion.wallInSeries(m, rid)
        if (overrides.any { o -> o.recurrenceId?.let { Expansion.wallInSeries(m, it) } == wall }) return null
        if (Expansion.recurrenceSet(m).occurrences(wall).firstOrNull() != wall) return null
        val start = m.start.withLocal(wall)
        return m.copy(id = 0, masterId = m.id, start = start, end = start.plus(m.duration), recurrenceId = start, rules = emptyList(), rdates = emptyList(), exdates = emptyList())
    }
}
