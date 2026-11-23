package com.wasimaster.wmcalendar.engine

/**
 * Invitations: events someone else organises with the person on the guest list.
 *
 * Who "the person" is comes from [mine], their own addresses (the accounts' and any they add),
 * as well as the self flag a service sets. The answer is the self attendee's PARTSTAT; a sync
 * that writes the item back (CalDAV with scheduling, Google, the phone's provider) is what
 * tells the organiser.
 */
object Invites {
    fun norm(email: String): String = email.trim().removePrefix("mailto:").removePrefix("MAILTO:").trim().lowercase()

    /** The person's own line on the guest list, if they are on it. */
    fun self(item: Item, mine: Set<String>): Attendee? =
        item.attendees.firstOrNull { it.isSelf } ?: item.attendees.firstOrNull { norm(it.email) in mine }

    /** Whether the person organises [item] themselves. */
    fun isOrganizer(item: Item, mine: Set<String>): Boolean =
        item.organizer?.let { norm(it) in mine } == true || item.attendees.any { it.isSelf && it.isOrganizer }

    /** Someone else organises it and the person is a guest, so it can be answered. */
    fun isInvite(item: Item, mine: Set<String>): Boolean {
        if (item.organizer == null || isOrganizer(item, mine)) return false
        return self(item, mine) != null
    }

    /** [item] with the person's answer; unchanged when they are not on the list. */
    fun respond(item: Item, mine: Set<String>, answer: Partstat): Item {
        val me = self(item, mine) ?: return item
        return item.copy(attendees = item.attendees.map { if (it == me) it.copy(partstat = answer, isSelf = true) else it })
    }

    /** "@example.com" for "sam@example.com", for blocking a whole sender domain. */
    fun domainOf(email: String): String? = norm(email).substringAfter('@', "").takeIf { it.isNotEmpty() }?.let { "@$it" }
}

/**
 * What happens to an invitation from a given sender. Calendar spam arrives as invitations
 * that services add on their own; answering one, even with No, tells the sender the address
 * is read. So a sender is never answered here: their invitations are shown, held back for a
 * look (quarantine), or hidden (blocked).
 */
data class SenderPolicy(
    val mine: Set<String> = emptySet(),
    /** Addresses (and "@domain"s) whose invitations always show. */
    val trusted: Set<String> = emptySet(),
    /** Addresses and "@domain"s whose invitations never show. */
    val blocked: Set<String> = emptySet(),
    /** Hold back unanswered invitations from senders not in [trusted]. */
    val quarantine: Boolean = false,
) {
    enum class Verdict { SHOW, HOLD, BLOCK }

    fun verdict(organizer: String?, selfPartstat: Partstat?): Verdict {
        // Not an invitation to the person: their own events, shared calendars, holidays.
        if (organizer == null || selfPartstat == null) return Verdict.SHOW
        val org = Invites.norm(organizer)
        if (org in mine) return Verdict.SHOW
        val domain = Invites.domainOf(org)
        if (org in blocked || (domain != null && domain in blocked)) return Verdict.BLOCK
        if (!quarantine || selfPartstat != Partstat.NEEDS_ACTION) return Verdict.SHOW
        return if (org in trusted || (domain != null && domain in trusted)) Verdict.SHOW else Verdict.HOLD
    }

    fun shows(i: Instance) = verdict(i.organizer, i.selfPartstat) == Verdict.SHOW

    companion object {
        /** A set kept as one line, one address per line. */
        fun read(text: String): Set<String> = text.lines().map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        fun write(set: Set<String>): String = set.sorted().joinToString("\n")
    }
}
