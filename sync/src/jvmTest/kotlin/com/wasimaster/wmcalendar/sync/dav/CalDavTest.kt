package com.wasimaster.wmcalendar.sync.dav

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
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.URI
import kotlin.time.Instant

/** A small Nextcloud-shaped CalDAV server held in memory. */
private class FakeDav(val user: String = "ana", val password: String = "pw") : DavHttp {
    val host = "https://cloud.example.com"
    val home = "/remote.php/dav/calendars/ana/"
    val cal = "${home}personal/"
    val resources = LinkedHashMap<String, Pair<String, Int>>() // path -> (ics, version)
    var token = 1
    val gone = ArrayList<Pair<String, Int>>()
    var signedIn = true
    var failNextPutWith412 = false
    val log = ArrayList<String>()

    fun etag(path: String) = "\"${resources[path]!!.second}\""

    fun event(uid: String, title: String, day: String) =
        "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//Nextcloud//EN\r\nBEGIN:VEVENT\r\nUID:$uid\r\nDTSTAMP:20261101T000000Z\r\nDTSTART;VALUE=DATE:$day\r\nSUMMARY:$title\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n"

    fun serverPut(name: String, ics: String) {
        val path = cal + name
        resources[path] = ics to ((resources[path]?.second ?: 0) + 1)
        token++
    }

    fun serverDelete(name: String) {
        resources.remove(cal + name); token++; gone += (cal + name) to token
    }

    private fun ms(body: String) = HttpResponse(207, mapOf("Content-Type" to "application/xml"), ("<?xml version=\"1.0\"?><d:multistatus xmlns:d=\"DAV:\" xmlns:cal=\"urn:ietf:params:xml:ns:caldav\" xmlns:cs=\"http://calendarserver.org/ns/\" xmlns:x1=\"http://apple.com/ns/ical/\">$body</d:multistatus>").toByteArray(), "")

    private fun ok(href: String, props: String) = "<d:response><d:href>$href</d:href><d:propstat><d:prop>$props</d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>"

