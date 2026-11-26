package com.wasimaster.wmcalendar.shared.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wasimaster.wmcalendar.shared.Control
import com.wasimaster.wmcalendar.shared.LocalGraph
import com.wasimaster.wmcalendar.shared.LocalPrefs
import com.wasimaster.wmcalendar.shared.OpenRequest
import com.wasimaster.wmcalendar.shared.Prefs
import com.wasimaster.wmcalendar.shared.S
import com.wasimaster.wmcalendar.shared.Setting
import com.wasimaster.wmcalendar.shared.ui.common.ColorPickerDialog
import com.wasimaster.wmcalendar.shared.ui.settings.ActionRow
import com.wasimaster.wmcalendar.shared.ui.settings.ChoiceSetting
import com.wasimaster.wmcalendar.shared.ui.settings.SettingsGroup
import com.wasimaster.wmcalendar.shared.ui.settings.SliderSetting
import com.wasimaster.wmcalendar.shared.ui.settings.StepperSetting
import com.wasimaster.wmcalendar.shared.ui.settings.ToggleSetting
import com.wasimaster.wmcalendar.shared.ui.settings.WmRow
import com.wasimaster.wmcalendar.shared.ui.settings.WmScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.math.roundToInt

/** A ready-made look: a name, and the values of the theme's settings. */
private data class Preset(val name: String, val values: Map<String, Any?>, val swatch: List<Long>)

// The phone's "Wallpaper" look is left out: there are no wallpaper colours off the phone.
private val PRESETS = listOf(
    Preset("Paper", mapOf("dynamic_color" to false, "theme_mode" to "LIGHT", "accent" to "graphite", "today_color" to "tomato", "corner" to 4, "font_family" to "serif", "chip_style" to "OUTLINED"), listOf(0xFF3C4148, 0xFFE5533D, 0xFFFAF8F4)),
    Preset("Midnight", mapOf("dynamic_color" to false, "theme_mode" to "AMOLED", "accent" to "cobalt", "today_color" to "gold", "corner" to 20, "font_family" to "system", "chip_style" to "FILLED"), listOf(0xFFA9C7FF, 0xFFD39A1C, 0xFF000000)),
    Preset("Forest", mapOf("dynamic_color" to false, "theme_mode" to "SYSTEM", "accent" to "green", "today_color" to "coral", "corner" to 12, "font_family" to "sans", "chip_style" to "TINTED"), listOf(0xFF2E6B2F, 0xFFEF6F55, 0xFFEEF3EC)),
    Preset("Terminal", mapOf("dynamic_color" to false, "theme_mode" to "DARK", "accent" to "teal", "today_color" to "accent", "corner" to 0, "font_family" to "mono", "chip_style" to "DOT"), listOf(0xFF6FD3DE, 0xFF6FD3DE, 0xFF101418)),
    Preset("Sunrise", mapOf("dynamic_color" to false, "theme_mode" to "LIGHT", "accent" to "terracotta", "today_color" to "gold", "corner" to 28, "font_family" to "system", "chip_style" to "FILLED"), listOf(0xFFA4452C, 0xFFD39A1C, 0xFFFFF4EE)),
)

/** The named accents' light colours, as the phone's theme has them, for the colour picker to start from. */
private val ACCENT_LIGHT = mapOf(
    "cobalt" to 0xFF1E5BC6, "teal" to 0xFF0B6E79, "green" to 0xFF2E6B2F, "amber" to 0xFF8A5100,
    "terracotta" to 0xFFA4452C, "rose" to 0xFF9C3F5E, "slate" to 0xFF46566B, "graphite" to 0xFF3F4246,
)

/**
 * Theme files: the theme's settings as the phone's theme files carry them, so a .wmtheme made
 * on the phone opens here and one saved here opens there.
 */
object ThemeFiles {
    const val FORMAT = "wmcalendar-theme"

    /** The settings a theme file carries: colours, shapes, text and how events are drawn. */
    val THEME_KEYS: Set<String> by lazy {
        listOf(S.themeMode, S.dynamicColor, S.accent, S.customAccent, S.todayColor, S.corner, S.fontFamily, S.chipStyle, S.chipText, S.tintWeekends, S.dimPast, S.shadeOff).map { it.key }.toSet()
    }

    private val themeSettings: List<Setting<*>> get() = S.all.filter { it.key in THEME_KEYS }

    @Suppress("UNCHECKED_CAST")
    fun export(p: Prefs, name: String): String = buildJsonObject {
        put("format", FORMAT)
        put("version", 1)
        put("name", name)
        put("settings", buildJsonObject {
            for (s in themeSettings) {
                when (val v = p[s as Setting<Any?>]) {
                    is Boolean -> put(s.key, v)
                    is Int -> put(s.key, v)
                    is Float -> put(s.key, v)
                    is String -> put(s.key, v)
                    else -> Unit
                }
            }
        })
    }.toString()

