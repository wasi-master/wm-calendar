package com.wasimaster.wmcalendar.sync.sim

import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.CollectionKeys
import com.wasimaster.wmcalendar.engine.EditScope
import com.wasimaster.wmcalendar.engine.Expansion
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.ics.IcsSeries
import com.wasimaster.wmcalendar.sync.SyncEngine
import com.wasimaster.wmcalendar.sync.oauth.OAuthClient
import com.wasimaster.wmcalendar.sync.oauth.RestJson
import com.wasimaster.wmsuite.time.minusYears
import com.wasimaster.wmsuite.time.plusDays
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** One failure each, found by the simulations, pinned down. */
class SimRegressionTest {
    private class Side(val s: CalendarStore, val account: Long, val colls: List<Long>, val engine: SyncEngine) {
        suspend fun sync() = engine.sync(account)
        suspend fun series() = s.exportSeries(colls)
    }

    private fun google(server: SimGoogle): Side = runBlocking {
        val s = Sim.store()
        val account = s.accountStore.addWithCalendars(SourceKind.GOOGLE, "ana@gmail.com", "", "ana@gmail.com", emptyMap()) { a ->
            listOf("c0", "c1").map { Collection(accountId = a, source = SourceKind.GOOGLE, name = it, color = 0, key = "google:$it", remoteId = it) }
        }
        val oauth = OAuthClient(server, OAuthClient.GOOGLE, "client", clock = { 0L })
        val engine = SyncEngine(s, com.wasimaster.wmcalendar.sync.Http { _, _ -> error("no") }, { Sim.zone }, { Sim.now }, restFor = { RestJson(server) { oauth.access("refresh") } })
        // The first sync marks where changes made here start being sent.
        Side(s, account, s.collections.value.filter { it.accountId == account }.sortedBy { it.remoteId }.map { it.id }, engine).also { assertTrue(it.sync().ok) }
    }

    private fun graph(server: SimGraph): Side = runBlocking {
        val s = Sim.store()
        val account = s.accountStore.addWithCalendars(SourceKind.MSGRAPH, "ana@outlook.com", "", "ana@outlook.com", emptyMap()) { a ->
            listOf("g0", "g1").map { Collection(accountId = a, source = SourceKind.MSGRAPH, name = it, color = 0, key = "graph:$it", remoteId = it) }
        }
        val oauth = OAuthClient(server, OAuthClient.MICROSOFT, "client", clock = { 0L })
        val engine = SyncEngine(s, com.wasimaster.wmcalendar.sync.Http { _, _ -> error("no") }, { Sim.zone }, { Sim.now }, restFor = { RestJson(server) { oauth.access("r0") } })
        // The first sync marks where changes made here start being sent.
        Side(s, account, s.collections.value.filter { it.accountId == account }.sortedBy { it.remoteId }.map { it.id }, engine).also { assertTrue(it.sync().ok) }
    }

    private fun dav(server: SimDav): Side = runBlocking {
        val s = Sim.store()
        val account = s.accountStore.addWithCalendars(SourceKind.CALDAV, "ana", "${server.host}/dav/", "ana", emptyMap()) { a ->
            server.colls.keys.map { Collection(accountId = a, source = SourceKind.CALDAV, name = it, color = 0, key = CollectionKeys.dav(server.host + it), remoteId = server.host + it) }
        }
        val engine = SyncEngine(s, com.wasimaster.wmcalendar.sync.Http { _, _ -> error("no") }, { Sim.zone }, { Sim.now }, davFor = { server })
        // The first sync marks where changes made here start being sent.
        Side(s, account, s.collections.value.filter { it.accountId == account }.sortedBy { it.remoteId }.map { it.id }, engine).also { assertTrue(it.sync().ok) }
    }

    /** Changes one occurrence the way the editor does: the series' own fields (and extra) at that time. */
    private suspend fun editOccurrence(side: Side, title: String, k: Int) {
        val (m, o) = side.series().single { it.master.isRecurring }
        val occ = Expansion.occurrences(m, o, Sim.window, Sim.zone, side.s.collection(m.collectionId)!!)[k].key.occurrence
        val item = m.copy(start = m.start.withLocal(occ), end = m.start.withLocal(occ).plus(m.duration))
        side.s.edit(m.id, occ, item.copy(title = title), EditScope.THIS, "you")
    }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.content

