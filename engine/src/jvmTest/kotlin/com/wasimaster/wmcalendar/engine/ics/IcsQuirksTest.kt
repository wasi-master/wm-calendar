package com.wasimaster.wmcalendar.engine.ics

import com.wasimaster.wmcalendar.engine.Attendee
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.Partstat
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Instant

/** What real calendars write, and the leftovers of the first bug hunt. */
class IcsQuirksTest {
    private fun ics(vararg lines: String) = lines.joinToString("\r\n") + "\r\n"

    private fun event(vararg props: String) = ics("BEGIN:VCALENDAR", "VERSION:2.0", "BEGIN:VEVENT", "UID:e1", *props, "END:VEVENT", "END:VCALENDAR")

    private val now = Instant.parse("2026-11-25T00:00:00Z")

    private fun one(doc: String, zone: TimeZone = TimeZone.UTC) = IcsCodec.decode(doc, zone).series.single().master

    private fun written(i: Item) = IcsCodec.encode(listOf(IcsSeries(i)), now = now).replace("\r\n ", "")

    private fun utc(s: String) = Instant.parse(s)

    // ---- leftovers ----

    @Test fun aLeapSecondIsReadAsTheSecondBefore() {
        val m = one(
            event(
                "DTSTART:20161231T235960Z", "DTEND:20170101T000000Z", "RRULE:FREQ=DAILY;UNTIL=20170102T235960Z",
                "EXDATE:20170101T235960Z", "CREATED:20161231T235960Z",
                "BEGIN:VALARM", "ACTION:DISPLAY", "TRIGGER;VALUE=DATE-TIME:20161231T235960Z", "END:VALARM",
            ),
        )
        assertEquals(TimeSpec.Zoned(LocalDateTime.of(2016, 12, 31, 23, 59, 59), TimeZone.UTC), m.start)
        assertEquals("FREQ=DAILY;UNTIL=20170102T235959Z", com.wasimaster.wmsuite.calendar.RRuleCodec.format(m.rules.single()))
        assertEquals(LocalDateTime.of(2017, 1, 1, 23, 59, 59), m.exdates.single().local)
        assertEquals(utc("2016-12-31T23:59:59Z"), m.created)
        assertEquals(utc("2016-12-31T23:59:59Z"), m.alarms.single().at)
        // A leap second in a zone's wall time too.
        assertEquals(LocalDateTime.of(2016, 12, 31, 23, 59, 59), one(event("DTSTART;TZID=Europe/Berlin:20161231T235960")).start.local)
    }

    @Test fun theOrganizersNameAndParametersSurvive() {
        val m = one(event("DTSTART:20260101T100000Z", "ORGANIZER;CN=\"Lopez, Ana\";SENT-BY=\"mailto:pa@x.com\";LANGUAGE=es:mailto:ana@x.com"))
        assertEquals("ana@x.com", m.organizer)
        val text = written(m)
        assertTrue(text, "ORGANIZER;CN=\"Lopez, Ana\";SENT-BY=\"mailto:pa@x.com\";LANGUAGE=es:mailto:ana@x.com\r\n" in text)
        assertEquals(text, written(one(text)))
        // Moved to someone else, the old name does not follow.
        assertTrue("ORGANIZER:mailto:bo@x.com\r\n" in written(m.copy(organizer = "bo@x.com")))
        // With no parameters read, the name on the guest list is used.
        val made = Item(collectionId = 0, uid = "n", start = m.start, organizer = "me@x.com", attendees = listOf(Attendee("me@x.com", "Me Myself")))
        assertTrue("ORGANIZER;CN=Me Myself:mailto:me@x.com" in written(made))
    }

