package com.wasimaster.wmcalendar.data

import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.EditScope
import com.wasimaster.wmcalendar.engine.Habit
import com.wasimaster.wmcalendar.engine.Habits
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmcalendar.engine.UndoToken
import com.wasimaster.wmcalendar.engine.ics.IcsSeries
import com.wasimaster.wmcalendar.engine.ics.ImportMode
import com.wasimaster.wmsuite.calendar.RRuleCodec
import com.wasimaster.wmsuite.time.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.time.Instant

/** Second pass: stale ids, import previews, setup's place in history, clocks that go back, search words, old databases with data in them. */
class StorePassTwoBugTest {
    private val zone = zoneOf("Asia/Dhaka")
    private val day = LocalDate.of(2026, 11, 23)
    private var now = Instant.parse("2026-11-23T03:00:00Z")

    private fun store(sql: Sql = JdbcSql()): Pair<CalendarStore, Long> {
        val s = CalendarStore(sql, clock = { now }, io = Dispatchers.Unconfined, today = { day })
        return s to s.ensureStarterCalendar("On this phone", "Personal", 1)!!
    }

    private fun at(d: Int, h: Int, m: Int = 0) = TimeSpec.Zoned(LocalDateTime.of(2026, 11, d, h, m), zone)

    private fun week() = DayRange(day, day.plusDays(6))

    /** An event deleted while its sheet was open (a sync, another window) is nothing to change: no crash, no undo, nothing written. */
    @Test fun staleIdIsNothingToChange() = runTest {
        val sql = JdbcSql()
        val (s, cal) = store(sql)
        val (id, _) = s.create(Item(collectionId = cal, uid = "", title = "Dentist", start = at(24, 10)))
        val (series, _) = s.create(Item(collectionId = cal, uid = "", title = "Standup", start = at(23, 9), rules = listOf(RRuleCodec.parse("FREQ=DAILY"))))
        s.deleteAll(listOf(id, series), "Delete")
        val journal = sql.long("SELECT COUNT(*) FROM journal")
        for (gone in listOf(id, series, 999L)) {
            val edited = Item(collectionId = cal, uid = "x", title = "Edited", start = at(25, 10))
            assertEquals(0, s.previewEdit(gone, at(24, 10).local, edited, EditScope.ALL).affected)
            assertEquals(0, s.previewDelete(gone, at(24, 10).local, EditScope.THIS).affected)
            for (token in listOf(
                s.edit(gone, at(24, 10).local, edited, EditScope.THIS),
                s.delete(gone, at(24, 10).local, EditScope.ALL),
                s.move(gone, cal),
                s.duplicate(gone).also { assertEquals(0L, it.first) }.second,
            )) assertNull(s.undo(token))
            assertNull(s.applyWorkdays(gone, { false }, LocalDateTime.of(2027, 1, 1, 0, 0)))
        }
        assertEquals(journal, sql.long("SELECT COUNT(*) FROM journal"))
        assertTrue(s.queryInstances(week(), zone).isEmpty())
    }

    private fun one(uid: String, title: String, d: Int = 24) = IcsSeries(Item(collectionId = 0, uid = uid, title = title, start = at(d, 10)))

    /** A file naming one UID twice: the preview counts what the import then does, in every mode. */
    @Test fun previewCountsARepeatedUidAsTheImportDoes() = runTest {
        val file = listOf(one("a@x", "One"), one("a@x", "Two"), one("b@x", "Lunch"), one("a@x", "Two"), one("b@x", "Lunch"))
        for (mode in ImportMode.values()) {
            val (s, cal) = store()
            val preview = s.previewImport(cal, file, mode)
            val (done, _) = s.import(cal, file, mode, "Import")
            assertEquals("$mode", done, preview)
        }
    }

