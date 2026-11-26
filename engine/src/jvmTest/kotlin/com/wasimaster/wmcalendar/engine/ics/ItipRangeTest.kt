package com.wasimaster.wmcalendar.engine.ics

import com.wasimaster.wmcalendar.engine.Expansion
import com.wasimaster.wmcalendar.engine.Partstat
import com.wasimaster.wmcalendar.engine.Status
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Instant

/** RECURRENCE-ID;RANGE=THISANDFUTURE in REQUEST and CANCEL, and answers for one occurrence. */
class ItipRangeTest {
    private val berlin = TimeZone.of("Europe/Berlin")

    private fun vevent(seq: Int, start: String, title: String = "Planning", extra: String = "", end: String = start.dropLast(6) + (start.takeLast(6).take(2).toInt() + 1).toString().padStart(2, '0') + "0000") = """
        BEGIN:VEVENT
        UID:range-1@example.com
        SEQUENCE:$seq
        DTSTART;TZID=Europe/Berlin:$start
        DTEND;TZID=Europe/Berlin:$end
        SUMMARY:$title
        ORGANIZER;CN=Ana:mailto:ana@example.com
        ATTENDEE;CN=Me;PARTSTAT=NEEDS-ACTION:mailto:me@example.org
        ATTENDEE;CN=Sam;PARTSTAT=NEEDS-ACTION:mailto:sam@example.com
        $extra
        END:VEVENT
    """.trimIndent()

    private fun cal(method: String, vararg events: String) = "BEGIN:VCALENDAR\nVERSION:2.0\nMETHOD:$method\n" + events.joinToString("\n") + "\nEND:VCALENDAR"

    private fun read(text: String) = Itip.read(text)!!

    /** Ten Tuesdays from 1 December at 10:00 Berlin, with the 15 December one moved to 12:00 and the 12 January one to 16:00. */
    private val held: IcsSeries = run {
        var s = (Itip.outcome(read(cal("REQUEST", vevent(1, "20261201T100000", extra = "RRULE:FREQ=WEEKLY;COUNT=10"))), null) as ItipOutcome.New).series
        s = (Itip.outcome(read(cal("REQUEST", vevent(2, "20261215T120000", "Early", "RECURRENCE-ID;TZID=Europe/Berlin:20261215T100000"))), s) as ItipOutcome.Update).series
        s = (Itip.outcome(read(cal("REQUEST", vevent(2, "20270112T160000", "Late", "RECURRENCE-ID;TZID=Europe/Berlin:20270112T100000"))), s) as ItipOutcome.Update).series
        // As the store hands it back: ids of its own.
        IcsSeries(s.master.copy(id = 10), s.overrides.mapIndexed { i, o -> o.copy(id = 11L + i, masterId = 10) })
    }

    /** What the calendar shows of [family]: each occurrence's start in Berlin and its title. */
    private fun shown(family: List<IcsSeries>): List<Pair<LocalDateTime, String>> = family.flatMap { s ->
        val m = s.master
        val byRid = s.overrides.associateBy { Expansion.wallInSeries(m, it.recurrenceId!!) }
        val plain = if (!m.isRecurring) listOf(m.start.localIn(berlin) to m.title)
        else Expansion.recurrenceSet(m).occurrences().take(500).filter { it !in byRid }.map { m.start.withLocal(it).localIn(berlin) to m.title }.toList()
        plain + byRid.values.filter { it.status != Status.CANCELLED }.map { it.start.localIn(berlin) to it.title }
    }.sortedBy { it.first }

    private fun at(d: String, h: Int, m: Int = 0): LocalDateTime = LocalDate.parse(d).atTime(h, m)

    @Test fun theRangeIsReadAndWrittenBack() {
        val doc = cal("REQUEST", vevent(3, "20261222T140000", extra = "RECURRENCE-ID;RANGE=THISANDFUTURE;TZID=Europe/Berlin:20261222T100000"))
        val item = IcsCodec.decode(doc, keepOrphans = true).series.single().master
        assertEquals("THISANDFUTURE", item.extra[IcsCodec.EXTRA_RANGE])
        assertTrue(IcsCodec.encode(listOf(IcsSeries(item)), now = Instant.EPOCH).contains("RECURRENCE-ID;TZID=Europe/Berlin;RANGE=THISANDFUTURE:20261222T100000"))
    }

