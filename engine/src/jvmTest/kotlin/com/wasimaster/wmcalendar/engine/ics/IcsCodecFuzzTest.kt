package com.wasimaster.wmcalendar.engine.ics

import com.wasimaster.wmcalendar.engine.Alarm
import com.wasimaster.wmcalendar.engine.AlertLevel
import com.wasimaster.wmcalendar.engine.Attendee
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.ItemType
import com.wasimaster.wmcalendar.engine.Partstat
import com.wasimaster.wmcalendar.engine.Privacy
import com.wasimaster.wmcalendar.engine.Status
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmsuite.calendar.RRuleCodec
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.offsetAt
import kotlinx.datetime.toKotlinLocalDateTime
import kotlinx.datetime.toKotlinLocalTime
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Random
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * Random and mutated calendar files. Reading is total: whatever the bytes, [IcsCodec.decode]
 * and [Itip.read] return, and what they return writes out as a well-formed file that reads
 * back the same.
 */
class IcsCodecFuzzTest {
    private val now = Instant.parse("2026-11-25T08:00:00Z")

    private fun ics(vararg lines: String) = lines.joinToString("\r\n") + "\r\n"

    private val seeds = listOf(
        ics(
            "BEGIN:VCALENDAR", "PRODID:-//Google Inc//Google Calendar 70.9054//EN", "VERSION:2.0", "X-WR-CALNAME:Work", "X-WR-TIMEZONE:Asia/Dhaka",
            "X-APPLE-CALENDAR-COLOR:#FF8800",
            "BEGIN:VEVENT", "DTSTART:20261124T040000Z", "DTEND:20261124T050000Z", "UID:lone@google.com", "SUMMARY:Dentist\\, Dr. Rahman",
            "DESCRIPTION:Bring the X-ray\\nand the card\\; and \\\\ this", "LOCATION:Dhanmondi", "BEGIN:VALARM", "ACTION:DISPLAY",
            "DESCRIPTION:This is an event reminder", "TRIGGER:-P0DT0H30M0S", "END:VALARM", "END:VEVENT",
            "BEGIN:VEVENT", "DTSTART;TZID=Asia/Dhaka:20261123T093000", "DTEND;TZID=Asia/Dhaka:20261123T094500",
            "RRULE:FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,SU", "EXDATE;TZID=Asia/Dhaka:20261125T093000,20261126T093000", "UID:standup@google.com", "SUMMARY:Standup",
            "ATTENDEE;CUTYPE=INDIVIDUAL;ROLE=REQ-PARTICIPANT;PARTSTAT=ACCEPTED;CN=\"Wasi, M\";X-NUM-GUESTS=0:mailto:wasi@example.com",
            "ORGANIZER;CN=Boss:MAILTO:boss@example.com", "END:VEVENT",
            "BEGIN:VEVENT", "DTSTART;TZID=Asia/Dhaka:20261124T110000", "DTEND;TZID=Asia/Dhaka:20261124T111500",
            "RECURRENCE-ID;TZID=Asia/Dhaka:20261124T093000", "UID:standup@google.com", "SUMMARY:Standup (late)", "END:VEVENT", "END:VCALENDAR",
        ),
        ics(
            "BEGIN:VCALENDAR", "METHOD:REQUEST", "PRODID:Microsoft Exchange Server 2010", "VERSION:2.0",
            "BEGIN:VTIMEZONE", "TZID:Customized Time Zone", "BEGIN:STANDARD", "DTSTART:16010101T030000", "TZOFFSETFROM:+0200", "TZOFFSETTO:+0100",
            "RRULE:FREQ=YEARLY;INTERVAL=1;BYDAY=-1SU;BYMONTH=10", "END:STANDARD", "BEGIN:DAYLIGHT", "DTSTART:16010101T020000", "TZOFFSETFROM:+0100",
            "TZOFFSETTO:+0200", "RRULE:FREQ=YEARLY;INTERVAL=1;BYDAY=-1SU;BYMONTH=3", "END:DAYLIGHT", "END:VTIMEZONE",
            "BEGIN:VEVENT", "ORGANIZER;CN=Ana:mailto:ana@example.com",
            "ATTENDEE;ROLE=OPT-PARTICIPANT;PARTSTAT=NEEDS-ACTION;RSVP=TRUE;CN=me@example.org:mailto:me@example.org",
            "DESCRIPTION;LANGUAGE=en-US:Agenda\\n\\n1. Numbers\\n2. Plans", "UID:040000008200E00074C5B7101A82E008", "SUMMARY;LANGUAGE=en-US:Quarterly review",
            "DTSTART;TZID=Customized Time Zone:20261201T100000", "DTEND;TZID=Customized Time Zone:20261201T113000", "CLASS:PUBLIC", "PRIORITY:5",
            "DTSTAMP:20261120T090000Z", "TRANSP:OPAQUE", "STATUS:CONFIRMED", "SEQUENCE:2", "LOCATION;LANGUAGE=en-US:Room 4 – 日本",
            "X-MICROSOFT-CDO-BUSYSTATUS:TENTATIVE", "X-MICROSOFT-CDO-IMPORTANCE:1",
            "BEGIN:VALARM", "DESCRIPTION:REMINDER", "TRIGGER;RELATED=START:-PT15M", "ACTION:DISPLAY", "END:VALARM", "END:VEVENT", "END:VCALENDAR",
        ),
        ics(
            "BEGIN:VCALENDAR", "VERSION:2.0", "BEGIN:VTODO", "UID:task-1", "DTSTAMP:20261120T090000Z", "DUE;VALUE=DATE:20261130", "SUMMARY:File taxes",
            "PRIORITY:1", "PERCENT-COMPLETE:40", "STATUS:IN-PROCESS", "CATEGORIES:Home,Money\\, admin", "RELATED-TO:parent-task",
            "BEGIN:VALARM", "ACTION:EMAIL", "TRIGGER;VALUE=DATE-TIME:20261129T090000Z", "SUMMARY:Taxes", "ATTENDEE:mailto:me@example.org", "END:VALARM",
            "END:VTODO", "BEGIN:VTODO", "UID:task-2", "SUMMARY:No dates", "COMPLETED:20261101T100000Z", "STATUS:COMPLETED", "END:VTODO",
            "BEGIN:VJOURNAL", "UID:j", "SUMMARY:Diary", "END:VJOURNAL", "END:VCALENDAR",
        ),
        // A bare event, LF only, folded with a tab and through a multi-byte character, BOM in front.
        "﻿BEGIN:VEVENT\nUID:bare\nDTSTART;VALUE=DATE:20261224\nSUMMARY:Christ\n\tmas évé\n nement 🎄\n" +
            "URL;VALUE=URI:http://example.com/a?b=c;d\nATTENDEE;DELEGATED-FROM=\"mailto:x@y.com\";CN=\"A:B\":mailto:a@b.com\nRDATE;VALUE=PERIOD:20261226T100000Z/PT1H\nEND:VEVENT\n",
        ics(
            "BEGIN:VCALENDAR", "VERSION:2.0", "BEGIN:VEVENT", "UID:floating", "DTSTART:20260310T090000", "DURATION:P1DT2H", "RRULE:FREQ=MONTHLY;BYDAY=2TU;COUNT=10",
            "RDATE:20260401T090000,20260402T090000", "EXDATE;VALUE=DATE:20260414", "COLOR:turquoise", "X-WM-ICON:🎉", "X-WM-COLOR:#123456",
            "BEGIN:VALARM", "ACTION:AUDIO", "TRIGGER;RELATED=END:PT5M", "X-WM-LEVEL:ALARM", "END:VALARM",
            "BEGIN:VALARM", "ACTION:DISPLAY", "X-APPLE-DEFAULT-ALARM:TRUE", "TRIGGER;VALUE=DATE-TIME:19760401T005545Z", "END:VALARM", "END:VEVENT", "END:VCALENDAR",
        ),
    )

