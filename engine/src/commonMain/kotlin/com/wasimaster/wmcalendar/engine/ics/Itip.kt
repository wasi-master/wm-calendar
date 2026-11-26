package com.wasimaster.wmcalendar.engine.ics

import com.wasimaster.wmcalendar.engine.Attendee
import com.wasimaster.wmcalendar.engine.CollectionKeys
import com.wasimaster.wmcalendar.engine.EditPlan
import com.wasimaster.wmcalendar.engine.EditPlanner
import com.wasimaster.wmcalendar.engine.EditScope
import com.wasimaster.wmcalendar.engine.Expansion
import com.wasimaster.wmcalendar.engine.Invites
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.ItemOp
import com.wasimaster.wmcalendar.engine.Partstat
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant

/** The iTIP methods of RFC 5546. */
enum class ItipMethod { PUBLISH, REQUEST, REPLY, ADD, CANCEL, REFRESH, COUNTER, DECLINECOUNTER }

/** What changed between the copy in the calendar and an updated invitation. */
enum class InviteChange { TIME, PLACE, TITLE, REPEAT, NOTES, GUESTS }

/** What an invitation file means for the calendar. */
sealed interface ItipOutcome {
    /** Not in the calendar yet; [splits] as for [Update]. */
    data class New(val series: IcsSeries, val splits: List<IcsSeries> = emptyList()) : ItipOutcome

    /**
     * A newer copy of one the calendar has, merged over it; [changes] says what moved. A change
     * to one occurrence and every later one (RANGE=THISANDFUTURE) splits the series the way the
     * app's own "this and following" edit does: [series] ends before it and [splits] go on from
     * there, each a series of its own. Series split off earlier that this copy replaces are in
     * [removed], by UID.
     */
    data class Update(
        val series: IcsSeries,
        val changes: Set<InviteChange>,
        val splits: List<IcsSeries> = emptyList(),
        val removed: List<String> = emptyList(),
    ) : ItipOutcome

    /** The same as the copy the calendar has, or older (a lower SEQUENCE): nothing to do. */
    data object Current : ItipOutcome

    /**
     * The organiser called it off: the whole series when [occurrences] is empty and [from] is
     * null; else those occurrences, and with [from] that one and every one after it.
     */
    data class Cancel(val uid: String, val occurrences: List<TimeSpec>, val from: TimeSpec? = null) : ItipOutcome

    /** A guest answered an invitation the person sent. */
    data class Reply(val uid: String, val occurrence: TimeSpec?, val email: String, val answer: Partstat) : ItipOutcome

    /** A method this app does not act on (COUNTER, REFRESH…). */
    data class Unsupported(val method: String) : ItipOutcome
}

/**
 * Invitations sent as calendar files (iMIP, the .ics attached to an invitation email): reading
 * one against what the calendar holds, and writing the answer to send back.
 *
 * A series the calendar split because the organiser changed one occurrence "and every later
 * one" lives on as several series, each later one named in the one before ([splitUids]). The
 * organiser still names those occurrences by the first series' UID and their original times,
 * so the functions here take the split-off series too and find the occurrence where it is now.
 */
object Itip {
    data class Message(val method: ItipMethod, val series: List<IcsSeries>) {
        val first: IcsSeries? get() = series.firstOrNull()
    }

    /** The invitation in [text], or null when it is a plain calendar file with no method. */
    fun read(text: String, zone: TimeZone = TimeZone.UTC): Message? {
        val cal = IcsCodec.decode(text, zone, keepOrphans = true)
        val m = cal.method ?: return null
        val method = ItipMethod.entries.firstOrNull { it.name == m } ?: return null
        if (cal.series.isEmpty()) return null
        return Message(method, cal.series)
    }

