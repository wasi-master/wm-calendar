package com.wasimaster.wmcalendar.sync.google

import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.EditScope
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.sync.Http
import com.wasimaster.wmcalendar.sync.HttpResponse
import com.wasimaster.wmcalendar.sync.JdbcSql
import com.wasimaster.wmcalendar.sync.SyncEngine
import com.wasimaster.wmcalendar.sync.dav.DavHttp
import com.wasimaster.wmcalendar.sync.graph.GraphRecurrence
import com.wasimaster.wmcalendar.sync.oauth.OAuthClient
import com.wasimaster.wmcalendar.sync.oauth.Pkce
import com.wasimaster.wmcalendar.sync.oauth.RestJson
import com.wasimaster.wmsuite.calendar.RRuleCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import java.net.URI
import java.net.URLDecoder
import kotlin.time.Instant

/** Google Calendar held in memory: one calendar, sync tokens, ETags. */
private class FakeGoogle : DavHttp {
    val events = LinkedHashMap<String, JsonObject>()
    var version = 0
    val changedAt = HashMap<String, Int>()
    var forgetTokens = false
    val calls = ArrayList<String>()

    fun put(e: JsonObject) {
        version++
        val id = (e["id"] as JsonPrimitive).content
        events[id] = JsonObject(e + ("etag" to JsonPrimitive("\"e$version\"")))
        changedAt[id] = version
    }

    fun event(id: String, title: String, start: String, extra: Map<String, Any> = emptyMap()) = buildJsonObject {
        put("id", id); put("iCalUID", "$id@google.com"); put("summary", title); put("status", "confirmed")
        put("start", buildJsonObject { put("dateTime", start); put("timeZone", "Asia/Dhaka") })
        put("end", buildJsonObject { put("dateTime", start.replace("T09", "T10")); put("timeZone", "Asia/Dhaka") })
        for ((k, v) in extra) when (v) {
            is String -> put(k, v)
            is JsonObject -> put(k, v)
            is List<*> -> put(k, buildJsonArray { v.forEach { add(JsonPrimitive(it as String)) } })
        }
    }

    private fun reply(code: Int, o: JsonObject?) = HttpResponse(code, o?.get("etag")?.let { mapOf("ETag" to (it as JsonPrimitive).content) } ?: emptyMap(), o?.toString()?.toByteArray(), "")

    override suspend fun request(method: String, url: String, headers: Map<String, String>, body: ByteArray?, contentType: String?): HttpResponse {
        val u = URI(url)
        val path = u.rawPath
        val q = (u.rawQuery ?: "").split("&").filter { "=" in it }.associate { it.substringBefore("=") to URLDecoder.decode(it.substringAfter("="), "UTF-8") }
        calls += "$method $path"
        val evPrefix = "/calendar/v3/calendars/primary/events"
        return when {
            path == "/calendar/v3/users/me/calendarList/primary" -> reply(200, buildJsonObject { put("defaultReminders", buildJsonArray { add(buildJsonObject { put("method", "popup"); put("minutes", 30) }) }) })
            method == "GET" && path == evPrefix -> {
                val tok = q["syncToken"]?.toInt()
                if (tok != null && forgetTokens) return reply(410, null)
                val list = if (tok == null) events.values.filter { (it["status"] as JsonPrimitive).content != "cancelled" || it.containsKey("recurringEventId") }
                else events.filter { (changedAt[it.key] ?: 0) > tok }.values
                reply(200, buildJsonObject { put("items", buildJsonArray { list.forEach { add(it) } }); put("nextSyncToken", version.toString()) })
            }
            method == "POST" && path == evPrefix -> {
                val o = Json.parseToJsonElement(String(body!!)).jsonObject
                val id = (o["id"] as JsonPrimitive).content
                if (id in events) return reply(409, null)
                put(o); reply(200, events[id])
            }
            method == "PATCH" && path.startsWith("$evPrefix/") -> {
                val id = path.substringAfterLast("/")
                val cur = events[id] ?: return reply(404, null)
                headers["If-Match"]?.let { if (it != (cur["etag"] as JsonPrimitive).content) return reply(412, null) }
                put(JsonObject(cur + Json.parseToJsonElement(String(body!!)).jsonObject)); reply(200, events[id])
            }
            method == "DELETE" && path.startsWith("$evPrefix/") -> {
                val id = path.substringAfterLast("/")
                val cur = events[id] ?: return reply(404, null)
                put(JsonObject(cur + ("status" to JsonPrimitive("cancelled")))); reply(204, null)
            }
            else -> reply(404, null)
        }
    }
}

