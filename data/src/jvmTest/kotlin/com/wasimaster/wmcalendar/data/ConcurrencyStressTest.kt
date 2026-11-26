package com.wasimaster.wmcalendar.data

import com.wasimaster.wmcalendar.engine.Alarm
import com.wasimaster.wmcalendar.engine.AlertLevel
import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.EditScope
import com.wasimaster.wmcalendar.engine.Expansion
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.Route
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmcalendar.engine.UndoToken
import com.wasimaster.wmcalendar.engine.ics.IcsSeries
import com.wasimaster.wmcalendar.engine.ics.ImportMode
import com.wasimaster.wmsuite.calendar.RRuleCodec
import com.wasimaster.wmsuite.time.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Random
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * The store as the app uses it: the screens, sync, the reminder re-arm, widgets, the phone
 * mirror and a daily clean-up all at once, over one database opened as the phone opens it
 * ([WalSql]). Each thread runs a fixed-seed script of a bounded number of steps; whatever the
 * interleaving, afterwards the index must match a full expansion, the cache the database, every
 * journal row reach the pusher, every reminder ring once and every undo work once or be refused.
 */
class ConcurrencyStressTest {
    private val day = LocalDate.of(2026, 11, 23)
    private val zone = zoneOf("Asia/Dhaka")
    private val zones = listOf("UTC", "Asia/Dhaka", "America/New_York", "Europe/London").map { zoneOf(it) }
    private val words = listOf("alpha", "beta", "gamma", "delta", "standup", "review")
    private val rules = listOf("FREQ=DAILY", "FREQ=DAILY;COUNT=3", "FREQ=WEEKLY;BYDAY=MO,TH", "FREQ=DAILY;INTERVAL=2;COUNT=20")

    private fun Random.title() = List(1 + nextInt(2)) { words[nextInt(words.size)] }.joinToString(" ")

    private fun Random.item(cal: Long, uid: String = ""): Item {
        val w = day.minusDays(5).plusDays(nextInt(20).toLong()).atTime(nextInt(24), 0)
        val start: TimeSpec = when (nextInt(3)) {
            0 -> TimeSpec.AllDay(w.toLocalDate())
            1 -> TimeSpec.Floating(w)
            else -> TimeSpec.Zoned(w, zones[nextInt(zones.size)])
        }
        return Item(
            collectionId = cal, uid = uid, title = title(), start = start, end = start.plus(Duration.ofMinutes(30L * (1 + nextInt(6)))),
            rules = if (nextInt(3) == 0) listOf(RRuleCodec.parse(rules[nextInt(rules.size)])) else emptyList(),
            alarms = if (nextBoolean()) listOf(Alarm(minutesBefore = 10)) else emptyList(),
        )
    }

    private class World(
        val sql: WalSql,
        val store: CalendarStore,
        val personal: Long,
        val work: Long,
        val server: Long,
        val serverAccount: Long,
        val feed: Long,
    ) {
        val tokens = CopyOnWriteArrayList<UndoToken>()
        val undone = ConcurrentHashMap<Long, AtomicInteger>()
        val claims = ConcurrentHashMap<String, AtomicInteger>()
        val failures = ConcurrentLinkedQueue<Throwable>()
        val ids: MutableSet<Long> = ConcurrentHashMap.newKeySet()
    }

    private fun world(dir: File): World {
        val sql = WalSql(File(dir, "calendar.db"))
        val tick = AtomicLong()
        // Every reading of the clock a second on, so old journal rows age and the pruner has work.
        val s = CalendarStore(sql, clock = { Instant.parse("2026-11-23T03:00:00Z").plusSeconds(tick.incrementAndGet()) }, io = Dispatchers.Unconfined, today = { day })
        s.foldDuplicates = false
        val personal = s.ensureStarterCalendar("On this phone", "Personal", 1)!!
        val acc = s.localAccount("On this phone")
        return runBlocking {
            val work = s.saveCollection(Collection(accountId = acc, source = SourceKind.LOCAL, name = "Work", color = 2))
            val serverAccount = s.accountStore.ensure(SourceKind.CALDAV, "Server", "https://dav.example")
            val server = s.saveCollection(Collection(accountId = serverAccount, source = SourceKind.CALDAV, name = "Server", color = 3))
            val feed = s.saveCollection(Collection(accountId = acc, source = SourceKind.ICS_URL, name = "Feed", color = 4))
            s.accountStore.setExtra(serverAccount, mapOf(CalendarStore.PUSH_MARK to s.lastJournalId().toString()))
            World(sql, s, personal, work, server, serverAccount, feed)
        }
    }

