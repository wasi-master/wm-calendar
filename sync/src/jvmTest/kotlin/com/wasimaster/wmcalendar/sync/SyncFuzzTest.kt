package com.wasimaster.wmcalendar.sync

import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.sync.ai.AiParser
import com.wasimaster.wmcalendar.sync.oauth.OAuthClient
import com.wasimaster.wmcalendar.sync.oauth.Pkce
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import com.wasimaster.wmsuite.time.isAfter
import com.wasimaster.wmsuite.time.isBefore
import com.wasimaster.wmsuite.time.plusSeconds
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import kotlin.time.Instant
import java.util.Random
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

class SyncFuzzTest {
    private val zone = TimeZone.of("Asia/Dhaka")
    private val now = Instant.parse("2026-11-23T03:00:00Z")
    private val ics = "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nBEGIN:VEVENT\r\nUID:a\r\nDTSTART;VALUE=DATE:20261201\r\nSUMMARY:A\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n"

    private fun store() = CalendarStore(JdbcSql(), clock = { now }, io = Dispatchers.Unconfined, today = { LocalDate(2026, 11, 23) })

    // ---- OAuth ----

    @Test fun pkceIsWellFormed() {
        val rnd = SecureRandom.getInstance("SHA1PRNG").apply { setSeed(7636L) }
        val states = HashSet<String>()
        repeat(300) {
            val p = Pkce.make { n -> ByteArray(n).also { rnd.nextBytes(it) } }
            assertTrue(p.verifier, Regex("[A-Za-z0-9._~-]{43,128}").matches(p.verifier))
            assertEquals(Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(p.verifier.toByteArray())), p.challenge)
            assertFalse(p.challenge.contains('='))
            assertTrue(p.state.length >= 16 && states.add(p.state))
        }
    }

    /** Fuzz: a redirect address of any shape is read, never thrown on. */
    @Test fun anyRedirectIsRead() {
        val rnd = Random(6749)
        val parts = listOf("wmcalendar://oauth", "?", "&", "=", "code", "state", "%", "%2", "%zz", "%E0%A4", "+", "#", "x", "é", "error=access_denied")
        repeat(3000) {
            val url = buildString { repeat(1 + rnd.nextInt(8)) { append(parts[rnd.nextInt(parts.size)]) } }
            try { OAuthClient.parseRedirect(url) } catch (e: Throwable) { throw AssertionError("'$url'", e) }
        }
        assertEquals("abc", OAuthClient.parseRedirect("wmcalendar://oauth?code=abc&state=%zz")["code"])
    }

    /** Regression: two refreshes at once both spent the same refresh token; Microsoft rotates them, so the second failed. */
    @Test fun refreshesAtOnceShareOneRequest() {
        val posts = AtomicInteger()
        val http = com.wasimaster.wmcalendar.sync.dav.DavHttp { _, url, _, _, _ ->
            val n = posts.incrementAndGet()
            Thread.sleep(150)
            HttpResponse(200, emptyMap(), """{"access_token":"a$n","refresh_token":"r$n","expires_in":3600}""".toByteArray(), url)
        }
        val c = OAuthClient(http, OAuthClient.MICROSOFT, "client", clock = { 0L })
        val go = CountDownLatch(1)
        val got = java.util.Collections.synchronizedList(ArrayList<String>())
        val threads = (1..6).map { Thread { go.await(); got += runBlocking { c.access("r0") } } }
        threads.forEach { it.start() }
        go.countDown()
        threads.forEach { it.join(5000) }
        assertEquals(1, posts.get())
        assertEquals(List(6) { "a1" }, got)
    }

    /** Regression: a token that lives less than a minute was used for 30 s whatever its life. */
    @Test fun aShortLivedTokenIsRefreshedInTime() = runBlocking<Unit> {
        var n = 0
        val http = com.wasimaster.wmcalendar.sync.dav.DavHttp { _, url, _, _, _ ->
            n++
            HttpResponse(200, emptyMap(), """{"access_token":"a$n","expires_in":10}""".toByteArray(), url)
        }
        var clock = 0L
        val c = OAuthClient(http, OAuthClient.GOOGLE, "client", clock = { clock })
        assertEquals("a1", c.access("r"))
        clock += 11_000
        assertEquals("a2", c.access("r"))
    }

    // ---- SyncEngine ----

    private fun subscribed(s: CalendarStore, http: Http) = runBlocking {
        IcsSubscriptions.add(s, IcsSubscriptions.probe(http, "https://example.com/f.ics", zone), "F", 0, 60, false) { now }
    }

    /** Regression: odd values kept between runs (a negative fail count, a huge interval) overflowed the backoff and threw. */
    @Test fun backoffNeverOverflows() {
        val s = store()
        val http = Http { url, _ -> HttpResponse(200, mapOf("Content-Type" to "text/calendar"), ics.toByteArray(), url) }
        val acct = subscribed(s, http)
        val engine = SyncEngine(s, http, { zone }, { now })
        val account = s.accounts.value.single { it.id == acct }
        for (fails in listOf("-3", "0", "1", "9", "63", "64", "2147483647", "-2147483648")) for (refresh in listOf("-5", "0", "60", "9223372036854775807", "x")) {
            s.accountStore.setExtra(acct, mapOf(IcsSubscriptions.FAILS to fails, IcsSubscriptions.REFRESH to refresh))
            val due = try { engine.nextDue(account) } catch (e: Throwable) { throw AssertionError("fails=$fails refresh=$refresh", e) }
            assertTrue("fails=$fails refresh=$refresh: $due", due.isAfter(now) && due.isBefore(now.plusSeconds(400L * 24 * 3600)))
        }
    }

    /** Regression: a cancelled sync was logged as a failed run and the cancellation swallowed. */
    @Test fun cancellationIsNotSwallowed() {
        val s = store()
        var cancel = false
        val http = Http { url, _ -> if (cancel) throw CancellationException("stopped") else HttpResponse(200, mapOf("Content-Type" to "text/calendar"), ics.toByteArray(), url) }
        val acct = subscribed(s, http)
        val engine = SyncEngine(s, http, { zone }, { now })
        cancel = true
        try {
            runBlocking { engine.sync(acct) }
            fail("cancellation swallowed")
        } catch (e: CancellationException) {
            // as it should be
        }
    }

    // ---- Subscriptions ----

    /** Fuzz: any pasted address normalises without throwing. */
    @Test fun anyAddressNormalises() {
        val rnd = Random(5545)
        val parts = listOf("webcal://", "webcals://", "WEBCAL://", "http://", "calendar.google.com/calendar/embed?src=", "u/0/", "%", "%zz", "%E0%A4", "&", "src=", " ", "é", "#holiday", "/", "?")
        repeat(3000) {
            val s = buildString { repeat(1 + rnd.nextInt(6)) { append(parts[rnd.nextInt(parts.size)]) } }
            try {
                IcsSubscriptions.normalise(s); IcsSubscriptions.key(s)
            } catch (e: Throwable) {
                throw AssertionError("'$s'", e)
            }
        }
    }

    /** Fuzz: a feed of any content is read or refused as a [SyncProblem]. */
    @Test fun anyFeedIsReadOrRefused() {
        val rnd = Random(2445)
        val lines = listOf("BEGIN:VCALENDAR", "END:VCALENDAR", "BEGIN:VEVENT", "END:VEVENT", "UID:x", "DTSTART:2026", "DTSTART;TZID=Nowhere/Land:20261201T250000", "DTSTART;VALUE=DATE:20261301",
            "DTEND:garbage", "RRULE:FREQ=DAILY;COUNT=-1", "RRULE:FREQ=YEARLY;BYMONTH=13", "RRULE:FREQ=WEEKLY;INTERVAL=0", "EXDATE:x", "DURATION:PXYZ", "SUMMARY:\\", " folded", "BEGIN:VALARM", "TRIGGER:-PT", "END:VALARM",
            "BEGIN:VTIMEZONE", "TZOFFSETTO:+9999", "END:VTIMEZONE", "RECURRENCE-ID:2026", "ATTENDEE;PARTSTAT=:mailto:", "\u0000", "")
        repeat(800) { n ->
            val body = (0 until 1 + rnd.nextInt(25)).joinToString("\r\n") { lines[rnd.nextInt(lines.size)] }.let { if (rnd.nextBoolean()) "BEGIN:VCALENDAR\r\n$it" else it }
            val http = Http { url, _ -> HttpResponse(200, mapOf("Content-Type" to "text/calendar"), body.toByteArray(), url) }
            try {
                runBlocking { IcsSubscriptions.probe(http, "https://example.com/f.ics", zone) }
            } catch (e: SyncProblem) {
                // documented
            } catch (e: Throwable) {
                throw AssertionError("case $n: ${e.javaClass.simpleName}: ${e.message}\n$body", e)
            }
        }
    }

    // ---- AI ----

    /** Regression: a brace in the chatter after the JSON made the whole answer unreadable. */
    @Test fun anAnswerWithBracesAroundItIsRead() {
        val e = AiParser.read("Here it is: {\"title\":\"Gym\",\"start\":\"2026-11-27\",\"reminders\":[15]} — tell me if you need {more}.")
        assertEquals("Gym", e.title)
        assertEquals(LocalDateTime(2026, 11, 27, 0, 0), e.start)
        assertTrue(e.allDay)
        assertEquals("Lunch", AiParser.read("{not json} then ```json\n{\"title\":\"Lunch\"}\n```").title)
    }

    /** Fuzz: the model's answer, however mangled, is read or refused as a [SyncProblem]. */
    @Test fun anyModelAnswerIsReadOrRefused() {
        val rnd = Random(1024)
        val good = "```json\n{\"title\":\"Dentist\",\"start\":\"2026-11-27T15:30\",\"end\":\"\",\"allDay\":false,\"location\":\"Main St\",\"rrule\":\"RRULE:FREQ=WEEKLY\",\"reminders\":[30,\"x\",null,1e99,-5]}\n```"
        val bits = listOf("{", "}", "[", "]", "\"", ":", ",", "null", "true", "1e999", "\\u12", "\\", "```", "\n", "title", "start", "{\"title\":", "}}}}")
        repeat(4000) { n ->
            var s = good
            repeat(1 + rnd.nextInt(4)) {
                val i = rnd.nextInt(s.length + 1)
                s = when (rnd.nextInt(3)) {
                    0 -> s.substring(0, i) + bits[rnd.nextInt(bits.size)] + s.substring(i)
                    1 -> s.substring(0, i) + s.substring(minOf(s.length, i + 1 + rnd.nextInt(6)))
                    else -> s.substring(i) + s.substring(0, i)
                }
            }
            try {
                AiParser.read(s)
            } catch (e: SyncProblem) {
                // documented
            } catch (e: Throwable) {
                throw AssertionError("case $n: ${e.javaClass.simpleName}\n$s", e)
            }
        }
        val deep = "{\"title\":" + "[".repeat(100_000) + "]".repeat(100_000) + "}"
        try { AiParser.read(deep) } catch (e: SyncProblem) { }
    }
}
