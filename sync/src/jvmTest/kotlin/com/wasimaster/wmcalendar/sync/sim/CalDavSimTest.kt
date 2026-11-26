package com.wasimaster.wmcalendar.sync.sim

import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.CollectionKeys
import com.wasimaster.wmcalendar.engine.Expansion
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.ics.IcsCodec
import com.wasimaster.wmcalendar.engine.ics.IcsSeries
import com.wasimaster.wmcalendar.sync.HttpResponse
import com.wasimaster.wmcalendar.sync.SyncEngine
import com.wasimaster.wmcalendar.sync.dav.DavHttp
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.io.IOException
import java.net.URI
import java.util.Random

/**
 * A CalDAV server held in memory: two collections, ETags and If-Match / If-None-Match, sync
 * tokens it forgets (403 valid-sync-token), sync-collection answers cut short with 507, hrefs
 * listed twice, PUTs that sometimes give no ETag back. With [faults] set, requests meet
 * outages, throttling, refused passwords and connections lost before or after the change.
 */
class SimDav(private val rnd: Random) : DavHttp, SimServer {
    val host = "https://dav.example.com"
    val colls = linkedMapOf("/dav/c0/" to LinkedHashMap<String, Pair<String, Int>>(), "/dav/c1/" to LinkedHashMap())
    /** Each change: collection, path, token after it. */
    private val changes = ArrayList<Triple<String, String, Int>>()
    private var token = 1
    private var etags = 0
    var forgetBefore = 0
    override var faults = 0.0
    override var writes = 0
    /** Requests that fail as if the network dropped, for tests that need one failure in one place. */
    var failOn: ((String, String) -> Boolean)? = null

    private fun collOf(path: String) = colls.keys.firstOrNull { path.startsWith(it) && path != it }

    fun put(path: String, ics: String) {
        colls[collOf(path)!!]!![path] = ics to ++etags
        changes += Triple(collOf(path)!!, path, ++token)
    }

    fun delete(path: String) {
        colls[collOf(path)!!]!!.remove(path)
        changes += Triple(collOf(path)!!, path, ++token)
    }

    private fun etag(path: String): String? = colls[collOf(path) ?: return null]!![path]?.let { "\"${it.second}\"" }

    private fun ms(body: String) = HttpResponse(207, mapOf("Content-Type" to "application/xml; charset=utf-8"),
        ("<?xml version=\"1.0\" encoding=\"utf-8\"?><d:multistatus xmlns:d=\"DAV:\" xmlns:cal=\"urn:ietf:params:xml:ns:caldav\">$body</d:multistatus>").toByteArray(), "")

    private fun ok(href: String, props: String) = "<d:response><d:href>$href</d:href><d:propstat><d:prop>$props</d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>"
    private fun gone(href: String) = "<d:response><d:href>$href</d:href><d:status>HTTP/1.1 404 Not Found</d:status></d:response>"
    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    override suspend fun request(method: String, url: String, headers: Map<String, String>, body: ByteArray?, contentType: String?): HttpResponse {
        failOn?.let { if (it(method, url)) throw IOException("No connection") }
        if (rnd.nextDouble() < faults) when (rnd.nextInt(6)) {
            0 -> return HttpResponse(503, mapOf("Retry-After" to "5"), null, url)
            1 -> return HttpResponse(429, mapOf("Retry-After" to "5"), null, url)
            2 -> return HttpResponse(401, mapOf("WWW-Authenticate" to "Basic realm=\"x\""), null, url)
            3 -> throw IOException("Connection reset")
            4 -> { handle(method, url, headers, body); throw IOException("Connection reset") }
            5 -> forgetBefore = token + 1
        }
        return handle(method, url, headers, body)
    }

