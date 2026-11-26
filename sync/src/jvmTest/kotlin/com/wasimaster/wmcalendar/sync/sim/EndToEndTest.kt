package com.wasimaster.wmcalendar.sync.sim

import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.CollectionKeys
import com.wasimaster.wmcalendar.engine.EditScope
import com.wasimaster.wmcalendar.engine.Expansion
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.ics.IcsCodec
import com.wasimaster.wmcalendar.engine.ics.IcsSeries
import com.wasimaster.wmcalendar.engine.ics.ImportMode
import com.wasimaster.wmcalendar.sync.Http
import com.wasimaster.wmcalendar.sync.SyncEngine
import com.wasimaster.wmcalendar.sync.google.GoogleCodec
import com.wasimaster.wmcalendar.sync.oauth.OAuthClient
import com.wasimaster.wmcalendar.sync.oauth.RestJson
import com.wasimaster.wmsuite.time.plusDays
import com.wasimaster.wmsuite.time.plusHours
import com.wasimaster.wmsuite.time.toLocalDate
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.toJavaLocalDate
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.format.DateTimeFormatter
import java.util.Random

/**
 * End to end across engine, data and sync: a calendar file as other apps write it is
 * imported (IcsCodec into CalendarStore), synced up to a server, changed on both sides and
 * synced again; what each occurrence shows (times, zones, whole days, reminders, place, notes)
 * must survive every round trip.
 */
class EndToEndTest {
    private val day = DateTimeFormatter.BASIC_ISO_DATE
    private fun d(n: Long): String = Sim.today.plusDays(n).toJavaLocalDate().format(day)

    /** An export in the shape Outlook and Google write: a Windows zone name with its VTIMEZONE, alarms, an override, whole days, a floating time, another zone. */
    private fun file(): String = """
        BEGIN:VCALENDAR
        VERSION:2.0
        PRODID:-//Microsoft Corporation//Outlook 16.0 MIMEDIR//EN
        BEGIN:VTIMEZONE
        TZID:Eastern Standard Time
        BEGIN:STANDARD
        DTSTART:16011104T020000
        RRULE:FREQ=YEARLY;BYDAY=1SU;BYMONTH=11
        TZOFFSETFROM:-0400
        TZOFFSETTO:-0500
        END:STANDARD
        BEGIN:DAYLIGHT
        DTSTART:16010311T020000
        RRULE:FREQ=YEARLY;BYDAY=2SU;BYMONTH=3
        TZOFFSETFROM:-0500
        TZOFFSETTO:-0400
        END:DAYLIGHT
        END:VTIMEZONE
        BEGIN:VEVENT
        UID:team-sync@example.com
        SUMMARY:Team sync
        DESCRIPTION:Agenda: budget\, hiring\nBring numbers
        LOCATION:Room 4
        CATEGORIES:Work
        CLASS:PRIVATE
        ORGANIZER;CN=Ana:mailto:ana@example.com
        ATTENDEE;CN=Bo;PARTSTAT=ACCEPTED:mailto:bo@example.com
        DTSTART;TZID=Eastern Standard Time:${d(7)}T093000
        DTEND;TZID=Eastern Standard Time:${d(7)}T100000
        RRULE:FREQ=WEEKLY;COUNT=6
        EXDATE;TZID=Eastern Standard Time:${d(21)}T093000
        BEGIN:VALARM
        ACTION:DISPLAY
        TRIGGER:-PT15M
        END:VALARM
        BEGIN:VALARM
        ACTION:DISPLAY
        TRIGGER:-P1D
        END:VALARM
        END:VEVENT
        BEGIN:VEVENT
        UID:team-sync@example.com
        RECURRENCE-ID;TZID=Eastern Standard Time:${d(14)}T093000
        SUMMARY:Team sync (moved)
        LOCATION:Room 4
        DTSTART;TZID=Eastern Standard Time:${d(14)}T110000
        DTEND;TZID=Eastern Standard Time:${d(14)}T113000
        BEGIN:VALARM
        ACTION:DISPLAY
        TRIGGER:-PT15M
        END:VALARM
        END:VEVENT
        BEGIN:VEVENT
        UID:conf@example.com
        SUMMARY:Conference
        DTSTART;VALUE=DATE:${d(30)}
        DTEND;VALUE=DATE:${d(33)}
        TRANSP:TRANSPARENT
        END:VEVENT
        BEGIN:VEVENT
        UID:gym@example.com
        SUMMARY:Gym
        DTSTART:${d(9)}T070000
        DTEND:${d(9)}T080000
        END:VEVENT
        BEGIN:VEVENT
        UID:london@example.com
        SUMMARY:Call with London
        URL:https://example.com/call
        DTSTART;TZID=Europe/London:${d(12)}T160000
        DTEND;TZID=Europe/London:${d(12)}T170000
        BEGIN:VALARM
        ACTION:DISPLAY
        TRIGGER:-PT10M
        END:VALARM
        BEGIN:VALARM
        ACTION:DISPLAY
        TRIGGER;RELATED=END:-PT5M
        END:VALARM
        END:VEVENT
        BEGIN:VEVENT
        UID:standup@example.com
        SUMMARY:Standup
        DTSTART;TZID=America/New_York:${d(40)}T090000
        DTEND;TZID=America/New_York:${d(40)}T091500
        RRULE:FREQ=DAILY;UNTIL=${d(44)}T000000Z
        END:VEVENT
        END:VCALENDAR
    """.trimIndent().replace("\n", "\r\n")

