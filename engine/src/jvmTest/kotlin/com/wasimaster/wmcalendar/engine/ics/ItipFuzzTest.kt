package com.wasimaster.wmcalendar.engine.ics

import com.wasimaster.wmcalendar.engine.Expansion
import com.wasimaster.wmcalendar.engine.Status
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random
import kotlin.time.Instant

/**
 * Invitations as Outlook, Google, Apple, Zoom and Teams send them, mutated: [Itip.read] and
 * everything after it ([Itip.outcome], [Itip.cancelled], [Itip.replied]) always return, fast,
 * never leave the file's RANGE mark on what the calendar keeps, and reading the same email
 * twice changes nothing the second time.
 */
class ItipFuzzTest {
    private fun ics(vararg lines: String) = lines.joinToString("\r\n") + "\r\n"

    /** Meeting-link boilerplate as Teams and Zoom write it, many kilobytes of it. */
    private fun boilerplate(lines: Int): String = (0 until lines).joinToString("\\n") { i ->
        when (i % 4) {
            0 -> "________________________________________________________________________________"
            1 -> "Join on your computer\\, mobile app or room device: https://teams.microsoft.com/l/meetup-join/19%3ameeting_$i%40thread.v2/0?context=%7b%22Tid%22%3a%22$i%22%7d"
            2 -> "+1 646-558-8656\\,\\,8${i}1234567# US (New York) – Meeting ID: 812 3456 7890; Passcode: 9$i"
            else -> "Find a local number: https://zoom.us/u/ab$i — 日本語 · Ünïcödé · 🎥"
        }
    }

    private val outlook = ics(
        "BEGIN:VCALENDAR", "METHOD:REQUEST", "PRODID:Microsoft Exchange Server 2010", "VERSION:2.0",
        "BEGIN:VTIMEZONE", "TZID:Pacific Standard Time", "BEGIN:STANDARD", "DTSTART:16010101T020000", "TZOFFSETFROM:-0700", "TZOFFSETTO:-0800",
        "RRULE:FREQ=YEARLY;INTERVAL=1;BYDAY=1SU;BYMONTH=11", "END:STANDARD", "BEGIN:DAYLIGHT", "DTSTART:16010101T020000", "TZOFFSETFROM:-0800",
        "TZOFFSETTO:-0700", "RRULE:FREQ=YEARLY;INTERVAL=1;BYDAY=2SU;BYMONTH=3", "END:DAYLIGHT", "END:VTIMEZONE",
        "BEGIN:VEVENT", "ORGANIZER;CN=Ana Ortiz:mailto:ana@contoso.com",
        "ATTENDEE;ROLE=REQ-PARTICIPANT;PARTSTAT=NEEDS-ACTION;RSVP=TRUE;CN=Me:mailto:me@example.org",
        "ATTENDEE;ROLE=OPT-PARTICIPANT;PARTSTAT=NEEDS-ACTION;RSVP=TRUE;CN=Sam:mailto:sam@example.com",
        "DESCRIPTION;LANGUAGE=en-US:Weekly numbers\\n" + boilerplate(400),
        "RRULE:FREQ=WEEKLY;UNTIL=20270331T160000Z;INTERVAL=1;BYDAY=TU;WKST=SU",
        "EXDATE;TZID=Pacific Standard Time:20261222T090000,20261229T090000",
        "UID:040000008200E00074C5B7101A82E00800000000A0B6C5D2E35BDB01000000000000000010000000F2E4",
        "SUMMARY;LANGUAGE=en-US:Numbers review", "DTSTART;TZID=Pacific Standard Time:20261201T090000", "DTEND;TZID=Pacific Standard Time:20261201T100000",
        "CLASS:PUBLIC", "PRIORITY:5", "DTSTAMP:20261120T170000Z", "TRANSP:OPAQUE", "STATUS:CONFIRMED", "SEQUENCE:3", "LOCATION;LANGUAGE=en-US:Microsoft Teams Meeting",
        "X-MICROSOFT-CDO-APPT-SEQUENCE:3", "X-MICROSOFT-CDO-BUSYSTATUS:TENTATIVE", "X-MICROSOFT-CDO-INTENDEDSTATUS:BUSY", "X-MICROSOFT-CDO-ALLDAYEVENT:FALSE",
        "X-MICROSOFT-CDO-IMPORTANCE:1", "X-MICROSOFT-CDO-INSTTYPE:1", "X-MICROSOFT-SKYPETEAMSMEETINGURL:https://teams.microsoft.com/l/meetup-join/x",
        "X-ALT-DESC;FMTTYPE=text/html:<html><body><p>" + "<span style='font-size:10pt'>Join</span>".repeat(300) + "</p></body></html>",
        "BEGIN:VALARM", "DESCRIPTION:REMINDER", "TRIGGER;RELATED=START:-PT15M", "ACTION:DISPLAY", "END:VALARM", "END:VEVENT",
        "BEGIN:VEVENT", "ORGANIZER;CN=Ana Ortiz:mailto:ana@contoso.com", "ATTENDEE;PARTSTAT=NEEDS-ACTION;RSVP=TRUE;CN=Me:mailto:me@example.org",
        "RECURRENCE-ID;TZID=Pacific Standard Time:20261208T090000",
        "UID:040000008200E00074C5B7101A82E00800000000A0B6C5D2E35BDB01000000000000000010000000F2E4",
        "SUMMARY;LANGUAGE=en-US:Numbers review (moved)", "DTSTART;TZID=Pacific Standard Time:20261208T130000", "DTEND;TZID=Pacific Standard Time:20261208T140000",
        "SEQUENCE:3", "DTSTAMP:20261120T170000Z", "END:VEVENT", "END:VCALENDAR",
    )

