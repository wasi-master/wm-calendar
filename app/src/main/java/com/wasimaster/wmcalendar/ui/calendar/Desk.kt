package com.wasimaster.wmcalendar.ui.calendar

import android.view.KeyEvent as NativeKey
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.prefs.PrefStore
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmcalendar.ui.LocalHost
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Keyboard
import com.wasimaster.wmsuite.settings.SettingsGroup
import com.wasimaster.wmsuite.settings.WmRow
import com.wasimaster.wmsuite.settings.WmScreen
import kotlinx.datetime.LocalDateTime

/** A key with the modifiers held, as the person pressed it. Ctrl and Cmd count as one. */
data class Combo(val code: Int, val ctrl: Boolean = false, val shift: Boolean = false, val alt: Boolean = false) {
    fun encode() = buildString {
        if (ctrl) append("ctrl+")
        if (shift) append("shift+")
        if (alt) append("alt+")
        append(code)
    }

    fun label(): String = listOfNotNull("Ctrl".takeIf { ctrl }, "Shift".takeIf { shift }, "Alt".takeIf { alt }, keyName(code)).joinToString("+")

    companion object {
        fun decode(s: String): Combo? {
            val parts = s.split('+')
            val code = parts.last().toIntOrNull() ?: return null
            return Combo(code, "ctrl" in parts, "shift" in parts, "alt" in parts)
        }

        fun of(e: KeyEvent) = Combo(e.key.nativeKeyCode, e.isCtrlPressed || e.isMetaPressed, e.isShiftPressed, e.isAltPressed)

        /** Keys that only modify another: pressed alone they are not a shortcut. */
        fun isModifier(e: KeyEvent) = e.key in setOf(Key.CtrlLeft, Key.CtrlRight, Key.ShiftLeft, Key.ShiftRight, Key.AltLeft, Key.AltRight, Key.MetaLeft, Key.MetaRight, Key.Function)

        fun keyName(code: Int): String = when (code) {
            NativeKey.KEYCODE_DPAD_LEFT -> "←"
            NativeKey.KEYCODE_DPAD_RIGHT -> "→"
            NativeKey.KEYCODE_DPAD_UP -> "↑"
            NativeKey.KEYCODE_DPAD_DOWN -> "↓"
            NativeKey.KEYCODE_SLASH -> "/"
            NativeKey.KEYCODE_COMMA -> ","
            NativeKey.KEYCODE_PERIOD -> "."
            NativeKey.KEYCODE_SPACE -> "Space"
            NativeKey.KEYCODE_ENTER -> "Enter"
            NativeKey.KEYCODE_DEL -> "Backspace"
            NativeKey.KEYCODE_FORWARD_DEL -> "Delete"
            NativeKey.KEYCODE_ESCAPE -> "Esc"
            NativeKey.KEYCODE_PAGE_UP -> "Page Up"
            NativeKey.KEYCODE_PAGE_DOWN -> "Page Down"
            else -> NativeKey.keyCodeToString(code).removePrefix("KEYCODE_").lowercase().replaceFirstChar { it.uppercase() }
        }
    }
}

/** What a key can do on the calendar. Every one can be bound to another key or to none. */
enum class KeyAction(@StringRes val label: Int, val default: Combo?) {
    PALETTE(R.string.key_palette, Combo(NativeKey.KEYCODE_K, ctrl = true)),
    TODAY(R.string.today, Combo(NativeKey.KEYCODE_T)),
    PREVIOUS(R.string.key_previous, Combo(NativeKey.KEYCODE_DPAD_LEFT)),
    NEXT(R.string.key_next, Combo(NativeKey.KEYCODE_DPAD_RIGHT)),
    NEW_EVENT(R.string.new_event, Combo(NativeKey.KEYCODE_N)),
    QUICK_ADD(R.string.quick_title, Combo(NativeKey.KEYCODE_Q)),
    SEARCH(R.string.search, Combo(NativeKey.KEYCODE_SLASH)),
    UNDO(R.string.undo, Combo(NativeKey.KEYCODE_Z, ctrl = true)),
    VIEW_DAY(R.string.view_day, Combo(NativeKey.KEYCODE_D)),
    VIEW_THREE(R.string.view_three, Combo(NativeKey.KEYCODE_3)),
    VIEW_WEEK(R.string.view_week, Combo(NativeKey.KEYCODE_W)),
    VIEW_MONTH(R.string.view_month, Combo(NativeKey.KEYCODE_M)),
    VIEW_YEAR(R.string.view_year, Combo(NativeKey.KEYCODE_Y)),
    VIEW_AGENDA(R.string.view_agenda, Combo(NativeKey.KEYCODE_A)),
    TASKS(R.string.tasks_title, null),
    INVITES(R.string.invites_title, null),
    SETTINGS(R.string.settings, Combo(NativeKey.KEYCODE_COMMA, ctrl = true)),
    ;

    val view: ViewKind?
        get() = when (this) {
            VIEW_DAY -> ViewKind.DAY; VIEW_THREE -> ViewKind.THREE; VIEW_WEEK -> ViewKind.WEEK
            VIEW_MONTH -> ViewKind.MONTH; VIEW_YEAR -> ViewKind.YEAR; VIEW_AGENDA -> ViewKind.AGENDA
            else -> null
        }
}

/** The person's key bindings, kept as "ACTION=combo" lines over the defaults; "ACTION=" unbinds. */
object Shortcuts {
    fun bindings(p: PrefStore): Map<KeyAction, Combo?> {
        val set = p[S.shortcuts].lines().mapNotNull { l ->
            val k = l.substringBefore('=', "").trim()
            KeyAction.entries.firstOrNull { it.name == k }?.let { it to Combo.decode(l.substringAfter('=')) }
        }.toMap()
        return KeyAction.entries.associateWith { if (it in set) set[it] else it.default }
    }

