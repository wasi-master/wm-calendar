package com.wasimaster.wmcalendar.engine.ics

import com.wasimaster.wmcalendar.engine.Attendee
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.offsetAt
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Instant

/** Regressions found by fuzzing and reading the codec against RFC 5545. */
class IcsCodecBugTest {
    private fun ics(vararg lines: String) = lines.joinToString("\r\n") + "\r\n"

    private fun event(vararg props: String) = ics("BEGIN:VCALENDAR", "VERSION:2.0", "BEGIN:VEVENT", "UID:e1", *props, "END:VEVENT", "END:VCALENDAR")

    private val now = Instant.parse("2026-11-25T00:00:00Z")

    private fun roundTrip(i: Item): Item = IcsCodec.decode(IcsCodec.encode(listOf(IcsSeries(i)), now = now)).series.single().master

    @Test fun aBadCalendarColourDoesNotThrow() {
        val cal = IcsCodec.decode(ics("BEGIN:VCALENDAR", "X-APPLE-CALENDAR-COLOR:#ZZZZZZ", "BEGIN:VEVENT", "UID:a", "DTSTART:20260101T100000Z", "END:VEVENT", "END:VCALENDAR"))
        assertNull(cal.color)
        assertEquals(1, cal.series.size)
    }

    @Test fun aBadEventColourKeepsTheEvent() {
        val cal = IcsCodec.decode(event("DTSTART:20260101T100000Z", "COLOR:#12345G"))
        assertEquals(1, cal.series.size)
        assertNull(IcsCodec.parseColor("#-12345"))
    }

    @Test fun anOutOfRangeOffsetNameDoesNotThrow() {
        val cal = IcsCodec.decode(ics("BEGIN:VCALENDAR", "X-WR-TIMEZONE:GMT+99", "BEGIN:VEVENT", "UID:a", "DTSTART;TZID=UTC+77:20260101T100000", "END:VEVENT", "END:VCALENDAR"))
        assertEquals(1, cal.series.size)
        assertNull(IcsZones.resolve("UTC+19:00"))
    }

    @Test fun anOutOfRangeVtimezoneOffsetDoesNotThrow() {
        assertNull(IcsZones.parseOffset("+9900"))
        val cal = IcsCodec.decode(
            ics(
                "BEGIN:VCALENDAR", "X-WR-TIMEZONE:Custom", "BEGIN:VTIMEZONE", "TZID:Custom", "BEGIN:STANDARD", "DTSTART:19700101T000000",
                "TZOFFSETFROM:+9900", "TZOFFSETTO:+9900", "END:STANDARD", "END:VTIMEZONE",
                "BEGIN:VEVENT", "UID:a", "DTSTART;TZID=Custom:20260101T100000", "END:VEVENT", "END:VCALENDAR",
            ),
        )
        assertEquals(1, cal.series.size)
    }

    @Test fun aHugeDurationDoesNotLoseTheEvent() {
        assertNull(IcsCodec.parseDuration("P999999999999999D"))
        assertNull(IcsCodec.parseDuration("P99999999999999999999W"))
        assertNull(IcsCodec.parseDuration("P"))
        assertNull(IcsCodec.parseDuration("PT"))
        assertEquals(Duration.ZERO, IcsCodec.parseDuration("PT0S"))
        assertEquals(Duration.ofMinutes(-15), IcsCodec.parseDuration("-PT15M"))
        assertEquals(Duration.ofDays(7), IcsCodec.parseDuration("P1W"))
        assertEquals(Duration.ofHours(26), IcsCodec.parseDuration("P1DT2H"))
        val cal = IcsCodec.decode(
            event("DTSTART:20260101T100000Z", "DURATION:P99999999999D", "BEGIN:VALARM", "ACTION:DISPLAY", "TRIGGER:-P999999999999999D", "END:VALARM"),
        )
        assertEquals(1, cal.series.size)
        // A reminder longer than the model can hold is kept as written rather than wrapped around.
        val far = IcsCodec.decode(event("DTSTART:20260101T100000Z", "BEGIN:VALARM", "ACTION:DISPLAY", "TRIGGER:-P2000000D", "END:VALARM")).series.single().master
        assertTrue(far.alarms.isEmpty())
        assertTrue("TRIGGER:-P2000000D" in far.extra[IcsCodec.EXTRA_COMPS]!!)
    }

