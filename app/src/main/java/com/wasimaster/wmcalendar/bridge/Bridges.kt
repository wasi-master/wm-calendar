package com.wasimaster.wmcalendar.bridge

import android.content.BroadcastReceiver
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.wasimaster.wmcalendar.Wiring
import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.engine.Alarm
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.EditScope
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.ItemType
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmcalendar.prefs.PrefStore
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmcalendar.sync.SyncWorker
import com.wasimaster.wmsuite.calendar.RRuleCodec
import com.wasimaster.wmsuite.time.now
import com.wasimaster.wmsuite.time.ofHours
import com.wasimaster.wmsuite.time.ofMinutes
import com.wasimaster.wmsuite.time.plus
import com.wasimaster.wmsuite.time.plusDays
import com.wasimaster.wmsuite.time.toLocalDate
import com.wasimaster.wmsuite.whenparse.When
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.util.Locale
import kotlin.time.Duration

/** Whether [pkg] is signed with this app's key: another WM suite app built by the same person. */
object SuiteTrust {
    fun trusted(context: Context, pkg: String?): Boolean =
        pkg != null && (pkg == context.packageName || context.packageManager.checkSignatures(context.packageName, pkg) == PackageManager.SIGNATURE_MATCH)
}

/**
 * The JSON both bridges speak. Times are wall times in the phone's zone ("2026-12-03T10:00"),
 * dates are ISO days, and every answer carries [VERSION] so a caller can tell what it may ask.
 */
object CalendarWire {
    const val VERSION = 1
    private val json = Json { ignoreUnknownKeys = true }

    fun calendars(store: CalendarStore, p: PrefStore) = buildJsonArray {
        for (c in store.collections.value.filter { it.holdsEvents && it.route == com.wasimaster.wmcalendar.engine.Route.ACTIVE }) add(buildJsonObject {
            put("id", c.id); put("title", c.title); put("color", c.shownColor); put("writable", !c.readOnly)
            put("visible", c.visible); put("default", c.id.toString() == p[S.defaultCalendar])
        })
    }

    fun instance(i: Instance) = buildJsonObject {
        put("item", i.itemId); put("master", i.masterId); put("occurrence", i.key.occurrence.toString())
        put("calendar", i.collectionId); put("title", i.title); put("location", i.location); put("color", i.color)
        put("start", i.startLocal.toString()); put("end", i.endLocal.toString()); put("allDay", i.allDay)
        put("task", i.isTask); put("done", i.done); put("recurring", i.recurring); put("readOnly", i.readOnly)
    }

    fun instances(store: CalendarStore, from: LocalDate, to: LocalDate): JsonArray {
        val zone = TimeZone.currentSystemDefault()
        // At most a quarter at a time: enough for any picker, cheap enough for a keyboard.
        val last = minOf(to, from.plusDays(92))
        return buildJsonArray { store.queryInstances(DayRange(from, last), zone).forEach { add(instance(it)) } }
    }

    /** What quick add would read in [text]. */
    fun parse(text: String, now: LocalDateTime) = buildJsonObject {
        val r = When.parseAny(text, now, Locale.getDefault().language)
        put("title", r.title)
        r.start(now)?.let { put("start", it.toString()) }
        r.end(now, Duration.ofHours(1))?.let { put("end", it.toString()) }
        put("allDay", r.allDay)
        r.rule?.let { put("rrule", RRuleCodec.format(it)) }
        r.location?.let { put("location", it) }
        put("reminders", buildJsonArray { r.reminders.forEach { add(JsonPrimitive(it)) } })
        put("language", r.language)
    }

