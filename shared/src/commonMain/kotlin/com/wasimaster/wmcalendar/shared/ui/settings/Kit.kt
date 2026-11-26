package com.wasimaster.wmcalendar.shared.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.shared.Level
import com.wasimaster.wmcalendar.shared.LocalPrefs
import com.wasimaster.wmcalendar.shared.S
import com.wasimaster.wmcalendar.shared.ui.common.ScreenScaffold
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Add
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.ChevronRight
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Remove

/*
 * The settings kit the phone's screens are drawn with (wmsuite.settings), in Compose
 * Multiplatform and cut down to what these screens use: a screen, groups of rows, and a row
 * for each kind of setting. Same names and arguments as the phone's, so a port reads as the
 * original did. Rows answer the mouse (hover, click) and the keyboard (Tab, Enter, Space).
 */

/** How wide a settings column grows in a wide window before it stops and centres. */
private val MAX_WIDTH = 760.dp

/**
 * A settings-style screen: [ScreenScaffold]'s title bar, and [content] in one centred column.
 * The column scrolls unless [scroll] is false, for a screen that holds its own lazy list.
 */
@Composable
fun WmScreen(
    title: String,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    floating: @Composable () -> Unit = {},
    scroll: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    ScreenScaffold(title = title, onBack = onBack, actions = actions, floating = floating) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            val inner = Modifier.widthIn(max = MAX_WIDTH).fillMaxWidth()
            Column(
                if (scroll) inner.verticalScroll(rememberScrollState()).padding(bottom = 32.dp) else inner.fillMaxSize(),
                content = content,
            )
        }
    }
}

/** Whether a row of [level] is drawn at settings depth [depth] (About, "How much to show here"). */
fun shownAtDepth(depth: String, level: Level): Boolean = when (depth) {
    "SIMPLE" -> level == Level.BASIC
    "EVERYTHING" -> true
    else -> level != Level.ADVANCED
}

/**
 * The row a search result opened its page for, drawn whatever the depth: the setting keeps its
 * level, and a link still reaches it.
 */
object DepthReveal {
    var key: Any? by mutableStateOf<Any?>(null)
}

/** What a [SettingsGroup]'s block adds rows with. */
class SettingsGroupScope internal constructor() {
    internal class Entry(val key: Any?, val level: Level, val content: @Composable () -> Unit)

    internal val entries = ArrayList<Entry>()

    fun item(key: Any? = null, level: Level = Level.BASIC, content: @Composable () -> Unit) {
        entries += Entry(key, level, content)
    }

    /** A row drawn only while [visible], as a toggle hides the options under it. */
    fun item(visible: Boolean, key: Any? = null, level: Level = Level.BASIC, content: @Composable () -> Unit) {
        if (visible) entries += Entry(key, level, content)
    }
}

/**
 * A heading and a card of rows. Rows above the settings depth are left out; a group left with
 * none is not drawn at all.
 */
@Composable
fun SettingsGroup(title: String? = null, content: SettingsGroupScope.() -> Unit) {
    val scope = SettingsGroupScope().apply(content)
    val depth = LocalPrefs.current[S.depth]
    val revealed = DepthReveal.key
    val shown = scope.entries.filter { shownAtDepth(depth, it.level) || (it.key != null && it.key == revealed) }
    if (shown.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        if (title != null) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 4.dp, top = 8.dp, bottom = 8.dp),
            )
        }
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
            Column {
                shown.forEachIndexed { i, e ->
                    if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    e.content()
                }
            }
        }
    }
}

/** A tile with [icon] in [accent], as the settings home draws each page. */
@Composable
fun IconTile(icon: ImageVector, accent: Color?) {
    val tint = accent ?: MaterialTheme.colorScheme.primary
    Box(Modifier.size(36.dp).background(tint.copy(alpha = 0.16f), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
    }
}

/** The one row every other is made of: a title, a line under it, something at each end. */
@Composable
fun WmRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    accent: Color? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    supporting: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
) {
    val m = if (onClick != null) modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick) else modifier.fillMaxWidth()
    Row(m.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        when {
            leading != null -> { leading(); Spacer(Modifier.width(16.dp)) }
            icon != null -> { IconTile(icon, accent); Spacer(Modifier.width(16.dp)) }
        }
        Column(Modifier.weight(1f)) {
            val faded = if (enabled) 1f else 0.5f
            Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface.copy(alpha = faded))
            if (!subtitle.isNullOrEmpty()) {
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = faded))
            }
            supporting?.invoke()
        }
        if (trailing != null) {
            Spacer(Modifier.width(12.dp))
            trailing()
        }
    }
}

/** A row that opens another screen. [value] is what it is set to now, at the end of the row. */
@Composable
fun NavRow(
    title: String,
    subtitle: String? = null,
    value: String? = null,
    icon: ImageVector? = null,
    accent: Color? = null,
    onClick: () -> Unit,
) {
    WmRow(title = title, subtitle = subtitle, icon = icon, accent = accent, onClick = onClick, trailing = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (value != null) Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    })
}

