package com.wasimaster.wmcalendar.data

import com.wasimaster.wmcalendar.engine.AlertLevel
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.DueAlarm
import com.wasimaster.wmcalendar.engine.ReminderPlanner
import com.wasimaster.wmcalendar.engine.ReminderRecord
import com.wasimaster.wmcalendar.engine.ReminderState
import com.wasimaster.wmcalendar.engine.AlertOwner
import com.wasimaster.wmsuite.time.atZone
import com.wasimaster.wmsuite.time.minusDays
import com.wasimaster.wmsuite.time.plusDays
import kotlinx.datetime.TimeZone
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * The record of every reminder: planned, set with the system, rung, snoozed, dismissed or
 * missed. A reminder is rung only by moving its row out of PENDING or ARMED, which can happen
 * once, so nothing that re-arms (a reboot, a sync, a zone change) can ring it twice.
 */
class ReminderLedger(private val sql: Sql, private val store: CalendarStore, private val clock: () -> Instant = { Clock.System.now() }) {

    /**
     * Reminders the app adds that no event's alarm asks for: when to leave for an event, and
     * the wake-up before the day's first one. Given the planned occurrences and the window;
     * their keys must not collide with alarm keys, so each starts with its own word.
     */
    @Volatile var extra: ((instances: List<com.wasimaster.wmcalendar.engine.Instance>, from: Instant, to: Instant, zone: TimeZone) -> List<DueAlarm>)? = null

    /** What should ring from [from] to [to], planned from the calendars WM Calendar reminds for. */
    fun plan(from: Instant, to: Instant, zone: TimeZone, defaultLevel: AlertLevel): List<DueAlarm> {
        // Alarms can come days before their event, so look at events a little past the window.
        val range = DayRange(from.atZone(zone).toLocalDate().minusDays(1), to.atZone(zone).toLocalDate().plusDays(ReminderPlanner.HORIZON_DAYS))
        val colls = store.collections.value.associateBy { it.id }
        // Hidden calendars still remind: hiding is about the view, not about forgetting.
        val all = store.collections.value.map { it.copy(visible = true) }
        val instances = store.queryInstances(range, zone, all)
        val planned = ReminderPlanner.due(
            instances,
            items = { store.itemNow(it) },
            uidOf = { store.itemNow(it)?.uid },
            owned = { colls[it]?.alertOwner == AlertOwner.WM },
            defaultLevel = { defaultLevel },
            from = from, to = to,
        )
        val more = extra?.let { f -> runCatching { f(instances, from, to, zone) }.getOrDefault(emptyList()) }.orEmpty()
            .filter { it.fireAt >= from && it.fireAt < to }
        return if (more.isEmpty()) planned else (planned + more).distinctBy { it.key }.sortedBy { it.fireAt }
    }

    /** Writes the plan into the ledger: new reminders become PENDING, ones that left the plan go. */
    fun sync(plan: List<DueAlarm>, from: Instant) = sql.transaction {
        val keys = plan.map { it.key }.toSet()
        // Planned reminders no longer wanted (event moved, alarm removed) are dropped, unless rung.
        sql.query("SELECT rkey FROM reminder WHERE state IN ('PENDING', 'ARMED') AND fire_at >= ?", from.toEpochMilliseconds()) { it.string(0)!! }
            .filter { it !in keys }.forEach { sql.exec("DELETE FROM reminder WHERE rkey = ?", it) }
        // A snoozed reminder of an event since deleted must not ring again.
        // Looked up by id for each snoozed one: "NOT IN (SELECT id FROM item)" read every event at every re-arm.
        sql.exec("DELETE FROM reminder WHERE state = 'SNOOZED' AND NOT EXISTS (SELECT 1 FROM item WHERE item.id = reminder.item_id AND item.deleted = 0)")
        for (a in plan) {
            // No UPSERT: Android 8's SQLite is older than it.
            sql.exec("INSERT OR IGNORE INTO reminder(rkey, item_id, fire_at, state, title) VALUES(?, ?, ?, 'PENDING', ?)", a.key, a.itemId, a.fireAt.toEpochMilliseconds(), a.title)
            sql.exec("UPDATE reminder SET fire_at = ?, title = ?, item_id = ? WHERE rkey = ? AND state IN ('PENDING', 'ARMED')", a.fireAt.toEpochMilliseconds(), a.title, a.itemId, a.key)
            // Kept past the plan: a snooze rings long after its first time has left the planned window.
            sql.exec("INSERT OR REPLACE INTO reminder_level(rkey, level) VALUES(?, ?)", a.key, a.level.name)
        }
        sql.exec("DELETE FROM reminder_level WHERE NOT EXISTS (SELECT 1 FROM reminder WHERE reminder.rkey = reminder_level.rkey)")
    }

    /**
     * The level [key] rings at, as last planned or snoozed: for re-arming and mirroring a snooze
     * whose first time is no longer in the plan. Null for a key never planned.
     */
    fun level(key: String): AlertLevel? =
        sql.one("SELECT level FROM reminder_level WHERE rkey = ?", key) { it.string(0) }?.let { runCatching { AlertLevel.valueOf(it) }.getOrNull() }