    @Test fun mailtoInAnyCase() {
        val m = IcsCodec.decode(event("DTSTART:20260101T100000Z", "ORGANIZER:Mailto:boss@example.com", "ATTENDEE;CN=Sam:MailTo:sam@example.com")).series.single().master
        assertEquals("boss@example.com", m.organizer)
        assertEquals("sam@example.com", m.attendees.single().email)
    }

    @Test fun anAttendeeWhoseNameHasQuotesAndColonsSurvives() {
        val i = Item(
            collectionId = 0, uid = "q", start = TimeSpec.Zoned(LocalDateTime.of(2026, 1, 1, 10, 0), TimeZone.UTC),
            attendees = listOf(Attendee("a@example.com", "\"Big\" Boss: CEO"), Attendee("b@example.com", "Line\nBreak^caret")),
        )
        val back = roundTrip(i)
        assertEquals(listOf("\"Big\" Boss: CEO", "Line\nBreak^caret"), back.attendees.map { it.name })
    }

    @Test fun aNonMailtoAttendeeIsNotGivenMailto() {
        val text = IcsCodec.encode(listOf(IcsSeries(IcsCodec.decode(event("DTSTART:20260101T100000Z", "ATTENDEE;CN=Room:urn:uuid:1234")).series.single().master)), now = now)
        assertTrue(text, "ATTENDEE;CN=Room;PARTSTAT=NEEDS-ACTION:urn:uuid:1234" in text)
    }

    @Test fun rawNewlinesInValuesCannotInjectLines() {
        val i = Item(
            collectionId = 0, uid = "u\r\nBEGIN:VEVENT", url = "http://x\nEND:VEVENT", parentUid = "p\rX",
            start = TimeSpec.Zoned(LocalDateTime.of(2026, 1, 1, 10, 0), TimeZone.UTC),
        )
        val text = IcsCodec.encode(listOf(IcsSeries(i)), now = now)
        assertEquals(1, Regex("(?m)^BEGIN:VEVENT").findAll(text).count())
        // Every line break in the file is a CRLF.
        assertFalse(Regex("\r(?!\n)|(?<!\r)\n").containsMatchIn(text))
        assertEquals(1, IcsCodec.decode(text).series.size)
    }

    @Test fun crOnlyLineEndings() {
        val cal = IcsCodec.decode(event("DTSTART:20260101T100000Z", "SUMMARY:Old Mac", " intosh").replace("\r\n", "\r"))
        assertEquals("Old Macintosh", cal.series.single().master.title)
    }

    @Test fun aLoneCarriageReturnInTextIsANewline() {
        assertEquals("a\\nb\\nc", ContentLines.escape("a\rb\r\nc"))
    }

    @Test fun aMissingEndDoesNotSwallowTheNextEvent() {
        val cal = IcsCodec.decode(
            ics(
                "BEGIN:VCALENDAR", "BEGIN:VEVENT", "UID:a", "DTSTART:20260101T100000Z", "SUMMARY:One",
                "BEGIN:VEVENT", "UID:b", "DTSTART:20260102T100000Z", "SUMMARY:Two", "END:VEVENT",
                "BEGIN:VEVENT", "UID:c", "DTSTART:20260103T100000Z", "SUMMARY:Three", "END:VEVENT", "END:VCALENDAR",
            ),
        )
        assertEquals(listOf("One", "Two", "Three"), cal.series.map { it.master.title })
        assertNull(cal.series.first().master.extra[IcsCodec.EXTRA_COMPS])
    }

    @Test fun startAndEndInDifferentZonesKeepTheLength() {
        // A flight: leaves Tokyo at 09:00 (00:00 UTC), lands in New York at 07:00 the same day, 12 hours later.
        val m = IcsCodec.decode(event("DTSTART;TZID=Asia/Tokyo:20260115T090000", "DTEND;TZID=America/New_York:20260115T070000")).series.single().master
        assertEquals(TimeSpec.Zoned(LocalDateTime.of(2026, 1, 15, 9, 0), TimeZone.of("Asia/Tokyo")), m.start)
        assertEquals(Duration.ofHours(12), Duration.between(m.start.local, m.end.local))
    }