    private val google = ics(
        "BEGIN:VCALENDAR", "PRODID:-//Google Inc//Google Calendar 70.9054//EN", "VERSION:2.0", "CALSCALE:GREGORIAN", "METHOD:REQUEST",
        "BEGIN:VTIMEZONE", "TZID:Asia/Dhaka", "X-LIC-LOCATION:Asia/Dhaka", "BEGIN:STANDARD", "TZOFFSETFROM:+0600", "TZOFFSETTO:+0600", "TZNAME:+06",
        "DTSTART:19700101T000000", "END:STANDARD", "END:VTIMEZONE",
        "BEGIN:VEVENT", "DTSTART;TZID=Asia/Dhaka:20261202T150000", "DTEND;TZID=Asia/Dhaka:20261202T153000", "RRULE:FREQ=DAILY;COUNT=20;BYDAY=MO,TU,WE,TH,FR",
        "DTSTAMP:20261125T080000Z", "ORGANIZER;CN=Rafi:mailto:rafi@gmail.com", "UID:7kukuqrfedlm2f9t0vgd4cp3o4@google.com",
        "ATTENDEE;CUTYPE=INDIVIDUAL;ROLE=REQ-PARTICIPANT;PARTSTAT=ACCEPTED;CN=Rafi;X-NUM-GUESTS=0:mailto:rafi@gmail.com",
        "ATTENDEE;CUTYPE=INDIVIDUAL;ROLE=REQ-PARTICIPANT;PARTSTAT=NEEDS-ACTION;RSVP=TRUE;CN=me@example.org;X-NUM-GUESTS=0:mailto:me@example.org",
        "X-GOOGLE-CONFERENCE:https://meet.google.com/abc-defg-hij", "X-MICROSOFT-CDO-OWNERAPPTID:-1186298016", "CREATED:20261125T075959Z",
        "DESCRIPTION:Standup\\n\\n-::~:~::~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~:~::~:~::-\\nJoin with Google Meet: https://meet.google.com/abc-defg-hij\\n" + boilerplate(60),
        "LAST-MODIFIED:20261125T080000Z", "LOCATION:", "SEQUENCE:0", "STATUS:CONFIRMED", "SUMMARY:Standup", "TRANSP:OPAQUE",
        "BEGIN:VALARM", "ACTION:DISPLAY", "DESCRIPTION:This is an event reminder", "TRIGGER:-P0DT0H10M0S", "END:VALARM", "END:VEVENT", "END:VCALENDAR",
    )

