package com.wasimaster.wmcalendar.sync.sim

import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.CollectionKeys
import com.wasimaster.wmcalendar.engine.EditScope
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmcalendar.sync.Http
import com.wasimaster.wmcalendar.sync.SyncEngine
import com.wasimaster.wmcalendar.sync.dav.CalDavSync
import com.wasimaster.wmcalendar.sync.graph.GraphSync
import com.wasimaster.wmsuite.calendar.RRuleCodec
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import com.wasimaster.wmsuite.time.atTime
import com.wasimaster.wmsuite.time.minusDays
import com.wasimaster.wmsuite.time.plusDays
import com.wasimaster.wmsuite.time.plusYears
import org.junit.Test
import java.util.Random

/** Fourth pass: repeats Outlook cannot hold, the occurrence-change window, moved away and back while deleted there, Outlook's UIDs. */
class PassFourTest {
    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.content

    @Test fun outlookTakesWhatItCanHoldAndSyncHealthSaysWhatItCannot() = runBlocking {
        val server = SimGraph(Random(1))
        val side = PassThreeTest.graph(server)
        val c = side.colls[0]
        val day = Sim.today.plusDays(5)
        // An added date, a second rule, and a rule with no Outlook pattern (the last weekday of each month).
        side.s.create(Sim.event(c, "rd@wm", "Rd", day, true).copy(rdates = listOf(TimeSpec.Zoned(day.plusDays(2).atTime(9, 0), Sim.zone))), "you")
        side.s.create(Sim.event(c, "two@wm", "Two", day, true).copy(rules = listOf(RRuleCodec.parse("FREQ=WEEKLY;COUNT=5"), RRuleCodec.parse("FREQ=MONTHLY;BYMONTHDAY=28;COUNT=2"))), "you")
        side.s.create(Sim.event(c, "pos@wm", "Pos", day, false).copy(rules = listOf(RRuleCodec.parse("FREQ=MONTHLY;BYDAY=MO,TU,WE,TH,FR;BYSETPOS=-1;COUNT=4"))), "you")
        side.s.create(Sim.event(c, "fine@wm", "Fine", day, true), "you")
        val shown = Sim.localView(side.s, side.colls).series
        assertTrue(side.sync().ok)
        // Each went up, as far as Outlook can hold it: the rule it cannot is left out, the event written once.
        val there = server.cals["g0"]!!.values.associateBy { it.str("subject") }
        assertEquals(setOf("Rd", "Two", "Pos", "Fine"), there.keys)
        assertNull(there["Pos"]!!["recurrence"])
        assertNotNull(there["Two"]!!["recurrence"])
        // Read back, nothing here changed, and a quiet round writes nothing.
        assertTrue(side.sync().ok)
        assertEquals(shown, Sim.localView(side.s, side.colls).series)
        server.writes = 0
        assertTrue(side.sync().ok)
        assertEquals(0, server.writes)
        assertEquals(shown, Sim.localView(side.s, side.colls).series)
        // Sync Health is told, one line an event; the run itself went well.
        val problems = side.s.accountStore.extra(side.account)[SyncEngine.PROBLEMS]!!.lines()
        assertEquals(3, problems.size)
        assertTrue(problems.toString(), problems.any { it.startsWith("“Pos”") } && problems.none { "Fine" in it })
        assertNull(side.s.accountStore.log(side.account, 1).single().let { if (it.ok) null else it.message })

        // A change made on Outlook still comes here, and the repeat here stays.
        val pid = there["Pos"]!!.str("id")!!
        server.cals["g0"]!![pid] = JsonObject(server.cals["g0"]!![pid]!! + mapOf("subject" to JsonPrimitive("Pos moved"), "changeKey" to JsonPrimitive("x1")))
        assertTrue(side.sync().ok)
        val pos = side.series().single { it.master.uid == "pos@wm" }.master
        assertEquals("Pos moved", pos.title)
        assertEquals("FREQ=MONTHLY;COUNT=4;BYDAY=MO,TU,WE,TH,FR;BYSETPOS=-1", RRuleCodec.format(pos.rules.single()).let { RRuleCodec.format(RRuleCodec.parse(it)) })
        // A repeat given there is Outlook's to give: taken, and the problem goes with it.
        val tid = there["Two"]!!.str("id")!!
        server.cals["g0"]!![tid] = JsonObject(server.cals["g0"]!![tid]!! + mapOf("changeKey" to JsonPrimitive("x2"), "recurrence" to buildJsonObject {
            put("pattern", buildJsonObject { put("type", "daily"); put("interval", 1) })
            put("range", buildJsonObject { put("type", "numbered"); put("numberOfOccurrences", 3); put("startDate", day.toString()); put("recurrenceTimeZone", "Asia/Dhaka") })
        }))
        assertTrue(side.sync().ok)
        val two = side.series().single { it.master.uid == "two@wm" }.master
        assertEquals(listOf("FREQ=DAILY;COUNT=3"), two.rules.map { RRuleCodec.format(it) })
        assertNull(two.extra[GraphSync.PROBLEM])
        assertEquals(2, side.s.accountStore.extra(side.account)[SyncEngine.PROBLEMS]!!.lines().size)
        // A changed occurrence of the one Outlook holds once stays here, and asks Outlook nothing it would refuse.
        server.log.clear()
        val p = side.series().single { it.master.uid == "pos@wm" }.master
        val occ = com.wasimaster.wmcalendar.engine.Expansion.occurrences(p, emptyList(), Sim.window, Sim.zone, side.s.collection(c)!!)[1].key.occurrence
        side.s.edit(p.id, occ, p.copy(start = p.start.withLocal(occ), end = p.start.withLocal(occ).plus(p.duration), title = "Pos once"), EditScope.THIS, "you")
        assertTrue(side.sync().ok)
        assertTrue(server.log.toString(), server.log.none { "/instances" in it && pid in it })
        assertTrue(Sim.localView(side.s, side.colls).series["Pos"]!!.days.values.any { it.startsWith("Pos once") })
        // Given a repeat Outlook can hold here: written whole, and nothing is left to report for it.
        val p2 = side.series().single { it.master.uid == "pos@wm" }.master
        side.s.edit(p2.id, p2.start.local, p2.copy(rules = listOf(RRuleCodec.parse("FREQ=MONTHLY;COUNT=4"))), EditScope.ALL, "you")
        assertTrue(side.sync().ok)
        assertNotNull(server.cals["g0"]!![pid]!!["recurrence"])
        assertEquals(listOf("“Rd”"), side.s.accountStore.extra(side.account)[SyncEngine.PROBLEMS]!!.lines().map { it.substringBefore(':') })
    }

