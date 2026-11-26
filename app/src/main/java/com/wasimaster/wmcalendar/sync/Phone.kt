package com.wasimaster.wmcalendar.sync

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import android.provider.ContactsContract
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.Wiring
import com.wasimaster.wmcalendar.engine.AlertOwner
import com.wasimaster.wmcalendar.engine.CollectionKeys
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.platform.device.Birthdays
import com.wasimaster.wmcalendar.platform.device.DeviceCalendars
import com.wasimaster.wmcalendar.platform.device.DeviceMirror
import com.wasimaster.wmcalendar.reminders.Reminders
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmsuite.time.atStartOfDay
import com.wasimaster.wmsuite.time.minusYears
import com.wasimaster.wmsuite.time.now
import com.wasimaster.wmsuite.time.plusYears
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

/** An event another app asked to add (ACTION_INSERT), before the editor opens. */
data class Prefill(
    val title: String = "",
    val location: String = "",
    val description: String = "",
    val start: LocalDateTime? = null,
    val end: LocalDateTime? = null,
    val allDay: Boolean = false,
    val rrule: String? = null,
    val emails: List<String> = emptyList(),
    val busy: Boolean = true,
)

/**
 * The phone's own calendars and contacts: mirrored while the app runs (an observer, with a
 * short wait so a sync's burst of writes is one run), and when it does not (a job woken by
 * the provider's changes).
 */
object Phone {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pending: Job? = null
    private var observing = false

    fun start(context: Context) {
        val app = context.applicationContext
        rekeySubscriptions(app)
        observe(app)
        scheduleWatch(app)
        // A permission taken back mid-run throws; uncaught here it would end the process.
        scope.launch { runCatching { run(app) } }
    }

    /** A mirror run and the birthdays, as the settings say. */
    suspend fun run(context: Context) {
        val p = Wiring.prefs(context)
        val store = Wiring.store(context)
        store.foldDuplicates = p[S.foldDuplicates]
        if (p[S.deviceCalendars] && DeviceCalendars.canRead(context)) {
            val mirror = Wiring.mirror(context)
            mirror.defaultOwner = when (p[S.deviceAlerts]) {
                "wm" -> AlertOwner.WM
                "system" -> AlertOwner.SYSTEM
                // Until asked: leave them to the app that already rings them, if any.
                else -> if (DeviceMirror.otherReminderApps(context).isEmpty()) AlertOwner.WM else AlertOwner.SYSTEM
            }
            // A provider that cannot be reached, or a permission taken back, ends this run only:
            // birthdays and task lists still go, and callers without a catch do not crash.
            runCatching { mirror.run() }
        } else if (!p[S.deviceCalendars]) {
            // Turned off: the mirror's calendars leave; the phone's own copies are untouched.
            store.collections.value.filter { it.source == SourceKind.DEVICE }.map { it.accountId }.distinct().forEach { store.accountStore.remove(it) }
        }
        Birthdays.sync(
            context, store, p[S.birthdays],
            Birthdays.Labels(
                calendar = context.getString(R.string.birthdays), birthday = { context.getString(R.string.birthday_of, it) },
                anniversary = { context.getString(R.string.anniversary_of, it) }, born = { context.getString(R.string.born_in, it) },
                account = context.getString(R.string.contacts),
            ),
        )
        // OpenTasks and Tasks.org lists, for the apps connected under Calendars.
        val apps = p[S.taskApps].split(",").mapNotNull { com.wasimaster.wmcalendar.platform.device.TaskApp.of(it.trim()) }.toSet()
        if (apps.isNotEmpty() || store.accounts.value.any { it.kind == SourceKind.TASKS_PROVIDER }) runCatching { Wiring.taskApps(context).run(apps) }
    }

    /** Applies the reminders choice to every phone calendar. */
    suspend fun applyAlertOwner(context: Context, wm: Boolean) {
        val store = Wiring.store(context)
        for (c in store.collections.value.filter { it.source == SourceKind.DEVICE }) {
            val owner = if (wm) AlertOwner.WM else AlertOwner.SYSTEM
            if (c.alertOwner != owner) store.saveCollection(c.copy(alertOwner = owner), actor = "setup")
        }
        Reminders.rearm(context, "owner")
    }

