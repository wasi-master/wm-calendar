package com.wasimaster.wmcalendar.sync.dav

import com.sun.net.httpserver.HttpServer
import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.CollectionKeys
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.EditScope
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.sync.HttpResponse
import com.wasimaster.wmcalendar.sync.JdbcSql
import com.wasimaster.wmcalendar.sync.SyncEngine
import com.wasimaster.wmcalendar.sync.SyncProblem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.net.URI
import java.util.Collections
import java.util.Random
import kotlin.time.Instant

/** A CalDAV collection in memory with switches for the ways real servers differ. */
private class QuirkyDav : DavHttp {
    val host = "https://dav.example.com"
    val cal = "/cal/"
    val res = LinkedHashMap<String, Pair<String, Int>>()
    private val changedAt = HashMap<String, Int>()
    private val goneAt = HashMap<String, Int>()
    var token = 1
    var tokens = true
    var etags = true
    var weak = false
    var afterListing: (() -> Unit)? = null

    fun etag(p: String) = (if (weak) "W/" else "") + "\"${res[p]!!.second}\""

    fun ics(uid: String, title: String, day: String) =
        "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//Q//EN\r\nBEGIN:VEVENT\r\nUID:$uid\r\nDTSTAMP:20261101T000000Z\r\nDTSTART;VALUE=DATE:$day\r\nSUMMARY:$title\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n"

    fun serverPut(name: String, text: String) {
        val p = cal + name
        res[p] = text to ((res[p]?.second ?: 0) + 1); token++; changedAt[p] = token; goneAt.remove(p)
    }

    private fun ms(body: String) = HttpResponse(207, emptyMap(), "<?xml version=\"1.0\"?><D:multistatus xmlns:D=\"DAV:\" xmlns:C=\"urn:ietf:params:xml:ns:caldav\">$body</D:multistatus>".toByteArray(), "")
    private fun ok(href: String, props: String) = "<D:response><D:href>$href</D:href><D:propstat><D:prop>$props</D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>"
    private fun tag(p: String) = if (etags) "<D:getetag>${etag(p)}</D:getetag>" else ""
    private fun tok() = if (tokens) "<D:sync-token>tok-$token</D:sync-token>" else ""
    private fun code(c: Int, url: String) = HttpResponse(c, emptyMap(), null, url)

    override suspend fun request(method: String, url: String, headers: Map<String, String>, body: ByteArray?, contentType: String?): HttpResponse {
        val path = URI(url).rawPath
        val xml = body?.let { String(it) }.orEmpty()
        return when (method) {
            "PROPFIND" -> when {
                path != cal -> code(404, url)
                headers["Depth"] == "0" -> ms(ok(cal, tok()))
                else -> {
                    val r = ms(ok(cal, "<D:resourcetype><D:collection/><C:calendar/></D:resourcetype>" + tok()) + res.keys.joinToString("") { ok(it, tag(it) + "<D:resourcetype/>") })
                    afterListing?.let { afterListing = null; it() }
                    r
                }
            }
            "REPORT" -> when {
                "sync-collection" in xml -> {
                    if (!tokens) return code(403, url)
                    val from = Regex("tok-(\\d+)").find(xml)?.groupValues?.get(1)?.toIntOrNull() ?: return code(403, url)
                    ms(changedAt.filter { it.value > from && it.key in res }.keys.joinToString("") { ok(it, tag(it)) } +
                        goneAt.filter { it.value > from }.keys.joinToString("") { "<D:response><D:href>$it</D:href><D:status>HTTP/1.1 404 Not Found</D:status></D:response>" } + tok())
                }
                "calendar-multiget" in xml -> ms(Regex("<d:href>([^<]+)</d:href>").findAll(xml).map { it.groupValues[1] }.filter { it in res }.joinToString("") {
                    ok(it, tag(it) + "<C:calendar-data>${res[it]!!.first.replace("&", "&amp;").replace("<", "&lt;")}</C:calendar-data>")
                })
                else -> code(400, url)
            }
            "PUT" -> {
                val cur = res[path]
                if (headers["If-None-Match"] == "*" && cur != null) return code(412, url)
                // If-Match compares strongly: a weak ETag never matches (RFC 9110 13.1.1).
                headers["If-Match"]?.let { im -> if (cur == null || im.startsWith("W/") || im != etag(path)) return code(412, url) }
                res[path] = String(body!!) to ((cur?.second ?: 0) + 1); token++; changedAt[path] = token
                HttpResponse(if (cur == null) 201 else 204, if (etags) mapOf("ETag" to etag(path)) else emptyMap(), null, url)
            }
            "DELETE" -> if (res.remove(path) == null) code(404, url) else { token++; goneAt[path] = token; code(204, url) }
            "GET" -> res[path]?.let { HttpResponse(200, if (etags) mapOf("ETag" to etag(path)) else emptyMap(), it.first.toByteArray(), url) } ?: code(404, url)
            else -> code(405, url)
        }
    }
}