    @Test fun outlooksOccurrenceLinkWatchesAMonthBackAndAYearOn() = runBlocking {
        val server = SimGraph(Random(2))
        PassThreeTest.graph(server)
        val first = server.log.first { "calendarView/delta?startDateTime=" in it }
        assertTrue(first, "startDateTime=${Sim.today.minusDays(30)}T" in first)
        assertTrue(first, "endDateTime=${Sim.today.plusYears(1).plusDays(1)}T" in first)
    }

    /**
     * Seeds past the four each simulation runs that found a bug in this pass: Outlook 168 (moved
     * away and back here while deleted there, it was written again).
     */
    @Test fun seedsThatFoundBugs() = runBlocking {
        for (seed in listOf(168L)) {
            // As GraphSimTest sets it up, so the seed plays out the same.
            val server = SimGraph(Random(seed * 17 + 3))
            val s = Sim.store()
            val account = s.accountStore.addWithCalendars(SourceKind.MSGRAPH, "ana@outlook.com", "", "ana@outlook.com", emptyMap()) { a ->
                listOf("g0", "g1").map { Collection(accountId = a, source = SourceKind.MSGRAPH, name = it, color = 0, key = "graph:$it", remoteId = it) }
            }
            var refresh = "r0"
            val oauth = com.wasimaster.wmcalendar.sync.oauth.OAuthClient(server, com.wasimaster.wmcalendar.sync.oauth.OAuthClient.MICROSOFT, "client", clock = { 0L })
            val engine = SyncEngine(s, Http { _, _ -> error("no") }, { Sim.zone }, { Sim.now }, restFor = { com.wasimaster.wmcalendar.sync.oauth.RestJson(server) { oauth.access(refresh) { refresh = it } } })
            Sim.run(seed, 40, s, s.collections.value.filter { it.accountId == account }.sortedBy { it.remoteId }.map { it.id }, server, wholeOnly = false) { engine.sync(account) }
        }
    }

