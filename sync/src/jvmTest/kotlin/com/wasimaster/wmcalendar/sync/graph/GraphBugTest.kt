package com.wasimaster.wmcalendar.sync.graph

import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmcalendar.sync.HttpResponse
import com.wasimaster.wmcalendar.sync.JdbcSql
import com.wasimaster.wmcalendar.sync.SyncProblem
import com.wasimaster.wmcalendar.sync.dav.DavHttp
import com.wasimaster.wmcalendar.sync.oauth.RestJson
import com.wasimaster.wmsuite.calendar.Freq
import com.wasimaster.wmsuite.calendar.RRuleCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.URI
import java.util.Random
import kotlin.time.Instant

class GraphBugTest {
    private val zone = TimeZone.of("Asia/Dhaka")

    /** Regression: "every weekday" (FREQ=DAILY;BYDAY=MO..FR) went to Outlook as every day. */
    @Test fun everyWeekdayStaysOnWeekdays() {
        val r = RRuleCodec.parse("FREQ=DAILY;BYDAY=MO,TU,WE,TH,FR")
        val back = GraphRecurrence.rule(GraphRecurrence.json(r, LocalDate(2026, 12, 1), "UTC")!!)!!
        assertEquals(Freq.WEEKLY, back.freq)
        assertEquals(listOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY), back.byDay.map { it.day })
    }

    /** Regression: rules Outlook cannot hold were cut down to a different rule instead of being refused. */
    @Test fun rulesOutlookCannotHoldAreRefused() {
        for (s in listOf("FREQ=MONTHLY;BYMONTHDAY=1,15", "FREQ=MONTHLY;BYMONTHDAY=-1", "FREQ=YEARLY;BYMONTH=1,7", "FREQ=DAILY;INTERVAL=2;BYDAY=MO", "FREQ=WEEKLY;BYMONTH=6")) {
            assertNull(s, GraphRecurrence.json(RRuleCodec.parse(s), LocalDate(2026, 12, 1), "UTC"))
        }
    }

    /** Regression: an error answer with a JSON body was read as an empty calendar. */
    @Test fun anErrorAnswerIsNotAnEmptyCalendar() {
        val http = DavHttp { _, url, _, _, _ -> HttpResponse(400, emptyMap(), """{"error":{"code":"ErrorInvalidRequest","message":"bad"}}""".toByteArray(), url) }
        try {
            runBlocking { GraphApi(RestJson(http) { "t" }).events("c1") }
            fail()
        } catch (e: SyncProblem) {
            assertEquals(SyncProblem.Kind.SERVER, e.kind)
        }
    }

    /** Regression: the bearer token followed an @odata.nextLink to any host; a nextLink that repeats looped for ever. */
    @Test fun nextLinksStayOnGraphAndEnd() {
        val hosts = ArrayList<String>()
        val evil = DavHttp { _, url, headers, _, _ ->
            hosts += URI(url).host + (if ("Authorization" in headers) "+token" else "")
            HttpResponse(200, emptyMap(), """{"value":[],"@odata.nextLink":"https://evil.example/collect"}""".toByteArray(), url)
        }
        try {
            runBlocking { GraphApi(RestJson(evil) { "t" }).events("c1") }; fail()
        } catch (e: SyncProblem) { }
        assertEquals(listOf("graph.microsoft.com+token"), hosts)

        var n = 0
        val loop = DavHttp { _, url, _, _, _ ->
            if (++n > 50) throw AssertionError("still paging")
            HttpResponse(200, emptyMap(), """{"value":[],"@odata.nextLink":"https://graph.microsoft.com/v1.0/me/events?${'$'}skip=10"}""".toByteArray(), url)
        }
        try {
            runBlocking { GraphApi(RestJson(loop) { "t" }).events("c1") }; fail()
        } catch (e: SyncProblem) { }
    }

    private fun sync() = GraphSync(CalendarStore(JdbcSql(), clock = { Instant.parse("2026-11-23T03:00:00Z") }, io = Dispatchers.Unconfined, today = { LocalDate(2026, 11, 23) }), GraphApi(RestJson(DavHttp { _, u, _, _, _ -> HttpResponse(500, emptyMap(), null, u) }) { "t" }), zone)

    /** An all-day event's midnight, if Graph sends it moved into UTC, is still its own day. */
    @Test fun allDayEventsKeepTheirDay() {
        val e = Json.parseToJsonElement("""{"id":"x","subject":"Holiday","isAllDay":true,"originalStartTimeZone":"Asia/Dhaka","originalEndTimeZone":"Asia/Dhaka",
            "start":{"dateTime":"2026-11-30T18:00:00.0000000","timeZone":"UTC"},"end":{"dateTime":"2026-12-01T18:00:00.0000000","timeZone":"UTC"}}""").jsonObject
        val i = sync().item(e, 1)!!
        assertEquals(TimeSpec.AllDay(LocalDate(2026, 12, 1)), i.start)
        assertEquals(TimeSpec.AllDay(LocalDate(2026, 12, 2)), i.end)
        val plain = Json.parseToJsonElement("""{"id":"y","isAllDay":true,"start":{"dateTime":"2026-12-01T00:00:00.0000000","timeZone":"UTC"},"end":{"dateTime":"2026-12-02T00:00:00.0000000","timeZone":"UTC"}}""").jsonObject
        assertEquals(TimeSpec.AllDay(LocalDate(2026, 12, 1)), sync().item(plain, 1)!!.start)
    }

    private fun mutate(e: JsonElement, rnd: Random, depth: Int = 0): JsonElement {
        fun junk(): JsonElement = when (rnd.nextInt(8)) {
            0 -> JsonNull; 1 -> JsonPrimitive(rnd.nextInt()); 2 -> JsonPrimitive(true); 3 -> buildJsonObject { }
            4 -> buildJsonArray { add(JsonPrimitive("x")) }; 5 -> JsonPrimitive("2026-13-45T99:99:99"); 6 -> JsonPrimitive(""); else -> JsonPrimitive("monday")
        }
        return when (e) {
            is JsonObject -> JsonObject(e.mapValues { (_, v) -> if (rnd.nextInt(6) == 0) junk() else if (depth < 4) mutate(v, rnd, depth + 1) else v }.let { m ->
                if (rnd.nextInt(5) == 0 && m.isNotEmpty()) m - m.keys.elementAt(rnd.nextInt(m.size)) else m
            })
            is JsonArray -> JsonArray(e.map { if (rnd.nextInt(6) == 0) junk() else mutate(it, rnd, depth + 1) })
            else -> e
        }
    }

    /** Fuzz: Graph events and patterns of any shape are read or skipped, never thrown on. */
    @Test fun mutatedEventsNeverCrashTheReader() {
        val base = Json.parseToJsonElement("""{"id":"AAMk","iCalUId":"u1","subject":"Planning","isAllDay":false,"originalStartTimeZone":"W. Europe Standard Time","originalEndTimeZone":"W. Europe Standard Time",
            "start":{"dateTime":"2026-12-01T09:00:00.0000000","timeZone":"UTC"},"end":{"dateTime":"2026-12-01T10:00:00.0000000","timeZone":"UTC"},
            "body":{"contentType":"html","content":"<p>Hi</p>"},"location":{"displayName":"Room"},"showAs":"busy","sensitivity":"private","isReminderOn":true,"reminderMinutesBeforeStart":15,
            "originalStart":"2026-12-01T09:00:00Z","type":"seriesMaster","isCancelled":false,
            "attendees":[{"emailAddress":{"address":"a@b","name":"A"},"status":{"response":"accepted"},"type":"optional"}],"organizer":{"emailAddress":{"address":"a@b"}},
            "recurrence":{"pattern":{"type":"relativeMonthly","interval":1,"daysOfWeek":["tuesday"],"index":"second","firstDayOfWeek":"sunday","month":3,"dayOfMonth":4},
              "range":{"type":"endDate","startDate":"2026-12-01","endDate":"2027-06-01","numberOfOccurrences":3}}}""")
        val g = sync()
        val rnd = Random(7529)
        repeat(1500) { n ->
            val e = mutate(base, rnd) as JsonObject
            try {
                g.item(e, 1)
                (e["recurrence"] as? JsonObject)?.let { GraphRecurrence.rule(it) }
            } catch (t: Throwable) {
                throw AssertionError("case $n: ${t.javaClass.simpleName}: ${t.message}\n$e", t)
            }
        }
        assertTrue(true)
    }
}
