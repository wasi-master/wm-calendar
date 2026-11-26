package com.wasimaster.wmcalendar.desktop

import com.wasimaster.wmcalendar.shared.SecretStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path

/**
 * Passwords and sign-in tokens, where MULTIPLATFORM.md says the desktop and the terminal app keep
 * them: the macOS Keychain (service "WM Calendar"), the Secret Service on Linux through
 * secret-tool (attributes app = wm-calendar, name = the secret's name), a DPAPI-encrypted
 * secrets.dat on Windows. When the system's store fails or is missing, the secret goes in
 * secrets.json with owner-only permissions instead, and a read looks there after the system's
 * store. Nothing here logs a value.
 */
internal class DesktopSecrets(dataDir: Path) : SecretStore {
    private val mutex = Mutex()
    private val plain = PlainSecretFile(dataDir.resolve("secrets.json"))
    private val system: SystemSecrets? = when (Os.current) {
        Os.MAC -> Keychain
        Os.LINUX -> if (Proc.onPath("secret-tool")) SecretTool else null
        Os.WINDOWS -> DpapiFile(dataDir.resolve("secrets.dat"))
    }

    override suspend fun get(name: String): String? = withContext(Dispatchers.IO) {
        mutex.withLock {
            system?.get(name) ?: plain.get(name)
        }
    }

    override suspend fun put(name: String, value: String?) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val sys = system
                if (value == null) {
                    sys?.delete(name)
                    plain.put(name, null)
                } else if (sys != null && sys.put(name, value)) {
                    // Kept by the system now; drop any older copy from the fallback file.
                    plain.put(name, null)
                } else {
                    // An older copy in the system's store would be read first, so it goes.
                    sys?.delete(name)
                    plain.put(name, value)
                }
            }
        }
    }
}

/** A platform's secret store. Each call blocks; [DesktopSecrets] runs them off the UI thread, one at a time. */
private interface SystemSecrets {
    fun get(name: String): String?

    /** False when the value could not be kept, so it goes to the fallback file. */
    fun put(name: String, value: String): Boolean

    fun delete(name: String)
}

private const val SERVICE = "WM Calendar"

/**
 * The login keychain through /usr/bin/security. A value is never put on a command line, where
 * any process could read it: it goes to `security -i` on standard input, as hex (-X), and is read
 * back once to make sure it landed.
 */
private object Keychain : SystemSecrets {
    private const val TOOL = "/usr/bin/security"

    override fun get(name: String): String? {
        val r = Proc.run(listOf(TOOL, "find-generic-password", "-s", SERVICE, "-a", name, "-w"), timeoutSeconds = 60) ?: return null
        // 44 is "item not found".
        if (r.exit != 0) return null
        return r.stdout.removeSuffix("\n")
    }

    override fun put(name: String, value: String): Boolean {
        // The interactive mode splits its line on spaces and quotes, so a name has to be plain.
        if (name.any { it == '"' || it == '\\' || it == '\n' || it == '\r' }) return false
        val hex = value.toByteArray(Charsets.UTF_8).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        val line = "add-generic-password -U -s \"$SERVICE\" -a \"$name\" -l \"$SERVICE\" -X $hex\n"
        Proc.run(listOf(TOOL, "-i"), input = line.toByteArray(Charsets.UTF_8), timeoutSeconds = 60) ?: return false
        return get(name) == value
    }

    override fun delete(name: String) {
        Proc.run(listOf(TOOL, "delete-generic-password", "-s", SERVICE, "-a", name), timeoutSeconds = 60)
    }
}

/** The Secret Service (GNOME Keyring, KWallet) through secret-tool, which reads a value from standard input. */
private object SecretTool : SystemSecrets {
    override fun get(name: String): String? {
        val r = Proc.run(listOf("secret-tool", "lookup", "app", "wm-calendar", "name", name), timeoutSeconds = 60) ?: return null
        // Exit 1 with nothing printed: not found, or no Secret Service running.
        if (r.exit != 0 || r.stdout.isEmpty()) return null
        return r.stdout
    }

    override fun put(name: String, value: String): Boolean {
        val r = Proc.run(
            listOf("secret-tool", "store", "--label=$SERVICE: $name", "app", "wm-calendar", "name", name),
            input = value.toByteArray(Charsets.UTF_8),
            timeoutSeconds = 120,
        ) ?: return false
        return r.exit == 0
    }

    override fun delete(name: String) {
        Proc.run(listOf("secret-tool", "clear", "app", "wm-calendar", "name", name), timeoutSeconds = 60)
    }
}

/**
 * secrets.dat on Windows: the whole map as JSON, encrypted with DPAPI under the person's Windows
 * account, so another account on the machine (or the file copied elsewhere) cannot read it.
 */
private class DpapiFile(private val path: Path) : SystemSecrets {
    private fun read(): MutableMap<String, String>? {
        if (!Files.exists(path)) return LinkedHashMap()
        return try {
            val clear = com.sun.jna.platform.win32.Crypt32Util.cryptUnprotectData(Files.readAllBytes(path))
            JsonMap.parse(String(clear, Charsets.UTF_8))?.toMutableMap()
        } catch (e: Throwable) {
            log("Could not read secrets.dat: ${e.javaClass.simpleName}")
            null
        }
    }

    private fun write(map: Map<String, String>): Boolean = try {
        val sealed = com.sun.jna.platform.win32.Crypt32Util.cryptProtectData(JsonMap.encode(map).toByteArray(Charsets.UTF_8))
        FileIo.writeAtomic(path, sealed)
        true
    } catch (e: Throwable) {
        log("Could not write secrets.dat: ${e.javaClass.simpleName}")
        false
    }

    override fun get(name: String): String? = read()?.get(name)

    override fun put(name: String, value: String): Boolean {
        // An unreadable file is left alone rather than replaced by a map holding one secret.
        val map = read() ?: return false
        map[name] = value
        return write(map)
    }

    override fun delete(name: String) {
        val map = read() ?: return
        if (map.remove(name) != null) write(map)
    }
}

/** secrets.json, the last resort: plain JSON, readable by the owner alone. */
private class PlainSecretFile(private val path: Path) {
    fun get(name: String): String? = read()[name]

    fun put(name: String, value: String?) {
        if (value == null && !Files.exists(path)) return
        val map = read()
        val changed = if (value == null) map.remove(name) != null else map.put(name, value) != value
        if (!changed) return
        try {
            if (map.isEmpty()) Files.deleteIfExists(path)
            else FileIo.writeAtomic(path, JsonMap.encode(map).toByteArray(Charsets.UTF_8))
        } catch (e: Exception) {
            log("Could not write secrets.json: ${e.javaClass.simpleName}")
        }
    }

    private fun read(): MutableMap<String, String> {
        if (!Files.exists(path)) return LinkedHashMap()
        return try {
            JsonMap.parse(Files.readString(path))?.toMutableMap() ?: LinkedHashMap()
        } catch (e: Exception) {
            LinkedHashMap()
        }
    }
}
