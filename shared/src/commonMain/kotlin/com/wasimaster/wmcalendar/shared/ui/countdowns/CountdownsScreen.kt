package com.wasimaster.wmcalendar.shared.ui.countdowns

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.engine.Countdown
import com.wasimaster.wmcalendar.engine.Countdowns
import com.wasimaster.wmcalendar.engine.Remaining
import com.wasimaster.wmcalendar.shared.LocalGraph
import com.wasimaster.wmcalendar.shared.S
import com.wasimaster.wmcalendar.shared.ui.common.ColorPickerDialog
import com.wasimaster.wmcalendar.shared.ui.common.Fmt
import com.wasimaster.wmcalendar.shared.ui.common.ScreenScaffold
import com.wasimaster.wmcalendar.shared.ui.editor.DateDialog
import com.wasimaster.wmcalendar.shared.ui.editor.EVENT_COLORS
import com.wasimaster.wmcalendar.shared.ui.editor.TimeDialog
import com.wasimaster.wmcalendar.shared.ui.editor.mediumDate
import com.wasimaster.wmcalendar.shared.ui.editor.plural
import com.wasimaster.wmcalendar.shared.ui.editor.rememberNow
import com.wasimaster.wmcalendar.shared.ui.editor.rememberZone
import com.wasimaster.wmcalendar.shared.ui.editor.sayUndo
import com.wasimaster.wmcalendar.shared.ui.editor.write
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Add
import com.wasimaster.wmsuite.time.atStartOfDay
import com.wasimaster.wmsuite.time.plusDays
import com.wasimaster.wmsuite.time.toEpochDay
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime

/** The big number of a countdown and its unit, by the unit setting. */
fun remainingText(r: Remaining, allDay: Boolean, unit: String): Pair<String, String> {
    if (!allDay && r.days == 0L) return (if (r.hours > 0) "${r.hours} h ${r.minutes}" else "${r.minutes}") to (if (r.hours > 0) "min" else "minutes")
    if (r.days == 0L) return "0" to "today"
    val weeks = unit == "weeks" || (unit == "auto" && r.days >= 70)
    return if (weeks) {
        val w = r.days / 7
        val d = r.days % 7
        (if (d == 0L) "$w" else "$w·$d") to (if (d == 0L) plural(w, "week", "weeks") else "weeks · days")
    } else "${r.days}" to plural(r.days, "day", "days")
}

/** At most four characters of a countdown's icon, never ending in half of an emoji's surrogate pair; blank is none. */
internal fun iconText(typed: String): String? =
    typed.take(4).let { if (it.isNotEmpty() && it.last().isHighSurrogate()) it.dropLast(1) else it }.ifBlank { null }