    /** Random files, with UIDs repeated, some already here or in another calendar: the preview always matches the import. */
    @Test fun previewMatchesImportUnderRandomFiles() = runTest {
        val rnd = Random(7)
        val uids = listOf("a@x", "b@x", "c@x")
        val titles = listOf("One", "Two")
        repeat(200) { round ->
            val (s, cal) = store()
            val other = s.saveCollection(Collection(accountId = s.collections.value.first().accountId, source = SourceKind.LOCAL, name = "Other", color = 2))
            // What is already here.
            val existing = uids.filter { rnd.nextBoolean() }.map { one(it, titles[rnd.nextInt(2)]) }
            if (existing.isNotEmpty()) s.import(if (rnd.nextBoolean()) cal else other, existing, ImportMode.REPLACE, "Before")
            val file = List(1 + rnd.nextInt(6)) {
                val uid = uids[rnd.nextInt(uids.size)]
                if (rnd.nextInt(4) == 0) {
                    // Now and then a series with a changed occurrence.
                    val m = Item(collectionId = 0, uid = uid, title = titles[rnd.nextInt(2)], start = at(23, 9), rules = listOf(RRuleCodec.parse("FREQ=DAILY;COUNT=3")))
                    IcsSeries(m, listOf(m.copy(rules = emptyList(), recurrenceId = at(24, 9), start = at(24, 11), end = at(24, 12))))
                } else one(uid, titles[rnd.nextInt(2)])
            }
            val mode = ImportMode.values()[rnd.nextInt(3)]
            val preview = s.previewImport(cal, file, mode)
            val (done, _) = s.import(cal, file, mode, "Import")
            assertEquals("round $round, $mode", done, preview)
        }
    }

    /** First-run setup and adding or removing an account are not offered as undo, nor shown in an event's history. */
    @Test fun setupIsNeitherUndoneNorHistory() = runTest {
        val sql = JdbcSql()
        val (s, cal) = store(sql)
        assertNull("the starter calendar is not an undoable change", s.lastUndoable())
        val (_, mine) = s.create(Item(collectionId = cal, uid = "", title = "Dentist", start = at(24, 10)))
        val (account, dav) = s.accountStore.addWithCalendar(SourceKind.CALDAV, "Work", "https://dav.example", emptyMap()) { a ->
            Collection(accountId = a, source = SourceKind.CALDAV, name = "Work", color = 3)
        }
        assertEquals(mine, s.lastUndoable())
        // What the phone's calendar or a task app's mirror wrote, or a day-off rule re-applied, is not the person's to undo.
        val dentist = s.itemNow(sql.long("SELECT MAX(id) FROM item")!!)!!
        for (actor in listOf("device", "workdays", "sync", "suite:com.example")) s.put(dentist.copy(title = "Dentist ($actor)"), "Mirror", actor = actor)
        assertEquals(mine, s.lastUndoable())
        val (_, standup) = s.create(Item(collectionId = dav, uid = "standup@work", title = "Standup", start = at(25, 9)))
        s.accountStore.remove(account)
        assertTrue(s.collections.value.none { it.id == dav })
        // The removal is not the last change to undo; the event before it is.
        assertEquals(standup, s.lastUndoable())
        // And undoing it by its own number does nothing: the calendar would come back with no account.
        val removal = sql.long("SELECT MAX(grp) FROM journal")!!
        assertNull(s.undo(UndoToken(removal, "Remove account")))
        assertTrue(s.collections.value.none { it.id == dav })
        assertEquals(listOf("insert"), s.history("standup@work").map { it.op })
        assertTrue(s.changesSince(Instant.EPOCH).none { it.actor == CalendarStore.SETUP })
        assertTrue(s.moments().none { it.actor == CalendarStore.SETUP })
    }

