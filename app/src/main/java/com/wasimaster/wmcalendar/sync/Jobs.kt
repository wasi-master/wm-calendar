package com.wasimaster.wmcalendar.sync

import android.content.Context
import android.net.Uri
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.wasimaster.wmcalendar.BuildConfig
import com.wasimaster.wmcalendar.Wiring
import com.wasimaster.wmcalendar.settings.S
import java.util.concurrent.TimeUnit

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
        val runs = Wiring.sync(applicationContext).syncAll()
        // New holidays move the events that skip them.
        if (runs.any { it.ok && (it.added + it.updated + it.removed) > 0 }) runCatching { WorkdayRules.applyAll(applicationContext) }
        com.wasimaster.wmcalendar.weather.Weather.refreshIfStale(applicationContext)
        return Result.success()
    }
}

class BackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val folder = Wiring.prefs(applicationContext)[S.backupFolder].ifEmpty { return Result.success() }
        val ok = Backups.toFolder(applicationContext, Uri.parse(folder)).isSuccess
        return if (ok || runAttemptCount >= 2) Result.success() else Result.retry()
    }
}
