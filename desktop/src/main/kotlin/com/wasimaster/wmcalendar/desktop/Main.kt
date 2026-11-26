package com.wasimaster.wmcalendar.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyShortcut
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.window.MenuBar
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.TrayState
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.wasimaster.wmcalendar.shared.App
import com.wasimaster.wmcalendar.shared.AppCommand
import com.wasimaster.wmcalendar.shared.AppGraph
import com.wasimaster.wmcalendar.shared.Pending
import com.wasimaster.wmcalendar.shared.startServices
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.runBlocking
import java.awt.Component
import java.awt.Desktop
import java.awt.Dimension
import java.awt.Image
import java.awt.SystemTray
import java.awt.desktop.AppReopenedListener
import java.awt.image.BufferedImage
import java.util.concurrent.atomic.AtomicBoolean
import javax.imageio.ImageIO
import javax.swing.ImageIcon
import javax.swing.JOptionPane
import kotlin.system.exitProcess

/**
 * The desktop app's entry point. In order: the data folder; the single-instance check (a second
 * launch hands its arguments to the first and exits); the host; the system's open-file and
 * open-URL events; the calendar graph and its services; then the window, menu bar and tray.
 *
 * Closing the window leaves the app running in the tray, so reminders still ring; Quit (menu,
 * tray, Cmd+Q) ends it. Where there is no tray (some Linux desktops), closing the window quits,
 * except on macOS, where the Dock icon brings the window back.
 */
fun main(args: Array<String>) {
    if (Os.current == Os.MAC) {
        System.setProperty("apple.awt.application.name", "WM Calendar")
        System.setProperty("apple.laf.useScreenMenuBar", "true")
        System.setProperty("apple.awt.fileDialogForDirectories", "false")
    }

    val dataDir = try {
        DataDir.resolve()
    } catch (e: Exception) {
        fatal("WM Calendar could not make its data folder.\n\n${e.message ?: e.javaClass.simpleName}")
    }
    val instance = SingleInstance.acquire(dataDir, args.toList()) ?: exitProcess(0)

    val shell = Shell()
    val trayState = TrayState()
    val host = DesktopHost(dataDir, shell, trayState)
    val memory = WindowMemory(dataDir.resolve("desktop.json"))

    // Before anything slow: macOS delivers the file or link that launched the app as an event.
    installOpenHandlers(host)
    host.receive(args.toList())
    instance.listen { forwarded ->
        host.receive(forwarded)
        host.bringToFront()
    }

    val graph = try {
        runBlocking { AppGraph.open(host) }
    } catch (e: Throwable) {
        host.close()
        instance.release()
        fatal("WM Calendar could not open its calendar in\n$dataDir\n\n${e.message ?: e.javaClass.simpleName}")
    }
    graph.startServices()
    host.watchSettings { graph.prefs.reload() }

    val ended = AtomicBoolean(false)
    val shutdown: () -> Unit = {
        if (ended.compareAndSet(false, true)) {
            graph.scope.cancel()
            host.close()
            instance.release()
        }
    }
    Runtime.getRuntime().addShutdownHook(Thread { shutdown() })
    installAppHandlers(host, shell, shutdown)

    application(exitProcessOnExit = false) {
        DesktopApp(graph, host, shell, trayState, memory)
    }

    shutdown()
    exitProcess(0)
}