    /**
     * What [message] does to a calendar holding [existing] (same UID), or nothing. [splits]
     * are the series split off [existing] before ([family] finds them).
     */
    fun outcome(message: Message, existing: IcsSeries?, splits: List<IcsSeries> = emptyList()): ItipOutcome {
        val incoming = message.first ?: return ItipOutcome.Unsupported(message.method.name)
        val one = incoming.master
        // A file may carry other events too: only the first one's own components are read.
        val mineOnly = message.series.filter { it.uid == incoming.uid }
        return when (message.method) {
            ItipMethod.PUBLISH, ItipMethod.REQUEST, ItipMethod.ADD -> {
                val rid = one.recurrenceId
                if (existing == null || rid == null) request(incoming, existing, splits)
                else route(existing, rid, splits).let { (s, r) -> occurrence(one.copy(uid = s.uid, recurrenceId = r), s) }
            }
            // A cancel or an answer to an older version than the calendar holds (SEQUENCE lower) is out of date.
            ItipMethod.CANCEL -> if (one.recurrenceId == null) {
                if (stale(one, existing)) ItipOutcome.Current else ItipOutcome.Cancel(one.uid, emptyList())
            } else {
                val live = mineOnly.map { it.master }.filter { c -> c.recurrenceId != null && !staleIn(c, existing, splits) }
                if (live.isEmpty()) return ItipOutcome.Current
                val (ranged, single) = live.partition { isRange(it) }
                val from = ranged.map { inSeries(existing, it.recurrenceId!!) }.minByOrNull { wall(existing, it) }
                ItipOutcome.Cancel(
                    one.uid,
                    single.map { inSeries(existing, it.recurrenceId!!) }.filter { from == null || wall(existing, it) < wall(existing, from) },
                    from,
                )
            }
            ItipMethod.REPLY -> {
                val who = one.attendees.firstOrNull() ?: return ItipOutcome.Unsupported("REPLY")
                if (one.recurrenceId == null && stale(one, existing)) return ItipOutcome.Current
                if (one.recurrenceId != null && staleIn(one, existing, splits)) return ItipOutcome.Current
                ItipOutcome.Reply(one.uid, one.recurrenceId?.let { inSeries(existing, it) }, Invites.norm(who.email), who.partstat)
            }
            else -> ItipOutcome.Unsupported(message.method.name)
        }
    }

    /**
     * Whether [one] has a lower SEQUENCE than the copy of it in [existing]: the series', or for one
     * occurrence that occurrence's own copy (an occurrence never changed has no number of its own).
     */
    private fun stale(one: Item, existing: IcsSeries?): Boolean {
        existing ?: return false
        val m = existing.master
        // One occurrence kept on its own: its number is the event's.
        if (!m.isRecurring && one.recurrenceId != null) return names(m, one.recurrenceId) && one.sequence < m.sequence
        val mine = one.recurrenceId?.let { r -> existing.overrides.firstOrNull { o -> o.recurrenceId?.let { Expansion.wallInSeries(m, it) } == Expansion.wallInSeries(m, r) } ?: return false } ?: m
        return one.sequence < mine.sequence
    }

    /** [stale] for one occurrence, compared where it is now: in the series or in one split off it. */
    private fun staleIn(one: Item, existing: IcsSeries?, splits: List<IcsSeries>): Boolean {
        existing ?: return false
        val (s, r) = route(existing, one.recurrenceId!!, splits)
        return stale(one.copy(recurrenceId = r), s)
    }

    private fun isRange(i: Item) = i.recurrenceId != null && i.extra[IcsCodec.EXTRA_RANGE] != null

    private fun wall(existing: IcsSeries?, t: TimeSpec): LocalDateTime = existing?.let { Expansion.wallInSeries(it.master, t) } ?: t.local

    /**
     * An occurrence id as the series in the calendar counts it: an organiser may write
     * RECURRENCE-ID in UTC for a series that repeats in its own zone.
     */
    private fun inSeries(existing: IcsSeries?, rid: TimeSpec): TimeSpec {
        val start = existing?.master?.start
        return if (rid is TimeSpec.Zoned && start is TimeSpec.Zoned && rid.zone != start.zone) start.withLocal(Expansion.wallInSeries(existing.master, rid)) else rid
    }

    private fun request(incoming: IcsSeries, existing: IcsSeries?, splits: List<IcsSeries>): ItipOutcome {
        val one = incoming.master
        val rid = one.recurrenceId
        if (existing == null) {
            // One occurrence of a series the calendar does not have: it stands on its own.
            if (rid != null) return ItipOutcome.New(IcsSeries(alone(one)))
            // A whole series with a change "from here on" in it: split as it would be on arriving later.
            val ranged = incoming.overrides.filter(::isRange)
            if (ranged.isEmpty() || !one.isRecurring) return ItipOutcome.New(IcsSeries(one, incoming.overrides.map(::plain)))
            val chain = withRanges(IcsSeries(one, incoming.overrides.filterNot(::isRange)), ranged)
            return ItipOutcome.New(chain.first(), chain.drop(1))
        }
        return whole(incoming, existing, splits)
    }

