package com.wasimaster.wmcalendar.shared.sync

import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.CollectionType
import com.wasimaster.wmcalendar.engine.Countdown
import com.wasimaster.wmcalendar.engine.Habit
import com.wasimaster.wmcalendar.engine.HabitSchedule
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.ics.ContentLines
import com.wasimaster.wmcalendar.engine.ics.IcsCalendar
import com.wasimaster.wmcalendar.engine.ics.IcsCodec
import com.wasimaster.wmcalendar.engine.ics.ImportMode
import com.wasimaster.wmcalendar.engine.platform.IoDispatcher
import com.wasimaster.wmcalendar.shared.AppGraph
import com.wasimaster.wmcalendar.shared.Prefs
import com.wasimaster.wmcalendar.shared.S
import com.wasimaster.wmcalendar.shared.Setting
import com.wasimaster.wmcalendar.sync.IcsSubscriptions
import com.wasimaster.wmsuite.time.now
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.time.Clock
import kotlin.time.Instant

/** A backup read back: its calendars, its subscriptions' addresses, and its settings. */
data class BackupContents(
    val created: Instant?,
    val calendars: List<Pair<BackupCalendar, IcsCalendar>>,
    val subscriptions: List<BackupCalendar>,
    val settings: String?,
    val habits: List<Pair<Habit, Map<LocalDate, Int>>> = emptyList(),
    val countdowns: List<Countdown> = emptyList(),
) {
    val events: Int get() = calendars.sumOf { it.second.series.size }
}

data class BackupCalendar(val name: String, val color: Int, val url: String? = null, val tasks: Boolean = false)

/**
 * The settings as a file, in the phone's format, so one file moves between the phone, the
 * desktop and the browser: {"format": "wmcalendar-settings", "version": 1, "settings": {...}},
 * each value typed as its default is (a switch as true or false, a number as a number, a list
 * as an array). Settings that describe this machine ([Setting.deviceOnly]) stay out, and so
 * do the caches kept beside them in the key-value store (keys starting "cache.").
 */
object SettingsFile {
    /** Whether [s] travels in a settings file: the person's own, not this machine's, and no cache. */
    private fun portable(s: Setting<*>): Boolean = !s.deviceOnly && !s.key.startsWith("cache.")

    const val FORMAT = "wmcalendar-settings"

    /** The person's settings as the text of a settings file. */
    fun export(prefs: Prefs): String = exportJson(prefs).toString()

    fun exportJson(prefs: Prefs): JsonObject = buildJsonObject {
        put("format", FORMAT)
        put("version", 1)
        put("settings", buildJsonObject {
            for (s in S.all) if (portable(s)) put(s.key, valueOf(prefs, s))
        })
    }

    @Suppress("UNCHECKED_CAST")
    private fun valueOf(prefs: Prefs, s: Setting<*>): JsonElement {
        val t = s as Setting<Any?>
        return when (val v = prefs[t]) {
            is Boolean -> JsonPrimitive(v)
            is Int -> JsonPrimitive(v)
            is Long -> JsonPrimitive(v)
            is Float -> JsonPrimitive(v)
            is Double -> JsonPrimitive(v)
            is String -> JsonPrimitive(v)
            is Iterable<*> -> JsonArray(v.map { JsonPrimitive(it.toString()) })
            else -> JsonPrimitive(t.codec.encode(v))
        }
    }

    /**
     * Applies a settings file from anyone: the phone's, this app's, or one with every value
     * written as text. Unknown keys, values a setting cannot read and device-only settings are
     * passed over. Returns how many settings changed.
     */
    fun import(prefs: Prefs, text: String): Int {
        require(text.length <= 2_000_000) { "That file is too long to be settings." }
        val root = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: throw IllegalArgumentException("That is not a settings file.")
        require((root["format"] as? JsonPrimitive)?.contentOrNull == FORMAT) { "That is not a settings file." }
        val incoming = root["settings"] as? JsonObject ?: return 0
        var changed = 0
        for (s in S.all) {
            if (!portable(s)) continue
            val raw = incoming[s.key] ?: continue
            if (applyOne(prefs, s, raw)) changed++
        }
        return changed
    }