    @Test fun utcExdatesAreWrittenInUtc() {
        val utc = TimeZone.of("UTC")
        val i = Item(
            collectionId = 0, uid = "x", start = TimeSpec.Zoned(LocalDateTime.of(2026, 1, 1, 10, 0), utc),
            rules = listOf(com.wasimaster.wmsuite.calendar.RRuleCodec.parse("FREQ=DAILY")),
            exdates = listOf(TimeSpec.Zoned(LocalDateTime.of(2026, 1, 2, 10, 0), utc)),
        )
        val text = IcsCodec.encode(listOf(IcsSeries(i)), now = now)
        assertTrue(text, "EXDATE:20260102T100000Z" in text)
    }

    @Test fun otherRelationsSurvive() {
        val m = IcsCodec.decode(event("DTSTART:20260101T100000Z", "RELATED-TO:parent-1", "RELATED-TO;RELTYPE=CHILD:child-1")).series.single().master
        assertEquals("parent-1", m.parentUid)
        val text = IcsCodec.encode(listOf(IcsSeries(m)), now = now)
        assertTrue(text, "RELATED-TO;RELTYPE=CHILD:child-1" in text)
        assertEquals(1, Regex("RELATED-TO:parent-1").findAll(text).count())
    }

    @Test fun aSeriesSplitOffKeepsItsLinkToTheOriginalThroughAFile() {
        val zone = TimeZone.of("Europe/Berlin")
        val start = TimeSpec.Zoned(LocalDateTime.of(2026, 1, 5, 9, 0), zone)
        val master = Item(
            id = 1, collectionId = 0, uid = "orig@x", title = "Standup", start = start, end = start.plus(Duration.ofMinutes(15)),
            rules = listOf(com.wasimaster.wmsuite.calendar.RRuleCodec.parse("FREQ=WEEKLY")), parentUid = "proj@x",
        )
        val at = LocalDateTime.of(2026, 1, 19, 9, 0)
        val edited = master.copy(title = "Standup v2", start = master.start.withLocal(at), end = master.start.withLocal(at.plusMinutes(15)))
        val plan = com.wasimaster.wmcalendar.engine.EditPlanner.planEdit(master, emptyList(), at, edited, com.wasimaster.wmcalendar.engine.EditScope.FOLLOWING)
        val tail = plan.ops.filterIsInstance<com.wasimaster.wmcalendar.engine.ItemOp.Insert>().single().item
        assertEquals("orig@x", tail.extra[IcsCodec.EXTRA_SPLIT_FROM])
        val text = IcsCodec.encode(listOf(IcsSeries(tail)), now = now)
        assertTrue(text, "RELATED-TO;RELTYPE=SIBLING:orig@x" in text)
        val back = IcsCodec.decode(text).series.single().master
        assertEquals("orig@x", back.extra[IcsCodec.EXTRA_SPLIT_FROM])
        // The parent stays the parent, and the link is not also kept as an unread line.
        assertEquals("proj@x", back.parentUid)
        assertEquals(text, IcsCodec.encode(listOf(IcsSeries(back)), now = now))
        assertEquals(2, Regex("RELATED-TO").findAll(text).count())
    }

    @Test fun aSiblingLinkFromAnotherAppIsReadAsTheSplitAndOthersKept() {
        val m = IcsCodec.decode(event("DTSTART:20260101T100000Z", "RELATED-TO;RELTYPE=SIBLING:a", "RELATED-TO;RELTYPE=sibling:b")).series.single().master
        assertEquals("a", m.extra[IcsCodec.EXTRA_SPLIT_FROM])
        assertNull(m.parentUid)
        val text = IcsCodec.encode(listOf(IcsSeries(m)), now = now)
        assertEquals(1, Regex("RELATED-TO;RELTYPE=SIBLING:a").findAll(text).count())
        assertTrue(text, "RELATED-TO;RELTYPE=sibling:b" in text)
        assertEquals(m, IcsCodec.decode(text).series.single().master)
    }

    @Test fun anOffsetDisplayNameUsesTheFilesOwnRules() {
        // Outlook names a zone by its display name and defines it in the file: summer time must apply.
        val tz = "(UTC-05:00) Eastern Time (US & Canada)"
        val cal = IcsCodec.decode(
            ics(
                "BEGIN:VCALENDAR", "BEGIN:VTIMEZONE", "TZID:$tz",
                "BEGIN:STANDARD", "DTSTART:16011104T020000", "RRULE:FREQ=YEARLY;BYDAY=1SU;BYMONTH=11", "TZOFFSETFROM:-0400", "TZOFFSETTO:-0500", "END:STANDARD",
                "BEGIN:DAYLIGHT", "DTSTART:16010311T020000", "RRULE:FREQ=YEARLY;BYDAY=2SU;BYMONTH=3", "TZOFFSETFROM:-0500", "TZOFFSETTO:-0400", "END:DAYLIGHT",
                "END:VTIMEZONE", "BEGIN:VEVENT", "UID:a", "DTSTART;TZID=\"$tz\":20260701T100000", "END:VEVENT", "END:VCALENDAR",
            ),
        )
        val start = cal.series.single().master.start
        assertEquals(Instant.parse("2026-07-01T14:00:00Z"), start.instant(TimeZone.UTC))
    }

