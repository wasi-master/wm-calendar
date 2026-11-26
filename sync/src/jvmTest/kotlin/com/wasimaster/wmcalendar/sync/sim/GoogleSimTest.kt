package com.wasimaster.wmcalendar.sync.sim

import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.sync.Http
import com.wasimaster.wmcalendar.sync.HttpResponse
import com.wasimaster.wmcalendar.sync.SyncEngine
import com.wasimaster.wmcalendar.sync.SyncProblem
import com.wasimaster.wmcalendar.sync.dav.DavHttp
import com.wasimaster.wmcalendar.sync.google.GoogleCodec
import com.wasimaster.wmcalendar.sync.oauth.OAuthClient
import com.wasimaster.wmcalendar.sync.oauth.RestJson
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI
import java.net.URLDecoder
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Random

/**
 * Google Calendar and its token endpoint held in memory: two calendars, sync tokens that it
 * forgets, small pages that may list an event twice, ETags, instances of a series as events of
 * their own, access tokens it can take back. With [faults] set, requests meet rate limits,
 * outages, lost connections and answers lost after the change was made.
 */
class SimGoogle(private val rnd: Random) : DavHttp, SimServer {
    val cals = linkedMapOf("c0" to LinkedHashMap<String, JsonObject>(), "c1" to LinkedHashMap())
    private val changedAt = HashMap<String, Int>()
    /** The copy of each event before its last change, which a listing may still send. */
    private val older = HashMap<String, JsonObject>()
    var version = 1
    var forgetBefore = 0
    override var faults = 0.0
    override var writes = 0
    /** Requests that fail as if the network dropped, for tests that need one failure in one place. */
    var failOn: ((String, String) -> Boolean)? = null
    /** Run as a listing is answered: for a change made here while a pull is under way. */
    var onList: (() -> Unit)? = null
    private var access = "none"
    private var issued = 0
    val log = ArrayList<String>()

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun key(cal: String, id: String) = "$cal/$id"

    fun touch(cal: String, o: JsonObject) {
        version++
        val id = o.str("id")!!
        cals[cal]!![id]?.let { older[key(cal, id)] = it }
        cals[cal]!![id] = JsonObject(o + ("etag" to JsonPrimitive("\"v$version\"")))
        changedAt[key(cal, id)] = version
    }

    private fun reply(code: Int, o: JsonObject? = null, headers: Map<String, String> = emptyMap()) =
        HttpResponse(code, headers + (o?.str("etag")?.let { mapOf("ETag" to it) } ?: emptyMap()), o?.toString()?.toByteArray(), "")

    private fun error(code: Int, reason: String) = reply(code, buildJsonObject { put("error", buildJsonObject { put("code", code); put("message", reason); put("errors", buildJsonArray { add(buildJsonObject { put("reason", reason) }) }) }) })

    override suspend fun request(method: String, url: String, headers: Map<String, String>, body: ByteArray?, contentType: String?): HttpResponse {
        log += "$method $url"
        failOn?.let { if (it(method, url)) throw SyncProblem("No connection", SyncProblem.Kind.NETWORK) }
        val token = url.startsWith("https://oauth2.googleapis.com/token")
        if (rnd.nextDouble() < faults) when (rnd.nextInt(7)) {
            0 -> return error(429, "rateLimitExceeded").copy(headers = mapOf("Retry-After" to "2"))
            1 -> return error(503, "backendError")
            2 -> if (!token) { access = "taken back"; return error(401, "authError") }
            3 -> throw SyncProblem("No connection", SyncProblem.Kind.NETWORK)
            4 -> { handle(method, url, headers, body); throw SyncProblem("Connection reset", SyncProblem.Kind.NETWORK) }
            5 -> forgetBefore = version + 1
            6 -> return error(403, "userRateLimitExceeded")
        }
        return handle(method, url, headers, body)
    }