    /** An update to one occurrence: it replaces that occurrence's own copy, if any; one "and every later one" splits the series there. */
    private fun occurrence(one: Item, existing: IcsSeries): ItipOutcome {
        val rid = one.recurrenceId!!
        val m = existing.master
        if (!m.isRecurring) {
            // The calendar holds one occurrence on its own (an invitation to just that one): this is
            // a newer copy of it, or of another occurrence, which stands on its own beside it.
            if (!names(m, rid)) return ItipOutcome.New(IcsSeries(alone(one).let { it.copy(uid = it.uid + "#" + Expansion.wallInSeries(it, rid).toString().filter(Char::isDigit)) }))
            if (one.sequence < m.sequence) return ItipOutcome.Current
            val merged = keepPersonal(alone(one), m)
            val changes = changes(m, merged)
            if (changes.isEmpty() && one.sequence == m.sequence && same(IcsSeries(merged), existing)) return ItipOutcome.Current
            return ItipOutcome.Update(IcsSeries(merged), changes)
        }
        val wall = Expansion.wallInSeries(m, rid)
        val old = existing.overrides.firstOrNull { o -> o.recurrenceId?.let { Expansion.wallInSeries(m, it) } == wall }
        if (old != null && one.sequence < old.sequence) return ItipOutcome.Current
        // The occurrence as the series has it: the master's times moved to that day, both ends.
        val base = old ?: m.copy(
            start = m.start.withLocal(wall), end = m.end.withLocal(wall.plus(Duration.between(m.start.local, m.end.local))),
            rules = emptyList(), rdates = emptyList(), exdates = emptyList(),
        )
        if (isRange(one) && m.isRecurring) {
            // From the first occurrence on, it is the series itself (a split-off one's included): numbered as the series is.
            if (wall == m.start.local && one.sequence < m.sequence) return ItipOutcome.Current
            val changes = changes(base, keepPersonal(plain(one), old ?: m))
            val (head, tail) = following(one, existing)
            // The same change again (a second copy of the email): nothing to do.
            if (tail == null && same(head, existing)) return ItipOutcome.Current
            return ItipOutcome.Update(head, changes, listOfNotNull(tail))
        }
        val merged = keepPersonal(plain(one), old ?: m)
        val changes = changes(base, merged)
        if (old != null && changes.isEmpty() && one.sequence == old.sequence) return ItipOutcome.Current
        val overrides = existing.overrides.filter { o -> o.recurrenceId?.let { Expansion.wallInSeries(m, it) } != wall } + merged
        return ItipOutcome.Update(IcsSeries(existing.master, overrides), changes)
    }

    /** A new copy of the whole series, over [existing] and whatever split off it. */
    private fun whole(incoming: IcsSeries, existing: IcsSeries, splits: List<IcsSeries>): ItipOutcome {
        val one = incoming.master
        val m = existing.master
        val standalone = m.extra[ALONE_KEY]?.let(::readSpec)?.takeIf { !m.isRecurring }
        // One occurrence held on its own has its own number, not the series'.
        if (standalone == null && one.sequence < m.sequence) return ItipOutcome.Current
        val merged = keepPersonal(plain(one), m)
        // Every changed occurrence the calendar holds, by its original time, wherever it went.
        val held = if (standalone == null) held(existing, splits)
        else mapOf(Expansion.wallInSeries(merged, standalone) to m.copy(recurrenceId = standalone, extra = m.extra - ALONE_KEY))
        val fresh = incoming.overrides.filterNot(::isRange).map { o ->
            val w = Expansion.wallInSeries(merged, o.recurrenceId!!)
            val mine = held[w]
            // RFC 5546 numbers each component: an occurrence changed later than this copy (a newer
            // email read first) keeps that change, named as this copy names it.
            if (mine != null && mine.sequence > maxOf(o.sequence, one.sequence)) mine.copy(uid = merged.uid, recurrenceId = o.recurrenceId) else keepPersonal(plain(o), mine ?: m)
        }
        val newer = held.filter { (w, o) -> o.sequence > one.sequence && fresh.none { Expansion.wallInSeries(merged, it.recurrenceId!!) == w } }
            .map { (w, o) -> o.copy(uid = merged.uid, recurrenceId = merged.start.withLocal(w)) }
        val chain = withRanges(IcsSeries(merged, fresh + newer), incoming.overrides.filter(::isRange).takeIf { merged.isRecurring } ?: emptyList())
        val head = chain.first()
        val tails = chain.drop(1)
        val removed = family(existing, splits).drop(1).map { it.uid }.filter { u -> tails.none { it.uid == u } }
        val before = listOf(existing) + splits
        if (removed.isEmpty() && chain.all { s -> before.any { it.uid == s.uid && same(it, s) } }) return ItipOutcome.Current
        return ItipOutcome.Update(head, changes(m, merged), tails, removed)
    }

