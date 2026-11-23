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
) {
    val events: Int get() = calendars.sumOf { it.second.series.size }
}

data class BackupCalendar(val name: String, val color: Int, val url: String? = null)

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
                    add(buildJsonObject { put("file", file); put("name", c.title); put("color", c.shownColor) })
                }
            }
            val subList = buildJsonArray {
                for (c in subs) add(buildJsonObject { put("name", c.title); put("color", c.shownColor); put("url", c.remoteId ?: "") })
            }
            zip.putNextEntry(ZipEntry("settings.json"))
            zip.write(prefs.exportJson().toString().toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(buildJsonObject {
                put("format", "wmcalendar-backup"); put("version", 1); put("app", BuildConfig.VERSION_NAME)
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

    /** Reads a backup; null when [bytes] is not one. */
    fun read(bytes: ByteArray, zone: ZoneId = ZoneId.systemDefault()): BackupContents? = runCatching {
        val files = HashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var total = 0L
            while (true) {
                val e = zip.nextEntry ?: break
                if (e.isDirectory) continue
                val data = zip.readBytes()
                total += data.size
                require(total < 200L * 1024 * 1024) { "Too large" }
                files[e.name] = data
            }
        }
        val manifest = Json.parseToJsonElement(String(files["manifest.json"] ?: return null)).jsonObject
        if ((manifest["format"] as? JsonPrimitive)?.contentOrNull != "wmcalendar-backup") return null
        fun cal(o: JsonObject) = BackupCalendar(
            (o["name"] as? JsonPrimitive)?.contentOrNull ?: "", (o["color"] as? JsonPrimitive)?.intOrNull ?: 0xFF1E5BC6.toInt(), (o["url"] as? JsonPrimitive)?.contentOrNull,
        )
        val calendars = (manifest["calendars"] as? JsonArray ?: JsonArray(emptyList())).mapNotNull { el ->
            val o = el.jsonObject
            val file = (o["file"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            val text = files[file]?.let { String(it) } ?: return@mapNotNull null
            cal(o) to IcsCodec.decode(text, zone)
        }
        BackupContents(
            created = (manifest["created"] as? JsonPrimitive)?.contentOrNull?.let { runCatching { Instant.parse(it) }.getOrNull() },
            calendars = calendars,
            subscriptions = (manifest["subscriptions"] as? JsonArray ?: JsonArray(emptyList())).map { cal(it.jsonObject) }.filter { !it.url.isNullOrBlank() },
            settings = files["settings.json"]?.let { String(it) },
        )
    }.getOrNull()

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
                Collection(accountId = store.localAccount(context.getString(com.wasimaster.wmcalendar.R.string.starter_account)), source = SourceKind.LOCAL, name = meta.name, color = meta.color),
                actor = "restore",
            )
            added += store.import(id, cal.series, ImportMode.SKIP_EXISTING, "Restore “${meta.name}”", actor = "restore").first.added
        }
        // Subscriptions are addresses: subscribe again, where there is a network to do it.
        if (!BuildConfig.OFFLINE) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            for (sub in b.subscriptions) {
                val url = sub.url ?: continue
                if (store.collections.value.any { it.key == IcsSubscriptions.key(url) }) continue
                runCatching { IcsSubscriptions.add(store, IcsSubscriptions.probe(OkHttp(), url, ZoneId.systemDefault()), sub.name, sub.color, IcsSubscriptions.DEFAULT_REFRESH, remind = false) }
            }
        }
        if (settings) b.settings?.let { runCatching { Wiring.prefs(context).importJson(it) } }
        return added
    }
}