    private fun World.masters(): List<Item> =
        sql.query("SELECT json FROM item WHERE master_id IS NULL AND deleted = 0") { ItemCodec.decode(it.string(0)!!) }

    private fun World.record(t: UndoToken?) {
        if (t != null && t.group > 0) tokens += t
    }

    /** The screens: adding, changing, moving, deleting, dragging. */
    private fun World.ui(r: Random) = runBlocking {
        val cals = listOf(personal, work, server)
        val pick = masters().filter { it.collectionId in cals }.let { if (it.isEmpty()) null else it[r.nextInt(it.size)] }
        when (if (pick == null) 0 else r.nextInt(9)) {
            0, 1 -> store.create(r.item(cals[r.nextInt(cals.size)])).let { (id, t) -> ids += id; record(t) }
            2 -> record(store.put(pick!!.copy(title = r.title()), "Change"))
            3 -> record(store.deleteAll(listOf(pick!!.id), "Delete"))
            4 -> {
                val occ = store.queryInstances(DayRange(day.minusDays(5), day.plusDays(20)), zone, policy = null).filter { it.masterId == pick!!.id }
                if (occ.isNotEmpty()) {
                    val o = occ[r.nextInt(occ.size)]
                    val st = pick!!.start.withLocal(o.key.occurrence.plusHours(r.nextInt(5).toLong() - 2))
                    record(store.edit(pick.id, o.key.occurrence, pick.copy(title = r.title(), start = st, end = st.plus(pick.duration)), EditScope.entries[r.nextInt(3)]))
                }
            }
            5 -> record(store.move(pick!!.id, cals[r.nextInt(cals.size)]))
            6 -> record(store.delete(pick!!.id, pick.start.local, EditScope.entries[r.nextInt(3)]))
            7 -> store.duplicate(pick!!.id).let { (id, t) -> ids += id; record(t) }
            else -> {
                val occ = store.queryInstances(DayRange(day, day.plusDays(7)), zone, policy = null)
                if (occ.isNotEmpty()) {
                    // A series deleted under the drag is refused whole: the one exception expected.
                    try {
                        record(store.shiftAll(List(1 + r.nextInt(3)) { occ[r.nextInt(occ.size)] }.map { it.masterId to it.key.occurrence }, Duration.ofMinutes(15), "Shift"))
                    } catch (_: NoSuchElementException) {
                    }
                }
            }
        }
    }

    /** Undo, from two threads that often reach for the same change. */
    private fun World.undo(r: Random) = runBlocking {
        val t = tokens.lastOrNull()?.takeIf { r.nextBoolean() } ?: tokens.takeIf { it.isNotEmpty() }?.let { it[r.nextInt(it.size)] } ?: return@runBlocking
        val can = store.canUndo(t)
        val next = store.undo(t)
        if (next != null) {
            undone.getOrPut(t.group) { AtomicInteger() }.incrementAndGet()
            record(next)
        }
        // Once refused, refused for good: nothing makes a change undoable again.
        if (!can) assertNull("undo of ${t.group} said it could not, then did", next)
    }

    /** A server's pull: upserts and deletions by href, a subscription refresh, both with the local edits during the pull kept. */
    private fun World.sync(r: Random) = runBlocking {
        val since = store.lastJournalId()
        val upserts = List(r.nextInt(4)) { val uid = "srv${r.nextInt(8)}"; IcsSeries(r.item(0, uid).copy(extra = mapOf("dav:href" to "/$uid.ics"))) }
        val gone = List(r.nextInt(2)) { "/srv${r.nextInt(8)}.ics" }.toSet()
        store.applyRemote(server, upserts, gone, "dav:href", "Server changes", localSince = since)
        if (r.nextInt(3) == 0) store.replaceContents(feed, List(r.nextInt(5)) { IcsSeries(r.item(0, "feed${r.nextInt(6)}")) }, "Refresh", localSince = since)
    }