    /** [head] with each change "from here on" in [ranged] made, in order: the head and the series split off it. */
    private fun withRanges(head: IcsSeries, ranged: List<Item>): List<IcsSeries> {
        val chain = arrayListOf(head)
        for (r in ranged.sortedBy { Expansion.wallInSeries(head.master, it.recurrenceId!!) }) {
            val (s, rid) = route(chain.first(), r.recurrenceId!!, chain.drop(1))
            val i = chain.indexOfFirst { it.uid == s.uid }
            val (h, tail) = following(r.copy(uid = s.uid, recurrenceId = rid), s)
            chain[i] = h
            if (tail != null) chain.add(i + 1, tail)
        }
        return chain
    }

    /**
     * [existing] with [one], a change to its occurrence [Item.recurrenceId] and every later one,
     * made as "this and following" makes it ([EditPlanner]): the series up to it, and the rest
     * as a series of its own, or null when the change starts at the first occurrence.
     */
    private fun following(one: Item, existing: IcsSeries): Pair<IcsSeries, IcsSeries?> {
        val m = existing.master
        val wall = Expansion.wallInSeries(m, one.recurrenceId!!)
        // Later occurrences keep their own changes (the planner drops the one at the split, which
        // this replaces), but a copy made only to hold a guest's answer has no change of its own
        // and takes the organiser's.
        val rest = existing.overrides.filter { o -> Expansion.wallInSeries(m, o.recurrenceId!!) <= wall || !answersOnly(m, o) }
        val start = sameKind(m.start, one.start)
        // The series' fields with the occurrence's new ones: its repeat stays, moved with it.
        val edited = keepPersonal(plain(one), m).copy(
            start = start, end = sameKind(m.start, one.end).let { if (it < start) start else it },
            recurrenceId = null, rules = m.rules, rdates = m.rdates, exdates = m.exdates,
        )
        val (head, tail) = planned(IcsSeries(m, rest)) { mm, oo -> EditPlanner.planEdit(mm, oo, wall, edited.copy(id = mm.id), EditScope.FOLLOWING) }
        val records = splitsOf(m)
        val h = head ?: return IcsSeries(edited, emptyList()) to null
        if (tail == null) {
            // The whole series changed, from its first occurrence: it is the organiser's newer copy of it.
            val moved = records.map { it.copy(from = EditPlanner.movedTo(m, wall, start.local, it.from)) }
            return IcsSeries(h.master.copy(sequence = maxOf(m.sequence, one.sequence), extra = h.master.extra - SPLIT_KEY + splitExtra(moved)), h.overrides) to null
        }
        // Named after where it split, so the same change read twice makes the same series.
        val uid = m.uid + "#" + wall.toString().filter(Char::isDigit)
        // Splits already made later on are in the new series' span now: it names them.
        val kept = records.filter { it.from < wall } + Split(wall, uid)
        val later = records.filter { it.from >= wall }.map { it.copy(from = EditPlanner.movedTo(m, wall, tail.master.start.local, it.from)) }
        // The series up to here is the same version as before: only the organiser's copy of the rest is newer.
        val headMaster = h.master.copy(sequence = m.sequence, extra = h.master.extra - SPLIT_KEY + splitExtra(kept))
        val tailMaster = tail.master.copy(uid = uid, sequence = one.sequence, extra = tail.master.extra - SPLIT_KEY + splitExtra(later))
        return IcsSeries(headMaster, h.overrides) to IcsSeries(tailMaster, tail.overrides.map { it.copy(uid = uid) })
    }

    /** Marks an event that is one occurrence of a series kept on its own, with that occurrence's RECURRENCE-ID. */
    private const val ALONE_KEY = "ics:alone"

    /** [one], a changed occurrence of a series the calendar does not have, as an event of its own that knows which occurrence it is. */
    private fun alone(one: Item): Item = one.copy(
        recurrenceId = null, rules = emptyList(), rdates = emptyList(), exdates = emptyList(),
        extra = one.extra - IcsCodec.EXTRA_RANGE + (ALONE_KEY to writeSpec(one.recurrenceId!!)),
    )

