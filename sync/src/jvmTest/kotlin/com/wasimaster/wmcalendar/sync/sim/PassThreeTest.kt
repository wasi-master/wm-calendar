package com.wasimaster.wmcalendar.sync.sim

import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.EditScope
import com.wasimaster.wmcalendar.engine.Expansion
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.sync.Http
import com.wasimaster.wmcalendar.sync.SyncEngine
import com.wasimaster.wmcalendar.sync.dav.DavHttp
import com.wasimaster.wmcalendar.sync.oauth.OAuthClient
import com.wasimaster.wmcalendar.sync.oauth.RestJson
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import com.wasimaster.wmsuite.time.atTime
import com.wasimaster.wmsuite.time.plusDays
import com.wasimaster.wmsuite.time.plusHours
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toKotlinLocalDateTime
import kotlinx.datetime.toLocalDateTime
import org.junit.Test
import java.util.Random
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** Third pass: undo of one occurrence, Outlook occurrence edits, new events' UIDs, Retry-After. */
class PassThreeTest {
    class Side(val s: CalendarStore, val account: Long, val colls: List<Long>, val engine: SyncEngine) {
        suspend fun sync() = engine.sync(account)
        suspend fun series() = s.exportSeries(colls)
    }

    companion object {
        fun google(server: SimGoogle): Side = runBlocking {
            val s = Sim.store()
            val account = s.accountStore.addWithCalendars(SourceKind.GOOGLE, "ana@gmail.com", "", "ana@gmail.com", emptyMap()) { a ->
                listOf("c0", "c1").map { Collection(accountId = a, source = SourceKind.GOOGLE, name = it, color = 0, key = "google:$it", remoteId = it) }
            }
            val oauth = OAuthClient(server, OAuthClient.GOOGLE, "client", clock = { 0L })
            val engine = SyncEngine(s, Http { _, _ -> error("no") }, { Sim.zone }, { Sim.now }, restFor = { RestJson(server) { oauth.access("refresh") } })
            Side(s, account, s.collections.value.filter { it.accountId == account }.sortedBy { it.remoteId }.map { it.id }, engine).also { assertTrue(it.sync().ok) }
        }

        fun graph(server: SimGraph): Side = runBlocking {
            val s = Sim.store()
            val account = s.accountStore.addWithCalendars(SourceKind.MSGRAPH, "ana@outlook.com", "", "ana@outlook.com", emptyMap()) { a ->
                listOf("g0", "g1").map { Collection(accountId = a, source = SourceKind.MSGRAPH, name = it, color = 0, key = "graph:$it", remoteId = it) }
            }
            val oauth = OAuthClient(server, OAuthClient.MICROSOFT, "client", clock = { 0L })
            val engine = SyncEngine(s, Http { _, _ -> error("no") }, { Sim.zone }, { Sim.now }, restFor = { RestJson(server) { oauth.access("r0") } })
            Side(s, account, s.collections.value.filter { it.accountId == account }.sortedBy { it.remoteId }.map { it.id }, engine).also { assertTrue(it.sync().ok) }
        }
    }

    private suspend fun editOccurrence(side: Side, title: String, k: Int) = run {
        val (m, o) = side.series().single { it.master.isRecurring }
        val occ = Expansion.occurrences(m, o, Sim.window, Sim.zone, side.s.collection(m.collectionId)!!)[k].key.occurrence
        val item = m.copy(start = m.start.withLocal(occ), end = m.start.withLocal(occ).plus(m.duration))
        side.s.edit(m.id, occ, item.copy(title = title), EditScope.THIS, "you")
    }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.content

    private fun failLists(server: SimServer, on: Boolean) {
        val f: ((String, String) -> Boolean)? = if (!on) null else { m, u -> m == "GET" && (u.contains("/events?") && !u.contains("/me/events?")) }
        when (server) { is SimGoogle -> server.failOn = f; is SimGraph -> server.failOn = f }
    }