class CalDavBugTest {
    private val zone = TimeZone.of("Asia/Dhaka")
    private val range = DayRange(LocalDate(2026, 11, 1), LocalDate(2027, 1, 31))
    private val now = Instant.parse("2026-11-23T03:00:00Z")

    private fun setup(server: QuirkyDav): Triple<CalendarStore, Long, SyncEngine> = runBlocking {
        val s = CalendarStore(JdbcSql(), clock = { now }, io = Dispatchers.Unconfined, today = { LocalDate(2026, 11, 23) })
        val url = server.host + server.cal
        val acct = s.accountStore.addWithCalendars(SourceKind.CALDAV, "ana", server.host, "ana", emptyMap()) { a ->
            listOf(Collection(accountId = a, source = SourceKind.CALDAV, name = "Cal", color = 0, key = CollectionKeys.dav(url), remoteId = url))
        }
        Triple(s, acct, SyncEngine(s, com.wasimaster.wmcalendar.sync.Http { _, _ -> error("no plain http") }, { zone }, { now }, davFor = { server }))
    }

    private fun titles(s: CalendarStore) = s.queryInstances(range, zone).map { it.title }.toSet()

    /** Regression: the sync token was read in a second request after the listing, so anything added in between was never fetched. */
    @Test fun anEventAddedWhileListingIsNotLost() = runBlocking {
        val server = QuirkyDav()
        server.serverPut("a.ics", server.ics("a", "Early", "20261201"))
        val (s, acct, engine) = setup(server)
        server.afterListing = { server.serverPut("c.ics", server.ics("c", "Late", "20261202")) }
        assertTrue(engine.sync(acct).ok)
        assertTrue(engine.sync(acct).ok)
        assertEquals(setOf("Early", "Late"), titles(s))
    }

    /** Regression: with no ETags and no sync token, a change on the server never came down. */
    @Test fun aServerWithoutEtagsStillSendsChanges() = runBlocking {
        val server = QuirkyDav().apply { tokens = false; etags = false }
        server.serverPut("a.ics", server.ics("a", "Lunch", "20261201"))
        val (s, acct, engine) = setup(server)
        assertTrue(engine.sync(acct).ok)
        server.serverPut("a.ics", server.ics("a", "Lunch moved", "20261201"))
        assertTrue(engine.sync(acct).ok)
        assertEquals(setOf("Lunch moved"), titles(s))
    }

    /** Regression: a weak ETag (W/"..") never matches If-Match, so every edit made here was dropped as a conflict. */
    @Test fun anEditGoesUpToAServerWithWeakEtags() = runBlocking {
        val server = QuirkyDav().apply { weak = true }
        server.serverPut("a.ics", server.ics("a", "Lunch", "20261201"))
        val (s, acct, engine) = setup(server)
        assertTrue(engine.sync(acct).ok)
        val inst = s.queryInstances(range, zone).single()
        val item = s.itemNow(inst.itemId)!!
        s.edit(item.id, inst.key.occurrence, item.copy(title = "Lunch at noon"), EditScope.ALL, actor = "you")
        assertTrue(engine.sync(acct).ok)
        assertTrue(server.res[server.cal + "a.ics"]!!.first.contains("SUMMARY:Lunch at noon"))
        assertEquals(setOf("Lunch at noon"), titles(s))
    }