    @Test fun aCancelFromHereOnEndsTheSeriesBeforeIt() {
        val c = Itip.outcome(read(cal("CANCEL", vevent(3, "20261229T100000", extra = "RECURRENCE-ID;RANGE=THISANDFUTURE;TZID=Europe/Berlin:20261229T100000"))), held) as ItipOutcome.Cancel
        assertEquals(LocalDateTime.of(2026, 12, 29, 10, 0), c.from!!.local)
        assertTrue(c.occurrences.isEmpty())
        val w = Itip.cancelled(held, c)
        assertTrue(w.removed.isEmpty())
        val s = w.put.single()
        // The 15 December change is kept, the 12 January one goes with the rest.
        assertEquals(listOf(at("2026-12-01", 10) to "Planning", at("2026-12-08", 10) to "Planning", at("2026-12-15", 12) to "Early", at("2026-12-22", 10) to "Planning"), shown(listOf(s)))
        assertEquals(10L, s.master.id)
        // Not a new version of the series: the organiser's next copy is still newer.
        assertEquals(held.master.sequence, s.master.sequence)
    }

    @Test fun aCancelFromHereOnInUtcAndFromTheFirstOne() {
        // 10:00 in Berlin is 09:00 UTC in winter.
        val c = Itip.outcome(read(cal("CANCEL", vevent(3, "20261229T100000", extra = "RECURRENCE-ID;RANGE=THISANDFUTURE:20261229T090000Z"))), held) as ItipOutcome.Cancel
        assertEquals(4, shown(Itip.cancelled(held, c).put).size)
        val all = Itip.outcome(read(cal("CANCEL", vevent(3, "20261201T100000", extra = "RECURRENCE-ID;RANGE=THISANDFUTURE;TZID=Europe/Berlin:20261201T100000"))), held) as ItipOutcome.Cancel
        val w = Itip.cancelled(held, all)
        assertEquals(listOf(held.uid), w.removed)
        assertTrue(w.put.isEmpty())
    }

    @Test fun severalCancelledOccurrencesAreOneWrite() {
        val c = Itip.outcome(read(cal("CANCEL",
            vevent(3, "20261208T100000", extra = "RECURRENCE-ID;TZID=Europe/Berlin:20261208T100000"),
            vevent(3, "20261215T100000", extra = "RECURRENCE-ID;TZID=Europe/Berlin:20261215T100000"),
        )), held) as ItipOutcome.Cancel
        val w = Itip.cancelled(held, c)
        val s = w.put.single()
        assertEquals(8, shown(listOf(s)).size)
        assertTrue(s.overrides.none { Expansion.wallInSeries(s.master, it.recurrenceId!!) == at("2026-12-15", 10) })
        assertEquals(held.master.sequence, s.master.sequence)
    }

    @Test fun aCancelInAnotherEventsComponentIsNotThisOnes() {
        val other = vevent(3, "20261208T100000", extra = "RECURRENCE-ID;TZID=Europe/Berlin:20261208T100000").replace("UID:range-1@example.com", "UID:other@example.com")
        val c = Itip.outcome(read(cal("CANCEL", vevent(3, "20261222T100000", extra = "RECURRENCE-ID;TZID=Europe/Berlin:20261222T100000"), other)), held) as ItipOutcome.Cancel
        assertEquals(listOf(at("2026-12-22", 10)), c.occurrences.map { it.local })
    }

    /** The organiser moves 29 December and every later one to 14:00 and renames them. */
    private val fromHereOn = cal("REQUEST", vevent(3, "20261229T140000", "Planning (new room)", "RECURRENCE-ID;RANGE=THISANDFUTURE;TZID=Europe/Berlin:20261229T100000"))

