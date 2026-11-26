package com.wasimaster.wmcalendar.sync

import com.wasimaster.wmcalendar.sync.oauth.OkPlainHttp
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

/** The HTTP clients against what a hostile or broken server, or a bad stored value, can do. */
class SecurityBugTest {
    /** Answers one request with [response] on a local port; returns the address and the request it saw. */
    private fun serveOnce(response: ByteArray): Pair<String, () -> String> {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        var seen = ""
        val t = thread {
            server.use { s ->
                s.accept().use { c ->
                    val r = c.getInputStream().bufferedReader()
                    val lines = generateSequence { r.readLine() }.takeWhile { it.isNotEmpty() }.toList()
                    seen = lines.joinToString("\n")
                    c.getOutputStream().write(response)
                    c.getOutputStream().flush()
                }
            }
        }
        return "http://127.0.0.1:${server.localPort}/cal.ics" to { t.join(5000); seen }
    }

    private fun ok(body: String) = "HTTP/1.1 200 OK\r\nContent-Type: text/calendar\r\nContent-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body".toByteArray()

    @Test fun anAddressOkHttpCannotReadIsAnIOExceptionNotACrash() = runBlocking<Unit> {
        try {
            OkHttp().get("not a web address at all", emptyMap())
            fail("expected IOException")
        } catch (_: IOException) {
        }
    }

    @Test fun aStoredETagWithALineBreakIsLeftOutInsteadOfFailingEveryRefresh() = runBlocking<Unit> {
        val (url, request) = serveOnce(ok("BEGIN:VCALENDAR\r\nEND:VCALENDAR\r\n"))
        val res = OkHttp().get(url, mapOf("If-None-Match" to "\"a\"\r\nX-Injected: 1", "If-Modified-Since" to "Tue, 24 Nov 2026 10:00:00 GMT"))
        assertEquals(200, res.code)
        val seen = request()
        assertTrue(seen, "X-Injected" !in seen)
        assertTrue(seen, "If-Modified-Since" in seen)
    }

    @Test fun aRestAnswerPastTheCapIsRefusedNotHeldWhole() = runBlocking<Unit> {
        val big = "x".repeat(4096)
        val (url, _) = serveOnce(ok(big))
        try {
            OkPlainHttp(maxBytes = 1024).request("GET", url, emptyMap(), null, null)
            fail("expected SyncProblem")
        } catch (e: SyncProblem) {
            assertEquals(SyncProblem.Kind.SERVER, e.kind)
        }
    }

    @Test fun aRestAnswerUnderTheCapComesBackWhole() = runBlocking<Unit> {
        val (url, _) = serveOnce(ok("{\"a\":1}"))
        val r = OkPlainHttp(maxBytes = 1024).request("GET", url, emptyMap(), null, null)
        assertEquals("{\"a\":1}", String(r.body!!))
    }

    @Test fun aNextPageLinkOkHttpCannotReadIsASyncProblem() = runBlocking<Unit> {
        try {
            OkPlainHttp().request("GET", "::not-a-link", emptyMap(), null, null)
            fail("expected SyncProblem")
        } catch (_: SyncProblem) {
        }
    }

    @Test fun aHeaderValueWithALineBreakIsASyncProblem() = runBlocking<Unit> {
        try {
            OkPlainHttp().request("GET", "https://example.com/", mapOf("If-Match" to "a\r\nX: y"), null, null)
            fail("expected SyncProblem")
        } catch (_: SyncProblem) {
        }
    }
}
