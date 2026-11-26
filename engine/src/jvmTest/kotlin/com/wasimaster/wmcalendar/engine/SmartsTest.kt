package com.wasimaster.wmcalendar.engine

import com.wasimaster.wmsuite.calendar.RRuleCodec
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Instant

class SmartsTest {
    private var n = 0L
    private fun inst(start: LocalDateTime, minutes: Long, organizer: String? = null, readOnly: Boolean = false, allDay: Boolean = false, location: String = "", partstat: Partstat? = null): Instance {
        val end = start.plusMinutes(minutes)
        n++
        return Instance(
            key = InstanceKey(n, start), itemId = n, masterId = n, collectionId = 1, title = "e$n", location = location, color = 0,
            allDay = allDay, start = start.toInstant(TimeZone.UTC), end = end.toInstant(TimeZone.UTC), startLocal = start, endLocal = end,
            recurring = false, status = Status.CONFIRMED, busy = true, readOnly = readOnly, organizer = organizer, selfPartstat = partstat,
        )
    }

    private val day = LocalDate.of(2026, 11, 24)

    // ---- meetings ----

    @Test fun zoomLinkAndItsDialIn() {
        val w = Meetings.find(listOf("", "Room 4", "Join Zoom Meeting\nhttps://us02web.zoom.us/j/81234567890?pwd=abc\n\nDial by your location\n+1 646 558 8656 US (New York)\nMeeting ID: 812 3456 7890"))
        assertEquals("Zoom", w.service)
        assertEquals("https://us02web.zoom.us/j/81234567890?pwd=abc", w.join)
        assertEquals("+16465588656", w.phone)
        assertEquals("81234567890", w.pin)
        val withTel = Meetings.find(listOf("Dial-in: tel:+16465588656,,81234567890#"))
        assertEquals("+16465588656", withTel.phone)
        assertEquals("81234567890", withTel.pin)
        assertEquals("tel:+16465588656,,,81234567890#", withTel.dial)
    }

    @Test fun meetLinkWithPhoneAndPin() {
        val w = Meetings.find(listOf("", "", "Join with Google Meet: https://meet.google.com/abc-defg-hij\nJoin by phone\n(US) +1 401-555-0123 PIN: 123 456 789#"))
        assertEquals("Meet", w.service)
        assertEquals("https://meet.google.com/abc-defg-hij", w.join)
        assertEquals("+14015550123", w.phone)
        assertEquals("123456789", w.pin)
    }

    @Test fun teamsAndPlainNotes() {
        val w = Meetings.find(listOf("", "", "Click here to join the meeting <https://teams.microsoft.com/l/meetup-join/19%3ameeting_x/0?context=y>\nPhone Conference ID: 987 654 321#"))
        assertEquals("Teams", w.service)
        assertTrue(w.join!!.startsWith("https://teams.microsoft.com/l/meetup-join/"))
        assertNull(w.phone)
        assertTrue(!Meetings.find(listOf("", "Cafe", "Bring the slides")).found)
        // The event's own URL is a way in even when the host is unknown.
        assertEquals("https://example.org/room", Meetings.find(listOf("https://example.org/room", "", "")).join)
    }

    // ---- ripple ----

    @Test fun backToBackEventsComeAlong() {
        val a = inst(day.atTime(9, 0), 60)
        val b = inst(day.atTime(10, 0), 30)
        val c = inst(day.atTime(10, 35), 25)              // five minutes' gap: still the same run
        val invite = inst(day.atTime(11, 0), 30, organizer = "boss@example.com")
        val d = inst(day.atTime(11, 30), 30)              // after the invite: the run goes on through it
        val e = inst(day.atTime(14, 0), 60)               // a real break before this one
        val chain = Ripple.chain(listOf(e, d, invite, c, b, a), a) { Ripple.ownAndWritable(it, setOf("me@example.com")) }
        assertEquals(listOf(b, c, d), chain)
        assertEquals(listOf(b, c, invite, d), Ripple.chain(listOf(e, d, invite, c, b, a), a))
        assertTrue(Ripple.chain(listOf(a, b), b).isEmpty())
        // The person's own organised meeting can move with the rest.
        assertTrue(Ripple.ownAndWritable(inst(day.atTime(8, 0), 30, organizer = "me@example.com"), setOf("me@example.com")))
    }

    // ---- series ----

    private fun weekly(start: LocalDateTime) = Item(
        id = 1, collectionId = 1, uid = "w", title = "1:1", start = TimeSpec.Floating(start), end = TimeSpec.Floating(start.plusMinutes(30)),
        rules = listOf(RRuleCodec.parse("FREQ=WEEKLY;BYDAY=MO")),
    )

    private fun moved(master: Item, occurrence: LocalDateTime, to: LocalDateTime, id: Long) = master.copy(
        id = id, rules = emptyList(), masterId = master.id, recurrenceId = TimeSpec.Floating(occurrence),
        start = TimeSpec.Floating(to), end = TimeSpec.Floating(to.plusMinutes(30)),
    )

