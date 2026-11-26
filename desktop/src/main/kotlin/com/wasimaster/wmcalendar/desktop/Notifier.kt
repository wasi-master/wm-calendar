package com.wasimaster.wmcalendar.desktop

import androidx.compose.ui.window.Notification
import androidx.compose.ui.window.TrayState
import com.wasimaster.wmcalendar.shared.Notice
import com.wasimaster.wmcalendar.shared.NoticeAction
import kotlinx.coroutines.flow.MutableSharedFlow
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.concurrent.thread

/**
 * Shows the shared app's notices with what each system offers without native code:
 *
 * - macOS: `osascript`'s display notification. It has no buttons, and a click opens Script
 *   Editor rather than this app, so no [NoticeAction] comes back.
 * - Linux: `notify-send`. Where it knows --action and --wait (libnotify 0.7.10 and later), the
 *   notice carries its buttons and a click on it or on a button comes back as a [NoticeAction].
 * - Windows, and Linux without notify-send: the tray icon's balloon. A click on it reaches the
 *   tray's action, which [onTrayAction] turns into a press on the last notice shown.
 */
internal class Notifier(
    private val dataDir: Path,
    private val tray: TrayState,
    private val actions: MutableSharedFlow<NoticeAction>,
    private val bringToFront: () -> Unit,
) {
    private val notifySend = Os.current == Os.LINUX && Proc.onPath("notify-send")
    private val canAct: Boolean by lazy {
        notifySend && (Proc.run(listOf("notify-send", "--help"), timeoutSeconds = 5)?.stdout?.let {
            it.contains("--action") && it.contains("--wait") && it.contains("--print-id")
        } ?: false)
    }

    private val lock = Any()

    /** notify-send's id for each notice, so a new version replaces the old one. */
    private val linuxIds = HashMap<String, String>()

    /** The notify-send waiting on each notice's buttons. */
    private val waiting = HashMap<String, Process>()

    @Volatile
    private var lastBalloon: Pair<String, Long>? = null

    private val iconPath: String? by lazy { extractIcon() }

    fun show(notice: Notice) {
        when {
            Os.current == Os.MAC -> mac(notice)
            notifySend -> linux(notice)
            else -> balloon(notice)
        }
    }

    fun cancel(id: String) {
        val linuxId = synchronized(lock) {
            waiting.remove(id)?.destroy()
            linuxIds.remove(id)
        }
        if (linuxId != null && Proc.onPath("gdbus")) {
            Proc.fire(
                listOf(
                    "gdbus", "call", "--session",
                    "--dest", "org.freedesktop.Notifications",
                    "--object-path", "/org/freedesktop/Notifications",
                    "--method", "org.freedesktop.Notifications.CloseNotification", linuxId,
                ),
            )
        }
        if (lastBalloon?.first == id) lastBalloon = null
    }

    /** The tray icon was pressed: a balloon pressed within the last two minutes counts as pressing its notice. */
    fun onTrayAction() {
        val last = lastBalloon ?: return
        lastBalloon = null
        if (System.currentTimeMillis() - last.second < 120_000) emit(NoticeAction(last.first, null))
    }

    /** The shell's own notes ("desktop:...") are not the shared app's notices, so presses on them stay here. */
    private fun emit(action: NoticeAction) {
        if (!action.noticeId.startsWith("desktop:")) actions.tryEmit(action)
    }

    fun close() {
        synchronized(lock) {
            waiting.values.forEach { it.destroy() }
            waiting.clear()
        }
    }

    private fun mac(notice: Notice) {
        val script = buildString {
            append("display notification ")
            append(appleScriptString(notice.body))
            append(" with title ")
            append(appleScriptString(notice.title.ifBlank { "WM Calendar" }))
            if (!notice.silent) append(" sound name \"Glass\"")
        }
        Proc.fire(listOf("/usr/bin/osascript", "-e", script))
    }

    private fun linux(notice: Notice) {
        val command = mutableListOf("notify-send", "--app-name=WM Calendar")
        iconPath?.let { command += "--icon=$it" }
        if (notice.urgent) command += "--urgency=critical"
        if (notice.silent) command += "--hint=boolean:suppress-sound:true"
        val replace = synchronized(lock) {
            // The old notify-send would report this notice's buttons too; only the newest one listens.
            waiting.remove(notice.id)?.destroy()
            linuxIds[notice.id]
        }
        if (!canAct) {
            command += listOf("--", notice.title, notice.body)
            Proc.fire(command)
            return
        }
        if (replace != null) command += "--replace-id=$replace"
        command += "--print-id"
        command += "--wait"
        command += "--action=default=Open"
        for (button in notice.buttons) {
            if ('=' !in button.id) command += "--action=${button.id}=${button.label}"
        }
        command += listOf("--", notice.title, notice.body)
        thread(isDaemon = true, name = "wm-notify") { waitForLinux(notice.id, command) }
    }

    private fun waitForLinux(noticeId: String, command: List<String>) {
        val process = try {
            ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        } catch (e: IOException) {
            return
        }
        synchronized(lock) { waiting[noticeId] = process }
        try {
            process.inputStream.bufferedReader().useLines { lines ->
                var first = true
                for (raw in lines) {
                    val line = raw.trim()
                    if (line.isEmpty()) continue
                    if (first && line.all { it.isDigit() }) {
                        synchronized(lock) { linuxIds[noticeId] = line }
                        first = false
                        continue
                    }
                    first = false
                    if (line == "default") {
                        bringToFront()
                        emit(NoticeAction(noticeId, null))
                    } else {
                        emit(NoticeAction(noticeId, line))
                    }
                }
            }
        } catch (e: IOException) {
            // Destroyed because a newer version of the notice replaced it, or the app is closing.
        } finally {
            synchronized(lock) { if (waiting[noticeId] === process) waiting.remove(noticeId) }
        }
    }

    private fun balloon(notice: Notice) {
        lastBalloon = notice.id to System.currentTimeMillis()
        val type = if (notice.urgent) Notification.Type.Warning else Notification.Type.Info
        tray.sendNotification(Notification(notice.title, notice.body, type))
    }

    /** The app icon as a file, for notify-send, which takes a path. */
    private fun extractIcon(): String? = try {
        val target = dataDir.resolve("notification-icon.png")
        if (!Files.exists(target)) {
            val bytes = Notifier::class.java.getResourceAsStream("/icon/wm-calendar-256.png")?.use { it.readBytes() }
            if (bytes != null) FileIo.writeAtomic(target, bytes)
        }
        if (Files.exists(target)) target.toString() else null
    } catch (e: Exception) {
        null
    }

    private fun appleScriptString(text: String): String {
        val flat = text.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ')
        return "\"" + flat.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    }
}