class GoogleTest {
    private val zone = TimeZone.of("Asia/Dhaka")
    private val range = DayRange(LocalDate(2026, 11, 1), LocalDate(2027, 1, 31))
    private val now = Instant.parse("2026-11-23T03:00:00Z")

    private fun store() = CalendarStore(JdbcSql(), clock = { now }, io = Dispatchers.Unconfined, today = { LocalDate(2026, 11, 23) })

    private suspend fun setup(g: FakeGoogle): Pair<CalendarStore, Pair<Long, SyncEngine>> {
        val s = store()
        val acct = s.accountStore.addWithCalendars(SourceKind.GOOGLE, "ana@gmail.com", "", "ana@gmail.com", emptyMap()) { a ->
            listOf(Collection(accountId = a, source = SourceKind.GOOGLE, name = "Ana", color = 0, key = "google:ana@gmail.com", remoteId = "primary"))
        }
        val engine = SyncEngine(s, Http { _, _ -> error("no") }, { zone }, { now }, restFor = { RestJson(g) { "token" } })
        return s to (acct to engine)
    }

    @Test fun aSeriesWithAMovedAndACancelledDayComesInWhole() = runTest {
        val g = FakeGoogle()
        g.put(g.event("weekly", "Standup", "2026-12-01T09:00:00+06:00", mapOf("recurrence" to listOf("RRULE:FREQ=WEEKLY;COUNT=4"))))
        g.put(g.event("weekly_x", "Standup (late)", "2026-12-08T09:00:00+06:00", mapOf(
            "recurringEventId" to "weekly", "originalStartTime" to buildJsonObject { put("dateTime", "2026-12-08T09:00:00+06:00"); put("timeZone", "Asia/Dhaka") },
        )))
        g.put(buildJsonObject {
            put("id", "weekly_c"); put("status", "cancelled"); put("recurringEventId", "weekly")
            put("originalStartTime", buildJsonObject { put("dateTime", "2026-12-15T09:00:00+06:00"); put("timeZone", "Asia/Dhaka") })
        })
        val (s, ae) = setup(g)
        val run = ae.second.sync(ae.first)
        assertTrue(run.message, run.ok)
        val titles = s.queryInstances(range, zone).map { it.startDay.day to it.title }
        assertEquals(listOf(1 to "Standup", 8 to "Standup (late)", 22 to "Standup"), titles)
        // The calendar's default reminder applies where the event keeps the default.
        assertEquals(30, s.itemNow(s.queryInstances(range, zone).first().itemId)!!.alarms.single().minutesBefore)
    }

    @Test fun changesComeByTokenAndEditsGoUpWithIfMatch() = runTest {
        val g = FakeGoogle()
        g.put(g.event("a", "Lunch", "2026-12-01T09:00:00+06:00"))
        val (s, ae) = setup(g)
        val (acct, engine) = ae
        assertTrue(engine.sync(acct).ok)
        g.put(g.event("b", "Dinner", "2026-12-02T09:00:00+06:00"))
        assertTrue(engine.sync(acct).ok)
        assertTrue(g.calls.any { it == "GET /calendar/v3/calendars/primary/events" })
        assertEquals(setOf("Lunch", "Dinner"), s.queryInstances(range, zone).map { it.title }.toSet())

        val lunch = s.queryInstances(range, zone).first { it.title == "Lunch" }
        val item = s.itemNow(lunch.itemId)!!
        s.edit(item.id, lunch.key.occurrence, item.copy(title = "Lunch with Rafi"), EditScope.ALL, actor = "you")
        assertTrue(engine.sync(acct).ok)
        assertEquals("Lunch with Rafi", (g.events["a"]!!["summary"] as JsonPrimitive).content)

        // Made here: goes up under an id worked out from its UID, so a retry cannot double it.
        val (_, _) = s.create(item.copy(id = 0, uid = "new-one", title = "Gym", extra = emptyMap()), "you")
        assertTrue(engine.sync(acct).ok)
        assertNotNull(g.events[GoogleCodec.idFor("new-one")])
        assertEquals(3, s.queryInstances(range, zone).size)

        // Deleted on Google: gone here.
        g.request("DELETE", "https://www.googleapis.com/calendar/v3/calendars/primary/events/b", emptyMap(), null, null)
        assertTrue(engine.sync(acct).ok)
        assertEquals(setOf("Lunch with Rafi", "Gym"), s.queryInstances(range, zone).map { it.title }.toSet())
    }

