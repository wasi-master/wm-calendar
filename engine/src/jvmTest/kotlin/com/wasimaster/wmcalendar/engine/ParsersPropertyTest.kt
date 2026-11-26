package com.wasimaster.wmcalendar.engine

import com.wasimaster.wmsuite.calendar.RRuleCodec
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** The small readers of stored and pasted text: none may throw, whatever they are given. */
class ParsersPropertyTest {
    private val pieces = listOf(
        "https://", "http://", "calendar.google.com/calendar/ical/", "apidata.googleusercontent.com/caldav/v2/", "%", "%2", "%ZZ", "%2C",
        "/", "?", "&", "q=", "@", "geo:", "-", ".", ",", "23.81", "90.41", "-180", "91", "tel:", "+1", "646", "558 8656", "PIN:", "Meeting ID:",
        "zoom.us/j/", "81234567890", "meet.google.com/abc-defg-hij", " ", "\n", "days:", "week:", "8", "0", "-1", "x", "next:", "skip:", "hw",
        "webcal://", "日本", "😀", "\u0000", "[", "]", "{", ":", "#",
    )

    private fun text(r: Random) = buildString { repeat(r.nextInt(10)) { append(pieces[r.nextInt(pieces.size)]) } }

    @Test fun readersAreTotal() {
        val r = Random(4242)
        repeat(20_000) { n ->
            val t = text(r)
            try {
                CollectionKeys.ics(t)
                CollectionKeys.dav(t)
                CollectionKeys.device(listOf("com.google", "at.bitfire.icsdroid", "bitfire.at.davdroid", "x")[r.nextInt(4)], t, t, t, t)
                Meetings.find(listOf(t, text(r), text(r)))
                Travel.parse(t)
                HabitSchedule.decode(t)
                SkipRule.decode(t)
                Invites.domainOf(t)
                SenderPolicy.read(t)
            } catch (e: Exception) {
                throw AssertionError("case $n: \"$t\" threw $e", e)
            }
        }
    }

    @Test fun aGoogleLinkWithABrokenEscapeIsStillAKey() {
        assertEquals("google:a%zz", CollectionKeys.ics("https://calendar.google.com/calendar/ical/a%ZZ/public/basic.ics"))
        assertEquals("google:someone@gmail.com", CollectionKeys.ics("https://calendar.google.com/calendar/ical/someone%40gmail.com/public/basic.ics"))
    }

    @Test fun distancesAreNeverNotANumber() {
        val r = Random(5)
        repeat(20_000) {
            val a = Travel.Point(r.nextDouble() * 180 - 90, r.nextDouble() * 360 - 180)
            // Antipodes, where rounding can push the haversine just past 1.
            val b = if (r.nextBoolean()) Travel.Point(-a.lat, if (a.lon > 0) a.lon - 180 else a.lon + 180) else Travel.Point(r.nextDouble() * 180 - 90, r.nextDouble() * 360 - 180)
            val km = Travel.km(a, b)
            assertFalse("$a $b", km.isNaN())
            assertTrue(km in 0.0..20_016.0)
            assertTrue(Travel.duration(a, b, Travel.Mode.CAR).toMinutes() >= 0)
        }
    }

    @Test fun aDayOffRuleWithAGarbledRecordStillApplies() {
        val m = Item(
            id = 1, collectionId = 1, uid = "u", start = TimeSpec.Floating(LocalDateTime.of(2026, 1, 1, 9, 0)),
            rules = listOf(RRuleCodec.parse("FREQ=DAILY;COUNT=3")),
            extra = mapOf(SkipRule.KEY to "skip:h", SkipRule.SKIPPED to "2026-01-02T09:00,not a date"),
        )
        val (next, _) = Workdays.apply(m, emptyList(), { it.day == 3 }, LocalDateTime.of(2026, 2, 1, 0, 0))
        assertEquals(listOf(LocalDateTime.of(2026, 1, 3, 9, 0)), next.exdates.map { it.local })
    }
}
