package com.wasimaster.wmcalendar.data

import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmcalendar.engine.UndoToken
import com.wasimaster.wmcalendar.engine.ics.IcsSeries
import com.wasimaster.wmsuite.calendar.RRuleCodec
import com.wasimaster.wmsuite.time.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Instant

/** Leftovers of the second pass: the clock going back, no-op undos, source keys, the schema climbing to 5. */
class StorePassThreeTest {
    private val zone = zoneOf("Asia/Dhaka")
    private val day = LocalDate.of(2026, 11, 23)
    private var now = Instant.parse("2026-11-23T03:00:00Z")

    private fun store(sql: Sql = JdbcSql()): Pair<CalendarStore, Long> {
        val s = CalendarStore(sql, clock = { now }, io = Dispatchers.Unconfined, today = { day })
        return s to (s.ensureStarterCalendar("On this phone", "Personal", 0xFF3366CC.toInt()) ?: s.collections.value.first().id)
    }

    private fun at(d: Int, h: Int) = TimeSpec.Zoned(LocalDateTime.of(2026, 11, d, h, 0), zone)

    @Test fun changesAfterTheClockWentBackAreStillNews() = runTest {
        val (s, cal) = store()
        s.applyRemote(cal, listOf(IcsSeries(Item(collectionId = 0, uid = "a", title = "Standup", start = at(24, 10)))), emptySet(), "dav:href", "Sync")
        // The person looks: the moment, and where the journal stood.
        val seen = now
        val mark = s.changesMark()
        // The phone's clock is put back an hour, and a sync brings something new.
        now = now.minus(Duration.ofHours(1))
        s.applyRemote(cal, listOf(IcsSeries(Item(collectionId = 0, uid = "b", title = "Review", start = at(25, 10)))), emptySet(), "dav:href", "Sync")
        assertTrue(s.changesSince(seen).isEmpty())
        val news = s.changesSince(seen, afterMark = mark)
        assertEquals(listOf("Review"), news.map { it.after!!.title })
    }

    @Test fun undoIsOfferedOnlyForAChangeThatWroteSomething() = runTest {
        val (s, cal) = store()
        val (id, made) = s.create(Item(collectionId = cal, uid = "", title = "Dentist", start = at(24, 10)))
        assertTrue(s.canUndo(made))
        // Moved to the calendar it is in: nothing written.
        assertFalse(s.canUndo(s.move(id, cal)))
        assertFalse(s.canUndo(UndoToken(0, "nothing")))
        s.undo(made)
        assertFalse(s.canUndo(made))
        // Setup is never undone here.
        assertFalse(s.canUndo(UndoToken(1, "Add calendar")))
    }

    @Test fun aMoveLeavesEverySourcesIdBehind() = runTest {
        val (s, cal) = store()
        val other = s.saveCollection(Collection(accountId = s.collections.value.first().accountId, source = SourceKind.LOCAL, name = "Work", color = 1))
        val keys = mapOf("dav:href" to "/a.ics", "device:id" to "7", "google:id" to "g", "graph:id" to "m", "tp:id" to "t", "X-KEEP" to "1")
        val (id, _) = s.create(Item(collectionId = cal, uid = "", title = "Dentist", start = at(24, 10), extra = keys))
        s.move(id, other)
        assertEquals(mapOf("X-KEEP" to "1"), s.item(id)!!.extra)
    }

    @Test fun anImportThatRemovesSeriesIsOneUndo() = runTest {
        val (s, cal) = store()
        val week = DayRange(day, day.plusDays(6))
        val (split, _) = s.create(Item(collectionId = cal, uid = "", title = "Split off", start = at(25, 9), rules = listOf(RRuleCodec.parse("FREQ=DAILY;COUNT=3"))))
        s.edit(split, LocalDateTime.of(2026, 11, 26, 9, 0), s.item(split)!!.copy(title = "Changed", start = at(26, 11), end = at(26, 12)), com.wasimaster.wmcalendar.engine.EditScope.THIS)
        val before = s.queryInstances(week, zone).map { it.title }.sorted()
        val (r, token) = s.import(cal, listOf(IcsSeries(Item(collectionId = 0, uid = "whole@x", title = "Whole", start = at(25, 9)))), com.wasimaster.wmcalendar.engine.ics.ImportMode.REPLACE, "Update", remove = listOf(split))
        assertEquals(1, r.added); assertEquals(1, r.removed)
        assertEquals(listOf("Whole"), s.queryInstances(week, zone).map { it.title })
        s.undo(token!!)
        assertEquals(before, s.queryInstances(week, zone).map { it.title }.sorted())
        // Removing alone is a change too.
        val (_, gone) = s.import(cal, emptyList(), com.wasimaster.wmcalendar.engine.ics.ImportMode.REPLACE, "Cancel", remove = listOf(split))
        assertTrue(s.queryInstances(week, zone).isEmpty())
        s.undo(gone!!)
        assertEquals(before, s.queryInstances(week, zone).map { it.title }.sorted())
    }