    @Test fun aSeriesThatKeepsMovingToThursday() {
        val first = LocalDate.of(2026, 9, 7).atTime(10, 0) // a Monday
        val m = weekly(first)
        val now = LocalDate.of(2026, 11, 24).atTime(12, 0)
        val mondays = (0L..11L).map { first.plusWeeks(it) }.filter { it < now }
        val last6 = mondays.takeLast(6)
        // Five of the last six went to Thursday 14:00, the newest among them.
        val overrides = last6.drop(1).mapIndexed { i, t -> moved(m, t, t.toLocalDate().plusDays(3).atTime(14, 0), 10L + i) }
        val drift = SeriesPatterns.drift(m, overrides, now)
        assertNotNull(drift)
        assertEquals(DayOfWeek.THURSDAY, drift!!.day)
        assertEquals(LocalTime.of(14, 0), drift.time)
        assertEquals(5, drift.moved)
        assertEquals(6, drift.of)
        val next = mondays.last().plusWeeks(1)
        val applied = SeriesPatterns.applyDrift(m, next, drift)
        assertEquals(next.toLocalDate().plusDays(3).atTime(14, 0), applied.start.local)
        assertEquals("FREQ=WEEKLY;BYDAY=TH", RRuleCodec.format(applied.rules.single()))
        // Moved only now and then: nothing to suggest.
        assertNull(SeriesPatterns.drift(m, overrides.take(2), now))
    }

    @Test fun aSeriesAlwaysDeclined() {
        val first = LocalDate.of(2026, 9, 7).atTime(10, 0)
        val me = Attendee("me@example.com", partstat = Partstat.NEEDS_ACTION)
        val m = weekly(first).copy(organizer = "boss@example.com", attendees = listOf(Attendee("boss@example.com", isOrganizer = true), me))
        val now = LocalDate.of(2026, 11, 24).atTime(12, 0)
        val mondays = (0L..11L).map { first.plusWeeks(it) }.filter { it < now }
        val declined = mondays.takeLast(4).mapIndexed { i, t ->
            m.copy(id = 20L + i, rules = emptyList(), masterId = 1, recurrenceId = TimeSpec.Floating(t), attendees = listOf(me.copy(partstat = Partstat.DECLINED)))
        }
        // Never answered the series, declined the last four: every past one counts.
        assertEquals(mondays.size, SeriesPatterns.skipped(m, declined, setOf("me@example.com"), now))
        val accepted = m.copy(attendees = listOf(me.copy(partstat = Partstat.ACCEPTED)))
        assertEquals(4, SeriesPatterns.skipped(accepted, declined, setOf("me@example.com"), now))
        assertNull(SeriesPatterns.skipped(weekly(first), emptyList(), setOf("me@example.com"), now))
    }

    // ---- travel ----

    @Test fun coordinatesAndTripTimes() {
        assertEquals(Travel.Point(23.8103, 90.4125), Travel.parse("23.8103, 90.4125"))
        assertEquals(Travel.Point(51.5, -0.12), Travel.parse("geo:51.5,-0.12?q=Somewhere"))
        assertEquals(Travel.Point(40.7, -74.0), Travel.parse("https://www.google.com/maps/place/X/@40.7,-74.0,15z"))
        assertNull(Travel.parse("Dhanmondi 27, Dhaka"))
        val a = Travel.Point(23.7465, 90.3760) // Dhanmondi
        val b = Travel.Point(23.7925, 90.4078) // Gulshan, about 6 km away
        assertTrue(Travel.km(a, b) in 5.5..6.5)
        assertEquals(Duration.ofMinutes(20), Travel.duration(a, b, Travel.Mode.CAR))
        assertEquals(Duration.ZERO, Travel.duration(a, a, Travel.Mode.WALK))
        val start = Instant.parse("2026-11-24T10:00:00Z")
        assertEquals(Instant.parse("2026-11-24T09:30:00Z"), Travel.leaveAt(start, Duration.ofMinutes(20), Duration.ofMinutes(10)))

        val office = inst(day.atTime(8, 0), 90, location = "23.7925,90.4078")
        val lunch = inst(day.atTime(12, 0), 60, location = "23.7465,90.3760")
        val o = Travel.origin(listOf(office, lunch), lunch, { Travel.parse(it.location) }, home = a)!!
        // Office ended 2.5 hours before lunch: you set off from there.
        assertEquals(b, o.first)
        val late = inst(day.atTime(18, 0), 60, location = "x")
        assertEquals(a, Travel.origin(listOf(office, lunch, late), late, { Travel.parse(it.location) }, home = a)!!.first)
    }

    // ---- search ----