    @Test fun aForgottenTokenReadsEverythingAgain() = runTest {
        val g = FakeGoogle()
        g.put(g.event("a", "Lunch", "2026-12-01T09:00:00+06:00"))
        val (s, ae) = setup(g)
        assertTrue(ae.second.sync(ae.first).ok)
        g.forgetTokens = true
        g.put(g.event("a", "Brunch", "2026-12-01T09:00:00+06:00"))
        assertTrue(ae.second.sync(ae.first).ok)
        assertEquals(listOf("Brunch"), s.queryInstances(range, zone).map { it.title })
    }

    @Test fun outlookPatternsBecomeRulesAndBack() {
        fun obj(s: String) = Json.parseToJsonElement(s).jsonObject
        val r = GraphRecurrence.rule(obj("""{"pattern":{"type":"relativeMonthly","interval":1,"daysOfWeek":["tuesday"],"index":"second"},"range":{"type":"numbered","numberOfOccurrences":6,"startDate":"2026-12-08"}}"""))!!
        assertEquals("FREQ=MONTHLY;COUNT=6;BYDAY=2TU", RRuleCodec.format(r))
        val back = GraphRecurrence.json(r, LocalDate(2026, 12, 8), "Asia/Dhaka")!!
        assertEquals(r, GraphRecurrence.rule(back))
        val weekly = RRuleCodec.parse("FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,TH;UNTIL=20270301")
        assertEquals(weekly.copy(wkst = DayOfWeek.MONDAY).byDay, GraphRecurrence.rule(GraphRecurrence.json(weekly, LocalDate(2026, 12, 7), "UTC")!!)!!.byDay)
    }

    @Test fun refreshTokensThatRotateAreHandedOn() = runBlocking {
        var n = 0
        val http = DavHttp { _, _, _, body, _ ->
            n++
            val form = String(body!!)
            val o = if ("authorization_code" in form) """{"access_token":"a1","refresh_token":"r1","expires_in":3600}"""
            else """{"access_token":"a$n","refresh_token":"r$n","expires_in":3600}"""
            HttpResponse(200, emptyMap(), o.toByteArray(), "")
        }
        var clock = 0L
        val c = OAuthClient(http, OAuthClient.MICROSOFT, "client", clock = { clock })
        val p = Pkce.make()
        assertTrue(c.authorizeUrl(p, "wmcalendar://oauth").contains("code_challenge=" + p.challenge))
        assertEquals("r1", c.exchange("code", p, "wmcalendar://oauth").refresh)
        assertEquals("a1", c.access("r1"))
        clock += 4_000_000
        var rotated: String? = null
        c.access("r1") { rotated = it }
        assertEquals("r2", rotated)
        assertEquals(mapOf("code" to "x y", "state" to "s"), OAuthClient.parseRedirect("wmcalendar://oauth?code=x%20y&state=s"))
    }

    @org.junit.Test fun aGuestWritesOnlyTheirAnswer() {
        val z = TimeZone.of("Europe/Berlin")
        val i = com.wasimaster.wmcalendar.engine.Item(
            collectionId = 1, uid = "u", title = "Planning", start = com.wasimaster.wmcalendar.engine.TimeSpec.Zoned(LocalDateTime(2026, 12, 1, 10, 0), z),
            organizer = "ana@example.com",
            attendees = listOf(
                com.wasimaster.wmcalendar.engine.Attendee("ana@example.com", partstat = com.wasimaster.wmcalendar.engine.Partstat.ACCEPTED, isOrganizer = true),
                com.wasimaster.wmcalendar.engine.Attendee("me@example.org", partstat = com.wasimaster.wmcalendar.engine.Partstat.TENTATIVE, isSelf = true),
            ),
        )
        org.junit.Assert.assertTrue(com.wasimaster.wmcalendar.engine.Invites.isInvite(i, emptySet()))
        val body = GoogleCodec.answer(i, z)
        org.junit.Assert.assertEquals(setOf("reminders", "attendeesOmitted", "attendees"), body.keys)
        val a = (body["attendees"] as kotlinx.serialization.json.JsonArray).single() as JsonObject
        org.junit.Assert.assertEquals("tentative", (a["responseStatus"] as JsonPrimitive).content)
        org.junit.Assert.assertEquals("me@example.org", (a["email"] as JsonPrimitive).content)
    }
}