@Composable
private fun ApplicationScope.DesktopApp(
    graph: AppGraph,
    host: DesktopHost,
    shell: Shell,
    trayState: TrayState,
    memory: WindowMemory,
) {
    DisposableEffect(Unit) {
        shell.exit = { exitApplication() }
        // A Quit that came before the application was up.
        if (shell.exitRequested) exitApplication()
        onDispose { shell.exit = null }
    }

    val icon = remember { loadPainter("/icon/wm-calendar-256.png") }
    val trayIcon = remember { loadPainter("/icon/wm-calendar-32.png") ?: icon ?: ColorPainter(Color(0xFFE5533D)) }
    val trayOn = remember { runCatching { SystemTray.isSupported() }.getOrDefault(false) }
    val staysOpen = trayOn || Os.current == Os.MAC
    val windowState = rememberWindowState(placement = memory.placement, position = memory.position, size = memory.size)

    if (trayOn) {
        Tray(
            icon = trayIcon,
            state = trayState,
            tooltip = "WM Calendar",
            onAction = { host.onTrayAction() },
            menu = {
                Item("Open WM Calendar", onClick = { host.bringToFront() })
                Separator()
                Item("New event", onClick = { host.bringToFront(); send(AppCommand.NEW_EVENT) })
                Item("Quick add", onClick = { host.bringToFront(); send(AppCommand.QUICK_ADD) })
                Item("Sync now", onClick = { send(AppCommand.SYNC_NOW) })
                Separator()
                Item("Quit WM Calendar", onClick = { exitApplication() })
            },
        )
    }

    Window(
        onCloseRequest = {
            if (staysOpen) {
                shell.shown.value = false
                if (!memory.trayNoted) {
                    memory.trayNoted = true
                    host.note("WM Calendar is still open", trayNote(trayOn))
                }
            } else {
                exitApplication()
            }
        },
        state = windowState,
        visible = shell.shown.value,
        title = "WM Calendar",
        icon = icon,
    ) {
        LaunchedEffect(Unit) {
            window.minimumSize = Dimension(WindowMemory.MIN_WIDTH.toInt(), WindowMemory.MIN_HEIGHT.toInt())
            shell.window = window
        }
        LaunchedEffect(Unit) {
            shell.frontRequests.collect {
                // Give a hidden window a moment to be shown before it is raised.
                delay(100)
                windowState.isMinimized = false
                window.toFront()
                window.requestFocus()
                if (Os.current == Os.WINDOWS) {
                    // Windows raises a window over another app's only when it is briefly on top.
                    window.isAlwaysOnTop = true
                    window.isAlwaysOnTop = false
                }
            }
        }
        LaunchedEffect(windowState) {
            snapshotFlow { Triple(windowState.placement, windowState.position, windowState.size) }
                .drop(1)
                .collectLatest {
                    delay(600)
                    memory.remember(windowState)
                }
        }
        AppMenuBar(onAbout = { showAbout(window) }, onQuit = { exitApplication() })
        App(graph)
    }
}

private fun send(command: AppCommand) {
    Pending.commands.tryEmit(command)
}

/**
 * The menu bar. Shortcuts go only on items whose keys do nothing inside a text field, so the
 * fields keep their own Undo, Cut and Select All; the shared app's key handler sees every key first.
 */
@Composable
private fun FrameWindowScope.AppMenuBar(onAbout: () -> Unit, onQuit: () -> Unit) {
    val mac = Os.current == Os.MAC
    fun keys(key: Key, shift: Boolean = false) = KeyShortcut(key, ctrl = !mac, meta = mac, shift = shift)

    MenuBar {
        Menu("File", mnemonic = 'F') {
            Item("New event", mnemonic = 'N', shortcut = keys(Key.N), onClick = { send(AppCommand.NEW_EVENT) })
            Item("Quick add", mnemonic = 'k', onClick = { send(AppCommand.QUICK_ADD) })
            Separator()
            Item("Import...", mnemonic = 'I', shortcut = keys(Key.O), onClick = { send(AppCommand.IMPORT) })
            Item("Export...", mnemonic = 'E', onClick = { send(AppCommand.EXPORT) })
            // macOS has Quit in the application menu.
            if (!mac) {
                Separator()
                Item("Quit", mnemonic = 'Q', shortcut = keys(Key.Q), onClick = onQuit)
            }
        }
        Menu("Edit", mnemonic = 'E') {
            Item("Undo last change", mnemonic = 'U', onClick = { send(AppCommand.UNDO) })
        }
        Menu("View", mnemonic = 'V') {
            Item("Today", mnemonic = 'T', onClick = { send(AppCommand.TODAY) })
            Separator()
            Item("Month", mnemonic = 'M', onClick = { send(AppCommand.VIEW_MONTH) })
            Item("Week", mnemonic = 'W', onClick = { send(AppCommand.VIEW_WEEK) })
            Item("Three days", mnemonic = 'h', onClick = { send(AppCommand.VIEW_THREE_DAYS) })
            Item("Day", mnemonic = 'D', onClick = { send(AppCommand.VIEW_DAY) })
            Item("Agenda", mnemonic = 'A', onClick = { send(AppCommand.VIEW_AGENDA) })
            Item("Year", mnemonic = 'Y', onClick = { send(AppCommand.VIEW_YEAR) })
            Item("Split", mnemonic = 'S', onClick = { send(AppCommand.VIEW_SPLIT) })
        }
        Menu("Go", mnemonic = 'G') {
            Item("Search", mnemonic = 'S', shortcut = keys(Key.F), onClick = { send(AppCommand.SEARCH) })
            Item("Tasks", mnemonic = 'T', onClick = { send(AppCommand.TASKS) })
            Item("Calendars", mnemonic = 'C', onClick = { send(AppCommand.CALENDARS) })
            Separator()
            Item("Settings", mnemonic = 'e', shortcut = keys(Key.Comma), onClick = { send(AppCommand.SETTINGS) })
        }
        Menu("Help", mnemonic = 'H') {
            Item("Keyboard shortcuts", mnemonic = 'K', onClick = { send(AppCommand.SHORTCUTS) })
            // macOS has About in the application menu.
            if (!mac) Item("About WM Calendar", mnemonic = 'A', onClick = onAbout)
        }
    }
}