    @Test fun rolesAndAnswersTheModelHasNoWordForSurvive() {
        val doc = event(
            "DTSTART:20260101T100000Z", "ATTENDEE;ROLE=CHAIR;CN=A:mailto:a@x.com", "ATTENDEE;ROLE=NON-PARTICIPANT:mailto:b@x.com",
            "ATTENDEE;PARTSTAT=COMPLETED;ROLE=X-OBSERVER:mailto:c@x.com",
        )
        val m = one(doc)
        assertEquals(listOf(false, true, false), m.attendees.map { it.optional })
        val text = written(m)
        assertTrue(text, "ATTENDEE;CN=A;PARTSTAT=NEEDS-ACTION;ROLE=CHAIR:mailto:a@x.com" in text)
        assertTrue(text, "ATTENDEE;PARTSTAT=NEEDS-ACTION;ROLE=NON-PARTICIPANT:mailto:b@x.com" in text)
        assertTrue(text, "ATTENDEE;PARTSTAT=COMPLETED;ROLE=X-OBSERVER:mailto:c@x.com" in text)
        assertEquals(text, written(one(text)))
        // Once the person changes what the model holds, the model's word wins.
        val changed = written(m.copy(attendees = m.attendees.map { it.copy(optional = !it.optional, partstat = Partstat.ACCEPTED) }))
        assertTrue(changed, "ATTENDEE;CN=A;PARTSTAT=ACCEPTED;ROLE=OPT-PARTICIPANT:mailto:a@x.com" in changed)
        assertTrue(changed, "ATTENDEE;PARTSTAT=ACCEPTED:mailto:b@x.com" in changed)
        assertTrue(changed, "ATTENDEE;PARTSTAT=ACCEPTED;ROLE=OPT-PARTICIPANT:mailto:c@x.com" in changed)
    }

    @Test fun anAddressListStaysAList() {
        val m = one(event("DTSTART:20260101T100000Z", "ATTENDEE;MEMBER=\"mailto:g1@x.com\",\"mailto:g2@x.com\";DELEGATED-TO=\"mailto:d@x.com\":mailto:a@x.com"))
        val text = written(m)
        assertTrue(text, "MEMBER=\"mailto:g1@x.com\",\"mailto:g2@x.com\";DELEGATED-TO=\"mailto:d@x.com\"" in text)
        assertEquals(text, written(one(text)))
        val p = Prop.parse("X;MEMBER=\"mailto:a@x\",\"mailto:b@x\";CN=\"x, y\":v")!!
        assertEquals("mailto:a@x,mailto:b@x", p.param("MEMBER"))
        assertEquals(p.params, Prop.parseParams(Prop.paramsText(p.params)))
    }

    @Test fun deepNestingNeitherOverflowsNorLosesTheEvent() {
        val depth = 200_000
        val deep = "BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nUID:d\r\nDTSTART:20260101T100000Z\r\n" + "BEGIN:VALARM\r\nACTION:EMAIL\r\n".repeat(depth) +
            "END:VALARM\r\n".repeat(depth) + "END:VEVENT\r\nEND:VCALENDAR\r\n"
        val t0 = System.nanoTime()
        val cal = IcsCodec.decode(deep)
        assertEquals(1, cal.series.size)
        val once = IcsCodec.encode(cal.series, now = now)
        assertEquals(depth, Regex("BEGIN:VALARM").findAll(once).count())
        assertEquals(once, IcsCodec.encode(IcsCodec.decode(once).series, now = now))
        // Stray ENDs under a deep stack cost no more than the lines they are.
        IcsCodec.decode("BEGIN:VCALENDAR\r\n" + "BEGIN:X-A\r\n".repeat(depth) + "END:X-NOPE\r\n".repeat(depth))
        assertTrue((System.nanoTime() - t0) / 1_000_000 < 20_000)
        // Writing a tree built in code, too.
        var c = Comp("X-LEAF")
        repeat(depth) { c = Comp("X-NODE").also { p -> p.children += c } }
        assertEquals(2 * depth + 2, c.lines().size)
    }

    // ---- real-world files ----

