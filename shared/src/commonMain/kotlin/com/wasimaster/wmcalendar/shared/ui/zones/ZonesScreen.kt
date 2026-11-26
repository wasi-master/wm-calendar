package com.wasimaster.wmcalendar.shared.ui.zones

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.shared.EditorTarget
import com.wasimaster.wmcalendar.shared.LocalGraph
import com.wasimaster.wmcalendar.shared.LocalNavigator
import com.wasimaster.wmcalendar.shared.Route
import com.wasimaster.wmcalendar.shared.S
import com.wasimaster.wmcalendar.shared.ui.common.Fmt
import com.wasimaster.wmcalendar.shared.ui.editor.Group
import com.wasimaster.wmcalendar.shared.ui.editor.GroupScreen
import com.wasimaster.wmcalendar.shared.ui.editor.clockText
import com.wasimaster.wmcalendar.shared.ui.editor.rememberNow
import com.wasimaster.wmcalendar.shared.ui.editor.rememberZone
import com.wasimaster.wmcalendar.shared.ui.editor.sayUndo
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Close
import com.wasimaster.wmsuite.platform.availableZoneIds
import com.wasimaster.wmsuite.platform.dayName
import com.wasimaster.wmsuite.time.minusDays
import com.wasimaster.wmsuite.time.plusDays
import com.wasimaster.wmsuite.time.plusMinutes
import com.wasimaster.wmsuite.time.zoneOrNull
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.math.roundToInt

/** [hour] o'clock on [day] at home, as the wall time it is in [zone]. */
private fun hourIn(day: LocalDate, hour: Int, home: TimeZone, zone: TimeZone): LocalDateTime =
    LocalDateTime(day, LocalTime(hour, 0)).toInstant(home).toLocalDateTime(zone)

/** "Asia/Kolkata" as "Kolkata", "America/New_York" as "New York". */
private fun cityOf(zone: TimeZone): String = zone.id.substringAfterLast('/').replace('_', ' ')

/**
 * Time zones side by side for one day: an hour picked in one shows what it is everywhere else,
 * with each zone's working hours lit. For finding a time that suits people in other places.
 * An hour bar takes the arrow keys once it has focus.
 */
