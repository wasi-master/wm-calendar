package com.wasimaster.wmcalendar.desktop

import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.nio.file.Files
import java.nio.file.Path

/**
 * desktop.json: what only this machine's desktop app keeps, apart from the settings the phone
 * and the terminal share. The window's place and size, and whether the person has been told
 * that closing the window leaves the app in the tray.
 */
internal class WindowMemory(private val path: Path) {
    private val values: MutableMap<String, String> = try {
        if (Files.exists(path)) JsonMap.parse(Files.readString(path))?.toMutableMap() ?: LinkedHashMap() else LinkedHashMap()
    } catch (e: Exception) {
        LinkedHashMap()
    }

    val placement: WindowPlacement
        get() = if (values["maximized"] == "true") WindowPlacement.Maximized else WindowPlacement.Floating

    val size: DpSize
        get() {
            val w = values["width"]?.toFloatOrNull()
            val h = values["height"]?.toFloatOrNull()
            return if (w != null && h != null && w >= MIN_WIDTH && h >= MIN_HEIGHT) DpSize(w.dp, h.dp) else DpSize(1200.dp, 800.dp)
        }

    /** Where the window was, if that is still on a screen (a monitor may have gone); else the middle of the main one. */
    val position: WindowPosition
        get() {
            val x = values["x"]?.toFloatOrNull()
            val y = values["y"]?.toFloatOrNull()
            if (x == null || y == null) return WindowPosition.Aligned(Alignment.Center)
            val titleBar = Rectangle(x.toInt(), y.toInt(), size.width.value.toInt().coerceAtLeast(100), 40)
            val onScreen = try {
                GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.any { it.defaultConfiguration.bounds.intersects(titleBar) }
            } catch (e: Exception) {
                false
            }
            return if (onScreen) WindowPosition(x.dp, y.dp) else WindowPosition.Aligned(Alignment.Center)
        }

    var trayNoted: Boolean
        get() = values["trayNoted"] == "true"
        set(value) {
            synchronized(this) { values["trayNoted"] = value.toString() }
            save()
        }

    /** Takes the window's place and size from [state]; a maximised window keeps the size it will go back to. */
    fun remember(state: WindowState) {
        synchronized(this) {
            values["maximized"] = (state.placement == WindowPlacement.Maximized).toString()
            if (state.placement == WindowPlacement.Floating) {
                val position = state.position
                if (position is WindowPosition.Absolute) {
                    values["x"] = position.x.value.toString()
                    values["y"] = position.y.value.toString()
                }
                val w = state.size.width.value
                val h = state.size.height.value
                if (!w.isNaN() && !h.isNaN()) {
                    values["width"] = w.toString()
                    values["height"] = h.toString()
                }
            }
        }
        save()
    }

    fun save() {
        val text = synchronized(this) { JsonMap.encode(values) }
        try {
            FileIo.writeAtomic(path, text.toByteArray(Charsets.UTF_8))
        } catch (e: Exception) {
            log("Could not write desktop.json: ${e.javaClass.simpleName}")
        }
    }

    companion object {
        const val MIN_WIDTH = 480f
        const val MIN_HEIGHT = 360f
    }
}
