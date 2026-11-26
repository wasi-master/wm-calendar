package com.wasimaster.wmcalendar.shared

import androidx.compose.runtime.snapshotFlow
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.platform.ReentrantLock
import com.wasimaster.wmcalendar.engine.platform.withLock
import com.wasimaster.wmcalendar.shared.reminders.ReminderService
import com.wasimaster.wmcalendar.shared.smart.Ahead
import com.wasimaster.wmcalendar.shared.smart.WorkdayRules
import com.wasimaster.wmcalendar.shared.sync.Online
import com.wasimaster.wmcalendar.shared.sync.SignIn
import com.wasimaster.wmcalendar.shared.ui.invites.InviteSetup
import com.wasimaster.wmcalendar.shared.weather.Weather
import com.wasimaster.wmcalendar.sync.SyncEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/*
 * What keeps going while the app is open, as the phone's CalendarApp and its background jobs
 * do: sync on schedule and after each change, reminders, the database watch, the zone, daily
 * housekeeping and the weather. The desktop's and the web page's entry points call
 * [startServices] once, after [AppGraph.open].
 */

/**
 * The secrets the sync engine reads, held in memory: its connections are made in plain
 * functions, and the host's secret store answers only by suspending. Filled as accounts appear
 * and kept in step by [putSecret]. A name looked up and found missing is held as null.
 */
private object SecretCache {
    val lock = ReentrantLock()
    val values = HashMap<String, String?>()
}

/** The secret kept as [name], from the host's store (the OS keychain, the browser's storage). */
suspend fun AppGraph.secret(name: String): String? {
    SecretCache.lock.withLock { if (SecretCache.values.containsKey(name)) return SecretCache.values[name] }
    val value = runCatching { host.secrets.get(name) }.getOrNull()
    SecretCache.lock.withLock { SecretCache.values[name] = value }
    return value
}

/** Keeps [value] as [name] (null deletes it), in the host's store and in what the sync engine reads. */
suspend fun AppGraph.putSecret(name: String, value: String?) {
    host.secrets.put(name, value)
    SecretCache.lock.withLock { SecretCache.values[name] = value }
}

/** The secret [name] as last read or written, with no wait; null when unknown or missing. */
internal fun AppGraph.cachedSecret(name: String): String? = SecretCache.lock.withLock { SecretCache.values[name] }

/** Reads every account's secret into the cache, so a sync finds its password or token. */
private suspend fun AppGraph.loadSecrets() {
    for (a in store.accounts.value) when (a.kind) {
        SourceKind.CALDAV -> secret(SignIn.davName(a.id))
        SourceKind.GOOGLE, SourceKind.MSGRAPH -> { secret(SignIn.tokenName(a.id)); secret(SignIn.clientName(a.id)) }
        else -> Unit
    }
    for (o in Online.entries) if (SignIn.ownId(this, o).isNotEmpty()) secret(o.secretName)
}

private object Started {
    var done = false
}

private const val PRUNED_AT = "pruned_at"

/**
 * Trims the reminder ledger and the change journal, at most once a day, as the phone's
 * Jobs.housekeep does. The journal keeps every change since the "while you were away" mark.
 */
private fun AppGraph.housekeep() {
    val now = Clock.System.now().toEpochMilliseconds()
    val last = store.meta(PRUNED_AT)?.toLongOrNull() ?: 0L
    if (now - last in 0 until 1.days.inWholeMilliseconds) return
    runCatching { store.ledger.prune() }
    val mark = prefs[S.awaySeen].substringAfter(':', "").toLongOrNull()
    runCatching { store.pruneJournal(keepAfter = mark) }
    store.setMeta(PRUNED_AT, now.toString())
}

private const val WORKDAYS_AT = "workdays_at"

/**
 * Writes the working-day rules ("skip holidays") into their series again, at most once a day
 * unless [force] (a holiday calendar just changed), as the phone's sync job does.
 */
private suspend fun AppGraph.workdays(force: Boolean) {
    val now = Clock.System.now().toEpochMilliseconds()
    val last = store.meta(WORKDAYS_AT)?.toLongOrNull() ?: 0L
    if (!force && now - last in 0 until 1.days.inWholeMilliseconds) return
    WorkdayRules.applyAll(store, prefs, zone.value)
    store.setMeta(WORKDAYS_AT, now.toString())
}

/**
 * Looks up what the next reminders show (places, the weather where events are), then plans
 * the reminders again so they carry it; the phone's Ahead job.
 */
private suspend fun AppGraph.lookAhead() {
    if (!Ahead.wanted(prefs)) return
    Ahead.run(store, prefs, host.keyValue, zone.value)
    ReminderService.rearm(this, "ahead")
}

/** Sources that take edits made here, and send them up at once. */
private val TWO_WAY = setOf(SourceKind.CALDAV, SourceKind.GOOGLE, SourceKind.MSGRAPH)

/**
 * Starts the services. Call once, after [AppGraph.open]; a second call does nothing.
 *
 * Sync runs every minute for whatever is due (each account keeps its own interval and backoff),
 * and 1.2 s after a burst of changes made here for the accounts that take edits.
 */
