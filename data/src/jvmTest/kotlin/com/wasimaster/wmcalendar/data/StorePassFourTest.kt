package com.wasimaster.wmcalendar.data

import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.EditScope
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmcalendar.engine.UndoToken
import com.wasimaster.wmsuite.calendar.RRuleCodec
import com.wasimaster.wmsuite.time.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.time.Duration
import kotlin.time.Instant

/** Fourth pass: a change and a reader or a second change at once, journal pruning, lookups by a source's id, old index rows. */
class StorePassFourTest {
    private val zone = zoneOf("Asia/Dhaka")
    private val day = LocalDate.of(2026, 11, 23)
    private var now = Instant.parse("2026-11-23T03:00:00Z")

    private fun at(d: Int, h: Int) = TimeSpec.Zoned(LocalDateTime.of(2026, 11, d, h, 0), zone)

    private fun store(sql: Sql = JdbcSql()): Pair<CalendarStore, Long> {
        val s = CalendarStore(sql, clock = { now }, io = Dispatchers.Unconfined, today = { day })
        return s to (s.ensureStarterCalendar("On this phone", "Personal", 0xFF3366CC.toInt()) ?: s.collections.value.first().id)
    }

    /**
     * A database as the phone opens it, with a gate: the first write on the thread [paused]
     * names that matches [where] stops there until [release], with its transaction open.
     */
    private inner class Gate(val where: (String) -> Boolean) {
        @Volatile var paused: Thread? = null
        val reached = CountDownLatch(1)
        val release = CountDownLatch(1)
        fun hook(sql: String) {
            if (Thread.currentThread() == paused && where(sql) && reached.count > 0) {
                reached.countDown()
                release.await(30, TimeUnit.SECONDS)
            }
        }
    }

    private fun <T> withWal(gate: Gate, block: (WalSql) -> T): T {
        val dir = Files.createTempDirectory("wm-pass4").toFile()
        try {
            return WalSql(File(dir, "c.db"), gate::hook).use(block)
        } finally {
            dir.deleteRecursively()
        }
    }

    /** Starts [block] on a thread of its own that [gate] stops at its gated write; returns once it is stopped there. */
    private fun pausedAt(gate: Gate, block: () -> Unit): Thread {
        val t = thread(start = false) { block() }
        gate.paused = t
        t.start()
        assertTrue("never reached the gate", gate.reached.await(30, TimeUnit.SECONDS))
        return t
    }

    @Test fun anEventReadWhileItsDeleteIsUnderWayIsNotCachedBack() {
        val gate = Gate { it.startsWith("INSERT INTO journal") }
        withWal(gate) { sql ->
            val (s, cal) = store(sql)
            val (id, _) = runBlocking { s.create(Item(collectionId = cal, uid = "", title = "Dentist", start = at(24, 10))) }
            // The delete has taken it out of the cache and has not committed yet.
            val deleting = pausedAt(gate) { runBlocking { s.deleteAll(listOf(id), "Delete") } }
            // A widget reads it meanwhile, from the database as it stood.
            assertNotNull(s.itemNow(id))
            gate.release.countDown()
            deleting.join(30_000)
            assertNull("a deleted event is still served from the cache", s.itemNow(id))
            assertTrue(s.queryInstances(DayRange(day, day.plusDays(3)), zone).isEmpty())
        }
    }

    @Test fun twoUndosOfOneChangeAtOnceUndoItOnce() {
        val gate = Gate { it.startsWith("UPDATE journal SET undone_by") }
        withWal(gate) { sql ->
            val (s, cal) = store(sql)
            val (id, _) = runBlocking { s.create(Item(collectionId = cal, uid = "", title = "Dentist", start = at(24, 10))) }
            val deleted = runBlocking { s.deleteAll(listOf(id), "Delete") }
            var first: Any? = null
            val one = pausedAt(gate) { first = runBlocking { s.undo(deleted) } }
            // The second reads the change as not undone yet, then waits for the first to finish.
            var second: Result<Any?>? = null
            val two = thread { second = runCatching { runBlocking { s.undo(deleted) } } }
            Thread.sleep(200)
            gate.release.countDown()
            one.join(30_000); two.join(30_000)
            assertNotNull(first)
            assertNull("undone twice: ${second}", second!!.getOrThrow())
            assertEquals("Dentist", s.itemNow(id)!!.title)
            assertEquals(1, s.queryInstances(DayRange(day, day.plusDays(3)), zone).size)
        }
    }