    private val junkLines = listOf(
        "BEGIN:VEVENT", "END:VEVENT", "BEGIN:VALARM", "END:VALARM", "BEGIN:VCALENDAR", "END:VCALENDAR", "BEGIN:VTIMEZONE", "END:VTIMEZONE", "BEGIN:", "END:",
        "DTSTART:", "DTSTART:2026", "DTSTART:99999999T999999Z", "DTSTART;VALUE=DATE:20260230", "DTSTART;TZID=Nowhere/Never:20260101T100000",
        "DTSTART;TZID=\"(UTC+05:30) Chennai\":20260101T100000", "DTSTART;TZID=GMT+99:20260101T100000", "DTEND;VALUE=DATE:20250101", "DTEND:20260101T100000Z",
        "DTSTART:20261231T235960Z", "DURATION:P", "DURATION:-PT15M", "DURATION:P99999999999999999999D", "DURATION:PT0S", "DURATION:P1W2D",
        "RRULE:", "RRULE:FREQ=SECONDLY;COUNT=-1", "RRULE:FREQ=DAILY;UNTIL=garbage", "RRULE:FREQ=YEARLY;BYDAY=0MO", "RRULE:FREQ=WEEKLY;INTERVAL=0",
        "EXDATE:,,,", "EXDATE;VALUE=DATE:2026,20260101", "RDATE;VALUE=PERIOD:20260101T000000Z/", "RECURRENCE-ID:20260101T100000Z",
        "RECURRENCE-ID;VALUE=DATE:20260101", "ATTENDEE:", "ATTENDEE;CN=\"unterminated:mailto:x@y", "ATTENDEE;CN=a\"b\":mailto:x@y",
        "ORGANIZER:MaIlTo:", "SUMMARY:\\", "SUMMARY:trailing\\", "DESCRIPTION:\\N\\n\\x\\\\\\;\\,", "CATEGORIES:,\\,,", "PRIORITY:-5",
        "PERCENT-COMPLETE:9999999999", "SEQUENCE:abc", "COLOR:#GGGGGG", "COLOR:#12345", "X-WM-COLOR:#-1234567", "X-APPLE-CALENDAR-COLOR:#zzzzzz",
        "X-WR-TIMEZONE:UTC-25", "TZOFFSETTO:+9999", "TZOFFSETFROM:-", "TRIGGER:", "TRIGGER:-P99999999999W", "TRIGGER;VALUE=DATE-TIME:garbage",
        "TRIGGER;RELATED=END:-P1D", "ACTION:", "X-WM-LEVEL:LOUD", ":", ";", ";;;:", "X-;=:", "x-lower;param=\"q\":v", "dtstart:20260101t100000z",
        "METHOD:REQUEST", "METHOD:CANCEL", "METHOD:REPLY", "METHOD:counter", "UID:", "UID:dup", "STATUS:", "TRANSP:transparent", "CLASS:private",
        "COMPLETED:2026", "CREATED:x", "LAST-MODIFIED:20260101T", "RELATED-TO;RELTYPE=SIBLING:s", "URL:\u0000\u0007",
        "BEGIN:STANDARD", "END:STANDARD", "BEGIN:DAYLIGHT", "END:DAYLIGHT", "TZID:Customized Time Zone",
    )

