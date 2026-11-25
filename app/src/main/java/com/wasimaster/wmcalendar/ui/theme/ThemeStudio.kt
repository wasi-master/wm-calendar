package com.wasimaster.wmcalendar.ui.theme

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.prefs.Setting
import com.wasimaster.wmcalendar.settings.Looks
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmcalendar.ui.LocalHost
import com.wasimaster.wmcalendar.ui.common.ColorPicker
import com.wasimaster.wmcalendar.ui.kit.LocalCalendarColors
import com.wasimaster.wmcalendar.ui.settings.AutoRow
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Palette
import com.wasimaster.wmsuite.settings.ActionRow
import com.wasimaster.wmsuite.settings.SettingsGroup
import com.wasimaster.wmsuite.settings.ToggleSetting
import com.wasimaster.wmsuite.settings.WmScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.wasimaster.wmcalendar.ui.files.Files

/** A ready-made look: a name, and the values of the theme's settings. */
private data class Preset(val name: Int, val values: Map<String, Any?>, val swatch: List<Long>)

private val PRESETS = listOf(
    Preset(R.string.preset_wallpaper, mapOf("dynamic_color" to true, "theme_mode" to "SYSTEM", "today_color" to "tomato", "corner" to 16, "font_family" to "system", "chip_style" to "TINTED"), listOf(0xFF1E5BC6, 0xFFE5533D, 0xFFF1F3F6)),
    Preset(R.string.preset_paper, mapOf("dynamic_color" to false, "theme_mode" to "LIGHT", "accent" to "graphite", "today_color" to "tomato", "corner" to 4, "font_family" to "serif", "chip_style" to "OUTLINED"), listOf(0xFF3C4148, 0xFFE5533D, 0xFFFAF8F4)),
    Preset(R.string.preset_midnight, mapOf("dynamic_color" to false, "theme_mode" to "AMOLED", "accent" to "cobalt", "today_color" to "gold", "corner" to 20, "font_family" to "system", "chip_style" to "FILLED"), listOf(0xFFA9C7FF, 0xFFD39A1C, 0xFF000000)),
    Preset(R.string.preset_forest, mapOf("dynamic_color" to false, "theme_mode" to "SYSTEM", "accent" to "green", "today_color" to "coral", "corner" to 12, "font_family" to "sans", "chip_style" to "TINTED"), listOf(0xFF2E6B2F, 0xFFEF6F55, 0xFFEEF3EC)),
    Preset(R.string.preset_terminal, mapOf("dynamic_color" to false, "theme_mode" to "DARK", "accent" to "teal", "today_color" to "accent", "corner" to 0, "font_family" to "mono", "chip_style" to "DOT"), listOf(0xFF6FD3DE, 0xFF6FD3DE, 0xFF101418)),
    Preset(R.string.preset_sunrise, mapOf("dynamic_color" to false, "theme_mode" to "LIGHT", "accent" to "terracotta", "today_color" to "gold", "corner" to 28, "font_family" to "system", "chip_style" to "FILLED"), listOf(0xFFA4452C, 0xFFD39A1C, 0xFFFFF4EE)),
)

/**
 * The theme studio: ready-made looks, any accent colour, the theme's settings with a live
 * calendar above them, and theme files to share a look with someone else.
 */
