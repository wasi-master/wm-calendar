package com.wasimaster.wmcalendar

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.UserManager
import androidx.core.content.ContextCompat
import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.engine.AlertLevel
import com.wasimaster.wmcalendar.platform.CalendarDb
import com.wasimaster.wmcalendar.prefs.PrefStore
import com.wasimaster.wmcalendar.reminders.ReminderConfig
import com.wasimaster.wmcalendar.reminders.Reminders
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmcalendar.platform.device.DeviceMirror
import com.wasimaster.wmcalendar.sync.Jobs
import com.wasimaster.wmcalendar.sync.Phone
import com.wasimaster.wmcalendar.sync.Prefill
import com.wasimaster.wmcalendar.sync.OkHttp
import com.wasimaster.wmcalendar.sync.SyncEngine
import com.wasimaster.wmcalendar.Wiring.sync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDateTime

/** The process: one store, one settings store, made on first use. No DI, as in the other WM apps. */
class CalendarApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        // Before the unlock check: a full-screen reminder rings before the first unlock too.
        Reminders.alarmScreen = com.wasimaster.wmcalendar.alarm.AlarmActivity::class.java
        // A reboot's reminders ring before the first unlock (the reminder receivers are direct-boot
        // aware), when the settings and the database in credential storage cannot be opened:
        // getSharedPreferences throws, and the process died before anything could ring.
        // The rest waits for the unlock.
        val um = getSystemService(UserManager::class.java)
        if (um?.isUserUnlocked == false) {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    runCatching { unregisterReceiver(this) }
                    startOnce()
                }
            }
            ContextCompat.registerReceiver(this, receiver, IntentFilter(Intent.ACTION_USER_UNLOCKED), ContextCompat.RECEIVER_NOT_EXPORTED)
            // Unlocked between the check and the registration: the broadcast went by unseen.
            if (um.isUserUnlocked) { runCatching { unregisterReceiver(receiver) }; startOnce() }
            return
        }
        startOnce()
    }

    private val started = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun startOnce() {
        if (started.compareAndSet(false, true)) start()
    }

    @OptIn(FlowPreview::class)
    private fun start() {
        val prefs = Wiring.prefs(this)
        Reminders.config = {
            ReminderConfig(
                defaultLevel = runCatching { AlertLevel.valueOf(prefs[S.alertLevel]) }.getOrDefault(AlertLevel.NOTIFY),
                snoozeMinutes = listOf(prefs[S.snoozeFirst], prefs[S.snoozeSecond]).distinct(),
                detailsWhenLocked = prefs[S.lockDetails],
                alarmClockForAll = prefs[S.alarmClockAll],
                extras = { c, a -> com.wasimaster.wmcalendar.smart.Plans.notes(c, a) },
            )
        }
        // Here, not only once the store is open below: an alarm that started the process plans
        // through Reminders.store, which puts these on the ledger before it reads the plan.
        Reminders.extraAlarms = { list, from, to, zone -> com.wasimaster.wmcalendar.smart.Plans.extra(this@CalendarApp, list, from, to, zone) }
        scope.launch(Dispatchers.IO) {
            val store = Wiring.store(this@CalendarApp)
            store.ledger.extra = Reminders.extraAlarms
            store.ensureStarterCalendar(getString(R.string.starter_account), getString(R.string.starter_calendar), 0xFF1E5BC6.toInt())
            runCatching { Reminders.rearm(this@CalendarApp, "start") }
            Reminders.scheduleAudit(this@CalendarApp)
            // A setup the app was killed in the middle of leaves nothing behind.
            runCatching { store.accountStore.sweepUnfinished() }
            // Backups are optional, so their daily job cannot be the only place the ledger and journal are trimmed.
            runCatching { Jobs.housekeep(this@CalendarApp) }
            Jobs.schedule(this@CalendarApp)
            store.foldDuplicates = prefs[S.foldDuplicates]
            store.senderPolicy = com.wasimaster.wmcalendar.ui.invites.InviteSetup.policy(store, prefs)
            store.tasksInViews = prefs[S.tasksInViews]
            store.doneTasksInViews = prefs[S.doneTasksInViews]
            Phone.start(this@CalendarApp)
            com.wasimaster.wmcalendar.widgets.WidgetClock.start(this@CalendarApp)
            com.wasimaster.wmcalendar.weather.Weather.load(this@CalendarApp)
            com.wasimaster.wmcalendar.weather.Weather.refreshIfStale(this@CalendarApp)
            com.wasimaster.wmcalendar.widgets.WidgetClock.refresh(this@CalendarApp)
            // Every change to events re-plans reminders and goes out to the phone's calendars,
            // once the burst of a drag or an import settles.
            var pushedUpTo = store.lastJournalId()
            // Leaving and waking reminders follow their settings as soon as they change.
            launch {
                androidx.compose.runtime.snapshotFlow {
                    listOf(prefs[S.leaveBy], prefs[S.wake], prefs[S.wakeLead], prefs[S.wakeLatest], prefs[S.wakeDays], prefs[S.travelMode], prefs[S.travelBuffer],
                        prefs[S.homePlace], prefs[S.placeLookup], prefs[S.venueWeather])
                }.drop(1).debounce(800).collect {
                    runCatching { Reminders.rearm(this@CalendarApp, "settings") }
                    com.wasimaster.wmcalendar.smart.Ahead.soon(this@CalendarApp)
                }
            }
            com.wasimaster.wmcalendar.smart.Ahead.soon(this@CalendarApp)
            store.changes.drop(1).debounce(1200).collect {
                runCatching { Reminders.rearm(this@CalendarApp, "change") }
                com.wasimaster.wmcalendar.smart.Ahead.soon(this@CalendarApp)
                runCatching { Phone.run(this@CalendarApp) }
                com.wasimaster.wmcalendar.widgets.WidgetClock.refresh(this@CalendarApp)
                // Edits made here go up to CalDAV at once; a sync's own writes do not start another.
                val fresh = store.journalSince(pushedUpTo)
                if (fresh.isNotEmpty()) pushedUpTo = fresh.last().id
                if (fresh.any { it.actor != "sync" && it.actor != "device" } && store.accounts.value.any { it.kind in setOf(com.wasimaster.wmcalendar.engine.SourceKind.CALDAV, com.wasimaster.wmcalendar.engine.SourceKind.GOOGLE, com.wasimaster.wmcalendar.engine.SourceKind.MSGRAPH) }) {
                    runCatching { sync(this@CalendarApp).syncWritable() }
                }
            }
        }
    }
}