    @Test fun movedAwayAndBackOnOutlook() = runBlocking {
        for (edited in listOf(false, true)) {
            val server = SimGraph(Random(3))
            val side = PassThreeTest.graph(server)
            side.s.create(Sim.event(side.colls[0], "mv@wm", "Mv", Sim.today.plusDays(4), false), "you")
            assertTrue(side.sync().ok)
            val id = server.cals["g0"]!!.values.single().str("id")!!
            server.remove("g0", id)
            val m = side.series().single().master
            side.s.move(m.id, side.colls[1], "you")
            side.s.move(m.id, side.colls[0], "you")
            if (edited) side.series().single().master.let { side.s.edit(it.id, it.start.local, it.copy(title = "Mv v2"), EditScope.ALL, "you") }
            assertTrue(side.sync().ok)
            // Deleted there wins over a move; an edit made here wins over the delete.
            assertEquals(if (edited) listOf("Mv v2") else emptyList(), server.cals.values.flatMap { it.values }.map { it.str("subject") })
            assertEquals(if (edited) listOf("Mv v2") else emptyList(), side.series().map { it.master.title })
        }
    }

    @Test fun movedAwayAndBackOnGoogle() = runBlocking {
        for (edited in listOf(false, true)) {
            val server = SimGoogle(Random(3))
            val side = PassThreeTest.google(server)
            side.s.create(Sim.event(side.colls[0], "mv@wm", "Mv", Sim.today.plusDays(4), false), "you")
            assertTrue(side.sync().ok)
            server.remove("c0", server.masters("c0").single().str("id")!!)
            val m = side.series().single().master
            side.s.move(m.id, side.colls[1], "you")
            side.s.move(m.id, side.colls[0], "you")
            if (edited) side.series().single().master.let { side.s.edit(it.id, it.start.local, it.copy(title = "Mv v2"), EditScope.ALL, "you") }
            assertTrue(side.sync().ok)
            assertEquals(if (edited) listOf("Mv v2") else emptyList(), (server.masters("c0") + server.masters("c1")).map { it.str("summary") })
            assertEquals(if (edited) listOf("Mv v2") else emptyList(), side.series().map { it.master.title })
        }
    }

    @Test fun movedAwayAndBackOnCalDav() = runBlocking {
        for (edited in listOf(false, true)) {
            val server = SimDav(Random(3))
            val s = Sim.store()
            val account = s.accountStore.addWithCalendars(SourceKind.CALDAV, "ana", "${server.host}/dav/", "ana", emptyMap()) { a ->
                server.colls.keys.map { Collection(accountId = a, source = SourceKind.CALDAV, name = it, color = 0, key = CollectionKeys.dav(server.host + it), remoteId = server.host + it) }
            }
            val engine = SyncEngine(s, Http { _, _ -> error("no") }, { Sim.zone }, { Sim.now }, davFor = { server })
            val colls = s.collections.value.filter { it.accountId == account }.sortedBy { it.remoteId }.map { it.id }
            assertTrue(engine.sync(account).ok)
            s.create(Sim.event(colls[0], "mv@wm", "Mv", Sim.today.plusDays(4), false), "you")
            assertTrue(engine.sync(account).ok)
            val m = s.exportSeries(colls).single().master
            server.delete(java.net.URI(m.extra[CalDavSync.HREF]!!).rawPath)
            s.move(m.id, colls[1], "you")
            s.move(m.id, colls[0], "you")
            if (edited) s.exportSeries(colls).single().master.let { s.edit(it.id, it.start.local, it.copy(title = "Mv v2"), EditScope.ALL, "you") }
            assertTrue(engine.sync(account).ok)
            // And stays so: a copy here that lost its address would be written again as new.
            assertTrue(engine.sync(account).ok)
            assertEquals(if (edited) listOf("Mv v2") else emptyList(), server.view().series.keys.map { k -> server.view().series[k]!!.days.values.first().substringBefore('|') })
            assertEquals(if (edited) listOf("Mv v2") else emptyList(), s.exportSeries(colls).map { it.master.title })
        }
    }

