package com.wasimaster.wmcalendar.engine

import kotlinx.datetime.LocalDateTime
import kotlin.time.Instant

/**
 * What changed while the person was not looking: events a sync, an import or an invitation
 * added, moved, cancelled or took away. Read from the journal, which holds every change with
 * what it was before.
 */
object Changes {
    enum class Kind { ADDED, MOVED, CANCELLED, REMOVED, CHANGED }

    data class Change(
        val kind: Kind,
        val uid: String,
        /** The occurrence of a series it is about; null for a one-off or a whole series. */
        val occurrence: TimeSpec?,
        val title: String,
        val before: Item?,
        val after: Item?,
        val actor: String,
        val at: Instant,
    ) {
        /** Where a moved event used to be: its old start and end. */
        val was: Pair<TimeSpec, TimeSpec>?
            get() = when {
                kind != Kind.MOVED -> null
                before != null -> before.start to before.end
                // A series' occurrence moved for the first time has no earlier copy: it was at its own time.
                after != null && occurrence != null -> occurrence to occurrence.plus(after.duration)
                else -> null
            }
    }

    /** One journal entry about an item. */
    data class Row(val actor: String, val at: Instant, val op: String, val before: Item?, val after: Item?)

    /**
     * Changes the person made themselves are not news to them, nor what first-run setup and
     * adding or removing an account did ("setup"), which the store keeps out of history too.
     */
    val OWN = setOf("you", "undo", "setup", "widget")

    /**
     * Who changes things on the person's own say-so, so that a global Undo may take the latest
     * back: their edits in the app or on a home-screen widget, a file they imported, a backup
     * they restored, and an undo (undone in turn, it is done again). Every other actor is a
     * machine's, whose change the next sync or mirror run would only put back or fight: a
     * server's "sync", the phone calendar's and the task apps' mirrors ("device"), "setup", the
     * day-off rule ("workdays"), and other apps ("suite:…", "api:…").
     */
    val UNDOABLE = setOf("you", "widget", "import", "restore", "undo")

    /**
     * Folds [rows] (oldest first) into one change per event and occurrence: the state before the
     * first entry against the state after the last. Changes by [OWN] actors are left out, and so
     * is anything that ended up as it began.
     */
    fun summarize(rows: List<Row>): List<Change> {
        data class Acc(val first: Row, var last: Row)
        val byKey = LinkedHashMap<Pair<String, String?>, Acc>()
        for (r in rows) {
            if (r.actor in OWN) continue
            val it = r.after ?: r.before ?: continue
            val k = it.uid to it.recurrenceId?.let(::moment)
            byKey.getOrPut(k) { Acc(r, r) }.last = r
        }
        val out = ArrayList<Change>()
        for ((k, acc) in byKey) {
            val before = acc.first.before
            val after = acc.last.after
            val ref = after ?: before ?: continue
            if (ref.isTask) continue
            val occurrence = ref.recurrenceId
            val kind = when {
                before == null && after == null -> continue
                after == null -> Kind.REMOVED
                after.status == Status.CANCELLED && before?.status != Status.CANCELLED -> Kind.CANCELLED
                // A new override of a series is a change to an occurrence that was there already.
                before == null && occurrence != null -> if (moment(after.start) != moment(occurrence)) Kind.MOVED else Kind.CHANGED
                before == null -> Kind.ADDED
                moment(before.start) != moment(after.start) || moment(before.end) != moment(after.end) -> Kind.MOVED
                same(before, after) -> continue
                else -> Kind.CHANGED
            }
            out += Change(kind, k.first, occurrence, ref.title, before, after, acc.last.actor, acc.last.at)
        }
        return out.sortedByDescending { it.at }
    }

    /**
     * When [t] is, as one string: a zoned time by its instant, so 09:00 in New York and the
     * 14:00 UTC a server writes back for it are one time, and an occurrence id written either
     * way is one occurrence; other times by their wall time.
     */
    private fun moment(t: TimeSpec): String = if (t is TimeSpec.Zoned) t.instant(t.zone).toString() else t.local.toString()

    private fun same(a: Item, b: Item): Boolean =
        a.copy(modified = null, sequence = 0, extra = emptyMap()) == b.copy(modified = null, sequence = 0, extra = emptyMap())

    /** The occurrence start a change is about, for opening it. */
    fun startOf(c: Change): LocalDateTime? = (c.after ?: c.before)?.start?.local
}
