package com.wasimaster.wmcalendar.sync

import kotlinx.datetime.toKotlinLocalDateTime
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Random

/** The helpers common code uses in place of the JDK's, against the JDK. */
class CommonHelpersTest {
    @Test fun digestsAreTheJdks() {
        val rnd = Random(9)
        for (n in (0..200) + listOf(447, 448, 511, 512, 1000, 4096)) {
            val b = ByteArray(n).also(rnd::nextBytes)
            assertArrayEquals("md5 $n", MessageDigest.getInstance("MD5").digest(b), Digests.md5(b))
            assertArrayEquals("sha1 $n", MessageDigest.getInstance("SHA-1").digest(b), Digests.sha1(b))
            assertArrayEquals("sha256 $n", MessageDigest.getInstance("SHA-256").digest(b), Digests.sha256(b))
        }
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", Digests.sha256(ByteArray(0)).hex())
    }

    @Test fun formEncodingIsUrlEncoders() {
        val rnd = Random(3)
        val alphabet = "aZ09 .-*_~+%&=?/#:@!é中😀\ud83d"
        repeat(2000) {
            val s = String(CharArray(rnd.nextInt(12)) { alphabet[rnd.nextInt(alphabet.length)] })
            assertEquals(s, URLEncoder.encode(s, "UTF-8"), formEncode(s))
            val j = runCatching { URLDecoder.decode(s, "UTF-8") }
            val k = runCatching { formDecode(s) }
            assertEquals("decode $s", j.isSuccess, k.isSuccess)
            if (j.isSuccess) assertEquals("decode $s", j.getOrNull(), k.getOrNull())
        }
    }

    @Test fun isoReadsAndWritesAsJavaTime() {
        val rnd = Random(5)
        repeat(500) {
            val t = LocalDateTime.of(1900 + rnd.nextInt(300), 1 + rnd.nextInt(12), 1 + rnd.nextInt(28), rnd.nextInt(24), rnd.nextInt(60), if (rnd.nextBoolean()) 0 else rnd.nextInt(60),
                listOf(0, 0, 500_000_000, 123_000_000, 1)[rnd.nextInt(5)])
            val offset = listOf(0, 3600, -18000, 19800, 20700, -34200)[rnd.nextInt(6)]
            val java = DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(t.atOffset(ZoneOffset.ofTotalSeconds(offset)))
            assertEquals(java, Iso.format(t.toKotlinLocalDateTime(), offset))
            val back = Iso.offsetDateTime(java)!!
            assertEquals(t.toKotlinLocalDateTime(), back.first)
            assertEquals(offset, back.second.totalSeconds)
            assertEquals(t.toKotlinLocalDateTime(), Iso.localDateTime(t.toString()))
        }
        for (s in listOf("2026-11-27T09:30", "2026-11-27t09:30:15.5", "2026-02-30T00:00", "2026-11-27", "2026-11-27T9:30", "2026-11-27T09:30Z", "x")) {
            assertEquals(s, runCatching { LocalDateTime.parse(s).toKotlinLocalDateTime() }.getOrNull(), Iso.localDateTime(s))
        }
        for (s in listOf("2026-11-27T09:30:00Z", "2026-11-27T09:30+05:30", "2026-11-27T09:30:00.250-08:00", "2026-11-27T09:30:00")) {
            val j = runCatching { java.time.OffsetDateTime.parse(s).toInstant().toEpochMilli() }.getOrNull()
            assertEquals(s, j, Iso.instant(s)?.toEpochMilliseconds())
        }
    }

    @Test fun httpDatesReadAsRfc1123() {
        val samples = listOf(
            "Wed, 21 Oct 2026 07:28:00 GMT", "21 Oct 2026 07:28:00 GMT", "Wed, 1 Oct 2026 07:28 GMT", "Thu, 21 Oct 2026 07:28:00 GMT",
            "Wed, 21 Oct 2026 07:28:00 +0200", "wed, 21 oct 2026 07:28:00 gmt", "Wed, 31 Feb 2026 07:28:00 GMT", "Wednesday, 21-Oct-26 07:28:00 GMT",
            "Wed, 21 Oct 2026 24:00:00 GMT", "Wed, 21 Oct 2026 07:28:00", "", "120",
        )
        for (s in samples) {
            val j = runCatching { ZonedDateTime.parse(s, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrNull()
            assertEquals(s, j, Iso.rfc1123(s)?.toEpochMilliseconds())
        }
    }

    @Test fun textEncodingsDecodeAsTheJdk() {
        val text = "BEGIN:VCALENDAR\r\nSUMMARY:Café 中 😀\r\nEND:VCALENDAR\r\n"
        assertEquals(text, TextEncoding.of("utf-8", text.toByteArray()).decode(text.toByteArray()))
        assertEquals(text, TextEncoding.of(null, ("﻿" + text).toByteArray()).decode(("﻿" + text).toByteArray()))
        for ((label, cs) in listOf("UTF-16" to Charsets.UTF_16, "utf-16le" to Charsets.UTF_16LE, "UTF-16BE" to Charsets.UTF_16BE, "UTF-32" to Charset("UTF-32"))) {
            val b = text.toByteArray(cs)
            val e = TextEncoding.of(label, b)
            assertEquals(label, true, e.wide)
            assertEquals(label, String(b, cs).removePrefix("﻿"), e.decode(b))
        }
        // A UTF-16 file with its mark but labelled UTF-8 (or not at all) is read by its mark.
        val bom = text.toByteArray(Charsets.UTF_16)
        assertEquals(text, TextEncoding.of(null, bom).decode(bom))
        val latin = "SUMMARY:Café".toByteArray(Charsets.ISO_8859_1)
        assertEquals("SUMMARY:Café", TextEncoding.of("windows-1252", latin).decode(latin))
        assertEquals(String(latin, Charsets.UTF_8), TextEncoding.of("no-such-charset", latin).decode(latin))
    }

    private fun Charset(name: String) = java.nio.charset.Charset.forName(name)

    @Test fun webAddressesReadAsOkHttpReadsThem() {
        val samples = listOf(
            "https://example.com", "https://Example.COM:443/a/../b/./c?x=1#f", "http://h:8080/p q", "https://h/café", "webcal://h/x",
            "not a web address at all", "::not-a-link", "https://", "https://h:99999/", "https://[::1]:8443/x", " https://h/x ", "https://u:p@h/x",
            "https://h/100%", "https://h/a%20b", "https://h/?q=a b", "HTTPS://H/X",
        )
        for (s in samples) assertEquals(s, s.toHttpUrlOrNull()?.toString(), WebUrl.parse(s)?.toString())
        val base = WebUrl.parse("https://h.example/a/b/c.ics?x")!!
        val okBase = "https://h.example/a/b/c.ics?x".toHttpUrlOrNull()!!
        for (link in listOf("d.ics", "/e", "../f", "?y", "#z", "//other.example/g", "https://x.example/h", "http://x.example/i", "ftp://x/j", "", "./k/../l")) {
            assertEquals(link, okBase.resolve(link)?.toString(), WebUrl.resolve(base, link)?.toString())
        }
    }
}