    @Test fun aRequestFromHereOnSplitsTheSeries() {
        val u = Itip.outcome(read(fromHereOn), held) as ItipOutcome.Update
        val tail = u.splits.single()
        assertEquals(10L, u.series.master.id)
        assertEquals(held.master.sequence, u.series.master.sequence)
        assertEquals(3, tail.master.sequence)
        assertTrue(tail.uid != held.uid)
        assertTrue(InviteChange.TIME in u.changes && InviteChange.TITLE in u.changes)
        val expected = listOf(
            at("2026-12-01", 10) to "Planning", at("2026-12-08", 10) to "Planning", at("2026-12-15", 12) to "Early", at("2026-12-22", 10) to "Planning",
            at("2026-12-29", 14) to "Planning (new room)", at("2027-01-05", 14) to "Planning (new room)",
            // Moved on its own, it stays where it was put, with its own name.
            at("2027-01-12", 16) to "Late",
            at("2027-01-19", 14) to "Planning (new room)", at("2027-01-26", 14) to "Planning (new room)", at("2027-02-02", 14) to "Planning (new room)",
        )
        assertEquals(expected, shown(listOf(u.series, tail)))
        // The reminders the person set go along.
        val withAlarm = held.copy(master = held.master.copy(alarms = listOf(com.wasimaster.wmcalendar.engine.Alarm(15))))
        assertEquals(15, (Itip.outcome(read(fromHereOn), withAlarm) as ItipOutcome.Update).splits.single().master.alarms.single().minutesBefore)
    }

    @Test fun laterEmailsFindTheOccurrencesThatSplitOff() {
        val u = Itip.outcome(read(fromHereOn), held) as ItipOutcome.Update
        val head = u.series
        val tail = u.splits.single()
        assertEquals(listOf(tail.uid), Itip.splitUids(head))
        assertEquals(listOf(head, tail), Itip.family(head) { uid -> tail.takeIf { it.uid == uid } })
        // The same email again changes nothing.
        assertEquals(ItipOutcome.Current, Itip.outcome(read(fromHereOn), head, listOf(tail)))
        // One later occurrence, named by its original time: it is in the split-off series now.
        val one = Itip.outcome(read(cal("REQUEST", vevent(4, "20270119T150000", "Once", "RECURRENCE-ID;TZID=Europe/Berlin:20270119T100000"))), head, listOf(tail)) as ItipOutcome.Update
        assertEquals(tail.uid, one.series.uid)
        val withOne = one.series
        assertTrue((at("2027-01-19", 15) to "Once") in shown(listOf(head, withOne)))
        assertEquals(10, shown(listOf(head, withOne)).size)
        // Cancelling one there, and everything from a point there on.
        val c = Itip.outcome(read(cal("CANCEL", vevent(5, "20270126T100000", extra = "RECURRENCE-ID;TZID=Europe/Berlin:20270126T100000"))), head, listOf(withOne)) as ItipOutcome.Cancel
        val w = Itip.cancelled(head, c, listOf(withOne))
        assertEquals(listOf(tail.uid), w.put.map { it.uid })
        assertEquals(9, shown(listOf(head) + w.put).size)
        val cut = Itip.outcome(read(cal("CANCEL", vevent(5, "20270105T100000", extra = "RECURRENCE-ID;RANGE=THISANDFUTURE;TZID=Europe/Berlin:20270105T100000"))), head, listOf(withOne)) as ItipOutcome.Cancel
        assertEquals(5, shown(listOf(head) + Itip.cancelled(head, cut, listOf(withOne)).put).size)
        // From before the split: the split-off series goes.
        val early = Itip.outcome(read(cal("CANCEL", vevent(5, "20261222T100000", extra = "RECURRENCE-ID;RANGE=THISANDFUTURE;TZID=Europe/Berlin:20261222T100000"))), head, listOf(withOne)) as ItipOutcome.Cancel
        val gone = Itip.cancelled(head, early, listOf(withOne))
        assertEquals(listOf(tail.uid), gone.removed)
        assertEquals(3, shown(gone.put).size)
        // The whole series cancelled takes the split-off one too.
        assertEquals(listOf(head.uid, tail.uid), Itip.cancelled(head, ItipOutcome.Cancel(head.uid, emptyList()), listOf(withOne)).removed)
    }