    private fun randomText(r: Random, max: Int): String {
        val n = r.nextInt(max + 1)
        val sb = StringBuilder()
        repeat(n) {
            when (r.nextInt(12)) {
                0 -> sb.append(";,\\:\"^'\n".random(r))
                1 -> sb.append((r.nextInt(32)).toChar())
                2 -> sb.appendCodePoint(0x80 + r.nextInt(0x700))
                3 -> sb.appendCodePoint(0x800 + r.nextInt(0xD000))
                4 -> sb.appendCodePoint(0x1F300 + r.nextInt(0x300))
                5 -> sb.append(if (r.nextBoolean()) '\uD800' else '\uDC00') // A lone surrogate.
                6 -> sb.append("\r\n ")
                else -> sb.append(('a' + r.nextInt(26)))
            }
        }
        return sb.toString()
    }

    private fun String.random(r: Random) = this[r.nextInt(length)]

    private fun mutate(doc: String, r: Random): String {
        val lines = doc.split(Regex("\r\n|\n|\r")).toMutableList()
        repeat(1 + r.nextInt(6)) {
            if (lines.isEmpty()) lines += ""
            val i = r.nextInt(lines.size)
            when (r.nextInt(12)) {
                0 -> lines.removeAt(i)
                1 -> lines.add(i, lines[i])
                2 -> lines[i] = lines[i].take(r.nextInt(lines[i].length + 1))
                3 -> lines.add(i, junkLines[r.nextInt(junkLines.size)])
                4 -> {
                    val j = r.nextInt(lines.size)
                    val t = lines[i]; lines[i] = lines[j]; lines[j] = t
                }
                5 -> {
                    val at = r.nextInt(lines[i].length + 1)
                    lines[i] = lines[i].substring(0, at) + randomText(r, 6) + lines[i].substring(at)
                }
                6 -> {
                    // A fold at a random place.
                    val at = r.nextInt(lines[i].length + 1)
                    lines[i] = lines[i].substring(0, at) + (if (r.nextBoolean()) "\r\n " else "\n\t") + lines[i].substring(at)
                }
                7 -> lines[i] = if (r.nextBoolean()) lines[i].lowercase() else lines[i].uppercase()
                8 -> lines.add(i, randomText(r, 40))
                9 -> {
                    // A value replaced by junk.
                    val c = lines[i].indexOf(':')
                    if (c >= 0) lines[i] = lines[i].substring(0, c + 1) + randomText(r, 20)
                }
                10 -> lines.subList(i, lines.size).clear()
                else -> {
                    // Random bytes, read as Latin-1 or UTF-8.
                    val b = ByteArray(1 + r.nextInt(8)).also(r::nextBytes)
                    lines[i] = lines[i] + String(b, if (r.nextBoolean()) Charsets.ISO_8859_1 else Charsets.UTF_8)
                }
            }
        }
        val eol = listOf("\r\n", "\n", "\r")[if (r.nextInt(4) == 0) 1 + r.nextInt(2) else 0]
        return lines.joinToString(eol)
    }

