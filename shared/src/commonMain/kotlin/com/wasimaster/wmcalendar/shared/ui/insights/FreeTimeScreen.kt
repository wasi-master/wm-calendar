package com.wasimaster.wmcalendar.shared.ui.insights

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.engine.Availability
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.platform.IoDispatcher
import com.wasimaster.wmcalendar.shared.LocalGraph
import com.wasimaster.wmcalendar.shared.LocalHost
import com.wasimaster.wmcalendar.shared.S
import com.wasimaster.wmcalendar.shared.ui.common.Fmt
import com.wasimaster.wmcalendar.shared.ui.editor.Group
import com.wasimaster.wmcalendar.shared.ui.editor.GroupScreen
import com.wasimaster.wmcalendar.shared.ui.editor.Line
import com.wasimaster.wmcalendar.shared.ui.editor.rememberNow
import com.wasimaster.wmcalendar.shared.ui.editor.rememberZone
import com.wasimaster.wmcalendar.shared.ui.editor.shortDate
import com.wasimaster.wmcalendar.shared.ui.editor.weekendOf
import com.wasimaster.wmcalendar.shared.ui.zones.ZonePickerDialog
import com.wasimaster.wmsuite.time.plusDays
import com.wasimaster.wmsuite.time.zoneOrNull
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.offsetAt
import kotlin.time.Duration.Companion.minutes

/**
 * The person's free times over the next days, written out to paste into a message: in the
 * other person's time zone when it differs, with the person's own beside it. No booking page,
 * no server; the text is all that leaves, and only when the person copies it.
 */
@Composable
fun FreeTimeScreen(onBack: () -> Unit) {
    val graph = LocalGraph.current
    val host = LocalHost.current
    val p = graph.prefs
    val zone = rememberZone()
    val now = rememberNow()
    var picking by remember { mutableStateOf(false) }
    val theirs = zoneOrNull(p[S.freeZone]) ?: zone
    val changed by graph.store.changes.collectAsState()
    val daysOff = weekendOf(p)
    // Keyed on all it reads: a new zone or weekend, and the minute moving on past a slot's start, give new times.
    val slots by produceState(emptyList<Availability.Slot>(), changed, p[S.freeDays], p[S.freeLength], p[S.workStart], p[S.workEnd], now, zone, daysOff) {
        value = withContext(IoDispatcher) {
            val days = p[S.freeDays].coerceAtLeast(1)
            // One query for the whole span; the gaps keep only what falls inside each day's hours.
            val all = graph.store.queryInstances(DayRange(now.date, now.date.plusDays(days - 1)), zone)
            Availability.free(
                busy = { d -> all.filter { it.startLocal.date <= d } },
                from = now.date, days = days, workStart = p[S.workStart], workEnd = p[S.workEnd],
                min = p[S.freeLength].minutes, now = now, zone = zone, daysOff = daysOff,
            )
        }
    }
    val text = freeText(slots, theirs, zone)
    GroupScreen(title = "Share free times", onBack = onBack) {
        Group("Free times to send") {
            Line(title = "Their time zone", subtitle = if (theirs == zone) "Your own time zone" else theirs.id, onClick = { picking = true })
            SelectionContainer {
                Text(
                    if (slots.isEmpty()) "No free time in those days" else text,
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), style = MaterialTheme.typography.bodyMedium,
                )
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(enabled = slots.isNotEmpty(), onClick = {
                    host.copyText(text)
                    graph.say("Copied")
                }) { Text("Copy") }
            }
        }
    }
    if (picking) ZonePickerDialog("Their time zone", withNone = true, onPick = { p[S.freeZone] = it.orEmpty(); picking = false }, onDismiss = { picking = false })
}

/** "Tue 25 Nov: 11:00–13:00, 14:00–17:00", one line a day, in [theirs]; the person's own times in brackets when it differs. */
fun freeText(slots: List<Availability.Slot>, theirs: TimeZone, mine: TimeZone): String {
    // Two names for one set of rules (Asia/Calcutta, Asia/Kolkata) are not told apart: only the offsets matter.
    val other = theirs != mine && slots.any { s -> s.start.toInstant().let { theirs.offsetAt(it) != mine.offsetAt(it) } }
    val lines = slots.map { Availability.inZone(it, theirs) to it }.groupBy { it.first.start.toLocalDate() }.map { (d, list) ->
        shortDate(d) + ": " + list.joinToString(", ") { (t, m) ->
            Fmt.time(t.start.toLocalTime()) + "–" + Fmt.time(t.end.toLocalTime()) + if (other) " (" + Fmt.time(m.start.toLocalTime()) + "–" + Fmt.time(m.end.toLocalTime()) + ")" else ""
        }
    }
    return "I’m free at these times (${theirs.id}):\n" + lines.joinToString("\n")
}