    private fun observe(context: Context) {
        if (observing) return
        observing = true
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                pending?.cancel()
                pending = scope.launch {
                    delay(2000)
                    runCatching { run(context) }
                }
            }
        }
        runCatching { context.contentResolver.registerContentObserver(CalendarContract.CONTENT_URI, true, observer) }
        runCatching { context.contentResolver.registerContentObserver(ContactsContract.Data.CONTENT_URI, true, observer) }
    }

    /**
     * A job the provider wakes when anything in it changes, while the app is not running. At
     * start, one already waiting is kept: REPLACE there cancelled the very DeviceWorker whose run
     * had started the process. The worker itself queues the next one behind it ([after]).
     */
    fun scheduleWatch(context: Context, after: Boolean = false) {
        val c = Constraints.Builder()
            .addContentUriTrigger(CalendarContract.Events.CONTENT_URI, true)
            .addContentUriTrigger(CalendarContract.Calendars.CONTENT_URI, true)
            .setTriggerContentUpdateDelay(java.time.Duration.ofSeconds(5))
            .setTriggerContentMaxDelay(java.time.Duration.ofMinutes(2))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            "device-watch", if (after) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<DeviceWorker>().setConstraints(c).build(),
        )
    }

    /** Subscriptions made before keys knew Google's links get the key they would get now. */
    private fun rekeySubscriptions(context: Context) = scope.launch {
        val store = Wiring.store(context)
        for (c in store.collections.value.filter { it.source == SourceKind.ICS_URL }) {
            val key = c.remoteId?.let { CollectionKeys.ics(IcsSubscriptions.normalise(it)) } ?: continue
            val holidays = IcsSubscriptions.isHolidayCalendar(c.remoteId ?: "", c.name)
            // Uncaught in this scope, a failed write would end the process at every start.
            if (key != c.key || holidays != c.isHolidays) runCatching { store.saveCollection(c.copy(key = key, isHolidays = holidays), actor = "setup") }
        }
    }
}

/** Working-day rules, re-applied over the next two years with today's holidays and weekend. */
object WorkdayRules {
    suspend fun applyAll(context: Context) {
        val store = Wiring.store(context)
        val ids = store.seriesWithWorkdays()
        if (ids.isEmpty()) return
        val zone = TimeZone.currentSystemDefault()
        val until = LocalDate.now().plusYears(2)
        val holidays = store.holidayDays(com.wasimaster.wmcalendar.engine.DayRange(LocalDate.now().minusYears(1), until), zone)
        val weekend = com.wasimaster.wmcalendar.settings.Looks.weekend(Wiring.prefs(context))
        for (id in ids) {
            val rule = store.itemNow(id)?.extra?.get(com.wasimaster.wmcalendar.engine.SkipRule.KEY).let(com.wasimaster.wmcalendar.engine.SkipRule::decode) ?: continue
            runCatching {
                store.applyWorkdays(id, { d -> (rule.holidays && d in holidays) || (rule.weekends && d.dayOfWeek in weekend) }, until.atStartOfDay(), actor = "workdays")
            }
        }
    }

    /** The rule for one series right after it is saved. */
    suspend fun applyOne(context: Context, masterId: Long) {
        val store = Wiring.store(context)
        val zone = TimeZone.currentSystemDefault()
        val until = LocalDate.now().plusYears(2)
        val rule = com.wasimaster.wmcalendar.engine.SkipRule.decode(store.itemNow(masterId)?.extra?.get(com.wasimaster.wmcalendar.engine.SkipRule.KEY))
        val holidays = if (rule?.holidays == true) store.holidayDays(com.wasimaster.wmcalendar.engine.DayRange(LocalDate.now().minusYears(1), until), zone) else emptySet()
        val weekend = com.wasimaster.wmcalendar.settings.Looks.weekend(Wiring.prefs(context))
        store.applyWorkdays(masterId, { d -> rule != null && ((rule.holidays && d in holidays) || (rule.weekends && d.dayOfWeek in weekend)) }, until.atStartOfDay(), actor = "workdays")
    }
}

class DeviceWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        runCatching { Phone.run(applicationContext) }
        runCatching { Reminders.rearm(applicationContext, "device") }
        // A content trigger fires once; set it again for the next change, to wait behind this run
        // (KEEP would see this one still running and set nothing).
        Phone.scheduleWatch(applicationContext, after = true)
        return Result.success()
    }
}
