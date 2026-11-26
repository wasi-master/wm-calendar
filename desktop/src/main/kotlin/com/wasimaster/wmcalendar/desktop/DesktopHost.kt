package com.wasimaster.wmcalendar.desktop

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.window.TrayState
import com.wasimaster.wmcalendar.data.Sql
import com.wasimaster.wmcalendar.shared.Host
import com.wasimaster.wmcalendar.shared.HostKind
import com.wasimaster.wmcalendar.shared.Incoming
import com.wasimaster.wmcalendar.shared.KeyValueStore
import com.wasimaster.wmcalendar.shared.Notice
import com.wasimaster.wmcalendar.shared.NoticeAction
import com.wasimaster.wmcalendar.shared.OAuthService
import com.wasimaster.wmcalendar.shared.OpenRequest
import com.wasimaster.wmcalendar.shared.PickedFile
import com.wasimaster.wmcalendar.shared.RedirectSession
import com.wasimaster.wmcalendar.shared.SecretStore
import com.wasimaster.wmcalendar.sqlite.SqliteSql
import com.wasimaster.wmcalendar.sqlite.openCalendarDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import java.io.FilenameFilter
import java.io.IOException
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.concurrent.thread

/**
 * The window, its visibility and the way out, shared by main, the host and the menus. Every
 * member may be used from any thread.
 */
internal class Shell {
    /** Whether the window is on screen; false while the app lives in the tray. */
    val shown = mutableStateOf(true)

    /** Each value asks the window to come to the front; the window's own effect does it on the UI thread. */
    val frontRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    @Volatile
    var window: ComposeWindow? = null

    /** Ends the Compose application; set once it is running. */
    @Volatile
    var exit: (() -> Unit)? = null

    @Volatile
    var exitRequested = false
        private set

    fun show() {
        shown.value = true
        frontRequests.tryEmit(Unit)
    }

    fun requestExit() {
        exitRequested = true
        exit?.invoke()
    }
}