    /**
     * An event or task from a draft: {title, start, end?, allDay?, location?, notes?, calendar?,
     * rrule?, reminders?, task?}, or {text} to be read as quick add would.
     */
    fun draft(text: String, store: CalendarStore, p: PrefStore): Item {
        val o = json.parseToJsonElement(text) as JsonObject
        fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
        val zone = TimeZone.currentSystemDefault()
        val now = LocalDateTime.now(zone)
        val read = s("text")?.let { When.parseAny(it, now, Locale.getDefault().language) }
        val task = (o["task"] as? JsonPrimitive)?.booleanOrNull == true
        val writable = store.collections.value.filter { !it.readOnly && (if (task) it.holdsTasks else it.holdsEvents) }
        val cal = (o["calendar"] as? JsonPrimitive)?.longOrNull?.let { id -> writable.firstOrNull { it.id == id } }
            ?: writable.firstOrNull { it.id.toString() == p[S.defaultCalendar] } ?: writable.firstOrNull()
            ?: throw IllegalStateException("no_calendar")
        val start = s("start")?.let { LocalDateTime.parse(it) } ?: read?.start(now) ?: throw IllegalStateException("no_start")
        val allDay = (o["allDay"] as? JsonPrimitive)?.booleanOrNull ?: read?.allDay ?: false
        val length = Duration.ofMinutes(p[S.defaultLength].toLong())
        val end = s("end")?.let { LocalDateTime.parse(it) } ?: read?.end(now, length) ?: start.plus(length)
        val reminders = (o["reminders"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.intOrNull } ?: read?.reminders.orEmpty()
        val st: TimeSpec = if (allDay) TimeSpec.AllDay(start.toLocalDate()) else TimeSpec.Zoned(start, zone)
        val en: TimeSpec = if (allDay) TimeSpec.AllDay(maxOf(end.toLocalDate(), start.toLocalDate().plusDays(1))) else TimeSpec.Zoned(maxOf(end, start), zone)
        return Item(
            collectionId = cal.id, uid = "", type = if (task) ItemType.TASK else ItemType.EVENT,
            title = s("title") ?: read?.title ?: "", location = s("location") ?: read?.location.orEmpty(), description = s("notes").orEmpty(),
            start = st, end = en,
            rules = (s("rrule") ?: read?.rule?.let(RRuleCodec::format))?.let { RRuleCodec.parseOrNull(it) }?.let { listOf(it) }.orEmpty(),
            alarms = reminders.ifEmpty { if (allDay) cal.defaultAllDayAlarms else cal.defaultAlarms }.map { Alarm(it) },
        )
    }

    fun ok(body: kotlinx.serialization.json.JsonElement? = null) = Bundle().apply {
        putString("state", "ok"); putInt("version", VERSION); body?.let { putString("json", it.toString()) }
    }

    fun error(code: String) = Bundle().apply { putString("state", "error"); putString("error", code); putInt("version", VERSION) }
}

/** The calls both providers answer; [full] adds the ones only suite apps get. */
internal fun answer(context: Context, method: String, arg: String?, extras: Bundle?, actor: String, full: Boolean): Bundle = runCatching {
    val store = Wiring.store(context)
    val p = Wiring.prefs(context)
    when (method) {
        "status" -> CalendarWire.ok(buildJsonObject { put("calendars", store.collections.value.size); put("ready", store.collections.value.any { !it.readOnly }) })
        "calendars" -> CalendarWire.ok(CalendarWire.calendars(store, p))
        "instances" -> {
            val from = extras?.getString("from")?.let { LocalDate.parse(it) } ?: LocalDate.now()
            val to = extras?.getString("to")?.let { LocalDate.parse(it) } ?: from.plusDays(7)
            CalendarWire.ok(CalendarWire.instances(store, from, to))
        }
        "parse" -> CalendarWire.ok(CalendarWire.parse(arg ?: extras?.getString("text").orEmpty(), LocalDateTime.now()))
        "save" -> {
            val item = CalendarWire.draft(arg ?: extras?.getString("json") ?: return CalendarWire.error("no_draft"), store, p)
            val (id, _) = runBlocking { store.create(item, actor) }
            CalendarWire.ok(buildJsonObject { put("id", id) })
        }
        "busy" -> {
            val from = extras?.getString("from")?.let { LocalDate.parse(it) } ?: LocalDate.now()
            val to = extras?.getString("to")?.let { LocalDate.parse(it) } ?: from
            CalendarWire.ok(buildJsonArray {
                store.queryInstances(DayRange(from, minOf(to, from.plusDays(31))), TimeZone.currentSystemDefault())
                    .filter { it.busy && !it.allDay && !it.isTask }
                    .forEach { add(buildJsonObject { put("start", it.startLocal.toString()); put("end", it.endLocal.toString()) }) }
            })
        }
        "delete" -> if (!full) CalendarWire.error("not_allowed") else {
            val master = extras?.getLong("master") ?: return CalendarWire.error("no_event")
            val occ = extras.getString("occurrence")?.let { LocalDateTime.parse(it) } ?: return CalendarWire.error("no_event")
            runBlocking { store.delete(master, occ, EditScope.THIS, actor) }
            CalendarWire.ok()
        }
        "undo" -> if (!full) CalendarWire.error("not_allowed") else {
            runBlocking { store.lastUndoable()?.let { store.undo(it) } }
            CalendarWire.ok()
        }
        "tasks" -> CalendarWire.ok(buildJsonArray {
            store.tasks().filter { !it.isDone }.take(200).forEach { t ->
                add(buildJsonObject { put("id", t.id); put("title", t.title); put("due", t.start.local.toString()); put("calendar", t.collectionId) })
            }
        })
        "task_toggle" -> if (!full) CalendarWire.error("not_allowed") else {
            val id = extras?.getLong("id") ?: return CalendarWire.error("no_task")
            val t = runBlocking { store.item(id) } ?: return CalendarWire.error("no_task")
            val next = if (t.isDone) com.wasimaster.wmcalendar.engine.Tasks.reopen(t) else com.wasimaster.wmcalendar.engine.Tasks.complete(t, kotlin.time.Clock.System.now())
            runBlocking { store.put(next, (if (t.isDone) "Reopen “" else "Done: “") + t.title + "”", actor) }
            CalendarWire.ok()
        }
        else -> CalendarWire.error("unknown_method")
    }
}.getOrElse { CalendarWire.error(it.message ?: "failed") }

/**
 * For WM Keyboard and the other WM suite apps: the calendar's events, quick-add reading and
 * saving, answered only to apps signed with the same key. Never throws; an error is a state.
 */
class KeyboardProvider : ContentProvider() {
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val ctx = context ?: return CalendarWire.error("not_ready")
        if (!SuiteTrust.trusted(ctx, callingPackage)) return CalendarWire.error("untrusted")
        return answer(ctx, method, arg, extras, actor = "suite:" + callingPackage, full = true)
    }

