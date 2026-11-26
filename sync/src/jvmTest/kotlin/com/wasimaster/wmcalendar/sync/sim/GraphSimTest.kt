package com.wasimaster.wmcalendar.sync.sim

import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.Expansion
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmcalendar.engine.ics.IcsSeries
import com.wasimaster.wmcalendar.sync.Http
import com.wasimaster.wmcalendar.sync.HttpResponse
import com.wasimaster.wmcalendar.sync.SyncEngine
import com.wasimaster.wmcalendar.sync.SyncProblem
import com.wasimaster.wmcalendar.sync.dav.DavHttp
import com.wasimaster.wmcalendar.sync.graph.GraphApi
import com.wasimaster.wmcalendar.sync.graph.GraphSync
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
import com.wasimaster.wmsuite.time.atTime
import com.wasimaster.wmsuite.time.between
import com.wasimaster.wmsuite.time.minusDays
import com.wasimaster.wmsuite.time.plus
import com.wasimaster.wmsuite.time.plusDays
import com.wasimaster.wmsuite.time.toLocalDate
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toKotlinLocalDateTime
import kotlinx.datetime.toLocalDateTime
import org.junit.Test
import java.net.URI
import java.net.URLDecoder
import java.util.Random
import kotlin.time.Duration

/** A wall time as ISO text, seconds optional, as java.time reads it. */
private fun wall(s: String): LocalDateTime = java.time.LocalDateTime.parse(s).toKotlinLocalDateTime()

/** [t], a wall time in UTC, as the wall time it is in [z]. */
private fun fromUtc(t: LocalDateTime, z: TimeZone): LocalDateTime = t.toInstant(TimeZone.UTC).toLocalDateTime(z)

/**
 * Microsoft Graph and its token endpoint held in memory: two calendars of events and series,
 * the occurrences of a series listed by /instances (changed ones as exceptions, deleted ones
 * left out), pages joined by @odata.nextLink that may send an event twice, and transactionId
 * on create. With [faults] set, requests meet throttling, outages, refused tokens and lost answers.
 */
class SimGraph(private val rnd: Random) : DavHttp, SimServer {
    private val base = "https://graph.microsoft.com/v1.0"
    val cals = linkedMapOf("g0" to LinkedHashMap<String, JsonObject>(), "g1" to LinkedHashMap())
    /** A series' changed occurrences and deleted ones, by original start in UTC. */
    val exceptions = HashMap<String, LinkedHashMap<LocalDateTime, JsonObject>>()
    val cancelled = HashMap<String, MutableSet<LocalDateTime>>()
    private var version = 1
    private var ids = 0
    override var faults = 0.0
    override var writes = 0
    /** Requests that fail as if the network dropped, for tests that need one failure in one place. */
    var failOn: ((String, String) -> Boolean)? = null
    /** Requests that are carried out and then fail, their answer lost. */
    var loseAnswerOn: ((String, String) -> Boolean)? = null
    private var access = "none"
    private var issued = 0
    /** Reads Graph's JSON the way the app does, for listing occurrences and for [view]. */
    private val reader = GraphSync(Sim.store(), GraphApi(RestJson(this) { "" }), Sim.zone)
    private val nowhere = Collection(id = 1, accountId = 0, source = SourceKind.LOCAL, name = "x", color = 0)

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun reply(code: Int, o: JsonObject? = null) = HttpResponse(code, emptyMap(), o?.toString()?.toByteArray(), "")
    private fun error(code: Int, what: String) = reply(code, buildJsonObject { put("error", buildJsonObject { put("code", what); put("message", what) }) })

    private fun calOf(id: String) = cals.entries.firstOrNull { id in it.value }?.key

    private fun bump(cal: String, id: String) {
        val e = cals[cal]!![id] ?: return
        cals[cal]!![id] = JsonObject(e + ("changeKey" to JsonPrimitive("ck${++version}")))
        touched[id] = ++tick
    }