    /** Every physical line at most 75 octets, ended by CRLF, with no bare CR or LF. */
    private fun assertWellFormed(text: String, context: String) {
        assertTrue("no CRLF at the end: $context", text.isEmpty() || text.endsWith("\r\n"))
        val body = text.removeSuffix("\r\n")
        for (line in body.split("\r\n")) {
            if ('\r' in line || '\n' in line) fail("bare line break in output: $context\n$text")
            val octets = line.toByteArray(Charsets.UTF_8).size
            if (octets > 75) fail("line of $octets octets: $line\n$context")
        }
    }

    private fun check(doc: String, label: String) {
        val t0 = System.nanoTime()
        val ctx = "$label\n--- input ---\n$doc"
        val cal = try {
            IcsCodec.decode(doc, TimeZone.of("Europe/Berlin"))
        } catch (e: Throwable) {
            throw AssertionError("decode threw: $ctx", e)
        }
        try {
            Itip.read(doc)?.let { m -> Itip.outcome(m, cal.series.firstOrNull()) }
        } catch (e: Throwable) {
            throw AssertionError("Itip threw: $ctx", e)
        }
        val once = try {
            IcsCodec.encode(cal.series, cal.name, cal.color, now, cal.method)
        } catch (e: Throwable) {
            throw AssertionError("encode threw: $ctx", e)
        }
        assertWellFormed(once, ctx)
        val back = IcsCodec.decode(once, TimeZone.of("Europe/Berlin"))
        assertEquals("series count after a round trip: $ctx\n--- written ---\n$once", cal.series.size, back.series.size)
        val twice = IcsCodec.encode(back.series, back.name, back.color, now, back.method)
        if (once != twice) assertEquals("not stable: $ctx", once, twice)
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue("slow ($ms ms): $ctx", ms < 3000)
    }

    @Test fun seedsAreStable() {
        seeds.forEachIndexed { i, s -> check(s, "seed $i") }
    }

    @Test fun mutatedFilesNeverBreakTheReader() {
        val r = Random(0x1C5)
        val t0 = System.nanoTime()
        for (n in 0 until 4000) {
            val seed = seeds[r.nextInt(seeds.size)]
            var doc = mutate(seed, r)
            if (r.nextInt(5) == 0) doc = mutate(doc, r)
            check(doc, "iteration $n")
        }
        assertTrue((System.nanoTime() - t0) / 1_000_000_000 < 60)
    }

    @Test fun pureNoiseNeverBreaksTheReader() {
        val r = Random(42)
        repeat(1500) { n ->
            val sb = StringBuilder()
            repeat(r.nextInt(30)) {
                sb.append(if (r.nextInt(3) == 0) junkLines[r.nextInt(junkLines.size)] else randomText(r, 30)).append(listOf("\r\n", "\n", "\r")[r.nextInt(3)])
            }
            check(sb.toString(), "noise $n")
        }
    }

