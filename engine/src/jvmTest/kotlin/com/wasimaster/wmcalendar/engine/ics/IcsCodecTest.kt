package com.wasimaster.wmcalendar.engine.ics

import com.wasimaster.wmcalendar.engine.ItemType
import com.wasimaster.wmcalendar.engine.Partstat
import com.wasimaster.wmcalendar.engine.Status
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.UtcOffset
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

class IcsCodecTest {
    private fun ics(vararg lines: String) = lines.joinToString("\r\n") + "\r\n"

    private val google = ics(
        "BEGIN:VCALENDAR",
        "PRODID:-//Google Inc//Google Calendar 70.9054//EN",
        "VERSION:2.0",
        "X-WR-CALNAME:Work",
        "X-WR-TIMEZONE:Asia/Dhaka",
        "BEGIN:VEVENT",
        "DTSTART:20261124T040000Z",
        "DTEND:20261124T050000Z",
        "UID:lone@google.com",
        "SUMMARY:Dentist\\, Dr. Rahman",
        "DESCRIPTION:Bring the X-ray\\nand the card",
        "LOCATION:Dhanmondi",
        "BEGIN:VALARM",
        "ACTION:DISPLAY",
        "DESCRIPTION:This is an event reminder",
        "TRIGGER:-P0DT0H30M0S",
        "END:VALARM",
        "END:VEVENT",
        "BEGIN:VEVENT",
        "DTSTART;TZID=Asia/Dhaka:20261123T093000",
        "DTEND;TZID=Asia/Dhaka:20261123T094500",
        "RRULE:FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,SU",
        "EXDATE;TZID=Asia/Dhaka:20261125T093000",
        "UID:standup@google.com",
        "SUMMARY:Standup",
        "ATTENDEE;CUTYPE=INDIVIDUAL;ROLE=REQ-PARTICIPANT;PARTSTAT=ACCEPTED;CN=Wasi;X-NUM-GUESTS=0:mailto:wasi@example.com",
        "ORGANIZER;CN=Boss:mailto:boss@example.com",
        "END:VEVENT",
        "BEGIN:VEVENT",
        "DTSTART;TZID=Asia/Dhaka:20261124T110000",
        "DTEND;TZID=Asia/Dhaka:20261124T111500",
        "RECURRENCE-ID;TZID=Asia/Dhaka:20261124T093000",
        "UID:standup@google.com",
        "SUMMARY:Standup (late)",
        "END:VEVENT",
        "END:VCALENDAR",
    )

    @Test fun readsAGoogleExport() {
        val cal = IcsCodec.decode(google)
        assertEquals("Work", cal.name)
        assertEquals(TimeZone.of("Asia/Dhaka"), cal.zone)
        assertEquals(2, cal.series.size)
        val lone = cal.series.first { it.uid == "lone@google.com" }.master
        assertEquals("Dentist, Dr. Rahman", lone.title)
        assertEquals("Bring the X-ray\nand the card", lone.description)
        // Written in UTC; read in the calendar's zone at the same instant.
        assertEquals(TimeSpec.Zoned(LocalDateTime.of(2026, 11, 24, 10, 0), TimeZone.of("Asia/Dhaka")), lone.start)
        assertEquals(30, lone.alarms.single().minutesBefore)
        val standup = cal.series.first { it.uid == "standup@google.com" }
        assertEquals(1, standup.master.rules.size)
        assertEquals(1, standup.master.exdates.size)
        assertEquals("Standup (late)", standup.overrides.single().title)
        assertEquals(LocalDateTime.of(2026, 11, 24, 9, 30), standup.overrides.single().recurrenceId!!.local)
        val me = standup.master.attendees.single()
        assertEquals(Partstat.ACCEPTED, me.partstat)
        assertEquals("boss@example.com", standup.master.organizer)
    }

    @Test fun writingAndReadingAgainKeepsEverything() {
        val first = IcsCodec.decode(google)
        val again = IcsCodec.decode(IcsCodec.encode(first.series, first.name))
        assertEquals(first.series.map { it.master.copy(modified = null) }, again.series.map { it.master.copy(modified = null) })
        assertEquals(first.series.flatMap { it.overrides }, again.series.flatMap { it.overrides })
        // The parameters the model does not hold, like CUTYPE and X-NUM-GUESTS, go back out.
        val text = IcsCodec.encode(first.series)
        assertTrue(text.contains("CUTYPE=INDIVIDUAL"))
        assertTrue(text.contains("X-NUM-GUESTS=0"))
    }

