package com.wasimaster.wmcalendar.sync

import android.content.Context
import android.net.Uri
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.wasimaster.wmcalendar.BuildConfig
import com.wasimaster.wmcalendar.Wiring
import com.wasimaster.wmcalendar.settings.S
import java.util.concurrent.TimeUnit
import kotlin.time.toJavaInstant

/** Background work: subscriptions refreshed when due, and the automatic backup. */
object Jobs {
    fun schedule(context: Context) {
        val wm = WorkManager.getInstance(context)
        val p = Wiring.prefs(context)
        if (!BuildConfig.OFFLINE) {
            val net = if (p[S.syncWifiOnly]) NetworkType.UNMETERED else NetworkType.CONNECTED
            // Every 30 minutes the engine looks; each account syncs only when its own interval is up.
            wm.enqueueUniquePeriodicWork(
                "sync", ExistingPeriodicWorkPolicy.UPDATE,
                PeriodicWorkRequestBuilder<SyncWorker>(30, TimeUnit.MINUTES).setConstraints(Constraints.Builder().setRequiredNetworkType(net).build()).build(),
            )
        }
        scheduleBackup(context, wm, p)
    }

    /**
     * A server that answered a failed run with Retry-After (1 s to 1 h, as the engine keeps it)
     * is asked again then, once, not at the periodic look up to 30 minutes later. One retry per
     * account: a newer answer replaces the waiting one. The retry runs [SyncWorker], which syncs
     * whatever is due by then, and sets another only if the server asks again.
     */
    fun retryLater(context: Context, engine: SyncEngine, runs: List<com.wasimaster.wmcalendar.data.SyncRun>) {
        if (BuildConfig.OFFLINE) return
        val wm = WorkManager.getInstance(context)
        val net = if (Wiring.prefs(context)[S.syncWifiOnly]) NetworkType.UNMETERED else NetworkType.CONNECTED
        val now = java.time.Instant.now()
        for (run in runs.filter { !it.ok }) {
            val a = engine.accounts().firstOrNull { it.id == run.accountId } ?: continue
            if (engine.retryAfter(a) == null) continue
            val wait = java.time.Duration.between(now, engine.nextDue(a).toJavaInstant()).coerceIn(java.time.Duration.ofSeconds(1), java.time.Duration.ofHours(1))
            wm.enqueueUniqueWork(
                "sync-retry:${a.id}", ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<SyncWorker>().setInitialDelay(wait).setConstraints(Constraints.Builder().setRequiredNetworkType(net).build()).build(),
            )
        }
    }

    /**
     * Trims the reminder ledger and the change journal, at most once a day. The journal keeps
     * every change since the "while you were away" mark, so that view still has what it shows.
     * Pruning never fails what calls it.
     */
    fun housekeep(context: Context) {
        val meta = context.getSharedPreferences("jobs", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (now - meta.getLong("pruned_at", 0) in 0 until java.util.concurrent.TimeUnit.DAYS.toMillis(1)) return
        val store = Wiring.store(context)
        runCatching { store.ledger.prune() }
        val mark = runCatching { Wiring.prefs(context)[S.awaySeen].substringAfter(':', "").toLongOrNull() }.getOrNull()
        runCatching { store.pruneJournal(keepAfter = mark) }
        meta.edit().putLong("pruned_at", now).apply()
    }

    private fun scheduleBackup(context: Context, wm: WorkManager, p: com.wasimaster.wmcalendar.prefs.PrefStore) {
        val every = when (p[S.backupAuto]) {
            "daily" -> 1L
            "weekly" -> 7L
            else -> 0L
        }
        if (every == 0L || p[S.backupFolder].isEmpty()) wm.cancelUniqueWork("backup")
        else wm.enqueueUniquePeriodicWork(
            "backup", ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<BackupWorker>(every, TimeUnit.DAYS).setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build()).build(),
        )
    }
}

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val engine = Wiring.sync(applicationContext)
        val runs = engine.syncAll()
        // New holidays move the events that skip them.
        if (runs.any { it.ok && (it.added + it.updated + it.removed) > 0 }) runCatching { WorkdayRules.applyAll(applicationContext) }
        com.wasimaster.wmcalendar.weather.Weather.refreshIfStale(applicationContext)
        // Last: REPLACE below may stop this very worker when it is the retry being re-set.
        runCatching { Jobs.retryLater(applicationContext, engine, runs) }
        return Result.success()
    }
}

class BackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        runCatching { Jobs.housekeep(applicationContext) }
        val folder = Wiring.prefs(applicationContext)[S.backupFolder].ifEmpty { return Result.success() }
        val ok = Backups.toFolder(applicationContext, Uri.parse(folder)).isSuccess
        return if (ok || runAttemptCount >= 2) Result.success() else Result.retry()
    }
}