    private val apple = ics(
        "BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//Apple Inc.//macOS 15.1//EN", "CALSCALE:GREGORIAN", "METHOD:REQUEST",
        "BEGIN:VTIMEZONE", "TZID:Europe/London", "BEGIN:DAYLIGHT", "TZOFFSETFROM:+0000", "RRULE:FREQ=YEARLY;BYMONTH=3;BYDAY=-1SU", "DTSTART:19810329T010000",
        "TZNAME:BST", "TZOFFSETTO:+0100", "END:DAYLIGHT", "BEGIN:STANDARD", "TZOFFSETFROM:+0100", "RRULE:FREQ=YEARLY;BYMONTH=10;BYDAY=-1SU",
        "DTSTART:19961027T020000", "TZNAME:GMT", "TZOFFSETTO:+0000", "END:STANDARD", "END:VTIMEZONE",
        "BEGIN:VEVENT", "ATTENDEE;CN=\"Me\";CUTYPE=INDIVIDUAL;EMAIL=\"me@example.org\";PARTSTAT=NEEDS-ACTION;ROLE=REQ-PARTICIPANT;RSVP=TRUE:mailto:me@example.org",
        "ATTENDEE;CN=\"Jo Bloggs\";CUTYPE=INDIVIDUAL;EMAIL=\"jo@icloud.com\";PARTSTAT=ACCEPTED;ROLE=CHAIR:mailto:jo@icloud.com",
        "DTEND;TZID=Europe/London:20261203T120000", "TRANSP:OPAQUE", "ORGANIZER;CN=\"Jo Bloggs\";EMAIL=\"jo@icloud.com\";SCHEDULE-AGENT=SERVER:mailto:jo@icloud.com",
        "UID:5A2C1E6B-3F1D-4C1A-9B7E-0F6E2D3C4B5A", "DTSTAMP:20261125T100000Z", "LOCATION:Kings Cross", "X-APPLE-TRAVEL-ADVISORY-BEHAVIOR:AUTOMATIC",
        "SEQUENCE:2", "SUMMARY:Coffee", "DTSTART;TZID=Europe/London:20261203T113000", "CREATED:20261120T100000Z", "RRULE:FREQ=WEEKLY;INTERVAL=2",
        "X-APPLE-STRUCTURED-LOCATION;VALUE=URI;X-ADDRESS=\"Kings Cross, London\";X-APPLE-RADIUS=70;X-TITLE=\"Kings Cross\":geo:51.5308,-0.1238",
        "END:VEVENT",
        "BEGIN:VEVENT", "UID:5A2C1E6B-3F1D-4C1A-9B7E-0F6E2D3C4B5A", "RECURRENCE-ID;RANGE=THISANDFUTURE;TZID=Europe/London:20261231T113000",
        "DTSTART;TZID=Europe/London:20261231T140000", "DTEND;TZID=Europe/London:20261231T143000", "SEQUENCE:2", "SUMMARY:Coffee (afternoons)",
        "ORGANIZER;CN=\"Jo Bloggs\":mailto:jo@icloud.com", "ATTENDEE;PARTSTAT=NEEDS-ACTION;RSVP=TRUE:mailto:me@example.org", "DTSTAMP:20261125T100000Z", "END:VEVENT",
        "END:VCALENDAR",
    )

    private val zoom = ics(
        "BEGIN:VCALENDAR", "PRODID:-//zoom.us//iCalendar Event//EN", "VERSION:2.0", "CALSCALE:GREGORIAN", "METHOD:PUBLISH", "CLASS:PUBLIC",
        "BEGIN:VEVENT", "DTSTAMP:20261125T090000Z", "DTSTART:20261204T140000Z", "DTEND:20261204T150000Z", "SUMMARY:Zoom meeting",
        "UID:20261125T090000Z-81234567890@fe80:0:0:0:0:0:0:1%awdl0", "TZID:America/New_York",
        "DESCRIPTION:Hi there\\,\\n\\nYou are invited to a Zoom webinar.\\n" + boilerplate(1500),
        "LOCATION:https://us02web.zoom.us/j/81234567890?pwd=abc", "ORGANIZER;CN=Host:mailto:host@zoom-customer.com",
        "BEGIN:VALARM", "TRIGGER:-PT10M", "ACTION:DISPLAY", "DESCRIPTION:Reminder", "END:VALARM", "END:VEVENT", "END:VCALENDAR",
    )

    private val outlookCancel = ics(
        "BEGIN:VCALENDAR", "METHOD:CANCEL", "PRODID:Microsoft Exchange Server 2010", "VERSION:2.0",
        "BEGIN:VEVENT", "ORGANIZER;CN=Ana Ortiz:mailto:ana@contoso.com", "ATTENDEE;ROLE=REQ-PARTICIPANT;PARTSTAT=NEEDS-ACTION;RSVP=TRUE;CN=Me:mailto:me@example.org",
        "DESCRIPTION;LANGUAGE=en-US:This one is off.\\n" + boilerplate(40),
        "UID:040000008200E00074C5B7101A82E00800000000A0B6C5D2E35BDB01000000000000000010000000F2E4",
        "RECURRENCE-ID:20261215T170000Z", "SUMMARY;LANGUAGE=en-US:Canceled: Numbers review", "DTSTART:20261215T170000Z", "DTEND:20261215T180000Z",
        "CLASS:PUBLIC", "PRIORITY:1", "DTSTAMP:20261201T170000Z", "TRANSP:TRANSPARENT", "STATUS:CANCELLED", "SEQUENCE:4",
        "X-MICROSOFT-CDO-BUSYSTATUS:FREE", "END:VEVENT", "END:VCALENDAR",
    )

