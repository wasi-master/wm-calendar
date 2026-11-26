package com.wasimaster.wmcalendar.sync

import android.content.Context
import android.net.Uri
import com.wasimaster.wmcalendar.BuildConfig
import com.wasimaster.wmcalendar.Wiring
import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.ics.IcsCalendar
import com.wasimaster.wmcalendar.engine.ics.IcsCodec
import com.wasimaster.wmcalendar.engine.ics.ImportMode
import com.wasimaster.wmkeyboard.core.settings.sink.SafFolderSink
import com.wasimaster.wmsuite.sinks.BackupPipeline
import com.wasimaster.wmsuite.time.now
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** A backup read back: its calendars, its subscriptions' addresses, and its settings. */
data class BackupContents(
    val created: Instant?,
    val calendars: List<Pair<BackupCalendar, IcsCalendar>>,
    val subscriptions: List<BackupCalendar>,
    val settings: String?,
    val habits: List<Pair<com.wasimaster.wmcalendar.engine.Habit, Map<kotlinx.datetime.LocalDate, Int>>> = emptyList(),
    val countdowns: List<com.wasimaster.wmcalendar.engine.Countdown> = emptyList(),
) {
    val events: Int get() = calendars.sumOf { it.second.series.size }
}

data class BackupCalendar(val name: String, val color: Int, val url: String? = null, val tasks: Boolean = false)

/**
 * Backups: one zip holding each calendar of this phone as a standard .ics file, the
 * subscriptions' addresses and the settings, so a backup opens in any calendar app as well
 * as here. Written through the suite's backup pipeline, which reads each copy back before it
 * deletes an older one.
 */
object Backups {
    const val EXTENSION = ".wmcal.zip"
    private const val PREFIX = "wmcalendar-"

    private fun meta(context: Context) = context.getSharedPreferences("backup_meta", Context.MODE_PRIVATE)

    fun lastRun(context: Context): Triple<Instant?, Boolean, String?> = meta(context).let {
        Triple(it.getLong("at", 0).takeIf { t -> t > 0 }?.let(Instant::ofEpochMilli), it.getBoolean("ok", true), it.getString("message", null))
    }

    /** The whole backup as bytes. */
    suspend fun build(context: Context): ByteArray {
        val store = Wiring.store(context)
        val prefs = Wiring.prefs(context)
        val mine = store.collections.value.filter { it.source == SourceKind.LOCAL }
        val subs = store.collections.value.filter { it.source == SourceKind.ICS_URL }
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            val list = buildJsonArray {
                mine.forEachIndexed { n, c ->
                    val file = "calendars/${n + 1}-${c.title.replace(Regex("[^\\p{L}\\p{N} _-]"), "").trim().ifEmpty { "calendar" }}.ics"
                    zip.putNextEntry(ZipEntry(file))
                    zip.write(IcsCodec.encode(store.exportSeries(listOf(c.id)), c.title, c.shownColor).toByteArray())
                    zip.closeEntry()
                    add(buildJsonObject { put("file", file); put("name", c.title); put("color", c.shownColor); put("type", c.type.name) })
                }
            }
            val subList = buildJsonArray {
                for (c in subs) add(buildJsonObject { put("name", c.title); put("color", c.shownColor); put("url", c.remoteId ?: "") })
            }
            zip.putNextEntry(ZipEntry("settings.json"))
            zip.write(prefs.exportJson().toString().toByteArray())
            zip.closeEntry()
            // Habits with every check-in, and countdowns: plain JSON beside the calendars.
            zip.putNextEntry(ZipEntry("habits.json"))
            zip.write(buildJsonArray {
                val log = store.habits.log.value
                for (h in store.habits.habits.value) add(buildJsonObject {
                    put("name", h.name); h.icon?.let { put("icon", it) }; put("color", h.color); put("schedule", h.schedule.encode()); put("target", h.target)
                    put("archived", h.archived); put("created", h.created.toString())
                    put("log", buildJsonObject { log[h.id].orEmpty().forEach { (d, c) -> put(d.toString(), c) } })
                })
            }.toString().toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("countdowns.json"))
            zip.write(buildJsonArray {
                for (c in store.countdowns.all.value) add(buildJsonObject {
                    put("title", c.title); put("target", c.target.toString()); put("allDay", c.allDay); put("color", c.color); c.icon?.let { put("icon", it) }
                    put("yearly", c.yearly); c.itemUid?.let { put("item", it) }; put("widget", c.showOnWidget)
                })
            }.toString().toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(buildJsonObject {
                put("format", "wmcalendar-backup"); put("version", FORMAT_VERSION); put("app", BuildConfig.VERSION_NAME)
                put("created", Instant.now().toString()); put("calendars", list); put("subscriptions", subList)
            }.toString().toByteArray())
            zip.closeEntry()
        }
        return out.toByteArray()
    }