@Composable
fun ThemeStudio(onBack: () -> Unit) {
    val host = LocalHost.current
    val p = host.prefs
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val themeSettings = remember { S.all.filter { it.key in Looks.THEME_KEYS } }

    fun withUndo(label: String, change: () -> Unit) {
        val before = p.snapshot(themeSettings)
        // A change that fails (a file that is not a theme) is put back and said, not offered as done.
        runCatching(change).onFailure {
            p.restore(before)
            host.say(it.message ?: it.javaClass.simpleName)
            return
        }
        scope.launch {
            host.snackbar.currentSnackbarData?.dismiss()
            if (host.snackbar.showSnackbar(label, context.getString(R.string.undo), withDismissAction = true, duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) p.restore(before)
        }
    }

    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.openOutputStream(uri)?.use { it.write(p.exportJson("wmcalendar-theme", Looks.THEME_KEYS, context.getString(R.string.studio_my_theme)).toString().toByteArray()) }
        }.onSuccess { host.say(context.getString(R.string.studio_saved)) }.onFailure { host.say(it.message ?: "") }
    }
    val load = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        // Read off the main thread, and only so much: a wrong file picked could be a video.
        host.scope.launch {
            val text = withContext(Dispatchers.IO) { runCatching { Files.text(Files.read(context, uri, Files.SMALL)) } }
                .getOrElse { host.say(it.message ?: it.javaClass.simpleName); return@launch }
            withUndo(context.getString(R.string.studio_loaded)) { p.importJson(text, "wmcalendar-theme", Looks.THEME_KEYS) }
        }
    }

    WmScreen(title = stringResource(R.string.studio_title), onBack = onBack, route = "theme", icon = { Icon(Icons.Outlined.Palette, null) }) {
        Preview()
        SettingsGroup(stringResource(R.string.studio_presets)) {
            item {
                LazyRow(Modifier.padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp)) {
                    items(PRESETS) { preset ->
                        val name = stringResource(preset.name)
                        Column(
                            Modifier.clip(RoundedCornerShape(16.dp)).clickable {
                                withUndo(context.getString(R.string.studio_applied, name)) {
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
                            Text(name, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
        SettingsGroup(stringResource(R.string.studio_colour)) {
            item { AutoRow(S.dynamicColor) }
            if (!p[S.dynamicColor]) item {
                Column(Modifier.padding(16.dp)) {
                    Text(stringResource(R.string.s_accent), style = MaterialTheme.typography.titleMedium)
                    ColorPicker(
                        selected = if (p[S.accent] == "custom") p[S.customAccent] else com.wasimaster.wmcalendar.ui.kit.Accent.of(p[S.accent]).light.toInt(),
                        onPick = { c -> p[S.customAccent] = c; p[S.accent] = "custom" },
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            }
            item { AutoRow(S.themeMode) }
            item { AutoRow(S.todayColor) }
        }
        SettingsGroup(stringResource(R.string.studio_shape)) {
            item { AutoRow(S.corner) }
            item { AutoRow(S.fontFamily) }
            item { AutoRow(S.fontScale) }
            item { AutoRow(S.chipStyle) }
        }
        SettingsGroup(stringResource(R.string.studio_files)) {
            item { ActionRow(R.string.studio_save, subtitle = stringResource(R.string.studio_save_sum), action = stringResource(R.string.save)) { save.launch("my-calendar.wmtheme") } }
            item { ActionRow(R.string.studio_open, subtitle = stringResource(R.string.studio_open_sum), action = stringResource(R.string.restore_pick)) { load.launch(arrayOf("application/json", "application/octet-stream", "*/*")) } }
        }
        Spacer(Modifier.height(24.dp))
    }
}

/** A small month drawn with the current theme, so each change shows at once. */
@Composable
private fun Preview() {
    val cal = LocalCalendarColors.current
    val scheme = MaterialTheme.colorScheme
    val chips = listOf(scheme.primary, Color(0xFF33B679), Color(0xFFF4511E), Color(0xFF8E24AA))
    Surface(Modifier.fillMaxWidth().padding(16.dp), shape = MaterialTheme.shapes.large, color = scheme.surfaceContainerLow) {
        Column(Modifier.padding(14.dp)) {
            Text(stringResource(R.string.studio_preview_month), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            for (week in 0 until 3) {
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    for (d in 0 until 7) {
                        val day = 9 + week * 7 + d
                        val today = week == 1 && d == 3
                        Column(Modifier.width(40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.size(24.dp).clip(CircleShape).background(if (today) cal.today else Color.Transparent), contentAlignment = Alignment.Center) {
                                Text("$day", fontSize = 12.sp, color = if (today) cal.onToday else scheme.onSurface)
                            }
                            if ((day * 7) % 3 == 0) Box(Modifier.padding(top = 3.dp).height(10.dp).width(34.dp).clip(MaterialTheme.shapes.extraSmall).background(chips[day % chips.size].copy(alpha = 0.35f)))
                        }
                    }
                }
            }
        }
    }
}