    private fun handle(method: String, url: String, headers: Map<String, String>, body: ByteArray?): HttpResponse {
        if (url.startsWith("https://oauth2.googleapis.com/token")) {
            access = "a${++issued}"
            return HttpResponse(200, emptyMap(), """{"access_token":"$access","expires_in":3600}""".toByteArray(), url)
        }
        if (headers["Authorization"] != "Bearer $access") return error(401, "authError")
        val u = URI(url)
        val parts = u.rawPath.split("/").map { URLDecoder.decode(it, "UTF-8") }
        val q = (u.rawQuery ?: "").split("&").filter { "=" in it }.associate { it.substringBefore("=") to URLDecoder.decode(it.substringAfter("="), "UTF-8") }
        val json = body?.let { Json.parseToJsonElement(String(it)).jsonObject }
        // /calendar/v3/users/me/calendarList/{cal}
        if (parts.getOrNull(5) == "calendarList") return reply(200, buildJsonObject {
            put("defaultReminders", buildJsonArray { add(buildJsonObject { put("method", "popup"); put("minutes", 30) }) })
        })
        // /calendar/v3/calendars/{cal}/events[/{id}[/instances]]
        val cal = parts.getOrNull(4)?.takeIf { it in cals } ?: return error(404, "notFound")
        val events = cals[cal]!!
        val id = parts.getOrNull(6)
        return when {
            method == "GET" && id == null -> { onList?.invoke(); list(cal, q) }
            method == "GET" && parts.size == 7 -> events[id]?.let { reply(200, it) } ?: error(404, "notFound")
            method == "GET" && parts.getOrNull(7) == "instances" -> {
                val master = events[id] ?: return error(404, "notFound")
                val iid = "${master.str("id")}_" + stamp(q["originalStart"]!!)
                reply(200, buildJsonObject { put("items", buildJsonArray { add(buildJsonObject { put("id", iid) }) }) })
            }
            method == "POST" && id == null -> {
                val o = json!!
                val nid = o.str("id")!!
                if (nid in events) return error(409, "duplicate")
                // Instances share their series' iCalUID: only another event (a series or a one-off) clashes.
                if (events.values.any { it.str("status") != "cancelled" && it.str("recurringEventId") == null && it.str("iCalUID") == o.str("iCalUID") }) return error(409, "duplicate")
                writes++
                touch(cal, JsonObject(o + ("status" to (o["status"] ?: JsonPrimitive("confirmed")))))
                reply(200, events[nid])
            }
            method == "PATCH" && id != null -> {
                var cur = events[id]
                if (cur == null) {
                    // An instance not changed before: it comes into being as an exception of its series.
                    val master = events[id.substringBeforeLast("_")]?.takeIf { "_" in id } ?: return error(404, "notFound")
                    cur = JsonObject(master - "recurrence" - "etag" + ("id" to JsonPrimitive(id)) + ("recurringEventId" to master["id"]!!))
                } else headers["If-Match"]?.let { if (it != cur.str("etag")) return error(412, "conditionNotMet") }
                writes++
                touch(cal, JsonObject(cur + json!!))
                if (cur.str("recurringEventId") == null) cancelSkipped(cal, id)
                reply(200, events[id])
            }
            method == "DELETE" && id != null -> {
                val cur = events[id] ?: return error(404, "notFound")
                if (cur.str("status") == "cancelled") return error(410, "deleted")
                writes++
                remove(cal, id)
                reply(204)
            }
            else -> error(400, "badRequest")
        }
    }

