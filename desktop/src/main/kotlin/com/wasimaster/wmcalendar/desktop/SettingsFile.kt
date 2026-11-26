package com.wasimaster.wmcalendar.desktop

import com.wasimaster.wmcalendar.shared.KeyValueStore
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * settings.json: the settings as a flat map from key to text, with the phone's key names, shared
 * with the terminal app. Reads come from memory; a write is kept a moment and then written with
 * every other change of that moment, in one atomic replace.
 *
 * The terminal app may write the file too. Before writing, a file changed on disk since it was
 * last read is read again and this app's own changes are laid over it, so a setting changed in
 * the terminal survives a change made here. A file that cannot be read is set aside as
 * settings.json.broken and the app starts from the defaults.
 */
internal class SettingsFile(private val path: Path) : KeyValueStore {
    private val lock = Any()
    private val values = HashMap<String, String>()

    /** Changes not yet written: a null value is a removal. */
    private val dirty = HashMap<String, String?>()
    private var seenModified = -1L
    private var pending: ScheduledFuture<*>? = null
    private val timer = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "wm-settings").apply { isDaemon = true } }

    init {
        synchronized(lock) {
            readDisk(setAsideBroken = true)?.let { values.putAll(it) }
            seenModified = FileIo.modified(path)
        }
    }

    override fun get(key: String): String? = synchronized(lock) { values[key] }

    override fun put(key: String, value: String?) {
        synchronized(lock) {
            if (values[key] == value) return
            if (value == null) values.remove(key) else values[key] = value
            dirty[key] = value
            if (pending == null) pending = timer.schedule(Runnable { flush() }, 400, TimeUnit.MILLISECONDS)
        }
    }

    override fun keys(): Set<String> = synchronized(lock) { values.keys.toSet() }

    /** Writes every change not yet written. Safe from any thread, and at shutdown. */
    fun flush() {
        synchronized(lock) {
            pending?.cancel(false)
            pending = null
            if (dirty.isEmpty()) return
            if (FileIo.modified(path) != seenModified) {
                readDisk(setAsideBroken = false)?.let { disk ->
                    values.clear()
                    values.putAll(disk)
                    for ((key, value) in dirty) if (value == null) values.remove(key) else values[key] = value
                }
            }
            try {
                FileIo.writeAtomic(path, JsonMap.encode(values).toByteArray(Charsets.UTF_8))
                dirty.clear()
            } catch (e: Exception) {
                log("Could not write settings.json: ${e.javaClass.simpleName}")
            }
            seenModified = FileIo.modified(path)
        }
    }

    /**
     * Reads the file again if someone else changed it, and says whether anything was read. Waits
     * while this app has changes of its own to write; [flush] merges them.
     */
    fun reloadIfChanged(): Boolean {
        synchronized(lock) {
            if (dirty.isNotEmpty()) return false
            val modified = FileIo.modified(path)
            if (modified == seenModified) return false
            seenModified = modified
            val disk = readDisk(setAsideBroken = false) ?: return false
            if (disk == values) return false
            values.clear()
            values.putAll(disk)
            return true
        }
    }

    private fun readDisk(setAsideBroken: Boolean): Map<String, String>? {
        if (!Files.exists(path)) return null
        val text = try {
            Files.readString(path)
        } catch (e: Exception) {
            log("Could not read settings.json: ${e.javaClass.simpleName}")
            return null
        }
        val map = JsonMap.parse(text)
        if (map == null && setAsideBroken && text.isNotBlank()) {
            log("settings.json is not a JSON object; set aside as settings.json.broken")
            try {
                Files.copy(path, path.resolveSibling("settings.json.broken"), StandardCopyOption.REPLACE_EXISTING)
            } catch (e: Exception) {
                log("Could not set aside settings.json: ${e.javaClass.simpleName}")
            }
        }
        return map
    }
}
