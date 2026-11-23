package com.wasimaster.wmcalendar

import android.app.Application
import android.content.Context
import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.engine.AlertLevel
import com.wasimaster.wmcalendar.platform.CalendarDb
import com.wasimaster.wmcalendar.prefs.PrefStore
import com.wasimaster.wmcalendar.reminders.ReminderConfig
import com.wasimaster.wmcalendar.reminders.Reminders
import com.wasimaster.wmcalendar.settings.S
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import java.time.LocalDateTime

/** The process: one store, one settings store, made on first use. No DI, as in the other WM apps. */
class CalendarApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @OptIn(FlowPreview::class)
    override fun onCreate() {
        super.onCreate()
        val prefs = Wiring.prefs(this)
        Reminders.config = {
            ReminderConfig(
                defaultLevel = runCatching { AlertLevel.valueOf(prefs[S.alertLevel]) }.getOrDefault(AlertLevel.NOTIFY),
                snoozeMinutes = listOf(prefs[S.snoozeFirst], prefs[S.snoozeSecond]).distinct(),
                detailsWhenLocked = prefs[S.lockDetails],
                alarmClockForAll = prefs[S.alarmClockAll],
            )
        }
        scope.launch(Dispatchers.IO) {
            val store = Wiring.store(this@CalendarApp)
            store.ensureStarterCalendar(getString(R.string.starter_account), getString(R.string.starter_calendar), 0xFF1E5BC6.toInt())
            runCatching { Reminders.rearm(this@CalendarApp, "start") }
            Reminders.scheduleAudit(this@CalendarApp)
            // Every change to events re-plans reminders, once the burst of a drag or an import settles.
            store.changes.drop(1).debounce(1200).collect { runCatching { Reminders.rearm(this@CalendarApp, "change") } }
        }
    }
}

object Wiring {
    @Volatile private var prefs: PrefStore? = null

    /** An event a notification asked to open: the item and its occurrence's wall time. */
    val pendingOpen = MutableStateFlow<Pair<Long, LocalDateTime?>?>(null)

    fun store(context: Context): CalendarStore = CalendarDb.store(context)

    fun prefs(context: Context): PrefStore = prefs ?: synchronized(this) {
        prefs ?: PrefStore(context.applicationContext, S).also { prefs = it }
    }
}