    /** A source pushing: it must see every journal row once, in order, with none missing. */
    private fun World.push(seen: AtomicLong) {
        val wm = store.accountStore.extra(serverAccount)[CalendarStore.PUSH_MARK]!!.toLong()
        assertEquals("the pusher's own mark", seen.get(), wm)
        val rows = store.journalSince(wm)
        var expect = wm + 1
        for (row in rows) {
            assertEquals("journal row after $wm missing (pruned or never written)", expect, row.id)
            expect++
        }
        if (rows.isNotEmpty()) {
            seen.set(rows.last().id)
            store.accountStore.setExtra(serverAccount, mapOf(CalendarStore.PUSH_MARK to rows.last().id.toString()))
        }
    }

    /** The reminder re-arm and the alarm receiver. */
    private fun World.reminders(r: Random) {
        val now = Instant.parse("2026-11-23T03:00:00Z")
        val ledger = store.ledger
        val plan = ledger.plan(now.minus(Duration.ofDays(1)), now.plus(Duration.ofDays(3)), zone, AlertLevel.NOTIFY)
        ledger.sync(plan, now.minus(Duration.ofDays(1)))
        ledger.markArmed(plan.take(5).map { it.key })
        for (a in plan.shuffled(r).take(6)) if (ledger.claim(a.key)) claims.getOrPut(a.key) { AtomicInteger() }.incrementAndGet()
        if (r.nextInt(4) == 0) ledger.sweepMissed()
    }

    /** Widgets, search, history and the phone mirror's bookkeeping. */
    private fun World.views(r: Random) = runBlocking {
        val range = DayRange(day.minusDays(r.nextInt(10).toLong()), day.plusDays(r.nextInt(20).toLong()))
        store.digestsOf(range, store.queryInstances(range, zones[r.nextInt(zones.size)]), zone)
        store.runSearch(words[r.nextInt(words.size)], zone)
        store.changesSince(Instant.EPOCH, afterMark = (store.changesMark() - 20).coerceAtLeast(0))
        store.moments(50).takeIf { it.isNotEmpty() }?.let { m -> store.instancesBefore(m[r.nextInt(m.size)].group, range, zone) }
        masters().takeIf { it.isNotEmpty() }?.let { all ->
            val m = all[r.nextInt(all.size)]
            store.history(m.uid)
            if (m.collectionId == personal) {
                store.annotate(m.id, mapOf("device:id" to m.id.toString()))
                val found = store.itemsByExtra(listOf(personal, work), "device:id", m.id.toString())
                assertTrue("found by extra: $found", found.all { it.extra["device:id"] == m.id.toString() })
            }
        }
    }

    /** Imports of files and invitations, and the daily clean-up. */
    private fun World.maintenance(r: Random) = runBlocking {
        when (r.nextInt(4)) {
            0 -> {
                val (_, t) = store.import(work, List(1 + r.nextInt(3)) { IcsSeries(r.item(0, "file${r.nextInt(5)}")) }, ImportMode.entries[r.nextInt(3)], "Import")
                record(t)
            }
            1 -> {
                val victims = masters().filter { it.collectionId == work }.shuffled(r).take(1).map { it.id }
                val (_, t) = store.import(work, listOf(IcsSeries(r.item(0, "inv${r.nextInt(3)}"))), ImportMode.REPLACE, "Invitation", remove = victims)
                record(t)
            }
            2 -> store.pruneJournal(keepDays = 0, keepChanges = 5)
            else -> store.setVisible(work, r.nextBoolean())
        }
    }