@Composable
fun ToggleSetting(
    title: String,
    subtitle: String?,
    checked: Boolean,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    WmRow(
        title = title, subtitle = subtitle, icon = icon, enabled = enabled,
        onClick = { onChange(!checked) },
        trailing = { Switch(checked = checked, onCheckedChange = onChange, enabled = enabled) },
    )
}

/** One of a few values, picked from a menu that opens under the row's value. */
@Composable
fun ChoiceSetting(
    title: String,
    subtitle: String?,
    options: List<Pair<String, String>>,
    selected: String,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    onSelect: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val label = options.firstOrNull { it.first == selected }?.second ?: selected
    WmRow(title = title, subtitle = subtitle, icon = icon, enabled = enabled, onClick = { open = true }, trailing = {
        Box {
            TextButton(onClick = { open = true }, enabled = enabled) { Text(label) }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                for ((id, name) in options) {
                    DropdownMenuItem(
                        text = { Text(name, fontWeight = if (id == selected) FontWeight.SemiBold else null) },
                        onClick = { open = false; onSelect(id) },
                    )
                }
            }
        }
    })
}

/** A number from a fixed list, stepped through with minus and plus. */
@Composable
fun StepperSetting(
    title: String,
    subtitle: String? = null,
    value: Int,
    range: List<Int>,
    display: (Int) -> String,
    icon: ImageVector? = null,
    onChange: (Int) -> Unit,
) {
    // A value kept from another version may not be in the list: step from the nearest one.
    val at = range.indexOf(value).takeIf { it >= 0 } ?: range.indexOfFirst { it >= value }.let { if (it < 0) range.lastIndex else it }
    WmRow(title = title, subtitle = subtitle, icon = icon, trailing = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { if (at > 0) onChange(range[at - 1]) }, enabled = at > 0) { Icon(Icons.Outlined.Remove, contentDescription = "Less") }
            Text(display(value), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.widthIn(min = 56.dp))
            IconButton(onClick = { if (at < range.lastIndex) onChange(range[at + 1]) }, enabled = at < range.lastIndex) { Icon(Icons.Outlined.Add, contentDescription = "More") }
        }
    })
}

/** A value along a range. [steps] as Material's slider counts them: the stops between the ends. */
@Composable
fun SliderSetting(
    title: String,
    subtitle: String? = null,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    display: (Float) -> String,
    steps: Int = 0,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    onChange: (Float) -> Unit,
) {
    // Dragged here, kept when let go: every small move would otherwise write the settings.
    var dragging by remember { mutableStateOf(false) }
    var live by remember { mutableFloatStateOf(value) }
    val shown = if (dragging) live else value
    WmRow(title = title, subtitle = subtitle, icon = icon, enabled = enabled, trailing = {
        Text(display(shown), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
    }, supporting = {
        Slider(
            value = shown,
            onValueChange = { dragging = true; live = it },
            onValueChangeFinished = { dragging = false; onChange(live) },
            valueRange = range,
            steps = steps,
            enabled = enabled,
        )
    })
}

/** Several of a list, each with a box. */
@Composable
fun MultiChoiceSetting(
    title: String,
    subtitle: String?,
    options: List<Pair<String, String>>,
    selected: Set<String>,
    onChange: (Set<String>) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val now = options.filter { it.first in selected }.joinToString(", ") { it.second }
    WmRow(title = title, subtitle = listOfNotNull(subtitle?.takeIf { it.isNotEmpty() }, now).joinToString("\n"), onClick = { open = true })
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(title) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    for ((id, name) in options) {
                        val on = id in selected
                        Row(
                            Modifier.fillMaxWidth().clickable { onChange(if (on) selected - id else selected + id) }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = on, onCheckedChange = { onChange(if (it) selected + id else selected - id) })
                            Text(name, Modifier.padding(start = 8.dp))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { open = false }) { Text("Done") } },
        )
    }
}

/**
 * A row with a button that does something at once. With [confirm], the button first asks, in
 * a dialog, with [confirm] as its question.
 */
@Composable
fun ActionRow(
    title: String,
    subtitle: String?,
    action: String,
    confirm: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    onAction: () -> Unit,
) {
    var asking by remember { mutableStateOf(false) }
    val go = { if (confirm != null) asking = true else onAction() }
    WmRow(title = title, subtitle = subtitle, icon = icon, enabled = enabled, trailing = {
        FilledTonalButton(onClick = go, enabled = enabled, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)) { Text(action) }
    })
    if (asking && confirm != null) {
        AlertDialog(
            onDismissRequest = { asking = false },
            text = { Text(confirm) },
            confirmButton = { TextButton(onClick = { asking = false; onAction() }) { Text(action) } },
            dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancel") } },
        )
    }
}

/** A paragraph of help under a group, in the muted colour. */
@Composable
fun SettingsNote(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp),
    )
}

/** Room for a row's own controls laid side by side. */
val RowGap = Arrangement.spacedBy(8.dp)
