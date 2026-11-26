package com.wasimaster.wmcalendar.data

import com.wasimaster.wmcalendar.engine.Alarm
import com.wasimaster.wmcalendar.engine.AlertLevel
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.Habit
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.ReminderState
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmsuite.calendar.RRuleCodec
import com.wasimaster.wmsuite.time.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.time.Duration
import kotlin.time.Instant

/** The time index at its edges, the schema climbing from every version, the reminder ledger and habits under random use. */
class StoreEdgesBugTest {
    private val day = LocalDate.of(2026, 11, 23)
    private var now = Instant.parse("2026-11-23T03:00:00Z")

    private fun store(sql: Sql = JdbcSql()): Pair<CalendarStore, Long> {
        val s = CalendarStore(sql, clock = { now }, io = Dispatchers.Unconfined, today = { day })
        return s to s.ensureStarterCalendar("On this phone", "Personal", 1)!!
    }

    /** A series kept in a zone far west of the view is found on the first day the index covers. */
    @Test fun seriesIsFoundAtTheIndexsFirstDayInAFarZone() = runTest {
        val (s, cal) = store()
        val pago = zoneOf("Pacific/Pago_Pago")
        s.create(Item(collectionId = cal, uid = "", title = "Early", start = TimeSpec.Zoned(LocalDateTime.of(2024, 11, 1, 8, 0), pago), rules = listOf(RRuleCodec.parse("FREQ=DAILY"))))
        // The index starts two years before today: 23 Nov 2024. In Kiritimati that day holds the 22nd's 8:00 in Pago Pago.
        val list = s.queryInstances(DayRange.of(LocalDate.of(2024, 11, 23)), zoneOf("Pacific/Kiritimati"))
        assertEquals(listOf(LocalDateTime.of(2024, 11, 22, 8, 0)), list.map { it.key.occurrence })
    }

    /** Whatever the expansion shows of an event that ends before it starts, the index finds too. */
    @Test fun eventEndingBeforeItStartsIsIndexedLikeItIsShown() = runTest {
        val (s, cal) = store()
        val start = LocalDate.of(2026, 12, 2)
        val (id, _) = s.create(Item(collectionId = cal, uid = "", title = "Backwards", start = TimeSpec.AllDay(start), end = TimeSpec.AllDay(start.minusDays(1))))
        val coll = s.collections.value.first { it.id == cal }
        for (z in listOf("UTC", "Pacific/Kiritimati", "Pacific/Pago_Pago")) {
            for (d in -1..1) {
                val range = DayRange.of(start.plusDays(d.toLong()))
                val zone = zoneOf(z)
                val shown = com.wasimaster.wmcalendar.engine.Expansion.occurrences(s.item(id)!!, emptyList(), range, zone, coll).map { it.key }
                assertEquals("$z $range", shown, s.queryInstances(range, zone).map { it.key })
            }
        }
    }

    /** Views follow every change: a write, a hidden calendar, an undo. */
    @Test fun instancesFlowFollowsChanges() = runTest {
        val (s, cal) = store()
        val zone = zoneOf("UTC")
        val range = DayRange(day, day.plusDays(6))
        val seen = ArrayList<List<String>>()
        val job = kotlinx.coroutines.CoroutineScope(Dispatchers.Unconfined).launch { s.instances(range, zone).collect { l -> seen += l.map { it.title } } }
        assertEquals(emptyList<String>(), seen.last())
        val (_, t) = s.create(Item(collectionId = cal, uid = "", title = "A", start = TimeSpec.AllDay(day)))
        assertEquals(listOf("A"), seen.last())
        s.setVisible(cal, false)
        assertEquals(emptyList<String>(), seen.last())
        s.setVisible(cal, true)
        assertEquals(listOf("A"), seen.last())
        s.undo(t)
        assertEquals(emptyList<String>(), seen.last())
        job.cancel()
    }

