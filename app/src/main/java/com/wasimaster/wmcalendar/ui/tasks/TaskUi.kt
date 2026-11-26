package com.wasimaster.wmcalendar.ui.tasks

import androidx.compose.foundation.selection.toggleable
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.CollectionType
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.Route
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.Tasks
import com.wasimaster.wmcalendar.settings.Looks
import com.wasimaster.wmcalendar.ui.AppHost
import com.wasimaster.wmcalendar.ui.LocalHost
import com.wasimaster.wmcalendar.ui.kit.LocalMotion
import com.wasimaster.wmcalendar.ui.kit.rememberHaptics
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Flag
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Repeat
import androidx.compose.material.icons.Icons
import com.wasimaster.wmsuite.time.isBefore
import com.wasimaster.wmsuite.time.minusDays
import com.wasimaster.wmsuite.time.plusDays
import com.wasimaster.wmsuite.time.toLocalTime
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toJavaLocalDate
import kotlinx.datetime.toJavaLocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** The lists tasks can go in, and the one made when there is none yet. */
object TaskLists {
    fun writable(colls: List<Collection>) = colls.filter { it.holdsTasks && !it.readOnly && it.route == Route.ACTIVE }

    /** The list a new task goes to: [preferred] if it still takes tasks, else the first, else a new "Tasks" list here. */
    suspend fun target(host: AppHost, preferred: Long?): Long {
        val w = writable(host.store.collections.value)
        w.firstOrNull { it.id == preferred }?.let { return it.id }
        w.firstOrNull { it.type == CollectionType.TASKS }?.let { return it.id }
        w.firstOrNull()?.let { return it.id }
        // Made off the main thread: the first time, it is a write.
        val account = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { host.store.localAccount(host.context.getString(R.string.starter_account)) }
        return host.store.saveCollection(
            Collection(accountId = account, source = SourceKind.LOCAL, name = host.context.getString(R.string.tasks_list_name), color = 0xFF2E7D5B.toInt(), type = CollectionType.TASKS, defaultAlarms = emptyList(), defaultAllDayAlarms = emptyList()),
            actor = "you",
        )
    }
}

/** When a task is for, said briefly: "Today", "Tomorrow 14:00", "Mon 30 Nov". */
@Composable
fun taskWhen(task: Item, today: LocalDate): String? {
    val context = LocalContext.current
    val host = LocalHost.current
    val w = Tasks.whenOf(task) ?: return null
    // On the person's clock: a task due 09:00 in New York is tomorrow evening in Dhaka, not today.
    val day = Tasks.dayOf(task, host.zone) ?: return null
    val dayText = when (day) {
        today -> stringResource(R.string.today)
        today.plusDays(1) -> stringResource(R.string.tomorrow)
        today.minusDays(1) -> stringResource(R.string.yesterday)
        else -> day.toJavaLocalDate().format(DateTimeFormatter.ofPattern(if (day.year == today.year) "EEE d MMM" else "d MMM yyyy", Locale.getDefault()))
    }
    if (w.isAllDay) return dayText
    val time = w.localIn(host.zone).toLocalTime().toJavaLocalTime().format(DateTimeFormatter.ofPattern(if (Looks.use24h(context, host.prefs)) "HH:mm" else "h:mm a", Locale.getDefault()))
    return "$dayText $time"
}

