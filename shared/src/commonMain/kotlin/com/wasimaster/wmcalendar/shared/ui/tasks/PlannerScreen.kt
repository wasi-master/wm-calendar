package com.wasimaster.wmcalendar.shared.ui.tasks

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.engine.Planner
import com.wasimaster.wmcalendar.engine.Tasks
import com.wasimaster.wmcalendar.shared.LocalGraph
import com.wasimaster.wmcalendar.shared.S
import com.wasimaster.wmcalendar.shared.ui.common.Fmt
import com.wasimaster.wmcalendar.shared.ui.common.ScreenScaffold
import com.wasimaster.wmcalendar.shared.ui.editor.change
import com.wasimaster.wmcalendar.shared.ui.editor.rememberNow
import com.wasimaster.wmcalendar.shared.ui.editor.rememberZone
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.ChevronLeft
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.ChevronRight
import com.wasimaster.wmsuite.time.atStartOfDay
import com.wasimaster.wmsuite.time.minusDays
import com.wasimaster.wmsuite.time.plusDays
import com.wasimaster.wmsuite.time.plusMinutes
import kotlin.time.Duration.Companion.minutes

/**
 * Time blocking: the day's events with the free time between them, and the tasks still to
 * plan. Pick tasks, then press a free stretch (or Fit) and they are put there, each as long as
 * the task length setting. Alt+Left and Alt+Right move a day.
 */
@Composable
fun PlannerScreen(taskId: Long?, onBack: () -> Unit) {
    val graph = LocalGraph.current
    val p = graph.prefs
    val zone = rememberZone()
    val now = rememberNow()
    val today = now.date
    var day by remember { mutableStateOf(today) }
    val tasks by remember { graph.store.tasksFlow() }.collectAsState(initial = emptyList())
    val range = remember(day) { DayRange.of(day) }
    val events by remember(range, zone) { graph.store.instances(range, zone) }.collectAsState(initial = emptyList())
    var picked by remember { mutableStateOf(listOfNotNull(taskId)) }
    val length = p[S.taskLength].minutes

    val toPlan = tasks.filter { t -> !t.isDone && (Tasks.whenOf(t)?.let { w -> w.isAllDay && w.date <= day } ?: true) }.sortedWith(Tasks.order)
    val dayStart = day.atStartOfDay().plusMinutes(p[S.workStart])
    val dayEnd = day.atStartOfDay().plusMinutes(p[S.workEnd]).let { if (it <= dayStart) day.plusDays(1).atStartOfDay() else it }
    val from = if (day == today) maxOf(dayStart, now) else dayStart
    val timed = events.filter { !it.allDay && !(it.isTask && it.done) }
    val busy = timed.filter { it.busy || it.isTask }.map { it.startLocal to it.endLocal }
    val gaps = if (from < dayEnd) Planner.gaps(busy, from, dayEnd) else emptyList()

    fun place(into: List<Planner.Gap>) {
        val chosen = toPlan.filter { it.id in picked }
        val spots = Planner.fit(chosen.map { it.id to length }, into)
        if (spots.isEmpty()) { graph.say("No free stretch is long enough. Shorten the task length in Settings, Tasks."); return }
        val placed = chosen.mapNotNull { t -> spots[t.id]?.let { Tasks.schedule(t, it, length, zone) } }
        picked = picked - spots.keys
        graph.change { graph.store.putAll(placed, if (placed.size == 1) "1 task planned" else "${placed.size} tasks planned") }
    }

    ScreenScaffold(
        title = "Plan the day",
        onBack = onBack,
        modifier = Modifier.onPreviewKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown || !e.isAltPressed) return@onPreviewKeyEvent false
            when (e.key) {
                Key.DirectionLeft -> { day = day.minusDays(1); true }
                Key.DirectionRight -> { day = day.plusDays(1); true }
                else -> false
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(Modifier.widthIn(max = 760.dp).fillMaxSize(), contentPadding = PaddingValues(bottom = 48.dp)) {
                item {
                    // The row flips right to left; the arrows are not mirrored icons, so they swap to keep pointing outward.
                    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { day = day.minusDays(1) }) { Icon(if (rtl) Icons.Outlined.ChevronRight else Icons.Outlined.ChevronLeft, "Previous") }
                        Text(Fmt.dayLong(day), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        IconButton(onClick = { day = day.plusDays(1) }) { Icon(if (rtl) Icons.Outlined.ChevronLeft else Icons.Outlined.ChevronRight, "Next") }
                    }
                }
                item { Section("To plan (${toPlan.size})") }
                if (toPlan.isEmpty()) item { Text("No tasks left to plan for this day.", Modifier.padding(horizontal = 20.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                for (t in toPlan) item(key = "t${t.id}") {
                    // One checkbox for a screen reader, the row and its box together.
                    Row(Modifier.fillMaxWidth().toggleable(t.id in picked, role = Role.Checkbox) { on -> picked = if (on) picked + t.id else picked - t.id }.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(t.id in picked, null, Modifier.minimumInteractiveComponentSize())
                        Column(Modifier.weight(1f)) {
                            Text(t.title)
                            taskWhen(t, today, zone)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }
                }
                if (toPlan.isNotEmpty()) item {
                    Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.End) {
                        Button(enabled = picked.isNotEmpty() && gaps.isNotEmpty(), onClick = { place(gaps) }) { Text("Fit into free time") }
                    }
                }
                item { Section("The day") }
                // Events and free stretches in time order.
                val rows = (timed.map { it.startLocal to (it as Any) } + gaps.map { it.start to (it as Any) }).sortedBy { it.first }
                if (rows.isEmpty()) item { Text("No free time left in working hours on this day.", Modifier.padding(horizontal = 20.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                for ((_, r) in rows) item {
                    when (r) {
                        is Instance -> EventLine(r, Color(r.color))
                        is Planner.Gap -> GapLine(r, active = picked.isNotEmpty()) { if (picked.isNotEmpty()) place(listOf(r)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Section(text: String) {
    Text(text, Modifier.padding(start = 20.dp, top = 20.dp, bottom = 4.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun EventLine(i: Instance, color: Color) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(Fmt.time(i.startLocal), Modifier.width(72.dp), style = MaterialTheme.typography.bodySmall)
        Box(Modifier.width(4.dp).height(40.dp).clip(CircleShape).background(color))
        Column(Modifier.padding(start = 12.dp)) {
            Text(i.title.ifBlank { "(No title)" }, style = MaterialTheme.typography.bodyMedium)
            Text(Fmt.time(i.startLocal) + " – " + Fmt.time(i.endLocal), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun GapLine(g: Planner.Gap, active: Boolean, onTap: () -> Unit) {
    val len = Fmt.minutes(g.length.inWholeMinutes)
    val span = Fmt.time(g.start) + " – " + Fmt.time(g.end)
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(Fmt.time(g.start), Modifier.width(72.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box(
            Modifier.weight(1f).clip(MaterialTheme.shapes.medium)
                .border(1.dp, if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium)
                .clickable(enabled = active, onClick = onTap).padding(12.dp),
        ) {
            Text(
                if (active) "Put here: $span · $len free" else "Free $span · $len",
                style = MaterialTheme.typography.bodySmall, color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
