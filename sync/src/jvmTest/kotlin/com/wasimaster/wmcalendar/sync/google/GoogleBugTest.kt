package com.wasimaster.wmcalendar.sync.google

import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmcalendar.sync.Http
import com.wasimaster.wmcalendar.sync.HttpResponse
import com.wasimaster.wmcalendar.sync.JdbcSql
import com.wasimaster.wmcalendar.sync.SyncEngine
import com.wasimaster.wmcalendar.sync.SyncProblem
import com.wasimaster.wmcalendar.sync.dav.DavHttp
import com.wasimaster.wmcalendar.sync.oauth.RestJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import java.net.URI
import java.net.URLDecoder
import java.util.Random
import kotlin.time.Instant

/** Google Calendar in memory, with switches for its bad days. */
private class MoodyGoogle : DavHttp {
    val events = LinkedHashMap<String, JsonObject>()
    private val changedAt = HashMap<String, Int>()
    var version = 0
    var forgetTokens = false
    var listFails: Pair<Int, String>? = null

    fun put(e: JsonObject) {
        version++
        val id = (e["id"] as JsonPrimitive).content
        events[id] = JsonObject(e + ("etag" to JsonPrimitive("\"e$version\"")))
        changedAt[id] = version
    }

    fun event(id: String, title: String, start: String, extra: Map<String, JsonElement> = emptyMap()) = JsonObject(buildJsonObject {
        put("id", id); put("iCalUID", "$id@google.com"); put("summary", title); put("status", "confirmed")
        put("start", buildJsonObject { put("dateTime", start); put("timeZone", "Asia/Dhaka") })
        put("end", buildJsonObject { put("dateTime", start.replace("T09", "T10")); put("timeZone", "Asia/Dhaka") })
    } + extra)

    override suspend fun request(method: String, url: String, headers: Map<String, String>, body: ByteArray?, contentType: String?): HttpResponse {
        val u = URI(url)
        val q = (u.rawQuery ?: "").split("&").filter { "=" in it }.associate { it.substringBefore("=") to URLDecoder.decode(it.substringAfter("="), "UTF-8") }
        return when {
            u.rawPath.startsWith("/calendar/v3/users/me/calendarList/") -> HttpResponse(200, emptyMap(), """{"defaultReminders":[]}""".toByteArray(), url)
            method == "GET" && u.rawPath == "/calendar/v3/calendars/primary/events" -> {
                val tok = q["syncToken"]?.toInt()
                if (tok != null && forgetTokens) return HttpResponse(410, emptyMap(), """{"error":{"code":410}}""".toByteArray(), url)
                listFails?.let { return HttpResponse(it.first, emptyMap(), it.second.toByteArray(), url) }
                val list = if (tok == null) events.values.filter { (it["status"] as JsonPrimitive).content != "cancelled" || it.containsKey("recurringEventId") }
                else events.filter { (changedAt[it.key] ?: 0) > tok }.values
                HttpResponse(200, emptyMap(), buildJsonObject { put("items", JsonArray(list.toList())); put("nextSyncToken", version.toString()) }.toString().toByteArray(), url)
            }
            else -> HttpResponse(404, emptyMap(), null, url)
        }
    }
}

class GoogleBugTest {
    private val zone = TimeZone.of("Asia/Dhaka")
    private val range = DayRange(LocalDate(2026, 11, 1), LocalDate(2027, 1, 31))
    private val now = Instant.parse("2026-11-23T03:00:00Z")

    private fun setup(g: DavHttp): Triple<CalendarStore, Long, SyncEngine> = runBlocking {
        val s = CalendarStore(JdbcSql(), clock = { now }, io = Dispatchers.Unconfined, today = { LocalDate(2026, 11, 23) })
        val acct = s.accountStore.addWithCalendars(SourceKind.GOOGLE, "ana@gmail.com", "", "ana@gmail.com", emptyMap()) { a ->
            listOf(Collection(accountId = a, source = SourceKind.GOOGLE, name = "Ana", color = 0, key = "google:ana@gmail.com", remoteId = "primary"))
        }
        Triple(s, acct, SyncEngine(s, Http { _, _ -> error("no") }, { zone }, { now }, restFor = { RestJson(g) { "token" } }))
    }