    /**
     * Busy time is measured by the clock, not the wall: when New York's clocks go back an hour,
     * 01:30 EDT to 01:15 EST is 45 minutes, and midnight to 03:00 is four hours.
     */
    @Test fun busyMinutesFollowClocksThatGoBackOrForward() = runTest {
        val (s, cal) = store()
        val ny = zoneOf("America/New_York")
        val fallBack = LocalDate.of(2026, 11, 1)
        val springForward = LocalDate.of(2026, 3, 8)
        fun digest(d: LocalDate) = s.digestsOf(DayRange.of(d), s.queryInstances(DayRange.of(d), ny), ny).single()

        // 05:30Z is 01:30 EDT; 06:15Z is 01:15 EST, after the clocks went back.
        s.create(Item(collectionId = cal, uid = "", title = "Short", start = TimeSpec.Zoned(LocalDateTime.of(2026, 11, 1, 5, 30), TimeZone.UTC), end = TimeSpec.Zoned(LocalDateTime.of(2026, 11, 1, 6, 15), TimeZone.UTC)))
        assertEquals(45, digest(fallBack).busyMinutes)
        val (short, _) = s.create(Item(collectionId = cal, uid = "", title = "Night", start = TimeSpec.Zoned(fallBack.atStartOfDay(), ny), end = TimeSpec.Zoned(LocalDateTime.of(2026, 11, 1, 3, 0), ny)))
        assertEquals(45 + 240, digest(fallBack).busyMinutes)
        s.deleteAll(listOf(short), "Delete")

        // 01:00 to 04:00 on the night the clocks go forward is two hours.
        s.create(Item(collectionId = cal, uid = "", title = "Spring", start = TimeSpec.Zoned(LocalDateTime.of(2026, 3, 8, 1, 0), ny), end = TimeSpec.Zoned(LocalDateTime.of(2026, 3, 8, 4, 0), ny)))
        assertEquals(120, digest(springForward).busyMinutes)
        // A whole day of the 25-hour day is 25 hours of it.
        s.create(Item(collectionId = cal, uid = "", title = "Shift", start = TimeSpec.Zoned(fallBack.atStartOfDay(), ny), end = TimeSpec.Zoned(fallBack.plusDays(1).atStartOfDay(), ny)))
        assertEquals(45 + 25 * 60, digest(fallBack).busyMinutes)
    }

    /** A dash or a dot standing alone in the query is not a word: "Lunch - Bob" finds "Lunch with Bob". */
    @Test fun searchIgnoresWordsWithNoLettersOrDigits() = runTest {
        val (s, cal) = store()
        s.create(Item(collectionId = cal, uid = "", title = "Lunch with Bob", start = at(24, 13)))
        for (q in listOf("Lunch - Bob", "lunch . bob", "bob @", "_ lunch", "lunch -- bob")) {
            assertEquals(q, listOf("Lunch with Bob"), s.runSearch(q, zone).map { it.title })
        }
        assertEquals(emptyList<String>(), s.runSearch("Lunch - Alice", zone).map { it.title })
    }

    /** Quotes, percent signs and underscores are taken as text, never as query syntax. */
    @Test fun searchTakesQuotesAndWildcardsAsText() = runTest {
        val (s, cal) = store()
        s.create(Item(collectionId = cal, uid = "", title = "100% \"quoted\" done_ok O'Neil", start = at(24, 13)))
        s.create(Item(collectionId = cal, uid = "", title = "Other", start = at(24, 14)))
        for (q in listOf("100%", "\"quoted\"", "done_", "O'Neil", "%", "_", "\"", "'", "'; DROP TABLE item; --")) {
            val r = s.runSearch(q, zone).map { it.title }
            assertTrue(q, "Other" !in r)
        }
        assertEquals(2, s.queryInstances(week(), zone).size)
    }

    /** A row of several megabytes (an event file's inline attachment) is written, read back, searched and undone. */
    @Test fun veryLargeRowRoundTrips() = runTest {
        val (s, cal) = store()
        val big = buildString { repeat(300_000) { append("word$it ") } }
        val (id, token) = s.create(Item(collectionId = cal, uid = "", title = "Big", description = big, start = at(24, 10), extra = mapOf("ics:props" to "ATTACH;VALUE=BINARY:" + "A".repeat(3_000_000))))
        assertEquals(big, s.itemNow(id)!!.description)
        assertEquals(listOf("Big"), s.runSearch("word299999", zone).map { it.title })
        s.undo(token)
        assertNull(s.itemNow(id))
    }

