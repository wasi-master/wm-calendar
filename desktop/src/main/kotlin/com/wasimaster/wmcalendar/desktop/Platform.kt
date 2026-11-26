package com.wasimaster.wmcalendar.desktop

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** The three systems the app is packaged for; anything that is not macOS or Windows is treated as Linux. */
internal enum class Os {
    MAC, WINDOWS, LINUX;

    companion object {
        val current: Os = System.getProperty("os.name").orEmpty().lowercase().let {
            when {
                it.contains("mac") || it.contains("darwin") -> MAC
                it.contains("win") -> WINDOWS
                else -> LINUX
            }
        }
    }
}

/** One line on standard error. Never given a secret, a token or a calendar's contents. */
internal fun log(message: String) {
    System.err.println("[wm-calendar] $message")
}

/**
 * The data folder of MULTIPLATFORM.md, shared with the terminal app. `-Dwmcalendar.dataDir=...`
 * points a development run somewhere else, so it never touches the real calendar.
 */
internal object DataDir {
    fun resolve(): Path {
        val override = System.getProperty("wmcalendar.dataDir")?.takeIf { it.isNotBlank() }
        val home = System.getProperty("user.home")
        val dir = when {
            override != null -> Paths.get(override)
            Os.current == Os.MAC -> Paths.get(home, "Library", "Application Support", "WM Calendar")
            Os.current == Os.WINDOWS -> {
                val appData = System.getenv("APPDATA")?.takeIf { it.isNotBlank() } ?: Paths.get(home, "AppData", "Roaming").toString()
                Paths.get(appData, "WM Calendar")
            }
            else -> {
                // The XDG spec says to ignore a relative XDG_DATA_HOME.
                val xdg = System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() && Paths.get(it).isAbsolute }
                Paths.get(xdg ?: Paths.get(home, ".local", "share").toString(), "wm-calendar")
            }
        }
        Files.createDirectories(dir)
        if (FileIo.posix) {
            try {
                Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwx------"))
            } catch (e: Exception) {
                log("Could not make the data folder private: ${e.javaClass.simpleName}")
            }
        }
        return dir.toAbsolutePath()
    }
}

internal object FileIo {
    val posix: Boolean = FileSystems.getDefault().supportedFileAttributeViews().contains("posix")

    /**
     * Replaces [target] with [bytes] in one step: a temporary file beside it, flushed to disk, then
     * renamed over it, so a crash leaves the old file or the new one and never half of either. The
     * temporary file is made by [Files.createTempFile], which gives it owner-only permissions on
     * POSIX systems; the rename keeps them.
     */
    fun writeAtomic(target: Path, bytes: ByteArray) {
        val dir = target.toAbsolutePath().parent
        Files.createDirectories(dir)
        val tmp = Files.createTempFile(dir, ".${target.fileName}", ".tmp")
        try {
            FileChannel.open(tmp, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING).use { ch ->
                val buffer = ByteBuffer.wrap(bytes)
                while (buffer.hasRemaining()) ch.write(buffer)
                ch.force(true)
            }
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (e: AtomicMoveNotSupportedException) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(tmp)
        }
    }

    fun modified(path: Path): Long = try {
        if (Files.exists(path)) Files.getLastModifiedTime(path).toMillis() else -1L
    } catch (e: IOException) {
        -1L
    }
}

/** A flat JSON object of strings: settings.json, secrets.json and the window file. */
internal object JsonMap {
    private val pretty = Json { prettyPrint = true }

    /** Null when [text] is not a JSON object. Values that are not strings are kept as their text. */
    fun parse(text: String): Map<String, String>? {
        val element = try {
            Json.parseToJsonElement(text)
        } catch (e: Exception) {
            return null
        }
        val obj = element as? JsonObject ?: return null
        val out = LinkedHashMap<String, String>()
        for ((key, value) in obj) {
            if (value is JsonPrimitive && value != JsonNull) out[key] = value.content
        }
        return out
    }

    fun encode(map: Map<String, String>): String {
        val obj = JsonObject(map.toSortedMap().mapValues { JsonPrimitive(it.value) })
        return pretty.encodeToString(JsonElement.serializer(), obj) + "\n"
    }
}

/** What a finished command printed and how it ended. */
internal class ProcResult(val exit: Int, val stdout: String)

/** Small helpers for the system tools the app talks to (security, secret-tool, notify-send, osascript). */
internal object Proc {
    fun onPath(name: String): Boolean =
        System.getenv("PATH").orEmpty().split(File.pathSeparator).any { it.isNotEmpty() && File(it, name).canExecute() }

    /**
     * Runs [command] with [input] on its standard input, and waits up to [timeoutSeconds]. Null when it
     * could not start or did not finish in time. Standard error is discarded, so nothing a tool
     * says about a secret reaches a log.
     */
    fun run(command: List<String>, input: ByteArray? = null, timeoutSeconds: Long = 15): ProcResult? {
        val process = try {
            ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        } catch (e: IOException) {
            return null
        }
        val out = ByteArrayOutputStream()
        val reader = thread(isDaemon = true, name = "wm-proc-out") {
            try {
                process.inputStream.use { it.copyTo(out) }
            } catch (e: IOException) {
                // The process ended; what was read so far is kept.
            }
        }
        try {
            process.outputStream.use { stream -> if (input != null) stream.write(input) }
        } catch (e: IOException) {
            // The tool closed its input early; its exit code says whether that mattered.
        }
        if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            return null
        }
        reader.join(2000)
        val text = out.toString(Charsets.UTF_8)
        return ProcResult(process.exitValue(), text)
    }

    /** Starts [command] and forgets it, for a notification shown with nothing to read back. */
    fun fire(command: List<String>) {
        thread(isDaemon = true, name = "wm-proc") { run(command, timeoutSeconds = 30) }
    }
}