    private fun handle(method: String, url: String, headers: Map<String, String>, body: ByteArray?): HttpResponse {
        val path = URI(url).rawPath
        val xml = body?.let { String(it) }.orEmpty()
        return when (method) {
            "PROPFIND" -> {
                val items = colls[path] ?: return HttpResponse(404, emptyMap(), null, url)
                ms(ok(path, "<d:resourcetype><d:collection/><cal:calendar/></d:resourcetype><d:sync-token>$host/sync/$token</d:sync-token>") +
                    items.keys.joinToString("") { ok(it, "<d:getetag>${etag(it)}</d:getetag><d:resourcetype/>") })
            }
            "REPORT" -> when {
                "sync-collection" in xml -> {
                    colls[path] ?: return HttpResponse(404, emptyMap(), null, url)
                    val from = Regex("sync/(\\d+)<").find(xml)?.groupValues?.get(1)?.toInt()
                    if (from == null || from < forgetBefore) return HttpResponse(403, mapOf("Content-Type" to "application/xml"), "<?xml version=\"1.0\"?><d:error xmlns:d=\"DAV:\"><d:valid-sync-token/></d:error>".toByteArray(), url)
                    val after = changes.filter { it.first == path && it.third > from }
                    // At most four changes an answer: the rest wait for the token this one gives (RFC 6578 3.6).
                    val cut = after.size > 4
                    val sent = (if (cut) after.take(4) else after).associateBy { it.second }.values.toList()
                    val upTo = if (cut) after[3].third else token
                    val lines = sent.map { (_, p, _) -> etag(p)?.let { ok(p, "<d:getetag>$it</d:getetag>") } ?: gone(p) }
                    ms(lines.joinToString("") + (if (rnd.nextInt(3) == 0) lines.firstOrNull().orEmpty() else "") +
                        (if (cut) "<d:response><d:href>$path</d:href><d:status>HTTP/1.1 507 Insufficient Storage</d:status></d:response>" else "") +
                        "<d:sync-token>$host/sync/$upTo</d:sync-token>")
                }
                "calendar-query" in xml -> {
                    val uid = Regex("<c:text-match[^>]*>([^<]+)</c:text-match>").find(xml)!!.groupValues[1]
                    val items = colls[path] ?: return HttpResponse(404, emptyMap(), null, url)
                    ms(items.filter { read(it.value.first).uid == uid }.keys.joinToString("") { ok(it, "<d:getetag>${etag(it)}</d:getetag>") })
                }
                "calendar-multiget" in xml -> {
                    val hrefs = Regex("<d:href>([^<]+)</d:href>").findAll(xml).map { it.groupValues[1] }.toList()
                    val lines = hrefs.map { h -> colls[collOf(h) ?: ""]?.get(h)?.let { ok(h, "<d:getetag>${etag(h)}</d:getetag><cal:calendar-data>${esc(it.first)}</cal:calendar-data>") } ?: gone(h) }
                    ms(lines.joinToString("") + (if (rnd.nextInt(3) == 0) lines.lastOrNull().orEmpty() else ""))
                }
                else -> HttpResponse(400, emptyMap(), null, url)
            }
            "PUT" -> {
                collOf(path) ?: return HttpResponse(409, emptyMap(), null, url)
                val cur = etag(path)
                if (headers["If-None-Match"] == "*" && cur != null) return HttpResponse(412, emptyMap(), null, url)
                headers["If-Match"]?.let { if (it != cur) return HttpResponse(412, emptyMap(), null, url) }
                writes++
                put(path, String(body!!))
                // Some servers change what they were sent and give no ETag back.
                HttpResponse(if (cur == null) 201 else 204, if (rnd.nextInt(4) == 0) emptyMap() else mapOf("ETag" to etag(path)!!), null, url)
            }
            "DELETE" -> {
                val cur = etag(path) ?: return HttpResponse(404, emptyMap(), null, url)
                headers["If-Match"]?.let { if (it != cur) return HttpResponse(412, emptyMap(), null, url) }
                writes++
                delete(path)
                HttpResponse(204, emptyMap(), null, url)
            }
            "GET" -> etag(path)?.let { HttpResponse(200, mapOf("ETag" to it), colls[collOf(path)!!]!![path]!!.first.toByteArray(), url) } ?: HttpResponse(404, emptyMap(), null, url)
            else -> HttpResponse(405, emptyMap(), null, url)
        }
    }