    fun set(p: PrefStore, action: KeyAction, combo: Combo?) {
        val now = bindings(p).toMutableMap()
        // A key does one thing: whatever had it loses it.
        if (combo != null) now.entries.filter { it.value == combo && it.key != action }.forEach { now[it.key] = null }
        now[action] = combo
        p[S.shortcuts] = now.filter { it.value != it.key.default }.entries.joinToString("\n") { it.key.name + "=" + (it.value?.encode() ?: "") }
    }

    /** The action [e] stands for, if keys are on and it is a key press. */
    fun match(p: PrefStore, e: KeyEvent): KeyAction? {
        if (!p[S.keysEnabled] || e.type != KeyEventType.KeyDown || Combo.isModifier(e)) return null
        val c = Combo.of(e)
        return bindings(p).entries.firstOrNull { it.value == c }?.key
    }
}

/** The right-click handler the grids report to: the event under the pointer and the slot. */
val LocalCalendarMenu = compositionLocalOf<((Instance?, LocalDateTime?) -> Unit)?> { null }

/** One line of the command palette. */
data class Command(val label: String, val hint: String? = null, val run: () -> Unit)

/**
 * Type to find anything to do: views, screens, settings pages, calendars to show or hide, a
 * date to jump to, or an event to add. Arrow keys move, Enter runs, Esc closes.
 */
@Composable
fun CommandPalette(commands: (String) -> List<Command>, onDismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var at by remember { mutableIntStateOf(0) }
    val list = remember(query) { commands(query) }
    if (at >= list.size) at = (list.size - 1).coerceAtLeast(0)
    val focus = remember { FocusRequester() }
    val listState = rememberLazyListState()
    LaunchedEffect(at) { if (list.isNotEmpty()) listState.animateScrollToItem(at) }
    fun run(i: Int) { list.getOrNull(i)?.let { onDismiss(); it.run() } }
    Dialog(onDismissRequest = onDismiss) {
        // Asked from inside the dialog's own window, once its field is there: from outside it can
        // run first and throw "FocusRequester is not initialized".
        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
        Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.widthIn(max = 560.dp)) {
            Column(Modifier.padding(12.dp)) {
                OutlinedTextField(
                    query, { query = it; at = 0 },
                    Modifier.fillMaxWidth().focusRequester(focus).onPreviewKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (e.key) {
                            Key.DirectionDown -> { at = (at + 1).coerceAtMost(list.size - 1).coerceAtLeast(0); true }
                            Key.DirectionUp -> { at = (at - 1).coerceAtLeast(0); true }
                            Key.Escape -> { onDismiss(); true }
                            else -> false
                        }
                    },
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.palette_hint)) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { run(at) }),
                )
                LazyColumn(Modifier.heightIn(max = 420.dp).padding(top = 8.dp), state = listState) {
                    itemsIndexed(list) { i, c ->
                        Row(
                            Modifier.fillMaxWidth().clickable { run(i) }
                                .background(if (i == at) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.shapes.medium)
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(c.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            c.hint?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }
                }
            }
        }
    }
}

/** Every action with its key; a tap waits for a new key. */
@Composable
fun KeysScreen(onBack: () -> Unit) {
    val host = LocalHost.current
    val p = host.prefs
    val now = Shortcuts.bindings(p)
    var editing by remember { mutableStateOf<KeyAction?>(null) }
    WmScreen(title = stringResource(R.string.keys_title), onBack = onBack, route = "keys", icon = { Icon(Icons.Outlined.Keyboard, null) }) {
        SettingsGroup(info = stringResource(R.string.keys_info)) {
            for (a in KeyAction.entries) item(a.name) {
                WmRow(title = stringResource(a.label), subtitle = now[a]?.label() ?: stringResource(R.string.keys_none), modifier = Modifier.clickable { editing = a })
            }
            item("reset") {
                TextButton(onClick = {
                    val before = p[S.shortcuts]
                    p[S.shortcuts] = ""
                    host.sayUndo(host.context.getString(R.string.keys_reset_done)) { p[S.shortcuts] = before }
                }, modifier = Modifier.padding(8.dp)) { Text(stringResource(R.string.keys_reset)) }
            }
        }
    }
    editing?.let { a ->
        var got by remember(a) { mutableStateOf<Combo?>(null) }
        val focus = remember { FocusRequester() }
        val clash = got?.let { g -> now.entries.firstOrNull { it.value == g && it.key != a }?.key }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(stringResource(a.label)) },
            text = {
                // Inside the dialog's window, where the box is: asked from outside it can come first and throw.
                LaunchedEffect(a) { runCatching { focus.requestFocus() } }
                Box(Modifier.fillMaxWidth().focusRequester(focus).focusable().onPreviewKeyEvent { e ->
                    if (e.type == KeyEventType.KeyDown && !Combo.isModifier(e)) { got = Combo.of(e); true } else false
                }) {
                    Column {
                        Text(got?.label() ?: stringResource(R.string.keys_press), style = MaterialTheme.typography.headlineSmall)
                        clash?.let { Text(stringResource(R.string.keys_clash, stringResource(it.label)), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall) }
                    }
                }
            },
            confirmButton = { TextButton(enabled = got != null, onClick = { Shortcuts.set(p, a, got); editing = null }) { Text(stringResource(R.string.save)) } },
            dismissButton = {
                Row {
                    TextButton(onClick = { Shortcuts.set(p, a, null); editing = null }) { Text(stringResource(R.string.keys_unbind)) }
                    TextButton(onClick = { Shortcuts.set(p, a, a.default); editing = null }) { Text(stringResource(R.string.keys_default)) }
                }
            },
        )
    }
}
