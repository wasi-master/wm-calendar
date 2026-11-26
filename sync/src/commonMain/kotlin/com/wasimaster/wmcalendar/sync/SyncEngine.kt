package com.wasimaster.wmcalendar.sync

import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.data.SyncRun
import com.wasimaster.wmcalendar.engine.Account
import com.wasimaster.wmcalendar.engine.AccountState
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.platform.IoDispatcher
import com.wasimaster.wmcalendar.engine.platform.ReentrantLock
import com.wasimaster.wmcalendar.engine.platform.withLock
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * Runs every account's sync on its own schedule, one run per account at a time. A failing
 * account waits longer each time (15 minutes, then 30, then an hour, up to its own interval),
 * unless the server said how long to wait (Retry-After, held between a second and an hour),
 * and every run, good or bad, goes in the log Sync Health shows.
 */
class SyncEngine(
    private val store: CalendarStore,
    private val http: Http,
    private val zone: () -> TimeZone = { TimeZone.currentSystemDefault() },
    private val clock: () -> Instant = { Clock.System.now() },
    /** The signed-in connection for a CalDAV account; null when its password is missing. */
    private val davFor: (Account) -> com.wasimaster.wmcalendar.sync.dav.DavHttp? = { null },
    /** JSON with a fresh access token for a Google or Microsoft account; null when signed out. */
    private val restFor: (Account) -> com.wasimaster.wmcalendar.sync.oauth.RestJson? = { null },
) {
    private val locks = HashMap<Long, Mutex>()
    private val locksLock = ReentrantLock()

    private val syncable = setOf(SourceKind.ICS_URL, SourceKind.CALDAV, SourceKind.GOOGLE, SourceKind.MSGRAPH)
    private val twoWay = setOf(SourceKind.CALDAV, SourceKind.GOOGLE, SourceKind.MSGRAPH)

    fun accounts(): List<Account> = store.accounts.value.filter { it.kind in syncable && it.state != AccountState.DISABLED && it.state != AccountState.SETUP }

    /** When [account] should next be synced. */
    fun nextDue(account: Account): Instant {
        val extra = store.accountStore.extra(account.id)
        // Kept values are read within bounds: a year at most, and a fail count that cannot shift the backoff past its range.
        val refresh = (extra[IcsSubscriptions.REFRESH]?.toLongOrNull() ?: IcsSubscriptions.DEFAULT_REFRESH.toLong()).coerceIn(15, 366L * 24 * 60).minutes
        val lastTry = extra[IcsSubscriptions.LAST_TRY]?.toLongOrNull()?.let { Instant.fromEpochMilliseconds(it) } ?: return Instant.fromEpochMilliseconds(0)
        val fails = (extra[IcsSubscriptions.FAILS]?.toIntOrNull() ?: 0).coerceAtLeast(0)
        val wait = if (fails == 0) refresh else retryAfter(account) ?: minOf(refresh, (15L shl (fails - 1).coerceAtMost(8)).minutes)
        return lastTry + wait
    }

    /**
     * How long the server asked [account]'s last failed run to wait before the next (Retry-After),
     * or null. [nextDue] already honours it; a scheduler that looks less often than this can use
     * it to run once more at [nextDue].
     */
    fun retryAfter(account: Account): Duration? {
        val extra = store.accountStore.extra(account.id)
        if ((extra[IcsSubscriptions.FAILS]?.toIntOrNull() ?: 0) <= 0) return null
        return extra[RETRY_AFTER]?.toLongOrNull()?.let { it.coerceIn(1, 3600).seconds }
    }

    companion object {
        /** Seconds the server asked the last failed run to wait, kept until a run succeeds or fails without asking. */
        const val RETRY_AFTER = "retry_after_s"
        /**
         * Events the last good run could not write whole to the server (a repeat Outlook cannot
         * hold, say), one line each, "“title”: what": the run itself went well, so these are not
         * its error. Gone when there are none. Kept here and shown on the server as far as it can.
         */
        const val PROBLEMS = "problems"
    }

    /** Pushes and pulls the accounts that take edits (CalDAV) after a change here. */
    suspend fun syncWritable(): List<SyncRun> = accounts().filter { it.kind in twoWay }.map { sync(it.id, force = false) }

    /** Syncs every account that is due, or all of them when [force]. */
    suspend fun syncAll(force: Boolean = false): List<SyncRun> = accounts().filter { force || nextDue(it) <= clock() }.map { sync(it.id, force) }

    /** Syncs one account now. [acceptShrink] applies a file that lost most of its events. */
    suspend fun sync(accountId: Long, force: Boolean = true, acceptShrink: Boolean = false): SyncRun = withContext(IoDispatcher) {
        locksLock.withLock { locks.getOrPut(accountId) { Mutex() } }.withLock {
            val account = store.accounts.value.firstOrNull { it.id == accountId } ?: return@withLock SyncRun(accountId, clock(), false, "No such account")
            val started = clock()
            val run = try {
                val r = when (account.kind) {
                    SourceKind.ICS_URL -> IcsSubscriptions.refresh(store, http, account, zone(), force, acceptShrink, clock)
                    SourceKind.CALDAV -> {
                        val h = davFor(account) ?: throw SyncProblem("Sign in again: the password for this account is missing", SyncProblem.Kind.AUTH)
                        val o = com.wasimaster.wmcalendar.sync.dav.CalDavSync(store, com.wasimaster.wmcalendar.sync.dav.Dav(h), zone()).sync(account)
                        IcsSubscriptions.RefreshOutcome(unchanged = o.pushed + o.added + o.updated + o.removed == 0, added = o.added, updated = o.updated + o.pushed, removed = o.removed)
                    }
                    SourceKind.GOOGLE -> {
                        val rest = restFor(account) ?: throw SyncProblem("Sign in to Google again", SyncProblem.Kind.AUTH)
                        val o = com.wasimaster.wmcalendar.sync.google.GoogleSync(store, com.wasimaster.wmcalendar.sync.google.GoogleApi(rest), zone(), clock).sync(account)
                        IcsSubscriptions.RefreshOutcome(unchanged = o.pushed + o.added + o.updated + o.removed == 0, added = o.added, updated = o.updated + o.pushed, removed = o.removed)
                    }
                    SourceKind.MSGRAPH -> {
                        val rest = restFor(account) ?: throw SyncProblem("Sign in to Microsoft again", SyncProblem.Kind.AUTH)
                        val o = com.wasimaster.wmcalendar.sync.graph.GraphSync(store, com.wasimaster.wmcalendar.sync.graph.GraphApi(rest), zone()).sync(account)
                        IcsSubscriptions.RefreshOutcome(unchanged = o.pushed + o.added + o.updated + o.removed == 0, added = o.added, updated = o.updated + o.pushed, removed = o.removed)
                    }
                    else -> throw SyncProblem("Not a source that syncs", SyncProblem.Kind.SERVER)
                }
                store.accountStore.setExtra(accountId, mapOf(IcsSubscriptions.FAILS to null, RETRY_AFTER to null))
                SyncRun(accountId, started, true, if (r.unchanged) "unchanged" else null, r.added, r.updated, r.removed, (clock() - started).inWholeMilliseconds)
            } catch (e: kotlinx.coroutines.CancellationException) {
                // Stopped, not failed: nothing is logged and the caller learns of it.
                throw e
            } catch (e: SyncProblem) {
                failed(accountId, started, e.message, e.retryAfter)
            } catch (e: Exception) {
                failed(accountId, started, e.message ?: e::class.simpleName, null)
            }
            store.accountStore.setExtra(accountId, mapOf(IcsSubscriptions.LAST_TRY to clock().toEpochMilliseconds().toString()))
            store.accountStore.record(run)
            run
        }
    }

    private fun failed(accountId: Long, started: Instant, message: String?, retryAfter: Duration?): SyncRun {
        val fails = (store.accountStore.extra(accountId)[IcsSubscriptions.FAILS]?.toIntOrNull() ?: 0) + 1
        store.accountStore.setExtra(accountId, mapOf(IcsSubscriptions.FAILS to fails.toString(), RETRY_AFTER to retryAfter?.inWholeSeconds?.toString()))
        return SyncRun(accountId, started, false, message, durationMs = (clock() - started).inWholeMilliseconds)
    }
}