    /** A nested change that fails rolls back the whole of the outer one, as SQLite on the phone does, even when the failure is caught. */
    @Test fun failedNestedTransactionRollsBackTheOuter() {
        val sql = JdbcSql()
        sql.exec("CREATE TABLE t(v INTEGER)")
        sql.transaction {
            sql.exec("INSERT INTO t(v) VALUES(1)")
            runCatching { sql.transaction<Unit> { sql.exec("INSERT INTO t(v) VALUES(2)"); error("refused") } }
        }
        assertEquals(0L, sql.long("SELECT COUNT(*) FROM t"))
        sql.transaction { sql.exec("INSERT INTO t(v) VALUES(3)") }
        assertEquals(1L, sql.long("SELECT COUNT(*) FROM t"))
    }

    /**
     * A database written by each older version, with rows in every table it had, climbs to
     * the newest with all of them intact and usable.
     */
    @Test fun schemaClimbsWithItsDataIntact() = runTest {
        val item = Item(id = 1, collectionId = 1, uid = "old@x", title = "Old dentist", start = at(24, 10), created = now, modified = now)
        for (from in 1 until Schema.VERSION) {
            val sql = JdbcSql()
            for (v in 0 until from) Schema.steps[v].forEach { sql.exec(it) }
            sql.exec("INSERT OR REPLACE INTO meta(key, value) VALUES('schema', ?)", from.toString())
            sql.exec("INSERT INTO account(id, kind, label) VALUES(1, 'LOCAL', 'On this phone')")
            sql.exec("INSERT INTO collection(id, account_id, source, name, color) VALUES(1, 1, 'LOCAL', 'Personal', 5)")
            sql.exec(
                "INSERT INTO item(id, collection_id, uid, type, json, summary, start_local) VALUES(1, 1, 'old@x', 'EVENT', ?, 'Old dentist', ?)",
                ItemCodec.encode(item), item.start.local.toString(),
            )
            sql.exec("INSERT INTO item_fts(rowid, summary, location, description, people, tags) VALUES(1, 'Old dentist', '', '', '', '')")
            sql.exec("INSERT INTO instance(item_id, master_id, collection_id, timed, t0, t1) VALUES(1, 1, 1, 1, ?, ?)", item.start.instant(zone).toEpochMilli(), item.end.instant(zone).toEpochMilli())
            sql.exec("INSERT INTO journal(ts, actor, grp, label, entity, entity_id, uid, op, after) VALUES(?, 'you', 1, 'Add', 'item', 1, 'old@x', 'insert', ?)", now.toEpochMilli(), ItemCodec.encode(item))
            if (from >= 2) sql.exec("INSERT INTO reminder(rkey, item_id, fire_at, title) VALUES('k1', 1, ?, 'Old dentist')", now.plusSeconds(3600).toEpochMilli())
            if (from >= 3) sql.exec("INSERT INTO sync_log(account_id, ts, ok, message) VALUES(1, ?, 1, 'fine')", now.toEpochMilli())

            val s = CalendarStore(sql, clock = { now }, io = Dispatchers.Unconfined, today = { day })
            assertEquals(Schema.VERSION.toString(), s.meta("schema"))
            assertEquals("v$from", listOf("Personal"), s.collections.value.map { it.name })
            assertEquals(item.title, s.itemNow(1)!!.title)
            assertEquals(listOf("Old dentist"), s.queryInstances(week(), zone).map { it.title })
            assertEquals(listOf("Old dentist"), s.runSearch("dentist", zone).map { it.title })
            assertEquals(listOf("insert"), s.history("old@x").map { it.op })
            if (from >= 2) assertEquals("Old dentist", s.ledger.record("k1")!!.title)
            if (from >= 3) assertEquals(listOf("fine"), s.accountStore.log(1).map { it.message })
            // What later versions added works on it.
            s.habits.save(Habit(name = "Walk", color = 1, created = day))
            assertEquals(listOf("Walk"), s.habits.habits.value.map { it.name })
            // A second open changes nothing.
            val again = CalendarStore(sql, clock = { now }, io = Dispatchers.Unconfined, today = { day })
            assertEquals(1, again.seriesCount(1))
        }
    }