    /** What the person sees of every occurrence: title, when (as instants, or days), place, notes, reminders, free or busy, privacy. */
    /** [held]: only what Google holds (no tags, link, floating time or reminder before the end), for comparing with its copy. */
    private fun shown(series: List<IcsSeries>, held: Boolean = false): List<String> {
        val nowhere = Collection(id = 1, accountId = 0, source = SourceKind.LOCAL, name = "x", color = 0)
        return series.flatMap { raw ->
            val s = Sim.numbered(raw)
            Expansion.occurrences(s.master.copy(id = 1), s.overrides, Sim.window, Sim.zone, nowhere).map { i ->
                val it: Item = if (i.itemId == 1L) s.master else s.overrides.first { o -> o.id == i.itemId }
                val time = if (i.allDay) "${i.startLocal.toLocalDate()}..${i.endDay}" else "${i.start}..${i.end}"
                // Floating, whole day, or the zone it keeps its time in.
                val clock = when (val t = it.start) { is com.wasimaster.wmcalendar.engine.TimeSpec.Zoned -> t.zone.id; else -> t.javaClass.simpleName }
                val alarms = it.alarms.filter { a -> !held || com.wasimaster.wmcalendar.sync.Carry.sendable(a) }.map { a -> "${a.minutesBefore}" + (if (a.fromEnd) " before the end" else "") }.sorted()
                val common = listOf(i.title, time, it.location, it.description.trim(), alarms, if (it.busy) "busy" else "free", it.privacy, it.attendees.map { a -> "${a.email}:${a.partstat}" })
                (if (held) common else common + listOf(clock, it.categories, it.url, it.organizer)).joinToString(" | ")
            }
        }.sorted()
    }

    private suspend fun imported(s: CalendarStore, cid: Long): List<String> {
        val cal = IcsCodec.decode(file(), Sim.zone)
        s.import(cid, cal.series, ImportMode.REPLACE, "Import", actor = "import")
        return shown(s.exportSeries(listOf(cid)))
    }

    private fun graphSide(server: SimGraph): Triple<CalendarStore, Long, SyncEngine> = runBlocking {
        val s = Sim.store()
        val account = s.accountStore.addWithCalendars(SourceKind.MSGRAPH, "ana@outlook.com", "", "ana@outlook.com", emptyMap()) { a ->
            listOf("g0", "g1").map { Collection(accountId = a, source = SourceKind.MSGRAPH, name = it, color = 0, key = "graph:$it", remoteId = it) }
        }
        val oauth = OAuthClient(server, OAuthClient.MICROSOFT, "client", clock = { 0L })
        val engine = SyncEngine(s, Http { _, _ -> error("no") }, { Sim.zone }, { Sim.now }, restFor = { RestJson(server) { oauth.access("r0") } })
        assertTrue(engine.sync(account).ok)
        Triple(s, account, engine)
    }

    private fun googleSide(server: SimGoogle): Triple<CalendarStore, Long, SyncEngine> = runBlocking {
        val s = Sim.store()
        val account = s.accountStore.addWithCalendars(SourceKind.GOOGLE, "ana@gmail.com", "", "ana@gmail.com", emptyMap()) { a ->
            listOf("c0", "c1").map { Collection(accountId = a, source = SourceKind.GOOGLE, name = it, color = 0, key = "google:$it", remoteId = it) }
        }
        val oauth = OAuthClient(server, OAuthClient.GOOGLE, "client", clock = { 0L })
        val engine = SyncEngine(s, Http { _, _ -> error("no") }, { Sim.zone }, { Sim.now }, restFor = { RestJson(server) { oauth.access("refresh") } })
        assertTrue(engine.sync(account).ok)
        Triple(s, account, engine)
    }

    private fun davSide(server: SimDav): Triple<CalendarStore, Long, SyncEngine> = runBlocking {
        val s = Sim.store()
        val account = s.accountStore.addWithCalendars(SourceKind.CALDAV, "ana", "${server.host}/dav/", "ana", emptyMap()) { a ->
            server.colls.keys.map { Collection(accountId = a, source = SourceKind.CALDAV, name = it, color = 0, key = CollectionKeys.dav(server.host + it), remoteId = server.host + it) }
        }
        val engine = SyncEngine(s, Http { _, _ -> error("no") }, { Sim.zone }, { Sim.now }, davFor = { server })
        assertTrue(engine.sync(account).ok)
        Triple(s, account, engine)
    }