/** Countdowns to dates: trips, deadlines, birthdays that come round every year. */
@Composable
fun CountdownsScreen(onBack: () -> Unit) {
    val graph = LocalGraph.current
    val all by graph.store.countdowns.all.collectAsState()
    var editing by remember { mutableStateOf<Countdown?>(null) }
    val now = rememberNow()
    val zone = rememberZone()
    val unit = graph.prefs[S.countdownUnit]
    val showPast = graph.prefs[S.countdownPast]
    val list = all.map { it to Countdowns.remaining(it, now, zone) }.filter { showPast || !it.second.past }
        .sortedWith(compareBy({ it.second.past }, { Countdowns.next(it.first, now).date.toEpochDay().let { d -> if (it.second.past) -d else d } }))
    ScreenScaffold(
        title = "Countdowns",
        onBack = onBack,
        floating = {
            ExtendedFloatingActionButton(
                onClick = { editing = Countdown(title = "", target = now.date.plusDays(30).atStartOfDay(), color = EVENT_COLORS[all.size % EVENT_COLORS.size].first.toInt()) },
                icon = { Icon(Icons.Outlined.Add, null) }, text = { Text("New countdown") },
            )
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            if (list.isEmpty()) Text("No countdowns yet. Add one here, or from an event’s menu.", Modifier.align(Alignment.Center).padding(32.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            LazyColumn(Modifier.widthIn(max = 760.dp).fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(list, key = { it.first.id }) { (c, r) ->
                    val (big, small) = remainingText(r, c.allDay, unit)
                    Surface(Modifier.animateItem().fillMaxWidth().clip(MaterialTheme.shapes.large).clickable { editing = c }, shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.width(6.dp).height(56.dp).clip(CircleShape).background(Color(c.color)))
                            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                                Text(listOfNotNull(c.icon, c.title).joinToString(" "), style = MaterialTheme.typography.titleMedium)
                                val t = Countdowns.next(c, now)
                                Text(
                                    Fmt.dayLong(t.date) + if (c.allDay) "" else ", " + Fmt.time(t.time),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(big, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold, color = if (r.past) MaterialTheme.colorScheme.onSurfaceVariant else Color(c.color))
                                Text(if (r.past) "$small ago" else small, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
    editing?.let { CountdownDialog(it) { editing = null } }
}

/**
 * Making or changing a countdown; other screens (an event's menu) may open it on a countdown
 * they made up. Enter in the name saves.
 */
@Composable
fun CountdownDialog(start: Countdown, onDismiss: () -> Unit) {
    val graph = LocalGraph.current
    var c by remember { mutableStateOf(start) }
    var pickDate by remember { mutableStateOf(false) }
    var pickTime by remember { mutableStateOf(false) }
    var pickColor by remember { mutableStateOf(false) }
    // Save and Delete act once: a second press before the dialog closes would add the countdown twice.
    var done by remember { mutableStateOf(false) }
    val store = graph.store.countdowns
    fun save() {
        if (done || c.title.isBlank()) return
        done = true
        val next = c.copy(title = c.title.trim())
        graph.write({ store.save(next) })
        onDismiss()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (start.id == 0L) "New countdown" else "Edit countdown") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(c.icon.orEmpty(), { c = c.copy(icon = iconText(it)) }, Modifier.width(72.dp), singleLine = true, label = { Text("Emoji") })
                    OutlinedTextField(c.title, { c = c.copy(title = it) }, Modifier.weight(1f).padding(start = 8.dp), singleLine = true, label = { Text("Name") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { save() }))
                }
                Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(true, { pickDate = true }, { Text(mediumDate(c.target.date)) })
                    FilterChip(!c.allDay, { pickTime = true }, { Text(if (c.allDay) "Add a time" else Fmt.time(c.target.time)) })
                    if (!c.allDay) TextButton(onClick = { c = c.copy(allDay = true, target = c.target.date.atStartOfDay()) }) { Text("All day") }
                }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Every year")
                        Text("For birthdays and anniversaries: counts to the next one", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(c.yearly, { c = c.copy(yearly = it) })
                }
                Text("Colour", Modifier.padding(top = 12.dp, bottom = 4.dp), style = MaterialTheme.typography.labelLarge)
                Box(
                    Modifier.size(36.dp).clip(CircleShape).background(Color(c.color)).border(2.dp, MaterialTheme.colorScheme.outline, CircleShape)
                        .clickable(onClickLabel = "Colour") { pickColor = true },
                )
                if (start.id != 0L) TextButton(onClick = {
                    if (done) return@TextButton
                    done = true
                    graph.write({ store.delete(start.id) }) { undo ->
                        graph.sayUndo("“${start.title}” deleted") { graph.write({ undo() }) }
                    }
                    onDismiss()
                }, modifier = Modifier.padding(top = 8.dp)) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(enabled = c.title.isNotBlank() && !done, onClick = { save() }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
    if (pickDate) DateDialog(c.target.date, onPick = { c = c.copy(target = LocalDateTime(it, c.target.time)); pickDate = false }, onDismiss = { pickDate = false })
    if (pickTime) TimeDialog(if (c.allDay) LocalTime(9, 0) else c.target.time, onPick = { c = c.copy(allDay = false, target = LocalDateTime(c.target.date, it)); pickTime = false }, onDismiss = { pickTime = false })
    if (pickColor) ColorPickerDialog(c.color, onPick = { v -> if (v != null) c = c.copy(color = v); pickColor = false }, onDismiss = { pickColor = false })
}