    @Test fun unknownPropertiesAndAlarmsPassThrough() {
        val text = ics(
            "BEGIN:VCALENDAR", "VERSION:2.0",
            "BEGIN:VEVENT", "UID:x1", "DTSTART;VALUE=DATE:20261201", "SUMMARY:Party",
            "X-MOZ-GENERATION:3", "X-CUSTOM;FOO=\"a:b\":value;with;semis",
            "BEGIN:VALARM", "ACTION:EMAIL", "ATTENDEE:mailto:me@example.com", "SUMMARY:Party", "DESCRIPTION:Soon", "TRIGGER:-P1D", "END:VALARM",
            "END:VEVENT", "END:VCALENDAR",
        )
        val item = IcsCodec.decode(text).series.single().master
        assertTrue(item.alarms.isEmpty())
        assertEquals(TimeSpec.AllDay(LocalDate.of(2026, 12, 2)), item.end)
        val out = IcsCodec.encode(listOf(IcsSeries(item)))
        assertTrue(out.contains("X-MOZ-GENERATION:3"))
        assertTrue(out.contains("X-CUSTOM;FOO=\"a:b\":value;with;semis"))
        assertTrue(out.contains("ACTION:EMAIL"))
        assertEquals(item.copy(modified = null), IcsCodec.decode(out).series.single().master.copy(modified = null))
    }

    @Test fun outlookWindowsZoneNames() {
        val text = ics(
            "BEGIN:VCALENDAR", "VERSION:2.0",
            "BEGIN:VTIMEZONE", "TZID:W. Europe Standard Time",
            "BEGIN:STANDARD", "DTSTART:16010101T030000", "TZOFFSETFROM:+0200", "TZOFFSETTO:+0100", "RRULE:FREQ=YEARLY;BYDAY=-1SU;BYMONTH=10", "END:STANDARD",
            "BEGIN:DAYLIGHT", "DTSTART:16010101T020000", "TZOFFSETFROM:+0100", "TZOFFSETTO:+0200", "RRULE:FREQ=YEARLY;BYDAY=-1SU;BYMONTH=3", "END:DAYLIGHT",
            "END:VTIMEZONE",
            "BEGIN:VEVENT", "UID:o1", "DTSTART;TZID=W. Europe Standard Time:20261124T100000",
            "DTEND;TZID=W. Europe Standard Time:20261124T110000", "SUMMARY:Review", "END:VEVENT",
            "END:VCALENDAR",
        )
        val start = IcsCodec.decode(text).series.single().master.start as TimeSpec.Zoned
        assertEquals(TimeZone.of("Europe/Berlin"), start.zone)
    }

    @Test fun anUnknownZoneNameIsReadFromItsDefinition() {
        val def = IcsZones.definition(TimeZone.of("Europe/Berlin"))
        val renamed = Comp("VTIMEZONE").also { c ->
            c.props += Prop("TZID", emptyList(), "My Office")
            c.children += def.children
        }
        val zone = IcsZones.resolve("My Office", mapOf("My Office" to renamed))
        assertNotNull(zone)
        val instant = LocalDateTime.of(2026, 7, 1, 12, 0).toInstant(TimeZone.UTC)
        assertEquals(UtcOffset(hours = 2), zone!!.offsetAt(instant))
    }

    @Test fun writtenZonesCarryTheirRules() {
        val berlin = IcsZones.definition(TimeZone.of("Europe/Berlin")).lines().joinToString("\n")
        assertTrue(berlin.contains("RRULE:FREQ=YEARLY;BYMONTH=3;BYDAY=-1SU"))
        assertTrue(berlin.contains("RRULE:FREQ=YEARLY;BYMONTH=10;BYDAY=-1SU"))
        val dhaka = IcsZones.definition(TimeZone.of("Asia/Dhaka")).lines().joinToString("\n")
        assertTrue(dhaka.contains("TZOFFSETTO:+0600"))
        val ny = IcsZones.definition(TimeZone.of("America/New_York")).lines().joinToString("\n")
        assertTrue(ny.contains("BYMONTH=3;BYDAY=2SU"))
        assertTrue(ny.contains("BYMONTH=11;BYDAY=1SU"))
    }

    @Test fun vendorPathZoneNames() {
        assertEquals(TimeZone.of("Europe/Berlin"), IcsZones.resolve("/mozilla.org/20050126_1/Europe/Berlin"))
        assertEquals(TimeZone.of("America/New_York"), IcsZones.resolve("/softwarestudio.org/Olson_20011030_5/America/New_York"))
        assertEquals(TimeZone.of("Asia/Kolkata"), IcsZones.resolve("India Standard Time"))
    }