    /**
     * Whether the event [m] kept on its own is the occurrence [rid] names: compared as moments
     * (by day for whole days). One not marked was kept before this mark existed: taken to be it.
     */
    private fun names(m: Item, rid: TimeSpec): Boolean {
        val mine = m.extra[ALONE_KEY]?.let(::readSpec) ?: return true
        return if (mine.isAllDay || rid.isAllDay) mine.date == rid.date else mine.instant(TimeZone.UTC) == rid.instant(TimeZone.UTC)
    }

    private fun writeSpec(t: TimeSpec): String = when (t) {
        is TimeSpec.AllDay -> "D:${t.date}"
        is TimeSpec.Floating -> "F:${t.local}"
        is TimeSpec.Zoned -> "Z:${t.local}|${t.zone.id}"
    }

    private fun readSpec(text: String): TimeSpec? = runCatching {
        val v = text.substring(2)
        when (text[0]) {
            'D' -> TimeSpec.AllDay(LocalDate.parse(v))
            'F' -> TimeSpec.Floating(LocalDateTime.parse(v))
            else -> TimeSpec.Zoned(LocalDateTime.parse(v.substringBefore('|')), TimeZone.of(v.substringAfter('|')))
        }
    }.getOrNull()

    /** Whether [o] is [m]'s occurrence as the series has it, but for the guests' answers. */
    private fun answersOnly(m: Item, o: Item): Boolean {
        val wall = Expansion.wallInSeries(m, o.recurrenceId!!)
        val start = m.start.withLocal(wall)
        fun n(i: Item) = i.copy(
            id = 0, collectionId = 0, masterId = null, recurrenceId = null, rules = emptyList(), rdates = emptyList(), exdates = emptyList(),
            sequence = 0, extra = emptyMap(), alarms = emptyList(), created = null, modified = null,
            attendees = i.attendees.map { it.copy(partstat = Partstat.NEEDS_ACTION, isSelf = false) },
        )
        return n(o) == n(m.copy(start = start, end = start.plus(m.duration)))
    }

    /** Whether [wall] is one of [m]'s occurrences. */
    private fun occurs(m: Item, wall: LocalDateTime): Boolean =
        if (!m.isRecurring) m.start.local == wall else Expansion.recurrenceSet(m).occurrences(wall).firstOrNull() == wall

    /** [t] as a time like [like]: in the series' own zone, so a split-off series repeats on the same clock. */
    private fun sameKind(like: TimeSpec, t: TimeSpec): TimeSpec = when {
        like is TimeSpec.Zoned && t is TimeSpec.Zoned && t.zone != like.zone -> TimeSpec.Zoned(t.local.atZone(t.zone).withZoneSameInstant(like.zone).toLocalDateTime(), like.zone)
        else -> t
    }

    /**
     * [s] after the plan [make] draws up for it, as series: the series (null when the plan
     * deletes it) and the one a "this and following" plan splits off. Each item gets an id of
     * its own for the planner to name, and its own back after.
     */
    private fun planned(s: IcsSeries, make: (Item, List<Item>) -> EditPlan): Pair<IcsSeries?, IcsSeries?> {
        val m = s.master.copy(id = -1)
        val os = s.overrides.mapIndexed { i, o -> o.copy(id = -2L - i) }
        val ids = mapOf(-1L to s.master.id) + s.overrides.mapIndexed { i, o -> -2L - i to o.id }
        var head: Item? = m
        val kept = os.toMutableList()
        var tail: Item? = null
        val moved = ArrayList<Item>()
        for (op in make(m, os).ops) when (op) {
            is ItemOp.Update -> if (op.item.id == -1L) head = op.item else for (k in kept.indices) if (kept[k].id == op.item.id) kept[k] = op.item
            is ItemOp.Delete -> if (op.itemId == -1L) head = null else kept.removeAll { it.id == op.itemId }
            is ItemOp.Insert -> if (op.item.recurrenceId == null) tail = op.item else kept += op.item
            is ItemOp.Reparent -> {
                kept.removeAll { it.id == op.item.id }
                moved += op.item.copy(id = 0, masterId = null)
            }
        }
        val masterId = s.master.id.takeIf { it != 0L }
        val h = head?.let { hm -> IcsSeries(hm.copy(id = s.master.id), kept.map { it.copy(id = ids[it.id] ?: 0, masterId = masterId ?: it.masterId?.takeIf { id -> id > 0 }) }) }
        return h to tail?.let { IcsSeries(it.copy(id = 0), moved) }
    }