    // ---- items made at random, written and read back ----

    private val zones = listOf("UTC", "Europe/Berlin", "America/New_York", "Asia/Dhaka", "Australia/Lord_Howe", "Asia/Kathmandu", "America/St_Johns", "Pacific/Chatham", "Etc/GMT+5")
    private val rules = listOf("FREQ=DAILY;COUNT=5", "FREQ=WEEKLY;BYDAY=MO,WE,FR", "FREQ=MONTHLY;BYDAY=-1FR;UNTIL=20271231T235959Z", "FREQ=YEARLY;INTERVAL=2", "FREQ=WEEKLY;WKST=SU;BYDAY=TU,TH;COUNT=10")

    /** Text a person could type: no lone surrogates, edges trimmed as the reader trims titles. */
    private fun personText(r: Random, max: Int): String {
        val sb = StringBuilder()
        repeat(r.nextInt(max + 1)) {
            when (r.nextInt(10)) {
                0 -> sb.append(";,\\:\"^'\n\t".random(r))
                1 -> sb.appendCodePoint(0xE0 + r.nextInt(0x500))
                2 -> sb.appendCodePoint(0x4E00 + r.nextInt(0x1000))
                3 -> sb.appendCodePoint(0x1F300 + r.nextInt(0x300))
                4 -> sb.append(' ')
                else -> sb.append(('a' + r.nextInt(26)))
            }
        }
        return sb.toString()
    }

    private fun time(r: Random, kind: Int, zone: TimeZone): TimeSpec {
        val local = LocalDateTime.of(2020 + r.nextInt(10), 1 + r.nextInt(12), 1 + r.nextInt(28), r.nextInt(24), r.nextInt(4) * 15)
        return when (kind) {
            0 -> TimeSpec.AllDay(local.toLocalDate())
            1 -> TimeSpec.Floating(local)
            else -> TimeSpec.Zoned(local, zone)
        }
    }

    private fun randomItem(r: Random, n: Int): Item {
        val kind = r.nextInt(3)
        val zone = TimeZone.of(zones[r.nextInt(zones.size)])
        val start = time(r, kind, zone)
        val end = if (start.isAllDay) start.plus(Duration.ofDays(1L + r.nextInt(3))) else start.plus(Duration.ofMinutes(15L * r.nextInt(40)))
        val task = r.nextInt(6) == 0
        val recurring = r.nextBoolean()
        return Item(
            collectionId = 0, uid = "u$n-" + personText(r, 5).filter { it.isLetterOrDigit() } + "@x", type = if (task) ItemType.TASK else ItemType.EVENT,
            title = personText(r, 90).trim(), description = personText(r, 200), location = personText(r, 40),
            url = if (r.nextBoolean()) "https://example.com/" + personText(r, 10).filter { it.isLetterOrDigit() } else "",
            color = if (r.nextBoolean()) (0xFF000000.toInt() or r.nextInt(0x1000000)) else null,
            start = start, end = end, due = if (task) end else null,
            rules = if (recurring) listOf(RRuleCodec.parse(rules[r.nextInt(rules.size)])) else emptyList(),
            exdates = if (recurring && r.nextBoolean()) listOf(start.plus(Duration.ofDays(7)), start.plus(Duration.ofDays(14))) else emptyList(),
            rdates = if (recurring && r.nextBoolean()) listOf(start.plus(Duration.ofDays(3))) else emptyList(),
            status = Status.entries[r.nextInt(Status.entries.size)].let { if (!task && it in setOf(Status.NEEDS_ACTION, Status.IN_PROCESS, Status.COMPLETED)) Status.NONE else it },
            busy = task || r.nextBoolean(), privacy = Privacy.entries[r.nextInt(3)],
            alarms = List(r.nextInt(3)) { i ->
                when (r.nextInt(3)) {
                    0 -> Alarm(minutesBefore = r.nextInt(20000) - 1000, level = if (r.nextBoolean()) AlertLevel.entries[r.nextInt(4)] else null)
                    1 -> Alarm(minutesBefore = r.nextInt(600), fromEnd = true)
                    else -> Alarm(minutesBefore = 0, at = Instant.parse("2026-01-01T00:00:00Z").plusSeconds(60L * r.nextInt(1_000_000)))
                }
            }.distinct(),
            attendees = List(r.nextInt(4)) { i -> Attendee("p$i@example.com", personText(r, 20).trim(), Partstat.entries[r.nextInt(Partstat.entries.size)], r.nextBoolean()) },
            organizer = if (r.nextBoolean()) "boss@example.com" else null,
            categories = List(r.nextInt(4)) { personText(r, 12).trim() }.filter { it.isNotEmpty() }.distinct(),
            icon = if (r.nextBoolean()) "🎉" else null,
            priority = r.nextInt(10), percent = if (task) r.nextInt(101) else 0, sequence = r.nextInt(5),
            parentUid = if (r.nextInt(4) == 0) "parent-$n" else null,
        )
    }