    /** When each event (or one of a series' occurrences) last changed, and events deleted, for calendarView/delta. */
    private var tick = 0
    private val touched = HashMap<String, Int>()
    private val gone = HashMap<String, Pair<String, Int>>()
    /** Whether a changed or deleted occurrence also changes its series' own row (changeKey): Outlook does not always. */
    var bumpsMaster: (Random) -> Boolean = { it.nextBoolean() }

    /** One of series [mid]'s occurrences changed or went. */
    private fun occurrenceChanged(cal: String, mid: String) {
        touched[mid] = ++tick
        if (bumpsMaster(rnd)) bump(cal, mid)
    }

    /** me/calendars/{cal}/calendarView/delta: what changed in [from, to) since tick [since] (everything when -1), paged, then a deltaLink. */
    private fun delta(cal: String, url: String): HttpResponse {
        val q = (URI(url).rawQuery ?: "").split("&").filter { "=" in it }.associate { it.substringBefore("=") to URLDecoder.decode(it.substringAfter("="), "UTF-8") }
        val (since, from, to) = q["\$deltatoken"]?.split("_")?.let { Triple(it[0].toInt(), LocalDate.parse(it[1]), LocalDate.parse(it[2])) }
            ?: Triple(-1, LocalDate.parse(q["startDateTime"]!!.take(10)), LocalDate.parse(q["endDateTime"]!!.take(10)))
        val events = cals[cal] ?: return error(404, "ErrorItemNotFound")
        val items = ArrayList<JsonObject>()
        for ((id, e) in events) {
            if ((touched[id] ?: 0) <= since) continue
            if (e.str("type") == "seriesMaster") {
                items += instances(id, from, to)
                // Its deleted occurrences, as removed.
                for (t in cancelled[id].orEmpty()) if (t.toLocalDate() in from..to) items += buildJsonObject { put("id", instanceId(id, t)); put("@removed", buildJsonObject { put("reason", "deleted") }) }
            }
            else if (start(e).toLocalDate() in from..to) items += e
        }
        for ((id, at) in gone) if (at.first == cal && at.second > since) items += buildJsonObject { put("id", id); put("@removed", buildJsonObject { put("reason", "deleted") }) }
        val now = q["t"]?.toInt() ?: tick
        val skip = q["\$skiptoken"]?.toInt() ?: 0
        val end = minOf(items.size, skip + 4)
        val token = "${since}_${from}_$to"
        return reply(200, buildJsonObject {
            put("value", JsonArray(items.subList(skip, end)))
            if (end < items.size) put("@odata.nextLink", "$base/me/calendars/$cal/calendarView/delta?\$deltatoken=$token&\$skiptoken=$end&t=$now")
            else put("@odata.deltaLink", "$base/me/calendars/$cal/calendarView/delta?\$deltatoken=${now}_${from}_$to")
        })
    }

    private fun utc(t: LocalDateTime) = "%04d-%02d-%02dT%02d:%02d:%02d".format(t.year, t.month.ordinal + 1, t.day, t.hour, t.minute, t.second) + ".0000000"

    /** A start or end as a client sends it, in UTC as Graph keeps it. */
    private fun toUtc(o: JsonObject): JsonObject {
        val z = o.str("timeZone")?.let { runCatching { TimeZone.of(it) }.getOrNull() } ?: TimeZone.UTC
        val t = wall(o.str("dateTime")!!.take(19)).toInstant(z).toLocalDateTime(TimeZone.UTC)
        return buildJsonObject { put("dateTime", utc(t)); put("timeZone", "UTC") }
    }

    private fun merged(cur: JsonObject, body: JsonObject): JsonObject {
        val m = LinkedHashMap(cur)
        for ((k, v) in body) m[k] = if ((k == "start" || k == "end") && v is JsonObject) toUtc(v) else v
        (body["start"] as? JsonObject)?.str("timeZone")?.let { m["originalStartTimeZone"] = JsonPrimitive(it); m["originalEndTimeZone"] = JsonPrimitive(it) }
        return JsonObject(m)
    }