    @Test fun aPullKeepsChangedOccurrencesSoTheirUndoStillWorks() = runTest {
        val (s, cal) = store()
        val week = DayRange(day, day.plusDays(6))
        val (id, _) = s.create(Item(collectionId = cal, uid = "", title = "Standup", start = at(23, 9), rules = listOf(RRuleCodec.parse("FREQ=DAILY;COUNT=5"))))
        val occ = LocalDateTime.of(2026, 11, 24, 9, 0)
        val token = s.edit(id, occ, s.item(id)!!.copy(title = "Late", start = at(24, 11), end = at(24, 12)), com.wasimaster.wmcalendar.engine.EditScope.THIS)
        val overrideId = s.seriesNowOf(id)!!.second.single().id
        // The server sends the series back with only its master's SEQUENCE changed.
        val copy = s.exportSeries(listOf(cal)).single().let { it.copy(master = it.master.copy(sequence = it.master.sequence + 1)) }
        s.replaceContents(cal, listOf(copy), "Sync")
        assertEquals(overrideId, s.seriesNowOf(id)!!.second.single().id)
        assertEquals(listOf("Late@11:00"), s.queryInstances(week, zone).filter { it.title == "Late" }.map { it.title + "@" + it.startLocal.toLocalTime() })
        s.undo(token)
        assertTrue(s.seriesNowOf(id)!!.second.isEmpty())
        assertEquals(List(5) { "Standup@09:00" }, s.queryInstances(week, zone).map { it.title + "@" + it.startLocal.toLocalTime() })
        // A pull that changes the occurrence rewrites it in place; one that drops it deletes it.
        s.edit(id, occ, s.item(id)!!.copy(title = "Late", start = at(24, 11), end = at(24, 12)), com.wasimaster.wmcalendar.engine.EditScope.THIS)
        val again = s.seriesNowOf(id)!!.second.single().id
        val changed = s.exportSeries(listOf(cal)).single().let { x -> x.copy(overrides = x.overrides.map { it.copy(title = "Later") }) }
        s.replaceContents(cal, listOf(changed), "Sync")
        assertEquals(again, s.seriesNowOf(id)!!.second.single().id)
        assertEquals("Later", s.seriesNowOf(id)!!.second.single().title)
        s.replaceContents(cal, listOf(changed.copy(overrides = emptyList())), "Sync")
        assertTrue(s.seriesNowOf(id)!!.second.isEmpty())
        assertEquals(5, s.queryInstances(week, zone).count { it.title == "Standup" })
    }

    @Test fun aVersionFourDatabaseClimbsAndKeepsItsEvents() = runTest {
        val sql = JdbcSql()
        val (s, cal) = store(sql)
        s.create(Item(collectionId = cal, uid = "", title = "Gym", start = at(23, 18), rules = listOf(RRuleCodec.parse("FREQ=DAILY"))))
        // As version 4 left it: none of the new indexes, the old one on start times.
        for (i in listOf("item_uid", "item_task", "instance_span", "instance_long", "journal_ts")) sql.exec("DROP INDEX $i")
        sql.exec("CREATE INDEX instance_t0 ON instance(timed, t0)")
        sql.exec("UPDATE meta SET value = '4' WHERE key = 'schema'")
        val (again, _) = store(sql)
        assertEquals(Schema.VERSION.toString(), again.meta("schema"))
        val names = sql.query("SELECT name FROM sqlite_master WHERE type = 'index'") { it.string(0) }
        assertTrue(names.toString(), names.containsAll(listOf("item_uid", "instance_span", "instance_long", "journal_ts")) && "instance_t0" !in names)
        assertEquals(7, again.queryInstances(DayRange(day, day.plusDays(6)), zone).size)
    }
}
