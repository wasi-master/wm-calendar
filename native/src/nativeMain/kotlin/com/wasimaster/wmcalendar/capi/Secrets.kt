package com.wasimaster.wmcalendar.capi

import com.wasimaster.wmcalendar.engine.platform.ReentrantLock
import com.wasimaster.wmcalendar.engine.platform.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import platform.posix.X_OK
import platform.posix.access
import kotlin.native.OsFamily
import kotlin.native.Platform

/**
 * Passwords and sign-in tokens, where the desktop app keeps them (MULTIPLATFORM.md): the macOS
 * Keychain under service `WM Calendar`, the Secret Service on Linux (`secret-tool`, attribute
 * `app` = `wm-calendar`, the secret's name in attribute `name`), and otherwise secrets.json in
 * the data folder, readable by its owner only. Names follow the phone's: `dav:<account id>`,
 * `oauth:<account id>`.
 *
 * The tools are run through the shell with every argument quoted. A secret itself never goes
 * on a command line where the tool can take it on standard input: `secret-tool store` reads it
 * there, and `security -i` reads its whole command there, the password in hex.
 */
internal class Secrets(dataDir: String) {
    private enum class Backend { KEYCHAIN, SECRET_SERVICE, FILE }

    private val file = "$dataDir/secrets.json"
    private val lock = ReentrantLock()

    private val backend: Backend = when {
        Platform.osFamily == OsFamily.MACOSX && access(SECURITY, X_OK) == 0 -> Backend.KEYCHAIN
        Platform.osFamily == OsFamily.LINUX && Shell.capture("command -v secret-tool 2>/dev/null").first == 0 -> Backend.SECRET_SERVICE
        else -> Backend.FILE
    }

    /** Where secrets go, for `status`. */
    val where: String get() = backend.name.lowercase()

    fun get(name: String): String? = lock.withLock {
        val kept = when (backend) {
            Backend.KEYCHAIN -> Shell.capture("$SECURITY find-generic-password -s ${Shell.quote(SERVICE)} -a ${Shell.quote(name)} -w 2>/dev/null")
                .takeIf { it.first == 0 }?.second?.removeSuffix("\n")
            Backend.SECRET_SERVICE -> Shell.capture("secret-tool lookup app ${Shell.quote(APP)} name ${Shell.quote(name)} 2>/dev/null")
                .takeIf { it.first == 0 }?.second?.removeSuffix("\n")
            Backend.FILE -> null
        }
        // Kept in the file when the keychain would not take it (no Secret Service running).
        kept?.takeIf { it.isNotEmpty() } ?: readFile()[name]
    }

    /** Keeps [value] under [name]; null deletes it. False when it could not be kept anywhere. */
    fun put(name: String, value: String?): Boolean = lock.withLock {
        val inFile = readFile()
        if (value == null) {
            val gone = when (backend) {
                Backend.KEYCHAIN -> keychainDelete(name)
                Backend.SECRET_SERVICE -> {
                    Shell.capture("secret-tool clear app ${Shell.quote(APP)} name ${Shell.quote(name)} >/dev/null 2>&1")
                    Shell.capture("secret-tool lookup app ${Shell.quote(APP)} name ${Shell.quote(name)} 2>/dev/null").first != 0
                }
                Backend.FILE -> true
            }
            val fileGone = if (name in inFile) writeFile(inFile - name) else true
            gone && fileGone
        } else {
            val kept = when (backend) {
                Backend.KEYCHAIN -> keychainPut(name, value)
                Backend.SECRET_SERVICE -> Shell.feed(
                    "secret-tool store --label=${Shell.quote("$SERVICE: $name")} app ${Shell.quote(APP)} name ${Shell.quote(name)} >/dev/null 2>&1", value,
                ) == 0
                Backend.FILE -> false
            }
            if (kept) {
                // Kept safely: a copy left in the file from before is taken out.
                if (name in inFile) writeFile(inFile - name)
                true
            } else {
                writeFile(inFile + (name to value))
            }
        }
    }

    private fun keychainPut(name: String, value: String): Boolean {
        val hex = value.encodeToByteArray().joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
        // The command on standard input, so the password is not in the process list.
        val line = "add-generic-password -U -s \"$SERVICE\" -a \"${name.replace("\"", "")}\" -X $hex\n"
        Shell.feed("$SECURITY -q -i >/dev/null 2>&1", line)
        if (keychainRead(name) == value) return true
        // An older `security` that reads quoted words differently: the same call as arguments.
        val status = Shell.capture("$SECURITY add-generic-password -U -s ${Shell.quote(SERVICE)} -a ${Shell.quote(name)} -X $hex >/dev/null 2>&1").first
        return status == 0 && keychainRead(name) == value
    }

    private fun keychainRead(name: String): String? =
        Shell.capture("$SECURITY find-generic-password -s ${Shell.quote(SERVICE)} -a ${Shell.quote(name)} -w 2>/dev/null")
            .takeIf { it.first == 0 }?.second?.removeSuffix("\n")

    private fun keychainDelete(name: String): Boolean {
        Shell.capture("$SECURITY delete-generic-password -s ${Shell.quote(SERVICE)} -a ${Shell.quote(name)} >/dev/null 2>&1")
        return keychainRead(name) == null
    }

    private fun readFile(): Map<String, String> {
        val text = Files.readText(file) ?: return emptyMap()
        val o = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return emptyMap()
        return o.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.content?.let { k to it } }.toMap()
    }

    private fun writeFile(values: Map<String, String>): Boolean {
        if (values.isEmpty() && !Files.exists(file)) return true
        return Files.writeText(file, JsonObject(values.mapValues { JsonPrimitive(it.value) }).toString(), mode = 0x180)
    }

    companion object {
        private const val SECURITY = "/usr/bin/security"
        const val SERVICE = "WM Calendar"
        const val APP = "wm-calendar"
    }
}