    private val googleReply = ics(
        "BEGIN:VCALENDAR", "PRODID:-//Google Inc//Google Calendar 70.9054//EN", "VERSION:2.0", "CALSCALE:GREGORIAN", "METHOD:REPLY",
        "BEGIN:VEVENT", "DTSTART:20261202T090000Z", "DTEND:20261202T093000Z", "DTSTAMP:20261126T080000Z", "ORGANIZER;CN=me@example.org:mailto:me@example.org",
        "UID:7kukuqrfedlm2f9t0vgd4cp3o4@google.com", "RECURRENCE-ID;TZID=Asia/Dhaka:20261203T150000",
        "ATTENDEE;CUTYPE=INDIVIDUAL;ROLE=REQ-PARTICIPANT;PARTSTAT=DECLINED;CN=Rafi;X-NUM-GUESTS=0;X-RESPONSE-COMMENT=\"Out sick\":mailto:rafi@gmail.com",
        "SEQUENCE:0", "STATUS:CONFIRMED", "SUMMARY:Standup", "END:VEVENT", "END:VCALENDAR",
    )

    private val teamsCounter = ics(
        "BEGIN:VCALENDAR", "METHOD:COUNTER", "PRODID:Microsoft Exchange Server 2010", "VERSION:2.0",
        "BEGIN:VEVENT", "ORGANIZER:mailto:ana@contoso.com", "ATTENDEE;PARTSTAT=TENTATIVE:mailto:sam@example.com",
        "UID:040000008200E00074C5B7101A82E00800000000A0B6C5D2E35BDB01000000000000000010000000F2E4", "SUMMARY:New time proposed: Numbers review",
        "DTSTART:20261201T190000Z", "DTEND:20261201T200000Z", "SEQUENCE:3", "COMMENT:Can we do later?", "END:VEVENT", "END:VCALENDAR",
    )

    /** No METHOD: a forwarded event, which is a plain calendar file and not an invitation. */
    private val noMethod = google.replace("METHOD:REQUEST\r\n", "")

    /** Two events with different UIDs in one invitation, and a task. */
    private val mixed = ics(
        "BEGIN:VCALENDAR", "VERSION:2.0", "METHOD:REQUEST",
        "BEGIN:VEVENT", "UID:first@example.com", "SEQUENCE:1", "DTSTART:20261210T080000Z", "DTEND:20261210T090000Z", "SUMMARY:Kick-off",
        "RRULE:FREQ=WEEKLY;COUNT=4", "ORGANIZER:mailto:ana@example.com", "ATTENDEE:mailto:me@example.org", "END:VEVENT",
        "BEGIN:VEVENT", "UID:second@example.com", "SEQUENCE:7", "RECURRENCE-ID:20261217T080000Z", "DTSTART:20261217T100000Z", "DTEND:20261217T110000Z",
        "SUMMARY:Somebody else's", "ORGANIZER:mailto:bo@example.com", "ATTENDEE:mailto:me@example.org", "END:VEVENT",
        "BEGIN:VTODO", "UID:todo@example.com", "DTSTAMP:20261125T000000Z", "DUE;VALUE=DATE:20261212", "SUMMARY:Send the slides",
        "ORGANIZER:mailto:ana@example.com", "ATTENDEE;PARTSTAT=NEEDS-ACTION:mailto:me@example.org", "END:VTODO", "END:VCALENDAR",
    )

    private val todo = ics(
        "BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//Nextcloud Tasks//EN", "METHOD:REQUEST",
        "BEGIN:VTODO", "UID:task-assign-1@cloud.example.com", "DTSTAMP:20261125T000000Z", "SEQUENCE:1", "SUMMARY:Review the draft",
        "DUE;TZID=Europe/Berlin:20261205T170000", "STATUS:NEEDS-ACTION", "PRIORITY:1", "ORGANIZER;CN=Lea:mailto:lea@example.de",
        "ATTENDEE;CN=Me;PARTSTAT=NEEDS-ACTION;RSVP=TRUE:mailto:me@example.org", "RRULE:FREQ=WEEKLY;COUNT=3", "END:VTODO", "END:VCALENDAR",
    )

