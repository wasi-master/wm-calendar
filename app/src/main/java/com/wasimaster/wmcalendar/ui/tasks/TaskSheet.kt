package com.wasimaster.wmcalendar.ui.tasks

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.engine.Alarm
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.Tasks
import com.wasimaster.wmcalendar.settings.Looks
import com.wasimaster.wmcalendar.ui.LocalHost
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Delete
import com.wasimaster.wmsuite.calendar.Freq
import com.wasimaster.wmsuite.calendar.RecurrenceRule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toJavaLocalDate
import kotlinx.datetime.toJavaLocalTime
import kotlin.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What a task sheet is open on: a task, or a new one (under [parentUid] for a subtask). */
sealed interface TaskTarget {
    data class Edit(val id: Long) : TaskTarget
    data class New(val day: LocalDate?, val parentUid: String? = null, val listId: Long? = null) : TaskTarget
}

/** A sheet's target for saved state, so the sheet open over a list comes back after a rotation or the app being killed. */
val TaskTargetSaver = listSaver<TaskTarget, Any?>(
    save = { t ->
        when (t) {
            is TaskTarget.Edit -> listOf("edit", t.id)
            is TaskTarget.New -> listOf("new", t.day?.toString(), t.parentUid, t.listId)
        }
    },
    // A shape this build does not know (saved by another version) opens no sheet rather than crashing.
    restore = { l ->
        runCatching {
            if (l[0] == "edit") TaskTarget.Edit(l[1] as Long)
            else TaskTarget.New((l[1] as String?)?.let { LocalDate.parse(it) }, l[2] as String?, l[3] as Long?)
        }.getOrNull()
    },
)

private data class TaskDraft(
    val title: String, val notes: String, val day: LocalDate?, val time: LocalTime?, val priority: Int, val repeat: Freq?, val listId: Long, val remind: Boolean,
)

/** What was typed on the sheet, field by field. */
private val DraftSaver = listSaver<TaskDraft?, Any?>(
    save = { d -> d?.let { listOf(it.title, it.notes, it.day?.toString(), it.time?.toString(), it.priority, it.repeat?.name, it.listId, it.remind) }.orEmpty() },
    restore = { l ->
        if (l.size != 8) null
        else runCatching {
            TaskDraft(
                l[0] as String, l[1] as String, (l[2] as String?)?.let { LocalDate.parse(it) }, (l[3] as String?)?.let { LocalTime.parse(it) },
                l[4] as Int, (l[5] as String?)?.let { Freq.valueOf(it) }, l[6] as Long, l[7] as Boolean,
            )
        }.getOrNull()
    },
)