    @Test fun anEditOfASeriesDeletedMeanwhileLeavesNothingBehind() {
        val gate = Gate { it.startsWith("INSERT INTO journal") }
        withWal(gate) { sql ->
            val (s, cal) = store(sql)
            val (id, _) = runBlocking { s.create(Item(collectionId = cal, uid = "", title = "Standup", start = at(23, 9), rules = listOf(RRuleCodec.parse("FREQ=DAILY;COUNT=5")))) }
            val master = s.itemNow(id)!!
            // A sync deletes the series while the sheet saves a change to one day of it.
            val sync = pausedAt(gate) { runBlocking { s.deleteAll(listOf(id), "Server changes", actor = "sync") } }
            val edit = thread { runBlocking { s.edit(id, LocalDateTime.of(2026, 11, 24, 9, 0), master.copy(title = "Late", start = at(24, 11), end = at(24, 12)), EditScope.THIS) } }
            Thread.sleep(200)
            gate.release.countDown()
            sync.join(30_000); edit.join(30_000)
            assertEquals("a changed occurrence with no series", 0L, sql.long("SELECT COUNT(*) FROM item"))
        }
    }

    @Test fun pruningKeepsWhatUndoHistoryAndEverySourceStillNeed() = runBlocking {
        now = Instant.parse("2026-09-01T03:00:00Z")
        val sql = JdbcSql()
        val (s, cal) = store(sql)
        // Forty days of changes, one a day.
        repeat(40) { i ->
            now = Instant.parse("2026-10-01T03:00:00Z").plus(Duration.ofDays(i.toLong()))
            s.create(Item(collectionId = cal, uid = "", title = "Day $i", start = at(24, 10)))
        }
        val groups = s.moments(100).map { it.group }
        // A source has pushed up to the tenth change.
        val tenth = sql.long("SELECT MAX(id) FROM journal WHERE label = 'Add “Day 9”'")!!
        s.setMeta("device_push_wm", tenth.toString())
        val before = s.lastJournalId()
        assertTrue(s.pruneJournal(keepDays = 10, keepChanges = 5) > 0)
        // Nothing it has not pushed went.
        assertEquals((tenth + 1..before).toList(), s.journalSince(tenth).map { it.id })
        assertEquals(before, s.lastJournalId())
        // Pushed everything: the last ten days stay, the older ones go.
        s.setMeta("device_push_wm", before.toString())
        assertTrue(s.pruneJournal(keepDays = 10, keepChanges = 5) > 0)
        assertEquals((29..39).map { "Add “Day $it”" }.reversed(), s.moments(100).map { it.label })
        // An undo of a change forgotten is refused, cleanly; a recent one still works.
        val old = UndoToken(groups.last(), "Add “Day 0”")
        assertFalse(s.canUndo(old))
        assertNull(s.undo(old))
        assertNotNull(s.undo(UndoToken(groups.first(), "Add “Day 39”")))
        // "While you were away" keeps everything after the mark the person last looked at.
        now = now.plus(Duration.ofDays(60))
        val mark = s.changesMark() - 3
        s.pruneJournal(keepDays = 30, keepChanges = 1, keepAfter = mark)
        assertEquals(3, s.journalSince(mark).size)
        // Watermarks that have not moved for over a year (an app uninstalled) hold nothing back.
        s.setMeta("tp_push_wm:org.example", "0")
        now = now.plus(Duration.ofDays(400))
        s.pruneJournal(keepDays = 30, keepChanges = 1)
        assertEquals(1L, sql.long("SELECT COUNT(DISTINCT grp) FROM journal"))
        // The newest change always stays, so the journal's end is never lost; the events are untouched.
        assertEquals(s.changesMark(), sql.long("SELECT MAX(id) FROM journal"))
        assertEquals(39, s.queryInstances(DayRange(day, day.plusDays(3)), zone).size)
    }