    private suspend fun undoOccurrenceEdit(side: Side, server: SimServer) {
        side.s.create(Sim.event(side.colls[0], "w@wm", "Weekly", Sim.today.plusDays(10), true), "you")
        assertTrue(side.sync().ok)
        val token = editOccurrence(side, "Weekly moved", 2)
        // The change goes up but the read after it fails, so the change made here is still the one Undo takes back.
        failLists(server, true)
        assertFalse(side.sync().ok)
        failLists(server, false)
        assertTrue(server.view().series.values.single().days.values.any { it.startsWith("Weekly moved") })
        side.s.undo(token)
        assertFalse(Sim.localView(side.s, side.colls).series.values.single().days.values.any { it.startsWith("Weekly moved") })
        assertTrue(side.sync().ok)
        assertTrue(side.sync().ok)
        val shown = server.view().series.values.single()
        assertEquals(shown.toString(), 5, shown.days.size)
        assertTrue(shown.toString(), shown.days.values.all { it.startsWith("Weekly|") })
        assertEquals(server.view().series, Sim.localView(side.s, side.colls).series)
    }

    /** Pass-two leftover: undoing an occurrence's change left the change on Google. */
    @Test fun googleUndoOfAnOccurrenceEditRestoresIt() = runBlocking {
        val server = SimGoogle(Random(21))
        undoOccurrenceEdit(google(server), server)
    }

    /** Pass-two leftover: undoing an occurrence's change deleted that occurrence on Outlook. */
    @Test fun graphUndoOfAnOccurrenceEditRestoresIt() = runBlocking {
        val server = SimGraph(Random(22))
        undoOccurrenceEdit(graph(server), server)
    }

    /** A series made on Outlook, read here. */
    private fun outlookSeries(server: SimGraph, day: LocalDate): String {
        val id = "AAMs1"
        server.cals["g0"]!![id] = kotlinx.serialization.json.buildJsonObject {
            put("id", JsonPrimitive(id)); put("iCalUId", JsonPrimitive("ical-s1")); put("subject", JsonPrimitive("Standup")); put("type", JsonPrimitive("seriesMaster"))
            put("changeKey", JsonPrimitive("ck0")); put("isAllDay", JsonPrimitive(false))
            put("originalStartTimeZone", JsonPrimitive("Asia/Dhaka")); put("originalEndTimeZone", JsonPrimitive("Asia/Dhaka"))
            val t = day.atTime(9, 0).toInstant(Sim.zone).toLocalDateTime(TimeZone.UTC)
            put("start", kotlinx.serialization.json.buildJsonObject { put("dateTime", JsonPrimitive("$t:00.0000000")); put("timeZone", JsonPrimitive("UTC")) })
            put("end", kotlinx.serialization.json.buildJsonObject { put("dateTime", JsonPrimitive("${t.plusHours(1)}:00.0000000")); put("timeZone", JsonPrimitive("UTC")) })
            put("recurrence", kotlinx.serialization.json.Json.parseToJsonElement(
                """{"pattern":{"type":"weekly","interval":1,"daysOfWeek":["${day.dayOfWeek.name.lowercase()}"]},"range":{"type":"numbered","numberOfOccurrences":5,"startDate":"$day","recurrenceTimeZone":"Asia/Dhaka"}}""",
            ))
        }
        return id
    }