@Composable
fun ZonesScreen(onBack: () -> Unit) {
    val graph = LocalGraph.current
    val nav = LocalNavigator.current
    val p = graph.prefs
    val home = rememberZone()
    val now = rememberNow()
    val zones = (listOf(home) + p[S.zonesList].lines().map { it.trim() }.filter { it.isNotEmpty() }.mapNotNull { zoneOrNull(it) }.filter { it != home })
        // One row a zone: a line written twice (" Asia/Dhaka") would repeat one.
        .distinct()
    var day by remember { mutableStateOf(now.date) }
    var hour by remember { mutableIntStateOf(now.hour) }
    var picking by remember { mutableStateOf(false) }
    val work = p[S.workStart] / 60 until (p[S.workEnd] + 59) / 60
    GroupScreen(title = "Time zones", onBack = onBack) {
        Group(Fmt.dayLong(day), info = "Click an hour to see it in every zone. Lit hours are working hours there, on weekdays.") {
            Row(Modifier.padding(horizontal = 8.dp)) {
                TextButton(onClick = { day = day.minusDays(1) }) { Text("Day before") }
                TextButton(onClick = { day = day.plusDays(1) }) { Text("Day after") }
            }
            for (z in zones) {
                val at = hourIn(day, hour, home, z)
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(cityOf(z), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                        Text(Fmt.time(at.time) + (if (at.date != day) " (" + dayName(at.date.dayOfWeek, short = true) + ")" else ""), style = MaterialTheme.typography.labelLarge)
                        if (z != home) IconButton(onClick = {
                            val before = p[S.zonesList]
                            p[S.zonesList] = before.lines().filter { it.trim() != z.id }.joinToString("\n")
                            graph.sayUndo("Removed ${z.id}") { p[S.zonesList] = before }
                        }) { Icon(Icons.Outlined.Close, "Delete") }
                    }
                    // One cell per home hour, showing that hour's time in this zone.
                    val lit = MaterialTheme.colorScheme.primaryContainer
                    val dark = MaterialTheme.colorScheme.surfaceVariant
                    val pick = MaterialTheme.colorScheme.primary
                    // An hour bar is a slider to a screen reader: it reads the hour picked, and moves by steps.
                    val hourLabel = "Hour in ${cityOf(z)}"
                    val hourNow = Fmt.time(at.time)
                    Canvas(
                        Modifier.fillMaxWidth().height(28.dp)
                            .pointerInput(Unit) { detectTapGestures { o -> hour = (o.x / (size.width / 24f)).toInt().coerceIn(0, 23) } }
                            .onKeyEvent { e ->
                                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                                when (e.key) {
                                    Key.DirectionLeft -> { hour = (hour - 1).coerceAtLeast(0); true }
                                    Key.DirectionRight -> { hour = (hour + 1).coerceAtMost(23); true }
                                    else -> false
                                }
                            }
                            .focusable()
                            .semantics {
                                contentDescription = hourLabel
                                stateDescription = hourNow
                                progressBarRangeInfo = ProgressBarRangeInfo(hour.toFloat(), 0f..23f, 22)
                                setProgress { v -> hour = v.roundToInt().coerceIn(0, 23); true }
                            },
                    ) {
                        val cw = size.width / 24f
                        for (h in 0 until 24) {
                            val local = hourIn(day, h, home, z)
                            val working = local.hour in work && local.dayOfWeek.isoDayNumber <= 5
                            drawRoundRect(if (working) lit else dark, Offset(h * cw + 1, 0f), Size(cw - 2, size.height), CornerRadius(4f, 4f))
                        }
                        drawRoundRect(pick, Offset(hour * cw, 0f), Size(cw, size.height), CornerRadius(4f, 4f), style = Stroke(width = 4f))
                    }
                }
            }
            Row(Modifier.padding(8.dp)) {
                TextButton(onClick = { picking = true }) { Text("Add a time zone") }
                TextButton(onClick = {
                    val t = LocalDateTime(day, LocalTime(hour, 0))
                    nav.go(Route.Editor(EditorTarget.New(start = t, end = t.plusMinutes(p[S.defaultLength]))))
                }) { Text("New event at ${clockText(hour * 60)}") }
            }
        }
    }
    if (picking) ZonePickerDialog("Add a time zone", withNone = false, onPick = { z ->
        if (z != null) p[S.zonesList] = (p[S.zonesList].lines().filter { it.isNotBlank() } + z).distinct().joinToString("\n")
        picking = false
    }, onDismiss = { picking = false })
}

/**
 * A time zone by its id, from every one this platform knows, narrowed as the person types;
 * Enter takes the first match. With [withNone], a first row for "your own time zone" picks null.
 */
@Composable
internal fun ZonePickerDialog(title: String, withNone: Boolean, onPick: (String?) -> Unit, onDismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val all = remember { availableZoneIds().filter { '/' in it || it == "UTC" }.sorted() }
    val words = query.trim().lowercase().replace(' ', '_')
    val shown = if (words.isEmpty()) all else all.filter { words in it.lowercase() }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(
                    query, { query = it }, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true, placeholder = { Text("Search") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { shown.firstOrNull()?.let(onPick) }),
                )
                LazyColumn(Modifier.fillMaxWidth().height(360.dp).padding(top = 8.dp)) {
                    if (withNone && words.isEmpty()) item {
                        Text("Your own time zone", Modifier.fillMaxWidth().clickable { onPick(null) }.padding(horizontal = 8.dp, vertical = 12.dp), style = MaterialTheme.typography.bodyLarge)
                    }
                    items(shown, key = { it }) { id ->
                        Text(id.replace('_', ' '), Modifier.fillMaxWidth().clickable { onPick(id) }.padding(horizontal = 8.dp, vertical = 12.dp), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