    @Test fun outlookCustomZoneAndMicrosoftProperties() {
        val doc = ics(
            "BEGIN:VCALENDAR", "METHOD:REQUEST", "PRODID:Microsoft Exchange Server 2010", "VERSION:2.0",
            "BEGIN:VTIMEZONE", "TZID:Bangladesh Standard Time", "BEGIN:STANDARD", "DTSTART:16010101T000000", "TZOFFSETFROM:+0600", "TZOFFSETTO:+0600", "END:STANDARD", "END:VTIMEZONE",
            "BEGIN:VTIMEZONE", "TZID:Customized Time Zone 1", "BEGIN:STANDARD", "DTSTART:16010101T030000", "TZOFFSETFROM:+0200", "TZOFFSETTO:+0100",
            "RRULE:FREQ=YEARLY;INTERVAL=1;BYDAY=-1SU;BYMONTH=10", "END:STANDARD", "BEGIN:DAYLIGHT", "DTSTART:16010101T020000", "TZOFFSETFROM:+0100",
            "TZOFFSETTO:+0200", "RRULE:FREQ=YEARLY;INTERVAL=1;BYDAY=-1SU;BYMONTH=3", "END:DAYLIGHT", "END:VTIMEZONE",
            "BEGIN:VEVENT", "UID:040000008200E00074C5B7101A82E008", "DTSTART;TZID=Customized Time Zone 1:20260715T100000",
            "DTEND;TZID=Bangladesh Standard Time:20260715T150000", "SUMMARY;LANGUAGE=en-US:Review",
            "X-MICROSOFT-CDO-BUSYSTATUS:BUSY", "X-MICROSOFT-CDO-APPT-SEQUENCE:3", "X-MS-OLK-CONFTYPE:0", "X-MICROSOFT-SKYPETEAMSMEETINGURL:https://teams.example/l/1",
            "X-MS-OLK-AUTOFILLLOCATION:FALSE", "END:VEVENT", "END:VCALENDAR",
        )
        val m = one(doc)
        // 10:00 at +02:00 in July is 08:00 UTC; 15:00 in Dhaka is 09:00 UTC.
        assertEquals(utc("2026-07-15T08:00:00Z"), m.start.instant(TimeZone.UTC))
        assertEquals(utc("2026-07-15T09:00:00Z"), m.end.instant(TimeZone.UTC))
        val text = written(m)
        for (x in listOf("X-MICROSOFT-CDO-BUSYSTATUS:BUSY", "X-MICROSOFT-CDO-APPT-SEQUENCE:3", "X-MS-OLK-CONFTYPE:0", "X-MICROSOFT-SKYPETEAMSMEETINGURL:https://teams.example/l/1")) {
            assertTrue(x, x in text)
        }
    }

    @Test fun exchangeMidnightToMidnightMarkedAllDayIsAllDay() {
        val m = one(event("DTSTART;TZID=W. Europe Standard Time:20260105T000000", "DTEND;TZID=W. Europe Standard Time:20260107T000000", "X-MICROSOFT-CDO-ALLDAYEVENT:TRUE"))
        assertEquals(TimeSpec.AllDay(LocalDate.of(2026, 1, 5)), m.start)
        assertEquals(TimeSpec.AllDay(LocalDate.of(2026, 1, 7)), m.end)
        // Not marked, or not at midnight: kept as timed.
        assertFalse(one(event("DTSTART;TZID=Europe/Berlin:20260105T000000", "DTEND;TZID=Europe/Berlin:20260106T000000")).isAllDay)
        assertFalse(one(event("DTSTART;TZID=Europe/Berlin:20260105T090000", "DTEND;TZID=Europe/Berlin:20260106T000000", "X-MICROSOFT-CDO-ALLDAYEVENT:TRUE")).isAllDay)
    }

    @Test fun googleCalendarZoneIsUsedForUtcTimes() {
        val cal = IcsCodec.decode(
            ics(
                "BEGIN:VCALENDAR", "X-WR-CALNAME:Family", "X-WR-TIMEZONE:Asia/Dhaka", "BEGIN:VEVENT", "UID:g1", "DTSTART:20261124T040000Z", "DTEND:20261124T050000Z",
                "END:VEVENT", "END:VCALENDAR",
            ),
        )
        assertEquals(TimeZone.of("Asia/Dhaka"), cal.zone)
        assertEquals(TimeSpec.Zoned(LocalDateTime.of(2026, 11, 24, 10, 0), TimeZone.of("Asia/Dhaka")), cal.series.single().master.start)
    }

    @Test fun appleStructuredLocationIsKeptAsWritten() {
        val line = "X-APPLE-STRUCTURED-LOCATION;VALUE=URI;X-ADDRESS=\"1 Infinite Loop\\nCupertino, CA\";X-APPLE-RADIUS=70;X-TITLE=\"Apple, Inc\":geo:37.33,-122.03"
        val m = one(event("DTSTART:20260101T100000Z", "LOCATION:Apple", line))
        assertTrue(line in written(m))
        assertEquals("Apple", m.location)
    }