    /**
     * Pass-two leftover: an occurrence changed on Outlook reached here only when Outlook also
     * changed the series' own row, which it does not always do. Quiet rounds still read no instances.
     */
    @Test fun graphOccurrenceChangedOnOutlookArrivesThoughTheSeriesRowDidNot() = runBlocking {
        val server = SimGraph(Random(23))
        server.bumpsMaster = { false }
        val day = Sim.today.plusDays(8)
        val mid = outlookSeries(server, day)
        val side = graph(server)
        assertTrue(side.sync().ok)
        assertEquals(5, Sim.localView(side.s, side.colls).series.getValue("Standup").days.size)
        val occ = server.instances(mid, Sim.today, Sim.today.plusDays(60))
        val third = java.time.LocalDateTime.parse(occ[2].str("originalStart")!!.take(19)).toKotlinLocalDateTime()
        server.except(mid, third, JsonObject(occ[2] + mapOf("type" to JsonPrimitive("exception"), "subject" to JsonPrimitive("Standup moved"))))
        server.cancel(mid, java.time.LocalDateTime.parse(occ[4].str("originalStart")!!.take(19)).toKotlinLocalDateTime())
        assertTrue(side.sync().ok)
        assertEquals(server.view().series, Sim.localView(side.s, side.colls).series)
        assertEquals(4, Sim.localView(side.s, side.colls).series.getValue("Standup").days.size)
        server.log.clear()
        assertTrue(side.sync().ok)
        assertEquals(server.log.joinToString("\n"), 0, server.log.count { "/instances" in it })
    }

    /**
     * Pass-two leftover: an event made here comes back from Outlook with Outlook's own iCalUId;
     * changed here during the very read that first brought it back, it showed twice for a round.
     */
    @Test fun graphEventMadeHereAndChangedDuringItsFirstReadShowsOnce() = runBlocking {
        val server = SimGraph(Random(24))
        val side = graph(server)
        side.s.create(Sim.event(side.colls[0], "new@wm", "Talk", Sim.today.plusDays(5), false), "you")
        server.onList = {
            server.onList = null
            val m = runBlocking { side.series() }.single().master
            runBlocking { side.s.edit(m.id, m.start.local, m.copy(title = "Talk here"), EditScope.ALL, "you") }
        }
        assertTrue(side.sync().ok)
        assertEquals(emptyList<String>(), Sim.localView(side.s, side.colls).dups)
        assertEquals(listOf("Talk here"), side.series().map { it.master.title })
        assertTrue(side.sync().ok)
        assertEquals(listOf("Talk here"), server.cals["g0"]!!.values.map { it.str("subject") })
        assertEquals(listOf("Talk here"), side.series().map { it.master.title })
        assertEquals(server.view().series, Sim.localView(side.s, side.colls).series)
    }

    /** The iCalUId lookup still follows an event made here that was moved to another calendar on Outlook. */
    @Test fun graphEventMadeHereAndMovedOnOutlookTakesTheChangeMadeHere() = runBlocking {
        val server = SimGraph(Random(25))
        val side = graph(server)
        side.s.create(Sim.event(side.colls[0], "new@wm", "Talk", Sim.today.plusDays(5), false), "you")
        assertTrue(side.sync().ok)
        assertEquals("new@wm", side.series().single().master.uid)
        val e = server.cals["g0"]!!.values.single()
        server.remove("g0", e.str("id")!!)
        server.cals["g1"]!!["AAMmoved"] = JsonObject(e + ("id" to JsonPrimitive("AAMmoved")))
        val m = side.series().single().master
        side.s.edit(m.id, m.start.local, m.copy(title = "Talk here"), EditScope.ALL, "you")
        assertTrue(side.sync().ok)
        assertEquals(listOf("Talk here"), server.cals["g1"]!!.values.map { it.str("subject") })
        assertTrue(server.cals["g0"]!!.isEmpty())
        assertEquals(server.view().series, Sim.localView(side.s, side.colls).series)
        assertEquals(emptyList<String>(), Sim.localView(side.s, side.colls).dups)
    }