    @Test fun searchReadsWhen() {
        val today = LocalDate.of(2026, 11, 24)
        val r = SearchQuery.read("dentist last year", today)
        assertEquals("dentist", r.words)
        assertEquals(DayRange(LocalDate.of(2025, 1, 1), LocalDate.of(2025, 12, 31)), r.range)
        val m = SearchQuery.read("meetings with Sam in March", today)
        assertEquals("meetings sam", m.words)
        assertEquals(DayRange(LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 31)), m.range)
        assertEquals(DayRange(LocalDate.of(2026, 11, 23), LocalDate.of(2026, 11, 29)), SearchQuery.read("gym this week", today).range)
        assertEquals(DayRange(LocalDate.of(2025, 12, 1), LocalDate.of(2025, 12, 31)), SearchQuery.read("party last december", today).range)
        assertEquals(DayRange(LocalDate.of(2026, 5, 1), LocalDate.of(2026, 5, 31)), SearchQuery.read("trip in may", today).range)
        assertNull(SearchQuery.read("may the force", today).range)
        assertEquals(DayRange(today.minusDays(21), today), SearchQuery.read("standup last 3 weeks", today).range)
        assertEquals(DayRange(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 12, 31)), SearchQuery.read("tax 2024", today).range)
        assertEquals("plain words", SearchQuery.read("plain words", today).words)
    }

    // ---- changes ----

    @Test fun whatChangedWhileAway() {
        val t = Instant.parse("2026-11-24T08:00:00Z")
        val a = Item(id = 1, collectionId = 1, uid = "a", title = "Standup", start = TimeSpec.Floating(day.atTime(9, 0)))
        val b = Item(id = 2, collectionId = 1, uid = "b", title = "Review", start = TimeSpec.Floating(day.atTime(14, 0)))
        val c = Item(id = 3, collectionId = 1, uid = "c", title = "Lunch", start = TimeSpec.Floating(day.atTime(12, 0)))
        val rows = listOf(
            Changes.Row("sync", t, "update", a, a.copy(start = TimeSpec.Floating(day.atTime(10, 0)), end = TimeSpec.Floating(day.atTime(11, 0)))),
            Changes.Row("sync", t.plusSeconds(5), "insert", null, b),
            Changes.Row("you", t.plusSeconds(9), "update", c, c.copy(title = "Lunch with Ana")),
            Changes.Row("sync", t.plusSeconds(10), "update", c, c.copy(status = Status.CANCELLED)),
            Changes.Row("sync", t.plusSeconds(11), "delete", b, null), // added and gone again: nothing to say
        )
        val got = Changes.summarize(rows).associateBy { it.uid }
        assertEquals(Changes.Kind.MOVED, got["a"]!!.kind)
        assertEquals(day.atTime(9, 0), got["a"]!!.was!!.first.local)
        assertEquals(Changes.Kind.CANCELLED, got["c"]!!.kind)
        assertNull(got["b"])
    }

    @Test fun anOccurrenceMovedForTheFirstTime() {
        val m = weekly(LocalDate.of(2026, 11, 2).atTime(10, 0))
        val o = moved(m, LocalDate.of(2026, 11, 23).atTime(10, 0), LocalDate.of(2026, 11, 23).atTime(15, 0), 9)
        val c = Changes.summarize(listOf(Changes.Row("sync", Instant.EPOCH, "insert", null, o))).single()
        assertEquals(Changes.Kind.MOVED, c.kind)
        assertEquals(LocalDate.of(2026, 11, 23).atTime(10, 0), c.was!!.first.local)
    }

    // ---- free times, wake ----

    @Test fun freeTimesInTheirZone() {
        val busy = listOf(inst(day.atTime(9, 0), 120), inst(day.atTime(13, 0), 60))
        val zone = TimeZone.of("Asia/Dhaka")
        val slots = Availability.free({ d -> if (d == day) busy else emptyList() }, day, 2, 9 * 60, 17 * 60, Duration.ofMinutes(30), day.atTime(7, 0), zone)
        assertEquals(day.atTime(11, 0), slots[0].start.toLocalDateTime())
        assertEquals(day.atTime(13, 0), slots[0].end.toLocalDateTime())
        assertEquals(day.atTime(14, 0), slots[1].start.toLocalDateTime())
        assertEquals(day.plusDays(1).atTime(9, 0), slots[2].start.toLocalDateTime())
        val london = Availability.inZone(slots[0], TimeZone.of("Europe/London"))
        assertEquals(LocalTime.of(5, 0), london.start.toLocalTime())
    }

    @Test fun wakeForTheFirstEvent() {
        val list = listOf(inst(day.atTime(1, 0), 60), inst(day.atTime(9, 0), 60), inst(day.atTime(7, 30), 30, partstat = Partstat.DECLINED), inst(day.atStartOfDay(), 1440, allDay = true))
        assertEquals(day.atTime(7, 30), Wake.plan(day, list, Duration.ofMinutes(90), LocalTime.of(10, 0), zone = TimeZone.UTC)!!.at)
        assertEquals(day.atTime(10, 0), Wake.plan(day, listOf(inst(day.atTime(15, 0), 60)), Duration.ofMinutes(90), LocalTime.of(10, 0))!!.at)
        assertNull(Wake.plan(day, listOf(inst(day.atStartOfDay(), 1440, allDay = true)), Duration.ofMinutes(90), LocalTime.of(10, 0)))
    }
}
