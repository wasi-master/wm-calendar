package com.wasimaster.wmcalendar.sync

import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.engine.Item

/** Events moved between calendars here, as a source's push meets them. */
object Moves {
    /**
     * [now] as it is to be pushed. Moved to another calendar and back between two syncs, it lost
     * its keys at the source ([prefix], with [idKey] among them) on the way out, though the copy
     * there is still the one it had: they are put back, or the push would write a second copy.
     */
    fun backHome(store: CalendarStore, before: Item?, now: Item?, idKey: String, prefix: String): Item? {
        if (before == null || now == null || now.collectionId != before.collectionId) return now
        if (before.extra[idKey] == null || now.extra[idKey] != null) return now
        store.annotate(now.id, before.extra.filterKeys { it.startsWith(prefix) })
        return store.itemNow(now.id)
    }

    /**
     * Whether series [m] reads as it did when the push of [rows] began: changes here since only
     * moved it (away and back) and changed none of it or its occurrences. Deleted on the server
     * meanwhile, such a series is let go; one edited here is written again, the edit winning.
     */
    fun untouched(store: CalendarStore, rows: List<CalendarStore.JournalRow>, m: Item): Boolean {
        val mine = rows.filter { it.actor != "sync" }
        val first = mine.firstOrNull { it.itemId == m.id } ?: return false
        val before = first.before ?: return false
        // Never in another calendar meanwhile: then a row is an edit.
        if (mine.none { it.itemId == m.id && it.before != null && it.before!!.collectionId != m.collectionId }) return false
        // An occurrence of it changed, made or taken away here.
        if (mine.any { it.itemId != m.id && (it.before?.masterId == m.id || store.itemNow(it.itemId)?.masterId == m.id) }) return false
        fun plain(i: Item) = i.copy(id = 0, collectionId = 0, extra = emptyMap(), created = null, modified = null, sequence = 0)
        return plain(before) == plain(m)
    }
}
