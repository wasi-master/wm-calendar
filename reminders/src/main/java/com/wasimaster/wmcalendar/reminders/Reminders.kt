package com.wasimaster.wmcalendar.reminders

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.UserManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.wasimaster.wmcalendar.data.ReminderLedger
import com.wasimaster.wmcalendar.engine.AlertLevel
import com.wasimaster.wmcalendar.engine.DueAlarm
import com.wasimaster.wmcalendar.engine.ReminderPlanner
import com.wasimaster.wmcalendar.engine.ReminderRecord
import com.wasimaster.wmcalendar.platform.CalendarDb
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.TimeZone
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.time.toJavaInstant

/** What the app's settings say about reminders, handed in at start-up so this module needs no settings of its own. */
data class ReminderConfig(
    val defaultLevel: AlertLevel = AlertLevel.NOTIFY,
    val snoozeMinutes: List<Int> = listOf(5, 10, 30),
    /** Titles in the before-unlock copy and on the lock screen. */
    val detailsWhenLocked: Boolean = false,
    /** Every reminder through setAlarmClock, the most exact and most visible way. */
    val alarmClockForAll: Boolean = false,
    /** What the app adds to one reminder: lines under the time, and buttons such as Join. */
    val extras: (Context, DueAlarm) -> NoteExtras = { _, _ -> NoteExtras() },
)

/** Lines and buttons the app adds to a reminder. Buttons come before Snooze; a notification shows three. */
data class NoteExtras(val lines: List<String> = emptyList(), val actions: List<Pair<String, PendingIntent>> = emptyList())

/**
 * The reminder engine's Android half. Plans from the store, records each reminder in the ledger,
 * sets the next few with AlarmManager, and keeps a copy of them in device-protected storage so
 * a phone that rebooted overnight still rings before it is unlocked.
 */
object Reminders {
    @Volatile var config: () -> ReminderConfig = { ReminderConfig() }

    /**
     * The reminders the app adds (leaving, waking), handed in at start-up without opening the
     * store, and put on the ledger wherever this module opens it. Set only from the app's own
     * start-up coroutine, an alarm that started the process could be planned without them: a
     * wake-up rang as a plain notification, and the re-arm after it dropped and cancelled the rest.
     */
    @Volatile var extraAlarms: ((List<com.wasimaster.wmcalendar.engine.Instance>, Instant, Instant, TimeZone) -> List<DueAlarm>)? = null

    /**
     * The screen a full-screen reminder opens over the lock screen; null opens the app. Set at
     * the process's start, before the first unlock too, as the reminder module cannot name it.
     */
    @Volatile var alarmScreen: Class<out android.app.Activity>? = null

    /** The store, with [extraAlarms] on its ledger. */
    internal fun store(context: Context): com.wasimaster.wmcalendar.data.CalendarStore =
        CalendarDb.store(context).also { s -> extraAlarms?.let { if (s.ledger.extra == null) s.ledger.extra = it } }

    const val ACTION_FIRE = "com.wasimaster.wmcalendar.reminders.FIRE"
    const val ACTION_SNOOZE = "com.wasimaster.wmcalendar.reminders.SNOOZE"
    const val ACTION_DISMISS = "com.wasimaster.wmcalendar.reminders.DISMISS"
    const val ACTION_WAKE = "com.wasimaster.wmcalendar.reminders.WAKE"
    const val ACTION_TEST = "com.wasimaster.wmcalendar.reminders.TEST"
    /** Sent within the app when a reminder is snoozed or dismissed, so its alarm screen closes. */
    const val ACTION_ANSWERED = "com.wasimaster.wmcalendar.reminders.ANSWERED"
    const val EXTRA_KEY = "key"
    const val EXTRA_MINUTES = "minutes"
    const val EXTRA_TITLE = "title"
    const val EXTRA_AT = "at"
    const val EXTRA_OPEN_ITEM = "open_item"
    const val EXTRA_OPEN_OCC = "open_occurrence"
    /** The reminder's AlertLevel name, carried where the plan cannot be read (before unlock). */
    const val EXTRA_LEVEL = "level"
    // What the alarm screen shows, and nothing more.
    const val EXTRA_START = "start"
    const val EXTRA_END = "end"
    const val EXTRA_ALL_DAY = "all_day"
    const val EXTRA_PLACE = "place"
    const val EXTRA_SNOOZES = "snoozes"
    /** Whether the title and place may show over the lock screen. */
    const val EXTRA_DETAILS = "details"

