package com.wasimaster.wmcalendar.data

import com.wasimaster.wmcalendar.engine.AccountState
import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.SourceKind
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.time.Clock
import kotlin.time.Instant

/** One run of one account's sync, for Sync Health. */
data class SyncRun(
    val accountId: Long,
    val at: Instant,
    val ok: Boolean,
    val message: String?,
    val added: Int = 0,
    val updated: Int = 0,
    val removed: Int = 0,
    val durationMs: Long = 0,
)

/**
 * Accounts' own records: the settings a source keeps (an address, a validator, an interval)
 * and the log of their runs. Kept beside the store, under the same database.
 */
class AccountStore(private val sql: Sql, private val store: CalendarStore, private val clock: () -> Instant = { Clock.System.now() }) {

    fun extra(accountId: Long): Map<String, String> {
        val text = sql.one("SELECT extra FROM account WHERE id = ?", accountId) { it.string(0) } ?: return emptyMap()
        return runCatching { Json.parseToJsonElement(text).jsonObject.mapValues { (it.value as? JsonPrimitive)?.content ?: it.value.toString() } }.getOrDefault(emptyMap())
    }

    fun setExtra(accountId: Long, values: Map<String, String?>) = sql.transaction {
        val next = extra(accountId).toMutableMap()
        for ((k, v) in values) if (v == null) next.remove(k) else next[k] = v
        sql.exec("UPDATE account SET extra = ? WHERE id = ?", JsonObject(next.mapValues { JsonPrimitive(it.value) }).toString(), accountId)
    }

    /** Records how a run went, and the account's state after it. */
    fun record(run: SyncRun) {
        sql.transaction {
            sql.exec(
                "INSERT INTO sync_log(account_id, ts, ok, message, added, updated, removed, duration_ms) VALUES(?, ?, ?, ?, ?, ?, ?, ?)",
                run.accountId, run.at.toEpochMilliseconds(), run.ok, run.message, run.added, run.updated, run.removed, run.durationMs,
            )
            if (run.ok) sql.exec("UPDATE account SET last_success = ?, last_error = NULL, state = 'OK' WHERE id = ?", run.at.toEpochMilliseconds(), run.accountId)
            else sql.exec("UPDATE account SET last_error = ? WHERE id = ?", run.message, run.accountId)
            // A hundred runs per account is plenty to see a pattern.
            sql.exec(
                "DELETE FROM sync_log WHERE account_id = ? AND id NOT IN (SELECT id FROM sync_log WHERE account_id = ? ORDER BY id DESC LIMIT 100)",
                run.accountId, run.accountId,
            )
        }
        store.reloadAccounts()
    }

    fun log(accountId: Long, limit: Int = 30): List<SyncRun> = sql.query(
        "SELECT account_id, ts, ok, message, added, updated, removed, duration_ms FROM sync_log WHERE account_id = ? ORDER BY id DESC LIMIT ?", accountId, limit,
    ) { SyncRun(it.long(0), Instant.fromEpochMilliseconds(it.long(1)), it.long(2) != 0L, it.string(3), it.int(4), it.int(5), it.int(6), it.long(7)) }

    fun setState(accountId: Long, state: AccountState) {
        sql.exec("UPDATE account SET state = ? WHERE id = ?", state.name, accountId)
        store.reloadAccounts()
    }

    /**
     * Adds an account and its one calendar together. If either cannot be written, neither is:
     * a failed setup leaves nothing behind.
     */
    suspend fun addWithCalendar(kind: SourceKind, label: String, baseUrl: String, extra: Map<String, String>, calendar: (Long) -> Collection): Pair<Long, Long> = withContext(store.io) {
        val accountId = sql.transaction {
            sql.insert(
                "INSERT INTO account(kind, label, base_url, state, extra) VALUES(?, ?, ?, 'SETUP', ?)",
                kind.name, label, baseUrl, JsonObject(extra.mapValues { JsonPrimitive(it.value) }).toString(),
            )
        }
        try {
            val cid = store.saveCollection(calendar(accountId), actor = CalendarStore.SETUP)
            sql.exec("UPDATE account SET state = 'OK' WHERE id = ?", accountId)
            store.reloadAccounts()
            accountId to cid
        } catch (t: Throwable) {
            remove(accountId)
            throw t
        }
    }

    /** An account and several calendars together; nothing is left if any of it fails. */
    suspend fun addWithCalendars(kind: SourceKind, label: String, baseUrl: String, user: String, extra: Map<String, String>, calendars: (Long) -> List<Collection>): Long = withContext(store.io) {
        val accountId = sql.transaction {
            sql.insert(
                "INSERT INTO account(kind, label, user, base_url, state, extra) VALUES(?, ?, ?, ?, 'SETUP', ?)",
                kind.name, label, user, baseUrl, JsonObject(extra.mapValues { JsonPrimitive(it.value) }).toString(),
            )
        }
        try {
            for (c in calendars(accountId)) store.saveCollection(c, actor = CalendarStore.SETUP)
            sql.exec("UPDATE account SET state = 'OK' WHERE id = ?", accountId)
            store.reloadAccounts()
        } catch (t: Throwable) {
            remove(accountId)
            throw t
        }
        accountId
    }

    /** The account of [kind] with [label] and [baseUrl], made if there is none. For sources that need no setup. */
    fun ensure(kind: SourceKind, label: String, baseUrl: String): Long {
        val id = sql.transaction {
            sql.long("SELECT id FROM account WHERE kind = ? AND label = ? AND base_url = ?", kind.name, label, baseUrl)
                ?: sql.insert("INSERT INTO account(kind, label, base_url, state) VALUES(?, ?, ?, 'OK')", kind.name, label, baseUrl)
        }
        store.reloadAccounts()
        return id
    }

    /** Removes an account, its calendars and their events, and its log. Off the caller's thread, like every suspending store call. */
    suspend fun remove(accountId: Long): Unit = withContext(store.io) {
        for (c in store.collections.value.filter { it.accountId == accountId }) store.deleteCollection(c.id, actor = CalendarStore.SETUP)
        sql.transaction {
            sql.exec("DELETE FROM sync_log WHERE account_id = ?", accountId)
            sql.exec("DELETE FROM account WHERE id = ?", accountId)
        }
        store.reloadAccounts()
    }

    /** Accounts left half made by a setup that never finished (the app was killed mid-way). */
    suspend fun sweepUnfinished(): Unit = withContext(store.io) {
        sql.query("SELECT id FROM account WHERE state = 'SETUP'") { it.long(0) }.forEach { remove(it) }
    }
}