/** [Host] for the desktop: files in the data folder, the system's keychain, tray and browser. */
internal class DesktopHost(
    private val dataDir: Path,
    private val shell: Shell,
    trayState: TrayState,
) : Host {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val settings = SettingsFile(dataDir.resolve("settings.json"))
    private val incomingChannel = Channel<Incoming>(Channel.UNLIMITED)
    private val external = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val actions = MutableSharedFlow<NoticeAction>(extraBufferCapacity = 32, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val notifier = Notifier(dataDir, trayState, actions) { bringToFront() }

    @Volatile
    private var database: SqliteSql? = null

    override val kind = HostKind.DESKTOP
    override val appVersion: String = BuildConfig.VERSION
    override val keyValue: KeyValueStore get() = settings
    override val secrets: SecretStore = DesktopSecrets(dataDir)
    override val externalChanges: Flow<Unit> = external.asSharedFlow()
    override val noticeActions: Flow<NoticeAction> = actions.asSharedFlow()
    override val incoming: Flow<Incoming> = incomingChannel.receiveAsFlow()

    // networkUrl and canReachAnyServer keep the interface's defaults: the desktop reaches any server.

    override suspend fun openDatabase(): Sql {
        val sql = withContext(Dispatchers.IO) { openCalendarDatabase(dataDir.resolve("calendar.db").toString()) }
        database = sql
        watchDatabase(sql)
        return sql
    }

    /**
     * Polls PRAGMA data_version every two seconds. It counts commits by other connections only
     * (the terminal app), so this app's own writes do not show here. The first change is passed
     * on at once and later ones at most every five seconds, so a long import in the terminal
     * makes a few reloads rather than one per poll.
     */
    private fun watchDatabase(sql: SqliteSql) {
        scope.launch {
            var last: Any? = try {
                sql.dataVersion()
            } catch (e: Exception) {
                null
            }
            var lastEmit = 0L
            var owed = false
            while (isActive) {
                delay(2000)
                val version: Any? = try {
                    sql.dataVersion()
                } catch (e: Exception) {
                    continue
                }
                val now = System.currentTimeMillis()
                if (version != last) {
                    last = version
                    owed = true
                }
                if (owed && now - lastEmit >= 5000) {
                    external.tryEmit(Unit)
                    lastEmit = now
                    owed = false
                }
            }
        }
    }

    /** Calls [onChange] on the UI thread when the terminal app (or a person with an editor) changes settings.json. */
    fun watchSettings(onChange: () -> Unit) {
        scope.launch {
            while (isActive) {
                delay(2000)
                if (settings.reloadIfChanged()) withContext(Dispatchers.Swing) { onChange() }
            }
        }
    }

    override suspend fun openFiles(request: OpenRequest): List<PickedFile> {
        val chosen: List<File> = withContext(Dispatchers.Swing) {
            val dialog = FileDialog(shell.window, request.title, FileDialog.LOAD)
            dialog.isMultipleMode = request.multiple
            val extensions = request.extensions.map { it.lowercase().removePrefix(".") }.filter { it.isNotEmpty() }
            if (extensions.isNotEmpty()) {
                // Honoured on macOS and Linux; Windows filters on the pattern in the file field instead.
                dialog.filenameFilter = FilenameFilter { _, name -> extensions.any { name.lowercase().endsWith(".$it") } }
                if (Os.current == Os.WINDOWS) dialog.file = extensions.joinToString(";") { "*.$it" }
            }
            dialog.isVisible = true
            dialog.files.toList()
        }
        return withContext(Dispatchers.IO) {
            chosen.mapNotNull { file ->
                try {
                    PickedFile(file.name, Files.readAllBytes(file.toPath()), mimeTypeOf(file.name))
                } catch (e: IOException) {
                    log("Could not read a picked file: ${e.javaClass.simpleName}")
                    null
                }
            }
        }
    }

    override suspend fun saveFile(suggestedName: String, mimeType: String, bytes: ByteArray): Boolean {
        val target: File = withContext(Dispatchers.Swing) {
            val dialog = FileDialog(shell.window, "Save", FileDialog.SAVE)
            dialog.file = suggestedName
            dialog.isVisible = true
            val name = dialog.file
            val dir = dialog.directory
            if (name == null || dir == null) null else File(dir, name)
        } ?: return false
        return withContext(Dispatchers.IO) {
            try {
                Files.write(target.toPath(), bytes)
                true
            } catch (e: IOException) {
                log("Could not save a file: ${e.javaClass.simpleName}")
                false
            }
        }
    }

    override fun openUrl(url: String) {
        // Desktop.browse can block for a while on Linux, so it never runs on the UI thread.
        thread(isDaemon = true, name = "wm-browse") {
            val opened = try {
                if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                    Desktop.getDesktop().browse(URI(url))
                    true
                } else {
                    false
                }
            } catch (e: Exception) {
                false
            }
            if (!opened) {
                val command = when (Os.current) {
                    Os.MAC -> listOf("/usr/bin/open", url)
                    Os.WINDOWS -> listOf("rundll32", "url.dll,FileProtocolHandler", url)
                    Os.LINUX -> listOf("xdg-open", url)
                }
                if (Proc.run(command, timeoutSeconds = 20)?.exit != 0) log("Could not open a link in the browser")
            }
        }
    }

    override fun copyText(text: String) {
        try {
            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
        } catch (e: Exception) {
            log("Could not copy to the clipboard: ${e.javaClass.simpleName}")
        }
    }

    override suspend fun requestNotifications(): Boolean = true

    override fun notify(notice: Notice) {
        notifier.show(notice)
    }

    override fun cancelNotice(id: String) {
        notifier.cancel(id)
    }

    /** A note from the shell itself (the first close to the tray), shown as a notice is. */
    fun note(title: String, body: String) {
        notifier.show(Notice(id = "desktop:note", title = title, body = body, silent = true))
    }

    /** The tray icon was pressed (or, on Windows, its balloon). */
    fun onTrayAction() {
        bringToFront()
        notifier.onTrayAction()
    }

    override suspend fun beginRedirect(service: OAuthService): RedirectSession? = withContext(Dispatchers.IO) {
        try {
            LoopbackRedirect(openUrl = { openUrl(it) }, onReturn = { bringToFront() })
        } catch (e: IOException) {
            log("No loopback port for sign-in: ${e.javaClass.simpleName}")
            null
        }
    }

    override fun oauthClientId(service: OAuthService): String? = when (service) {
        OAuthService.GOOGLE -> BuildConfig.GOOGLE_DESKTOP_CLIENT_ID
        OAuthService.MICROSOFT -> BuildConfig.MS_CLIENT_ID
    }.takeIf { it.isNotBlank() }

    // Google's "Desktop app" clients send their secret with every token request; Microsoft's public client has none.
    override fun oauthClientSecret(service: OAuthService): String? = when (service) {
        OAuthService.GOOGLE -> BuildConfig.GOOGLE_DESKTOP_CLIENT_SECRET.takeIf { it.isNotBlank() }
        OAuthService.MICROSOFT -> null
    }

    override suspend fun readImageText(file: PickedFile): String? = null

    override fun bringToFront() {
        shell.show()
        if (Os.current == Os.MAC) {
            try {
                val desktop = Desktop.getDesktop()
                if (desktop.isSupported(Desktop.Action.APP_REQUEST_FOREGROUND)) desktop.requestForeground(true)
            } catch (e: Exception) {
                // The window still comes up, behind the app in front.
            }
        }
    }

    override fun quit() {
        shell.requestExit()
    }

    /**
     * Arguments from this launch or a later one: .ics (or any) file paths and file: URIs become
     * [Incoming.File], webcal:, webcals:, http: and https: addresses [Incoming.Subscribe], and
     * `--quick-add <text>` (or `--quick-add=<text>`) [Incoming.QuickAdd]. Anything else is ignored.
     */
    fun receive(args: List<String>) {
        if (args.isEmpty()) return
        scope.launch {
            var i = 0
            while (i < args.size) {
                val arg = args[i]
                when {
                    arg == "--quick-add" && i + 1 < args.size -> {
                        incomingChannel.trySend(Incoming.QuickAdd(args[i + 1]))
                        i++
                    }
                    arg.startsWith("--quick-add=") -> incomingChannel.trySend(Incoming.QuickAdd(arg.removePrefix("--quick-add=")))
                    else -> incomingFor(arg)?.let { incomingChannel.trySend(it) }
                }
                i++
            }
        }
    }

    /** Files the system asked the app to open (macOS's open-file event). */
    fun receiveFiles(files: List<File>) {
        receive(files.map { it.absolutePath })
    }

    private fun incomingFor(arg: String): Incoming? {
        val lower = arg.lowercase()
        return when {
            arg.startsWith("-") -> null
            lower.startsWith("webcal:") || lower.startsWith("webcals:") || lower.startsWith("http://") || lower.startsWith("https://") ->
                Incoming.Subscribe(arg)
            lower.startsWith("file:") -> try {
                readIncoming(Paths.get(URI(arg)))
            } catch (e: Exception) {
                null
            }
            else -> try {
                readIncoming(Paths.get(arg))
            } catch (e: Exception) {
                null
            }
        }
    }

    private fun readIncoming(path: Path): Incoming? {
        if (!Files.isRegularFile(path)) return null
        if (Files.size(path) > MAX_INCOMING_BYTES) {
            log("A file passed to the app is over 64 MB and was left alone")
            return null
        }
        val name = path.fileName.toString()
        return Incoming.File(PickedFile(name, Files.readAllBytes(path), mimeTypeOf(name)))
    }

    /** Writes what is pending and closes the database. Called once, as the app ends. */
    fun close() {
        scope.cancel()
        settings.flush()
        notifier.close()
        // Closing checkpoints the WAL; the system closes the file with the process either way.
        val db = database
        database = null
        if (db != null) {
            try {
                db.close()
            } catch (e: Exception) {
                log("Could not close the database: ${e.javaClass.simpleName}")
            }
        }
    }

    private fun mimeTypeOf(name: String): String? = when (name.substringAfterLast('.', "").lowercase()) {
        "ics", "ical", "ifb" -> "text/calendar"
        "vcs" -> "text/x-vcalendar"
        "zip" -> "application/zip"
        "json" -> "application/json"
        "csv" -> "text/csv"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        else -> null
    }

    private companion object {
        const val MAX_INCOMING_BYTES = 64L * 1024 * 1024
    }
}
