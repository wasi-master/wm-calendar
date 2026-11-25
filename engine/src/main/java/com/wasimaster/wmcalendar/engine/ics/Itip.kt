package com.wasimaster.wmcalendar.engine.ics

import com.wasimaster.wmcalendar.engine.Attendee
import com.wasimaster.wmcalendar.engine.Expansion
import com.wasimaster.wmcalendar.engine.Invites
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.Partstat
import com.wasimaster.wmcalendar.engine.TimeSpec
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/** The iTIP methods of RFC 5546. */
enum class ItipMethod { PUBLISH, REQUEST, REPLY, ADD, CANCEL, REFRESH, COUNTER, DECLINECOUNTER }

/** What changed between the copy in the calendar and an updated invitation. */
enum class InviteChange { TIME, PLACE, TITLE, REPEAT, NOTES, GUESTS }

/** What an invitation file means for the calendar. */
sealed interface ItipOutcome {
    /** Not in the calendar yet. */
    data class New(val series: IcsSeries) : ItipOutcome

    /** A newer copy of one the calendar has, merged over it; [changes] says what moved. */
    data class Update(val series: IcsSeries, val changes: Set<InviteChange>) : ItipOutcome

    /** The same as the copy the calendar has, or older (a lower SEQUENCE): nothing to do. */
    data object Current : ItipOutcome

    /** The organiser called it off: the whole series when [occurrences] is empty, else those. */
    data class Cancel(val uid: String, val occurrences: List<TimeSpec>) : ItipOutcome

    /** A guest answered an invitation the person sent. */
    data class Reply(val uid: String, val occurrence: TimeSpec?, val email: String, val answer: Partstat) : ItipOutcome

    /** A method this app does not act on (COUNTER, REFRESH…). */
    data class Unsupported(val method: String) : ItipOutcome
}

/**
 * Invitations sent as calendar files (iMIP, the .ics attached to an invitation email): reading
 * one against what the calendar holds, and writing the answer to send back.
 */
object Itip {
    data class Message(val method: ItipMethod, val series: List<IcsSeries>) {
        val first: IcsSeries? get() = series.firstOrNull()
    }

    /** The invitation in [text], or null when it is a plain calendar file with no method. */
    fun read(text: String, zone: ZoneId = ZoneOffset.UTC): Message? {
        val cal = IcsCodec.decode(text, zone, keepOrphans = true)
        val m = cal.method ?: return null
        val method = ItipMethod.entries.firstOrNull { it.name == m } ?: return null
        if (cal.series.isEmpty()) return null
        return Message(method, cal.series)
    }

    /** What [message] does to a calendar holding [existing] (same UID), or nothing. */
    fun outcome(message: Message, existing: IcsSeries?): ItipOutcome {
        val incoming = message.first ?: return ItipOutcome.Unsupported(message.method.name)
        val one = incoming.master
        return when (message.method) {
            ItipMethod.PUBLISH, ItipMethod.REQUEST, ItipMethod.ADD -> request(incoming, existing)
            // A cancel or an answer to an older version than the calendar holds (SEQUENCE lower) is out of date.
            ItipMethod.CANCEL -> if (stale(one, existing)) ItipOutcome.Current
            else ItipOutcome.Cancel(one.uid, if (one.recurrenceId != null) message.series.mapNotNull { it.master.recurrenceId?.let { r -> inSeries(existing, r) } } else emptyList())
            ItipMethod.REPLY -> {
                val who = one.attendees.firstOrNull() ?: return ItipOutcome.Unsupported("REPLY")
                if (stale(one, existing)) return ItipOutcome.Current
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
        val mine = one.recurrenceId?.let { r -> existing.overrides.firstOrNull { o -> o.recurrenceId?.let { Expansion.wallInSeries(m, it) } == Expansion.wallInSeries(m, r) } ?: return false } ?: m
        return one.sequence < mine.sequence
    }

    /**
     * An occurrence id as the series in the calendar counts it: an organiser may write
     * RECURRENCE-ID in UTC for a series that repeats in its own zone.
     */
    private fun inSeries(existing: IcsSeries?, rid: TimeSpec): TimeSpec {
        val start = existing?.master?.start
        return if (rid is TimeSpec.Zoned && start is TimeSpec.Zoned && rid.zone != start.zone) start.withLocal(Expansion.wallInSeries(existing.master, rid)) else rid
    }

    private fun request(incoming: IcsSeries, existing: IcsSeries?): ItipOutcome {
        val one = incoming.master
        val rid = one.recurrenceId
        if (existing == null) {
            // One occurrence of a series the calendar does not have: it stands on its own.
            return ItipOutcome.New(if (rid != null) IcsSeries(one.copy(recurrenceId = null)) else incoming)
        }
        if (rid != null) {
            // An update to one occurrence: it replaces that occurrence's own copy, if any.
            val m = existing.master
            val wall = Expansion.wallInSeries(m, rid)
            val old = existing.overrides.firstOrNull { o -> o.recurrenceId?.let { Expansion.wallInSeries(m, it) } == wall }
            if (old != null && one.sequence < old.sequence) return ItipOutcome.Current
            // The occurrence as the series has it: the master's times moved to that day, both ends.
            val base = old ?: m.copy(
                start = m.start.withLocal(wall), end = m.end.withLocal(wall.plus(Duration.between(m.start.local, m.end.local))),
                rules = emptyList(), rdates = emptyList(), exdates = emptyList(),
            )
            val merged = keepPersonal(one, old ?: existing.master)
            val changes = changes(base, merged)
            if (old != null && changes.isEmpty() && one.sequence == old.sequence) return ItipOutcome.Current
            val overrides = existing.overrides.filter { o -> o.recurrenceId?.let { Expansion.wallInSeries(m, it) } != wall } + merged
            return ItipOutcome.Update(IcsSeries(existing.master, overrides), changes)
        }
        if (one.sequence < existing.master.sequence) return ItipOutcome.Current
        val merged = keepPersonal(one, existing.master)
        val changes = changes(existing.master, merged)
        if (changes.isEmpty() && one.sequence == existing.master.sequence && incoming.overrides.size == existing.overrides.size) return ItipOutcome.Current
        return ItipOutcome.Update(IcsSeries(merged, incoming.overrides.map { keepPersonal(it, existing.overrides.firstOrNull { o -> o.recurrenceId?.let { r -> Expansion.wallInSeries(existing.master, r) } == it.recurrenceId?.let { r -> Expansion.wallInSeries(existing.master, r) } } ?: existing.master) }), changes)
    }

    /** The organiser's copy, with what the person set for themselves kept: reminders, colour, icon, ids. */
    private fun keepPersonal(incoming: Item, mine: Item): Item = incoming.copy(
        id = mine.id, collectionId = mine.collectionId, masterId = mine.masterId,
        alarms = mine.alarms, color = mine.color, icon = mine.icon,
        extra = mine.extra.filterKeys { k -> SOURCE_KEYS.any { k.startsWith(it) } } + incoming.extra,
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
    fun reply(item: Item, uid: String, me: Attendee, answer: Partstat, now: Instant = Instant.now()): String {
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
