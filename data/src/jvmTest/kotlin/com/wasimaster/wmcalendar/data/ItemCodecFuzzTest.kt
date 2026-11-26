package com.wasimaster.wmcalendar.data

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
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import java.util.Random
import kotlin.time.Instant

/** [ItemCodec] round trips any item, and fails on garbage only in the documented way. */
class ItemCodecFuzzTest {
    private val zones = listOf("UTC", "Asia/Dhaka", "America/New_York", "Pacific/Kiritimati", "Asia/Kathmandu", "Australia/Lord_Howe")
        .map { zoneOf(it) } + listOf(TimeZone.UTC, fixedOffsetZone(5 * 3600 + 30 * 60), fixedOffsetZone(-11 * 3600))

    private val pieces = listOf(
        "", " ", "a", "Dentist", "\n", "\r\n", "\t", "\"", "\\", "\\\"", "{", "}", "[", "]", ",", ":", "|", "@", "D:", "F:", "Z:", "null",
        "é", "日本語", "😀", "\u0000", " ", "﻿", "'; DROP TABLE item; --", "%", "_", "*", "Z:2024-01-01T00:00@UTC",
    )

    private fun Random.text(max: Int = 6): String = buildString { repeat(nextInt(max + 1)) { append(pieces[nextInt(pieces.size)]) } }

    private fun Random.dateTime(): LocalDateTime =
        LocalDateTime.of(1900 + nextInt(300), 1 + nextInt(12), 1 + nextInt(28), nextInt(24), nextInt(60), if (nextInt(4) == 0) nextInt(60) else 0)

    private fun Random.spec(): TimeSpec = when (nextInt(3)) {
        0 -> TimeSpec.AllDay(LocalDate.of(1900 + nextInt(300), 1 + nextInt(12), 1 + nextInt(28)))
        1 -> TimeSpec.Floating(dateTime())
        else -> TimeSpec.Zoned(dateTime(), zones[nextInt(zones.size)])
    }

    private fun Random.instant(): Instant? = if (nextBoolean()) null else Instant.ofEpochMilli(nextLong() % 10_000_000_000_000L)

    private fun <T> Random.listOf(n: Int, f: () -> T): List<T> = List(nextInt(n + 1)) { f() }

    private val rules = listOf("FREQ=DAILY", "FREQ=WEEKLY;BYDAY=MO,WE", "FREQ=MONTHLY;BYMONTHDAY=-1;COUNT=5", "FREQ=YEARLY;UNTIL=20300101T000000Z", "FREQ=DAILY;INTERVAL=3;UNTIL=20270101")

    private fun Random.item(): Item = Item(
        id = nextLong(),
        collectionId = nextLong(),
        uid = text(),
        type = ItemType.entries[nextInt(ItemType.entries.size)],
        title = text(),
        description = text(),
        location = text(),
        url = text(),
        color = if (nextBoolean()) null else nextInt(),
        start = spec(),
        end = spec(),
        rules = listOf(2) { RRuleCodec.parse(rules[nextInt(rules.size)]) },
        rdates = listOf(3) { spec() },
        exdates = listOf(3) { spec() },
        recurrenceId = if (nextBoolean()) null else spec(),
        masterId = if (nextBoolean()) null else nextLong(),
        status = Status.entries[nextInt(Status.entries.size)],
        busy = nextBoolean(),
        privacy = Privacy.entries[nextInt(Privacy.entries.size)],
        alarms = listOf(3) {
            Alarm(nextInt(), nextBoolean(), instant(), if (nextBoolean()) null else AlertLevel.entries[nextInt(AlertLevel.entries.size)])
        },
        attendees = listOf(3) { Attendee(text(), text(), Partstat.entries[nextInt(Partstat.entries.size)], nextBoolean(), nextBoolean(), nextBoolean()) },
        organizer = if (nextBoolean()) null else text(),
        categories = listOf(3) { text() },
        icon = if (nextBoolean()) null else text(),
        due = if (nextBoolean()) null else spec(),
        completedAt = instant(),
        priority = nextInt(),
        percent = nextInt(),
        parentUid = if (nextBoolean()) null else text(),
        sequence = nextInt(),
        extra = listOf(4) { text() to text() }.toMap(),
        created = instant(),
        modified = instant(),
    )

    @Test fun randomItemsRoundTrip() {
        val r = Random(20261125)
        repeat(3000) {
            val item = r.item()
            val back = ItemCodec.decode(ItemCodec.encode(item))
            assertEquals(item, back)
            // Twice through is the same text: the journal compares what it wrote.
            assertEquals(ItemCodec.encode(item), ItemCodec.encode(back))
        }
    }

    @Test fun timeSpecsRoundTrip() {
        val r = Random(5)
        repeat(5000) {
            val t = r.spec()
            assertEquals(t, ItemCodec.spec(ItemCodec.spec(t)))
        }
    }

    /** Text that is not an item fails with [IllegalArgumentException], never anything else. */
    @Test fun garbageFailsOnlyWithIllegalArgument() {
        val r = Random(99)
        val good = ItemCodec.encode(r.item())
        val samples = ArrayList<String>()
        samples += listOf(
            "", " ", "null", "[]", "{}", "1", "\"x\"", "{\"start\":1}", "{\"start\":\"D:2024-01-01\"}",
            "{\"start\":\"X:1\",\"end\":\"D:2024-01-01\"}", "{\"start\":\"Z:2024-01-01T00:00\",\"end\":\"D:2024-01-01\"}",
            "{\"start\":\"Z:2024-01-01T00:00@Mars/Base\",\"end\":\"D:2024-01-01\"}",
            "{\"start\":\"D:2024-01-01\",\"end\":\"D:2024-01-01\",\"alarms\":[1]}",
            "{\"start\":\"D:2024-01-01\",\"end\":\"D:2024-01-01\",\"rdates\":[{}]}",
            "{\"start\":\"D:2024-01-01\",\"end\":\"D:2024-01-01\",\"exdates\":[\"D:x\"]}",
            "{\"start\":\"D:2024-01-01\",\"end\":\"D:2024-01-01\",\"attendees\":[\"a\"]}",
            "{\"start\":\"D:2024-01-01\",\"end\":\"D:2024-01-01\",\"completedAt\":99999999999999999}",
            "{\"start\":\"D:2024-01-01\",\"end\":\"D:2024-01-01\",\"created\":-9223372036854775808}",
        )
        // Mutations of a real item's text: cut short, a character changed, a character dropped.
        repeat(3000) {
            val i = r.nextInt(good.length)
            samples += when (r.nextInt(3)) {
                0 -> good.substring(0, i)
                1 -> good.substring(0, i) + "\"{}[],:0aZD@-T\\".random(r) + good.substring(i + 1)
                else -> good.removeRange(i, i + 1)
            }
        }
        for (s in samples) {
            try {
                ItemCodec.decode(s)
            } catch (_: IllegalArgumentException) {
            } catch (t: Throwable) {
                fail("decode(${s.take(200)}) threw $t")
            }
        }
    }

    private fun String.random(r: Random) = this[r.nextInt(length)]
}