/** A round box that draws its tick when done, and undraws it when not. */
@Composable
fun TaskCheck(done: Boolean, color: Color, onToggle: () -> Unit, size: Dp = 24.dp, modifier: Modifier = Modifier) {
    val motion = LocalMotion.current
    val progress by animateFloatAsState(if (done) 1f else 0f, motion.glide(), label = "tick")
    val haptics = rememberHaptics()
    val label = stringResource(R.string.task_done)
    Box(
        modifier.size(size + 16.dp).clip(CircleShape)
            // Checked or not, as TalkBack says it for any checkbox: a "✓" state was read out as "check mark" or nothing.
            .toggleable(done, role = Role.Checkbox) { if (!done) haptics.confirm() else haptics.click(); onToggle() }
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(size)) {
            val r = this.size.minDimension / 2
            val stroke = 2.dp.toPx()
            drawCircle(color, r - stroke / 2, style = Stroke(stroke))
            if (progress > 0f) {
                drawCircle(color.copy(alpha = 0.18f * progress), r - stroke)
                val path = Path().apply {
                    moveTo(r * 0.55f, r * 1.02f)
                    lineTo(r * 0.88f, r * 1.35f)
                    lineTo(r * 1.48f, r * 0.68f)
                }
                val m = PathMeasure().apply { setPath(path, false) }
                val part = Path()
                m.getSegment(0f, m.length * progress, part, true)
                drawPath(part, color, style = Stroke(stroke * 1.2f, cap = StrokeCap.Round))
            }
        }
    }
}

/** One task in a list: its box, title, when, and what else it carries. */
@Composable
fun TaskRow(
    task: Item, color: Color, today: LocalDate, subtasks: Int, subtasksDone: Int,
    onToggle: () -> Unit, onOpen: () -> Unit, onLongPress: () -> Unit, indent: Boolean = false, selected: Boolean = false,
) {
    // The day in the app's zone, as [today] is: the task's own zone can put it a day either side.
    val overdue = !task.isDone && Tasks.dayOf(task, LocalHost.current.zone)?.isBefore(today) == true
    Row(
        Modifier.fillMaxWidth()
            .let { if (selected) it.padding(horizontal = 4.dp).clip(MaterialTheme.shapes.medium) else it }
            .combinedClickable(onClick = onOpen, onLongClick = onLongPress)
            .padding(start = if (indent) 36.dp else 4.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TaskCheck(task.isDone, color, onToggle)
        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
            Text(
                task.title.ifBlank { stringResource(R.string.untitled_task) }, maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyLarge,
                textDecoration = if (task.isDone) TextDecoration.LineThrough else null,
                color = if (task.isDone) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            )
            val w = taskWhen(task, today)
            if (w != null || subtasks > 0 || task.isRecurring || task.description.isNotBlank()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    // Overdue is said, not only coloured red.
                    val overdueWord = stringResource(R.string.tasks_overdue)
                    w?.let { Text(it, Modifier.semantics { if (overdue) contentDescription = "$it, $overdueWord" }, style = MaterialTheme.typography.bodySmall, color = if (overdue) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant) }
                    if (task.isRecurring) Icon(Icons.Outlined.Repeat, stringResource(R.string.repeats), Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (subtasks > 0) Text("$subtasksDone/$subtasks", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (task.description.isNotBlank() && w == null) Text(task.description.lineSequence().first(), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (task.priority in 1..4) {
            Spacer(Modifier.width(8.dp))
            Icon(Icons.Outlined.Flag, stringResource(R.string.priority_high), Modifier.size(18.dp), tint = MaterialTheme.colorScheme.error)
        } else if (task.priority == 5) {
            Spacer(Modifier.width(8.dp))
            Icon(Icons.Outlined.Flag, stringResource(R.string.priority_medium), Modifier.size(18.dp), tint = MaterialTheme.colorScheme.tertiary)
        }
    }
}

/** Ticks or unticks [task] with Undo; a repeating one moves on to its next date. */
fun toggleTask(host: AppHost, task: Item) {
    val next = if (task.isDone) Tasks.reopen(task) else Tasks.complete(task, kotlin.time.Clock.System.now())
    val label = when {
        task.isDone -> host.context.getString(R.string.task_reopened, task.title)
        next.isDone -> host.context.getString(R.string.task_completed, task.title)
        else -> host.context.getString(R.string.task_next, task.title)
    }
    host.change { host.store.put(next, label) }
}