    private fun first(s: CalendarStore, account: Long) = s.collections.value.filter { it.accountId == account }.minBy { it.remoteId!! }.id

    /** The changes made here after the first sync: the gym moved an hour later, one occurrence's reminder changed. */
    private suspend fun editHere(s: CalendarStore, cid: Long) {
        val all = s.exportSeries(listOf(cid))
        val gym = all.single { it.master.title == "Gym" }.master
        s.edit(gym.id, gym.start.local, gym.copy(start = gym.start.withLocal(gym.start.local.plusHours(1)), end = gym.end.withLocal(gym.end.local.plusHours(1))), EditScope.ALL, "you")
        val london = all.single { it.master.title == "Call with London" }.master
        s.edit(london.id, london.start.local, london.copy(alarms = london.alarms.map { if (it.fromEnd) it else it.copy(minutesBefore = 30) }), EditScope.ALL, "you")
    }

    private fun expectedAfterEdits(before: List<String>, serverTitle: String): List<String> = before.map {
        when {
            it.startsWith("Gym |") -> it.replace(Regex("T(\\d\\d):00:00Z")) { m -> "T%02d:00:00Z".format(m.groupValues[1].toInt() + 1) }
            it.startsWith("Call with London |") -> it.replace("| [10, 5 before the end] |", "| [30, 5 before the end] |")
            it.startsWith("Conference |") -> it.replace("Conference |", "$serverTitle |")
            else -> it
        }
    }.sorted()

    @Test fun anImportedFileSurvivesCalDav() = runBlocking {
        val server = SimDav(Random(31))
        val (s, account, engine) = davSide(server)
        val cid = first(s, account)
        val before = imported(s, cid)
        assertTrue(engine.sync(account).ok)
        assertTrue(engine.sync(account).ok)
        assertEquals(before, shown(s.exportSeries(listOf(cid))))
        assertEquals(before, shown(server.colls["/dav/c0/"]!!.values.map { IcsCodec.decode(it.first, Sim.zone).series.single() }))
        // Changed on the server (the conference renamed) and here.
        val (path, ics) = server.colls["/dav/c0/"]!!.entries.first { "Conference" in it.value.first }.let { it.key to it.value.first }
        server.put(path, ics.replace("SUMMARY:Conference", "SUMMARY:Conference 2027"))
        editHere(s, cid)
        assertTrue(engine.sync(account).ok)
        assertTrue(engine.sync(account).ok)
        val want = expectedAfterEdits(before, "Conference 2027")
        assertEquals(want, shown(s.exportSeries(listOf(cid))))
        assertEquals(want, shown(server.colls["/dav/c0/"]!!.values.map { IcsCodec.decode(it.first, Sim.zone).series.single() }))
    }

    @Test fun anImportedFileSurvivesGoogle() = runBlocking {
        val server = SimGoogle(Random(32))
        val (s, account, engine) = googleSide(server)
        val cid = first(s, account)
        val before = imported(s, cid)
        assertTrue(engine.sync(account).ok)
        assertTrue(engine.sync(account).ok)
        assertEquals(before, shown(s.exportSeries(listOf(cid))))
        assertEquals(shown(s.exportSeries(listOf(cid)), held = true), shown(GoogleCodec.series(server.cals["c0"]!!.values.toList(), 0, Sim.zone, listOf(30)), held = true))
        val conf = server.masters("c0").single { (it["summary"] as JsonPrimitive).content == "Conference" }
        server.touch("c0", JsonObject(conf + ("summary" to JsonPrimitive("Conference 2027"))))
        editHere(s, cid)
        assertTrue(engine.sync(account).ok)
        assertTrue(engine.sync(account).ok)
        val want = expectedAfterEdits(before, "Conference 2027")
        assertEquals(want, shown(s.exportSeries(listOf(cid))))
        assertEquals(shown(s.exportSeries(listOf(cid)), held = true), shown(GoogleCodec.series(server.cals["c0"]!!.values.toList(), 0, Sim.zone, listOf(30)), held = true))
    }

    @Test fun anImportedFileSurvivesOutlook() = runBlocking {
        val server = SimGraph(Random(33))
        val (s, account, engine) = graphSide(server)
        val cid = first(s, account)
        val before = imported(s, cid)
        assertTrue(engine.sync(account).ok)
        assertTrue(engine.sync(account).ok)
        assertEquals(before, shown(s.exportSeries(listOf(cid))))
        val conf = server.cals["g0"]!!.values.single { (it["subject"] as JsonPrimitive).content == "Conference" }
        server.cals["g0"]!![(conf["id"] as JsonPrimitive).content] = JsonObject(conf + ("subject" to JsonPrimitive("Conference 2027")) + ("changeKey" to JsonPrimitive("ck-edit")))
        editHere(s, cid)
        assertTrue(engine.sync(account).ok)
        assertTrue(engine.sync(account).ok)
        assertEquals(expectedAfterEdits(before, "Conference 2027"), shown(s.exportSeries(listOf(cid))))
    }
}