    /** An account whose calendar cannot be written leaves nothing behind; its settings round trip. */
    @Test fun accountSetupIsAllOrNothing() = runTest {
        val sql = JdbcSql()
        val (s, _) = store(sql)
        val accounts = s.accountStore
        val before = sql.long("SELECT COUNT(*) FROM account")
        try {
            accounts.addWithCalendar(com.wasimaster.wmcalendar.engine.SourceKind.CALDAV, "Work", "https://x", mapOf("k" to "v")) { throw IllegalStateException("no") }
        } catch (_: IllegalStateException) {
        }
        assertEquals(before, sql.long("SELECT COUNT(*) FROM account"))
        val id = accounts.ensure(com.wasimaster.wmcalendar.engine.SourceKind.ICS_URL, "Feed", "https://y")
        val odd = mapOf("quote" to "\"", "nl" to "a\nb", "uni" to "\u09a6\ud83d\ude00", "empty" to "", "json" to "{\"a\":1}")
        accounts.setExtra(id, odd)
        assertEquals(odd, accounts.extra(id))
        accounts.setExtra(id, mapOf("quote" to null))
        assertEquals(odd - "quote", accounts.extra(id))
        repeat(130) { accounts.record(SyncRun(id, now, it % 2 == 0, "run $it")) }
        assertEquals(100L, sql.long("SELECT COUNT(*) FROM sync_log WHERE account_id = ?", id))
        assertEquals("run 129", accounts.log(id, 1).single().message)
    }

    /** A database written by any older version climbs to the newest, and a second open changes nothing. */
    @Test fun schemaClimbsFromEveryVersion() {
        for (from in 0..Schema.VERSION) {
            val sql = JdbcSql()
            sql.exec("CREATE TABLE IF NOT EXISTS meta(key TEXT PRIMARY KEY, value TEXT)")
            for (v in 0 until from) Schema.steps[v].forEach { sql.exec(it) }
            if (from > 0) sql.exec("INSERT OR REPLACE INTO meta(key, value) VALUES('schema', ?)", from.toString())
            Schema.migrate(sql)
            Schema.migrate(sql)
            assertEquals(Schema.VERSION.toString(), sql.one("SELECT value FROM meta WHERE key = 'schema'") { it.string(0) })
            for (t in listOf("item", "instance", "journal", "reminder", "sync_log", "habit", "habit_log", "countdown", "item_fts")) {
                assertEquals("$t from v$from", 1L, sql.long("SELECT COUNT(*) FROM sqlite_master WHERE name = ?", t))
            }
            // The store opens over it and works.
            val (s, cal) = store(sql)
            runTest { s.create(Item(collectionId = cal, uid = "", title = "x", start = TimeSpec.AllDay(day))) }
            assertEquals(1, s.queryInstances(DayRange.of(day), zoneOf("UTC")).size)
        }
    }

    /**
     * Random replans, edits, arms, claims, snoozes and dismissals: no reminder is ever rung
     * twice, and none rings before its time.
     */
    @Test fun ledgerNeverRingsTwiceOrEarly() = runTest {
        val zone = zoneOf("Asia/Dhaka")
        val r = Random(11)
        val (s, cal) = store()
        val ids = ArrayList<Long>()
        repeat(6) {
            val start = TimeSpec.Zoned(LocalDateTime.of(2026, 11, 23, 9, 0).plusMinutes(r.nextInt(3 * 24 * 4) * 15L), zone)
            ids += s.create(
                Item(
                    collectionId = cal, uid = "", title = "E$it", start = start, end = start.plus(Duration.ofMinutes(30)),
                    alarms = listOf(Alarm(r.nextInt(60)), Alarm(0)),
                    rules = if (r.nextBoolean()) listOf(RRuleCodec.parse("FREQ=DAILY;COUNT=4")) else emptyList(),
                ),
            ).first
        }
        val rung = HashMap<String, Instant>()
        val ledger = s.ledger
        fun replan() = ledger.sync(ledger.plan(now.minusSeconds(120), now.plus(Duration.ofDays(8)), zone, AlertLevel.NOTIFY), now.minusSeconds(120))
        replan()
        repeat(400) {
            when (r.nextInt(7)) {
                0 -> replan()
                1 -> {
                    // An event moves, as a whole series or one-off.
                    val id = ids[r.nextInt(ids.size)]
                    val m = s.item(id) ?: return@repeat
                    val by = Duration.ofMinutes((r.nextInt(240) - 120).toLong())
                    s.put(m.copy(start = m.start.plus(by), end = m.end.plus(by)), "Move")
                    replan()
                }
                2 -> ledger.markArmed(ledger.upcoming(8).map { it.key })
                3 -> {
                    // Any alarm the system might deliver: an upcoming one, or one rung before.
                    val keys = ledger.upcoming(20).map { it.key } + rung.keys
                    if (keys.isEmpty()) return@repeat
                    val key = keys[r.nextInt(keys.size)]
                    val rec = ledger.record(key)
                    if (ledger.claim(key)) {
                        assertFalse("$key rang twice", key in rung && ledger.record(key)!!.snoozeUntil == null)
                        val due = rec!!.snoozeUntil ?: rec.fireAt
                        assertFalse("$key rang at $now, due $due", now < due.minusSeconds(5))
                        rung[key] = now
                    }
                }
                4 -> {
                    val keys = rung.keys.toList()
                    if (keys.isNotEmpty()) ledger.snooze(keys[r.nextInt(keys.size)], now.plus(Duration.ofMinutes(5)))
                }
                5 -> ledger.sweepMissed()
                else -> now = now.plus(Duration.ofMinutes(r.nextInt(180).toLong()))
            }
        }
        assertTrue(rung.isNotEmpty())
    }