    const val CH_REMINDERS = "reminders"
    const val CH_ALARMS = "alarms"
    const val CH_QUIET = "quiet"
    const val CH_LATE = "late"

    private const val MIRROR = "reminder_mirror"
    private const val MIRROR_SIZE = 64
    private const val LOCKED_RINGS = "locked_rings"
    private const val LOCKED_SNOOZES = "locked_snoozes"

    private fun meta(context: Context): SharedPreferences = context.getSharedPreferences("reminder_meta", Context.MODE_PRIVATE)

    /** Plans, records and arms. Safe to call from anywhere, any number of times. */
    @Synchronized
    fun rearm(context: Context, reason: String) {
        val app = context.applicationContext
        if (!unlocked(app)) {
            armFromMirror(app)
            return
        }
        ensureChannels(app)
        val store = store(app)
        val ledger = store.ledger
        val now = Clock.System.now()
        val zone = TimeZone.currentSystemDefault()
        val cfg = config()
        val plan = ledger.plan(now.minus(Duration.ofMinutes(2)), now.plus(Duration.ofDays(ReminderPlanner.HORIZON_DAYS)), zone, cfg.defaultLevel)
        ledger.sync(plan, now.minus(Duration.ofMinutes(2)))
        // What rang before unlock is in the ledger's past now, not missed.
        // Forgotten only once the ledger has them: a store that failed half way keeps them for the next try.
        val rings = lockedRings(dpPrefs(app))
        val snoozes = lockedSnoozeMap(dpPrefs(app))
        // A snooze that already rang after the unlock (its alarm came before this re-arm) is not set
        // again: taken in now, it would be armed for its past moment and ring a second time.
        val due = snoozes.filter { (k, t) -> ledger.record(k)?.let { it.state == com.wasimaster.wmcalendar.engine.ReminderState.FIRED && (it.firedAt?.toEpochMilli() ?: 0) >= t - 5_000 } != true }
        rings.forEach { ledger.claim(it) }
        // A snooze tapped before unlock was set from the copy; the ledger learns of it now.
        due.forEach { (k, t) -> ledger.snooze(k, Instant.ofEpochMilli(t)) }
        forgetLocked(app, rings, snoozes)
        // Anything whose moment passed while nothing could ring it is shown now, marked late.
        for (m in ledger.sweepMissed()) Notifier.late(app, m)
        val next = ledger.upcoming(ReminderPlanner.ARM_AT_ONCE)
        val byKey = plan.associateBy { it.key }
        val am = app.getSystemService(AlarmManager::class.java)
        for (r in next) {
            val at = (r.snoozeUntil ?: r.fireAt).toEpochMilli()
            // A snooze outlives its first time in the plan: the ledger keeps the level it was planned at.
            val level = byKey[r.key]?.level ?: ledger.level(r.key) ?: cfg.defaultLevel
            setAlarm(app, am, at, fireIntent(app, r.key, requestCode(r.key), level = level), level == AlertLevel.ALARM || level == AlertLevel.FULLSCREEN || cfg.alarmClockForAll)
        }
        ledger.markArmed(next.map { it.key })
        cancelDropped(app, am, ledger, next.map { it.key }.toSet())
        // Wake again when the armed batch runs out, or in six hours, to plan the next ones.
        val wake = (next.lastOrNull()?.let { (it.snoozeUntil ?: it.fireAt).plusSeconds(1) } ?: now.plus(Duration.ofHours(6))).coerceAtMost(now.plus(Duration.ofHours(6)))
        setAlarm(app, am, wake.toEpochMilli(), PendingIntent.getBroadcast(app, 1, Intent(app, ReminderReceiver::class.java).setAction(ACTION_WAKE), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT), alarmClock = false, inexact = true)
        writeMirror(app, ledger.upcoming(MIRROR_SIZE), byKey, cfg, ledger)
        ledger.prune()
        meta(app).edit().putLong("last_rearm", now.toEpochMilli()).putString("last_reason", reason).apply()
    }

