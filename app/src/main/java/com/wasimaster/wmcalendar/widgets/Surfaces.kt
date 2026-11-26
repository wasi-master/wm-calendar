package com.wasimaster.wmcalendar.widgets

import android.annotation.SuppressLint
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
import com.wasimaster.wmsuite.time.atStartOfDay
import com.wasimaster.wmsuite.time.between
import com.wasimaster.wmsuite.time.now
import com.wasimaster.wmsuite.time.plusDays
import com.wasimaster.wmsuite.time.plusSeconds
import com.wasimaster.wmsuite.time.toEpochMilli
import com.wasimaster.wmsuite.time.toMinutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toJavaDayOfWeek
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Clock
import kotlin.time.Instant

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
        val at = LocalDate.now().plusDays(1).atStartOfDay(TimeZone.currentSystemDefault()).toInstant().plusSeconds(5).toEpochMilli()
        val pi = PendingIntent.getBroadcast(context, 41, Intent(context, WidgetTicker::class.java).setAction(MIDNIGHT), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        context.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(AlarmManager.RTC, at, pi)
    }

    const val MIDNIGHT = "com.wasimaster.wmcalendar.widgets.MIDNIGHT"
    const val NEXT = "com.wasimaster.wmcalendar.widgets.NEXT"

    /**
     * When what the next-event widget says changes next: "Now" at the event's start, the event
     * after it at its end. Nothing else redrew it there, so "In 12 min" stayed up to a quarter
     * hour after the start. Null with nothing to show.
     */
    internal fun boundary(start: Instant?, end: Instant?, now: Instant): Instant? = when {
        start == null || end == null -> null
        start > now -> start
        end > now -> end
        else -> null
    }

    /**
     * One alarm at [at] to redraw the widgets, replacing the one before. Not a wake-up: with the
     * screen off nobody sees the widget, and it goes off as the screen comes on. Exact when
     * allowed; otherwise a short window, which needs no permission.
     */
    @SuppressLint("MissingPermission")
    fun armNext(context: Context, at: Instant?) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getBroadcast(context, 42, Intent(context, WidgetTicker::class.java).setAction(NEXT), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (at == null) { am.cancel(pi); return }
        // A second past the moment, so the redraw reads the new state, not the last instant of the old.
        val t = at.toEpochMilli() + 1000
        runCatching {
            if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) am.setExact(AlarmManager.RTC, t, pi)
            else am.setWindow(AlarmManager.RTC, t, 60_000, pi)
        }
    }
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
    private var ticking: Job? = null

    /**
     * Drawn when the panel opens, and again at every minute while it stays open: "In 12 min"
     * drawn once would still say so a quarter hour later, past the event's start.
     */
    override fun onStartListening() {
        ticking?.cancel()
        ticking = CoroutineScope(Dispatchers.IO).launch {
            while (isActive) {
                val tile = qsTile ?: return@launch
                draw(tile)
                delay(60_000 - System.currentTimeMillis() % 60_000 + 500)
            }
        }
    }

    override fun onStopListening() {
        ticking?.cancel()
        ticking = null
    }

    private fun draw(tile: Tile) {
        val now = Clock.System.now()
        val next = runCatching { WidgetKit.upcoming(applicationContext, LocalDate.now(), 7).firstOrNull { !it.allDay && it.end > now } }.getOrNull()
        tile.state = if (next != null) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = next?.title?.ifBlank { getString(R.string.no_title) } ?: getString(R.string.tile_next)
        if (Build.VERSION.SDK_INT >= 29) tile.subtitle = next?.let {
            val m = Duration.between(now, it.start).toMinutes()
            when {
                m <= 0 -> getString(R.string.widget_now)
                m < 60 -> getString(R.string.widget_in_min, m)
                m < 1440 -> getString(R.string.widget_in_h, m / 60, m % 60)
                else -> it.startDay.dayOfWeek.toJavaDayOfWeek().getDisplayName(java.time.format.TextStyle.SHORT, locale(this@NextEventTile))
            }
        } ?: getString(R.string.widget_nothing)
        runCatching { tile.updateTile() }
    }

    override fun onClick() {
        launch(this, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

private fun launch(service: TileService, intent: Intent) {
    // On the lock screen the app would open behind the keyguard, unseen: unlock first.
    if (service.isLocked) {
        service.unlockAndRun { open(service, intent) }
        return
    }
    open(service, intent)
}

private fun open(service: TileService, intent: Intent) {
    if (Build.VERSION.SDK_INT >= 34) {
        service.startActivityAndCollapse(PendingIntent.getActivity(service, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
    } else {
        @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
        service.startActivityAndCollapse(intent)
    }
}
