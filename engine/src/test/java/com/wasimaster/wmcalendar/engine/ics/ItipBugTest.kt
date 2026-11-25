package com.wasimaster.wmcalendar.engine.ics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class ItipBugTest {
    private fun invite(method: String, seq: Int = 0, start: String = "20261201T100000", end: String = "20261201T110000", title: String = "Planning", extra: String = "") = """
        BEGIN:VCALENDAR
        VERSION:2.0
        METHOD:$method
        BEGIN:VEVENT
        UID:meet-1@example.com
        SEQUENCE:$seq
        DTSTART;TZID=Europe/Berlin:$start
        DTEND;TZID=Europe/Berlin:$end
        SUMMARY:$title
        ORGANIZER;CN=Ana:mailto:ana@example.com
        ATTENDEE;CN=Me;PARTSTAT=NEEDS-ACTION:mailto:me@example.org
        $extra
        END:VEVENT
        END:VCALENDAR
    """.trimIndent()

    private val series = (Itip.outcome(Itip.read(invite("REQUEST", extra = "RRULE:FREQ=WEEKLY;COUNT=5"))!!, null) as ItipOutcome.New).series

    @Test fun aRenamedOccurrenceIsNotReportedAsMoved() {
        val renamed = invite("REQUEST", seq = 1, start = "20261208T100000", end = "20261208T110000", title = "Planning (Q1)", extra = "RECURRENCE-ID;TZID=Europe/Berlin:20261208T100000")
        val o = Itip.outcome(Itip.read(renamed)!!, series) as ItipOutcome.Update
        assertEquals(setOf(InviteChange.TITLE), o.changes)
    }

    @Test fun aRecurrenceIdInUtcFindsItsOccurrence() {
        // 10:00 in Berlin in December is 09:00 UTC.
        val first = invite("REQUEST", seq = 1, start = "20261208T120000", end = "20261208T130000", extra = "RECURRENCE-ID;TZID=Europe/Berlin:20261208T100000")
        val one = (Itip.outcome(Itip.read(first)!!, series) as ItipOutcome.Update).series
        val again = invite("REQUEST", seq = 2, start = "20261208T140000", end = "20261208T150000", extra = "RECURRENCE-ID:20261208T090000Z")
        val o = Itip.outcome(Itip.read(again)!!, one) as ItipOutcome.Update
        assertEquals(1, o.series.overrides.size)
        val cancel = Itip.outcome(Itip.read(invite("CANCEL", seq = 3, extra = "RECURRENCE-ID:20261208T090000Z"))!!, one) as ItipOutcome.Cancel
        assertEquals(LocalDateTime.of(2026, 12, 8, 10, 0), cancel.occurrences.single().local)
        assertTrue(cancel.occurrences.single() == com.wasimaster.wmcalendar.engine.TimeSpec.Zoned(LocalDateTime.of(2026, 12, 8, 10, 0), ZoneId.of("Europe/Berlin")))
    }
}