    @Suppress("UNCHECKED_CAST")
    private fun applyOne(prefs: Prefs, s: Setting<*>, raw: JsonElement): Boolean {
        val t = s as Setting<Any?>
        val text = when (raw) {
            is JsonPrimitive -> raw.contentOrNull?.takeIf { it.length <= 2000 } ?: return false
            // A list: joined the way its own text keeps it (a set one per line, a list by commas).
            is JsonArray -> raw.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.joinToString(if (t.default is Set<*>) "\n" else ",")
            else -> return false
        }
        val value = t.codec.decode(text) ?: return false
        if (value == prefs[t]) return false
        prefs[t] = value
        return true
    }
}

/**
 * Backups: one zip holding each calendar kept here as a standard .ics file, the subscriptions'
 * addresses and the settings, laid out as the phone writes them, so a backup made here restores
 * on the phone and one made there restores here, and any calendar app opens the files inside.
 */
object Backups {
    const val EXTENSION = ".wmcal.zip"
    private const val PREFIX = "wmcalendar-"

    /** Where the last "Back up now" is noted, in the store's meta table: "millis|ok|message". */
    private const val LAST_RUN = "backup_last_run"

    /** The backup format this version writes and reads; [read] refuses newer ones. */
    const val FORMAT_VERSION = 1

    /** A backup's own size limits: far above any real one, far below what memory can hold. */
    private const val MAX_ENTRIES = 5_000
    private const val MAX_KEPT = 64 * 1024 * 1024
    private const val MAX_INFLATED = 256L * 1024 * 1024

    /** The name a backup is saved under, as the phone names its own: "wmcalendar-2026-11-27-143005.wmcal.zip". */
    fun fileName(now: LocalDateTime = LocalDateTime.now()): String {
        fun two(n: Int) = n.toString().padStart(2, '0')
        val stamp = "${now.year}-${two(now.month.number)}-${two(now.day)}-${two(now.hour)}${two(now.minute)}${two(now.second)}"
        return PREFIX + stamp + EXTENSION
    }

    /** A calendar's title as a file name: letters, digits, spaces, "_" and "-". */
    internal fun safeName(title: String, fallback: String): String =
        title.filter { it.isLetterOrDigit() || it == ' ' || it == '_' || it == '-' }.trim().ifEmpty { fallback }

    /** The whole backup as the bytes of a zip. */
    suspend fun export(graph: AppGraph): ByteArray {
        val store = graph.store
        val mine = store.collections.value.filter { it.source == SourceKind.LOCAL }
        val subs = store.collections.value.filter { it.source == SourceKind.ICS_URL }
        val files = ArrayList<Pair<String, ByteArray>>()
        val list = buildJsonArray {
            mine.forEachIndexed { n, c ->
                val file = "calendars/${n + 1}-${safeName(c.title, "calendar")}.ics"
                files += file to IcsCodec.encode(store.exportSeries(listOf(c.id)), c.title, c.shownColor).encodeToByteArray()
                add(buildJsonObject { put("file", file); put("name", c.title); put("color", c.shownColor); put("type", c.type.name) })
            }
        }
        val subList = buildJsonArray {
            for (c in subs) add(buildJsonObject { put("name", c.title); put("color", c.shownColor); put("url", c.remoteId ?: "") })
        }
        files += "settings.json" to SettingsFile.export(graph.prefs).encodeToByteArray()
        // Habits with every check-in, and countdowns: plain JSON beside the calendars.
        files += "habits.json" to buildJsonArray {
            val log = store.habits.log.value
            for (h in store.habits.habits.value) add(buildJsonObject {
                put("name", h.name); h.icon?.let { put("icon", it) }; put("color", h.color); put("schedule", h.schedule.encode()); put("target", h.target)
                put("archived", h.archived); put("created", h.created.toString())
                put("log", buildJsonObject { log[h.id].orEmpty().forEach { (d, c) -> put(d.toString(), c) } })
            })
        }.toString().encodeToByteArray()
        files += "countdowns.json" to buildJsonArray {
            for (c in store.countdowns.all.value) add(buildJsonObject {
                put("title", c.title); put("target", c.target.toString()); put("allDay", c.allDay); put("color", c.color); c.icon?.let { put("icon", it) }
                put("yearly", c.yearly); c.itemUid?.let { put("item", it) }; put("widget", c.showOnWidget)
            })
        }.toString().encodeToByteArray()
        files += "manifest.json" to buildJsonObject {
            put("format", "wmcalendar-backup"); put("version", FORMAT_VERSION); put("app", graph.host.appVersion)
            put("created", Clock.System.now().toString()); put("calendars", list); put("subscriptions", subList)
        }.toString().encodeToByteArray()
        val t = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
        val dosTime = (t.hour shl 11) or (t.minute shl 5) or (t.second / 2)
        val dosDate = ((t.year - 1980).coerceIn(0, 127) shl 9) or (t.month.number shl 5) or t.day
        return Zip.write(files, dosTime, dosDate)
    }

