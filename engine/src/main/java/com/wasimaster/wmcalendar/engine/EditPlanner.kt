package com.wasimaster.wmcalendar.engine

import com.wasimaster.wmsuite.calendar.RecurrenceRule
import com.wasimaster.wmsuite.calendar.Until
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZonedDateTime
import java.util.UUID

/** One change to the store. A plan is a list of these, applied together. */
sealed interface ItemOp {
    data class Insert(val item: Item, val ref: Int = 0) : ItemOp

    data class Update(val item: Item) : ItemOp

    data class Delete(val itemId: Long) : ItemOp

    /** An override moved under the series inserted by the [Insert] with [masterRef]. */
    data class Reparent(val item: Item, val masterRef: Int) : ItemOp
}

/** What a change will do, for the dialog that asks this, following or all. */
data class EditPreview(
    val scope: EditScope,
    /** Occurrences changed; null for an endless series. */
    val affected: Int?,
    /** Changed occurrences whose own changes are dropped. */
    val overridesLost: Int,
    /** Changed occurrences that move with the series. */
    val overridesKept: Int,
    val notified: Int,
)

data class EditPlan(val ops: List<ItemOp>, val preview: EditPreview)

/**
 * Plans an edit or delete of one occurrence of a series, for each scope, without losing the
 * occurrences already changed on their own. Pure: the store applies the ops.
 *
 * The edited item is the occurrence as the editor holds it: the series' fields, with the start
 * and end of the occurrence that was opened.
 */
object EditPlanner {

    /** A new UID, for an event made here or a series split off another. */
    fun newUid(): String = UUID.randomUUID().toString() + "@wmcalendar"

    fun planEdit(master: Item, overrides: List<Item>, occurrence: LocalDateTime, edited: Item, scope: EditScope): EditPlan {
        val existing = overrides.firstOrNull { Expansion.wallInSeries(master, it.recurrenceId!!) == occurrence }
        val effectiveScope = if (scope == EditScope.FOLLOWING && occurrence == master.start.local) EditScope.ALL else scope
        return when (effectiveScope) {
            EditScope.THIS -> {
                val o = edited.copy(
                    id = existing?.id ?: 0,
                    uid = master.uid,
                    masterId = master.id,
                    recurrenceId = master.start.withLocal(occurrence),
                    rules = emptyList(), rdates = emptyList(), exdates = emptyList(),
                    sequence = (existing?.sequence ?: master.sequence) + 1,
                )
                EditPlan(listOf(if (existing != null) ItemOp.Update(o) else ItemOp.Insert(o)), EditPreview(EditScope.THIS, 1, 0, 0, edited.attendees.size))
            }
            EditScope.ALL -> planAll(master, overrides, occurrence, edited)
            EditScope.FOLLOWING -> planFollowing(master, overrides, occurrence, edited)
        }
    }

    private fun planAll(master: Item, overrides: List<Item>, occurrence: LocalDateTime, edited: Item): EditPlan {
        // How far the opened occurrence moved; the whole series moves the same way.
        val delta = Duration.between(occurrence, edited.start.local)
        val length = Duration.between(edited.start.local, edited.end.local)
        val newStart = master.start.withLocal(master.start.local.plus(delta)).let { kindOf(edited.start, it) }
        val ruleChanged = edited.rules != master.rules
        val updated = edited.copy(
            id = master.id, uid = master.uid, masterId = null, recurrenceId = null,
            start = newStart,
            end = newStart.plus(length),
            rdates = master.rdates.map { it.plus(delta) },
            exdates = master.exdates.map { it.plus(delta) },
            sequence = master.sequence + 1,
        )
        val ops = ArrayList<ItemOp>()
        ops += ItemOp.Update(updated)
        var lost = 0
        var kept = 0
        for (o in overrides) {
            if (ruleChanged) {
                // A new rule names different occurrences; an override of an old one has nothing to attach to.
                ops += ItemOp.Delete(o.id)
                lost++
            } else {
                ops += ItemOp.Update(follow(master, o, delta).copy(recurrenceId = o.recurrenceId!!.plus(delta)))
                kept++
            }
        }
        return EditPlan(ops, EditPreview(EditScope.ALL, Expansion.countFrom(updated, null), lost, kept, edited.attendees.size))
    }