    /** Pass-two leftover: Retry-After on a 429 or 503 was ignored and the 15-minute backoff applied. */
    @Test fun retryAfterIsHonouredWithinBounds() = runBlocking {
        val s = Sim.store()
        // The last try is kept to the millisecond.
        val ms = Instant.fromEpochMilliseconds(Sim.now.toEpochMilliseconds())
        val feed = "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nBEGIN:VEVENT\r\nUID:a\r\nDTSTART:20270101T090000Z\r\nSUMMARY:A\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n"
        var answer: com.wasimaster.wmcalendar.sync.HttpResponse = com.wasimaster.wmcalendar.sync.HttpResponse(200, emptyMap(), feed.toByteArray(), "")
        val http = com.wasimaster.wmcalendar.sync.Http { url, _ -> answer.copy(finalUrl = url) }
        val acct = com.wasimaster.wmcalendar.sync.IcsSubscriptions.add(s, com.wasimaster.wmcalendar.sync.IcsSubscriptions.probe(http, "https://example.com/f.ics", Sim.zone), "F", 0, 360, false) { Sim.now }
        val engine = SyncEngine(s, http, { Sim.zone }, { Sim.now })
        val account = s.accounts.value.single { it.id == acct }
        fun busy(code: Int, headers: Map<String, String>) { answer = com.wasimaster.wmcalendar.sync.HttpResponse(code, headers, ByteArray(0), "") }
        busy(429, mapOf("Retry-After" to "120"))
        assertFalse(engine.sync(acct).ok)
        assertEquals(ms + 120.seconds, engine.nextDue(account))
        assertEquals(120.seconds, engine.retryAfter(account))
        // A day is held to an hour; an HTTP date is read against the answer's own Date.
        busy(503, mapOf("Retry-After" to "86400"))
        assertFalse(engine.sync(acct).ok)
        assertEquals(ms + 3600.seconds, engine.nextDue(account))
        busy(503, mapOf("Retry-After" to "Wed, 21 Oct 2026 07:28:30 GMT", "Date" to "Wed, 21 Oct 2026 07:28:00 GMT"))
        assertFalse(engine.sync(acct).ok)
        assertEquals(ms + 30.seconds, engine.nextDue(account))
        // Without one, the usual backoff (the fourth failure in a row: two hours).
        busy(500, emptyMap())
        assertFalse(engine.sync(acct).ok)
        assertEquals(null, engine.retryAfter(account))
        assertEquals(ms + 120.minutes, engine.nextDue(account))
        answer = com.wasimaster.wmcalendar.sync.HttpResponse(200, emptyMap(), feed.toByteArray(), "")
        assertTrue(engine.sync(acct).ok)
        assertEquals(null, engine.retryAfter(account))
    }

    /** Google's and Outlook's 429 and 503 carry it through the REST layer. */
    @Test fun retryAfterFromRestServices() = runBlocking {
        val server = SimGoogle(Random(26))
        val side = google(server)
        server.faults = 1.0
        var seen: com.wasimaster.wmcalendar.data.SyncRun? = null
        // Faults are drawn at random: try until a rate limit (Retry-After: 2) answers first.
        repeat(60) { if (seen == null) side.sync().let { r -> if (side.engine.retryAfter(side.s.accounts.value.single { it.id == side.account }) != null) seen = r } }
        server.faults = 0.0
        val account = side.s.accounts.value.single { it.id == side.account }
        val ms = Instant.fromEpochMilliseconds(Sim.now.toEpochMilliseconds())
        assertEquals(2.seconds, side.engine.retryAfter(account))
        assertEquals(ms + 2.seconds, side.engine.nextDue(account))
    }

    /** An UNTIL in UTC before the series' time that day: Outlook's end date is the day before, in the series' zone. */
    @Test fun graphEndDateIsTheLastDayTheRuleHas() {
        val rule = com.wasimaster.wmsuite.calendar.RRuleCodec.parse("FREQ=DAILY;UNTIL=20270109T000000Z")
        val range = com.wasimaster.wmcalendar.sync.graph.GraphRecurrence.json(rule, LocalDate(2027, 1, 4), "America/New_York", LocalTime(9, 0))!!["range"] as JsonObject
        assertEquals("2027-01-08", range.str("endDate"))
        val late = com.wasimaster.wmsuite.calendar.RRuleCodec.parse("FREQ=DAILY;UNTIL=20270109T150000Z")
        val r2 = com.wasimaster.wmcalendar.sync.graph.GraphRecurrence.json(late, LocalDate(2027, 1, 4), "America/New_York", LocalTime(9, 0))!!["range"] as JsonObject
        assertEquals("2027-01-09", r2.str("endDate"))
    }