    @Test fun iCloudLowerCaseNamesAndParameters() {
        val m = one(event("dtstart;tzid=america/new_york:20260701T100000", "dtend;value=date-time;tzid=america/new_york:20260701T113000", "summary:lower", "x-apple-travel-advisory-behavior:AUTOMATIC"))
        assertEquals(TimeSpec.Zoned(LocalDateTime.of(2026, 7, 1, 10, 0), TimeZone.of("America/New_York")), m.start)
        assertEquals(Duration.ofMinutes(90), m.duration)
        assertEquals("lower", m.title)
        assertTrue("X-APPLE-TRAVEL-ADVISORY-BEHAVIOR:AUTOMATIC" in written(m))
    }

    @Test fun lineEndingsAndFoldsOfEveryKind() {
        val crlf = event("DTSTART:20260101T100000Z", "SUMMARY:Hello", " world", "DESCRIPTION:a b ", "\tc")
        for (doc in listOf(crlf, crlf.replace("\r\n", "\n"), crlf.replace("\r\n", "\r"), "﻿" + crlf)) {
            val m = one(doc)
            assertEquals("Helloworld", m.title)
            // A space before the fold is the text's own and stays.
            assertEquals("a b c", m.description)
        }
        // A trailing space after a fold, and a fold holding nothing but a space.
        assertEquals("Hello  world", one(event("DTSTART:20260101T100000Z", "SUMMARY:Hello ", "  world", " ")).title)
    }

    @Test fun aCharacterSplitAcrossAFoldIsJoinedInTheBytes() {
        // "é" is C3 A9: a careless writer folds between the two.
        val bytes = "BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nUID:x\r\nDTSTART:20260101T100000Z\r\nSUMMARY:caf".toByteArray() +
            byteArrayOf(0xC3.toByte(), '\r'.code.toByte(), '\n'.code.toByte(), ' '.code.toByte(), 0xA9.toByte()) +
            " 😀 ok\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n".toByteArray()
        assertFalse(String(bytes, Charsets.UTF_8).let { one(it).title }.startsWith("café"))
        assertEquals("café 😀 ok", one(String(ContentLines.unfoldBytes(bytes), Charsets.UTF_8)).title)
        // Unfolding the bytes first changes nothing for a well-made file.
        val good = IcsCodec.encode(listOf(IcsSeries(Item(collectionId = 0, uid = "y", title = "é😀中".repeat(60), start = TimeSpec.AllDay(LocalDate.of(2026, 1, 1))))), now = now)
        assertEquals(one(good), one(String(ContentLines.unfoldBytes(good.toByteArray()), Charsets.UTF_8)))
        // Nor does a fold after an empty line, which the text reader leaves alone too.
        val blank = "A:1\r\n\r\n B:2\r\n".toByteArray()
        assertEquals(ContentLines.unfold(String(blank)), ContentLines.unfold(String(ContentLines.unfoldBytes(blank))))
    }

    @Test fun aDateEndOnATimedStartEndsAtThatMidnight() {
        val m = one(event("DTSTART;TZID=Europe/Berlin:20260101T100000", "DTEND;VALUE=DATE:20260103"))
        assertEquals(TimeSpec.Zoned(LocalDateTime.of(2026, 1, 3, 0, 0), TimeZone.of("Europe/Berlin")), m.end)
        assertFalse(m.isAllDay)
    }

    @Test fun durationsWithWeeksAndDays() {
        assertEquals(Duration.ofDays(9) + Duration.ofHours(3), one(event("DTSTART:20260101T100000Z", "DURATION:P1W2DT3H")).duration)
        assertEquals(Duration.ofDays(14), one(event("DTSTART;VALUE=DATE:20260101", "DURATION:P2W")).duration)
        assertEquals(Duration.ofMinutes(90), one(event("DTSTART:20260101T100000Z", "DURATION:+PT1H30M")).duration)
        // A day of DURATION is a calendar day: 10:00 the next day across the spring change.
        assertEquals(LocalDateTime.of(2026, 3, 30, 10, 0), one(event("DTSTART;TZID=Europe/Berlin:20260329T100000", "DURATION:P1D")).end.local)
    }

