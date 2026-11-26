package com.wasimaster.wmcalendar.engine

import com.wasimaster.wmsuite.calendar.Freq
import com.wasimaster.wmsuite.calendar.RecurrenceExpander
import com.wasimaster.wmsuite.calendar.RecurrenceRule
import com.wasimaster.wmsuite.calendar.Until
import com.wasimaster.wmsuite.calendar.WeekdayNum
import com.wasimaster.wmsuite.platform.randomUuid
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.YearMonth
import kotlin.time.Duration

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
    fun newUid(): String = randomUuid() + "@wmcalendar"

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
                    // A new one is no object at the source yet; one changed before stays its own object there.
                    extra = CollectionKeys.unbound(edited.extra) + (existing?.extra?.filterKeys(CollectionKeys::isSourceBound) ?: emptyMap()),
                )
                EditPlan(listOf(if (existing != null) ItemOp.Update(o) else ItemOp.Insert(o)), EditPreview(EditScope.THIS, 1, 0, 0, edited.attendees.size))
            }
            EditScope.ALL -> planAll(master, overrides, occurrence, edited)
            EditScope.FOLLOWING -> planFollowing(master, overrides, occurrence, edited)
        }
    }

    private fun planAll(master: Item, overrides: List<Item>, occurrence: LocalDateTime, edited: Item): EditPlan {
        // How far the opened occurrence moved; the whole series moves the same way.
        val move = Move(master, occurrence, edited.start.local)
        val length = Duration.between(edited.start.local, edited.end.local)
        val ruleChanged = edited.rules != master.rules
        val rules = if (ruleChanged) edited.rules else master.rules.map { move.rule(it) }
        val newStart = master.start.withLocal(move.wall(master.start.local)).let { kindOf(edited.start, it) }
        val updated = edited.copy(
            id = master.id, uid = master.uid, masterId = null, recurrenceId = null,
            rules = rules,
            start = newStart,
            end = newStart.plus(length),
            rdates = master.rdates.map { shifted(master, it, move, newStart) },
            exdates = master.exdates.map { shifted(master, it, move, newStart) },
            sequence = master.sequence + 1,
            extra = skipped(edited.extra, to = move::wall),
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
                ops += ItemOp.Update(follow(master, o, move).copy(recurrenceId = shifted(master, o.recurrenceId!!, move, newStart)))
                kept++
            }
        }
        return EditPlan(ops, EditPreview(EditScope.ALL, Expansion.countFrom(updated, null), lost, kept, edited.attendees.size))
    }

    private fun planFollowing(master: Item, overrides: List<Item>, occurrence: LocalDateTime, edited: Item): EditPlan {
        val remaining = Expansion.countFrom(master, occurrence)
        val head = master.copy(rules = master.rules.map { cut(it, master, occurrence) }, sequence = master.sequence + 1)
        val move = Move(master, occurrence, edited.start.local)
        // COUNT counts the rule's own occurrences, EXDATEs among them and RDATEs not: what it has
        // left. Split at an RDATE, the new series starts on a day that is not the rule's, and its
        // DTSTART counts as one of the COUNT all the same: one more, or the last one went missing.
        fun left(old: RecurrenceRule, c: Int): Int {
            val onRule = RecurrenceExpander.expand(old, master.start.local, Expansion.seriesZone(master), occurrence).firstOrNull() == occurrence
            return (c - ruleBefore(old, master, occurrence)).coerceAtLeast(0) + if (onRule) 0 else 1
        }
        val tailRules = if (edited.rules == master.rules) {
            master.rules.map { r -> move.rule(r.count?.let { c -> r.copy(count = left(r, c).coerceAtLeast(1)) } ?: r) }
        } else {
            // A new rule that kept the old COUNT (only its days changed) still means the series' total.
            edited.rules.mapIndexed { i, r ->
                val old = master.rules.getOrNull(i)
                if (old != null && r.count != null && r.count == old.count) r.copy(count = left(old, r.count!!).coerceAtLeast(1)) else r
            }
        }
        val tail = edited.copy(
            id = 0, uid = newUid(), masterId = null, recurrenceId = null,
            rules = tailRules,
            rdates = master.rdates.filter { Expansion.wallInSeries(master, it) >= occurrence }.map { shifted(master, it, move, edited.start) },
            exdates = master.exdates.filter { Expansion.wallInSeries(master, it) >= occurrence }.map { shifted(master, it, move, edited.start) },
            sequence = 0,
            // A new series: the source ids of the one it was split off would make a push overwrite that one.
            extra = skipped(CollectionKeys.unbound(edited.extra), { it >= occurrence }, move::wall) + ("RELATED-TO" to master.uid),
        )
        val ops = ArrayList<ItemOp>()
        ops += ItemOp.Update(
            head.copy(
                rdates = master.rdates.filter { Expansion.wallInSeries(master, it) < occurrence },
                exdates = master.exdates.filter { Expansion.wallInSeries(master, it) < occurrence },
                extra = skipped(master.extra, { it < occurrence }) { it },
            ),
        )
        ops += ItemOp.Insert(tail, ref = 1)
        var lost = 0
        var kept = 0
        val sameRule = edited.rules == master.rules
        for (o in overrides) {
            val rid = Expansion.wallInSeries(master, o.recurrenceId!!)
            if (rid < occurrence) continue
            // The occurrence split at is the new series' first, which is the edit itself: kept,
            // the old change to it would cover that day's edit.
            if (rid == occurrence) {
                ops += ItemOp.Delete(o.id)
                continue
            }
            if (sameRule) {
                // Under the new series it is a new object at the source too.
                ops += ItemOp.Reparent(follow(master, o, move).let { it.copy(uid = tail.uid, recurrenceId = tail.start.withLocal(move.wall(rid)), extra = CollectionKeys.unbound(it.extra)) }, masterRef = 1)
                kept++
            } else {
                ops += ItemOp.Delete(o.id)
                lost++
            }
        }
        return EditPlan(ops, EditPreview(EditScope.FOLLOWING, remaining, lost, kept, edited.attendees.size))
    }

    /**
     * Plans deleting [occurrence] of [master] (or the whole of a one-off). [mine] are the person's
     * addresses: an invitation they attend keeps its SEQUENCE when they take occurrences out
     * here, since only the organiser's changes count up, and a local bump made the organiser's
     * next update look older than what is here.
     */
    fun planDelete(master: Item, overrides: List<Item>, occurrence: LocalDateTime, scope: EditScope, mine: Set<String> = emptySet()): EditPlan {
        val sequence = if (Invites.isInvite(master, mine)) master.sequence else master.sequence + 1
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
                ops += ItemOp.Update(master.copy(exdates = master.exdates + master.start.withLocal(occurrence), sequence = sequence))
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
                        sequence = sequence,
                    ),
                )
                val gone = overrides.filter { Expansion.wallInSeries(master, it.recurrenceId!!) >= occurrence }
                gone.forEach { ops += ItemOp.Delete(it.id) }
                EditPlan(ops, EditPreview(EditScope.FOLLOWING, Expansion.countFrom(master, occurrence), gone.size, 0, master.attendees.size))
            }
        }
    }

    /**
     * A changed occurrence as the series makes [move]: one changed only in its details
     * follows its occurrence to the new time, one the person moved on its own keeps where they put it.
     */
    private fun follow(master: Item, o: Item, move: Move): Item {
        val rid = Expansion.wallInSeries(master, o.recurrenceId!!)
        if (o.start.local != rid) return o
        val by = Duration.between(rid, move.wall(rid))
        return o.copy(start = o.start.plus(by), end = o.end.plus(by))
    }

    /**
     * Where [master]'s wall time [t] goes when the series is moved by dragging its occurrence at
     * [from] to [to], as [planEdit] moves it: a day named by its place in the month keeps its
     * place, so the times do not all move by the same length.
     */
    fun movedTo(master: Item, from: LocalDateTime, to: LocalDateTime, t: LocalDateTime): LocalDateTime {
        val move = Move(master, from, to)
        master.rules.forEach { move.rule(it) }
        return move.wall(t)
    }

    /**
     * [extra] with the occurrences a day-off rule took out ([SkipRule.SKIPPED]) kept to those
     * [keep] allows and moved [to] where the EXDATEs naming them go. Left as they were, the rule
     * no longer knew those EXDATEs for its own and kept the occurrences out for good.
     */
    private fun skipped(extra: Map<String, String>, keep: (LocalDateTime) -> Boolean = { true }, to: (LocalDateTime) -> LocalDateTime): Map<String, String> {
        val text = extra[SkipRule.SKIPPED] ?: return extra
        val list = text.split(',').mapNotNull { runCatching { LocalDateTime.parse(it.trim()) }.getOrNull() }.filter(keep).map(to)
        return if (list.isEmpty()) extra - SkipRule.SKIPPED else extra + (SkipRule.SKIPPED to list.joinToString(","))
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
     * A series moved by dragging its occurrence at [from] to [to]: how its rules and wall times go.
     *
     * Every wall time moves by the same length of time, and the weekdays and days of the month a
     * rule names go along when that takes its occurrences to other days, as does its UNTIL, so a
     * weekly Monday meeting dragged to Tuesday is on Tuesdays, not on Mondays with one Tuesday
     * first. A day a rule names by its place in the month ("the 2nd Tuesday", "the last Friday")
     * goes instead to the place the dragged one took, in every month: the 2nd Tuesday dragged to
     * the 3rd Thursday is the 3rd Thursday of each month after, not the day nine days on.
     */
    private class Move(private val master: Item, from: LocalDateTime, to: LocalDateTime) {
        val delta: Duration = Duration.between(from, to)

        /**
         * The move seen at the series' own time of day, where its rules' occurrences are: the
         * dragged one may be an RDATE at another time, which crosses midnight where they do not.
         */
        private val was = from.toLocalDate().atTime(master.start.local.toLocalTime())
        private val now = was.plus(delta)

        /** Days the occurrences moved by, date to date, and what is left of the move within the day. */
        private val days = was.toLocalDate().daysBetween(now.toLocalDate())
        private val clock = delta.minusDays(days)
        private val months = monthsBetween(yearMonthFrom(was.toLocalDate()), yearMonthFrom(now.toLocalDate()))
        private val years = (now.year - was.year).toLong()

        /** The rules with a day named by its place, as they were and as they are moved. */
        private val placed = ArrayList<Pair<RecurrenceRule, RecurrenceRule>>()

        /** [rule] for the moved series. */
        fun rule(rule: RecurrenceRule): RecurrenceRule {
            if (delta.isZero) return rule
            val until = when (val u = rule.until) {
                // Moved in the series' wall time, as its occurrences are: moved in UTC, a move across
                // a clock change left an UNTIL at the last occurrence an hour short of it.
                is Until.AtInstant -> Until.AtInstant(
                    Expansion.seriesZone(master)?.let { z -> ZonedDateTime.of(LocalDateTime.ofInstant(u.instant, z).plus(delta), z).toInstant() } ?: u.instant.plus(delta),
                )
                is Until.Floating -> Until.Floating(u.dateTime.plus(delta))
                is Until.OnDate -> Until.OnDate(u.date.plusDays(days))
                null -> null
            }
            // A daily rule's weekdays are a filter ("weekdays only"), and a BYSETPOS picks by place: both stay.
            if (days == 0L || rule.freq < Freq.WEEKLY || rule.bySetPos.isNotEmpty()) return rule.copy(until = until)
            val monthDays = rule.byMonthDay.map { if (it > 0) it + days.toInt() else it }
            val inMonth = inMonth(rule)
            val ranked = ranks(rule) && rule.byDay.any { it.ordinal != 0 }
            // A yearly date dragged into another month takes its month along: 30 March dragged
            // to 2 April is on 2 April every year, not still on 30 March.
            val dated = crossedMonth(rule)
            var out = rule.copy(
                until = until,
                byDay = rule.byDay.map { WeekdayNum(if (ranked && it.ordinal != 0) place(it, inMonth) else it.ordinal, it.day.plus(days)) },
                // A day that would leave the month (the 31st plus one) cannot be written; those stay.
                byMonthDay = dated ?: if (rule.byMonthDay.all { it > 0 } && monthDays.all { it in 1..31 }) monthDays else rule.byMonthDay,
                // Thanksgiving dragged into December is in December from then on.
                byMonth = if ((dated != null || (ranked && inMonth)) && rule.freq == Freq.YEARLY && months != 0L) rule.byMonth.map { Math2.floorMod(it - 1 + months.toInt(), 12) + 1 } else rule.byMonth,
                // Every other week: the weeks move with the days, or a pair of days splits across two weeks.
                wkst = if (rule.freq == Freq.WEEKLY && rule.interval > 1) rule.weekStart.plus(days) else rule.wkst,
            )
            if (!ranked) return out
            placed += rule to out
            // Its occurrences no longer all move by the same time: its UNTIL goes where its last one goes.
            val last = rule.until?.let { RecurrenceExpander.expand(rule, master.start.local, Expansion.seriesZone(master)).take(100_000).lastOrNull() }
            if (last != null) {
                val t = moved(last, listOf(rule to out)) ?: last.plus(delta)
                val zone = Expansion.seriesZone(master) ?: TimeZone.UTC
                out = out.copy(
                    until = when (rule.until) {
                        is Until.AtInstant -> Until.AtInstant(ZonedDateTime.of(t, zone).toInstant())
                        is Until.Floating -> Until.Floating(t)
                        is Until.OnDate -> Until.OnDate(t.toLocalDate())
                        null -> null
                    },
                )
                placed[placed.size - 1] = rule to out
            }
            return out
        }

        /**
         * The days of the month a yearly [rule] with months and days of the month lands on after
         * a drag that takes them into another month, the same month for each; null otherwise.
         */
        private fun crossedMonth(rule: RecurrenceRule): List<Int>? {
            if (rule.freq != Freq.YEARLY || months == 0L || rule.byMonth.isEmpty() || rule.byMonthDay.isEmpty() || rule.byDay.isNotEmpty()) return null
            val date = was.toLocalDate()
            if (rule.byMonthDay.any { it !in 1..date.lengthOfMonth() }) return null
            val moved = rule.byMonthDay.map { date.withDayOfMonth(it).plusDays(days) }
            val target = yearMonthFrom(now.toLocalDate())
            return if (moved.all { yearMonthFrom(it) == target }) moved.map { it.day } else null
        }

        /** Where the series' wall time [t] goes. Call [rule] on every rule first. */
        fun wall(t: LocalDateTime): LocalDateTime = moved(t, placed) ?: t.plus(delta)

        /** [t] moved as an occurrence of one of [rules] on a day named by its place, if it is one. */
        private fun moved(t: LocalDateTime, rules: List<Pair<RecurrenceRule, RecurrenceRule>>): LocalDateTime? {
            val date = t.toLocalDate()
            for ((old, new) in rules) {
                val inMonth = inMonth(old)
                for ((j, w) in old.byDay.withIndex()) {
                    if (w.ordinal == 0 || w.day != date.dayOfWeek || placeOf(date, w.ordinal < 0, inMonth) != w.ordinal) continue
                    val day = nth(new.byDay[j], date, inMonth) ?: continue
                    return day.atTime(t.toLocalTime()).plus(clock)
                }
            }
            return null
        }

        /** [w]'s new place: the dragged one's, and the others' moved by as many. */
        private fun place(w: WeekdayNum, inMonth: Boolean): Int {
            val back = w.ordinal < 0
            val before = placeOf(was.toLocalDate(), back, inMonth)
            val after = placeOf(now.toLocalDate(), back, inMonth)
            if (w.day == was.dayOfWeek && w.ordinal == before) {
                // A 5th is in some months only: dragged there it is the last, as a 5th from the end is the 1st.
                return if (inMonth && kotlin.math.abs(after) == 5) placeOf(now.toLocalDate(), !back, true) else after
            }
            val max = if (inMonth) 5 else 53
            val n = w.ordinal + (after - before)
            return if (back) n.coerceIn(-max, -1) else n.coerceIn(1, max)
        }

        /** The day [w] names in the month (or year) [date]'s one moves to, if there is one. */
        private fun nth(w: WeekdayNum, date: LocalDate, inMonth: Boolean): LocalDate? {
            if (inMonth) {
                val month = yearMonthFrom(date).plusMonths(months)
                return month.atDay(1).dayOfWeekInMonth(w.ordinal, w.day).takeIf { yearMonthFrom(it) == month }
            }
            val year = date.year + years
            val d = if (w.ordinal > 0) {
                LocalDate.of(year.toInt(), 1, 1).nextOrSame(w.day).plusWeeks(w.ordinal - 1L)
            } else {
                LocalDate.of(year.toInt(), 12, 31).previousOrSame(w.day).minusWeeks(-w.ordinal - 1L)
            }
            return d.takeIf { it.year.toLong() == year }
        }

        companion object {
            /** Whole months from [a] to [b]: ChronoUnit.MONTHS.between for year-months. */
            fun monthsBetween(a: YearMonth, b: YearMonth): Long = (b.year - a.year) * 12L + (b.month.value - a.month.value)

            /** Whether a place in [rule]'s BYDAY counts in the month (else in the year), as RFC 5545 reads it. */
            fun inMonth(rule: RecurrenceRule) = rule.freq == Freq.MONTHLY || rule.byMonth.isNotEmpty()

            /** Whether [rule]'s BYDAY places mean anything: a weekly rule's do not, nor a yearly one's with BYWEEKNO. */
            fun ranks(rule: RecurrenceRule) = rule.freq == Freq.MONTHLY || (rule.freq == Freq.YEARLY && (rule.byMonth.isNotEmpty() || rule.byWeekNo.isEmpty()))

            /** [date]'s place among its weekday in its month (or year): 2 for the 2nd, -1 for the last when counted from the end. */
            fun placeOf(date: LocalDate, back: Boolean, inMonth: Boolean): Int {
                val at = if (inMonth) date.day else date.dayOfYear
                val length = if (inMonth) date.lengthOfMonth() else date.lengthOfYear()
                return if (back) -((length - at) / 7 + 1) else (at - 1) / 7 + 1
            }
        }
    }

    /**
     * An EXDATE, RDATE or RECURRENCE-ID of [master] taken along by [move] in the series' own wall
     * time, written like [start]. One kept in UTC and moved there would miss its occurrence by an
     * hour whenever the move crosses a clock change.
     */
    private fun shifted(master: Item, spec: TimeSpec, move: Move, start: TimeSpec): TimeSpec =
        start.withLocal(move.wall(Expansion.wallInSeries(master, spec)))

    /** [spec]'s wall time in the kind of [like]: a series keeps its zone when one occurrence is opened. */
    private fun kindOf(like: TimeSpec, spec: TimeSpec): TimeSpec = when (like) {
        is TimeSpec.AllDay -> TimeSpec.AllDay(spec.date)
        is TimeSpec.Floating -> TimeSpec.Floating(spec.local)
        is TimeSpec.Zoned -> TimeSpec.Zoned(spec.local, like.zone)
    }
}