    /**
     * Cancels the alarms of reminders armed earlier that left the plan since (the event deleted
     * or moved, the alarm removed). Left set, they went off only to find nothing to ring, and a
     * feed that renews its events' ids each refresh piled them up towards Android's 500-alarm cap.
     * Ones still waiting (pushed out of the armed batch by earlier ones) stay set.
     */
    private fun cancelDropped(context: Context, am: AlarmManager, ledger: com.wasimaster.wmcalendar.data.ReminderLedger, armed: Set<String>) {
        val m = meta(context)
        val waiting = setOf(com.wasimaster.wmcalendar.engine.ReminderState.PENDING, com.wasimaster.wmcalendar.engine.ReminderState.ARMED, com.wasimaster.wmcalendar.engine.ReminderState.SNOOZED)
        val keep = HashSet(armed)
        for (k in m.getStringSet(ARMED_KEYS, emptySet()).orEmpty()) {
            if (k in armed) continue
            val r = ledger.record(k)
            if (r != null && r.state in waiting) keep += k
            else if (r == null) am.cancel(fireIntent(context, k, requestCode(k)))
        }
        m.edit().putStringSet(ARMED_KEYS, keep).apply()
    }

    private const val ARMED_KEYS = "armed_keys"

    fun lastRearm(context: Context): Pair<Instant?, String?> = meta(context).let { m ->
        m.getLong("last_rearm", 0).takeIf { it > 0 }?.let { Instant.ofEpochMilli(it) } to m.getString("last_reason", null)
    }

    fun mirrorSize(context: Context): Int = runCatching { JSONArray(dpPrefs(context).getString(MIRROR, "[]")).length() }.getOrDefault(0)

    internal fun unlocked(context: Context) = context.getSystemService(UserManager::class.java)?.isUserUnlocked != false

    fun requestCode(key: String) = key.hashCode() and 0x7fffffff

    fun fireIntent(context: Context, key: String, code: Int, title: String? = null, at: Long = 0, level: AlertLevel? = null): PendingIntent =
        PendingIntent.getBroadcast(
            context, code,
            Intent(context, ReminderReceiver::class.java).setAction(ACTION_FIRE).setData(keyUri(key)).putExtra(EXTRA_KEY, key).putExtra(EXTRA_TITLE, title).putExtra(EXTRA_AT, at)
                .putExtra(EXTRA_LEVEL, level?.name),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    /**
     * Snoozes ([ACTION_SNOOZE], with [minutes]) or dismisses ([ACTION_DISMISS]) [key] through the
     * receiver its notification's buttons use, before unlock as after. [title] and [level] are
     * what the alarm carried, kept on a snooze set before unlock.
     */
    fun answer(context: Context, key: String, action: String, minutes: Int = 0, title: String? = null, level: AlertLevel? = null) {
        require(action == ACTION_SNOOZE || action == ACTION_DISMISS)
        context.sendBroadcast(answerIntent(context, action, key, minutes, title, level))
    }

    internal fun answerIntent(context: Context, action: String, key: String, minutes: Int, title: String?, level: AlertLevel?): Intent =
        Intent(context, ReminderReceiver::class.java).setAction(action).setData(keyUri(key)).putExtra(EXTRA_KEY, key).putExtra(EXTRA_MINUTES, minutes)
            .putExtra(EXTRA_TITLE, title).putExtra(EXTRA_LEVEL, level?.name)

    internal fun level(name: String?): AlertLevel? = name?.let { runCatching { AlertLevel.valueOf(it) }.getOrNull() }

    /**
     * The key as the intent's data. PendingIntents differ only by request code and the intent's
     * action, data and component, never by extras: two keys whose hashes met (or a snooze code
     * one key's hash + 1 meeting another's) were one PendingIntent, and the second alarm or button
     * replaced the first one's key.
     */
    internal fun keyUri(key: String): android.net.Uri = android.net.Uri.fromParts("wmreminder", key, null)

    /**
     * Sets one alarm the most exact way allowed. An alarm clock is exempt from Doze and shows the
     * alarm icon; an exact while-idle alarm is next; with neither allowed, an inexact one, which
     * Reminder Health reports.
     */
    // Exact kinds only when canScheduleExactAlarms() allows them, and a SecurityException falls back
    // to inexact: lint does not follow the check through exactAllowed.
    @SuppressLint("MissingPermission")
    fun setAlarm(context: Context, am: AlarmManager, at: Long, pi: PendingIntent, alarmClock: Boolean, inexact: Boolean = false) {
        val exactAllowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
        try {
            when {
                inexact -> am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
                alarmClock && exactAllowed -> am.setAlarmClock(AlarmManager.AlarmClockInfo(at, openApp(context)), pi)
                exactAllowed -> am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
                else -> am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            }
        } catch (_: SecurityException) {
            // The exact-alarm permission taken back between the check and the call.
            runCatching { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi) }
        } catch (_: IllegalStateException) {
            // Android allows 500 alarms an app at once: past that it throws, and an uncaught throw
            // here left every later reminder of this round unset. Stale ones are cancelled in rearm.
        }
    }