    /**
     * An occurrence changed here whose instance Google could not find keeps its series' Google id, copied
     * with its fields. Read back by that id, it stood in for its series: a change to the series made there
     * then rebuilt the series without its changed occurrences.
     */
    @Test fun anOccurrenceStillHoldingItsSeriesIdIsNotTakenForTheSeries() = runBlocking {
        val server = SimGoogle(Random(5))
        var hide = false
        val http = com.wasimaster.wmcalendar.sync.dav.DavHttp { m, u, h, b, t ->
            if (hide && m == "GET" && "/instances" in u) com.wasimaster.wmcalendar.sync.HttpResponse(200, emptyMap(), """{"items":[]}""".toByteArray(), u)
            else server.request(m, u, h, b, t)
        }
        val s = Sim.store()
        val account = s.accountStore.addWithCalendars(SourceKind.GOOGLE, "ana@gmail.com", "", "ana@gmail.com", emptyMap()) { a ->
            listOf("c0", "c1").map { Collection(accountId = a, source = SourceKind.GOOGLE, name = it, color = 0, key = "google:$it", remoteId = it) }
        }
        val oauth = com.wasimaster.wmcalendar.sync.oauth.OAuthClient(http, com.wasimaster.wmcalendar.sync.oauth.OAuthClient.GOOGLE, "client", clock = { 0L })
        val engine = SyncEngine(s, Http { _, _ -> error("no") }, { Sim.zone }, { Sim.now }, restFor = { com.wasimaster.wmcalendar.sync.oauth.RestJson(http) { oauth.access("refresh") } })
        val colls = s.collections.value.filter { it.accountId == account }.sortedBy { it.remoteId }.map { it.id }
        assertTrue(engine.sync(account).ok)
        s.create(Sim.event(colls[0], "wk@wm", "Wk", Sim.today.plusDays(4), true), "you")
        assertTrue(engine.sync(account).ok)
        hide = true
        val (m, o) = s.exportSeries(colls).single()
        val occ = com.wasimaster.wmcalendar.engine.Expansion.occurrences(m, o, Sim.window, Sim.zone, s.collection(m.collectionId)!!)[2].key.occurrence
        s.edit(m.id, occ, m.copy(start = m.start.withLocal(occ), end = m.start.withLocal(occ).plus(m.duration), title = "Wk once"), EditScope.THIS, "you")
        assertTrue(engine.sync(account).ok)
        val gid = server.masters("c0").single().str("id")!!
        server.touch("c0", JsonObject(server.cals["c0"]!![gid]!! + ("summary" to JsonPrimitive("Wk there"))))
        assertTrue(engine.sync(account).ok)
        val (m2, o2) = s.exportSeries(colls).single()
        assertTrue(m2.isRecurring)
        assertNull(m2.recurrenceId)
        assertEquals("Wk there", m2.title)
        assertEquals(listOf("Wk once"), o2.map { it.title })
    }

    /** An event made here keeps its UID here; Outlook's own is kept beside it, for a reply or an invitation that names that one. */
    @Test fun outlooksUidIsKeptAndFound() = runBlocking {
        val server = SimGraph(Random(4))
        val side = PassThreeTest.graph(server)
        side.s.create(Sim.event(side.colls[0], "mine@wm", "Mine", Sim.today.plusDays(4), true), "you")
        assertTrue(side.sync().ok)
        val e = server.cals["g0"]!!.values.single()
        val outlook = e.str("iCalUId")!!
        val m = side.series().single().master
        assertEquals("mine@wm", m.uid)
        assertEquals(outlook, m.extra[GraphSync.UID])
        assertEquals(m.id, GraphSync.byOutlookUid(side.s, side.account, outlook))
        // Still there after reads, a move to the other calendar and back on Outlook's side of things.
        side.s.move(m.id, side.colls[1], "you")
        assertTrue(side.sync().ok)
        val moved = side.series().single().master
        assertEquals("mine@wm", moved.uid)
        assertEquals(server.cals["g1"]!!.values.single().str("iCalUId"), moved.extra[GraphSync.UID])
        assertEquals(moved.id, GraphSync.byOutlookUid(side.s, side.account, moved.extra[GraphSync.UID]!!))
        assertFalse(GraphSync.byOutlookUid(side.s, side.account, "nobody") != null)
    }
}
