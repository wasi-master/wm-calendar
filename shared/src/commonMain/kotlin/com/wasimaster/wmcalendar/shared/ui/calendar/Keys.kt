package com.wasimaster.wmcalendar.shared.ui.calendar

import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.shared.LocalGraph
import com.wasimaster.wmcalendar.shared.LocalPrefs
import com.wasimaster.wmcalendar.shared.Prefs
import com.wasimaster.wmcalendar.shared.S
import com.wasimaster.wmcalendar.shared.ui.common.ScreenScaffold
import com.wasimaster.wmcalendar.shared.ui.common.sayUndo
import kotlinx.datetime.LocalDateTime

/**
 * A key with the modifiers held, as the person pressed it. Ctrl and Cmd count as one. [code] is
 * the phone's key code (Android's KEYCODE_ numbers), so a settings file's bindings mean the same
 * key on the phone, the desktop and in a browser.
 */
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

        /** The combo [e] is, or null for a key the calendar does not name. */
        fun of(e: KeyEvent): Combo? = codeOf(e.key)?.let { Combo(it, e.isCtrlPressed || e.isMetaPressed, e.isShiftPressed, e.isAltPressed) }

        /** Keys that only modify another: pressed alone they are not a shortcut. */
        fun isModifier(e: KeyEvent) = e.key in setOf(Key.CtrlLeft, Key.CtrlRight, Key.ShiftLeft, Key.ShiftRight, Key.AltLeft, Key.AltRight, Key.MetaLeft, Key.MetaRight, Key.Function)

        fun keyName(code: Int): String = NAMES[code] ?: "Key $code"
    }
}

/** The keys a shortcut can be, with the phone's code for each and the name shown for it. */
private val KEYS: List<Triple<Key, Int, String>> = buildList {
    val letters = listOf(Key.A, Key.B, Key.C, Key.D, Key.E, Key.F, Key.G, Key.H, Key.I, Key.J, Key.K, Key.L, Key.M, Key.N, Key.O, Key.P, Key.Q, Key.R, Key.S, Key.T, Key.U, Key.V, Key.W, Key.X, Key.Y, Key.Z)
    letters.forEachIndexed { i, k -> add(Triple(k, 29 + i, ('A' + i).toString())) }
    val digits = listOf(Key.Zero, Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine)
    digits.forEachIndexed { i, k -> add(Triple(k, 7 + i, i.toString())) }
    val pad = listOf(Key.NumPad0, Key.NumPad1, Key.NumPad2, Key.NumPad3, Key.NumPad4, Key.NumPad5, Key.NumPad6, Key.NumPad7, Key.NumPad8, Key.NumPad9)
    // The number pad's digits stand for the row's: one shortcut, either key.
    pad.forEachIndexed { i, k -> add(Triple(k, 7 + i, i.toString())) }
    add(Triple(Key.DirectionUp, 19, "↑"))
    add(Triple(Key.DirectionDown, 20, "↓"))
    add(Triple(Key.DirectionLeft, 21, "←"))
    add(Triple(Key.DirectionRight, 22, "→"))
    add(Triple(Key.Comma, 55, ","))
    add(Triple(Key.Period, 56, "."))
    add(Triple(Key.Tab, 61, "Tab"))
    add(Triple(Key.Spacebar, 62, "Space"))
    add(Triple(Key.Enter, 66, "Enter"))
    add(Triple(Key.Backspace, 67, "Backspace"))
    add(Triple(Key.Minus, 69, "-"))
    add(Triple(Key.Equals, 70, "="))
    add(Triple(Key.Slash, 76, "/"))
    add(Triple(Key.PageUp, 92, "Page Up"))
    add(Triple(Key.PageDown, 93, "Page Down"))
    add(Triple(Key.Escape, 111, "Esc"))
    add(Triple(Key.Delete, 112, "Delete"))
    add(Triple(Key.MoveHome, 122, "Home"))
    add(Triple(Key.MoveEnd, 123, "End"))
    val f = listOf(Key.F1, Key.F2, Key.F3, Key.F4, Key.F5, Key.F6, Key.F7, Key.F8, Key.F9, Key.F10, Key.F11, Key.F12)
    f.forEachIndexed { i, k -> add(Triple(k, 131 + i, "F${i + 1}")) }
}