    @Test fun aNewCopyOfTheWholeSeriesReplacesWhatSplitOff() {
        val u = Itip.outcome(read(fromHereOn), held) as ItipOutcome.Update
        val again = Itip.outcome(read(cal("REQUEST", vevent(6, "20261201T110000", extra = "RRULE:FREQ=WEEKLY;COUNT=10"))), u.series, u.splits) as ItipOutcome.Update
        assertEquals(u.splits.map { it.uid }, again.removed)
        assertTrue(again.splits.isEmpty())
        assertEquals(10, shown(listOf(again.series)).size)
        // An older copy is out of date, split or not.
        assertEquals(ItipOutcome.Current, Itip.outcome(read(cal("REQUEST", vevent(0, "20261201T110000", extra = "RRULE:FREQ=WEEKLY;COUNT=10"))), u.series, u.splits))
    }

    @Test fun aWholeSeriesWithAChangeFromHereOnInItIsSplitToo() {
        val doc = cal("REQUEST",
            vevent(3, "20261201T100000", extra = "RRULE:FREQ=WEEKLY;COUNT=10"),
            vevent(3, "20261229T140000", "Planning (new room)", "RECURRENCE-ID;RANGE=THISANDFUTURE;TZID=Europe/Berlin:20261229T100000"),
        )
        val n = Itip.outcome(read(doc), null) as ItipOutcome.New
        assertEquals(10, shown(listOf(n.series) + n.splits).size)
        assertEquals(6, shown(n.splits).count { it.second == "Planning (new room)" })
        // Read again over itself: nothing new.
        assertEquals(ItipOutcome.Current, Itip.outcome(read(doc), n.series, n.splits))
    }

    @Test fun aRangeCopyOlderThanTheSplitOffSeriesIsOutOfDate() {
        val u = Itip.outcome(read(fromHereOn), held) as ItipOutcome.Update
        val older = fromHereOn.replace("SEQUENCE:3", "SEQUENCE:2").replace("Planning (new room)", "Old room")
        assertEquals(ItipOutcome.Current, Itip.outcome(read(older), u.series, u.splits))
    }

    @Test fun anAnswerForOneOccurrenceGivesItACopyOfItsOwn() {
        val r = ItipOutcome.Reply(held.uid, com.wasimaster.wmcalendar.engine.TimeSpec.Zoned(LocalDateTime.of(2026, 12, 8, 9, 0), TimeZone.UTC), "sam@example.com", Partstat.ACCEPTED)
        val s = Itip.replied(held, r).single()
        // The series itself still waits for Sam's answer.
        assertEquals(Partstat.NEEDS_ACTION, s.master.attendees.first { it.email == "sam@example.com" }.partstat)
        val o = s.overrides.single { Expansion.wallInSeries(s.master, it.recurrenceId!!) == at("2026-12-08", 10) }
        assertEquals(Partstat.ACCEPTED, o.attendees.first { it.email == "sam@example.com" }.partstat)
        assertEquals(at("2026-12-08", 10), o.start.local)
        assertEquals(0L, o.id)
        assertEquals(10, shown(listOf(s)).size)
        // An answer to an occurrence already changed goes on its copy.
        val r2 = r.copy(occurrence = com.wasimaster.wmcalendar.engine.TimeSpec.Zoned(LocalDateTime.of(2026, 12, 15, 10, 0), berlin), answer = Partstat.DECLINED)
        val s2 = Itip.replied(held, r2).single()
        assertEquals(held.overrides.size, s2.overrides.size)
        assertEquals(Partstat.DECLINED, s2.overrides.first { it.title == "Early" }.attendees.first { it.email == "sam@example.com" }.partstat)
        // For the whole series, everywhere; for someone not invited, nothing.
        assertTrue(Itip.replied(held, r.copy(occurrence = null)).single().let { w -> (listOf(w.master) + w.overrides).all { i -> i.attendees.first { it.email == "sam@example.com" }.partstat == Partstat.ACCEPTED } })
        assertTrue(Itip.replied(held, r.copy(email = "nobody@example.com")).isEmpty())
    }
}
