package com.wasimaster.wmcalendar.sync

import com.wasimaster.wmcalendar.engine.ics.IcsCodec
import com.wasimaster.wmcalendar.sync.dav.CALDAV
import com.wasimaster.wmcalendar.sync.dav.Dav
import com.wasimaster.wmcalendar.sync.dav.DavHttp
import com.wasimaster.wmcalendar.sync.oauth.OAuthClient
import com.wasimaster.wmcalendar.sync.oauth.RestJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone
import kotlinx.io.IOException

class SyncPassTwoBugTest {
    private val zone = TimeZone.of("Asia/Dhaka")
    private val title = "ঢাকা".repeat(12)

    /** A calendar file whose SUMMARY is folded in the middle of a three-byte character. */
    private fun splitFold(): ByteArray {
        val head = "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nBEGIN:VEVENT\r\nUID:a\r\nDTSTART;VALUE=DATE:20261201\r\n".toByteArray()
        val line = ("SUMMARY:$title").toByteArray()
        val cut = 8 + 4 // inside the second character
        val tail = "\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n".toByteArray()
        return head + line.copyOfRange(0, cut) + "\r\n ".toByteArray() + line.copyOfRange(cut, line.size) + tail
    }

    /** Regression: a feed folded inside a multibyte character came in with two U+FFFD in place of it. */
    @Test fun aFeedFoldedInsideACharacterKeepsIt() = runBlocking<Unit> {
        val http = Http { url, _ -> HttpResponse(200, mapOf("Content-Type" to "text/calendar; charset=utf-8"), splitFold(), url) }
        val probe = IcsSubscriptions.probe(http, "https://example.com/f.ics", zone)
        assertEquals(title, probe.calendar.series.single().master.title)
    }

    /** Regression: the same fold inside a CalDAV answer made the XML unreadable, or the character two U+FFFD. */
    @Test fun calendarDataFoldedInsideACharacterKeepsIt() = runBlocking<Unit> {
        val ics = splitFold()
        val xml = "<?xml version=\"1.0\" encoding=\"utf-8\"?><d:multistatus xmlns:d=\"DAV:\" xmlns:cal=\"urn:ietf:params:xml:ns:caldav\">" +
            "<d:response><d:href>/cal/a.ics</d:href><d:propstat><d:prop><d:getetag>\"1\"</d:getetag><cal:calendar-data>"
        val end = "</cal:calendar-data></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response></d:multistatus>"
        val body = xml.toByteArray() + ics + end.toByteArray()
        val dav = Dav(DavHttp { _, url, _, _, _ -> HttpResponse(207, emptyMap(), body, url) })
        val data = dav.report("https://dav.example.com/cal/", 1, "<x/>").responses.single().text(CALDAV + "calendar-data")!!
        assertEquals(title, IcsCodec.decode(data, zone).series.single().master.title)
        // Elsewhere in the answer, the bytes are left as they were.
        assertTrue(String(Dav.unfoldCalendarData(body)).contains("<d:getetag>\"1\"</d:getetag>"))
    }

    /** webcal:// is https only: plain http cannot be fetched by the app, so the real error is shown. */
    @Test fun webcalDoesNotFallBackToPlainHttp() = runBlocking<Unit> {
        val asked = ArrayList<String>()
        val http = Http { url, _ -> asked += url; throw IOException("TLS handshake failed") }
        try {
            IcsSubscriptions.probe(http, "webcal://example.com/f.ics", zone); fail()
        } catch (e: SyncProblem) {
            assertEquals("TLS handshake failed", e.message)
        }
        assertEquals(listOf("https://example.com/f.ics"), asked)
    }

    /**
     * Regression: an access token taken back before it ran out kept being handed out from the
     * cache, so every sync failed with "sign in again" until the hour was up.
     */
    @Test fun aRefusedTokenIsFetchedAgainAndTheCallRetried() = runBlocking<Unit> {
        var issued = 0
        var valid = ""
        val seen = ArrayList<String>()
        val http = DavHttp { _, url, headers, _, _ ->
            if (url.startsWith("https://oauth2.googleapis.com/")) {
                valid = "tok-${++issued}"
                HttpResponse(200, emptyMap(), """{"access_token":"$valid","expires_in":3600}""".toByteArray(), url)
            } else {
                seen += headers["Authorization"]!!
                if (headers["Authorization"] == "Bearer $valid") HttpResponse(200, emptyMap(), "{}".toByteArray(), url) else HttpResponse(401, emptyMap(), null, url)
            }
        }
        val oauth = OAuthClient(http, OAuthClient.GOOGLE, "client", clock = { 0L })
        val rest = RestJson(http) { oauth.access("refresh") }
        assertEquals(200, rest.get("https://www.googleapis.com/x").code)
        valid = "taken back"
        assertEquals(200, rest.get("https://www.googleapis.com/x").code)
        assertEquals(listOf("Bearer tok-1", "Bearer tok-1", "Bearer tok-2"), seen)
        assertEquals(2, issued)
    }
}