    private fun run(seed: Long, steps: Int) {
        val dir = Files.createTempDirectory("wm-stress").toFile()
        try {
            val w = world(dir)
            w.sql.use {
                val pushed = AtomicLong(w.store.accountStore.extra(w.serverAccount)[CalendarStore.PUSH_MARK]!!.toLong())
                val roles: List<(Random) -> Unit> = listOf(
                    { r -> w.ui(r) }, { r -> w.ui(r) }, { r -> w.undo(r) }, { r -> w.undo(r) }, { r -> w.sync(r) },
                    { _ -> w.push(pushed) }, { r -> w.reminders(r) }, { r -> w.reminders(r) }, { r -> w.views(r) }, { r -> w.maintenance(r) },
                )
                val pool = Executors.newFixedThreadPool(roles.size)
                val go = CountDownLatch(1)
                roles.forEachIndexed { i, role ->
                    pool.execute {
                        val r = Random(seed * 31 + i)
                        go.await()
                        repeat(steps) { step ->
                            try {
                                role(r)
                            } catch (t: Throwable) {
                                w.failures += AssertionError("role $i step $step: $t", t)
                            }
                        }
                    }
                }
                go.countDown()
                pool.shutdown()
                if (!pool.awaitTermination(90, TimeUnit.SECONDS)) {
                    val stacks = Thread.getAllStackTraces().entries.filter { it.key.name.startsWith("pool") }
                        .joinToString("\n\n") { (t, st) -> t.name + "\n" + st.take(25).joinToString("\n") { "  at $it" } }
                    pool.shutdownNow()
                    fail("Deadlock or runaway: threads still busy after 90 s\n$stacks")
                }
                w.failures.firstOrNull()?.let { first ->
                    w.failures.drop(1).forEach { first.addSuppressed(it) }
                    throw first
                }
                w.check(pushed)
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun World.check(pushed: AtomicLong) = runBlocking {
        // Every journal row reached the pusher, pruning or not.
        push(pushed)
        assertEquals(store.lastJournalId(), pushed.get())
        // No change undone twice; no reminder rung twice.
        undone.forEach { (g, n) -> assertEquals("group $g undone", 1, n.get()) }
        claims.forEach { (k, n) -> assertEquals("reminder $k claimed", 1, n.get()) }
        // What is cached is what is stored, and nothing deleted is still cached.
        val rows = sql.query("SELECT id, json FROM item WHERE deleted = 0") { it.long(0) to ItemCodec.decode(it.string(1)!!) }.toMap()
        for ((id, item) in rows) assertEquals("item $id", item, store.itemNow(id))
        for (id in ids) if (id !in rows) assertNull("deleted item $id still cached", store.itemNow(id))
        // Nothing left pointing at what is gone.
        assertEquals(0L, sql.long("SELECT COUNT(*) FROM item WHERE master_id IS NOT NULL AND master_id NOT IN (SELECT id FROM item)"))
        assertEquals(0L, sql.long("SELECT COUNT(*) FROM instance WHERE master_id NOT IN (SELECT id FROM item)"))
        assertEquals(0L, sql.long("SELECT COUNT(*) FROM item_fts WHERE rowid NOT IN (SELECT id FROM item)"))
        assertEquals(0L, sql.long("SELECT COUNT(*) FROM item WHERE id NOT IN (SELECT rowid FROM item_fts)"))
        // The index finds exactly what expanding every series finds.
        val shown = store.collections.value.filter { it.visible && it.route == Route.ACTIVE }.associateBy { it.id }
        for (z in zones) for (first in listOf(day.minusDays(6), day, day.plusDays(9))) {
            val range = DayRange(first, first.plusDays(6))
            val want = HashSet<Triple<Long, LocalDateTime, Instant>>()
            for (m in rows.values.filter { it.masterId == null }) {
                val coll = shown[m.collectionId] ?: continue
                Expansion.occurrences(m, if (m.isRecurring) rows.values.filter { it.masterId == m.id } else emptyList(), range, z, coll)
                    .forEach { want += Triple(it.masterId, it.key.occurrence, it.start) }
            }
            val got = store.queryInstances(range, z, policy = null).map { Triple(it.masterId, it.key.occurrence, it.start) }.toSet()
            assertEquals("range $range in $z", want, got)
        }
        // Each token left either undoes once or is refused, and says which beforehand.
        for (t in tokens.reversed()) {
            val can = store.canUndo(t)
            val next = store.undo(t)
            assertEquals("token ${t.group}: canUndo said $can", can, next != null)
            assertNull("token ${t.group} undone twice", store.undo(t))
        }
    }

    @Test fun seed1() = run(1, 50)
    @Test fun seed2() = run(2, 50)
    @Test fun seed3() = run(3, 50)
}