    @Test fun generatedItemsSurviveARoundTrip() {
        val r = Random(7)
        repeat(2500) { n ->
            val item = randomItem(r, n)
            // A changed occurrence, its id sometimes written in UTC rather than the series' zone.
            val overrides = if (item.isRecurring && r.nextBoolean()) {
                val rid = item.start.plus(Duration.ofDays(7)).let { if (it is TimeSpec.Zoned && r.nextBoolean()) TimeSpec.Zoned(it.local.atZone(it.zone).withZoneSameInstant(TimeZone.UTC).toLocalDateTime(), TimeZone.UTC) else it }
                listOf(item.copy(recurrenceId = rid, rules = emptyList(), rdates = emptyList(), exdates = emptyList(), title = personText(r, 20).trim(), start = item.start.plus(Duration.ofDays(8)), end = item.end.plus(Duration.ofDays(8))))
            } else emptyList()
            val once = IcsCodec.encode(listOf(IcsSeries(item, overrides)), now = now)
            assertWellFormed(once, "item $n")
            val series = IcsCodec.decode(once, TimeZone.UTC).series.single()
            val back = series.master
            val msg = "item $n\n$once"
            assertEquals(msg, overrides.map { it.title to it.recurrenceId!!.instant(TimeZone.UTC) }, series.overrides.map { it.title to it.recurrenceId!!.instant(TimeZone.UTC) })
            assertEquals(msg, item.title, back.title)
            assertEquals(msg, item.description.replace("\r", ""), back.description)
            assertEquals(msg, item.location, back.location)
            assertEquals(msg, item.url, back.url)
            assertEquals(msg, item.categories, back.categories)
            assertEquals(msg, item.attendees.map { it.email to it.name }, back.attendees.map { it.email to it.name })
            assertEquals(msg, item.attendees.map { it.partstat to it.optional }, back.attendees.map { it.partstat to it.optional })
            assertEquals(msg, item.start.local, back.start.local)
            assertEquals(msg, item.start.instant(TimeZone.UTC), back.start.instant(TimeZone.UTC))
            if (!item.isTask) assertEquals(msg, item.end.instant(TimeZone.UTC), back.end.instant(TimeZone.UTC))
            assertEquals(msg, item.rules, back.rules)
            assertEquals(msg, item.exdates.map { it.instant(TimeZone.UTC) }, back.exdates.map { it.instant(TimeZone.UTC) })
            assertEquals(msg, item.rdates.map { it.instant(TimeZone.UTC) }, back.rdates.map { it.instant(TimeZone.UTC) })
            assertEquals(msg, item.alarms.map { it.copy(id = 0) }, back.alarms)
            assertEquals(msg, item.color, back.color)
            assertEquals(msg, listOf(item.status, item.busy, item.privacy, item.priority, item.percent, item.sequence, item.parentUid, item.organizer, item.icon),
                listOf(back.status, back.busy, back.privacy, back.priority, back.percent, back.sequence, back.parentUid, back.organizer, back.icon))
            val twice = IcsCodec.encode(listOf(series), now = now)
            assertEquals(msg, once, twice)
        }
    }