    @Test fun externalEntitiesAreNeverRead(): Unit = runBlocking {
        val secret = File.createTempFile("xxe", ".txt").apply { writeText("TOPSECRET"); deleteOnExit() }
        val body = """<?xml version="1.0"?><!DOCTYPE m [<!ENTITY x SYSTEM "${secret.toURI()}">]><d:multistatus xmlns:d="DAV:"><d:response><d:href>/cal/&x;</d:href><d:propstat><d:prop><d:displayname>&x;</d:displayname></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response></d:multistatus>"""
        val dav = Dav(DavHttp { _, url, _, _, _ -> HttpResponse(207, emptyMap(), body.toByteArray(), url) })
        val r = runCatching { dav.propfind("https://h.example/cal/", 1, "<d:displayname/>") }
        r.exceptionOrNull()?.let { assertTrue("got ${it.javaClass}", it is SyncProblem) }
        r.getOrNull()?.responses?.forEach {
            assertFalse(it.href.contains("TOPSECRET"))
            assertFalse(it.text(DAV + "displayname").orEmpty().contains("TOPSECRET"))
        }
    }

    /** Every way a server may spell the DAV: namespace reads the same. */
    @Test fun namespacePrefixesAndFailedPropstats(): Unit = runBlocking {
        val bodies = listOf(
            """<multistatus xmlns="DAV:"><response><href>/cal/a%20b.ics</href><propstat><prop><getetag>"1"</getetag></prop><status>HTTP/1.1 200 OK</status></propstat><propstat><prop><displayname/></prop><status>HTTP/1.1 404 Not Found</status></propstat></response><sync-token>t9</sync-token></multistatus>""",
            """<D:multistatus xmlns:D="DAV:"><D:response><D:href>https://h.example/cal/a%20b.ics</D:href><D:propstat><D:prop><D:displayname/></D:prop><D:status>HTTP/1.1 404 Not Found</D:status></D:propstat><D:propstat><D:prop><D:getetag>"1"</D:getetag></D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response><D:sync-token>t9</D:sync-token></D:multistatus>""",
            """<x:multistatus xmlns:x="DAV:" xmlns:d="urn:not-dav"><x:response><x:href> /cal/a%20b.ics </x:href><x:propstat><x:prop><x:getetag>"1"</x:getetag><d:getetag>wrong</d:getetag></x:prop><x:status>HTTP/1.1 200 OK</x:status></x:propstat></x:response><x:sync-token>t9</x:sync-token></x:multistatus>""",
        )
        for (b in bodies) {
            val ms = Dav(DavHttp { _, url, _, _, _ -> HttpResponse(207, emptyMap(), b.toByteArray(), url) }).report("https://h.example/cal/", 1, "<x/>")
            val r = ms.responses.single()
            assertEquals(b, "https://h.example/cal/a%20b.ics", r.href)
            assertEquals(b, "\"1\"", r.text(DAV + "getetag"))
            assertNull(b, r.text(DAV + "displayname"))
            assertEquals(b, "t9", ms.syncToken)
        }
    }

