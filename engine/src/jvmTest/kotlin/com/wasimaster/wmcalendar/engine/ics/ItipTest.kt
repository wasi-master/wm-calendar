package com.wasimaster.wmcalendar.engine.ics

import com.wasimaster.wmcalendar.engine.Invites
import com.wasimaster.wmcalendar.engine.Partstat
import com.wasimaster.wmcalendar.engine.SenderPolicy
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Instant

class ItipTest {
    private fun invite(method: String, seq: Int = 0, start: String = "20261201T100000", location: String = "Room 1", extra: String = "") = """
        BEGIN:VCALENDAR
        VERSION:2.0
        METHOD:$method
        BEGIN:VEVENT
        UID:meet-1@example.com
        DTSTAMP:20261120T090000Z
        SEQUENCE:$seq
        DTSTART;TZID=Europe/Berlin:$start
        DTEND;TZID=Europe/Berlin:20261201T110000
        SUMMARY:Planning
        LOCATION:$location
        ORGANIZER;CN=Ana:mailto:ana@example.com
        ATTENDEE;CN=Ana;PARTSTAT=ACCEPTED:mailto:ana@example.com
        ATTENDEE;CN=Me;PARTSTAT=NEEDS-ACTION;RSVP=TRUE:mailto:me@example.org
        $extra
        END:VEVENT
        END:VCALENDAR
    """.trimIndent()

    private val mine = setOf("me@example.org")

    @Test fun aPlainFileIsNotAnInvitation() {
        assertNull(Itip.read(invite("REQUEST").replace("METHOD:REQUEST\n", "")))
    }

    @Test fun aNewInvitationIsNew() {
        val m = Itip.read(invite("REQUEST"))!!
        assertEquals(ItipMethod.REQUEST, m.method)
        val o = Itip.outcome(m, null) as ItipOutcome.New
        val item = o.series.master
        assertTrue(Invites.isInvite(item, mine))
        assertEquals(Partstat.NEEDS_ACTION, Invites.self(item, mine)!!.partstat)
    }

    @Test fun anUpdateSaysWhatMovedAndKeepsReminders() {
        val first = (Itip.outcome(Itip.read(invite("REQUEST"))!!, null) as ItipOutcome.New).series
        val mineCopy = IcsSeries(first.master.copy(id = 7, collectionId = 3, alarms = listOf(com.wasimaster.wmcalendar.engine.Alarm(30)), extra = first.master.extra + ("google:id" to "abc")))
        val o = Itip.outcome(Itip.read(invite("REQUEST", seq = 1, start = "20261201T140000", location = "Room 2"))!!, mineCopy) as ItipOutcome.Update
        assertEquals(setOf(InviteChange.TIME, InviteChange.PLACE), o.changes)
        assertEquals(7L, o.series.master.id)
        assertEquals(30, o.series.master.alarms.single().minutesBefore)
        assertEquals("abc", o.series.master.extra["google:id"])
    }

    @Test fun anOlderCopyChangesNothing() {
        val now = (Itip.outcome(Itip.read(invite("REQUEST", seq = 3))!!, null) as ItipOutcome.New).series
        assertEquals(ItipOutcome.Current, Itip.outcome(Itip.read(invite("REQUEST", seq = 2, location = "Elsewhere"))!!, now))
        assertEquals(ItipOutcome.Current, Itip.outcome(Itip.read(invite("REQUEST", seq = 3))!!, now))
    }

    @Test fun cancelAndReply() {
        val c = Itip.outcome(Itip.read(invite("CANCEL"))!!, null) as ItipOutcome.Cancel
        assertEquals("meet-1@example.com", c.uid)
        assertTrue(c.occurrences.isEmpty())
        val reply = """
            BEGIN:VCALENDAR
            METHOD:REPLY
            BEGIN:VEVENT
            UID:meet-1@example.com
            DTSTART:20261201T090000Z
            ORGANIZER:mailto:me@example.org
            ATTENDEE;PARTSTAT=TENTATIVE:mailto:Sam@Example.com
            END:VEVENT
            END:VCALENDAR
        """.trimIndent()
        val r = Itip.outcome(Itip.read(reply)!!, null) as ItipOutcome.Reply
        assertEquals("sam@example.com", r.email)
        assertEquals(Partstat.TENTATIVE, r.answer)
    }