private fun trayNote(trayOn: Boolean): String = when {
    !trayOn -> "It keeps running so reminders still ring. Click its Dock icon to open it, or quit it with Command-Q."
    Os.current == Os.MAC -> "It stays in the menu bar so reminders still ring. Quit it from there, or with Command-Q."
    Os.current == Os.WINDOWS -> "It stays in the notification area so reminders still ring. Quit it from the icon's menu."
    else -> "It stays in the tray so reminders still ring. Quit it from the tray icon's menu."
}

/** The file and link events macOS sends to a running (or just launched) app. */
private fun installOpenHandlers(host: DesktopHost) {
    if (!Desktop.isDesktopSupported()) return
    try {
        val desktop = Desktop.getDesktop()
        if (desktop.isSupported(Desktop.Action.APP_OPEN_FILE)) {
            desktop.setOpenFileHandler { event ->
                host.receiveFiles(event.files)
                host.bringToFront()
            }
        }
        if (desktop.isSupported(Desktop.Action.APP_OPEN_URI)) {
            desktop.setOpenURIHandler { event ->
                host.receive(listOf(event.uri.toString()))
                host.bringToFront()
            }
        }
    } catch (e: Exception) {
        log("No open-file events: ${e.javaClass.simpleName}")
    }
}

/** macOS's application menu (About, Settings, Quit) and the Dock icon. */
private fun installAppHandlers(host: DesktopHost, shell: Shell, shutdown: () -> Unit) {
    if (!Desktop.isDesktopSupported()) return
    try {
        val desktop = Desktop.getDesktop()
        if (desktop.isSupported(Desktop.Action.APP_ABOUT)) {
            desktop.setAboutHandler { showAbout(shell.window) }
        }
        if (desktop.isSupported(Desktop.Action.APP_PREFERENCES)) {
            desktop.setPreferencesHandler {
                host.bringToFront()
                send(AppCommand.SETTINGS)
            }
        }
        if (desktop.isSupported(Desktop.Action.APP_QUIT_HANDLER)) {
            // Cmd+Q, the Dock's Quit and logging out: write what is pending, then let the system quit.
            desktop.setQuitHandler { _, response ->
                shutdown()
                response.performQuit()
            }
        }
        if (desktop.isSupported(Desktop.Action.APP_EVENT_REOPENED)) {
            desktop.addAppEventListener(AppReopenedListener { host.bringToFront() })
        }
    } catch (e: Exception) {
        log("No application menu handlers: ${e.javaClass.simpleName}")
    }
}

private fun showAbout(parent: Component?) {
    val image = loadImage("/icon/wm-calendar-256.png")
    val text = "WM Calendar ${BuildConfig.VERSION}\n\n" +
        "Your calendar, kept on this computer, synced with CalDAV, Google and Outlook if you like.\n\n" +
        "Copyright (c) 2026 Wasi Master. Free software under the MIT License."
    JOptionPane.showMessageDialog(
        parent,
        text,
        "About WM Calendar",
        JOptionPane.INFORMATION_MESSAGE,
        image?.let { ImageIcon(it.getScaledInstance(96, 96, Image.SCALE_SMOOTH)) },
    )
}

private fun loadImage(path: String): BufferedImage? = try {
    Shell::class.java.getResourceAsStream(path)?.use { ImageIO.read(it) }
} catch (e: Exception) {
    null
}

private fun loadPainter(path: String): Painter? = loadImage(path)?.let { BitmapPainter(it.toComposeImageBitmap()) }

/** Tells the person why the app cannot start, then ends it. */
private fun fatal(message: String): Nothing {
    log(message.replace('\n', ' '))
    try {
        JOptionPane.showMessageDialog(null, message, "WM Calendar", JOptionPane.ERROR_MESSAGE)
    } catch (e: Exception) {
        // No display: the message is on standard error.
    }
    exitProcess(1)
}