private val NAMES: Map<Int, String> = KEYS.associate { it.second to it.third }

private fun codeOf(key: Key): Int? = KEYS.firstOrNull { it.first == key }?.second

/** What a key can do on the calendar. Every one can be bound to another key or to none. */
enum class KeyAction(val label: String, val default: Combo?) {
    PALETTE("Find a command", Combo(KC_K, ctrl = true)),
    TODAY("Today", Combo(KC_T)),
    PREVIOUS("Back a page", Combo(KC_LEFT)),
    NEXT("On a page", Combo(KC_RIGHT)),
    NEW_EVENT("New event", Combo(KC_N)),
    QUICK_ADD("Quick add", Combo(KC_Q)),
    SEARCH("Search", Combo(KC_SLASH)),
    UNDO("Undo", Combo(KC_Z, ctrl = true)),
    VIEW_DAY("Day", Combo(KC_D)),
    VIEW_THREE("3 days", Combo(KC_3)),
    VIEW_WEEK("Week", Combo(KC_W)),
    VIEW_MONTH("Month", Combo(KC_M)),
    VIEW_YEAR("Year", Combo(KC_Y)),
    VIEW_AGENDA("Schedule", Combo(KC_A)),
    TASKS("Tasks", null),
    INVITES("Invitations", null),
    SETTINGS("Settings", Combo(KC_COMMA, ctrl = true)),
    ;

    val view: ViewKind?
        get() = when (this) {
            VIEW_DAY -> ViewKind.DAY
            VIEW_THREE -> ViewKind.THREE
            VIEW_WEEK -> ViewKind.WEEK
            VIEW_MONTH -> ViewKind.MONTH
            VIEW_YEAR -> ViewKind.YEAR
            VIEW_AGENDA -> ViewKind.AGENDA
            else -> null
        }
}

private const val KC_A = 29
private const val KC_D = 32
private const val KC_K = 39
private const val KC_M = 41
private const val KC_N = 42
private const val KC_Q = 45
private const val KC_T = 48
private const val KC_W = 51
private const val KC_Y = 53
private const val KC_Z = 54
private const val KC_3 = 10
private const val KC_LEFT = 21
private const val KC_RIGHT = 22
private const val KC_COMMA = 55
private const val KC_SLASH = 76

/**
 * The digit keys pick a view, as on Google Calendar's web page, beside whatever the person bound:
 * 1 day, 2 week, 3 three days, 4 month, 5 year, 6 schedule, 7 month and day. A binding wins over these.
 */
internal val DIGIT_VIEWS: List<Pair<Int, ViewKind>> = listOf(
    1 to ViewKind.DAY, 2 to ViewKind.WEEK, 3 to ViewKind.THREE, 4 to ViewKind.MONTH,
    5 to ViewKind.YEAR, 6 to ViewKind.AGENDA, 7 to ViewKind.SPLIT,
)

/** The person's key bindings, kept as "ACTION=combo" lines over the defaults; "ACTION=" unbinds. */
object Shortcuts {
    fun bindings(p: Prefs): Map<KeyAction, Combo?> {
        val set = p[S.shortcuts].lines().mapNotNull { l ->
            val k = l.substringBefore('=', "").trim()
            KeyAction.entries.firstOrNull { it.name == k }?.let { it to Combo.decode(l.substringAfter('=')) }
        }.toMap()
        return KeyAction.entries.associateWith { if (it in set) set[it] else it.default }
    }

    fun set(p: Prefs, action: KeyAction, combo: Combo?) {
        val now = bindings(p).toMutableMap()
        // A key does one thing: whatever had it loses it.
        if (combo != null) now.entries.filter { it.value == combo && it.key != action }.forEach { now[it.key] = null }
        now[action] = combo
        p[S.shortcuts] = now.filter { it.value != it.key.default }.entries.joinToString("\n") { it.key.name + "=" + (it.value?.encode() ?: "") }
    }