    /**
     * Regression: an occurrence changed here for the first time carries the series' google:id
     * (the editor copies the series' fields), and the push wrote the occurrence over the whole series.
     */
    @Test fun googleOccurrenceEditLeavesTheSeriesAlone() = runBlocking {
        val server = SimGoogle(Random(1))
        val side = google(server)
        side.s.create(Sim.event(side.colls[0], "w@wm", "Weekly", Sim.today.plusDays(10), true), "you")
        assertTrue(side.sync().ok)
        editOccurrence(side, "Weekly moved", 2)
        assertTrue(side.sync().ok)
        val events = server.cals["c0"]!!.values
        assertEquals(listOf("Weekly"), events.filter { it["recurringEventId"] == null }.map { it.str("summary") })
        assertEquals(listOf("Weekly moved"), events.filter { it["recurringEventId"] != null }.map { it.str("summary") })
        assertEquals(server.view().series, Sim.localView(side.s, side.colls).series)
    }

    /**
     * Regression: a round whose push went up but whose pull failed sent the same change again next
     * time, over the server's copy (412, then written anyway): a change made there in between was lost.
     */
    @Test fun googleChangeIsNotPushedAgainOverALaterOne() = runBlocking {
        val server = SimGoogle(Random(2))
        val side = google(server)
        side.s.create(Sim.event(side.colls[0], "a@wm", "Lunch", Sim.today.plusDays(5), false), "you")
        assertTrue(side.sync().ok)
        val m = side.series().single().master
        side.s.edit(m.id, m.start.local, m.copy(title = "Lunch here"), EditScope.ALL, "you")
        server.failOn = { method, url -> method == "GET" && url.contains("/events?") }
        assertFalse(side.sync().ok)
        server.failOn = null
        val e = server.cals["c0"]!!.values.single()
        assertEquals("Lunch here", e.str("summary"))
        server.touch("c0", JsonObject(e + ("summary" to JsonPrimitive("Lunch there"))))
        server.writes = 0
        assertTrue(side.sync().ok)
        assertEquals(0, server.writes)
        assertEquals("Lunch there", side.series().single().master.title)
    }

    /** Regression: when the calendar's own reminders could not be read, 10 minutes was guessed and written into every event read then. */
    @Test fun googleDefaultRemindersAreNotGuessed() = runBlocking {
        val server = SimGoogle(Random(3))
        val side = google(server)
        val day = Sim.today.plusDays(6)
        server.touch("c0", kotlinx.serialization.json.buildJsonObject {
            put("id", JsonPrimitive("r1")); put("iCalUID", JsonPrimitive("r1@google.com")); put("summary", JsonPrimitive("Dentist")); put("status", JsonPrimitive("confirmed"))
            put("start", kotlinx.serialization.json.buildJsonObject { put("dateTime", JsonPrimitive("${day}T09:00:00+06:00")) })
            put("end", kotlinx.serialization.json.buildJsonObject { put("dateTime", JsonPrimitive("${day}T10:00:00+06:00")) })
        })
        server.failOn = { _, url -> url.contains("/calendarList/") }
        assertFalse(side.sync().ok)
        server.failOn = null
        assertTrue(side.sync().ok)
        val alarms = side.series().map { s -> s.master.alarms.map { it.minutesBefore } }
        assertTrue(alarms.toString(), alarms.isNotEmpty() && alarms.all { it == listOf(30) })
    }

    /**
     * Regression: on Outlook, an occurrence changed here for the first time was written over the
     * whole series (its graph:id was the series'), and one deleted here was never deleted there.
     */
    @Test fun graphOccurrenceEditsAndDeletesReachTheirInstances() = runBlocking {
        val server = SimGraph(Random(5))
        val side = graph(server)
        side.s.create(Sim.event(side.colls[0], "w@wm", "Weekly", Sim.today.plusDays(10), true), "you")
        assertTrue(side.sync().ok)
        editOccurrence(side, "Weekly moved", 1)
        assertTrue(side.sync().ok)
        val (m, o) = side.series().single()
        val third = Expansion.occurrences(m, o, Sim.window, Sim.zone, side.s.collection(m.collectionId)!!)[3].key.occurrence
        side.s.delete(m.id, third, EditScope.THIS, "you")
        assertTrue(side.sync().ok)
        val master = server.cals["g0"]!!.values.single()
        assertEquals("Weekly", master.str("subject"))
        assertEquals(listOf("Weekly moved"), server.exceptions[master.str("id")]!!.values.map { it.str("subject") })
        assertEquals(1, server.cancelled[master.str("id")]!!.size)
        assertEquals(server.view().series, Sim.localView(side.s, side.colls).series)
        assertEquals(4, Sim.localView(side.s, side.colls).series.values.single().days.size)
    }

