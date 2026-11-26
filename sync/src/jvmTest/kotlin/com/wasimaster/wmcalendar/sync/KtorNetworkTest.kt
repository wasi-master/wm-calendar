package com.wasimaster.wmcalendar.sync

import com.wasimaster.wmcalendar.sync.dav.KtorDavHttp
import com.wasimaster.wmcalendar.sync.dav.strictRegistrableDomain
import com.wasimaster.wmcalendar.sync.oauth.KtorPlainHttp
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** The Ktor network classes against a stand-in engine: what OkHttp did, they do. */
class KtorNetworkTest {
    private val seen = ArrayList<HttpRequestData>()

    private fun client(handle: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) = HttpClient(MockEngine { req -> seen += req; handle(req) })

    private fun MockRequestHandleScope.answer(code: Int, body: String = "", vararg headers: Pair<String, String>) =
        respond(body.toByteArray(), HttpStatusCode.fromValue(code), headersOf(*headers.map { it.first to listOf(it.second) }.toTypedArray()))

    private fun bodyOf(r: HttpRequestData): String? = (r.body as? OutgoingContent.ByteArrayContent)?.bytes()?.decodeToString()

    @Test fun calendarFetchFollowsRedirectsAndCapsTheBody(): Unit = runBlocking {
        val http = KtorHttp(maxBytes = 10, client = client { req ->
            when (req.url.encodedPath) {
                "/a" -> answer(301, "", "Location" to "/b")
                "/b" -> answer(200, "BEGIN", "ETag" to "\"1\"")
                else -> answer(200, "far too long a body")
            }
        })
        val r = http.get("https://h.example/a", mapOf("If-None-Match" to "\"0\"", "Bad" to "x\r\ny"))
        assertEquals(200, r.code)
        assertEquals("BEGIN", r.body!!.decodeToString())
        assertEquals("https://h.example/b", r.finalUrl)
        assertEquals("\"1\"", r.header("etag"))
        // A header OkHttp would refuse is left out, the rest sent.
        assertEquals("\"0\"", seen.last().headers["If-None-Match"])
        assertNull(seen.last().headers["Bad"])
        try {
            http.get("https://h.example/c", emptyMap())
            fail("a body past the cap was taken")
        } catch (e: kotlinx.io.IOException) {
            // By its Content-Length when the engine gives one, else by reading one byte past the cap.
            assertTrue(e.message, e.message!!.contains("larger") || e.message!!.contains("more than"))
        }
        try {
            http.get("not a web address at all", emptyMap())
            fail()
        } catch (e: kotlinx.io.IOException) {
        }
    }

    @Test fun calendarFetchRefusesADowngradeAndKeepsNotModifiedEmpty(): Unit = runBlocking {
        val http = KtorHttp(client = client { req ->
            if (req.url.host == "h.example") answer(302, "", "Location" to "http://plain.example/x") else if (req.url.encodedPath == "/n") answer(304) else answer(200, "x")
        })
        try {
            http.get("https://h.example/x", emptyMap())
            fail("followed down to http")
        } catch (e: kotlinx.io.IOException) {
            assertTrue(e.message!!.contains("unencrypted"))
        }
        assertNull(http.get("https://other.example/n", emptyMap()).body)
    }

    @Test fun throughAProxyTheAddressAskedForStaysTheOneThatCounts(): Unit = runBlocking {
        val proxy = { u: String -> "https://proxy.example/?url=" + formEncode(u) }
        val http = KtorHttp(client = client { req ->
            assertEquals("proxy.example", req.url.host)
            answer(200, "BEGIN:VCALENDAR", "X-Final-URL" to "https://moved.example/cal.ics")
        }, rewrite = proxy)
        val r = http.get("https://h.example/cal.ics", emptyMap())
        assertEquals("https://moved.example/cal.ics", r.finalUrl)
        assertEquals("https://h.example/cal.ics", seen.last().url.parameters["url"])
        // Without a proxy the header means nothing.
        val direct = KtorHttp(client = client { answer(200, "x", "X-Final-URL" to "https://elsewhere.example/") })
        assertEquals("https://h.example/cal.ics", direct.get("https://h.example/cal.ics", emptyMap()).finalUrl)
        // The proxy saying it ended on plain http is a downgrade too.
        val down = KtorHttp(client = client { answer(200, "x", "X-Final-URL" to "http://plain.example/") }, rewrite = proxy)
        try {
            down.get("https://h.example/cal.ics", emptyMap())
            fail()
        } catch (e: kotlinx.io.IOException) {
        }
    }