    private fun read(ics: String) = IcsCodec.decode(ics, Sim.zone).series.single()
    private fun write(s: IcsSeries) = IcsCodec.encode(listOf(s))

    override fun change(rnd: Random, n: Int) {
        val coll = colls.keys.toList()[rnd.nextInt(2)]
        val items = colls[coll]!!
        val pick = items.keys.toList().takeIf { it.isNotEmpty() }?.let { it[rnd.nextInt(it.size)] }
        val series = items.filter { read(it.value.first).master.isRecurring }.keys.toList().takeIf { it.isNotEmpty() }?.let { it[rnd.nextInt(it.size)] }
        when (rnd.nextInt(9)) {
            0, 1, 2 -> put("${coll}r$n.ics", write(IcsSeries(Sim.event(0, "r$n", "R$n", Sim.day(rnd), rnd.nextBoolean()))))
            3, 4 -> pick?.let { p -> val s = read(items[p]!!.first); put(p, write(IcsSeries(s.master.copy(title = Sim.base(s.master.title) + " w$n"), s.overrides))) }
            5 -> pick?.let { delete(it) }
            6, 7 -> series?.let { p ->
                val (m, o) = read(items[p]!!.first)
                val occ = Expansion.occurrences(m.copy(id = 1), o, Sim.window, Sim.zone, Collection(id = 1, accountId = 0, source = SourceKind.LOCAL, name = "x", color = 0))
                    .takeIf { it.isNotEmpty() }?.let { it[rnd.nextInt(it.size)] }?.key?.occurrence ?: return
                val rid = m.start.withLocal(occ)
                val rest = o.filter { Expansion.wallInSeries(m, it.recurrenceId!!) != occ }
                if (rnd.nextInt(3) == 0) put(p, write(IcsSeries(m.copy(exdates = m.exdates + rid), rest)))
                else put(p, write(IcsSeries(m, rest + m.copy(title = Sim.base(m.title) + " p$n", rules = emptyList(), exdates = emptyList(), recurrenceId = rid, start = rid, end = rid.plus(m.duration)))))
            }
            8 -> pick?.let { p ->
                // Moved to the other collection, under the same name.
                val other = colls.keys.first { it != coll }
                val ics = items[p]!!.first
                delete(p)
                put(other + p.substringAfterLast('/'), ics)
            }
        }
    }

    override fun view(): View {
        val out = LinkedHashMap<String, Shown>()
        val dups = ArrayList<String>()
        colls.values.forEachIndexed { i, items -> Sim.show(items.values.map { Sim.numbered(read(it.first)) }, i, out, dups) }
        return View(out, dups)
    }
}

class CalDavSimTest {
    @Test fun manyRoundsAgree() = runBlocking {
        for (seed in 1L..4L) {
            val server = SimDav(Random(seed * 13 + 5))
            val s = Sim.store()
            val account = s.accountStore.addWithCalendars(SourceKind.CALDAV, "ana", "${server.host}/dav/", "ana", emptyMap()) { a ->
                server.colls.keys.map { Collection(accountId = a, source = SourceKind.CALDAV, name = it, color = 0, key = CollectionKeys.dav(server.host + it), remoteId = server.host + it) }
            }
            val engine = SyncEngine(s, com.wasimaster.wmcalendar.sync.Http { _, _ -> error("no") }, { Sim.zone }, { Sim.now }, davFor = { server })
            val colls = s.collections.value.filter { it.accountId == account }.sortedBy { it.remoteId }.map { it.id }
            Sim.run(seed, 40, s, colls, server, wholeOnly = true) { engine.sync(account) }
        }
    }
}