    /** Regression: a failure listing a series' instances was read as none, and its changed and deleted days were dropped here. */
    @Test fun graphInstancesFailureFailsTheRound() = runBlocking {
        val server = SimGraph(Random(6))
        val side = graph(server)
        side.s.create(Sim.event(side.colls[0], "w@wm", "Weekly", Sim.today.plusDays(10), true), "you")
        assertTrue(side.sync().ok)
        editOccurrence(side, "Weekly moved", 1)
        assertTrue(side.sync().ok)
        server.change(Random(7), 99) // something changes, so the calendar is read again
        // The read of the whole series' instances, not the narrow lookups a push makes.
        server.failOn = { _, url -> url.contains("/instances?startDateTime=" + Sim.today.minusYears(1)) }
        val r = side.sync()
        server.failOn = null
        assertFalse(r.ok)
        assertTrue(side.sync().ok)
        assertEquals(server.view().series, Sim.localView(side.s, side.colls).series)
    }

    /** Regression: a sync-collection answer cut short (507) was taken as all of it; the rest came only rounds later. */
    @Test fun davTruncatedChangesAreReadInOneRound() = runBlocking {
        val server = SimDav(Random(8))
        val side = dav(server)
        assertTrue(side.sync().ok)
        repeat(11) { server.put("/dav/c0/r$it.ics", com.wasimaster.wmcalendar.engine.ics.IcsCodec.encode(listOf(IcsSeries(Sim.event(0, "r$it", "R$it", Sim.today.plusDays(3L + it), false))))) }
        assertTrue(side.sync().ok)
        assertEquals(11, side.series().size)
        assertEquals(server.view().series, Sim.localView(side.s, side.colls).series)
    }

    /** Regression: a create whose answer was lost was sent again and made a second event on Outlook. */
    @Test fun graphCreateSentTwiceMakesOneEvent() = runBlocking {
        val server = SimGraph(Random(9))
        val side = graph(server)
        side.s.create(Sim.event(side.colls[0], "a@wm", "Once", Sim.today.plusDays(4), false), "you")
        server.loseAnswerOn = { method, _ -> method == "POST" }
        assertFalse(side.sync().ok)
        server.loseAnswerOn = null
        assertTrue(side.sync().ok)
        assertEquals(listOf("Once"), server.cals["g0"]!!.values.map { it.str("subject") })
        assertEquals(server.view().series, Sim.localView(side.s, side.colls).series)
    }

    /**
     * Regression: an event changed here while a pull was under way was written over by the
     * server's copy, and the next push sent that copy back: the change made here was lost.
     */
    @Test fun aChangeMadeDuringAPullSurvivesAndGoesUp() = runBlocking {
        val server = SimGoogle(Random(10))
        val side = google(server)
        side.s.create(Sim.event(side.colls[0], "a@wm", "Lunch", Sim.today.plusDays(5), false), "you")
        assertTrue(side.sync().ok)
        val e = server.cals["c0"]!!.values.single()
        server.touch("c0", JsonObject(e + ("summary" to JsonPrimitive("Lunch there"))))
        server.onList = {
            server.onList = null
            val m = side.s.itemNow(side.s.itemsWithExtra(side.colls[0], com.wasimaster.wmcalendar.sync.google.GoogleCodec.ID).values.single())!!
            runBlocking { side.s.edit(m.id, m.start.local, m.copy(title = "Lunch here"), EditScope.ALL, "you") }
        }
        assertTrue(side.sync().ok)
        assertEquals("Lunch here", side.series().single().master.title)
        assertTrue(side.sync().ok)
        assertEquals("Lunch here", server.cals["c0"]!!.values.single().str("summary"))
        assertEquals(server.view().series, Sim.localView(side.s, side.colls).series)
    }
}