    override suspend fun request(method: String, url: String, headers: Map<String, String>, body: ByteArray?, contentType: String?): HttpResponse {
        val path = URI(url).rawPath.ifEmpty { "/" }
        val xml = body?.let { String(it) }.orEmpty()
        log += "$method $path"
        if (!signedIn) return HttpResponse(401, emptyMap(), null, url)
        return when (method) {
            "PROPFIND" -> when {
                path == "/.well-known/caldav" -> HttpResponse(301, mapOf("Location" to "$host/remote.php/dav/"), null, url)
                "current-user-principal" in xml -> ms(ok(path, "<d:current-user-principal><d:href>/remote.php/dav/principals/users/ana/</d:href></d:current-user-principal>"))
                "calendar-home-set" in xml -> ms(ok(path, "<cal:calendar-home-set><d:href>$home</d:href></cal:calendar-home-set>"))
                path == home -> ms(
                    ok(home, "<d:resourcetype><d:collection/></d:resourcetype>") +
                        ok(cal, "<d:resourcetype><d:collection/><cal:calendar/></d:resourcetype><d:displayname>Personal</d:displayname><x1:calendar-color>#0082C9FF</x1:calendar-color><cal:supported-calendar-component-set><cal:comp name=\"VEVENT\"/></cal:supported-calendar-component-set><d:current-user-privilege-set><d:privilege><d:write/></d:privilege></d:current-user-privilege-set>") +
                        ok("${home}tasks/", "<d:resourcetype><d:collection/><cal:calendar/></d:resourcetype><d:displayname>Tasks</d:displayname><cal:supported-calendar-component-set><cal:comp name=\"VTODO\"/></cal:supported-calendar-component-set>") +
                        ok("${home}inbox/", "<d:resourcetype><d:collection/><cal:schedule-inbox/></d:resourcetype>"),
                )
                path == cal -> ms(ok(cal, "<d:resourcetype><d:collection/><cal:calendar/></d:resourcetype><d:sync-token>http://sabre.io/ns/sync/$token</d:sync-token>") +
                    resources.keys.joinToString("") { ok(it, "<d:getetag>${etag(it)}</d:getetag><d:resourcetype/>") })
                else -> HttpResponse(404, emptyMap(), null, url)
            }
            "REPORT" -> when {
                "sync-collection" in xml -> {
                    val from = Regex("sync/(\\d+)").find(xml)!!.groupValues[1].toInt()
                    // Every resource is sent as changed: a real server sends only those after the token, and the client must cope either way.
                    ms(resources.keys.joinToString("") { ok(it, "<d:getetag>${etag(it)}</d:getetag>") } +
                        gone.filter { it.second > from }.joinToString("") { "<d:response><d:href>${it.first}</d:href><d:status>HTTP/1.1 404 Not Found</d:status></d:response>" } +
                        "<d:sync-token>http://sabre.io/ns/sync/$token</d:sync-token>")
                }
                "calendar-multiget" in xml -> {
                    val hrefs = Regex("<d:href>([^<]+)</d:href>").findAll(xml).map { it.groupValues[1] }
                    ms(hrefs.filter { it in resources }.joinToString("") { ok(it, "<d:getetag>${etag(it)}</d:getetag><cal:calendar-data>${resources[it]!!.first.replace("&", "&amp;").replace("<", "&lt;")}</cal:calendar-data>") })
                }
                else -> HttpResponse(400, emptyMap(), null, url)
            }
            "PUT" -> {
                val existing = resources[path]
                if (failNextPutWith412) { failNextPutWith412 = false; return HttpResponse(412, emptyMap(), null, url) }
                if (headers["If-None-Match"] == "*" && existing != null) return HttpResponse(412, emptyMap(), null, url)
                if (headers["If-Match"] != null && (existing == null || headers["If-Match"] != etag(path))) return HttpResponse(412, emptyMap(), null, url)
                resources[path] = String(body!!) to ((existing?.second ?: 0) + 1); token++
                HttpResponse(if (existing == null) 201 else 204, mapOf("ETag" to etag(path)), null, url)
            }
            "DELETE" -> {
                if (resources.remove(path) == null) HttpResponse(404, emptyMap(), null, url) else { token++; gone += path to token; HttpResponse(204, emptyMap(), null, url) }
            }
            "GET" -> resources[path]?.let { HttpResponse(200, mapOf("ETag" to etag(path)), it.first.toByteArray(), url) } ?: HttpResponse(404, emptyMap(), null, url)
            else -> HttpResponse(405, emptyMap(), null, url)
        }
    }
}

/** Follows redirects like [OkDavHttp] does, so discovery sees what a phone sees. */
private class Following(val inner: FakeDav) : DavHttp {
    override suspend fun request(method: String, url: String, headers: Map<String, String>, body: ByteArray?, contentType: String?): HttpResponse {
        var u = url
        repeat(5) {
            val r = inner.request(method, u, headers, body, contentType)
            if (r.code !in setOf(301, 302, 307, 308)) return r
            u = URI(u).resolve(r.header("Location")!!).toString()
        }
        error("loop")
    }
}

class CalDavTest {
    private val zone = TimeZone.of("Asia/Dhaka")
    private val range = DayRange(LocalDate(2026, 11, 1), LocalDate(2027, 1, 31))
    private val now = Instant.parse("2026-11-23T03:00:00Z")

    private fun store() = CalendarStore(JdbcSql(), clock = { now }, io = Dispatchers.Unconfined, today = { LocalDate(2026, 11, 23) })

    private suspend fun connect(s: CalendarStore, server: FakeDav): Long {
        val found = CalDavDiscovery.discover(Dav(Following(server)), "cloud.example.com")
        val personal = found.calendars.single { it.events }
        return s.accountStore.addWithCalendars(SourceKind.CALDAV, "ana", found.home, "ana", emptyMap()) { acct ->
            listOf(Collection(accountId = acct, source = SourceKind.CALDAV, name = personal.name, color = personal.color ?: 0, key = CollectionKeys.dav(personal.url), remoteId = personal.url))
        }
    }

    @Test fun discoveryFindsCalendarsFromJustTheHostName() = runBlocking {
        val server = FakeDav()
        val found = CalDavDiscovery.discover(Dav(Following(server)), "cloud.example.com")
        assertEquals("https://cloud.example.com/remote.php/dav/calendars/ana/", found.home)
        assertEquals(listOf("Personal", "Tasks"), found.calendars.map { it.name })
        val p = found.calendars[0]
        assertTrue(p.events && !p.tasks && p.writable)
        assertEquals(0xFF0082C9.toInt(), p.color)
        assertTrue(found.calendars[1].tasks && !found.calendars[1].events)
    }