    /** A snoozed reminder of a deleted event does not ring again; one of a kept event does. */
    @Test fun snoozeSurvivesReplanOnlyWhileTheEventLives() = runTest {
        val zone = zoneOf("Asia/Dhaka")
        val (s, cal) = store()
        val start = TimeSpec.Zoned(LocalDateTime.of(2026, 11, 23, 10, 0), zone)
        val (id, _) = s.create(Item(collectionId = cal, uid = "", title = "A", start = start, alarms = listOf(Alarm(10))))
        fun replan() = s.ledger.sync(s.ledger.plan(now.minusSeconds(120), now.plus(Duration.ofDays(8)), zone, AlertLevel.NOTIFY), now.minusSeconds(120))
        replan()
        val key = s.ledger.upcoming(1).single().key
        now = Instant.parse("2026-11-23T03:50:00Z")
        assertTrue(s.ledger.claim(key))
        s.ledger.snooze(key, now.plus(Duration.ofMinutes(5)))
        replan()
        assertEquals(ReminderState.SNOOZED, s.ledger.record(key)!!.state)
        s.deleteAll(listOf(id), "Delete")
        replan()
        assertEquals(null, s.ledger.record(key))
    }

    /** Random check-ins against a plain map; delete and its undo put everything back. */
    @Test fun habitsFollowAModel() {
        val r = Random(3)
        val sql = JdbcSql()
        Schema.migrate(sql)
        val h = HabitStore(sql)
        val model = HashMap<Long, HashMap<LocalDate, Int>>()
        val ids = ArrayList<Long>()
        repeat(5) { ids += h.save(Habit(name = "H$it", color = it, created = day)); model[ids.last()] = HashMap() }
        repeat(500) {
            val id = ids[r.nextInt(ids.size)]
            val d = day.plusDays(r.nextInt(20).toLong())
            when (r.nextInt(6)) {
                in 0..3 -> {
                    val c = r.nextInt(5) - 1
                    val before = h.set(id, d, c)
                    assertEquals(model[id]!![d] ?: 0, before)
                    if (c <= 0) model[id]!!.remove(d) else model[id]!![d] = c
                }
                4 -> {
                    val undo = h.delete(id)
                    assertTrue(h.habits.value.none { it.id == id })
                    assertTrue(h.log.value[id].isNullOrEmpty())
                    undo()
                }
                else -> h.move(ids.shuffled(kotlin.random.Random(r.nextLong())))
            }
            assertEquals(model.filterValues { it.isNotEmpty() }, h.log.value)
            assertEquals(ids.toSet(), h.habits.value.map { it.id }.toSet())
        }
    }
}