    /**
     * Where a series was split: from its wall time [from] on it is the series [uid]. Its
     * occurrences are as much later as its first one is than [from], read from that series
     * itself, as a later change to all of it moves it.
     */
    private data class Split(val from: LocalDateTime, val uid: String)

    /**
     * [wall], a time of [s] from where [r] split it, where the series split off there has it: moved
     * as that split moved the series, which for a day named by its place in the month ("the 2nd
     * Tuesday") is not the same length of time for every one.
     */
    private fun onward(s: IcsSeries, r: Split, tail: IcsSeries, wall: LocalDateTime): LocalDateTime =
        EditPlanner.movedTo(s.master, r.from, tail.master.start.local, wall)

    /** [onward] the other way: [wall], a time of [tail], where [s] had it before the split. */
    private fun backward(r: Split, tail: IcsSeries, wall: LocalDateTime): LocalDateTime =
        EditPlanner.movedTo(tail.master, tail.master.start.local, r.from, wall)

    /** Where a split-off series is named in the one it split from, one "time|uid" a line. */
    private const val SPLIT_KEY = "ics:split"

    private fun splitsOf(m: Item): List<Split> = m.extra[SPLIT_KEY]?.lines()?.mapNotNull { line ->
        val p = line.split('|', limit = 2)
        if (p.size < 2) return@mapNotNull null
        runCatching { Split(LocalDateTime.parse(p[0]), p[1]) }.getOrNull()
    } ?: emptyList()

    private fun splitExtra(list: List<Split>): Map<String, String> =
        if (list.isEmpty()) emptyMap() else mapOf(SPLIT_KEY to list.sortedBy { it.from }.joinToString("\n") { "${it.from}|${it.uid}" })

    /** The UIDs of the series split off [s] by a change to "this and every later" occurrence. */
    fun splitUids(s: IcsSeries): List<String> = splitsOf(s.master).map { it.uid }

    /**
     * [head] and every series split off it, then off those, found by UID through [find]: what
     * [outcome], [cancelled] and [replied] take as the series and its splits.
     */
    fun family(head: IcsSeries, find: (String) -> IcsSeries?): List<IcsSeries> {
        val out = arrayListOf(head)
        var i = 0
        while (i < out.size && out.size < 1000) {
            for (u in splitUids(out[i])) if (out.none { it.uid == u }) find(u)?.let { out += it }
            i++
        }
        return out
    }

    /** [family] from series already at hand. */
    private fun family(head: IcsSeries, splits: List<IcsSeries>): List<IcsSeries> = family(head) { u -> splits.firstOrNull { it.uid == u } }

    /**
     * The series of [head]'s family holding its occurrence [rid] now, and that occurrence's id as
     * that series counts it: past where the series was split, in the series split off, moved as
     * the split moved it.
     */
    private fun route(head: IcsSeries, rid: TimeSpec, splits: List<IcsSeries>): Pair<IcsSeries, TimeSpec> {
        var s = head
        var spec = rid
        val seen = HashSet<String>()
        while (seen.add(s.uid)) {
            val wall = Expansion.wallInSeries(s.master, spec)
            val r = splitsOf(s.master).filter { it.from <= wall }.maxByOrNull { it.from } ?: break
            val tail = splits.firstOrNull { it.uid == r.uid } ?: break
            spec = tail.master.start.withLocal(onward(s, r, tail, wall))
            s = tail
        }
        return s to spec
    }

    /** Every changed occurrence in [head]'s family, by the wall time [head] gave it first. */
    private fun held(head: IcsSeries, splits: List<IcsSeries>): Map<LocalDateTime, Item> {
        val out = LinkedHashMap<LocalDateTime, Item>()
        fun walk(s: IcsSeries, back: (LocalDateTime) -> LocalDateTime, seen: Set<String>) {
            for (o in s.overrides) {
                val w = back(Expansion.wallInSeries(s.master, o.recurrenceId!!))
                if (w !in out) out[w] = o
            }
            for (r in splitsOf(s.master)) {
                if (r.uid in seen) continue
                val t = splits.firstOrNull { it.uid == r.uid } ?: continue
                walk(t, { w -> back(backward(r, t, w)) }, seen + r.uid)
            }
        }
        walk(head, { it }, setOf(head.uid))
        return out
    }

    /** What a calendar writes for an outcome: these series, each over the one with its UID, and the series named in [removed] deleted. */
    data class Writes(val put: List<IcsSeries>, val removed: List<String> = emptyList())

