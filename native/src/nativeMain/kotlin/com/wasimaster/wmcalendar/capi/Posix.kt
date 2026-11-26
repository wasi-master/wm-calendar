package com.wasimaster.wmcalendar.capi

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import platform.posix.F_OK
import platform.posix.O_CREAT
import platform.posix.O_TRUNC
import platform.posix.O_WRONLY
import platform.posix.access
import platform.posix.close
import platform.posix.fchmod
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fputs
import platform.posix.fread
import platform.posix.fsync
import platform.posix.getenv
import platform.posix.getpid
import platform.posix.malloc
import platform.posix.memcpy
import platform.posix.mkdir
import platform.posix.open
import platform.posix.pclose
import platform.posix.popen
import platform.posix.rename
import platform.posix.unlink
import platform.posix.write

/** Strings handed across the C boundary: malloc'd copies the caller frees with wmcal_free. */
internal object CStrings {
    /** [s] as a NUL-terminated UTF-8 copy on the C heap, or null when there is no memory. */
    fun out(s: String): CPointer<ByteVar>? {
        val bytes = s.encodeToByteArray()
        val p = malloc((bytes.size + 1).convert())?.reinterpret<ByteVar>() ?: return null
        if (bytes.isNotEmpty()) bytes.usePinned { pin -> memcpy(p, pin.addressOf(0), bytes.size.convert()) }
        p[bytes.size] = 0.toByte()
        return p
    }
}

/** The few file operations the core needs, over POSIX: no java.io in a native binary. */
internal object Files {
    private const val CHUNK = 64 * 1024

    fun exists(path: String): Boolean = access(path, F_OK) == 0

    fun readBytes(path: String): ByteArray? {
        val f = fopen(path, "rb") ?: return null
        try {
            val chunks = ArrayList<ByteArray>()
            var total = 0
            val buf = ByteArray(CHUNK)
            while (true) {
                val n = buf.usePinned { pin -> fread(pin.addressOf(0), 1.convert(), buf.size.convert(), f) }.toInt()
                if (n <= 0) break
                chunks += buf.copyOf(n)
                total += n
            }
            val out = ByteArray(total)
            var at = 0
            for (c in chunks) {
                c.copyInto(out, at)
                at += c.size
            }
            return out
        } finally {
            fclose(f)
        }
    }

    fun readText(path: String): String? = readBytes(path)?.decodeToString()

    /**
     * Writes [bytes] to [path] through a temporary file and a rename, so a reader (the desktop
     * app, say) never sees half a file. [mode] is the file's permission bits (0600 for secrets).
     */
    fun writeBytes(path: String, bytes: ByteArray, mode: Int = 0x1A4): Boolean {
        val tmp = "$path.tmp${getpid()}"
        val fd = open(tmp, O_WRONLY or O_CREAT or O_TRUNC, mode)
        if (fd < 0) return false
        var ok = true
        try {
            // open() applies the umask; the bits asked for are set again here.
            fchmod(fd, mode.convert())
            if (bytes.isNotEmpty()) bytes.usePinned { pin ->
                var off = 0
                while (off < bytes.size) {
                    val n = write(fd, pin.addressOf(off), (bytes.size - off).convert()).toInt()
                    if (n <= 0) { ok = false; break }
                    off += n
                }
            }
            if (ok) fsync(fd)
        } finally {
            close(fd)
        }
        if (!ok || rename(tmp, path) != 0) {
            unlink(tmp)
            return false
        }
        return true
    }

    fun writeText(path: String, text: String, mode: Int = 0x1A4): Boolean = writeBytes(path, text.encodeToByteArray(), mode)

    /** Makes [path] if it is missing (one level; the terminal app makes the parents). */
    fun ensureDir(path: String) {
        if (!exists(path)) mkdir(path, 0x1C0.convert())
    }

    fun env(name: String): String? = getenv(name)?.toKString()?.takeIf { it.isNotEmpty() }
}

/** Running a helper program (the keychain tools) through the shell, with arguments quoted. */
internal object Shell {
    /** [s] as one shell word: single quotes, with any single quote inside closed, escaped and reopened. */
    fun quote(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    /** Runs [command] and returns its exit status (0 is success) and what it printed. */
    fun capture(command: String): Pair<Int, String> {
        val fp = popen(command, "r") ?: return -1 to ""
        val chunks = ArrayList<ByteArray>()
        var total = 0
        val buf = ByteArray(4096)
        while (true) {
            val n = buf.usePinned { pin -> fread(pin.addressOf(0), 1.convert(), buf.size.convert(), fp) }.toInt()
            if (n <= 0) break
            chunks += buf.copyOf(n)
            total += n
        }
        val status = pclose(fp)
        val out = ByteArray(total)
        var at = 0
        for (c in chunks) {
            c.copyInto(out, at)
            at += c.size
        }
        return status to out.decodeToString()
    }

    /** Runs [command] with [input] on its standard input; returns its exit status. */
    fun feed(command: String, input: String): Int {
        val fp = popen(command, "w") ?: return -1
        fputs(input, fp)
        return pclose(fp)
    }
}