    @Test fun textWithEveryEscapeSurvives() {
        val nasty = listOf("\\", "\\n", "a\\", ";", ",", "\\,", "\\;", "line\nbreak", "tab\there", "\"quoted\"", "colon: here", "^caret^n", "emoji 😀 at the fold".repeat(10))
        for (s in nasty) {
            val i = Item(collectionId = 0, uid = "x", title = s, description = s, location = s, categories = listOf(s), start = TimeSpec.AllDay(LocalDate.of(2026, 1, 1)),
                attendees = listOf(Attendee("a@b.c", s)))
            val back = IcsCodec.decode(IcsCodec.encode(listOf(IcsSeries(i)), now = now)).series.single().master
            assertEquals(s, back.title)
            assertEquals(s, back.description)
            assertEquals(s, back.location)
            assertEquals(listOf(s), back.categories)
            assertEquals(s, back.attendees.single().name)
        }
    }

    @Test fun hugeAndDeepFilesFinish() {
        val sb = StringBuilder("BEGIN:VCALENDAR\r\n")
        repeat(20_000) { sb.append("BEGIN:VEVENT\r\nUID:e$it\r\nDTSTART;TZID=Customized Time Zone:20260101T100000\r\nSUMMARY:Event $it\r\nEND:VEVENT\r\n") }
        sb.append(seeds[1].substringAfter("PRODID").substringAfter("\r\n").substringBefore("BEGIN:VEVENT"))
        sb.append("END:VCALENDAR\r\n")
        var t0 = System.nanoTime()
        assertEquals(20_000, IcsCodec.decode(sb.toString()).series.size)
        assertTrue("20k events took ${(System.nanoTime() - t0) / 1_000_000} ms", (System.nanoTime() - t0) / 1_000_000 < 10_000)

        t0 = System.nanoTime()
        val deep = "BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nUID:d\r\nDTSTART:20260101T100000Z\r\n" + "BEGIN:X-A\r\n".repeat(20_000) + "END:VCALENDAR\r\n" + "END:X-B\r\n".repeat(20_000)
        IcsCodec.decode(deep)
        val noise = "END:X-NOPE\r\n".repeat(20_000)
        IcsCodec.decode("BEGIN:VCALENDAR\r\n" + "BEGIN:X-A\r\n".repeat(20_000) + noise)
        assertTrue((System.nanoTime() - t0) / 1_000_000 < 10_000)
    }

    // ---- VTIMEZONE definitions against the zone's own rules ----

    private val dayCodes = mapOf("MO" to DayOfWeek.MONDAY, "TU" to DayOfWeek.TUESDAY, "WE" to DayOfWeek.WEDNESDAY, "TH" to DayOfWeek.THURSDAY, "FR" to DayOfWeek.FRIDAY, "SA" to DayOfWeek.SATURDAY, "SU" to DayOfWeek.SUNDAY)

    /** The day a yearly VTIMEZONE rule of the forms [IcsZones.definition] writes picks in [year]. */
    private fun ruleDay(rule: String, year: Int): LocalDate? {
        val parts = rule.split(';').associate { it.substringBefore('=') to it.substringAfter('=') }
        parts["BYYEARDAY"]?.let { yd ->
            val len = LocalDate.of(year, 1, 1).lengthOfYear()
            val wanted = yd.split(',').map { it.toInt() }.map { if (it < 0) len + 1 + it else it }
            val dow = dayCodes.getValue(parts.getValue("BYDAY"))
            return wanted.map { LocalDate.ofYearDay(year, it) }.singleOrNull { it.dayOfWeek == dow }
        }
        val month = parts.getValue("BYMONTH").toInt()
        val first = LocalDate.of(year, month, 1)
        val days = (0 until first.lengthOfMonth()).map { first.plusDays(it.toLong()) }
        val monthDays = parts["BYMONTHDAY"]?.split(',')?.map { it.toInt() }?.map { if (it < 0) first.lengthOfMonth() + 1 + it else it }
        val byDay = parts["BYDAY"] ?: return days.firstOrNull { monthDays!!.contains(it.day) }
        val m = Regex("""([+-]?\d)?([A-Z]{2})""").matchEntire(byDay)!!
        val dow = dayCodes.getValue(m.groupValues[2])
        val ord = m.groupValues[1].toIntOrNull() ?: 0
        val cands = days.filter { it.dayOfWeek == dow && (monthDays == null || it.day in monthDays) }
        return when {
            ord > 0 -> cands.getOrNull(ord - 1)
            ord < 0 -> cands.getOrNull(cands.size + ord)
            else -> cands.singleOrNull()
        }
    }