    fun record(key: String): ReminderRecord? = sql.one("SELECT $COLS FROM reminder WHERE rkey = ?", key, map = ::row)

    /** The next reminders still to ring, snoozed ones included, soonest first. */
    fun upcoming(limit: Int): List<ReminderRecord> = sql.query(
        "SELECT $COLS FROM reminder WHERE state IN ('PENDING', 'ARMED') OR (state = 'SNOOZED') ORDER BY COALESCE(snooze_until, fire_at) LIMIT ?", limit, map = ::row,
    )

    fun markArmed(keys: Collection<String>) {
        val now = clock().toEpochMilliseconds()
        sql.transaction { keys.forEach { sql.exec("UPDATE reminder SET state = 'ARMED', armed_at = ? WHERE rkey = ? AND state = 'PENDING'", now, it) } }
    }

    /**
     * Claims [key] for ringing. True for exactly one caller; false when it already rang, was
     * dismissed, or is not known. Records how late it rang.
     */
    fun claim(key: String): Boolean = sql.transaction {
        val r = record(key) ?: return@transaction false
        val due = r.snoozeUntil ?: r.fireAt
        if (r.state !in setOf(ReminderState.PENDING, ReminderState.ARMED, ReminderState.SNOOZED)) return@transaction false
        // Not yet due: snoozed, or an alarm set for an earlier time before the event moved later.
        if (clock() < due - 5.seconds) return@transaction false
        val now = clock()
        sql.exec(
            "UPDATE reminder SET state = 'FIRED', fired_at = ?, latency_ms = ? WHERE rkey = ? AND state IN ('PENDING', 'ARMED', 'SNOOZED')",
            now.toEpochMilliseconds(), (now - due).inWholeMilliseconds.coerceAtLeast(0), key,
        )
        true
    }

    /** Snoozes [key] to [until]; [level], when known (the alarm carried it), is kept for when it rings again. */
    fun snooze(key: String, until: Instant, level: AlertLevel? = null) {
        sql.transaction {
            sql.exec("UPDATE reminder SET state = 'SNOOZED', snooze_until = ? WHERE rkey = ?", until.toEpochMilliseconds(), key)
            if (level != null && sql.long("SELECT 1 FROM reminder WHERE rkey = ?", key) != null) {
                sql.exec("INSERT OR REPLACE INTO reminder_level(rkey, level) VALUES(?, ?)", key, level.name)
            }
        }
    }

    fun dismiss(key: String) {
        sql.exec("UPDATE reminder SET state = 'DISMISSED' WHERE rkey = ?", key)
    }

    /** Reminders whose moment passed without ringing: marked MISSED and returned to be shown late. */
    fun sweepMissed(grace: Duration = 2.minutes): List<ReminderRecord> = sql.transaction {
        val cutoff = clock().minus(grace).toEpochMilliseconds()
        val missed = sql.query(
            "SELECT $COLS FROM reminder WHERE (state IN ('PENDING', 'ARMED') AND fire_at < ?) OR (state = 'SNOOZED' AND snooze_until < ?)", cutoff, cutoff, map = ::row,
        )
        missed.forEach { sql.exec("UPDATE reminder SET state = 'MISSED', latency_ms = ? WHERE rkey = ?", clock().toEpochMilliseconds() - (it.snoozeUntil ?: it.fireAt).toEpochMilliseconds(), it.key) }
        missed
    }

    /** The last rung, late and missed reminders, for Reminder Health. */
    fun log(limit: Int = 50): List<ReminderRecord> =
        sql.query("SELECT $COLS FROM reminder WHERE state IN ('FIRED', 'MISSED', 'DISMISSED') ORDER BY COALESCE(fired_at, fire_at) DESC LIMIT ?", limit, map = ::row)

    /** Forgets rung reminders older than [keep], so the ledger does not grow for ever. */
    fun prune(keep: Duration = 30.days) {
        sql.transaction {
            sql.exec("DELETE FROM reminder WHERE fire_at < ? AND state NOT IN ('PENDING', 'ARMED', 'SNOOZED')", clock().minus(keep).toEpochMilliseconds())
            sql.exec("DELETE FROM reminder_level WHERE NOT EXISTS (SELECT 1 FROM reminder WHERE reminder.rkey = reminder_level.rkey)")
        }
    }

    private fun row(r: Row) = ReminderRecord(
        key = r.string(0)!!, itemId = r.long(1), fireAt = Instant.fromEpochMilliseconds(r.long(2)),
        state = runCatching { ReminderState.valueOf(r.string(3)!!) }.getOrDefault(ReminderState.PENDING),
        armedAt = r.longOrNull(4)?.let { Instant.fromEpochMilliseconds(it) }, firedAt = r.longOrNull(5)?.let { Instant.fromEpochMilliseconds(it) },
        snoozeUntil = r.longOrNull(6)?.let { Instant.fromEpochMilliseconds(it) }, latencyMs = r.longOrNull(7), title = r.string(8) ?: "",
    )

    private companion object {
        const val COLS = "rkey, item_id, fire_at, state, armed_at, fired_at, snooze_until, latency_ms, title"
    }
}