    /** Regression: a refusal with a JSON body (403, 400) read as "no events", and the full read then emptied the calendar. */
    @Test fun aRefusalDoesNotEmptyTheCalendar() = runBlocking {
        val g = MoodyGoogle()
        g.put(g.event("a", "Lunch", "2026-12-01T09:00:00+06:00"))
        val (s, acct, engine) = setup(g)
        assertTrue(engine.sync(acct).ok)
        g.forgetTokens = true
        g.listFails = 403 to """{"error":{"code":403,"message":"The user does not have access","errors":[{"reason":"forbidden"}]}}"""
        assertFalse(engine.sync(acct).ok)
        assertEquals(listOf("Lunch"), s.queryInstances(range, zone).map { it.title })
        g.listFails = 200 to "<html>captive portal</html>"
        assertFalse(engine.sync(acct).ok)
        assertEquals(listOf("Lunch"), s.queryInstances(range, zone).map { it.title })
    }

    /** Regression: an edit of the whole series, read by sync token, brought back the days cancelled before. */
    @Test fun aCancelledDayStaysCancelledWhenTheSeriesChanges() = runBlocking {
        val g = MoodyGoogle()
        g.put(g.event("w", "Standup", "2026-12-01T09:00:00+06:00", mapOf("recurrence" to buildJsonArray { add(JsonPrimitive("RRULE:FREQ=WEEKLY;COUNT=4")) })))
        val (s, acct, engine) = setup(g)
        assertTrue(engine.sync(acct).ok)
        g.put(buildJsonObject {
            put("id", "w_c"); put("status", "cancelled"); put("recurringEventId", "w")
            put("originalStartTime", buildJsonObject { put("dateTime", "2026-12-15T09:00:00+06:00"); put("timeZone", "Asia/Dhaka") })
        })
        assertTrue(engine.sync(acct).ok)
        assertEquals(listOf(1, 8, 22), s.queryInstances(range, zone).map { it.startDay.day })
        g.put(g.event("w", "Daily standup", "2026-12-01T09:00:00+06:00", mapOf("recurrence" to buildJsonArray { add(JsonPrimitive("RRULE:FREQ=WEEKLY;COUNT=4")) })))
        assertTrue(engine.sync(acct).ok)
        assertEquals(listOf(1 to "Daily standup", 8 to "Daily standup", 22 to "Daily standup"), s.queryInstances(range, zone).map { it.startDay.day to it.title })
    }

    /** Regression: a page token that never changes looped for ever. */
    @Test fun aRepeatedPageTokenEnds() = runBlocking {
        var n = 0
        val http = DavHttp { _, url, _, _, _ ->
            if (++n > 50) throw AssertionError("still paging after 50 requests")
            HttpResponse(200, emptyMap(), """{"items":[],"nextPageToken":"same"}""".toByteArray(), url)
        }
        try {
            GoogleApi(RestJson(http) { "t" }).events("primary", null)
            fail()
        } catch (e: SyncProblem) {
            assertEquals(SyncProblem.Kind.SERVER, e.kind)
        }
    }

    /** Regression: Google Tasks' list read an unreadable answer as an empty list, and the sync then deleted every task. */
    @Test fun anUnreadableTaskListIsAnError() = runBlocking {
        val http = DavHttp { _, url, _, _, _ -> HttpResponse(200, emptyMap(), "<html>".toByteArray(), url) }
        try {
            GoogleApi(RestJson(http) { "t" }).tasks("L")
            fail()
        } catch (e: SyncProblem) {
            assertEquals(SyncProblem.Kind.SERVER, e.kind)
        }
    }

    /** Google may send a wall time with its zone and no offset. */
    @Test fun aTimeWithoutAnOffsetIsReadInItsZone() {
        val t = GoogleCodec.time(Json.parseToJsonElement("""{"dateTime":"2026-12-01T09:00:00","timeZone":"Europe/Berlin"}""").jsonObject, zone)
        assertEquals(TimeSpec.Zoned(LocalDateTime(2026, 12, 1, 9, 0), TimeZone.of("Europe/Berlin")), t)
    }