@OptIn(FlowPreview::class)
fun AppGraph.startServices() {
    if (Started.done) return
    Started.done = true
    val graph = this
    sync = SyncEngine(
        store,
        SignIn.http(graph),
        zone = { graph.zone.value },
        davFor = { a -> graph.cachedSecret(SignIn.davName(a.id))?.let { SignIn.davHttp(graph, a.user, it) } },
        restFor = { a -> SignIn.rest(graph, a) },
    )
    scope.launch {
        store.ensureStarterCalendar("On this computer", "My calendar", 0xFF1E5BC6.toInt())
        // A setup the app was closed in the middle of leaves nothing behind.
        runCatching { store.accountStore.sweepUnfinished() }
        runCatching { housekeep() }
        applyStoreSettings()
        runCatching { loadSecrets() }

        // The store follows its settings as soon as they change.
        launch {
            snapshotFlow { listOf(prefs[S.foldDuplicates], prefs[S.tasksInViews], prefs[S.doneTasksInViews], prefs[S.inviteQuarantine], prefs[S.myAddresses], prefs[S.trustedSenders], prefs[S.blockedSenders]) }
                .drop(1).distinctUntilChanged().collect { applyStoreSettings() }
        }

        ReminderService.start(graph)
        // Reminders follow their settings, leaving and waking ones too, as soon as they change.
        launch {
            snapshotFlow {
                listOf(
                    prefs[S.alertLevel], prefs[S.snoozeFirst], prefs[S.snoozeSecond], prefs[S.leaveBy], prefs[S.wake], prefs[S.wakeLead], prefs[S.wakeLatest],
                    prefs[S.wakeDays], prefs[S.travelMode], prefs[S.travelBuffer], prefs[S.homePlace], prefs[S.placeLookup], prefs[S.venueWeather],
                )
            }.drop(1).debounce(800).collect {
                runCatching { ReminderService.rearm(graph, "settings") }
                runCatching { lookAhead() }
            }
        }
        runCatching { workdays(force = false) }
        // Places and forecasts for the next reminders, on a timer as well as after changes.
        launch {
            while (isActive) {
                runCatching { lookAhead() }
                delay(30.minutes)
            }
        }

        // Another process wrote to the database (the terminal app beside the desktop's): read it again.
        launch {
            host.externalChanges.collect {
                runCatching { store.reloadFromDisk() }
                prefs.reload()
                runCatching { loadSecrets() }
                runCatching { ReminderService.rearm(graph, "change") }
            }
        }

        // New accounts bring their secrets into the cache.
        launch { store.accounts.map { list -> list.map { it.id } }.distinctUntilChanged().drop(1).collect { runCatching { loadSecrets() } } }

        // The machine's zone, followed while the app runs (a laptop that travelled).
        launch {
            while (isActive) {
                delay(1.minutes)
                val now = TimeZone.currentSystemDefault()
                if (now != _zone.value) {
                    _zone.value = now
                    runCatching { ReminderService.rearm(graph, "zone") }
                }
            }
        }

        runCatching { Weather.load(graph) }
        runCatching { Weather.refreshIfStale(graph) }

        // Every minute: what is due to sync, the day's housekeeping, the weather when stale.
        launch {
            delay(3.seconds)
            while (isActive) {
                try {
                    loadSecrets()
                    val runs = sync.syncAll(force = false)
                    val changed = runs.filter { it.ok && it.added + it.updated + it.removed > 0 }
                    if (changed.isNotEmpty()) {
                        // New holidays move the events that skip them.
                        val holidayAccounts = store.collections.value.filter { it.isHolidays }.map { it.accountId }.toSet()
                        if (changed.any { it.accountId in holidayAccounts }) runCatching { workdays(force = true) }
                        ReminderService.rearm(graph, "sync")
                        runCatching { lookAhead() }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Each account's own failures are in its log; this only keeps the loop alive.
                }
                runCatching { housekeep() }
                runCatching { workdays(force = false) }
                runCatching { Weather.refreshIfStale(graph) }
                delay(1.minutes)
            }
        }

        // Every change to events re-plans reminders and, once the burst of a drag or an import
        // settles, goes up to the accounts that take edits. A sync's own writes start no other.
        var pushedUpTo = store.lastJournalId()
        store.changes.drop(1).debounce(1200).collect {
            runCatching { ReminderService.rearm(graph, "change") }
            runCatching { lookAhead() }
            val fresh = runCatching { store.journalSince(pushedUpTo) }.getOrDefault(emptyList())
            if (fresh.isNotEmpty()) pushedUpTo = fresh.last().id
            if (fresh.any { it.actor != "sync" && it.actor != "device" } && store.accounts.value.any { it.kind in TWO_WAY }) {
                runCatching { loadSecrets(); sync.syncWritable() }
            }
        }
    }
}

/** The store's own switches, from the settings, as the phone sets them at start. */
private fun AppGraph.applyStoreSettings() {
    store.foldDuplicates = prefs[S.foldDuplicates]
    store.tasksInViews = prefs[S.tasksInViews]
    store.doneTasksInViews = prefs[S.doneTasksInViews]
    store.senderPolicy = InviteSetup.policy(store, prefs)
}