    @Test fun pruningNeverSplitsAChange() = runBlocking {
        val sql = JdbcSql()
        val (s, cal) = store(sql)
        val a = s.create(Item(collectionId = cal, uid = "", title = "A", start = at(24, 10))).first
        val b = s.create(Item(collectionId = cal, uid = "", title = "B", start = at(24, 11))).first
        val both = s.deleteAll(listOf(a, b), "Delete two")
        // Pushed half of it: the whole change stays, and so its Undo brings both back.
        val firstRow = sql.long("SELECT MIN(id) FROM journal WHERE grp = ?", both.group)!!
        s.setMeta("device_push_wm", firstRow.toString())
        now = now.plus(Duration.ofDays(90))
        s.pruneJournal(keepDays = 30, keepChanges = 1)
        assertEquals(2L, sql.long("SELECT COUNT(*) FROM journal WHERE grp = ?", both.group))
        s.undo(both)
        assertEquals(2, s.queryInstances(DayRange(day, day.plusDays(3)), zone).size)
    }

    @Test fun anAccountsPushWatermarkHoldsTheJournal() = runBlocking {
        val sql = JdbcSql()
        val (s, cal) = store(sql)
        val acc = s.accountStore.ensure(SourceKind.CALDAV, "Server", "https://dav.example")
        s.accountStore.setExtra(acc, mapOf("push_wm" to s.lastJournalId().toString()))
        val held = s.lastJournalId()
        repeat(10) { i ->
            now = now.plus(Duration.ofDays(10))
            s.create(Item(collectionId = cal, uid = "", title = "E$i", start = at(24, 10)))
        }
        s.pruneJournal(keepDays = 1, keepChanges = 1)
        assertEquals(10, s.journalSince(held).size)
    }

    @Test fun anItemIsFoundByASourcesIdAlone() = runBlocking {
        val (s, cal) = store()
        val other = s.saveCollection(Collection(accountId = s.collections.value.first().accountId, source = SourceKind.DEVICE, name = "Phone", color = 1))
        val (a, _) = s.create(Item(collectionId = cal, uid = "", title = "A", start = at(24, 10), extra = mapOf("device:id" to "12")))
        val (b, _) = s.create(Item(collectionId = other, uid = "", title = "B", start = at(24, 10), extra = mapOf("device:id" to "12")))
        s.create(Item(collectionId = other, uid = "", title = "C", start = at(24, 10), extra = mapOf("device:id" to "123", "x" to "12")))
        s.create(Item(collectionId = other, uid = "", title = "D", start = at(24, 10), extra = mapOf("device:id" to "1_2")))
        assertEquals(listOf(b, a), s.itemsByExtra(listOf(other, cal), "device:id", "12").map { it.id })
        assertEquals(listOf(b), s.itemsByExtra(listOf(other), "device:id", "12").map { it.id })
        // LIKE's wildcards are only characters here.
        assertEquals(listOf("D"), s.itemsByExtra(listOf(other), "device:id", "1_2").map { it.title })
        assertTrue(s.itemsByExtra(listOf(other), "device:id", "1%").isEmpty())
        assertTrue(s.itemsByExtra(emptyList(), "device:id", "12").isEmpty())
    }

    @Test fun aVersionFourIndexIsWrittenAgainOnTheClimb() = runBlocking {
        val sql = JdbcSql()
        val (s, cal) = store(sql)
        val (daily, _) = s.create(Item(collectionId = cal, uid = "", title = "Gym", start = at(23, 18), rules = listOf(RRuleCodec.parse("FREQ=DAILY"))))
        val (once, _) = s.create(Item(collectionId = cal, uid = "", title = "Flight", start = at(24, 22), end = TimeSpec.Floating(LocalDateTime.of(2026, 11, 25, 6, 0))))
        // As version 4 wrote it: the daily series held as one row over a span long gone, the flight's row ending at its wall time read as UTC.
        sql.exec("DELETE FROM instance")
        val far = LocalDate.of(2020, 1, 1).atStartOfDay().toInstant(TimeZone.UTC).toEpochMilli()
        sql.exec("INSERT INTO instance(item_id, master_id, collection_id, timed, t0, t1) VALUES(?, ?, ?, 0, ?, ?)", daily, daily, cal, far, far + 86_400_000L)
        sql.exec("UPDATE meta SET value = '4' WHERE key = 'schema'")
        sql.exec("UPDATE meta SET value = '2019-01-01' WHERE key = 'horizon_start'")
        val (again, _) = store(sql)
        val week = again.queryInstances(DayRange(day, day.plusDays(6)), zone).map { it.title }
        assertEquals(7, week.count { it == "Gym" })
        assertEquals(1, week.count { it == "Flight" })
        assertEquals(1L, sql.long("SELECT COUNT(*) FROM instance WHERE master_id = ?", once))
    }
}