    /**
     * What the cancel [c] leaves of [head] and [splits]: each occurrence taken out, and from
     * [ItipOutcome.Cancel.from] on the series ended before it (its earlier changed occurrences
     * kept), as deleting "this" and "this and following" do. The whole family is removed when
     * the cancel is for the whole series or nothing of it is left.
     */
    fun cancelled(head: IcsSeries, c: ItipOutcome.Cancel, splits: List<IcsSeries> = emptyList()): Writes {
        val all = family(head, splits)
        if (c.occurrences.isEmpty() && c.from == null) return Writes(emptyList(), all.map { it.uid })
        val now = LinkedHashMap<String, IcsSeries?>()
        all.forEach { now[it.uid] = it }
        fun live() = all.mapNotNull { now[it.uid] }
        c.from?.let { from ->
            val (s, rid) = route(head, from, splits)
            val wall = Expansion.wallInSeries(s.master, rid)
            // The series split off from there on go with it.
            val gone = splitsOf(s.master).filter { it.from >= wall }.flatMap { r -> splits.firstOrNull { it.uid == r.uid }?.let { family(it, splits) } ?: emptyList() }
            gone.forEach { now[it.uid] = null }
            val (h, _) = planned(s) { m, o -> EditPlanner.planDelete(m, o, wall, EditScope.FOLLOWING) }
            now[s.uid] = h?.let { IcsSeries(it.master.copy(sequence = s.master.sequence, extra = it.master.extra - SPLIT_KEY + splitExtra(splitsOf(s.master).filter { r -> r.from < wall })), it.overrides) }
        }
        for (t in c.occurrences) {
            val (s0, rid) = route(head, t, live())
            val s = now[s0.uid] ?: continue
            if (!s.master.isRecurring) {
                // One occurrence held on its own goes when it is the one named.
                if (names(s.master, rid)) now[s.uid] = null
                continue
            }
            val wall = Expansion.wallInSeries(s.master, rid)
            // Already gone (the same email read twice): nothing to take out.
            if (!occurs(s.master, wall) && s.overrides.none { o -> Expansion.wallInSeries(s.master, o.recurrenceId!!) == wall }) continue
            val (h, _) = planned(s) { m, o -> EditPlanner.planDelete(m, o, wall, EditScope.THIS) }
            // Taking out an occurrence is not a new version of the series: the organiser's numbers stay comparable.
            now[s.uid] = h?.let { IcsSeries(it.master.copy(sequence = s.master.sequence), it.overrides) }
        }
        val removed = all.filter { now[it.uid] == null }.map { it.uid }
        // A series split off and now gone is no longer named in the one it split from.
        val put = all.mapNotNull { s ->
            now[s.uid]?.let { n -> if (splitsOf(n.master).any { it.uid in removed }) IcsSeries(n.master.copy(extra = n.master.extra - SPLIT_KEY + splitExtra(splitsOf(n.master).filter { it.uid !in removed })), n.overrides) else n }
                ?.takeIf { !same(it, s) }
        }
        return Writes(put, removed)
    }

    /**
     * [head]'s family with the guest's answer [r]: in every occurrence for an answer to the whole
     * series, else in that occurrence alone, given a changed copy of its own when it had none
     * (the answer is about that day, not the series). Only what changed.
     */
    fun replied(head: IcsSeries, r: ItipOutcome.Reply, splits: List<IcsSeries> = emptyList()): List<IcsSeries> {
        val all = family(head, splits)
        val out = if (r.occurrence == null) {
            all.map { s -> IcsSeries(applyReply(s.master, r.email, r.answer), s.overrides.map { applyReply(it, r.email, r.answer) }) }
        } else {
            val (s, rid) = route(head, r.occurrence, splits)
            val m = s.master
            if (!m.isRecurring) return if (names(m, rid)) listOf(IcsSeries(applyReply(m, r.email, r.answer))).filter { n -> !same(n, s) } else emptyList()
            val wall = Expansion.wallInSeries(m, rid)
            val old = s.overrides.firstOrNull { o -> Expansion.wallInSeries(m, o.recurrenceId!!) == wall }
            // An answer for an occurrence that was cancelled does not bring it back.
            if (old == null && !occurs(m, wall)) return emptyList()
            val one = old ?: m.copy(
                id = 0, masterId = m.id.takeIf { it != 0L },
                start = m.start.withLocal(wall), end = m.start.withLocal(wall).plus(m.duration),
                rules = emptyList(), rdates = emptyList(), exdates = emptyList(),
                recurrenceId = m.start.withLocal(wall),
                // No number of its own: the organiser's next copy of this occurrence still applies.
                sequence = 0,
                // A new object: the series' ids at its source would make a push overwrite the series.
                extra = CollectionKeys.unbound(m.extra) - SPLIT_KEY,
                created = null, modified = null,
            )
            val answered = applyReply(one, r.email, r.answer)
            // Someone not on that occurrence's list: no copy made for nothing.
            if (answered == one) emptyList() else listOf(IcsSeries(m, s.overrides.filter { it !== old } + answered))
        }
        return out.filter { n -> all.none { it.uid == n.uid && same(it, n) } }
    }