    @Test fun longLinesFoldAtSeventyFiveOctetsWithoutSplittingCharacters() {
        val title = "Meeting about the 🎉 launch party with everyone from the team and their families, ünïcødé"
        val item = IcsCodec.decode(ics("BEGIN:VCALENDAR", "BEGIN:VEVENT", "UID:f", "DTSTART:20261201T100000", "SUMMARY:x", "END:VEVENT", "END:VCALENDAR"))
            .series.single().master.copy(title = title)
        val out = IcsCodec.encode(listOf(IcsSeries(item)))
        for (line in out.split("\r\n")) assertTrue(line, line.toByteArray().size <= 75)
        assertEquals(title, IcsCodec.decode(out).series.single().master.title)
    }

    @Test fun tasksWithAndWithoutStart() {
        val text = ics(
            "BEGIN:VCALENDAR", "VERSION:2.0",
            "BEGIN:VTODO", "UID:t1", "SUMMARY:Buy milk", "DUE;VALUE=DATE:20261126", "STATUS:NEEDS-ACTION", "PRIORITY:1", "END:VTODO",
            "BEGIN:VTODO", "UID:t2", "SUMMARY:Done thing", "DTSTART:20261120T090000", "COMPLETED:20261121T080000Z", "STATUS:COMPLETED", "PERCENT-COMPLETE:100",
            "RELATED-TO:t1", "END:VTODO",
            "END:VCALENDAR",
        )
        val cal = IcsCodec.decode(text)
        val t1 = cal.series.first { it.uid == "t1" }.master
        assertEquals(ItemType.TASK, t1.type)
        assertEquals(TimeSpec.AllDay(LocalDate.of(2026, 11, 26)), t1.due)
        assertEquals(1, t1.priority)
        val t2 = cal.series.first { it.uid == "t2" }.master
        assertEquals(Status.COMPLETED, t2.status)
        assertEquals("t1", t2.parentUid)
        val out = IcsCodec.encode(cal.series)
        // A task written with no start is written back with none.
        val t1Block = out.substringAfter("UID:t1").substringBefore("END:VTODO")
        assertFalse(t1Block.contains("DTSTART"))
        assertEquals(cal.series.map { it.master.copy(modified = null) }, IcsCodec.decode(out).series.map { it.master.copy(modified = null) })
    }

    @Test fun eventsWithDurationAndNoEnd() {
        val cal = IcsCodec.decode(ics(
            "BEGIN:VCALENDAR",
            "BEGIN:VEVENT", "UID:d1", "DTSTART;TZID=Europe/Paris:20261201T100000", "DURATION:PT1H30M", "END:VEVENT",
            "BEGIN:VEVENT", "UID:d2", "DTSTART;VALUE=DATE:20261205", "END:VEVENT",
            "BEGIN:VEVENT", "UID:d3", "DTSTART:20261205T120000", "END:VEVENT",
            "END:VCALENDAR",
        ))
        val d1 = cal.series.first { it.uid == "d1" }.master
        assertEquals(Duration.ofMinutes(90), Duration.between(d1.start.local, d1.end.local))
        assertEquals(TimeSpec.AllDay(LocalDate.of(2026, 12, 6)), cal.series.first { it.uid == "d2" }.master.end)
        assertTrue(cal.series.first { it.uid == "d3" }.master.start is TimeSpec.Floating)
    }

    @Test fun anOverrideWithoutItsSeriesStandsAlone() {
        val cal = IcsCodec.decode(ics(
            "BEGIN:VCALENDAR",
            "BEGIN:VEVENT", "UID:orphan", "RECURRENCE-ID:20261201T100000Z", "DTSTART:20261201T110000Z", "SUMMARY:Moved", "END:VEVENT",
            "END:VCALENDAR",
        ))
        val m = cal.series.single().master
        assertNull(m.recurrenceId)
        assertEquals("Moved", m.title)
    }

    @Test fun durations() {
        assertEquals(Duration.ofMinutes(-15), IcsCodec.parseDuration("-PT15M"))
        assertEquals(Duration.ofDays(7), IcsCodec.parseDuration("P1W"))
        assertEquals(Duration.ofHours(26), IcsCodec.parseDuration("P1DT2H"))
        assertEquals("-PT15M", IcsCodec.formatDuration(Duration.ofMinutes(-15)))
        assertEquals("P1W", IcsCodec.formatDuration(Duration.ofDays(7)))
        assertEquals("P1DT2H", IcsCodec.formatDuration(Duration.ofHours(26)))
    }

    @Test fun colours() {
        assertEquals(0xFF1E5BC6.toInt(), IcsCodec.parseColor("#1E5BC6"))
        assertEquals(0xFF1E5BC6.toInt(), IcsCodec.parseColor("#1E5BC6FF"))
        assertEquals(0xFFFF6347.toInt(), IcsCodec.parseColor("tomato"))
    }
}
