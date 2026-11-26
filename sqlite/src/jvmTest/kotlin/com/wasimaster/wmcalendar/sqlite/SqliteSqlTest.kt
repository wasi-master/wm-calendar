package com.wasimaster.wmcalendar.sqlite

import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.TimeSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.time.Instant

/** The bundled SQLite's [com.wasimaster.wmcalendar.data.Sql] keeps the phone's rules, and two of them share one file. */
class SqliteSqlTest {
    private fun <T> withFile(block: (String) -> T): T {
        val dir = Files.createTempDirectory("wm-sqlite").toFile()
        try {
            return block(File(dir, "calendar.db").path)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun bindsEveryKindAndReturnsInsertedIds() {
        withFile { path -> bindsEveryKind(path) }
    }

    private fun bindsEveryKind(path: String) {
        val sql = openCalendarDatabase(path)
        sql.exec("CREATE TABLE t(id INTEGER PRIMARY KEY AUTOINCREMENT, l INTEGER, i INTEGER, b INTEGER, s TEXT, d REAL, x BLOB, n TEXT)")
        val bytes = byteArrayOf(0, 1, 2, -1)
        val id = sql.insert("INSERT INTO t(l, i, b, s, d, x, n) VALUES(?, ?, ?, ?, ?, ?, ?)", Long.MAX_VALUE, 7, true, "é 日本", 1.5, bytes, null)
        assertEquals(1L, id)
        assertEquals(2L, sql.insert("INSERT INTO t(l) VALUES(?)", 0L))
        val row = sql.one("SELECT l, i, b, s, d, x, n FROM t WHERE id = ?", id) { r ->
            listOf(r.long(0), r.int(1), r.bool(2), r.string(3), r.string(4), r.isNull(5), r.isNull(6), r.longOrNull(6))
        }!!
        assertEquals(listOf<Any?>(Long.MAX_VALUE, 7, true, "é 日本", "1.5", false, true, null), row)
        assertEquals(4L, sql.long("SELECT length(x) FROM t WHERE id = ?", id))
        assertEquals("7", sql.one("SELECT i FROM t WHERE id = ?", id) { it.string(0) })
        sql.close()
    }

    @Test fun aFailedNestedTransactionRollsBackTheOuter() {
        withFile { path -> nested(path) }
    }

    private fun nested(path: String) {
        val sql = openCalendarDatabase(path)
        sql.exec("CREATE TABLE t(v INTEGER)")
        sql.transaction {
            sql.exec("INSERT INTO t(v) VALUES(1)")
            runCatching { sql.transaction<Unit> { sql.exec("INSERT INTO t(v) VALUES(2)"); error("refused") } }
        }
        assertEquals(0L, sql.long("SELECT COUNT(*) FROM t"))
        runCatching { sql.transaction { sql.exec("INSERT INTO t(v) VALUES(3)"); error("refused") } }
        assertEquals(0L, sql.long("SELECT COUNT(*) FROM t"))
        sql.transaction { sql.exec("INSERT INTO t(v) VALUES(4)") }
        assertEquals(1L, sql.long("SELECT COUNT(*) FROM t"))
        sql.close()
    }

    @Test fun aTransactionReadsItsOwnWritesAndOthersSeeThemOnlyAfter() {
        withFile { path -> isolation(path) }
    }

    private fun isolation(path: String) {
        val sql = openCalendarDatabase(path)
        sql.exec("CREATE TABLE t(v INTEGER)")
        var seenOutside = -1L
        sql.transaction {
            sql.exec("INSERT INTO t(v) VALUES(1)")
            assertEquals(1L, sql.long("SELECT COUNT(*) FROM t"))
            val t = Thread { seenOutside = sql.long("SELECT COUNT(*) FROM t")!! }
            t.start()
            t.join(30_000)
        }
        assertEquals(0L, seenOutside)
        assertEquals(1L, sql.long("SELECT COUNT(*) FROM t"))
        sql.close()
    }

    @Test fun anotherProcessesWriteIsSeenAndReloaded() {
        withFile { path -> twoProcesses(path) }
    }

    private fun twoProcesses(path: String) {
        val zone = TimeZone.of("Asia/Dhaka")
        val day = LocalDate(2026, 11, 23)
        val now = Instant.parse("2026-11-23T03:00:00Z")
        val mine = openCalendarDatabase(path)
        val theirs = openCalendarDatabase(path)
        val a = CalendarStore(mine, clock = { now }, io = Dispatchers.Unconfined, today = { day })
        val cal = a.ensureStarterCalendar("On this computer", "Personal", 1)!!
        val b = CalendarStore(theirs, clock = { now }, io = Dispatchers.Unconfined, today = { day })
        val before = mine.dataVersion()
        val (id, _) = runBlocking { b.create(Item(collectionId = cal, uid = "", title = "Dentist", start = TimeSpec.Zoned(LocalDateTime(2026, 11, 24, 10, 0), zone))) }
        assertNotEquals(before, mine.dataVersion())
        val changes = a.changes.value
        a.reloadFromDisk()
        assertTrue(a.changes.value > changes)
        assertEquals(listOf("Dentist"), a.queryInstances(DayRange(day, LocalDate(2026, 11, 29)), zone).map { it.title })
        runBlocking { b.deleteAll(listOf(id), "Delete") }
        a.reloadFromDisk()
        assertNull(a.itemNow(id))
        // Its own writes leave its own reading of data_version alone.
        val own = mine.dataVersion()
        runBlocking { a.create(Item(collectionId = cal, uid = "", title = "Lunch", start = TimeSpec.Zoned(LocalDateTime(2026, 11, 25, 13, 0), zone))) }
        assertEquals(own, mine.dataVersion())
        mine.close()
        theirs.close()
    }
}