    /** When the last backup here was made, whether it went well, and what was said. */
    fun lastRun(graph: AppGraph): Triple<Instant?, Boolean, String?> {
        val raw = runCatching { graph.store.meta(LAST_RUN) }.getOrNull() ?: return Triple(null, true, null)
        val parts = raw.split('|', limit = 3)
        val at = parts.getOrNull(0)?.toLongOrNull()?.let { Instant.fromEpochMilliseconds(it) }
        return Triple(at, parts.getOrNull(1) != "0", parts.getOrNull(2)?.ifEmpty { null })
    }

    fun noteRun(graph: AppGraph, ok: Boolean, message: String?) {
        runCatching { graph.store.setMeta(LAST_RUN, "${Clock.System.now().toEpochMilliseconds()}|${if (ok) 1 else 0}|${message.orEmpty()}") }
    }

    /** The entries [read] uses; anything else in the zip is passed over without being inflated. */
    private fun wanted(name: String) = name in setOf("manifest.json", "settings.json", "habits.json", "countdowns.json") ||
        (name.startsWith("calendars/") && name.endsWith(".ics"))

    /** The entries [read] uses, each and all together held to the limits: a zip bomb stops there. */
    private fun unzip(bytes: ByteArray): Map<String, ByteArray> {
        val files = HashMap<String, ByteArray>()
        var inflated = 0L
        var kept = 0
        for (e in Zip.entries(bytes, MAX_ENTRIES)) {
            if (e.name.endsWith("/") || !wanted(e.name)) continue
            val room = minOf(MAX_KEPT - kept, (MAX_INFLATED - inflated).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            require(room > 0) { "Too large" }
            val data = Zip.read(bytes, e, room)
            inflated += data.size
            kept += data.size
            files[e.name] = data
        }
        return files
    }

    /** A backup written by a later WM Calendar, in a format this one does not know. */
    class TooNewException(val version: Int) :
        IllegalStateException("This backup was made by a newer version of WM Calendar (backup format $version). Update the app to restore it.")

    /**
     * Reads a backup; null when [bytes] is not one. Throws [TooNewException] for a backup from a
     * newer app: read as this version reads its own, it would be restored wrongly or in part.
     */
    fun read(bytes: ByteArray, zone: TimeZone = TimeZone.currentSystemDefault()): BackupContents? {
        val files = runCatching { unzip(bytes) }.getOrNull() ?: return null
        val manifestBytes = files["manifest.json"] ?: return null
        val manifest = runCatching { Json.parseToJsonElement(manifestBytes.decodeToString()).jsonObject }.getOrNull() ?: return null
        if ((manifest["format"] as? JsonPrimitive)?.contentOrNull != "wmcalendar-backup") return null
        val version = (manifest["version"] as? JsonPrimitive)?.intOrNull ?: 1
        if (version > FORMAT_VERSION) throw TooNewException(version)
        return runCatching { contents(files, manifest, zone) }.getOrNull()
    }

    private fun contents(files: Map<String, ByteArray>, manifest: JsonObject, zone: TimeZone): BackupContents {
        fun cal(o: JsonObject) = BackupCalendar(
            (o["name"] as? JsonPrimitive)?.contentOrNull ?: "", (o["color"] as? JsonPrimitive)?.intOrNull ?: 0xFF1E5BC6.toInt(), (o["url"] as? JsonPrimitive)?.contentOrNull,
            tasks = (o["type"] as? JsonPrimitive)?.contentOrNull == "TASKS",
        )
        fun str(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
        fun bool(o: JsonObject, k: String, d: Boolean) = str(o, k)?.toBooleanStrictOrNull() ?: d
        val habits = files["habits.json"]?.let { b ->
            runCatching {
                Json.parseToJsonElement(b.decodeToString()).jsonArray.mapNotNull { el ->
                    val o = el.jsonObject
                    val h = Habit(
                        name = str(o, "name") ?: return@mapNotNull null, icon = str(o, "icon"), color = str(o, "color")?.toIntOrNull() ?: 0xFF1E5BC6.toInt(),
                        schedule = HabitSchedule.decode(str(o, "schedule") ?: "daily"), target = str(o, "target")?.toIntOrNull() ?: 1,
                        archived = bool(o, "archived", false), created = str(o, "created")?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: LocalDate.now(zone),
                    )
                    val log = (o["log"] as? JsonObject)?.entries?.mapNotNull { (d, v) -> runCatching { LocalDate.parse(d) to (v as JsonPrimitive).content.toInt() }.getOrNull() }?.toMap().orEmpty()
                    h to log
                }
            }.getOrNull()
        }.orEmpty()
        val countdowns = files["countdowns.json"]?.let { b ->
            runCatching {
                Json.parseToJsonElement(b.decodeToString()).jsonArray.mapNotNull { el ->
                    val o = el.jsonObject
                    Countdown(
                        title = str(o, "title") ?: return@mapNotNull null, target = str(o, "target")?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() } ?: return@mapNotNull null,
                        allDay = bool(o, "allDay", true), color = str(o, "color")?.toIntOrNull() ?: 0xFF1E5BC6.toInt(), icon = str(o, "icon"), yearly = bool(o, "yearly", false),
                        itemUid = str(o, "item"), showOnWidget = bool(o, "widget", true),
                    )
                }
            }.getOrNull()
        }.orEmpty()
        val calendars = (manifest["calendars"] as? JsonArray ?: JsonArray(emptyList())).mapNotNull { el ->
            val o = el.jsonObject
            val file = (o["file"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            // Joined before decoding, as for any calendar file: a fold another app made may split a character.
            val text = files[file]?.let { ContentLines.unfoldBytes(it).decodeToString() } ?: return@mapNotNull null
            cal(o) to IcsCodec.decode(text, zone)
        }
        return BackupContents(
            created = (manifest["created"] as? JsonPrimitive)?.contentOrNull?.let { runCatching { Instant.parse(it) }.getOrNull() },
            calendars = calendars,
            subscriptions = (manifest["subscriptions"] as? JsonArray ?: JsonArray(emptyList())).map { cal(it.jsonObject) }.filter { !it.url.isNullOrBlank() },
            settings = files["settings.json"]?.decodeToString(),
            habits = habits,
            countdowns = countdowns,
        )
    }

    /** The account local calendars sit under here, as AppGraph's starter calendar names it. */
    const val LOCAL_ACCOUNT = "On this computer"

    /**
     * Restores [b]: each calendar into the local calendar of the same name, or a new one;
     * events already here stay as they are. Returns how many events came in.
     */
    suspend fun restore(graph: AppGraph, b: BackupContents, settings: Boolean): Int {
        val store = graph.store
        var added = 0
        for ((meta, cal) in b.calendars) {
            val existing = store.collections.value.firstOrNull { it.source == SourceKind.LOCAL && it.title == meta.name }
            val id = existing?.id ?: store.saveCollection(
                Collection(
                    accountId = withContext(IoDispatcher) { store.localAccount(LOCAL_ACCOUNT) }, source = SourceKind.LOCAL, name = meta.name, color = meta.color,
                    type = if (meta.tasks) CollectionType.TASKS else CollectionType.EVENTS,
                ),
                actor = "restore",
            )
            added += store.import(id, cal.series, ImportMode.SKIP_EXISTING, "Restore “${meta.name}”", actor = "restore").first.added
        }
        // Subscriptions are addresses: subscribe again. In a browser without a proxy most will
        // fail to fetch; each is tried, and one that fails is left out.
        for (sub in b.subscriptions) {
            val url = sub.url ?: continue
            if (store.collections.value.any { it.key == IcsSubscriptions.key(url) }) continue
            runCatching {
                IcsSubscriptions.add(store, IcsSubscriptions.probe(SignIn.http(graph), url, graph.zone.value), sub.name, sub.color, IcsSubscriptions.DEFAULT_REFRESH, remind = false)
            }.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it }
        }
        // A habit or countdown already here by the same name stays as it is.
        withContext(IoDispatcher) {
            val habitStore = store.habits
            for ((h, log) in b.habits) {
                if (habitStore.habits.value.any { it.name == h.name }) continue
                val id = habitStore.save(h)
                log.forEach { (d, c) -> habitStore.set(id, d, c) }
            }
            for (c in b.countdowns) if (store.countdowns.all.value.none { it.title == c.title && it.target == c.target }) store.countdowns.save(c)
        }
        if (settings) b.settings?.let { runCatching { SettingsFile.import(graph.prefs, it) } }
        return added
    }
}