    /** Writes a backup into [tree], keeping the newest few. */
    suspend fun toFolder(context: Context, tree: Uri): Result<String> {
        val keep = Wiring.prefs(context)[com.wasimaster.wmcalendar.settings.S.backupKeep]
        val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss").withZone(ZoneId.systemDefault()).format(Instant.now())
        val result = runCatching {
            val bytes = build(context)
            BackupPipeline(PREFIX, EXTENSION, "application/zip").run(SafFolderSink(context, tree), bytes, stamp, keep) { read(it) != null }.getOrThrow().written.name
        }
        meta(context).edit().putLong("at", System.currentTimeMillis()).putBoolean("ok", result.isSuccess)
            .putString("message", result.fold({ it }, { it.message ?: it.javaClass.simpleName })).apply()
        return result
    }

    /** The backup format this version writes and reads; [read] refuses newer ones. */
    const val FORMAT_VERSION = 1

    /** A backup's own size limits: far above any real one, far below what the phone can hold. */
    private const val MAX_ENTRIES = 5_000
    private const val MAX_KEPT = 64L * 1024 * 1024
    private const val MAX_INFLATED = 256L * 1024 * 1024

    /** The entries [read] uses; anything else in the zip is passed over without being kept. */
    private fun wanted(name: String) = name in setOf("manifest.json", "settings.json", "habits.json", "countdowns.json") ||
        (name.startsWith("calendars/") && name.endsWith(".ics"))