    @Test fun plainHttpMapsProblemsAndRedirectsAsOkHttp(): Unit = runBlocking {
        val http = KtorPlainHttp(maxBytes = 1024, client = client { req ->
            when (req.url.encodedPath) {
                "/token" -> answer(302, "", "Location" to "https://other.example/landed")
                "/landed" -> answer(200, """{"ok":true}""")
                "/big" -> answer(200, "x".repeat(2000))
                else -> answer(404)
            }
        })
        val r = http.request("POST", "https://h.example/token", mapOf("Authorization" to "Bearer t"), "a=b".toByteArray(), "application/x-www-form-urlencoded")
        assertEquals(200, r.code)
        assertEquals("https://other.example/landed", r.finalUrl)
        // A 302 turns the POST into a GET without its body, and the token stays with the host it was for.
        assertEquals("GET", seen.last().method.value)
        assertNull(bodyOf(seen.last()))
        assertNull(seen.last().headers["Authorization"])
        assertEquals("a=b", bodyOf(seen[seen.size - 2]))
        for ((what, call) in listOf<Pair<String, suspend () -> Unit>>(
            "big" to { http.request("GET", "https://h.example/big", emptyMap(), null, null) },
            "address" to { http.request("GET", "::not-a-link", emptyMap(), null, null) },
            "header" to { http.request("GET", "https://h.example/", mapOf("If-Match" to "a\r\nX: y"), null, null) },
        )) {
            try {
                call()
                fail(what)
            } catch (e: SyncProblem) {
                assertEquals(what, SyncProblem.Kind.SERVER, e.kind)
            }
        }
        val down = KtorPlainHttp(client = HttpClient(MockEngine { throw kotlinx.io.IOException("unreachable") }))
        try {
            down.request("GET", "https://h.example/", emptyMap(), null, null)
            fail()
        } catch (e: SyncProblem) {
            assertEquals(SyncProblem.Kind.NETWORK, e.kind)
        }
    }

    @Test fun davSignsInWithDigestAndKeepsThePasswordOnItsSite(): Unit = runBlocking {
        val http = KtorDavHttp("ana", "secret", client = client { req ->
            val auth = req.headers["Authorization"]
            when {
                req.url.host == "evil.example" -> answer(401, "", "WWW-Authenticate" to "Basic realm=\"x\"")
                req.url.encodedPath == "/moved" -> answer(301, "", "Location" to "https://evil.example/cal/")
                auth == null || !auth.startsWith("Digest") -> answer(401, "", "WWW-Authenticate" to "Digest realm=\"r\", nonce=\"n\", qop=\"auth\", opaque=\"o\"")
                else -> answer(207, "<multistatus/>")
            }
        })
        val r = http.request("PROPFIND", "https://dav.example/cal/", mapOf("Depth" to "0"), "<x/>".toByteArray(), "application/xml")
        assertEquals(207, r.code)
        val digest = seen.last().headers["Authorization"]!!
        assertTrue(digest, digest.contains("username=\"ana\"") && digest.contains("uri=\"/cal/\"") && digest.contains("qop=auth") && digest.contains("opaque=\"o\""))
        assertEquals("1", seen.last().headers["X-Auth-Tried"])
        // The first try went with Basic over TLS, up front.
        assertTrue(seen[seen.size - 2].headers["Authorization"]!!.startsWith("Basic "))
        assertEquals("PROPFIND", seen.last().method.value)
        seen.clear()
        val away = http.request("PROPFIND", "https://dav.example/moved", emptyMap(), null, null)
        assertEquals(401, away.code)
        // Sent on to another site: no password there, and no answer to its 401.
        assertEquals(2, seen.size)
        assertNull(seen.last().headers["Authorization"])
        assertEquals("PROPFIND", seen.last().method.value)
    }

    @Test fun throughAProxyTheChallengeComesRenamed(): Unit = runBlocking {
        val http = KtorDavHttp("ana", "secret", rewrite = { "https://proxy.example/?url=" + formEncode(it) }, client = client { req ->
            val auth = req.headers["Authorization"]
            if (auth == null || !auth.startsWith("Digest")) answer(401, "", "X-WWW-Authenticate" to "Digest realm=\"r\", nonce=\"n\"")
            else answer(200, "ok", "X-Final-URL" to "https://dav.example/cal/x.ics")
        })
        val r = http.request("GET", "https://dav.example/cal/x.ics", emptyMap(), null, null)
        assertEquals(200, r.code)
        assertEquals("https://dav.example/cal/x.ics", r.finalUrl)
        // Signed for the address on the server, not the proxy's.
        assertTrue(seen.last().headers["Authorization"]!!.contains("uri=\"/cal/x.ics\""))
    }

    @Test fun sitesAreJudgedAsThePublicSuffixListJudgesThem() {
        for ((a, b, same) in listOf(
            Triple("caldav.icloud.com", "p12-caldav.icloud.com", true),
            Triple("a.example.co.uk", "b.example.co.uk", true),
            Triple("example.co.uk", "other.co.uk", false),
            Triple("ana.github.io", "bob.github.io", false),
            Triple("dav.example.com", "evil.example.org", false),
        )) {
            assertEquals("$a $b", same, com.wasimaster.wmcalendar.sync.dav.guessRegistrableDomain(a).let { it != null && it == com.wasimaster.wmcalendar.sync.dav.guessRegistrableDomain(b) })
            assertEquals("$a $b (OkHttp)", same, com.wasimaster.wmcalendar.sync.dav.OkDavHttp.sameSite("https://$a/", "https://$b/"))
        }
        assertNull(com.wasimaster.wmcalendar.sync.dav.guessRegistrableDomain("10.0.0.1"))
        assertNull(com.wasimaster.wmcalendar.sync.dav.guessRegistrableDomain("localhost"))
    }

    @Test fun withoutTheSuffixListAPasswordCrossesHostsOnlyAtKnownProviders() {
        val strict = ::strictRegistrableDomain
        assertEquals("icloud.com", strict("p12-caldav.icloud.com"))
        assertEquals("icloud.com", strict("caldav.icloud.com"))
        // An ordinary domain, or a host company the suffix table may not know: the exact host only.
        assertNull(strict("dav.example.com"))
        assertNull(strict("ana.nextcloud-host.example"))
        assertNull(strict("10.0.0.1"))
    }
}