    fun openApp(context: Context, itemId: Long = 0, occurrence: String? = null): PendingIntent {
        // Before unlock the launcher activity is not visible to the package manager; the plain launcher intent still finds it once tapped.
        val launch = (context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(context.packageName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (itemId != 0L) launch.putExtra(EXTRA_OPEN_ITEM, itemId).putExtra(EXTRA_OPEN_OCC, occurrence)
        // Extras do not tell PendingIntents apart, so the code must: itemId * 31 + hash collided for
        // dates ten days apart (their strings' hashes differ by 31), opening the wrong event.
        return PendingIntent.getActivity(context, "$itemId|$occurrence".hashCode(), launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /**
     * The intent of [screen] showing one reminder: its key, title, times and place, the snooze
     * choices, and the event to open after unlock. [title] null shows the generic one.
     */
    fun alarmScreenIntent(context: Context, screen: Class<out android.app.Activity>, a: DueAlarm?, key: String, title: String?, level: AlertLevel, snoozes: List<Int>, details: Boolean): Intent =
        Intent(context, screen).setData(keyUri(key))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(EXTRA_KEY, key).putExtra(EXTRA_TITLE, title).putExtra(EXTRA_LEVEL, level.name)
            .putExtra(EXTRA_SNOOZES, snoozes.toIntArray()).putExtra(EXTRA_DETAILS, details)
            .apply {
                if (a != null) {
                    putExtra(EXTRA_START, a.start.toEpochMilli()).putExtra(EXTRA_END, a.end.toEpochMilli()).putExtra(EXTRA_ALL_DAY, a.allDay)
                    if (a.location.isNotBlank()) putExtra(EXTRA_PLACE, a.location)
                    if (a.itemId != 0L) putExtra(EXTRA_OPEN_ITEM, a.itemId).putExtra(EXTRA_OPEN_OCC, a.occurrence.toString())
                }
            }

    // ---- the before-unlock copy ----

    /** Notes that [key] rang before unlock, when the ledger could not be written. */
    @Synchronized
    fun noteLockedRing(context: Context, key: String) {
        val prefs = dpPrefs(context)
        val set = prefs.getStringSet(LOCKED_RINGS, emptySet())!!.toMutableSet().apply { add(key) }
        val snoozes = lockedSnoozes(prefs).apply { remove(key) }
        prefs.edit().putStringSet(LOCKED_RINGS, set).putString(LOCKED_SNOOZES, snoozes.toString()).commit()
    }

    /**
     * Snoozes [key] before unlock, when the ledger cannot be written: the alarm is set from here,
     * and the ledger is told after unlock, so the reminder is not taken as rung and lost.
     */
    @Synchronized
    fun snoozeLocked(context: Context, key: String, title: String?, at: Long, level: AlertLevel? = null) {
        val prefs = dpPrefs(context)
        val snoozes = lockedSnoozes(prefs).put(key, at)
        prefs.edit().putString(LOCKED_SNOOZES, snoozes.toString()).commit()
        setAlarm(context, context.getSystemService(AlarmManager::class.java), at, fireIntent(context, key, requestCode(key), title, at, level), alarmClock = level == AlertLevel.ALARM || level == AlertLevel.FULLSCREEN)
    }

    private fun lockedSnoozes(prefs: SharedPreferences): JSONObject =
        runCatching { JSONObject(prefs.getString(LOCKED_SNOOZES, null) ?: "{}") }.getOrDefault(JSONObject())

    private fun lockedSnoozeMap(prefs: SharedPreferences): Map<String, Long> =
        lockedSnoozes(prefs).let { o -> o.keys().asSequence().associateWith { o.optLong(it) } }

    private fun lockedRings(prefs: SharedPreferences): Set<String> = prefs.getStringSet(LOCKED_RINGS, emptySet()).orEmpty().toSet()

    /** Forgets what the ledger has now learnt, keeping anything noted meanwhile (another ring, a newer snooze). */
    @Synchronized
    private fun forgetLocked(context: Context, rings: Set<String>, snoozes: Map<String, Long>) {
        if (rings.isEmpty() && snoozes.isEmpty()) return
        val prefs = dpPrefs(context)
        val leftRings = lockedRings(prefs) - rings
        val left = lockedSnoozes(prefs)
        for ((k, t) in snoozes) if (left.optLong(k, -1) == t) left.remove(k)
        prefs.edit().putStringSet(LOCKED_RINGS, leftRings).putString(LOCKED_SNOOZES, left.toString()).commit()
    }

    private fun dpPrefs(context: Context): SharedPreferences {
        val dp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) context.createDeviceProtectedStorageContext() else context
        return dp.getSharedPreferences("reminder_mirror", Context.MODE_PRIVATE)
    }

    private fun writeMirror(context: Context, list: List<ReminderRecord>, plan: Map<String, DueAlarm>, cfg: ReminderConfig, ledger: ReminderLedger) {
        val arr = JSONArray()
        for (r in list) arr.put(JSONObject().apply {
            put("k", r.key)
            put("t", (r.snoozeUntil ?: r.fireAt).toEpochMilli())
            if (cfg.detailsWhenLocked) put("title", r.title)
            val level = plan[r.key]?.level ?: ledger.level(r.key)
            put("alarm", level?.let { it == AlertLevel.ALARM || it == AlertLevel.FULLSCREEN } ?: false)
            // Before unlock the settings cannot be read: without its level a wake-up alarm rang as a plain notification.
            put("level", (level ?: cfg.defaultLevel).name)
        })
        dpPrefs(context).edit().putString(MIRROR, arr.toString()).apply()
    }

    /** One alarm the before-unlock copy sets. */
    data class LockedArm(val key: String, val at: Long, val title: String?, val alarmClock: Boolean, val level: AlertLevel?)

    /**
     * What to set before unlock: the copy's reminders still to come, less those that rang since
     * the reboot (a clock change re-arming here would ring them again), and snoozes tapped since
     * at their snoozed time; one whose time passed while the phone restarted rings at once.
     */
    fun lockedPlan(mirror: JSONArray, rings: Set<String>, snoozes: Map<String, Long>, now: Long): List<LockedArm> {
        val out = ArrayList<LockedArm>()
        for (i in 0 until mirror.length()) {
            val o = mirror.optJSONObject(i) ?: continue
            val key = o.optString("k").takeIf { it.isNotEmpty() } ?: continue
            val snoozed = snoozes[key]
            val at = snoozed?.coerceAtLeast(now) ?: o.optLong("t", 0)
            if (snoozed == null && (key in rings || at < now - 60_000)) continue
            out += LockedArm(key, at, o.optString("title").takeIf { it.isNotEmpty() }, o.optBoolean("alarm"), level(o.optString("level")))
        }
        return out
    }

    /** Before unlock the store cannot be read; the copy can, and it is enough to ring on time. */
    private fun armFromMirror(context: Context) {
        val am = context.getSystemService(AlarmManager::class.java)
        val prefs = dpPrefs(context)
        val arr = runCatching { JSONArray(prefs.getString(MIRROR, "[]")) }.getOrNull() ?: return
        for (a in lockedPlan(arr, lockedRings(prefs), lockedSnoozeMap(prefs), System.currentTimeMillis())) {
            setAlarm(context, am, a.at, fireIntent(context, a.key, requestCode(a.key), a.title, a.at, a.level), a.alarmClock)
        }
    }

    // ---- channels ----

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java)
        // Always (re)created: creating an existing channel only renames it, which is what a
        // language change (LOCALE_CHANGED re-arms) needs; the person's own choices stay.
        nm.createNotificationChannel(NotificationChannel(CH_REMINDERS, context.getString(R.string.ch_reminders), NotificationManager.IMPORTANCE_HIGH).apply {
            description = context.getString(R.string.ch_reminders_desc)
            enableVibration(true)
        })
        nm.createNotificationChannel(NotificationChannel(CH_ALARMS, context.getString(R.string.ch_alarms), NotificationManager.IMPORTANCE_HIGH).apply {
            description = context.getString(R.string.ch_alarms_desc)
            setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM), AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            enableVibration(true)
            setBypassDnd(true)
        })
        nm.createNotificationChannel(NotificationChannel(CH_QUIET, context.getString(R.string.ch_quiet), NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_LATE, context.getString(R.string.ch_late), NotificationManager.IMPORTANCE_DEFAULT))
    }