    /** Applies a theme file from anyone: only the theme's settings, each read as its own codec reads it. Returns how many changed. */
    @Suppress("UNCHECKED_CAST")
    fun import(p: Prefs, text: String): Int {
        require(text.length <= 1_000_000) { "That file is too long to be a theme." }
        val root = runCatching { Json.parseToJsonElement(text.removePrefix("﻿")).jsonObject }.getOrElse { throw IllegalArgumentException("That is not a theme file.") }
        require((root["format"] as? JsonPrimitive)?.contentOrNull == FORMAT) { "That is not a theme file." }
        val incoming = root["settings"] as? JsonObject ?: return 0
        var changed = 0
        for (s in themeSettings) {
            val raw = (incoming[s.key] as? JsonPrimitive)?.contentOrNull ?: continue
            val typed = s as Setting<Any?>
            val value = typed.codec.decode(raw) ?: continue
            if (value != p[typed]) {
                p[typed] = value
                changed++
            }
        }
        return changed
    }

    /** What the theme's settings are now, as kept, for an Undo. */
    fun snapshot(p: Prefs): Map<String, String?> = THEME_KEYS.associateWith { p.raw(it) }

    fun restore(p: Prefs, saved: Map<String, String?>) {
        for ((k, v) in saved) p.putRaw(k, v)
    }
}

/**
 * The theme studio: ready-made looks, any accent colour, the theme's settings with a small
 * calendar above them that shows each change, and theme files to share a look.
 */