    @Test fun periodRdatesKeepTheirStarts() {
        val m = one(event("DTSTART:20260101T100000Z", "RRULE:FREQ=DAILY;COUNT=2", "RDATE;VALUE=PERIOD:20260110T100000Z/20260110T120000Z,20260111T100000Z/PT2H"))
        assertEquals(listOf(LocalDateTime.of(2026, 1, 10, 10, 0), LocalDateTime.of(2026, 1, 11, 10, 0)), m.rdates.map { it.local })
        assertEquals(m.rdates, one(written(m)).rdates)
    }

    @Test fun tzidQuotedWithAVendorPathOrInAnyCase() {
        val berlin = TimeZone.of("Europe/Berlin")
        for (tzid in listOf("\"Europe/Berlin\"", "/Europe/Berlin", "/mozilla.org/20050126_1/Europe/Berlin", "\"/softwarestudio.org/Olson_20011030_5/Europe/Berlin\"", "europe/berlin")) {
            assertEquals(tzid, berlin, (one(event("DTSTART;TZID=$tzid:20260101T100000")).start as TimeSpec.Zoned).zone)
        }
        assertEquals(TimeZone.of("America/Argentina/Buenos_Aires"), (one(event("DTSTART;TZID=/mozilla.org/20050126_1/America/Argentina/Buenos_Aires:20260101T100000")).start as TimeSpec.Zoned).zone)
    }

    @Test fun aDefinitionWhoseSummerTimeEndedHasNone() {
        // Brazil dropped summer time in 2019; the file still lists its last one.
        val doc = ics(
            "BEGIN:VCALENDAR", "BEGIN:VTIMEZONE", "TZID:Brasilia",
            "BEGIN:STANDARD", "DTSTART:20180218T000000", "RRULE:FREQ=YEARLY;BYMONTH=2;BYDAY=3SU;UNTIL=20180218T020000Z", "TZOFFSETFROM:-0200", "TZOFFSETTO:-0300", "END:STANDARD",
            "BEGIN:DAYLIGHT", "DTSTART:20181104T000000", "RRULE:FREQ=YEARLY;BYMONTH=11;BYDAY=1SU;UNTIL=20181104T030000Z", "TZOFFSETFROM:-0300", "TZOFFSETTO:-0200", "END:DAYLIGHT",
            "BEGIN:STANDARD", "DTSTART:20190217T000000", "TZOFFSETFROM:-0200", "TZOFFSETTO:-0300", "END:STANDARD",
            "END:VTIMEZONE", "BEGIN:VEVENT", "UID:a", "DTSTART;TZID=Brasilia:20270115T100000", "END:VEVENT",
            "BEGIN:VEVENT", "UID:b", "DTSTART;TZID=Brasilia:20270715T100000", "END:VEVENT", "END:VCALENDAR",
        )
        val starts = IcsCodec.decode(doc).series.map { it.master.start.instant(TimeZone.UTC) }
        assertEquals(listOf(utc("2027-01-15T13:00:00Z"), utc("2027-07-15T13:00:00Z")), starts)
    }

    @Test fun aDefinitionWithNoSummerTimeMatchesAZoneWithNone() {
        // Arizona under a made-up name: not Boise or Denver, which change their clocks.
        val doc = ics(
            "BEGIN:VCALENDAR", "BEGIN:VTIMEZONE", "TZID:Arizona Time", "BEGIN:STANDARD", "DTSTART:16010101T000000", "TZOFFSETFROM:-0700", "TZOFFSETTO:-0700",
            "END:STANDARD", "END:VTIMEZONE", "BEGIN:VEVENT", "UID:a", "DTSTART;TZID=Arizona Time:20260701T100000", "END:VEVENT", "END:VCALENDAR",
        )
        assertEquals(utc("2026-07-01T17:00:00Z"), one(doc).start.instant(TimeZone.UTC))
    }