    /** The action [e] stands for, if keys are on and it is a key press. */
    fun match(p: Prefs, e: KeyEvent): KeyAction? {
        if (!p[S.keysEnabled] || e.type != KeyEventType.KeyDown || Combo.isModifier(e)) return null
        val c = Combo.of(e) ?: return null
        return bindings(p).entries.firstOrNull { it.value == c }?.key
    }

    /** The view a plain digit key picks, when no binding took it. */
    fun digitView(p: Prefs, e: KeyEvent): ViewKind? {
        if (!p[S.keysEnabled] || e.type != KeyEventType.KeyDown) return null
        if (e.isCtrlPressed || e.isMetaPressed || e.isAltPressed || e.isShiftPressed) return null
        val c = Combo.of(e) ?: return null
        val digit = c.code - 7
        return DIGIT_VIEWS.firstOrNull { it.first == digit }?.second
    }
}

/** The right-click handler the views report to: the event under the pointer and the slot. */
val LocalCalendarMenu = compositionLocalOf<((Instance?, LocalDateTime?) -> Unit)?> { null }

/** Every action with its key; a click waits for a new key. */
@Composable
fun KeysScreen(onBack: () -> Unit) {
    val p = LocalPrefs.current
    val graph = LocalGraph.current
    val now = Shortcuts.bindings(p)
    var editing by remember { mutableStateOf<KeyAction?>(null) }
    ScreenScaffold(title = "Keyboard shortcuts", onBack = onBack) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            LazyColumn(Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
                item {
                    Text(
                        "These keys work on the calendar. Click one to press a new key for it. Ctrl and Cmd count as the same key.",
                        Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                items(KeyAction.entries) { a ->
                    ListItem(
                        headlineContent = { Text(a.label) },
                        supportingContent = { Text(now[a]?.label() ?: "No key") },
                        modifier = Modifier.clickable { editing = a },
                    )
                }
                item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
                item {
                    ListItem(
                        headlineContent = { Text("1 to 7") },
                        supportingContent = { Text(DIGIT_VIEWS.joinToString(", ") { (n, v) -> "$n ${v.label(p[S.nDays])}" }) },
                    )
                }
                item {
                    ListItem(
                        headlineContent = { Text("The mouse") },
                        supportingContent = {
                            Text("Drag on empty time to draw an event, drag an event to move it, its lower edge to change its length; hold Ctrl to copy, Shift to move the events after it too. The wheel scrolls, Shift and the wheel pages, Ctrl and the wheel zooms. Right-click an event or a time for its menu.")
                        },
                    )
                }
                item {
                    TextButton(onClick = {
                        val before = p[S.shortcuts]
                        p[S.shortcuts] = ""
                        graph.sayUndo("Keys put back", p[S.undoSeconds]) { p[S.shortcuts] = before }
                    }, modifier = Modifier.padding(16.dp)) { Text("Put every key back") }
                }
            }
        }
    }
    editing?.let { a ->
        var got by remember(a) { mutableStateOf<Combo?>(null) }
        val focus = remember { FocusRequester() }
        val clash = got?.let { g -> now.entries.firstOrNull { it.value == g && it.key != a }?.key }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(a.label) },
            text = {
                // Inside the dialog, where the box is: asked from outside it can come first and fail.
                LaunchedEffect(a) { runCatching { focus.requestFocus() } }
                Box(Modifier.fillMaxWidth().focusRequester(focus).focusable().onPreviewKeyEvent { e ->
                    if (e.type == KeyEventType.KeyDown && !Combo.isModifier(e) && e.key != Key.Escape) {
                        Combo.of(e)?.let { got = it }
                        true
                    } else false
                }) {
                    Column {
                        Text(got?.label() ?: "Press a key", style = MaterialTheme.typography.headlineSmall)
                        clash?.let { Text("Now used for ${it.label}; saving moves it here", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall) }
                    }
                }
            },
            confirmButton = { TextButton(enabled = got != null, onClick = { Shortcuts.set(p, a, got); editing = null }) { Text("Save") } },
            dismissButton = {
                Row {
                    TextButton(onClick = { Shortcuts.set(p, a, null); editing = null }) { Text("No key") }
                    TextButton(onClick = { Shortcuts.set(p, a, a.default); editing = null }) { Text("Default") }
                }
            },
        )
    }
}
