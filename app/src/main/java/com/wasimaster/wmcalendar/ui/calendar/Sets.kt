package com.wasimaster.wmcalendar.ui.calendar

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.engine.Route
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmcalendar.ui.LocalHost
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Add
import kotlinx.coroutines.launch
import kotlin.math.abs

/** A named set of shown calendars. */
data class CalendarSet(val name: String, val ids: Set<Long>)

object CalendarSets {
    fun read(text: String): List<CalendarSet> = text.split(';').mapNotNull { part ->
        val name = part.substringBefore('=').trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        // "%" is escaped too and undone last, so a name that itself holds "%3B" comes back as typed.
        CalendarSet(name.replace("%3B", ";").replace("%3D", "=").replace("%25", "%"), part.substringAfter('=', "").split('|').mapNotNull { it.toLongOrNull() }.toSet())
    }

    fun write(sets: List<CalendarSet>): String = sets.joinToString(";") { s ->
        s.name.replace("%", "%25").replace(";", "%3B").replace("=", "%3D") + "=" + s.ids.joinToString("|")
    }
}

/**
 * Sets in the drawer: "Work", "Family", "Everything". One tap shows exactly that set's
 * calendars; the set that matches what is shown now is marked.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun CalendarSetsRow() {
    val host = LocalHost.current
    val p = host.prefs
    val scope = rememberCoroutineScope()
    val calendars by host.store.collections.collectAsState()
    val active = calendars.filter { it.route == Route.ACTIVE }
    val shown = active.filter { it.visible }.map { it.id }.toSet()
    val sets = CalendarSets.read(p[S.calendarSets])
    var naming by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<CalendarSet?>(null) }
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (s in sets) {
            val on = s.ids == shown
            androidx.compose.material3.Surface(
                shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
                color = if (on) androidx.compose.material3.MaterialTheme.colorScheme.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent,
                border = if (on) null else androidx.compose.foundation.BorderStroke(1.dp, androidx.compose.material3.MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.padding(vertical = 4.dp).combinedClickable(
                    onClick = { scope.launch { for (c in active) if ((c.id in s.ids) != c.visible) host.store.setVisible(c.id, c.id in s.ids) } },
                    onLongClick = { removing = s },
                ),
            ) { Text(s.name, Modifier.padding(horizontal = 14.dp, vertical = 7.dp), style = androidx.compose.material3.MaterialTheme.typography.labelLarge) }
        }
        AssistChip(onClick = { naming = true }, label = { Text(stringResource(R.string.sets_save)) }, leadingIcon = { Icon(Icons.Outlined.Add, null) })
    }
    if (naming) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { naming = false },
            title = { Text(stringResource(R.string.sets_save)) },
            text = { OutlinedTextField(name, { name = it }, singleLine = true, label = { Text(stringResource(R.string.sets_name)) }) },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    naming = false
                    p[S.calendarSets] = CalendarSets.write(sets.filter { it.name != name.trim() } + CalendarSet(name.trim(), shown))
                }) { Text(stringResource(R.string.save)) }
            },
            dismissButton = { TextButton(onClick = { naming = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    removing?.let { s ->
        AlertDialog(
            onDismissRequest = { removing = null },
            text = { Text(stringResource(R.string.sets_remove, s.name)) },
            confirmButton = { TextButton(onClick = { removing = null; p[S.calendarSets] = CalendarSets.write(sets - s) }) { Text(stringResource(R.string.delete)) } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/**
 * Two fingers moving apart sideways go one view closer (year, month, week, three days, day);
 * moving together, one view further out. Watches without taking the gesture, so a grid's own
 * pinch (hour height, up and down) still works.
 */
fun Modifier.pinchBetweenViews(enabled: Boolean, onIn: () -> Unit, onOut: () -> Unit): Modifier = if (!enabled) this else composed {
    // The gesture loop lives across recompositions; read the callers' latest lambdas, or a second
    // pinch would still step from the view the first one started in.
    val stepIn by rememberUpdatedState(onIn)
    val stepOut by rememberUpdatedState(onOut)
    pointerInput(Unit) { pinchLoop({ stepIn() }, { stepOut() }) }
}

private suspend fun androidx.compose.ui.input.pointer.PointerInputScope.pinchLoop(onIn: () -> Unit, onOut: () -> Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        var start: Offset? = null
        var fired = false
        while (true) {
            val ev = awaitPointerEvent(PointerEventPass.Initial)
            val pressed = ev.changes.filter { it.pressed }
            if (pressed.isEmpty()) break
            if (pressed.size < 2 || fired) {
                if (pressed.size < 2) start = null
                continue
            }
            val a = pressed[0].position
            val b = pressed[1].position
            val span = Offset(abs(a.x - b.x), abs(a.y - b.y))
            val s0 = start
            if (s0 == null) {
                start = span; continue
            }
            val dx = span.x - s0.x
            val dy = abs(span.y - s0.y)
            if (abs(dx) > dy * 1.4f && abs(dx) > 140f) {
                fired = true
                ev.changes.forEach { it.consume() }
                if (dx > 0) onIn() else onOut()
            }
        }
    }
}