@Composable
fun ThemeStudioScreen(onBack: () -> Unit) {
    val graph = LocalGraph.current
    val host = graph.host
    val p = LocalPrefs.current
    var picking by remember { mutableStateOf(false) }

    fun withUndo(label: String, change: () -> Unit) {
        val before = ThemeFiles.snapshot(p)
        // A change that fails (a file that is not a theme) is put back and said, not offered as done.
        val failed = runCatching(change).exceptionOrNull()
        if (failed != null) {
            ThemeFiles.restore(p, before)
            graph.say(failed.message ?: failed::class.simpleName ?: "Failed")
            return
        }
        graph.scope.launch {
            graph.snackbar.currentSnackbarData?.dismiss()
            val r = graph.snackbar.showSnackbar(label, actionLabel = "Undo", withDismissAction = true, duration = SnackbarDuration.Long)
            if (r == SnackbarResult.ActionPerformed) ThemeFiles.restore(p, before)
        }
    }

    fun saveFile() = graph.scope.launch {
        runCatching { host.saveFile("my-calendar.wmtheme", "application/json", ThemeFiles.export(p, "My theme").encodeToByteArray()) }
            .onSuccess { if (it) graph.say("Theme saved") }
            .onFailure { if (it is CancellationException) throw it else graph.say(it.message ?: "") }
    }

    fun openFile() = graph.scope.launch {
        val file = runCatching { host.openFiles(OpenRequest("Open a theme file", listOf("wmtheme", "json"), mimeTypes = listOf("application/json"))).firstOrNull() }
            .getOrElse { if (it is CancellationException) throw it; graph.say(it.message ?: ""); return@launch } ?: return@launch
        // A wrong file picked could be a video: a theme is a few kilobytes.
        if (file.bytes.size > 1_000_000) { graph.say("That file is too long to be a theme."); return@launch }
        val text = file.bytes.decodeToString()
        withUndo("Theme applied") { ThemeFiles.import(p, text) }
    }

    WmScreen(title = "Theme studio", onBack = onBack) {
        Preview(p)
        SettingsGroup("Ready-made looks") {
            item {
                LazyRow(Modifier.padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(horizontal = 16.dp)) {
                    items(PRESETS) { preset ->
                        Column(
                            Modifier.clip(RoundedCornerShape(16.dp)).clickable {
                                withUndo("“${preset.name}” applied") {
                                    @Suppress("UNCHECKED_CAST")
                                    for ((k, v) in preset.values) (S.byKey(k) as? Setting<Any?>)?.let { p[it] = v }
                                }
                            }.padding(8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(Modifier.size(64.dp).clip(RoundedCornerShape(16.dp)).background(Color(preset.swatch[2])).border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))) {
                                Box(Modifier.padding(10.dp).size(26.dp).clip(CircleShape).background(Color(preset.swatch[0])))
                                Box(Modifier.align(Alignment.BottomEnd).padding(10.dp).size(14.dp).clip(CircleShape).background(Color(preset.swatch[1])))
                            }
                            Text(preset.name, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
        SettingsGroup("Colour") {
            item { SettingRow(S.accent) }
            item {
                val now = accentColor(p)
                WmRow(
                    title = "Accent colour",
                    subtitle = if (p[S.accent] == "custom") "Your own colour" else "Pick any colour",
                    trailing = { Box(Modifier.size(28.dp).clip(CircleShape).background(Color(now)).border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)) },
                    onClick = { picking = true },
                )
            }
            item { SettingRow(S.themeMode) }
            item { SettingRow(S.todayColor) }
        }
        SettingsGroup("Shape and text") {
            item { SettingRow(S.corner) }
            item { SettingRow(S.fontFamily) }
            item { SettingRow(S.fontScale) }
            item { SettingRow(S.chipStyle) }
        }
        SettingsGroup("Theme files") {
            item { ActionRow("Save as a theme file", subtitle = "A .wmtheme file with these colours, shapes and text, to keep or share", action = "Save") { saveFile() } }
            item { ActionRow("Open a theme file", subtitle = "Takes its look; your calendars and other settings stay", action = "Choose file") { openFile() } }
        }
        Spacer(Modifier.height(24.dp))
    }
    if (picking) ColorPickerDialog(
        initial = accentColor(p),
        onPick = { c ->
            picking = false
            if (c != null) withUndo("Accent changed") { p[S.customAccent] = c; p[S.accent] = "custom" }
        },
        onDismiss = { picking = false },
    )
}

/** The accent in use, as an ARGB colour. */
private fun accentColor(p: Prefs): Int =
    if (p[S.accent] == "custom") p[S.customAccent] else (ACCENT_LIGHT[p[S.accent]] ?: 0xFF1E5BC6).toInt()

/** One theme setting's row, drawn from what its declaration says it is. */
@Suppress("UNCHECKED_CAST")
@Composable
private fun SettingRow(s: Setting<*>) {
    val p = LocalPrefs.current
    val summary = s.summary.ifEmpty { null }
    when (val c = s.control) {
        Control.Toggle -> {
            val t = s as Setting<Boolean>
            ToggleSetting(title = s.title, subtitle = summary, checked = p[t]) { p[t] = it }
        }
        is Control.Choice -> {
            val t = s as Setting<String>
            ChoiceSetting(title = s.title, subtitle = summary, options = c.options, selected = p[t]) { p[t] = it }
        }
        is Control.Stepper -> {
            val t = s as Setting<Int>
            StepperSetting(title = s.title, subtitle = summary, value = p[t], range = c.values, display = c.format) { p[t] = it }
        }
        is Control.Slider -> {
            val t = s as Setting<Float>
            SliderSetting(title = s.title, subtitle = summary, value = p[t], range = c.range, display = c.format, steps = c.steps) { v ->
                p[t] = if (c.steps > 0) {
                    val step = (c.range.endInclusive - c.range.start) / (c.steps + 1)
                    c.range.start + ((v - c.range.start) / step).roundToInt() * step
                } else v
            }
        }
        Control.Custom -> Unit
    }
}

/** A small month drawn with the current theme, so each change shows at once. */
@Composable
private fun Preview(p: Prefs) {
    val scheme = MaterialTheme.colorScheme
    val today = when (p[S.todayColor]) {
        "coral" -> Color(0xFFEF6F55)
        "gold" -> Color(0xFFD39A1C)
        "tomato" -> Color(0xFFE5533D)
        else -> scheme.primary
    }
    val onToday = if (p[S.todayColor] == "accent") scheme.onPrimary else Color.White
    val chips = listOf(scheme.primary, Color(0xFF33B679), Color(0xFFF4511E), Color(0xFF8E24AA))
    Surface(Modifier.fillMaxWidth().padding(16.dp), shape = MaterialTheme.shapes.large, color = scheme.surfaceContainerLow) {
        Column(Modifier.padding(14.dp)) {
            Text("November", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            for (week in 0 until 3) {
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    for (d in 0 until 7) {
                        val day = 9 + week * 7 + d
                        val isToday = week == 1 && d == 3
                        Column(Modifier.width(40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.size(24.dp).clip(CircleShape).background(if (isToday) today else Color.Transparent), contentAlignment = Alignment.Center) {
                                Text("$day", fontSize = 12.sp, color = if (isToday) onToday else scheme.onSurface)
                            }
                            if ((day * 7) % 3 == 0) Box(Modifier.padding(top = 3.dp).height(10.dp).width(34.dp).clip(MaterialTheme.shapes.extraSmall).background(chips[day % chips.size].copy(alpha = 0.35f)))
                        }
                    }
                }
            }
        }
    }
}