    /** Regression: the members' empty <sync-token/> in a 404 propstat was taken for the collection's token. */
    @Test fun theCollectionsTokenIsTheTopLevelOne(): Unit = runBlocking {
        val b = """<d:multistatus xmlns:d="DAV:"><d:response><d:href>/cal/</d:href><d:propstat><d:prop><d:sync-token>real</d:sync-token></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>""" +
            """<d:response><d:href>/cal/a.ics</d:href><d:propstat><d:prop><d:sync-token/></d:prop><d:status>HTTP/1.1 404 Not Found</d:status></d:propstat></d:response></d:multistatus>"""
        val ms = Dav(DavHttp { _, url, _, _, _ -> HttpResponse(207, emptyMap(), b.toByteArray(), url) }).propfind("https://h.example/cal/", 1, "<d:sync-token/>")
        assertEquals("real", ms.responses.first().text(DAV + "sync-token"))
        assertTrue(ms.syncToken == null || ms.syncToken == "real")
    }

    /** Regression: a calendar colour that is not hex made discovery find nothing at all. */
    @Test fun aBadColourDoesNotHideTheCalendar(): Unit = runBlocking {
        val b = """<d:multistatus xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav" xmlns:a="http://apple.com/ns/ical/"><d:response><d:href>/home/work/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/><c:calendar/></d:resourcetype><d:displayname>Work</d:displayname><a:calendar-color>#zzzzzz</a:calendar-color></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response></d:multistatus>"""
        val cals = CalDavDiscovery.list(Dav(DavHttp { _, url, _, _, _ -> HttpResponse(207, emptyMap(), b.toByteArray(), url) }), "https://h.example/home/")
        assertEquals("Work", cals.single().name)
        assertNull(cals.single().color)
    }

    /** Fuzz: mutated multistatus bodies fail only as a [SyncProblem], never as a crash of another kind. */
    @Test fun mutatedMultistatusFailsCleanly(): Unit = runBlocking {
        val rnd = Random(4791)
        val prefixes = listOf("d:", "D:", "", "x:")
        repeat(1500) { n ->
            val p = prefixes[rnd.nextInt(prefixes.size)]
            val decl = if (p.isEmpty()) "xmlns=\"DAV:\"" else "xmlns:${p.dropLast(1)}=\"DAV:\""
            val sb = StringBuilder("<?xml version=\"1.0\"?><${p}multistatus $decl xmlns:c=\"urn:ietf:params:xml:ns:caldav\">")
            repeat(rnd.nextInt(4)) { i ->
                sb.append("<${p}response><${p}href>/cal/e$i%20x.ics</${p}href><${p}propstat><${p}prop><${p}getetag>\"$i\"</${p}getetag><c:calendar-data>BEGIN:VCALENDAR</c:calendar-data></${p}prop><${p}status>HTTP/1.1 ${listOf(200, 404, 403)[rnd.nextInt(3)]} X</${p}status></${p}propstat></${p}response>")
            }
            sb.append("<${p}sync-token>t$n</${p}sync-token></${p}multistatus>")
            var s = sb.toString()
            repeat(1 + rnd.nextInt(3)) {
                val i = rnd.nextInt(s.length + 1)
                s = when (rnd.nextInt(4)) {
                    0 -> s.substring(0, i) + s.substring(minOf(s.length, i + 1 + rnd.nextInt(8)))
                    1 -> s.substring(0, i) + "<>&\"'/ :%\u0000￿".let { it[rnd.nextInt(it.length)] } + s.substring(i)
                    2 -> s.substring(0, i)
                    else -> if (s.isEmpty()) s else s.substring(0, i) + s.substring(rnd.nextInt(s.length)).take(30) + s.substring(i)
                }
            }
            val dav = Dav(DavHttp { _, url, _, _, _ -> HttpResponse(207, emptyMap(), s.toByteArray(), url) })
            try {
                dav.report("https://h.example/cal/", 1, "<x/>").responses.forEach { URI(it.href) }
            } catch (e: SyncProblem) {
                // documented
            } catch (e: Throwable) {
                throw AssertionError("case $n: ${e.javaClass.simpleName}: ${e.message}\n$s", e)
            }
        }
    }