    private fun planFollowing(master: Item, overrides: List<Item>, occurrence: LocalDateTime, edited: Item): EditPlan {
        val before = Expansion.countBefore(master, occurrence)
        val remaining = Expansion.countFrom(master, occurrence)
        val head = master.copy(rules = master.rules.map { cut(it, master, occurrence, before) }, sequence = master.sequence + 1)
        val delta = Duration.between(occurrence, edited.start.local)
        val tailRules = if (edited.rules == master.rules) {
            master.rules.map { r -> if (r.count != null) r.copy(count = (remaining ?: r.count!!).coerceAtLeast(1)) else r }
        } else {
            edited.rules
        }
        val tail = edited.copy(
            id = 0, uid = newUid(), masterId = null, recurrenceId = null,
            rules = tailRules,
            rdates = master.rdates.filter { Expansion.wallInSeries(master, it) >= occurrence }.map { it.plus(delta) },
            exdates = master.exdates.filter { Expansion.wallInSeries(master, it) >= occurrence }.map { it.plus(delta) },
            sequence = 0,
            extra = edited.extra + ("RELATED-TO" to master.uid),
        )
        val ops = ArrayList<ItemOp>()
        ops += ItemOp.Update(head.copy(rdates = master.rdates.filter { Expansion.wallInSeries(master, it) < occurrence }, exdates = master.exdates.filter { Expansion.wallInSeries(master, it) < occurrence }))
        ops += ItemOp.Insert(tail, ref = 1)
        var lost = 0
        var kept = 0
        val sameRule = edited.rules == master.rules
        for (o in overrides) {
            val rid = Expansion.wallInSeries(master, o.recurrenceId!!)
            if (rid < occurrence) continue
            if (sameRule) {
                ops += ItemOp.Reparent(follow(master, o, delta).copy(uid = tail.uid, recurrenceId = tail.start.withLocal(rid.plus(delta))), masterRef = 1)
                kept++
            } else {
                ops += ItemOp.Delete(o.id)
                lost++
            }
        }
        return EditPlan(ops, EditPreview(EditScope.FOLLOWING, remaining, lost, kept, edited.attendees.size))
    }

    /** Plans deleting [occurrence] of [master] (or the whole of a one-off). */
    fun planDelete(master: Item, overrides: List<Item>, occurrence: LocalDateTime, scope: EditScope): EditPlan {
        if (!master.isRecurring) {
            return EditPlan(listOf(ItemOp.Delete(master.id)) + overrides.map { ItemOp.Delete(it.id) }, EditPreview(EditScope.ALL, 1, 0, 0, master.attendees.size))
        }
        val effective = if (scope == EditScope.FOLLOWING && occurrence == master.start.local) EditScope.ALL else scope
        return when (effective) {
            EditScope.ALL -> EditPlan(
                listOf(ItemOp.Delete(master.id)) + overrides.map { ItemOp.Delete(it.id) },
                EditPreview(EditScope.ALL, Expansion.countFrom(master, null), overrides.size, 0, master.attendees.size),
            )
            EditScope.THIS -> {
                val existing = overrides.firstOrNull { Expansion.wallInSeries(master, it.recurrenceId!!) == occurrence }
                val ops = ArrayList<ItemOp>()
                ops += ItemOp.Update(master.copy(exdates = master.exdates + master.start.withLocal(occurrence), sequence = master.sequence + 1))
                existing?.let { ops += ItemOp.Delete(it.id) }
                EditPlan(ops, EditPreview(EditScope.THIS, 1, if (existing != null) 1 else 0, 0, master.attendees.size))
            }
            EditScope.FOLLOWING -> {
                val before = Expansion.countBefore(master, occurrence)
                val ops = ArrayList<ItemOp>()
                ops += ItemOp.Update(master.copy(rules = master.rules.map { cut(it, master, occurrence, before) }, sequence = master.sequence + 1))
                val gone = overrides.filter { Expansion.wallInSeries(master, it.recurrenceId!!) >= occurrence }
                gone.forEach { ops += ItemOp.Delete(it.id) }
                EditPlan(ops, EditPreview(EditScope.FOLLOWING, Expansion.countFrom(master, occurrence), gone.size, 0, master.attendees.size))
            }
        }
    }

    /**
     * A changed occurrence as the series moves by [delta]: one changed only in its details
     * follows the new time, one the person moved on its own keeps where they put it.
     */
    private fun follow(master: Item, o: Item, delta: Duration): Item {
        val rid = Expansion.wallInSeries(master, o.recurrenceId!!)
        return if (o.start.local == rid) o.copy(start = o.start.plus(delta), end = o.end.plus(delta)) else o
    }

    /** [rule] ending just before [occurrence], keeping COUNT as a count where it had one. */
    private fun cut(rule: RecurrenceRule, master: Item, occurrence: LocalDateTime, before: Int): RecurrenceRule {
        if (rule.count != null) return rule.copy(count = before.coerceAtLeast(1))
        val until: Until = when (val s = master.start) {
            is TimeSpec.AllDay -> Until.OnDate(occurrence.toLocalDate().minusDays(1))
            is TimeSpec.Floating -> Until.Floating(occurrence.minusSeconds(1))
            is TimeSpec.Zoned -> Until.AtInstant(ZonedDateTime.of(occurrence, s.zone).toInstant().minusSeconds(1))
        }
        return rule.copy(count = null, until = until)
    }

    /** [spec]'s wall time in the kind of [like]: a series keeps its zone when one occurrence is opened. */
    private fun kindOf(like: TimeSpec, spec: TimeSpec): TimeSpec = when (like) {
        is TimeSpec.AllDay -> TimeSpec.AllDay(spec.date)
        is TimeSpec.Floating -> TimeSpec.Floating(spec.local)
        is TimeSpec.Zoned -> TimeSpec.Zoned(spec.local, like.zone)
    }
}