object Wiring {
    @Volatile private var prefs: PrefStore? = null

    /** An event a notification asked to open: the item and its occurrence's wall time. */
    val pendingOpen = MutableStateFlow<Pair<Long, LocalDateTime?>?>(null)

    /** A picture shared to the app, for quick add to have read. */
    val pendingPicture = MutableStateFlow<android.net.Uri?>(null)

    /** A calendar file or backup another app asked to open. */
    val pendingImport = MutableStateFlow<android.net.Uri?>(null)

    /** A webcal address another app asked to subscribe to. */
    val pendingSubscribe = MutableStateFlow<String?>(null)

    /** An event another app asked to add, with what it already knows. */
    val pendingInsert = MutableStateFlow<Prefill?>(null)

    /** A screen a shortcut asked for. */
    val pendingRoute = MutableStateFlow<String?>(null)

    /** A day another app asked to show. */
    val pendingDate = MutableStateFlow<kotlinx.datetime.LocalDate?>(null)

    @Volatile private var engine: SyncEngine? = null
    @Volatile private var mirror: DeviceMirror? = null

    @Volatile private var taskMirror: com.wasimaster.wmcalendar.platform.device.TaskAppMirror? = null

    fun taskApps(context: Context) = taskMirror ?: synchronized(this) {
        taskMirror ?: com.wasimaster.wmcalendar.platform.device.TaskAppMirror(context.applicationContext, store(context)).also { taskMirror = it }
    }

    fun mirror(context: Context): DeviceMirror = mirror ?: synchronized(this) {
        mirror ?: DeviceMirror(context.applicationContext, store(context)).also { mirror = it }
    }

    fun store(context: Context): CalendarStore = CalendarDb.store(context)

    fun sync(context: Context): SyncEngine = engine ?: synchronized(this) {
        engine ?: SyncEngine(
            store(context), OkHttp(),
            davFor = { a -> com.wasimaster.wmcalendar.platform.Secrets.get(context.applicationContext, "dav:${a.id}")?.let { com.wasimaster.wmcalendar.sync.dav.OkDavHttp(a.user, it) } },
            restFor = { a -> com.wasimaster.wmcalendar.sync.SignIn.rest(context.applicationContext, a) },
        ).also { engine = it }
    }

    fun prefs(context: Context): PrefStore = prefs ?: synchronized(this) {
        prefs ?: PrefStore(context.applicationContext, S).also { prefs = it }
    }
}