    private val seeds = listOf(outlook, google, apple, zoom, outlookCancel, googleReply, teamsCounter, noMethod, mixed, todo)

    private val junk = listOf(
        "SEQUENCE:-3", "SEQUENCE:99999999999", "SEQUENCE:", "SEQUENCE:7", "METHOD:CANCEL", "METHOD:REPLY", "METHOD:request", "METHOD:X-SOMETHING", "METHOD:",
        "RECURRENCE-ID;RANGE=THISANDFUTURE:20261215T170000Z", "RECURRENCE-ID;RANGE=THISANDPRIOR:20261208T170000Z", "RECURRENCE-ID;VALUE=DATE:20261208",
        "RECURRENCE-ID;TZID=Nowhere/Land:20261208T090000", "RECURRENCE-ID:garbage", "RECURRENCE-ID;RANGE=THISANDFUTURE;TZID=Europe/London:20261203T113000",
        "ATTENDEE:mailto:", "ATTENDEE;PARTSTAT=ACCEPTED:mailto:me@example.org", "ATTENDEE;PARTSTAT=X-WEIRD:mailto:sam@example.com", "ORGANIZER:",
        "STATUS:CANCELLED", "RRULE:FREQ=WEEKLY;COUNT=0", "RRULE:FREQ=DAILY;UNTIL=19000101T000000Z", "RRULE:FREQ=SECONDLY", "EXDATE:20261208T170000Z",
        "BEGIN:VEVENT", "END:VEVENT", "BEGIN:VTODO", "END:VTODO", "UID:", "UID:first@example.com", "DTSTART:20261201", "DTSTART;VALUE=DATE:20261201",
        "DTEND:19991231T000000Z", "BEGIN:VALARM", "END:VALARM", "END:VCALENDAR", "BEGIN:VCALENDAR",
    )

    private fun mutate(doc: String, r: Random): String {
        val lines = doc.split(Regex("\r\n|\n|\r")).toMutableList()
        repeat(1 + r.nextInt(5)) {
            if (lines.isEmpty()) lines += ""
            val i = r.nextInt(lines.size)
            when (r.nextInt(10)) {
                0 -> lines.removeAt(i)
                1 -> lines.add(i, lines[i])
                2 -> lines[i] = lines[i].take(r.nextInt(lines[i].length + 1))
                3, 4 -> lines.add(i, junk.random(r))
                5 -> {
                    val j = r.nextInt(lines.size)
                    val t = lines[i]; lines[i] = lines[j]; lines[j] = t
                }
                6 -> {
                    // A whole event copied under another UID, or under the same one.
                    val b = lines.indexOfFirst { it == "BEGIN:VEVENT" }
                    val e = lines.indexOfFirst { it == "END:VEVENT" }
                    if (b in 0 until e) lines.addAll(e + 1, lines.subList(b, e + 1).map { if (it.startsWith("UID:") && r.nextBoolean()) "UID:copy-${r.nextInt(3)}@example.com" else it })
                }
                7 -> lines[i] = lines[i].replace("SEQUENCE:", "SEQUENCE:" + r.nextInt(10))
                8 -> {
                    val at = r.nextInt(lines[i].length + 1)
                    lines[i] = lines[i].substring(0, at) + listOf(";", ":", "\"", "\\", "\u0000", "é", "\uD800", "\r\n ", ";RANGE=THISANDFUTURE").random(r) + lines[i].substring(at)
                }
                else -> lines[i] = if (r.nextBoolean()) lines[i].lowercase() else lines[i].uppercase()
            }
        }
        return lines.joinToString(if (r.nextInt(4) == 0) "\n" else "\r\n")
    }

    /** What a calendar holding [family] shows: each occurrence's start and title, the first 200 of each series. */
    private fun shown(family: Collection<IcsSeries>): List<Pair<Instant, String>> = family.flatMap { s ->
        val m = s.master
        val byRid = s.overrides.associateBy { Expansion.wallInSeries(m, it.recurrenceId!!) }
        val plain = if (!m.isRecurring) sequenceOf(m.start.local) else Expansion.recurrenceSet(m).occurrences()
        plain.take(200).filter { it !in byRid }.map { m.start.withLocal(it).instant(TimeZone.of("UTC")) to m.title }.toList() +
            byRid.values.filter { it.status != Status.CANCELLED }.map { it.start.instant(TimeZone.of("UTC")) to it.title }
    }.sortedWith(compareBy({ it.first }, { it.second }))

