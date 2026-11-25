package com.wasimaster.wmcalendar.engine

import com.wasimaster.wmsuite.calendar.Freq
import com.wasimaster.wmsuite.calendar.RecurrenceExpander
import com.wasimaster.wmsuite.calendar.RecurrenceRule
import com.wasimaster.wmsuite.calendar.Until
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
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
            rules = if (ruleChanged) edited.rules else master.rules.map { moved(it, master.start.local, delta) },
            start = newStart,
            end = newStart.plus(length),
            rdates = master.rdates.map { shifted(master, it, delta, newStart) },
            exdates = master.exdates.map { shifted(master, it, delta, newStart) },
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
                ops += ItemOp.Update(follow(master, o, delta).copy(recurrenceId = shifted(master, o.recurrenceId!!, delta, newStart)))
                kept++
            }
        }
        return EditPlan(ops, EditPreview(EditScope.ALL, Expansion.countFrom(updated, null), lost, kept, edited.attendees.size))
    }

    private fun planFollowing(master: Item, overrides: List<Item>, occurrence: LocalDateTime, edited: Item): EditPlan {
        val remaining = Expansion.countFrom(master, occurrence)
        val head = master.copy(rules = master.rules.map { cut(it, master, occurrence) }, sequence = master.sequence + 1)
        val delta = Duration.between(occurrence, edited.start.local)
        val tailRules = if (edited.rules == master.rules) {
            // COUNT counts the rule's own occurrences, EXDATEs among them and RDATEs not: what it has left.
            master.rules.map { r -> moved(r.count?.let { c -> r.copy(count = (c - ruleBefore(r, master, occurrence)).coerceAtLeast(1)) } ?: r, master.start.local, delta) }
        } else {
            // A new rule that kept the old COUNT (only its days changed) still means the series' total.
            edited.rules.mapIndexed { i, r ->
                val old = master.rules.getOrNull(i)
                if (old != null && r.count != null && r.count == old.count) r.copy(count = (r.count!! - ruleBefore(old, master, occurrence)).coerceAtLeast(1)) else r
            }
        }
        val tail = edited.copy(
            id = 0, uid = newUid(), masterId = null, recurrenceId = null,
            rules = tailRules,
            rdates = master.rdates.filter { Expansion.wallInSeries(master, it) >= occurrence }.map { shifted(master, it, delta, edited.start) },
            exdates = master.exdates.filter { Expansion.wallInSeries(master, it) >= occurrence }.map { shifted(master, it, delta, edited.start) },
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
                val ops = ArrayList<ItemOp>()
                ops += ItemOp.Update(
                    master.copy(
                        rules = master.rules.map { cut(it, master, occurrence) },
                        rdates = master.rdates.filter { Expansion.wallInSeries(master, it) < occurrence },
                        exdates = master.exdates.filter { Expansion.wallInSeries(master, it) < occurrence },
                        sequence = master.sequence + 1,
                    ),
                )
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

    /** How many of [rule]'s own occurrences come before [occurrence]: what its COUNT counts. */
    private fun ruleBefore(rule: RecurrenceRule, master: Item, occurrence: LocalDateTime): Int =
        RecurrenceExpander.expand(rule, master.start.local, Expansion.seriesZone(master)).takeWhile { it < occurrence }.take(100_000).count()

    /**
     * [rule] ending just before [occurrence], keeping COUNT as a count where it had one. A rule
     * already over by then (the occurrence is an RDATE past its end) is left as it is.
     */
    private fun cut(rule: RecurrenceRule, master: Item, occurrence: LocalDateTime): RecurrenceRule {
        if (RecurrenceExpander.expand(rule, master.start.local, Expansion.seriesZone(master), occurrence).firstOrNull() == null) return rule
        if (rule.count != null) return rule.copy(count = ruleBefore(rule, master, occurrence).coerceAtLeast(1))
        val until: Until = when (val s = master.start) {
            is TimeSpec.AllDay -> Until.OnDate(occurrence.toLocalDate().minusDays(1))
            is TimeSpec.Floating -> Until.Floating(occurrence.minusSeconds(1))
            is TimeSpec.Zoned -> Until.AtInstant(ZonedDateTime.of(occurrence, s.zone).toInstant().minusSeconds(1))
        }
        return rule.copy(count = null, until = until)
    }

    /**
     * [rule] for a series moved by [delta]: the weekdays and days of the month it names go along
     * when the move takes its occurrences (at the time of day of [start]) to other days, as does
     * its UNTIL, so a weekly Monday meeting dragged to Tuesday is on Tuesdays, not on Mondays
     * with one Tuesday first.
     */
    private fun moved(rule: RecurrenceRule, start: LocalDateTime, delta: Duration): RecurrenceRule {
        if (delta.isZero) return rule
        val days = ChronoUnit.DAYS.between(start.toLocalDate(), start.plus(delta).toLocalDate())
        val until = when (val u = rule.until) {
            is Until.AtInstant -> Until.AtInstant(u.instant.plus(delta))
            is Until.Floating -> Until.Floating(u.dateTime.plus(delta))
            is Until.OnDate -> Until.OnDate(u.date.plusDays(days))
            null -> null
        }
        // A daily rule's weekdays are a filter ("weekdays only"), and a BYSETPOS picks by place: both stay.
        if (days == 0L || rule.freq < Freq.WEEKLY || rule.bySetPos.isNotEmpty()) return rule.copy(until = until)
        val monthDays = rule.byMonthDay.map { if (it > 0) it + days.toInt() else it }
        return rule.copy(
            until = until,
            byDay = rule.byDay.map { it.copy(day = it.day.plus(days)) },
            // A day that would leave the month (the 31st plus one) cannot be written; those stay.
            byMonthDay = if (rule.byMonthDay.all { it > 0 } && monthDays.all { it in 1..31 }) monthDays else rule.byMonthDay,
            // Every other week: the weeks move with the days, or a pair of days splits across two weeks.
            wkst = if (rule.freq == Freq.WEEKLY && rule.interval > 1) rule.weekStart.plus(days) else rule.wkst,
        )
    }

    /**
     * An EXDATE, RDATE or RECURRENCE-ID of [master] moved by [delta] in the series' own wall time,
     * written like [start]. One kept in UTC and moved there would miss its occurrence by an hour
     * whenever the move crosses a clock change.
     */
    private fun shifted(master: Item, spec: TimeSpec, delta: Duration, start: TimeSpec): TimeSpec =
        start.withLocal(Expansion.wallInSeries(master, spec).plus(delta))

    /** [spec]'s wall time in the kind of [like]: a series keeps its zone when one occurrence is opened. */
    private fun kindOf(like: TimeSpec, spec: TimeSpec): TimeSpec = when (like) {
        is TimeSpec.AllDay -> TimeSpec.AllDay(spec.date)
        is TimeSpec.Floating -> TimeSpec.Floating(spec.local)
        is TimeSpec.Zoned -> TimeSpec.Zoned(spec.local, like.zone)
    }
}
