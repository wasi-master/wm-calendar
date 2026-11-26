package com.wasimaster.wmcalendar.engine.ics

import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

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
        assertTrue(cancel.occurrences.single() == com.wasimaster.wmcalendar.engine.TimeSpec.Zoned(LocalDateTime.of(2026, 12, 8, 10, 0), TimeZone.of("Europe/Berlin")))
    }

    @Test fun aMonthlySeriesSplitOntoAnotherWeekdayStillFindsItsLaterOccurrences() {
        // The 2nd Tuesday of each month; from February on the organiser moves it to the 3rd Thursday.
        fun req(seq: Int, start: String, extra: String) = invite("REQUEST", seq, start, start.take(9) + "110000", extra = extra)
        val monthly = (Itip.outcome(Itip.read(req(0, "20261208T100000", "RRULE:FREQ=MONTHLY;BYDAY=2TU;COUNT=12"))!!, null) as ItipOutcome.New).series
        val moved = Itip.outcome(Itip.read(req(1, "20270218T100000", "RECURRENCE-ID;RANGE=THISANDFUTURE;TZID=Europe/Berlin:20270209T100000"))!!, monthly) as ItipOutcome.Update
        val tail = moved.splits.single()
        val days = com.wasimaster.wmcalendar.engine.Expansion.recurrenceSet(tail.master).occurrences().toList()
        // In September 2027 the 2nd Tuesday is the 14th: nine days on is the 4th Thursday, the series' is the 16th.
        assertTrue(days.toString(), LocalDateTime.of(2027, 9, 16, 10, 0) in days)
        val family = listOf(moved.series, tail)
        val cancel = Itip.outcome(Itip.read(invite("CANCEL", seq = 2, extra = "RECURRENCE-ID;TZID=Europe/Berlin:20270914T100000"))!!, moved.series, listOf(tail)) as ItipOutcome.Cancel
        val w = Itip.cancelled(moved.series, cancel, listOf(tail))
        val after = w.put.single { it.master.uid == tail.master.uid }
        assertEquals(days - LocalDateTime.of(2027, 9, 16, 10, 0), com.wasimaster.wmcalendar.engine.Expansion.recurrenceSet(after.master).occurrences().toList())
        // And a guest's answer for that day lands on it, not on a day the series does not have.
        val reply = ItipOutcome.Reply(monthly.master.uid, cancel.occurrences.single(), "me@example.org", com.wasimaster.wmcalendar.engine.Partstat.ACCEPTED)
        val answered = Itip.replied(family.first(), reply, family.drop(1))
        assertEquals(LocalDateTime.of(2027, 9, 16, 10, 0), answered.single().overrides.single().recurrenceId!!.local)
    }
}