    override fun onCreate() = true
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}

/**
 * For any other app (Tasker, a launcher, a script): reading events and adding them. The first
 * call from an app only asks; the person allows or refuses it under Settings, Other apps.
 */
class ApiProvider : ContentProvider() {
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val ctx = context ?: return CalendarWire.error("not_ready")
        val pkg = callingPackage ?: return CalendarWire.error("not_allowed")
        if (!ApiGrants.allowed(ctx, pkg)) {
            ApiGrants.ask(ctx, pkg)
            return CalendarWire.error("ask")
        }
        return answer(ctx, method, arg, extras, actor = "api:$pkg", full = false)
    }

    override fun onCreate() = true
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}

/**
 * Which apps may use the public API, and which have asked. A grant is for an app, not a name:
 * the signing certificate of the app that asked is kept with it, so another app installed later
 * under the allowed one's package name (the first uninstalled) does not inherit the grant.
 */
object ApiGrants {
    private fun lines(s: String) = s.lines().map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    private fun certs(context: Context) = context.getSharedPreferences("api_grant_certs", Context.MODE_PRIVATE)

    fun allowed(context: Context, pkg: String): Boolean {
        if (SuiteTrust.trusted(context, pkg)) return true
        val p = Wiring.prefs(context)
        if (pkg !in lines(p[S.apiAllowed])) return false
        val now = AppCerts.of(context, pkg) ?: return false
        val kept = certs(context).getString(pkg, null)
        return when (AppCerts.verdict(kept, now) { AppCerts.lineage(context, pkg, it) }) {
            AppCerts.Verdict.SAME -> true
            // Allowed before certificates were kept: the app using the grant now is taken as the one allowed.
            AppCerts.Verdict.FIRST -> { certs(context).edit().putString(pkg, now.joinToString(",")).apply(); true }
            AppCerts.Verdict.OTHER -> {
                // Not the app that was allowed: the grant goes, and this one asks as any new app does.
                p[S.apiAllowed] = (lines(p[S.apiAllowed]) - pkg).joinToString("\n")
                certs(context).edit().remove(pkg).apply()
                false
            }
        }
    }

