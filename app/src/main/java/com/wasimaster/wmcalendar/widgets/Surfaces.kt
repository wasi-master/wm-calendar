package com.wasimaster.wmcalendar.widgets

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.wasimaster.wmcalendar.MainActivity
import com.wasimaster.wmcalendar.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/** Keeps widgets current: at every change, every quarter hour, at midnight and when the clock moves. */
object WidgetClock {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun start(context: Context) {
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            "widgets", ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<WidgetWorker>(15, TimeUnit.MINUTES).build(),
        )
        armMidnight(context)
    }

    fun refresh(context: Context) {
        scope.launch { WidgetKit.updateAll(context.applicationContext) }
    }

    /** One alarm just after midnight, so "today" on every widget turns over with the day. */
    fun armMidnight(context: Context) {
        val at = LocalDate.now().plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().plusSeconds(5).toEpochMilli()
        val pi = PendingIntent.getBroadcast(context, 41, Intent(context, WidgetTicker::class.java).setAction(MIDNIGHT), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        context.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(AlarmManager.RTC, at, pi)
    }

    const val MIDNIGHT = "com.wasimaster.wmcalendar.widgets.MIDNIGHT"
}

class WidgetWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        WidgetKit.updateAll(applicationContext)
        return Result.success()
    }
}

/** Midnight, a new time zone, the clock set by hand, a new language: redraw. */
class WidgetTicker : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                WidgetKit.updateAll(context.applicationContext)
                WidgetClock.armMidnight(context.applicationContext)
            } finally {
                pending.finish()
            }
        }
    }
}

/** Quick Settings: a new event from anywhere. */
class NewEventTile : TileService() {
    override fun onStartListening() {
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            label = getString(R.string.new_event)
            updateTile()
        }
    }

    override fun onClick() {
        val intent = Intent(this, MainActivity::class.java).setAction(Intent.ACTION_INSERT).setType("vnd.android.cursor.dir/event").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        launch(this, intent)
    }
}

/** Quick Settings: the next event and how long until it; a tap opens it. */
class NextEventTile : TileService() {
    override fun onStartListening() {
        val tile = qsTile ?: return
        CoroutineScope(Dispatchers.IO).launch {
            val now = Instant.now()
            val next = runCatching { WidgetKit.upcoming(applicationContext, LocalDate.now(), 7).firstOrNull { !it.allDay && it.end > now } }.getOrNull()
            tile.state = if (next != null) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            tile.label = next?.title?.ifBlank { getString(R.string.no_title) } ?: getString(R.string.tile_next)
            if (Build.VERSION.SDK_INT >= 29) tile.subtitle = next?.let {
                val m = Duration.between(now, it.start).toMinutes()
                when {
                    m <= 0 -> getString(R.string.widget_now)
                    m < 60 -> getString(R.string.widget_in_min, m)
                    m < 1440 -> getString(R.string.widget_in_h, m / 60, m % 60)
                    else -> it.startDay.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.getDefault())
                }
            } ?: getString(R.string.widget_nothing)
            tile.updateTile()
        }
    }

    override fun onClick() {
        launch(this, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

private fun launch(service: TileService, intent: Intent) {
    if (Build.VERSION.SDK_INT >= 34) {
        service.startActivityAndCollapse(PendingIntent.getActivity(service, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
    } else {
        @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
        service.startActivityAndCollapse(intent)
    }
}