    @Test fun oneOccurrenceGoesIntoTheSeries() {
        val series = (Itip.outcome(Itip.read(invite("REQUEST", extra = "RRULE:FREQ=WEEKLY;COUNT=5"))!!, null) as ItipOutcome.New).series
        val moved = invite("REQUEST", seq = 1, start = "20261208T120000", extra = "RECURRENCE-ID;TZID=Europe/Berlin:20261208T100000")
        val o = Itip.outcome(Itip.read(moved)!!, series) as ItipOutcome.Update
        assertEquals(1, o.series.overrides.size)
        assertEquals(LocalDateTime.of(2026, 12, 8, 10, 0), o.series.overrides.single().recurrenceId!!.local)
        assertEquals(LocalDateTime.of(2026, 12, 8, 12, 0), o.series.overrides.single().start.local)
        assertTrue(InviteChange.TIME in o.changes)
    }

    @Test fun theReplyHoldsOnlyThePersonsLine() {
        val item = (Itip.outcome(Itip.read(invite("REQUEST"))!!, null) as ItipOutcome.New).series.master
        val text = Itip.reply(item, item.uid, Invites.self(item, mine)!!, Partstat.ACCEPTED, Instant.parse("2026-11-23T10:00:00Z"))
        assertTrue("METHOD:REPLY" in text)
        assertEquals(1, Regex("ATTENDEE").findAll(text).count())
        assertTrue(Regex("ATTENDEE;CN=Me;PARTSTAT=ACCEPTED:mailto:me@example.org").containsMatchIn(text))
        assertTrue(text, "ORGANIZER;CN=Ana:mailto:ana@example.com" in text)
        // And it reads back as a reply from the person.
        val back = Itip.outcome(Itip.read(text)!!, null) as ItipOutcome.Reply
        assertEquals("me@example.org", back.email)
    }

    @Test fun answering() {
        val item = (Itip.outcome(Itip.read(invite("REQUEST"))!!, null) as ItipOutcome.New).series.master
        val yes = Invites.respond(item, mine, Partstat.ACCEPTED)
        assertEquals(Partstat.ACCEPTED, Invites.self(yes, emptySet())!!.partstat)
        assertEquals(Partstat.ACCEPTED, yes.attendees.first { it.email == "ana@example.com" }.partstat)
    }

    @Test fun senders() {
        val p = SenderPolicy(mine = mine, trusted = setOf("@work.com"), blocked = setOf("spam@bad.com", "@junk.net"), quarantine = true)
        assertEquals(SenderPolicy.Verdict.SHOW, p.verdict(null, Partstat.NEEDS_ACTION))
        assertEquals(SenderPolicy.Verdict.SHOW, p.verdict("ana@example.com", null))
        assertEquals(SenderPolicy.Verdict.SHOW, p.verdict("boss@work.com", Partstat.NEEDS_ACTION))
        assertEquals(SenderPolicy.Verdict.HOLD, p.verdict("ana@example.com", Partstat.NEEDS_ACTION))
        assertEquals(SenderPolicy.Verdict.SHOW, p.verdict("ana@example.com", Partstat.ACCEPTED))
        assertEquals(SenderPolicy.Verdict.BLOCK, p.verdict("Spam@Bad.com", Partstat.ACCEPTED))
        assertEquals(SenderPolicy.Verdict.BLOCK, p.verdict("x@junk.net", Partstat.NEEDS_ACTION))
        assertEquals(SenderPolicy.Verdict.SHOW, p.copy(quarantine = false).verdict("ana@example.com", Partstat.NEEDS_ACTION))
    }
}