    /** A calendar by UID, written as the invitation screen writes an outcome. */
    private class Cal {
        val series = LinkedHashMap<String, IcsSeries>()

        fun family(uid: String): List<IcsSeries> = series[uid]?.let { h -> Itip.family(h) { series[it] } } ?: emptyList()

        fun read(msg: Itip.Message): ItipOutcome {
            val f = family(msg.first!!.uid)
            val out = Itip.outcome(msg, f.firstOrNull(), f.drop(1))
            val written = ArrayList<IcsSeries>()
            when (out) {
                is ItipOutcome.New -> written += listOf(out.series) + out.splits
                is ItipOutcome.Update -> {
                    out.removed.forEach { series.remove(it) }
                    written += listOf(out.series) + out.splits
                }
                is ItipOutcome.Cancel -> f.firstOrNull()?.let { h ->
                    val w = Itip.cancelled(h, out, f.drop(1))
                    w.removed.forEach { series.remove(it) }
                    written += w.put
                }
                is ItipOutcome.Reply -> f.firstOrNull()?.let { h -> written += Itip.replied(h, out, f.drop(1)) }
                else -> Unit
            }
            for (s in written) {
                for (i in listOf(s.master) + s.overrides) {
                    assertTrue("the file's RANGE mark kept on $i", IcsCodec.EXTRA_RANGE !in i.extra)
                    assertEquals(s.uid, i.uid)
                }
                assertTrue(s.master.recurrenceId == null)
                series[s.uid] = s
            }
            return out
        }
    }

    private fun check(doc: String, label: String, r: Random) {
        val t0 = System.nanoTime()
        val ctx = "$label\n--- input ---\n${doc.take(4000)}"
        try {
            val zone = listOf("UTC", "Asia/Dhaka", "America/Los_Angeles").map { TimeZone.of(it) }.random(r)
            val msg = Itip.read(doc, zone)
            val cal = IcsCodec.decode(doc, zone, keepOrphans = true)
            // An invitation exactly when the file says which iTIP method it is and holds something.
            assertEquals(ctx, cal.method != null && ItipMethod.entries.any { it.name == cal.method } && cal.series.isNotEmpty(), msg != null)
            if (msg == null) return
            // Against an empty calendar, against the series as an earlier invitation put it there, then the same email again.
            val empty = Cal()
            empty.read(msg)
            val held = Cal()
            listOf(outlook, google, apple, mixed, todo).firstOrNull { msg.first!!.uid in it }?.let { Itip.read(it, zone) }?.let { held.read(it) }
            held.read(msg)
            val once = shown(held.series.values)
            val second = held.read(msg)
            assertEquals("the same email read twice changed something (second outcome $second): $ctx", once, shown(held.series.values))
            // What it leaves writes out and reads back.
            val text = IcsCodec.encode(held.series.values.toList(), now = Instant.EPOCH)
            assertEquals(ctx, held.series.size, IcsCodec.decode(text).series.size)
        } catch (e: AssertionError) {
            throw e
        } catch (e: Throwable) {
            throw AssertionError("threw: $ctx", e)
        }
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue("slow ($ms ms): $ctx", ms < 2000)
    }

    @Test fun realInvitationsAreRead() {
        val r = Random(1)
        seeds.forEachIndexed { i, s -> check(s, "seed $i", r) }
        assertEquals(ItipMethod.REQUEST, Itip.read(outlook)!!.method)
        assertEquals(null, Itip.read(noMethod))
        assertEquals("first@example.com", Itip.read(mixed)!!.first!!.uid)
        // The long meeting text arrives whole.
        assertTrue(Itip.read(zoom)!!.first!!.master.description.length > 100_000)
        // Apple's change from 31 December on splits the series as it arrives.
        val n = Itip.outcome(Itip.read(apple)!!, null) as ItipOutcome.New
        assertEquals("Coffee (afternoons)", n.splits.single().master.title)
        // The task invitation is a task.
        assertTrue((Itip.outcome(Itip.read(todo)!!, null) as ItipOutcome.New).series.master.isTask)
    }

    @Test fun mutatedInvitationsNeverBreakTheReader() {
        val r = Random(0x17)
        val t0 = System.nanoTime()
        for (n in 0 until 2500) {
            var doc = mutate(seeds.random(r), r)
            if (r.nextInt(4) == 0) doc = mutate(doc, r)
            check(doc, "iteration $n", r)
        }
        assertTrue((System.nanoTime() - t0) / 1_000_000_000 < 90)
    }
}