    @Test fun aWrongPasswordSaysSo() = runBlocking {
        val server = FakeDav().apply { signedIn = false }
        try {
            CalDavDiscovery.discover(Dav(Following(server)), "https://cloud.example.com")
            fail()
        } catch (e: SyncProblem) {
            assertEquals(SyncProblem.Kind.AUTH, e.kind)
        }
    }

    @Test fun pullPushAndDeleteBothWays() = runTest {
        val server = FakeDav()
        server.serverPut("a.ics", server.event("a", "Dentist", "20261201"))
        server.serverPut("b.ics", server.event("b", "Gym", "20261202"))
        val s = store()
        val acct = connect(s, server)
        val engine = SyncEngine(s, com.wasimaster.wmcalendar.sync.Http { _, _ -> error("no plain http") }, { zone }, { now }, davFor = { Following(server) })

        val first = engine.sync(acct)
        assertTrue(first.message, first.ok)
        assertEquals(setOf("Dentist", "Gym"), s.queryInstances(range, zone).map { it.title }.toSet())

        // A change on the server comes down by sync token; a deletion there removes it here.
        server.serverPut("a.ics", server.event("a", "Dentist (moved)", "20261203"))
        server.serverDelete("b.ics")
        assertTrue(engine.sync(acct).ok)
        assertEquals(listOf("Dentist (moved)"), s.queryInstances(range, zone).map { it.title })

        // An edit here goes up, with If-Match on the copy last seen.
        val inst = s.queryInstances(range, zone).single()
        val item = s.itemNow(inst.itemId)!!
        s.edit(item.id, inst.key.occurrence, item.copy(title = "Dentist 3pm"), EditScope.ALL, actor = "you")
        assertTrue(engine.sync(acct).ok)
        assertTrue(server.resources[server.cal + "a.ics"]!!.first.contains("SUMMARY:Dentist 3pm"))
        assertEquals(1, s.queryInstances(range, zone).size)

        // A new event here becomes a new resource.
        s.duplicate(item.id, null, actor = "you")
        assertTrue(engine.sync(acct).ok)
        assertEquals(2, server.resources.size)

        // Deleted here, deleted there.
        s.delete(item.id, inst.key.occurrence, EditScope.ALL, actor = "you")
        assertTrue(engine.sync(acct).ok)
        assertEquals(1, server.resources.size)
        assertTrue(server.cal + "a.ics" !in server.resources)
    }

    @Test fun anEditMadeOnBothSidesKeepsTheOneMadeHere() = runTest {
        val server = FakeDav()
        server.serverPut("a.ics", server.event("a", "Lunch", "20261201"))
        val s = store()
        val acct = connect(s, server)
        val engine = SyncEngine(s, com.wasimaster.wmcalendar.sync.Http { _, _ -> error("no plain http") }, { zone }, { now }, davFor = { Following(server) })
        assertTrue(engine.sync(acct).ok)
        server.serverPut("a.ics", server.event("a", "Lunch (server)", "20261201"))
        val inst = s.queryInstances(range, zone).single()
        val item = s.itemNow(inst.itemId)!!
        s.edit(item.id, inst.key.occurrence, item.copy(title = "Lunch (phone)"), EditScope.ALL, actor = "you")
        assertTrue(engine.sync(acct).ok)
        assertTrue(server.resources[server.cal + "a.ics"]!!.first.contains("Lunch (phone)"))
        assertEquals(listOf("Lunch (phone)"), s.queryInstances(range, zone).map { it.title })
    }

    @Test fun aMissingPasswordFailsWithoutTouchingAnything() = runTest {
        val server = FakeDav()
        server.serverPut("a.ics", server.event("a", "Lunch", "20261201"))
        val s = store()
        val acct = connect(s, server)
        val engine = SyncEngine(s, com.wasimaster.wmcalendar.sync.Http { _, _ -> error("no plain http") }, { zone }, { now }, davFor = { null })
        val run = engine.sync(acct)
        assertTrue(!run.ok && run.message!!.contains("password"))
        assertTrue(s.queryInstances(range, zone).isEmpty())
    }
}