    /** RFC 3339 needs the seconds; Java leaves ":00" out when they are zero. */
    @Test fun timesGoOutWithSeconds() {
        val i = Item(collectionId = 1, uid = "u", title = "x", start = TimeSpec.Zoned(LocalDateTime(2026, 12, 1, 9, 0), zone))
        val j = GoogleCodec.json(i, zone)
        val dt = (j["start"]!!.jsonObject["dateTime"] as JsonPrimitive).content
        assertEquals("2026-12-01T09:00:00+06:00", dt)
    }

    private fun mutate(e: JsonElement, rnd: Random, depth: Int = 0): JsonElement {
        fun junk(): JsonElement = when (rnd.nextInt(9)) {
            0 -> JsonNull; 1 -> JsonPrimitive(rnd.nextInt()); 2 -> JsonPrimitive(rnd.nextBoolean()); 3 -> buildJsonObject { }
            4 -> buildJsonArray { add(JsonPrimitive("x")) }; 5 -> JsonPrimitive("2026-13-45"); 6 -> JsonPrimitive("RRULE:FREQ=NOPE;BYDAY=ZZ")
            7 -> JsonPrimitive(""); else -> JsonPrimitive("2026-12-01T09:00:00")
        }
        return when (e) {
            is JsonObject -> JsonObject(e.mapValues { (_, v) -> if (rnd.nextInt(6) == 0) junk() else if (depth < 4) mutate(v, rnd, depth + 1) else v }.let { m ->
                if (rnd.nextInt(5) == 0 && m.isNotEmpty()) m - m.keys.elementAt(rnd.nextInt(m.size)) else m
            })
            is JsonArray -> JsonArray(e.map { if (rnd.nextInt(6) == 0) junk() else mutate(it, rnd, depth + 1) })
            else -> e
        }
    }

    /** Fuzz: whatever shape an event list comes in, reading it does not throw. */
    @Test fun mutatedEventsNeverCrashTheReader() {
        val g = MoodyGoogle()
        val base = listOf(
            g.event("a", "Timed", "2026-12-01T09:00:00+06:00", mapOf(
                "reminders" to Json.parseToJsonElement("""{"useDefault":false,"overrides":[{"method":"popup","minutes":10}]}"""),
                "attendees" to Json.parseToJsonElement("""[{"email":"x@y","responseStatus":"accepted","self":true}]"""),
                "organizer" to Json.parseToJsonElement("""{"email":"x@y"}"""), "colorId" to JsonPrimitive("3"), "sequence" to JsonPrimitive(2),
            )),
            Json.parseToJsonElement("""{"id":"d","summary":"All day","start":{"date":"2026-12-03"},"end":{"date":"2026-12-04"}}""").jsonObject,
            g.event("r", "Series", "2026-12-01T09:00:00+06:00", mapOf("recurrence" to Json.parseToJsonElement("""["RRULE:FREQ=WEEKLY;COUNT=4","EXDATE;TZID=Asia/Dhaka:20261208T090000"]"""))),
            g.event("r_1", "Moved", "2026-12-15T11:00:00+06:00", mapOf("recurringEventId" to JsonPrimitive("r"), "originalStartTime" to Json.parseToJsonElement("""{"dateTime":"2026-12-15T09:00:00+06:00"}"""))),
            Json.parseToJsonElement("""{"id":"r_2","status":"cancelled","recurringEventId":"r","originalStartTime":{"dateTime":"2026-12-22T09:00:00+06:00"}}""").jsonObject,
        )
        val rnd = Random(5545)
        repeat(1500) { n ->
            val list = base.map { mutate(it, rnd) }.filterIsInstance<JsonObject>()
            try {
                GoogleCodec.series(list, 1, zone, listOf(10))
                list.forEach { GoogleCodec.item(it, 1, zone, emptyList()) }
            } catch (e: Throwable) {
                throw AssertionError("case $n: ${e.javaClass.simpleName}: ${e.message}\n$list", e)
            }
        }
    }
}