    private fun stamp(rfc: String) = OffsetDateTime.parse(rfc).withOffsetSameInstant(ZoneOffset.UTC).format(DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'"))

    /** Deleting an event: it stays as cancelled, and so do a series' changed instances. */
    fun remove(cal: String, id: String) {
        val events = cals[cal]!!
        touch(cal, JsonObject(events[id]!! + ("status" to JsonPrimitive("cancelled"))))
        for (e in events.values.toList()) if (e.str("recurringEventId") == id && e.str("status") != "cancelled") touch(cal, JsonObject(e + ("status" to JsonPrimitive("cancelled"))))
    }

    /** A series' EXDATE cancels the changed instance on that day. */
    private fun cancelSkipped(cal: String, id: String) {
        val events = cals[cal]!!
        val m = GoogleCodec.item(events[id]!!, 0, Sim.zone, emptyList()) ?: return
        val skipped = m.exdates.map { it.instant(Sim.zone) }.toSet()
        for (e in events.values.toList()) {
            if (e.str("recurringEventId") != id || e.str("status") == "cancelled") continue
            val rid = GoogleCodec.time(e["originalStartTime"] as? JsonObject, Sim.zone) ?: continue
            if (rid.instant(Sim.zone) in skipped) touch(cal, JsonObject(e + ("status" to JsonPrimitive("cancelled"))))
        }
    }

    private fun list(cal: String, q: Map<String, String>): HttpResponse {
        q["iCalUID"]?.let { uid -> return reply(200, buildJsonObject { put("items", JsonArray(cals[cal]!!.values.filter { it.str("iCalUID") == uid && it.str("recurringEventId") == null })) }) }
        val tok = q["syncToken"]?.toInt()
        if (tok != null && tok < forgetBefore) return error(410, "fullSyncRequired")
        val events = cals[cal]!!
        val items = ArrayList<JsonObject>()
        for ((id, e) in events) {
            val changed = changedAt[key(cal, id)] ?: 0
            if (tok == null && e.str("status") == "cancelled" && e.str("recurringEventId") == null) continue
            if (tok != null && changed <= tok) continue
            // The copy from before the last change, listed first: a listing taken while the event changed.
            // Decided by the listing, not per page, so the pages of one listing line up.
            older[key(cal, id)]?.let { if (Math.floorMod(id.hashCode() + (tok ?: 0) + version, 4) == 0) items += it }
            items += e
        }
        val from = q["pageToken"]?.toInt() ?: 0
        val to = minOf(items.size, from + 3)
        val page = items.subList(from, to).toMutableList()
        // An event sent again on the next page.
        if (from > 0 && rnd.nextInt(3) == 0 && items[from - 1] === events[items[from - 1].str("id")]) page += items[from - 1]
        return reply(200, buildJsonObject {
            put("items", JsonArray(page))
            if (to < items.size) put("nextPageToken", to.toString()) else put("nextSyncToken", version.toString())
        })
    }

    fun masters(cal: String) = cals[cal]!!.values.filter { it.str("recurringEventId") == null && it.str("status") != "cancelled" }

    private fun timed(day: kotlinx.datetime.LocalDate, h: Int) = buildJsonObject { put("dateTime", "${day}T%02d:00:00+06:00".format(h)); put("timeZone", "Asia/Dhaka") }

    override fun change(rnd: Random, n: Int) {
        val cal = if (rnd.nextBoolean()) "c0" else "c1"
        val ms = masters(cal)
        val pick = ms.takeIf { it.isNotEmpty() }?.let { it[rnd.nextInt(it.size)] }
        val series = ms.filter { it["recurrence"] != null }.takeIf { it.isNotEmpty() }?.let { it[rnd.nextInt(it.size)] }
        when (rnd.nextInt(9)) {
            0, 1, 2 -> {
                val day = Sim.day(rnd)
                touch(cal, buildJsonObject {
                    put("id", "r$n"); put("iCalUID", "r$n@google.com"); put("summary", "R$n"); put("status", "confirmed")
                    put("start", timed(day, 9)); put("end", timed(day, 10))
                    if (rnd.nextBoolean()) put("recurrence", buildJsonArray { add(JsonPrimitive("RRULE:FREQ=WEEKLY;COUNT=5")) })
                })
            }
            3, 4 -> pick?.let { touch(cal, JsonObject(it + ("summary" to JsonPrimitive(Sim.base(it.str("summary")!!) + " w$n")))) }
            5 -> pick?.let { remove(cal, it.str("id")!!) }
            6, 7 -> series?.let { m ->
                val start = OffsetDateTime.parse((m["start"] as JsonObject).str("dateTime")!!).plusWeeks(rnd.nextInt(5).toLong())
                val skipped = GoogleCodec.item(m, 0, Sim.zone, emptyList())!!.exdates.map { it.instant(Sim.zone) }
                if (kotlin.time.Instant.fromEpochSeconds(start.toEpochSecond(), start.nano) in skipped) return
                val iid = m.str("id") + "_" + stamp(start.toString())
                val cur = cals[cal]!![iid]
                if (cur?.str("status") == "cancelled") return
                val at = buildJsonObject { put("dateTime", start.toString()); put("timeZone", "Asia/Dhaka") }
                touch(cal, JsonObject((cur ?: JsonObject(m - "recurrence" - "etag")) + mapOf(
                    "id" to JsonPrimitive(iid), "recurringEventId" to m["id"]!!, "originalStartTime" to at,
                    "start" to at, "end" to buildJsonObject { put("dateTime", start.plusHours(1).toString()); put("timeZone", "Asia/Dhaka") },
                    "summary" to JsonPrimitive(Sim.base(m.str("summary")!!) + " p$n"),
                    "status" to JsonPrimitive(if (rnd.nextInt(3) == 0) "cancelled" else "confirmed"),
                )))
            }
            8 -> pick?.takeIf { it["recurrence"] == null }?.let { e ->
                // Moved to the other calendar: cancelled here, the same event there.
                val other = if (cal == "c0") "c1" else "c0"
                remove(cal, e.str("id")!!)
                touch(other, JsonObject(e - "etag"))
            }
        }
    }

    override fun view(): View {
        val out = LinkedHashMap<String, Shown>()
        val dups = ArrayList<String>()
        cals.values.forEachIndexed { i, events ->
            Sim.show(GoogleCodec.series(events.values.toList(), 0, Sim.zone, listOf(30)).map(Sim::numbered), i, out, dups)
        }
        return View(out, dups)
    }
}

class GoogleSimTest {
    private class Setup(val s: CalendarStore, val server: SimGoogle, val account: Long, val colls: List<Long>, val engine: SyncEngine)

    private fun setup(seed: Long): Setup = runBlocking {
        val server = SimGoogle(Random(seed * 31 + 7))
        val s = Sim.store()
        val account = s.accountStore.addWithCalendars(SourceKind.GOOGLE, "ana@gmail.com", "", "ana@gmail.com", emptyMap()) { a ->
            listOf("c0", "c1").map { Collection(accountId = a, source = SourceKind.GOOGLE, name = it, color = 0, key = "google:$it", remoteId = it) }
        }
        // The clock stands still: a token is only fetched again when one is refused.
        val oauth = OAuthClient(server, OAuthClient.GOOGLE, "client", clock = { 0L })
        val engine = SyncEngine(s, Http { _, _ -> error("no") }, { Sim.zone }, { Sim.now }, restFor = { RestJson(server) { oauth.access("refresh") } })
        Setup(s, server, account, s.collections.value.filter { it.accountId == account }.sortedBy { it.remoteId }.map { it.id }, engine)
    }

    @Test fun manyRoundsAgree() = runBlocking {
        for (seed in 1L..4L) {
            val t = setup(seed)
            Sim.run(seed, 40, t.s, t.colls, t.server, wholeOnly = false) { t.engine.sync(t.account) }
        }
    }
}