    /**
     * The entries [read] uses, inflated through a fixed buffer and counted as they come: a zip
     * bomb, or a zip of something else, stops at the limits instead of filling memory.
     */
    private fun unzip(bytes: ByteArray): Map<String, ByteArray> {
        val files = HashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var inflated = 0L
            var kept = 0L
            var entries = 0
            val buf = ByteArray(64 * 1024)
            while (true) {
                val e = zip.nextEntry ?: break
                require(++entries <= MAX_ENTRIES) { "Too many files" }
                if (e.isDirectory) continue
                val keep = wanted(e.name)
                val entry = if (keep) ByteArrayOutputStream() else null
                while (true) {
                    val n = zip.read(buf)
                    if (n < 0) break
                    inflated += n
                    require(inflated < MAX_INFLATED) { "Too large" }
                    if (entry != null) {
                        kept += n
                        require(kept < MAX_KEPT) { "Too large" }
                        entry.write(buf, 0, n)
                    }
                }
                if (entry != null) files[e.name] = entry.toByteArray()
            }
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
        val manifest = runCatching { Json.parseToJsonElement(String(files["manifest.json"] ?: return null)).jsonObject }.getOrNull() ?: return null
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
                Json.parseToJsonElement(String(b)).jsonArray.mapNotNull { el ->
                    val o = el.jsonObject
                    val h = com.wasimaster.wmcalendar.engine.Habit(
                        name = str(o, "name") ?: return@mapNotNull null, icon = str(o, "icon"), color = str(o, "color")?.toIntOrNull() ?: 0xFF1E5BC6.toInt(),
                        schedule = com.wasimaster.wmcalendar.engine.HabitSchedule.decode(str(o, "schedule") ?: "daily"), target = str(o, "target")?.toIntOrNull() ?: 1,
                        archived = bool(o, "archived", false), created = str(o, "created")?.let { runCatching { kotlinx.datetime.LocalDate.parse(it) }.getOrNull() } ?: kotlinx.datetime.LocalDate.now(),
                    )
                    val log = (o["log"] as? JsonObject)?.entries?.mapNotNull { (d, v) -> runCatching { kotlinx.datetime.LocalDate.parse(d) to (v as JsonPrimitive).content.toInt() }.getOrNull() }?.toMap().orEmpty()
                    h to log
                }
            }.getOrNull()
        }.orEmpty()
        val countdowns = files["countdowns.json"]?.let { b ->
            runCatching {
                Json.parseToJsonElement(String(b)).jsonArray.mapNotNull { el ->
                    val o = el.jsonObject
                    com.wasimaster.wmcalendar.engine.Countdown(
                        title = str(o, "title") ?: return@mapNotNull null, target = str(o, "target")?.let { runCatching { kotlinx.datetime.LocalDateTime.parse(it) }.getOrNull() } ?: return@mapNotNull null,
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
            val text = files[file]?.let { String(com.wasimaster.wmcalendar.engine.ics.ContentLines.unfoldBytes(it), Charsets.UTF_8) } ?: return@mapNotNull null
            cal(o) to IcsCodec.decode(text, zone)
        }
        return BackupContents(
            created = (manifest["created"] as? JsonPrimitive)?.contentOrNull?.let { runCatching { Instant.parse(it) }.getOrNull() },
            calendars = calendars,
            subscriptions = (manifest["subscriptions"] as? JsonArray ?: JsonArray(emptyList())).map { cal(it.jsonObject) }.filter { !it.url.isNullOrBlank() },
            settings = files["settings.json"]?.let { String(it) },
            habits = habits,
            countdowns = countdowns,
        )
    }

    /**
     * Restores [b]: each calendar into the local calendar of the same name, or a new one;
     * events already there stay as they are. Returns how many events came in.
     */
    suspend fun restore(context: Context, b: BackupContents, settings: Boolean): Int {
        val store = Wiring.store(context)
        var added = 0
        for ((meta, cal) in b.calendars) {
            val existing = store.collections.value.firstOrNull { it.source == SourceKind.LOCAL && it.title == meta.name }
            val id = existing?.id ?: store.saveCollection(
                Collection(
                    accountId = store.localAccount(context.getString(com.wasimaster.wmcalendar.R.string.starter_account)), source = SourceKind.LOCAL, name = meta.name, color = meta.color,
                    type = if (meta.tasks) com.wasimaster.wmcalendar.engine.CollectionType.TASKS else com.wasimaster.wmcalendar.engine.CollectionType.EVENTS,
                ),
                actor = "restore",
            )
            added += store.import(id, cal.series, ImportMode.SKIP_EXISTING, "Restore “${meta.name}”", actor = "restore").first.added
        }
        // Subscriptions are addresses: subscribe again, where there is a network to do it.
        if (!BuildConfig.OFFLINE) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            for (sub in b.subscriptions) {
                val url = sub.url ?: continue
                if (store.collections.value.any { it.key == IcsSubscriptions.key(url) }) continue
                runCatching { IcsSubscriptions.add(store, IcsSubscriptions.probe(OkHttp(), url, TimeZone.currentSystemDefault()), sub.name, sub.color, IcsSubscriptions.DEFAULT_REFRESH, remind = false) }
            }
        }
        // A habit or countdown already here by the same name stays as it is.
        val habitStore = store.habits
        for ((h, log) in b.habits) {
            if (habitStore.habits.value.any { it.name == h.name }) continue
            val id = habitStore.save(h)
            log.forEach { (d, c) -> habitStore.set(id, d, c) }
        }
        for (c in b.countdowns) if (store.countdowns.all.value.none { it.title == c.title && it.target == c.target }) store.countdowns.save(c)
        if (settings) b.settings?.let { runCatching { Wiring.prefs(context).importJson(it) } }
        return added
    }
}