    private fun start(e: JsonObject) = wall((e["start"] as JsonObject).str("dateTime")!!.take(19))

    /** Every occurrence of series [id] in [from, to), as /instances lists them. */
    fun instances(id: String, from: LocalDate, to: LocalDate): List<JsonObject> {
        val m = cals[calOf(id) ?: return emptyList()]!![id]!!
        val item = reader.item(m, 1) ?: return emptyList()
        val length = Duration.between(start(m), wall((m["end"] as JsonObject).str("dateTime")!!.take(19)))
        return Expansion.occurrences(item.copy(id = 1), emptyList(), DayRange(from, to.minusDays(1)), TimeZone.UTC, nowhere).mapNotNull { i ->
            val t = i.start.toLocalDateTime(TimeZone.UTC)
            if (t in cancelled[id].orEmpty()) return@mapNotNull null
            exceptions[id]?.get(t) ?: buildJsonObject {
                put("id", instanceId(id, t)); put("type", "occurrence"); put("seriesMasterId", id); put("iCalUId", m["iCalUId"]!!)
                put("subject", m["subject"]!!); put("originalStart", utc(t) + "Z")
                put("originalStartTimeZone", m["originalStartTimeZone"]!!)
                put("start", buildJsonObject { put("dateTime", utc(t)); put("timeZone", "UTC") })
                put("end", buildJsonObject { put("dateTime", utc(t.plus(length))); put("timeZone", "UTC") })
            }
        }
    }

    private fun instanceId(id: String, t: LocalDateTime) = id + "_" + "%04d%02d%02d%02d%02d".format(t.year, t.month.ordinal + 1, t.day, t.hour, t.minute)