    @Test fun aDefinitionWithManyObservancesUsesTheNewest() {
        // tzurl.org style: the 1987-2006 US rule ended, the 2007 one is current.
        val doc = ics(
            "BEGIN:VCALENDAR", "BEGIN:VTIMEZONE", "TZID:US-Eastern ",
            "BEGIN:DAYLIGHT", "DTSTART:19870405T020000", "RRULE:FREQ=YEARLY;BYMONTH=4;BYDAY=1SU;UNTIL=20060402T070000Z", "TZOFFSETFROM:-0500", "TZOFFSETTO:-0400", "END:DAYLIGHT",
            "BEGIN:STANDARD", "DTSTART:19671029T020000", "RRULE:FREQ=YEARLY;BYMONTH=10;BYDAY=-1SU;UNTIL=20061029T060000Z", "TZOFFSETFROM:-0400", "TZOFFSETTO:-0500", "END:STANDARD",
            "BEGIN:DAYLIGHT", "DTSTART:20070311T020000", "RRULE:FREQ=YEARLY;BYMONTH=3;BYDAY=2SU", "TZOFFSETFROM:-0500", "TZOFFSETTO:-0400", "END:DAYLIGHT",
            "BEGIN:STANDARD", "DTSTART:20071104T020000", "RRULE:FREQ=YEARLY;BYMONTH=11;BYDAY=1SU", "TZOFFSETFROM:-0400", "TZOFFSETTO:-0500", "END:STANDARD",
            "END:VTIMEZONE",
            "BEGIN:VEVENT", "UID:a", "DTSTART;TZID=US-Eastern:20260315T100000", "END:VEVENT",
            "BEGIN:VEVENT", "UID:b", "DTSTART;TZID=US-Eastern:20261215T100000", "END:VEVENT", "END:VCALENDAR",
        )
        val starts = IcsCodec.decode(doc).series.map { it.master.start.instant(TimeZone.UTC) }
        assertEquals(listOf(utc("2026-03-15T14:00:00Z"), utc("2026-12-15T15:00:00Z")), starts)
    }

    @Test fun anExruleIsKeptAsWritten() {
        // The model has no EXRULE: it goes back out untouched (see RecurrenceSet for expanding one).
        val m = one(event("DTSTART:20260105T100000Z", "RRULE:FREQ=DAILY;COUNT=4", "EXRULE:FREQ=WEEKLY;BYDAY=TU"))
        assertTrue("EXRULE:FREQ=WEEKLY;BYDAY=TU\r\n" in written(m))
    }

    @Test fun anAlarmWithAClientsBookkeepingStillRings() {
        val m = one(
            event(
                "DTSTART:20261201T100000Z",
                // Apple, after it was dismissed.
                "BEGIN:VALARM", "ACTION:DISPLAY", "TRIGGER:-PT15M", "DESCRIPTION:Reminder", "UID:A1B2", "X-WR-ALARMUID:A1B2",
                "ACKNOWLEDGED:20261201T094600Z", "X-APPLE-DEFAULT-ALARM:TRUE", "END:VALARM",
                // Thunderbird, snoozed.
                "BEGIN:VALARM", "ACTION:DISPLAY", "TRIGGER;RELATED=END:PT5M", "DESCRIPTION;LANGUAGE=en:Default Mozilla Description",
                "X-MOZ-LASTACK:20261201T090000Z", "X-MOZ-SNOOZE-TIME:20261201T095500Z", "X-MOZ-SNOOZE-TIME-1764583200000000:20261201T095500Z", "END:VALARM",
                // One the model cannot hold: it repeats. Kept as written.
                "BEGIN:VALARM", "ACTION:DISPLAY", "TRIGGER:-PT30M", "REPEAT:2", "DURATION:PT5M", "ACKNOWLEDGED:20261201T093000Z", "END:VALARM",
            ),
        )
        assertEquals(listOf(com.wasimaster.wmcalendar.engine.Alarm(15), com.wasimaster.wmcalendar.engine.Alarm(-5, fromEnd = true)), m.alarms)
        assertTrue(written(m).contains("REPEAT:2"))
        assertEquals(1, Regex("REPEAT:2").findAll(written(m)).count())
        assertEquals(3, Regex("BEGIN:VALARM").findAll(written(m)).count())
    }
}