    /** Running every step twice, as an interrupted climb that starts again would, is harmless. */
    @Test fun everyMigrationStepIsIdempotent() {
        val sql = JdbcSql()
        repeat(2) { Schema.steps.forEach { step -> step.forEach { sql.exec(it) } } }
        // A schema value that cannot be read climbs again from the start, over the tables already there.
        sql.exec("INSERT OR REPLACE INTO meta(key, value) VALUES('schema', 'garbage')")
        Schema.migrate(sql)
        assertEquals(Schema.VERSION.toString(), sql.one("SELECT value FROM meta WHERE key = 'schema'") { it.string(0) })
    }

    /** Habit days are calendar days: a streak runs straight through the night the clocks change, and through a change of zone. */
    @Test fun habitStreakRunsThroughDstAndZoneChange() {
        val sql = JdbcSql()
        Schema.migrate(sql)
        val habits = HabitStore(sql)
        val id = habits.save(Habit(name = "Read", color = 1, created = LocalDate.of(2026, 10, 28)))
        // Checked in from New York until the clocks went back, then from Dhaka.
        for (d in 29..31) habits.set(id, LocalDate.of(2026, 10, d), 1)
        for (d in 1..3) habits.set(id, LocalDate.of(2026, 11, d), 1)
        val h = habits.habits.value.single()
        assertEquals(6, Habits.streak(h, HabitStore(sql).log.value[id].orEmpty(), LocalDate.of(2026, 11, 3)).length)
        // Undo of a check-in puts back the count it had.
        val before = habits.set(id, LocalDate.of(2026, 11, 3), 0)
        assertEquals(1, before)
        assertEquals(5, Habits.streak(h, habits.log.value[id].orEmpty(), LocalDate.of(2026, 11, 3)).length)
    }

    /**
     * Edits made here while a pull is on its way survive it and stay waiting for the next push:
     * the copy the server sent was read before them. An event deleted here meanwhile is not brought back.
     */
    @Test fun editMadeDuringAPullSurvivesIt() = runTest {
        val (s, cal) = store()
        fun remote(uid: String, title: String) = IcsSeries(Item(collectionId = 0, uid = uid, title = title, start = at(24, 10), extra = mapOf("dav:href" to "/$uid.ics")))
        s.applyRemote(cal, listOf(remote("a", "Standup"), remote("b", "Lunch"), remote("c", "Review")), emptySet(), "dav:href", "Server changes")
        fun byUid(uid: String) = s.queryInstances(week(), zone).firstOrNull { s.itemNow(it.masterId)!!.uid == uid }?.let { s.itemNow(it.masterId)!! }

        // The pull starts (the push before it is done), then the person edits and deletes.
        val pullStart = s.lastJournalId()
        s.put(byUid("a")!!.copy(title = "Standup, room 4"), "Change")
        s.deleteAll(listOf(byUid("b")!!.id), "Delete")
        s.put(byUid("c")!!.copy(title = "Review, moved"), "Change")
        // What the server sent was read before: the old copies, and "c" deleted there.
        val r = s.applyRemote(cal, listOf(remote("a", "Standup"), remote("b", "Lunch")), setOf("/c.ics"), "dav:href", "Server changes", localSince = pullStart)
        assertEquals(0, r.updated + r.added + r.removed)
        assertEquals("Standup, room 4", byUid("a")!!.title)
        assertNull("deleted here, not brought back", byUid("b"))
        assertEquals("Review, moved", byUid("c")!!.title)
        // Still waiting to go up: the next push reads the journal from where it left off.
        val pending = s.journalSince(pullStart).filter { it.actor != "sync" }.map { it.itemId }.toSet()
        assertTrue(byUid("a")!!.id in pending && byUid("c")!!.id in pending)

        // A whole-calendar read keeps them too.
        s.replaceContents(cal, listOf(remote("a", "Standup")), "Refresh", localSince = pullStart)
        assertEquals(listOf("Review, moved", "Standup, room 4"), s.queryInstances(week(), zone).map { it.title }.sorted())

        // Once pushed, the next pull starts after them, and the server's copy is taken again.
        s.applyRemote(cal, listOf(remote("a", "Standup")), emptySet(), "dav:href", "Server changes", localSince = s.lastJournalId())
        assertEquals("Standup", byUid("a")!!.title)
    }
}