    fun asked(p: PrefStore) = lines(p[S.apiAsked]) - lines(p[S.apiAllowed]) - lines(p[S.apiRefused])
    fun ask(context: Context, pkg: String) {
        val p = Wiring.prefs(context)
        if (pkg in lines(p[S.apiRefused])) return
        // The app asking now is the one the person sees and allows.
        if (pkg !in lines(p[S.apiAllowed])) AppCerts.of(context, pkg)?.let { certs(context).edit().putString(pkg, it.joinToString(",")).apply() }
        p[S.apiAsked] = (lines(p[S.apiAsked]) + pkg).joinToString("\n")
    }
    fun allow(p: PrefStore, pkg: String) { p[S.apiAllowed] = (lines(p[S.apiAllowed]) + pkg).joinToString("\n"); p[S.apiRefused] = (lines(p[S.apiRefused]) - pkg).joinToString("\n") }
    fun refuse(p: PrefStore, pkg: String) { p[S.apiRefused] = (lines(p[S.apiRefused]) + pkg).joinToString("\n"); p[S.apiAllowed] = (lines(p[S.apiAllowed]) - pkg).joinToString("\n") }
    fun forget(p: PrefStore, pkg: String) {
        for (s in listOf(S.apiAllowed, S.apiRefused, S.apiAsked)) p[s] = (lines(p[s]) - pkg).joinToString("\n")
    }
    fun allowedList(p: PrefStore) = lines(p[S.apiAllowed])
    fun refusedList(p: PrefStore) = lines(p[S.apiRefused])
}

/** Apps' signing certificates, as SHA-256 hex digests. */
internal object AppCerts {
    enum class Verdict { SAME, FIRST, OTHER }

    /**
     * Whether the app signed with [now] is the one whose certificates were [kept]. [lineage] says
     * whether the app has proven a kept certificate is a past one of its own (a rotated key, on
     * Android 9+); without it the sets must be equal.
     */
    fun verdict(kept: String?, now: List<String>, lineage: (String) -> Boolean = { false }): Verdict {
        if (kept.isNullOrBlank()) return Verdict.FIRST
        val old = kept.split(',').filter { it.isNotBlank() }.toSet()
        if (old == now.toSet()) return Verdict.SAME
        return if (old.isNotEmpty() && old.all(lineage)) Verdict.SAME else Verdict.OTHER
    }

    fun hex(bytes: ByteArray) = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** The current signers' digests, sorted; null when the app cannot be seen. */
    @Suppress("DEPRECATION")
    fun of(context: Context, pkg: String): List<String>? = runCatching {
        val pm = context.packageManager
        val sigs = if (android.os.Build.VERSION.SDK_INT >= 28) {
            val info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo ?: return null
            // The certificates the APK is signed with now; past ones of a rotated key are checked by lineage.
            info.apkContentsSigners
        } else pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES).signatures
        sigs?.map { hex(it.toByteArray()) }?.sorted()?.takeIf { it.isNotEmpty() }
    }.getOrNull()

    /** Whether [pkg] has proven [digest] is one of its certificates, past ones included (Android 9+). */
    fun lineage(context: Context, pkg: String, digest: String): Boolean = android.os.Build.VERSION.SDK_INT >= 28 && runCatching {
        val bytes = digest.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        context.packageManager.hasSigningCertificate(pkg, bytes, PackageManager.CERT_INPUT_SHA256)
    }.getOrDefault(false)
}

/** com.wasimaster.wmcalendar.SYNC_NOW: syncs every account now. Harmless to anyone who sends it. */
class SyncNowReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // One at a time, however often it is sent.
        WorkManager.getInstance(context).enqueueUniqueWork("sync-now", androidx.work.ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<SyncWorker>().build())
    }
}