    /** Whether two copies of a series hold the same, ids and stamps aside. */
    private fun same(a: IcsSeries, b: IcsSeries): Boolean {
        fun n(i: Item) = i.copy(id = 0, collectionId = 0, masterId = null, created = null, modified = null)
        if (n(a.master) != n(b.master) || a.overrides.size != b.overrides.size) return false
        val mine = b.overrides.associateBy { Expansion.wallInSeries(b.master, it.recurrenceId!!) }
        return a.overrides.all { o -> mine[Expansion.wallInSeries(a.master, o.recurrenceId!!)]?.let { n(it.copy(recurrenceId = o.recurrenceId)) == n(o) } == true }
    }

    /** [i] without the marks only the file had: the RANGE of a change "from here on". */
    private fun plain(i: Item): Item = if (IcsCodec.EXTRA_RANGE in i.extra) i.copy(extra = i.extra - IcsCodec.EXTRA_RANGE) else i

    /**
     * The organiser's copy, with what the person set for themselves kept: reminders, colour, icon,
     * ids, and the series a split-off one came from.
     */
    private fun keepPersonal(incoming: Item, mine: Item): Item = incoming.copy(
        id = mine.id, collectionId = mine.collectionId, masterId = mine.masterId,
        alarms = mine.alarms, color = mine.color, icon = mine.icon,
        extra = mine.extra.filterKeys { k -> k == "RELATED-TO" || SOURCE_KEYS.any { k.startsWith(it) } } + incoming.extra,
    )

    /** Keys a calendar service put on the item (its id, ETag): kept so the update goes to the same object. */
    private val SOURCE_KEYS = listOf("dav:", "device:", "google:", "graph:", "tp:")

    fun changes(old: Item, new: Item): Set<InviteChange> = buildSet {
        if (old.start != new.start || old.end != new.end) add(InviteChange.TIME)
        if (old.location != new.location) add(InviteChange.PLACE)
        if (old.title != new.title) add(InviteChange.TITLE)
        if (old.rules != new.rules || old.rdates != new.rdates || old.exdates != new.exdates) add(InviteChange.REPEAT)
        if (old.description != new.description) add(InviteChange.NOTES)
        if (old.attendees.map { Invites.norm(it.email) }.toSet() != new.attendees.map { Invites.norm(it.email) }.toSet()) add(InviteChange.GUESTS)
    }

    /** [item] (a series or one occurrence) with [email]'s answer, as the organiser's copy records it. */
    fun applyReply(item: Item, email: String, answer: Partstat): Item {
        val who = Invites.norm(email)
        if (item.attendees.none { Invites.norm(it.email) == who }) return item
        return item.copy(attendees = item.attendees.map { if (Invites.norm(it.email) == who) it.copy(partstat = answer) else it })
    }

    /**
     * The answer to send the organiser of [item]: a METHOD:REPLY file holding only the person's
     * own line, as RFC 5546 asks. [uid] is the series' UID when [item] is one occurrence.
     */
    fun reply(item: Item, uid: String, me: Attendee, answer: Partstat, now: Instant = Clock.System.now()): String {
        val one = Item(
            collectionId = 0, uid = uid, title = item.title, start = item.start, end = item.end,
            recurrenceId = item.recurrenceId, organizer = item.organizer, sequence = item.sequence,
            attendees = listOf(Attendee(me.email, me.name, answer)),
            // The organiser's line as the invitation wrote it, CN and all.
            extra = item.extra.filterKeys { it.startsWith(IcsCodec.EXTRA_ORGANIZER) },
        )
        return IcsCodec.encode(listOf(IcsSeries(one)), now = now, method = "REPLY")
    }
}
