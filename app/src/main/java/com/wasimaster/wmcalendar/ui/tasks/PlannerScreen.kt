package com.wasimaster.wmcalendar.ui.tasks

import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.Planner
import com.wasimaster.wmcalendar.engine.Tasks
import com.wasimaster.wmcalendar.settings.Looks
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmcalendar.ui.LocalHost
import com.wasimaster.wmcalendar.ui.calendar.longDate
import com.wasimaster.wmkeyboard.core.icons.symbols.automirrored.outlined.ArrowBack
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.ChevronLeft
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.ChevronRight
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.toJavaLocalDateTime
import kotlin.time.Duration
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Time blocking: the day's events with the free time between them, and the tasks still to
 * plan. Pick tasks, then tap a free stretch (or Fit) and they are put there, each as long as
 * the task length setting.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlannerScreen(preselect: Long?, onBack: () -> Unit) {
    val host = LocalHost.current
    val p = host.prefs
    val context = LocalContext.current
    val colls by host.store.collections.collectAsState()
    var day by rememberSaveable(stateSaver = com.wasimaster.wmcalendar.ui.common.LocalDateSaver) { mutableStateOf(host.today) }
    val tasks by remember { host.store.tasksFlow() }.collectAsState(initial = emptyList())
    val range = remember(day) { DayRange.of(day) }
    val events by remember(range, host.zone) { host.store.instances(range, host.zone) }.collectAsState(initial = emptyList())
    var picked by rememberSaveable { mutableStateOf(listOfNotNull(preselect)) }
    val use24 = Looks.use24h(context, p)
    val fmt = DateTimeFormatter.ofPattern(if (use24) "HH:mm" else "h:mm a", Locale.getDefault())
    val length = Duration.ofMinutes(p[S.taskLength].toLong())

    val toPlan = tasks.filter { t -> !t.isDone && (Tasks.whenOf(t)?.let { w -> w.isAllDay && !w.date.isAfter(day) } ?: true) }.sortedWith(Tasks.order)
    val dayStart = day.atStartOfDay().plusMinutes(p[S.workStart].toLong())
    val dayEnd = day.atStartOfDay().plusMinutes(p[S.workEnd].toLong()).let { if (it <= dayStart) day.plusDays(1).atStartOfDay() else it }
    val from = if (day == host.today) maxOf(dayStart, host.now) else dayStart
    val timed = events.filter { !it.allDay && !(it.isTask && it.done) }
    val busy = timed.filter { it.busy || it.isTask }.map { it.startLocal to it.endLocal }
    val gaps = if (from < dayEnd) Planner.gaps(busy, from, dayEnd) else emptyList()

    fun place(into: List<Planner.Gap>) {
        val chosen = toPlan.filter { it.id in picked }
        val spots = Planner.fit(chosen.map { it.id to length }, into)
        if (spots.isEmpty()) { host.say(context.getString(R.string.planner_no_room)); return }
        val placed = chosen.mapNotNull { t -> spots[t.id]?.let { Tasks.schedule(t, it, length, host.zone) } }
        picked = picked - spots.keys
        host.change { host.store.putAll(placed, context.resources.getQuantityString(R.plurals.planner_placed, placed.size, placed.size)) }
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.planner_title)) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back)) } },
        )
    }) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(bottom = 48.dp)) {
            item {
                // The row flips right to left; the arrows are not mirrored icons, so they swap to keep pointing outward.
                val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { day = day.minusDays(1) }) { Icon(if (rtl) Icons.Outlined.ChevronRight else Icons.Outlined.ChevronLeft, stringResource(R.string.previous)) }
                    Text(longDate(day), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    IconButton(onClick = { day = day.plusDays(1) }) { Icon(if (rtl) Icons.Outlined.ChevronLeft else Icons.Outlined.ChevronRight, stringResource(R.string.next)) }
                }
            }
            item { Section(stringResource(R.string.planner_to_plan, toPlan.size)) }
            if (toPlan.isEmpty()) item { Text(stringResource(R.string.planner_nothing), Modifier.padding(horizontal = 20.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            for (t in toPlan) item(key = "t${t.id}") {
                // One checkbox for TalkBack, the row and its box together, rather than a bare row and a box with no name.
                Row(Modifier.fillMaxWidth().toggleable(t.id in picked, role = Role.Checkbox) { on -> picked = if (on) picked + t.id else picked - t.id }.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(t.id in picked, null, Modifier.minimumInteractiveComponentSize())
                    Column(Modifier.weight(1f)) {
                        Text(t.title)
                        taskWhen(t, host.today)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
            }
            if (toPlan.isNotEmpty()) item {
                Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.End) {
                    Button(enabled = picked.isNotEmpty() && gaps.isNotEmpty(), onClick = { place(gaps) }) { Text(stringResource(R.string.planner_fit)) }
                }
            }
            item { Section(stringResource(R.string.planner_day)) }
            // Events and free stretches in time order.
            val rows = (timed.map { it.startLocal to (it as Any) } + gaps.map { it.start to (it as Any) }).sortedBy { it.first }
            if (rows.isEmpty()) item { Text(stringResource(R.string.planner_past), Modifier.padding(horizontal = 20.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            for ((_, r) in rows) item {
                when (r) {
                    is Instance -> EventLine(r, fmt, Color(r.color))
                    is Planner.Gap -> GapLine(r, fmt, active = picked.isNotEmpty()) { if (picked.isNotEmpty()) place(listOf(r)) }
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
private fun EventLine(i: Instance, fmt: DateTimeFormatter, color: Color) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(i.startLocal.toJavaLocalDateTime().format(fmt), Modifier.width(72.dp), style = MaterialTheme.typography.bodySmall)
        Box(Modifier.width(4.dp).height(40.dp).clip(CircleShape).background(color))
        Column(Modifier.padding(start = 12.dp)) {
            Text(i.title.ifBlank { stringResource(R.string.untitled) }, style = MaterialTheme.typography.bodyMedium)
            Text(i.startLocal.toJavaLocalDateTime().format(fmt) + " – " + i.endLocal.toJavaLocalDateTime().format(fmt), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun GapLine(g: Planner.Gap, fmt: DateTimeFormatter, active: Boolean, onTap: () -> Unit) {
    val mins = g.length.toMinutes()
    val len = if (mins >= 60) "${mins / 60} h" + (if (mins % 60 != 0L) " ${mins % 60} min" else "") else "$mins min"
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(g.start.toJavaLocalDateTime().format(fmt), Modifier.width(72.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box(
            Modifier.weight(1f).clip(MaterialTheme.shapes.medium)
                .border(1.dp, if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium)
                .clickable(enabled = active, onClick = onTap).padding(12.dp),
        ) {
            Text(
                stringResource(if (active) R.string.planner_gap_put else R.string.planner_gap, g.start.toJavaLocalDateTime().format(fmt), g.end.toJavaLocalDateTime().format(fmt), len),
                style = MaterialTheme.typography.bodySmall, color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