    /** The series and original start an instance id names, if that occurrence is there. */
    private fun occurrence(iid: String): Pair<String, LocalDateTime>? {
        val mid = iid.substringBeforeLast("_").takeIf { "_" in iid && calOf(it) != null } ?: return null
        val t = runCatching { java.time.LocalDateTime.parse(iid.substringAfterLast("_"), java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmm")).toKotlinLocalDateTime() }.getOrNull() ?: return null
        if (t in cancelled[mid].orEmpty()) return null
        return mid to t
    }

    /** Every request, for tests that count what a round asked for. */
    val log = ArrayList<String>()
    /** Run as a calendar's events are listed: for a change made here while a pull is under way. */
    var onList: (() -> Unit)? = null

    override suspend fun request(method: String, url: String, headers: Map<String, String>, body: ByteArray?, contentType: String?): HttpResponse {
        log += "$method $url"
        failOn?.let { if (it(method, url)) throw SyncProblem("No connection", SyncProblem.Kind.NETWORK) }
        loseAnswerOn?.let { if (it(method, url)) { handle(method, url, headers, body); throw SyncProblem("Connection reset", SyncProblem.Kind.NETWORK) } }
        val token = url.startsWith("https://login.microsoftonline.com/")
        if (rnd.nextDouble() < faults) when (rnd.nextInt(6)) {
            0 -> return error(429, "TooManyRequests").copy(headers = mapOf("Retry-After" to "3"))
            1 -> return error(503, "ServiceNotAvailable")
            2 -> if (!token) { access = "taken back"; return error(401, "InvalidAuthenticationToken") }
            3 -> throw SyncProblem("No connection", SyncProblem.Kind.NETWORK)
            4 -> { handle(method, url, headers, body); throw SyncProblem("Connection reset", SyncProblem.Kind.NETWORK) }
            5 -> return error(504, "GatewayTimeout")
        }
        return handle(method, url, headers, body)
    }

    private fun page(all: List<JsonObject>, url: String, size: Int): HttpResponse {
        val u = URI(url)
        val q = (u.rawQuery ?: "").split("&").filter { "=" in it }.associate { it.substringBefore("=") to URLDecoder.decode(it.substringAfter("="), "UTF-8") }
        val from = q["\$skiptoken"]?.toInt() ?: 0
        val to = minOf(all.size, from + size)
        val items = all.subList(from, to).toMutableList()
        // An event sent again on the next page.
        if (from > 0 && rnd.nextInt(3) == 0) items += all[from - 1]
        val rest = (u.rawQuery ?: "").split("&").filter { !it.startsWith("\$skiptoken=") && it.isNotEmpty() }
        return reply(200, buildJsonObject {
            put("value", JsonArray(items))
            if (to < all.size) put("@odata.nextLink", "https://" + u.host + u.rawPath + "?" + (rest + "\$skiptoken=$to").joinToString("&"))
        })
    }

    private fun handle(method: String, url: String, headers: Map<String, String>, body: ByteArray?): HttpResponse {
        if (url.startsWith("https://login.microsoftonline.com/")) {
            access = "a${++issued}"
            return HttpResponse(200, emptyMap(), """{"access_token":"$access","refresh_token":"r$issued","expires_in":3600}""".toByteArray(), url)
        }
        if (headers["Authorization"] != "Bearer $access") return error(401, "InvalidAuthenticationToken")
        val u = URI(url)
        val parts = u.rawPath.removePrefix("/v1.0/").split("/").map { URLDecoder.decode(it, "UTF-8") }
        val json = body?.let { Json.parseToJsonElement(String(it)).jsonObject }
        return when {
            // me/calendars/{cal}/calendarView/delta
            method == "GET" && parts.size == 5 && parts[3] == "calendarView" && parts[4] == "delta" -> delta(parts[2], url)
            // me/calendars/{cal}/events
            // me/calendars/{cal}/events?$filter=iCalUId eq '...'
            method == "GET" && parts.size == 4 && parts[1] == "calendars" && "\$filter=" in (u.rawQuery ?: "") -> {
                val q = URLDecoder.decode((u.rawQuery ?: "").substringAfter("\$filter=").substringBefore("&"), "UTF-8")
                val uid = Regex("iCalUId eq '(.*)'").find(q)!!.groupValues[1].replace("''", "'")
                page(cals[parts[2]]?.values?.filter { it.str("iCalUId") == uid } ?: return error(404, "ErrorItemNotFound"), url, 3)
            }
            method == "GET" && parts.size == 4 && parts[1] == "calendars" -> onList?.invoke().let { page(cals[parts[2]]?.values?.toList() ?: return error(404, "ErrorItemNotFound"), url, 3) }
            // me/events?$filter=iCalUId eq '...'
            method == "GET" && parts.size == 2 && parts[1] == "events" -> {
                val q = URLDecoder.decode((u.rawQuery ?: "").substringAfter("\$filter=").substringBefore("&"), "UTF-8")
                val uid = Regex("iCalUId eq '(.*)'").find(q)!!.groupValues[1].replace("''", "'")
                page(cals.values.flatMap { it.values }.filter { it.str("iCalUId") == uid }, url, 3)
            }
            // me/events/{id}/instances
            method == "GET" && parts.size == 4 && parts[3] == "instances" -> {
                if (calOf(parts[2]) == null) return error(404, "ErrorItemNotFound")
                val q = (u.rawQuery ?: "").split("&").associate { it.substringBefore("=") to URLDecoder.decode(it.substringAfter("="), "UTF-8") }
                page(instances(parts[2], LocalDate.parse(q["startDateTime"]!!.take(10)), LocalDate.parse(q["endDateTime"]!!.take(10))), url, 4)
            }
            method == "POST" && parts.size == 4 && parts[1] == "calendars" -> {
                val events = cals[parts[2]] ?: return error(404, "ErrorItemNotFound")
                // The same create sent again (its answer was lost) makes nothing new.
                json!!.str("transactionId")?.let { t -> events.values.firstOrNull { it.str("transactionId") == t }?.let { return reply(201, it) } }
                writes++
                val id = "AAM${++ids}"
                val e = merged(buildJsonObject {
                    put("id", id); put("iCalUId", "0400000082$ids"); put("type", if (json["recurrence"] is JsonObject) "seriesMaster" else "singleInstance")
                }, json)
                events[id] = e
                bump(parts[2], id)
                reply(201, events[id])
            }
            method == "PATCH" && parts.size == 3 && parts[1] == "events" -> {
                val id = parts[2]
                writes++
                calOf(id)?.let { cal ->
                    cals[cal]!![id] = merged(cals[cal]!![id]!!, json!!)
                    bump(cal, id)
                    return reply(200, cals[cal]!![id])
                }
                val (mid, t) = occurrence(id) ?: return error(404, "ErrorItemNotFound").also { writes-- }
                val cur = exceptions[mid]?.get(t) ?: instances(mid, t.toLocalDate(), t.toLocalDate().plusDays(1)).first { it.str("id") == id }
                val e = merged(cur, JsonObject(json!! - "recurrence")) + ("type" to JsonPrimitive("exception"))
                exceptions.getOrPut(mid) { LinkedHashMap() }[t] = JsonObject(e)
                occurrenceChanged(calOf(mid)!!, mid)
                reply(200, JsonObject(e))
            }
            method == "DELETE" && parts.size == 3 && parts[1] == "events" -> {
                val id = parts[2]
                calOf(id)?.let { cal -> writes++; remove(cal, id); return reply(204) }
                val (mid, t) = occurrence(id) ?: return error(404, "ErrorItemNotFound")
                writes++
                cancel(mid, t)
                reply(204)
            }
            else -> error(400, "BadRequest")
        }
    }

    fun remove(cal: String, id: String) {
        cals[cal]!!.remove(id); exceptions.remove(id); cancelled.remove(id)
        touched.remove(id); gone[id] = cal to ++tick
    }

    fun cancel(mid: String, t: LocalDateTime) {
        exceptions[mid]?.remove(t)
        cancelled.getOrPut(mid) { HashSet() } += t
        occurrenceChanged(calOf(mid)!!, mid)
    }

    /** Occurrence [t] of series [mid] changed on Outlook, as another device would. */
    fun except(mid: String, t: LocalDateTime, e: JsonObject) {
        exceptions.getOrPut(mid) { LinkedHashMap() }[t] = e
        occurrenceChanged(calOf(mid)!!, mid)
    }

    private fun timed(day: LocalDate, h: Int) = buildJsonObject { put("dateTime", utc(day.atTime(h, 0).toInstant(Sim.zone).toLocalDateTime(TimeZone.UTC))); put("timeZone", "UTC") }

    override fun change(rnd: Random, n: Int) {
        val cal = if (rnd.nextBoolean()) "g0" else "g1"
        val events = cals[cal]!!
        val pick = events.values.toList().takeIf { it.isNotEmpty() }?.let { it[rnd.nextInt(it.size)] }
        val series = events.values.filter { it.str("type") == "seriesMaster" }.takeIf { it.isNotEmpty() }?.let { it[rnd.nextInt(it.size)] }
        when (rnd.nextInt(9)) {
            0, 1, 2 -> {
                val day = Sim.day(rnd)
                val weekly = rnd.nextBoolean()
                val id = "AAMr$n"
                events[id] = buildJsonObject {
                    put("id", id); put("iCalUId", "ical-r$n"); put("subject", "R$n"); put("type", if (weekly) "seriesMaster" else "singleInstance")
                    put("isAllDay", false); put("originalStartTimeZone", "Asia/Dhaka"); put("originalEndTimeZone", "Asia/Dhaka")
                    put("start", timed(day, 9)); put("end", timed(day, 10))
                    if (weekly) put("recurrence", buildJsonObject {
                        put("pattern", buildJsonObject { put("type", "weekly"); put("interval", 1); put("daysOfWeek", buildJsonArray { add(JsonPrimitive(day.dayOfWeek.name.lowercase())) }) })
                        put("range", buildJsonObject { put("type", "numbered"); put("numberOfOccurrences", 5); put("startDate", day.toString()); put("recurrenceTimeZone", "Asia/Dhaka") })
                    })
                }
                bump(cal, id)
            }
            3, 4 -> pick?.let { events[it.str("id")!!] = JsonObject(it + ("subject" to JsonPrimitive(Sim.base(it.str("subject")!!) + " w$n"))); bump(cal, it.str("id")!!) }
            5 -> pick?.let { remove(cal, it.str("id")!!) }
            6, 7 -> series?.let { m ->
                val mid = m.str("id")!!
                val occ = instances(mid, Sim.today, Sim.today.plusDays(200)).takeIf { it.isNotEmpty() } ?: return
                val i = occ[rnd.nextInt(occ.size)]
                val t = wall(i.str("originalStart")!!.take(19))
                if (rnd.nextInt(3) == 0) cancel(mid, t)
                else except(mid, t, JsonObject(i + mapOf("type" to JsonPrimitive("exception"), "subject" to JsonPrimitive(Sim.base(m.str("subject")!!) + " p$n"))))
            }
            8 -> pick?.takeIf { it.str("type") == "singleInstance" }?.let { e ->
                // Moved to the other calendar: Outlook gives it a new id there.
                val other = if (cal == "g0") "g1" else "g0"
                remove(cal, e.str("id")!!)
                val id = "AAMm$n"
                cals[other]!![id] = JsonObject(e + ("id" to JsonPrimitive(id)))
                bump(other, id)
            }
        }
    }

    /** Calendar [cal]'s series as the app reads them: each master with its exceptions and its deleted days. */
    fun series(cal: String): List<IcsSeries> = cals[cal]!!.values.mapNotNull { e ->
        val m = reader.item(e, 0) ?: return@mapNotNull null
        val id = e.str("id")!!
        val z = (m.start as? TimeSpec.Zoned)?.zone ?: Sim.zone
        val skipped = cancelled[id].orEmpty().map { if (m.isAllDay) TimeSpec.AllDay(it.toLocalDate()) else TimeSpec.Zoned(fromUtc(it, z), z) }
        IcsSeries(m.copy(exdates = skipped), exceptions[id].orEmpty().values.mapNotNull { x -> reader.item(x, 0)?.copy(uid = m.uid) })
    }

    override fun view(): View {
        val out = LinkedHashMap<String, Shown>()
        val dups = ArrayList<String>()
        cals.values.forEachIndexed { i, events ->
            val series = events.values.mapNotNull { e ->
                val m = reader.item(e, 0) ?: return@mapNotNull null
                val id = e.str("id")!!
                val z = (m.start as? TimeSpec.Zoned)?.zone ?: Sim.zone
                val skipped = cancelled[id].orEmpty().map { TimeSpec.Zoned(fromUtc(it, z), z) }
                IcsSeries(m.copy(exdates = skipped), exceptions[id].orEmpty().values.mapNotNull { x -> reader.item(x, 0)?.copy(uid = m.uid) })
            }
            Sim.show(series.map(Sim::numbered), i, out, dups)
        }
        return View(out, dups)
    }
}

class GraphSimTest {
    @Test fun manyRoundsAgree() = runBlocking {
        for (seed in 1L..4L) {
            val server = SimGraph(Random(seed * 17 + 3))
            val s: CalendarStore = Sim.store()
            val account = s.accountStore.addWithCalendars(SourceKind.MSGRAPH, "ana@outlook.com", "", "ana@outlook.com", emptyMap()) { a ->
                listOf("g0", "g1").map { Collection(accountId = a, source = SourceKind.MSGRAPH, name = it, color = 0, key = "graph:$it", remoteId = it) }
            }
            var refresh = "r0"
            val oauth = OAuthClient(server, OAuthClient.MICROSOFT, "client", clock = { 0L })
            val engine = SyncEngine(s, Http { _, _ -> error("no") }, { Sim.zone }, { Sim.now }, restFor = { RestJson(server) { oauth.access(refresh) { refresh = it } } })
            val colls = s.collections.value.filter { it.accountId == account }.sortedBy { it.remoteId }.map { it.id }
            Sim.run(seed, 40, s, colls, server, wholeOnly = false) { engine.sync(account) }
        }
    }
}