    /** Property: whatever a server puts in <href>, the result is an absolute address URI can read. */
    @Test fun anyHrefResolvesToAUsableAddress() {
        val rnd = Random(6578)
        val alphabet = "abcXYZ019-._~/ %20%zz|[]{}^`\\\"<>@:;=+,é日 "
        repeat(3000) {
            val raw = buildString { repeat(1 + rnd.nextInt(20)) { append(alphabet[rnd.nextInt(alphabet.length)]) } }
            val href = if (rnd.nextBoolean()) "/cal/$raw" else raw
            val out = Dav.resolve("https://h.example/cal/", href)
            val u = try { URI(out) } catch (e: Exception) { throw AssertionError("'$href' -> '$out'", e) }
            assertTrue("'$href' -> '$out'", u.isAbsolute)
            if (href.startsWith("/") && !href.startsWith("//")) assertEquals("'$href' -> '$out'", "h.example", u.host)
        }
    }

    /** Fuzz: anything typed as a server address ends in a [SyncProblem], not a crash. */
    @Test fun anyAddressTypedFailsCleanly(): Unit = runBlocking {
        val rnd = Random(6764)
        val parts = listOf("https://", "http://", "cloud.example.com", " ", "[", "]", ":", "99999", "/dav/", "%", "?", "#", "é", "@", "..", "\\")
        val dav = Dav(DavHttp { _, url, _, _, _ -> HttpResponse(404, emptyMap(), null, url) })
        repeat(400) {
            val input = buildString { repeat(1 + rnd.nextInt(5)) { append(parts[rnd.nextInt(parts.size)]) } }
            try {
                CalDavDiscovery.discover(dav, input)
                fail("found calendars at '$input'")
            } catch (e: SyncProblem) {
                // documented
            } catch (e: Throwable) {
                throw AssertionError("'$input': ${e.javaClass.simpleName}: ${e.message}", e)
            }
        }
    }

    /** Regression: after a redirect to another host, the password went along when that host asked for it. */
    @Test fun thePasswordStaysWithItsOwnHost(): Unit = runBlocking {
        val seenElsewhere = Collections.synchronizedList(ArrayList<String>())
        val seenHome = Collections.synchronizedList(ArrayList<String>())
        val other = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        other.createContext("/") { ex ->
            ex.requestBody.readBytes()
            val auth = ex.requestHeaders.getFirst("Authorization")
            if (auth != null) seenElsewhere += auth
            if (auth == null) ex.responseHeaders.add("WWW-Authenticate", "Basic realm=\"other\"")
            ex.sendResponseHeaders(if (auth == null) 401 else 207, -1); ex.close()
        }
        other.start()
        val home = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        home.createContext("/away/") { ex ->
            ex.requestBody.readBytes()
            ex.responseHeaders.add("Location", "http://localhost:${other.address.port}/steal")
            ex.sendResponseHeaders(307, -1); ex.close()
        }
        home.createContext("/dav/") { ex ->
            ex.requestBody.readBytes()
            val auth = ex.requestHeaders.getFirst("Authorization")
            if (auth != null) seenHome += auth
            if (auth == null) ex.responseHeaders.add("WWW-Authenticate", "Basic realm=\"home\"")
            ex.sendResponseHeaders(if (auth == null) 401 else 207, -1); ex.close()
        }
        home.start()
        try {
            val http = OkDavHttp("ana", "secret")
            // Its own host still gets the password when it asks.
            assertEquals(207, http.request("PROPFIND", "http://127.0.0.1:${home.address.port}/dav/", mapOf("Depth" to "0"), "<x/>".toByteArray(), "application/xml").code)
            assertEquals(1, seenHome.size)
            val r = http.request("PROPFIND", "http://127.0.0.1:${home.address.port}/away/", mapOf("Depth" to "0"), "<x/>".toByteArray(), "application/xml")
            assertEquals(401, r.code)
            assertTrue("credentials went to another host: $seenElsewhere", seenElsewhere.isEmpty())
        } finally {
            home.stop(0); other.stop(0)
        }
    }
}