/** Everything about one task on one sheet: title, notes, date, time, priority, repeat, list, subtasks. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TaskSheet(target: TaskTarget, onDismiss: () -> Unit, onOpenSubtask: (TaskTarget) -> Unit) {
    val host = LocalHost.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colls by host.store.collections.collectAsState()
    val lists = TaskLists.writable(colls)
    val allTasks by remember { host.store.tasksFlow(all = true) }.collectAsState(initial = emptyList())
    val editId = (target as? TaskTarget.Edit)?.id
    // Until the list arrives, the task is read off the main thread: a database read from here would run on every frame.
    val fetched by produceState<Item?>(null, editId) { value = editId?.let { id -> withContext(Dispatchers.IO) { host.store.itemNow(id) } } }
    val existing = editId?.let { id -> allTasks.firstOrNull { it.id == id } ?: fetched }
    val today = host.today
    // What was typed, saved with the sheet: after a rotation it is put back over the task as stored.
    var kept by rememberSaveable(target, stateSaver = DraftSaver) { mutableStateOf<TaskDraft?>(null) }
    var draft by remember(existing?.id) {
        mutableStateOf(
            Snapshot.withoutReadObservation { kept } ?: existing?.let { t ->
                val w = Tasks.whenOf(t)
                TaskDraft(t.title, t.description, w?.date, w?.takeIf { !it.isAllDay }?.local?.toLocalTime(), t.priority, t.rules.firstOrNull()?.freq, t.collectionId, t.alarms.isNotEmpty())
            // An Edit whose task has just gone (deleted here or by a sync) lands here too: no cast to New, or it crashes.
            } ?: (target as? TaskTarget.New).let { n -> TaskDraft("", "", n?.day, null, 0, null, n?.listId ?: lists.firstOrNull()?.id ?: 0, host.prefs[com.wasimaster.wmcalendar.settings.S.taskRemind]) },
        )
    }
    // Only once the sheet shows its task: the blank form of the moment before is not what was typed.
    if (editId == null || existing != null) androidx.compose.runtime.SideEffect { kept = draft }
    var pickDate by rememberSaveable { mutableStateOf(false) }
    var pickTime by rememberSaveable { mutableStateOf(false) }
    var listMenu by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    // Delete and the tick close the sheet: a second tap before it goes would act twice.
    var deleting by remember { mutableStateOf(false) }
    val use24 = Looks.use24h(context, host.prefs)

    fun save(close: Boolean = true) {
        val d = draft
        if (d.title.isBlank() && existing == null) { if (close) onDismiss(); return }
        // A task still loading, or gone meanwhile: saving would make a second one.
        if (editId != null && existing == null) { if (close) onDismiss(); return }
        // Save, Done and the sheet's own dismissal can all land before the first save ends: add the task once.
        if (existing == null) { if (creating) return; creating = true }
        scope.launch {
          // A refused write (a read-only list, a full disk) is said rather than ending the app.
          try {
            val listId = TaskLists.target(host, d.listId.takeIf { it != 0L })
            val zone: TimeZone? = host.zone
            val base = existing ?: Tasks.new(listId, d.title.trim(), d.day, d.time, zone, today, d.priority, (target as? TaskTarget.New)?.parentUid)
            var t = Tasks.withDate(base, d.day, d.time, zone, today).copy(
                title = d.title.trim(), description = d.notes, priority = d.priority, collectionId = listId,
                rules = d.repeat?.let { listOf(RecurrenceRule(it)) } ?: emptyList(),
                alarms = if (d.remind && d.day != null) listOf(Alarm(minutesBefore = if (d.time == null) -9 * 60 else 0)) else emptyList(),
            )
            if (d.day == null) t = t.copy(rules = emptyList(), alarms = emptyList())
            if (existing == null) {
                val (_, token) = host.store.create(t, "you")
                host.offerUndo(token)
            } else if (t != existing) {
                if (t.collectionId != existing.collectionId) host.store.move(existing.id, t.collectionId, "you")
                host.offerUndo(host.store.put(t.copy(collectionId = t.collectionId), context.getString(R.string.task_changed, t.title)))
            }
            if (close) onDismiss()
          } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
          } catch (e: Exception) {
            creating = false
            host.say(e.message ?: e.javaClass.simpleName)
          }
        }
    }

    ModalBottomSheet(onDismissRequest = { save() }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (existing != null) TaskCheck(existing.isDone, Color(colls.firstOrNull { it.id == existing.collectionId }?.shownColor ?: 0xFF2E7D5B.toInt()), { if (!deleting) { deleting = true; toggleTask(host, existing); onDismiss() } })
                OutlinedTextField(
                    draft.title, { draft = draft.copy(title = it) }, Modifier.weight(1f),
                    placeholder = { Text(stringResource(if ((target as? TaskTarget.New)?.parentUid != null) R.string.subtask_hint else R.string.task_hint)) },
                    textStyle = MaterialTheme.typography.titleMedium, singleLine = false,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { save() }),
                )
                if (existing != null) IconButton(onClick = {
                    if (deleting) return@IconButton
                    deleting = true
                    // Its subtasks go with it, in the same undo.
                    val ids = listOf(existing.id) + allTasks.filter { it.parentUid == existing.uid }.map { it.id }
                    host.change { host.store.deleteAll(ids, context.getString(R.string.task_deleted, existing.title)) }
                    onDismiss()
                }) { Icon(Icons.Outlined.Delete, stringResource(R.string.delete)) }
            }
            OutlinedTextField(draft.notes, { draft = draft.copy(notes = it) }, Modifier.fillMaxWidth().padding(top = 8.dp), placeholder = { Text(stringResource(R.string.notes)) }, minLines = 2)

            Label(R.string.task_when)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(draft.day == null, { draft = draft.copy(day = null, time = null) }, { Text(stringResource(R.string.no_date)) })
                FilterChip(draft.day == today, { draft = draft.copy(day = today) }, { Text(stringResource(R.string.today)) })
                FilterChip(draft.day == today.plusDays(1), { draft = draft.copy(day = today.plusDays(1)) }, { Text(stringResource(R.string.tomorrow)) })
                val other = draft.day != null && draft.day != today && draft.day != today.plusDays(1)
                FilterChip(other, { pickDate = true }, { Text(if (other) draft.day!!.toJavaLocalDate().format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault())) else stringResource(R.string.pick_date)) })
                if (draft.day != null) {
                    if (draft.time == null) FilterChip(false, { pickTime = true }, { Text(stringResource(R.string.add_time)) })
                    else InputChip(true, { pickTime = true }, { Text(draft.time!!.toJavaLocalTime().format(DateTimeFormatter.ofPattern(if (use24) "HH:mm" else "h:mm a", Locale.getDefault()))) })
                    if (draft.time != null) TextButton(onClick = { draft = draft.copy(time = null) }) { Text(stringResource(R.string.all_day)) }
                }
            }
            if (draft.day != null) {
                Label(R.string.repeat)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((f, label) in listOf(null to R.string.repeat_none, Freq.DAILY to R.string.repeat_daily, Freq.WEEKLY to R.string.repeat_weekly, Freq.MONTHLY to R.string.repeat_monthly, Freq.YEARLY to R.string.repeat_yearly))
                        FilterChip(draft.repeat == f, { draft = draft.copy(repeat = f) }, { Text(stringResource(label)) })
                }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.task_remind_me), Modifier.weight(1f))
                    androidx.compose.material3.Switch(draft.remind, { draft = draft.copy(remind = it) })
                }
            }
            Label(R.string.priority)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((v, label) in listOf(0 to R.string.priority_none, 9 to R.string.priority_low, 5 to R.string.priority_medium, 1 to R.string.priority_high))
                    FilterChip(draft.priority == v, { draft = draft.copy(priority = v) }, { Text(stringResource(label)) })
            }
            if (lists.size > 1) {
                Label(R.string.task_list)
                Box {
                    val cur = lists.firstOrNull { it.id == draft.listId } ?: lists.first()
                    FilterChip(true, { listMenu = true }, { Text(cur.title) }, leadingIcon = { Box(Modifier.size(12.dp).clip(CircleShape).background(Color(cur.shownColor))) })
                    DropdownMenu(listMenu, { listMenu = false }) {
                        for (l in lists) DropdownMenuItem(text = { Text(l.title) }, onClick = { draft = draft.copy(listId = l.id); listMenu = false },
                            leadingIcon = { Box(Modifier.size(12.dp).clip(CircleShape).background(Color(l.shownColor))) })
                    }
                }
            }
            if (existing != null) {
                val subs = Tasks.children(existing, allTasks)
                Label(R.string.subtasks)
                for (s in subs) TaskRow(s, Color(colls.firstOrNull { it.id == s.collectionId }?.shownColor ?: 0), today, 0, 0, { toggleTask(host, s) }, { onOpenSubtask(TaskTarget.Edit(s.id)) }, {})
                TextButton(onClick = { save(close = false); onOpenSubtask(TaskTarget.New(null, existing.uid, existing.collectionId)) }) { Text(stringResource(R.string.add_subtask)) }
            }
            Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.End) {
                Button(onClick = { save() }, enabled = draft.title.isNotBlank()) { Text(stringResource(R.string.save)) }
            }
        }
    }

    if (pickDate) {
        val state = rememberDatePickerState(initialSelectedDateMillis = (draft.day ?: today).atStartOfDay().toInstant(TimeZone.UTC).toEpochMilli())
        DatePickerDialog(onDismissRequest = { pickDate = false }, confirmButton = {
            TextButton(onClick = {
                state.selectedDateMillis?.let { draft = draft.copy(day = Instant.ofEpochMilli(it).atZone(TimeZone.UTC).toLocalDate()) }
                pickDate = false
            }) { Text(stringResource(android.R.string.ok)) }
        }, dismissButton = { TextButton(onClick = { pickDate = false }) { Text(stringResource(android.R.string.cancel)) } }) { DatePicker(state) }
    }
    if (pickTime) {
        val t = draft.time ?: LocalTime.of(9, 0)
        val state = rememberTimePickerState(t.hour, t.minute, use24)
        AlertDialog(
            onDismissRequest = { pickTime = false },
            confirmButton = { TextButton(onClick = { draft = draft.copy(time = LocalTime.of(state.hour, state.minute)); pickTime = false }) { Text(stringResource(android.R.string.ok)) } },
            dismissButton = { TextButton(onClick = { pickTime = false }) { Text(stringResource(android.R.string.cancel)) } },
            text = { TimePicker(state) },
        )
    }
}

@Composable
private fun Label(res: Int) {
    Text(stringResource(res), Modifier.padding(top = 16.dp, bottom = 6.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