    @Test fun attendeeParametersWithSemicolonsSurvive() {
        val doc = event("DTSTART:20260101T100000Z", "ATTENDEE;DELEGATED-FROM=\"mailto:a;b@x.com\";SENT-BY=\"mailto:s@x.com\";CN=C:mailto:c@x.com")
        val once = IcsCodec.encode(IcsCodec.decode(doc).series, now = now)
        assertTrue(once, "DELEGATED-FROM=\"mailto:a;b@x.com\";SENT-BY=\"mailto:s@x.com\"" in once.replace("\r\n ", ""))
        assertEquals(once, IcsCodec.encode(IcsCodec.decode(once).series, now = now))
        // What older versions stored, nothing quoted, still reads.
        assertEquals(listOf("SENT-BY" to "mailto:s@x.com", "RSVP" to "TRUE"), Prop.parseParams("SENT-BY=mailto:s@x.com;RSVP=TRUE"))
    }

    @Test fun aBackslashInANameIsKept() {
        val i = Item(collectionId = 0, uid = "b", start = TimeSpec.AllDay(LocalDate.of(2026, 1, 1)), attendees = listOf(Attendee("a@b.c", "C:\\new\\folder")))
        assertEquals("C:\\new\\folder", roundTrip(i).attendees.single().name)
    }

    @Test fun aSouthernZoneDefinedUnderAnotherNameKeepsItsSummer() {
        val def = IcsZones.definition(TimeZone.of("America/Santiago"))
        val renamed = Comp("VTIMEZONE").also { it.props += Prop("TZID", emptyList(), "Pacific SA Daylight"); it.children += def.children }
        val zone = IcsZones.resolve("Pacific SA Daylight", mapOf("Pacific SA Daylight" to renamed))!!
        val jan = LocalDateTime.of(2027, 1, 15, 12, 0)
        val santiago = TimeZone.of("America/Santiago")
        assertEquals(santiago.offsetAt(jan.toInstant(santiago)), zone.offsetAt(jan.toInstant(zone)))
    }

    @Test fun egyptsAutumnChangeIsWrittenForEveryYear() {
        val rule = IcsZones.definition(TimeZone.of("Africa/Cairo")).children.single { it.name == "STANDARD" }.value("RRULE")!!
        // 2030: the last Thursday of October is the 31st, so clocks change on Friday 1 November.
        assertEquals("FREQ=YEARLY;BYYEARDAY=-67,-66,-65,-64,-63,-62,-61;BYDAY=FR", rule)
    }

    @Test fun aFoldAfterABlankLineIsNotWrittenAsAFold() {
        // Found by the fuzzer: " TUS:CONFIRMED" became a property named " TUS", written back as a fold of the line before.
        val doc = event("DTSTART:20260101T100000Z", "PRIORITY:5", "STA", "", "  TUS:CONFIRMED", "LOCATION:Here")
        val once = IcsCodec.encode(IcsCodec.decode(doc).series, now = now)
        assertTrue(once, "PRIORITY:5\r\n" in once)
        assertEquals(once, IcsCodec.encode(IcsCodec.decode(once).series, now = now))
    }

    @Test fun anAllDayStartWithNoEnd() {
        val m = IcsCodec.decode(event("DTSTART;VALUE=DATE:20260101")).series.single().master
        assertEquals(TimeSpec.AllDay(LocalDate.of(2026, 1, 2)), m.end)
    }

    @Test fun foldingNeverSplitsACharacterNorPassesSeventyFiveOctets() {
        val line = "SUMMARY:" + "aé中😀".repeat(40)
        val out = ContentLines.write(listOf(line))
        for (l in out.split("\r\n").dropLast(1)) assertTrue(l.toByteArray().size <= 75)
        assertEquals(line, ContentLines.unfold(out).single())
    }
}