    /** Outlook's HTML body read as text keeps its line breaks and reads entities. */
    @Test fun graphHtmlBodyKeepsLines() {
        val g = com.wasimaster.wmcalendar.sync.graph.GraphSync(Sim.store(), com.wasimaster.wmcalendar.sync.graph.GraphApi(RestJson(DavHttp { _, _, _, _, _ -> error("no") }) { "" }), Sim.zone)
        val e = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"id":"x","subject":"A","start":{"dateTime":"2027-01-04T09:00:00.0000000","timeZone":"UTC"},"end":{"dateTime":"2027-01-04T10:00:00.0000000","timeZone":"UTC"},""" +
                """"body":{"contentType":"html","content":"<html>\r\n<head><style>p {margin:0}</style></head>\r\n<body><p>Agenda: budget, hiring</p>\r\n<p>Bring numbers &amp; slides</p></body></html>"}}""",
        ) as JsonObject
        assertEquals("Agenda: budget, hiring\nBring numbers & slides", g.item(e, 1)!!.description)
    }

    /**
     * Seeds past the four each simulation runs that each found a bug in this pass, kept as they are:
     * Google 15 (a series deleted there and changed here came back without its changed occurrences),
     * 33 (moved away and back here between syncs: a second copy), 41, 101 (written back over a copy
     * deleted there, its deleted days stayed deleted), 47 (followed to the calendar it moved to there),
     * 50 (a series written anew, cut short, never sent its changed occurrences); CalDAV 6, 38, 39 (a
     * failed read taken as "gone", and written again where it was); Outlook 7 (a series moved here lost
     * its changed occurrences), 14 (moved on both sides: two copies), 150 (deleted occurrences missed).
     */
    @Test fun seedsThatFoundBugs() = runBlocking {
        for (seed in listOf(15L, 33L, 41L, 47L, 50L, 101L)) {
            val server = SimGoogle(Random(seed * 31 + 7))
            val side = google(server)
            Sim.run(seed, 40, side.s, side.colls, server, wholeOnly = false) { side.sync() }
        }
        for (seed in listOf(6L, 38L, 39L)) {
            val server = SimDav(Random(seed * 13 + 5))
            val s = Sim.store()
            val account = s.accountStore.addWithCalendars(SourceKind.CALDAV, "ana", "${server.host}/dav/", "ana", emptyMap()) { a ->
                server.colls.keys.map { Collection(accountId = a, source = SourceKind.CALDAV, name = it, color = 0, key = com.wasimaster.wmcalendar.engine.CollectionKeys.dav(server.host + it), remoteId = server.host + it) }
            }
            val engine = SyncEngine(s, Http { _, _ -> error("no") }, { Sim.zone }, { Sim.now }, davFor = { server })
            Sim.run(seed, 40, s, s.collections.value.filter { it.accountId == account }.sortedBy { it.remoteId }.map { it.id }, server, wholeOnly = true) { engine.sync(account) }
        }
        for (seed in listOf(7L, 14L, 150L)) {
            val server = SimGraph(Random(seed * 17 + 3))
            val s = Sim.store()
            val account = s.accountStore.addWithCalendars(SourceKind.MSGRAPH, "ana@outlook.com", "", "ana@outlook.com", emptyMap()) { a ->
                listOf("g0", "g1").map { Collection(accountId = a, source = SourceKind.MSGRAPH, name = it, color = 0, key = "graph:$it", remoteId = it) }
            }
            var refresh = "r0"
            val oauth = OAuthClient(server, OAuthClient.MICROSOFT, "client", clock = { 0L })
            val engine = SyncEngine(s, Http { _, _ -> error("no") }, { Sim.zone }, { Sim.now }, restFor = { RestJson(server) { oauth.access(refresh) { refresh = it } } })
            Sim.run(seed, 40, s, s.collections.value.filter { it.accountId == account }.sortedBy { it.remoteId }.map { it.id }, server, wholeOnly = false) { engine.sync(account) }
        }
    }
}