    @Test fun everyZoneDefinitionMatchesItsRules() {
        val bad = ArrayList<String>()
        for (id in java.time.ZoneId.getAvailableZoneIds().sorted()) {
            val zone = TimeZone.of(id)
            val def = IcsZones.definition(zone)
            val obs = def.children
            assertTrue(id, obs.isNotEmpty())
            for (o in obs) assertTrue(id, IcsZones.parseOffset(o.value("TZOFFSETTO")!!) != null)
            // The zone's own yearly rules, from java.time, to hold the definition against.
            fun seconds(v: String?) = v?.let { IcsZones.parseOffset(it) }?.offsetAt(Instant.EPOCH)?.totalSeconds
            val rules = java.time.ZoneId.of(id).rules
            val yearly = rules.transitionRules
            if (yearly.isEmpty()) continue
            // A zone whose changes through the years tested are listed one by one (Gaza, Hebron)
            // is held to that list: every change must be one of its observance's dates.
            val listed = rules.transitions.filter { it.dateTimeBefore.year in 2026..2034 }
            if (listed.isNotEmpty() && rules.transitions.last().dateTimeBefore.year >= 2034) {
                for (tr in listed) {
                    val wall = tr.dateTimeBefore.toKotlinLocalDateTime()
                    val text = IcsTime.formatLocal(wall)
                    val found = obs.any { o ->
                        seconds(o.value("TZOFFSETFROM")) == tr.offsetBefore.totalSeconds && seconds(o.value("TZOFFSETTO")) == tr.offsetAfter.totalSeconds &&
                            (o.value("DTSTART") == text || o.props.any { it.name == "RDATE" && it.value == text })
                    }
                    if (!found) bad += "$id: no observance lists the change at $wall"
                }
                continue
            }
            for (r in yearly) {
                // The observance of this rule: the one between the same two offsets.
                val o = obs.firstOrNull { seconds(it.value("TZOFFSETFROM")) == r.offsetBefore.totalSeconds && seconds(it.value("TZOFFSETTO")) == r.offsetAfter.totalSeconds }
                if (o == null) {
                    bad += "$id: no observance from ${r.offsetBefore} to ${r.offsetAfter}"
                    continue
                }
                val rrule = o.value("RRULE") ?: run {
                    bad += "$id: the observance from ${r.offsetBefore} to ${r.offsetAfter} has no RRULE"
                    null
                } ?: continue
                val startTime = java.time.LocalTime.parse(o.value("DTSTART")!!.substringAfter('T'), java.time.format.DateTimeFormatter.ofPattern("HHmmss")).toKotlinLocalTime()
                for (year in 2026..2036) {
                    val want = r.createTransition(year).dateTimeBefore.toKotlinLocalDateTime()
                    val got = ruleDay(rrule, year)?.atTime(startTime)
                    if (got != want) {
                        bad += "$id $year: rule $rrule at $startTime gives $got, zone changes at $want"
                        break
                    }
                }
            }
        }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun aDefinitionReadBackUnderAnotherNameKeepsTheTimes() {
        val bad = ArrayList<String>()
        for (id in listOf("Europe/Berlin", "America/New_York", "Australia/Sydney", "America/Santiago", "Asia/Tehran", "Pacific/Auckland", "Asia/Kolkata", "Africa/Cairo", "America/Havana")) {
            val zone = TimeZone.of(id)
            val def = IcsZones.definition(zone).lines().joinToString("\r\n").replace("TZID:$id", "TZID:My Zone")
            val doc = "BEGIN:VCALENDAR\r\n$def\r\nBEGIN:VEVENT\r\nUID:a\r\nDTSTART;TZID=My Zone:20260115T100000\r\nEND:VEVENT\r\n" +
                "BEGIN:VEVENT\r\nUID:b\r\nDTSTART;TZID=My Zone:20260715T100000\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n"
            for (s in IcsCodec.decode(doc).series) {
                val local = s.master.start.local
                val want = local.atZone(zone).toInstant()
                if (s.master.start.instant(TimeZone.UTC) != want) bad += "$id $local read as ${s.master.start}"
            }
        }
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }
}
