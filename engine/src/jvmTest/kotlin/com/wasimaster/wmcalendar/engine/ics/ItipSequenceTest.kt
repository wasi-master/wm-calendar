package com.wasimaster.wmcalendar.engine.ics

import com.wasimaster.wmcalendar.engine.Partstat
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Instant

/** REQUEST, REPLY, CANCEL and COUNTER arriving in and out of SEQUENCE order (RFC 5546 2.1.4). */
class ItipSequenceTest {
    private fun msg(method: String, seq: Int, start: String = "20261201T100000", extra: String = "", attendee: String = "ATTENDEE;CN=Me;PARTSTAT=NEEDS-ACTION:mailto:me@example.org") = """
        BEGIN:VCALENDAR
        VERSION:2.0
        METHOD:$method
        BEGIN:VEVENT
        UID:seq-1@example.com
        SEQUENCE:$seq
        DTSTART;TZID=Europe/Berlin:$start
        DTEND;TZID=Europe/Berlin:${start.dropLast(6)}120000
        SUMMARY:Planning
        ORGANIZER;CN=Ana:mailto:ana@example.com
        $attendee
        $extra
        END:VEVENT
        END:VCALENDAR
    """.trimIndent()

    private fun read(text: String) = Itip.read(text)!!

    private val weekly = (Itip.outcome(read(msg("REQUEST", 2, extra = "RRULE:FREQ=WEEKLY;COUNT=5")), null) as ItipOutcome.New).series

    @Test fun requestsApplyOnlyWhenNewer() {
        assertEquals(ItipOutcome.Current, Itip.outcome(read(msg("REQUEST", 1, start = "20261201T140000", extra = "RRULE:FREQ=WEEKLY;COUNT=5")), weekly))
        assertEquals(ItipOutcome.Current, Itip.outcome(read(msg("REQUEST", 2, extra = "RRULE:FREQ=WEEKLY;COUNT=5")), weekly))
        val moved = Itip.outcome(read(msg("REQUEST", 3, start = "20261201T140000", extra = "RRULE:FREQ=WEEKLY;COUNT=5")), weekly) as ItipOutcome.Update
        assertTrue(InviteChange.TIME in moved.changes)
        // The organiser's CN goes with the update.
        assertTrue("ORGANIZER;CN=Ana:" in IcsCodec.encode(listOf(moved.series), now = Instant.EPOCH))
    }

    @Test fun aStaleCancelDoesNotCancel() {
        assertEquals(ItipOutcome.Current, Itip.outcome(read(msg("CANCEL", 1)), weekly))
        assertEquals(ItipOutcome.Cancel("seq-1@example.com", emptyList()), Itip.outcome(read(msg("CANCEL", 2)), weekly))
        assertEquals(ItipOutcome.Cancel("seq-1@example.com", emptyList()), Itip.outcome(read(msg("CANCEL", 3)), weekly))
        // Not in the calendar: nothing to compare with, so it cancels.
        assertTrue(Itip.outcome(read(msg("CANCEL", 0)), null) is ItipOutcome.Cancel)
    }

    @Test fun anOccurrenceIsComparedWithItsOwnCopy() {
        val rid = "RECURRENCE-ID;TZID=Europe/Berlin:20261208T100000"
        val one = (Itip.outcome(read(msg("REQUEST", 5, start = "20261208T150000", extra = rid)), weekly) as ItipOutcome.Update).series
        assertEquals(5, one.overrides.single().sequence)
        // An older copy of that occurrence, its cancel and an answer to it are out of date.
        assertEquals(ItipOutcome.Current, Itip.outcome(read(msg("REQUEST", 4, start = "20261208T160000", extra = rid)), one))
        assertEquals(ItipOutcome.Current, Itip.outcome(read(msg("CANCEL", 4, extra = rid)), one))
        // Written in UTC, it is the same occurrence: 10:00 in Berlin is 09:00 UTC.
        val c = Itip.outcome(read(msg("CANCEL", 6, extra = "RECURRENCE-ID:20261208T090000Z")), one) as ItipOutcome.Cancel
        assertEquals(LocalDateTime.of(2026, 12, 8, 10, 0), c.occurrences.single().local)
        // Another occurrence has no copy of its own, so any number applies to it.
        assertTrue(Itip.outcome(read(msg("CANCEL", 0, extra = "RECURRENCE-ID;TZID=Europe/Berlin:20261215T100000")), one) is ItipOutcome.Cancel)
    }

    @Test fun aWholeSeriesUpdatePairsOverridesWrittenInAnotherZone() {
        // The calendar holds the 8 December occurrence with its own reminder, its id in Berlin time.
        val rid = "RECURRENCE-ID;TZID=Europe/Berlin:20261208T100000"
        val held = (Itip.outcome(read(msg("REQUEST", 3, start = "20261208T150000", extra = rid)), weekly) as ItipOutcome.Update).series
        val mine = held.copy(overrides = held.overrides.map { it.copy(id = 42, alarms = listOf(com.wasimaster.wmcalendar.engine.Alarm(5))) })
        // The organiser re-sends the whole series, that occurrence's id in UTC (10:00 Berlin is 09:00 UTC).
        val doc = msg("REQUEST", 4, extra = "RRULE:FREQ=WEEKLY;COUNT=5").replace(
            "END:VCALENDAR",
            "BEGIN:VEVENT\nUID:seq-1@example.com\nSEQUENCE:4\nRECURRENCE-ID:20261208T090000Z\nDTSTART;TZID=Europe/Berlin:20261208T160000\n" +
                "DTEND;TZID=Europe/Berlin:20261208T170000\nSUMMARY:Planning\nEND:VEVENT\nEND:VCALENDAR",
        )
        val o = Itip.outcome(read(doc), mine) as ItipOutcome.Update
        val back = o.series.overrides.single()
        assertEquals(42L, back.id)
        assertEquals(5, back.alarms.single().minutesBefore)
    }

    @Test fun repliesToAnOlderVersionAreIgnored() {
        val sent = weekly.copy(master = weekly.master.copy(attendees = weekly.master.attendees + com.wasimaster.wmcalendar.engine.Attendee("sam@example.com")))
        val yes = "ATTENDEE;PARTSTAT=ACCEPTED:mailto:sam@example.com"
        assertEquals(ItipOutcome.Current, Itip.outcome(read(msg("REPLY", 1, attendee = yes)), sent))
        val r = Itip.outcome(read(msg("REPLY", 2, attendee = yes)), sent) as ItipOutcome.Reply
        assertEquals("sam@example.com" to Partstat.ACCEPTED, r.email to r.answer)
    }

    @Test fun theReplyKeepsTheOrganizersNameAndTheSequence() {
        val text = Itip.reply(weekly.master, weekly.uid, weekly.master.attendees.single(), Partstat.DECLINED, Instant.parse("2026-11-25T00:00:00Z"))
        assertTrue(text, "ORGANIZER;CN=Ana:mailto:ana@example.com" in text)
        assertTrue(text, "SEQUENCE:2" in text)
        assertEquals(ItipMethod.REPLY, read(text).method)
    }

    @Test fun aCounterIsNotActedOn() {
        assertEquals(ItipOutcome.Unsupported("COUNTER"), Itip.outcome(read(msg("COUNTER", 3, start = "20261201T150000")), weekly))
        assertEquals(ItipOutcome.Unsupported("DECLINECOUNTER"), Itip.outcome(read(msg("DECLINECOUNTER", 3)), weekly))
    }
}