    /** Runs [rearm] hourly as a safety net, so a reminder nothing re-armed is still caught. */
    fun scheduleAudit(context: Context) {
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            "reminder-audit", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<AuditWorker>(1, TimeUnit.HOURS).build(),
        )
    }

    /** A real reminder through the whole path, ringing in [seconds], to prove the phone lets it through. */
    fun test(context: Context, seconds: Long = 60) {
        val app = context.applicationContext
        ensureChannels(app)
        val at = System.currentTimeMillis() + seconds * 1000
        meta(app).edit().putLong("test_due", at).remove("test_latency").apply()
        val pi = PendingIntent.getBroadcast(app, 2, Intent(app, ReminderReceiver::class.java).setAction(ACTION_TEST).putExtra(EXTRA_AT, at), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        setAlarm(app, app.getSystemService(AlarmManager::class.java), at, pi, alarmClock = false)
    }

    internal fun recordTest(context: Context, due: Long) {
        meta(context).edit().putLong("test_latency", System.currentTimeMillis() - due).putLong("test_at", System.currentTimeMillis()).remove("test_due").apply()
    }

    /** The last test's lateness in ms, and when it ran; null while one is pending or none ran. */
    fun testResult(context: Context): Pair<Long, Instant>? = meta(context).let { m ->
        if (m.contains("test_latency")) m.getLong("test_latency", 0) to Instant.ofEpochMilli(m.getLong("test_at", 0)) else null
    }

    fun testPending(context: Context) = meta(context).contains("test_due")
}

class AuditWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        Reminders.rearm(applicationContext, "audit")
        return Result.success()
    }
}

/** Posts reminders. */
internal object Notifier {
    private val timeFmt = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)

    /** [levelHint]: the level the alarm carried, for when there is no plan to read it from (before unlock). */
    fun show(context: Context, a: DueAlarm?, key: String, fallbackTitle: String?, late: Boolean = false, levelHint: AlertLevel? = null) {
        val cfg = Reminders.config()
        val level = a?.level ?: levelHint ?: cfg.defaultLevel
        // Before unlock the settings cannot be read, but the copy holds a title only when they allow it on the lock screen.
        val details = cfg.detailsWhenLocked || (fallbackTitle != null && !Reminders.unlocked(context))
        if (level == AlertLevel.SILENT) return
        val channel = when {
            late -> Reminders.CH_LATE
            level == AlertLevel.ALARM || level == AlertLevel.FULLSCREEN -> Reminders.CH_ALARMS
            else -> Reminders.CH_REMINDERS
        }
        val title = a?.title?.ifBlank { null } ?: fallbackTitle ?: context.getString(R.string.reminder_generic)
        val zone = ZoneId.systemDefault()
        val text = a?.let {
            if (it.allDay) context.getString(R.string.all_day_label)
            else it.start.toJavaInstant().atZone(zone).toLocalTime().format(timeFmt) + " – " + it.end.toJavaInstant().atZone(zone).toLocalTime().format(timeFmt) + if (it.location.isNotBlank()) " · " + it.location else ""
        }
        val id = Reminders.requestCode(key)
        val b = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_reminder)
            .setContentTitle(title)
            .setContentText(if (late) context.getString(R.string.reminder_late, text ?: "") else text)
            .setCategory(if (channel == Reminders.CH_ALARMS) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_EVENT)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(if (details) NotificationCompat.VISIBILITY_PUBLIC else NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(NotificationCompat.Builder(context, channel).setSmallIcon(R.drawable.ic_reminder).setContentTitle(context.getString(R.string.reminder_generic)).build())
            .setAutoCancel(true)
            .setWhen(a?.start?.toEpochMilli() ?: System.currentTimeMillis())
            .setShowWhen(true)
            .setContentIntent(Reminders.openApp(context, a?.itemId ?: 0, a?.occurrence?.toString()))
            .setDeleteIntent(action(context, Reminders.ACTION_DISMISS, key, id, 0))
        a?.color?.let { b.setColor(it) }
        val more = a?.let { runCatching { cfg.extras(context, it) }.getOrNull() } ?: NoteExtras()
        if (more.lines.isNotEmpty()) b.setStyle(NotificationCompat.BigTextStyle().bigText((listOfNotNull(text) + more.lines).joinToString("\n")))
        // Three buttons fit. A ringing alarm keeps Dismiss, as it does not go away with a swipe.
        val ringing = channel == Reminders.CH_ALARMS
        val own = more.actions.take(if (ringing) 1 else 2)
        val snoozes = cfg.snoozeMinutes.take(if (ringing) (if (own.isEmpty()) 2 else 1) else minOf(2, 3 - own.size))
        for ((label, pi) in own) b.addAction(0, label, pi)
        // Before unlock (no plan), a snooze sets its alarm from the copy, so it carries the title and level the copy had.
        for ((i, m) in snoozes.withIndex()) b.addAction(0, context.getString(R.string.snooze_n, m), action(context, Reminders.ACTION_SNOOZE, key, id + i + 1, m, if (a == null) fallbackTitle else null, if (a == null) level else null))
        if (ringing || own.isEmpty()) b.addAction(0, context.getString(R.string.dismiss), action(context, Reminders.ACTION_DISMISS, key, id + 9, 0))
        if (channel == Reminders.CH_ALARMS) {
            // Rings until someone answers it.
            b.setOngoing(true)
            if (level == AlertLevel.FULLSCREEN && canFullScreen(context)) {
                // Its own screen over the lock screen; the app itself would open behind the keyguard.
                val screen = Reminders.alarmScreen?.let { alarmScreen(context, it, a, key, title.takeIf { a != null || fallbackTitle != null }, level, snoozes, details) }
                b.setFullScreenIntent(screen ?: Reminders.openApp(context, a?.itemId ?: 0, a?.occurrence?.toString()), true)
            }
            val n = b.build()
            n.flags = n.flags or android.app.Notification.FLAG_INSISTENT
            post(context, id, n)
        } else {
            post(context, id, b.build())
        }
    }

    fun late(context: Context, r: ReminderRecord) {
        val b = NotificationCompat.Builder(context, Reminders.CH_LATE)
            .setSmallIcon(R.drawable.ic_reminder)
            .setContentTitle(r.title.ifBlank { context.getString(R.string.reminder_generic) })
            .setContentText(context.getString(R.string.reminder_missed, r.fireAt.toJavaInstant().atZone(ZoneId.systemDefault()).toLocalTime().format(timeFmt)))
            .setAutoCancel(true)
            .setContentIntent(Reminders.openApp(context, r.itemId))
        post(context, Reminders.requestCode(r.key), b.build())
    }

    fun canFullScreen(context: Context): Boolean = Build.VERSION.SDK_INT < 34 || context.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()

    private fun post(context: Context, id: Int, n: android.app.Notification) {
        try {
            NotificationManagerCompat.from(context).notify(id, n)
        } catch (_: SecurityException) {
            // Notifications not allowed: Reminder Health says so; nothing else can be done here.
        }
    }

    private fun action(context: Context, action: String, key: String, code: Int, minutes: Int, title: String? = null, level: AlertLevel? = null): PendingIntent = PendingIntent.getBroadcast(
        context, code, Reminders.answerIntent(context, action, key, minutes, title, level),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** The alarm screen for one reminder: what it shows, and no more. */
    private fun alarmScreen(context: Context, screen: Class<out android.app.Activity>, a: DueAlarm?, key: String, title: String?, level: AlertLevel, snoozes: List<Int>, details: Boolean): PendingIntent =
        PendingIntent.getActivity(
            context, Reminders.requestCode(key), Reminders.alarmScreenIntent(context, screen, a, key, title, level, snoozes, details),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
}
