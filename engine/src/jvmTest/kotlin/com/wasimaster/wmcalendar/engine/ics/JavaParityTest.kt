package com.wasimaster.wmcalendar.engine.ics

import com.wasimaster.wmcalendar.engine.Uris
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toJavaLocalDate
import kotlinx.datetime.toJavaLocalDateTime
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Random

/**
 * The common-code stand-ins for what the JVM gave the codec (SHA-1, date formatters, a zone's
 * transitions, URI and URL decoding), held against the JVM classes they replace.
 */
class JavaParityTest {
    @Test fun sha1IsJavaSecuritysSha1() {
        val r = Random(160)
        val sizes = (0..130).toList() + listOf(511, 512, 1000, 4096, 10_000)
        for (n in sizes) {
            val bytes = ByteArray(n).also(r::nextBytes)
            assertArrayEquals("$n bytes", java.security.MessageDigest.getInstance("SHA-1").digest(bytes), Sha1.digest(bytes))
        }
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", Sha1.digest("abc".encodeToByteArray()).joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') })
    }

    @Test fun zoneChangesAreJavaTimesTransitions() {
        val ids = listOf(
            "Europe/Berlin", "America/New_York", "Australia/Lord_Howe", "America/Santiago", "Africa/Cairo", "Africa/Casablanca",
            "Asia/Gaza", "America/Nuuk", "Pacific/Apia", "Asia/Tehran", "Europe/Dublin", "Pacific/Chatham", "America/St_Johns", "Asia/Kolkata",
        )
        val from = java.time.Instant.parse("2005-01-01T00:00:00Z").epochSecond
        val to = java.time.Instant.parse("2040-01-01T00:00:00Z").epochSecond
        for (id in ids) {
            val rules = java.time.ZoneId.of(id).rules
            val want = ArrayList<Triple<Long, Int, Int>>()
            var t = rules.nextTransition(java.time.Instant.ofEpochSecond(from))
            while (t != null && t.instant.epochSecond <= to) {
                want += Triple(t.instant.epochSecond, t.offsetBefore.totalSeconds, t.offsetAfter.totalSeconds)
                t = rules.nextTransition(t.instant)
            }
            val got = ZoneProbe.changes(TimeZone.of(id), from, to).map { Triple(it.at, it.before, it.after) }
            assertEquals(id, want, got)
            // The latest change before a moment, as previousTransition gives it.
            val now = java.time.Instant.parse("2026-11-27T00:00:00Z")
            val prev = rules.previousTransition(now)
            val mine = ZoneProbe.previous(TimeZone.of(id), now.epochSecond)
            assertEquals(id, prev?.let { Triple(it.instant.epochSecond, it.offsetBefore.totalSeconds, it.offsetAfter.totalSeconds) }, mine?.let { Triple(it.at, it.before, it.after) })
            if (prev != null) assertEquals(id, prev.dateTimeBefore, mine!!.wallBefore.toJavaLocalDateTime())
        }
    }

    @Test fun datesReadAndWriteAsJavaTimesFormattersDid() {
        val local = java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
        val short = java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmm")
        val basic = java.time.format.DateTimeFormatter.BASIC_ISO_DATE
        val r = Random(8601)
        val digits = "0123456789"
        fun d(n: Int) = buildString { repeat(n) { append(digits[r.nextInt(10)]) } }
        fun near(n: Int, max: Int) = (r.nextInt(max + 3)).toString().padStart(n, '0').takeLast(n)
        val cases = ArrayList<String>()
        repeat(20_000) {
            // Mostly near real values, so the day, hour and minute limits are where the cases are.
            val date = (if (r.nextInt(5) == 0) d(4) else (1990 + r.nextInt(60)).toString()) + near(2, 12) + near(2, 31)
            cases += date + "T" + near(2, 24) + near(2, 59) + near(2, 59)
            cases += date + "T" + near(2, 24) + near(2, 59)
            cases += date
        }
        cases += listOf("00000101T000000", "20260231T100000", "20240229T240000", "20260101T240100", "20261231T240000", "2026010aT100000", "+0260101T100000", "20260101t100000", "20260101")
        for (s in cases) {
            when (s.length) {
                15 -> assertEquals(s, runCatching { java.time.LocalDateTime.parse(s, local) }.getOrNull(), IcsTime.parseLocal(s)?.toJavaLocalDateTime())
                13 -> assertEquals(s, runCatching { java.time.LocalDateTime.parse(s, short) }.getOrNull(), IcsTime.parseLocal(s, seconds = false)?.toJavaLocalDateTime())
                8 -> assertEquals(s, runCatching { java.time.LocalDate.parse(s, basic) }.getOrNull(), IcsTime.parseDate(s)?.toJavaLocalDate())
            }
        }
        repeat(5000) {
            val t = java.time.LocalDateTime.of(1 + r.nextInt(9999), 1 + r.nextInt(12), 1 + r.nextInt(28), r.nextInt(24), r.nextInt(60), r.nextInt(60))
            val k = kotlinx.datetime.LocalDateTime(t.year, t.monthValue, t.dayOfMonth, t.hour, t.minute, t.second)
            assertEquals(local.format(t), IcsTime.formatLocal(k))
            assertEquals(basic.format(t), IcsTime.formatDate(k.date))
        }
    }

    @Test fun addressesSplitAsJavaNetUriSplitThem() {
        val pieces = listOf(
            "https://", "http://", "webcal://", "mailto:", "Cloud.Example.com", "www.example.org", "my_host.local", "10.0.0.1", "999.1.1.1", "[::1]",
            "user:pw@", "@", ":443", ":8443", ":", ":99999999999", "/remote.php/dav/", "/a b", "%20", "%2", "%ZZ", "?", "q=1&r=2", "#", "#frag", "[", "]",
            "{", "|", "\\", "^", "日本", " ", "\u0007", "-", ".", "..", "a-", "-a", "1abc", "abc1", "x.1y", "/", "//",
        )
        val r = Random(2396)
        repeat(30_000) { n ->
            val s = buildString { repeat(1 + r.nextInt(6)) { append(pieces[r.nextInt(pieces.size)]) } }
            val want = runCatching { java.net.URI(s) }.getOrNull()
            val got = Uris.parse(s)
            assertEquals("case $n: \"$s\"", want == null, got == null)
            if (want != null && got != null) {
                assertEquals("case $n: \"$s\" host", want.host, got.host)
                assertEquals("case $n: \"$s\" port", want.port, got.port)
                assertEquals("case $n: \"$s\" path", want.rawPath, got.rawPath)
                assertEquals("case $n: \"$s\" query", want.rawQuery, got.rawQuery)
            }
        }
    }

    @Test fun escapesDecodeAsUrlDecoderDecodesThem() {
        val pieces = listOf("a", "+", "%20", "%2", "%", "%ZZ", "%40", "%e6%97%a5", "%E6%97", "%C3%A9", "%FF", "日", " ", "%-1", "%+1")
        val r = Random(3986)
        repeat(20_000) { n ->
            val s = buildString { repeat(r.nextInt(6)) { append(pieces[r.nextInt(pieces.size)]) } }
            // "%+1" is read by Integer.parseInt as 1; neither form occurs in a real address.
            if ("%+" in s || "%-" in s) return@repeat
            val want = runCatching { java.net.URLDecoder.decode(s, "UTF-8") }.getOrNull()
            val got = runCatching { Uris.decode(s) }.getOrNull()
            assertEquals("case $n: \"$s\"", want, got)
        }
    }
}
