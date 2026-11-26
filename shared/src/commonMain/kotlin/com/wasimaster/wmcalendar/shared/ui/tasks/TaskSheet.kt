@file:OptIn(ExperimentalLayoutApi::class)

package com.wasimaster.wmcalendar.shared.ui.tasks

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.wasimaster.wmcalendar.engine.Alarm
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.Tasks
import com.wasimaster.wmcalendar.engine.platform.IoDispatcher
import com.wasimaster.wmcalendar.shared.LocalGraph
import com.wasimaster.wmcalendar.shared.S
import com.wasimaster.wmcalendar.shared.ui.common.Fmt
import com.wasimaster.wmcalendar.shared.ui.editor.DateDialog
import com.wasimaster.wmcalendar.shared.ui.editor.TimeDialog
import com.wasimaster.wmcalendar.shared.ui.editor.change
import com.wasimaster.wmcalendar.shared.ui.editor.offerUndo
import com.wasimaster.wmcalendar.shared.ui.editor.rememberNow
import com.wasimaster.wmcalendar.shared.ui.editor.rememberZone
import com.wasimaster.wmcalendar.shared.ui.editor.shortDate
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Delete
import com.wasimaster.wmsuite.calendar.Freq
import com.wasimaster.wmsuite.calendar.RecurrenceRule
import com.wasimaster.wmsuite.time.plusDays
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/** What a task sheet is open on: a task, or a new one (under [parentUid] for a subtask), starting with [title]. */
sealed interface TaskTarget {
    data class Edit(val id: Long) : TaskTarget
    data class New(val day: LocalDate?, val parentUid: String? = null, val listId: Long? = null, val title: String = "") : TaskTarget
}

private data class TaskDraft(
    val title: String, val notes: String, val day: LocalDate?, val time: LocalTime?, val priority: Int, val repeat: Freq?, val listId: Long, val remind: Boolean,
)

/**
 * Everything about one task in one dialog: title, notes, date, time, priority, repeat, list,
 * subtasks. Closing it any way (Escape, a click outside) keeps what was typed, as on the phone;
 * Enter in the title and Ctrl+Enter anywhere save and close.
 */
@Composable
fun TaskSheet(target: TaskTarget, onDismiss: () -> Unit, onOpenSubtask: (TaskTarget) -> Unit) {
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    val zone = rememberZone()
    val today = rememberNow().date
    val colls by graph.store.collections.collectAsState()
    val lists = TaskLists.writable(colls)
    val allTasks by remember { graph.store.tasksFlow(all = true) }.collectAsState(initial = emptyList())
    val editId = (target as? TaskTarget.Edit)?.id
    // Until the list arrives, the task is read off the screen's thread.
    val fetched by produceState<Item?>(null, editId) { value = editId?.let { id -> withContext(IoDispatcher) { graph.store.itemNow(id) } } }
    val existing = editId?.let { id -> allTasks.firstOrNull { it.id == id } ?: fetched }
    var draft by remember(target, existing?.id) {
        mutableStateOf(
            existing?.let { t ->
                val w = Tasks.whenOf(t)
                TaskDraft(t.title, t.description, w?.date, w?.takeIf { !it.isAllDay }?.local?.time, t.priority, t.rules.firstOrNull()?.freq, t.collectionId, t.alarms.isNotEmpty())
            // An Edit whose task has just gone (deleted here or by a sync) lands here too: no cast to New, or it crashes.
            } ?: (target as? TaskTarget.New).let { n -> TaskDraft(n?.title.orEmpty(), "", n?.day, null, 0, null, n?.listId ?: lists.firstOrNull()?.id ?: 0, graph.prefs[S.taskRemind]) },
        )
    }
    var pickDate by remember { mutableStateOf(false) }
    var pickTime by remember { mutableStateOf(false) }
    var listMenu by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    // Delete and the tick close the sheet: a second press before it goes would act twice.
    var deleting by remember { mutableStateOf(false) }

    fun save(close: Boolean = true) {
        val d = draft
        if (d.title.isBlank() && existing == null) { if (close) onDismiss(); return }
        // A task still loading, or gone meanwhile: saving would make a second one.
        if (editId != null && existing == null) { if (close) onDismiss(); return }
        // Save, Enter and the dialog's own dismissal can all land before the first save ends: add the task once.
        if (existing == null) { if (creating) return; creating = true }
        scope.launch {
            // A refused write (a read-only list, a full disk) is said rather than ending the app.
            try {
                val listId = TaskLists.target(graph, d.listId.takeIf { it != 0L })
                val base = existing ?: Tasks.new(listId, d.title.trim(), d.day, d.time, zone, today, d.priority, (target as? TaskTarget.New)?.parentUid)
                var t = Tasks.withDate(base, d.day, d.time, zone, today).copy(
                    title = d.title.trim(), description = d.notes, priority = d.priority, collectionId = listId,
                    rules = d.repeat?.let { listOf(RecurrenceRule(it)) } ?: emptyList(),
                    alarms = if (d.remind && d.day != null) listOf(Alarm(minutesBefore = if (d.time == null) -9 * 60 else 0)) else emptyList(),
                )
                if (d.day == null) t = t.copy(rules = emptyList(), alarms = emptyList())
                if (existing == null) {
                    val (_, token) = graph.store.create(t, "you")
                    graph.offerUndo(token)
                } else if (t != existing) {
                    if (t.collectionId != existing.collectionId) graph.store.move(existing.id, t.collectionId, "you")
                    graph.offerUndo(graph.store.put(t, "“${t.title}” changed"))
                }
                if (close) onDismiss()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                creating = false
                graph.say(e.message ?: e::class.simpleName ?: "Could not save")
            }
        }
    }

    Dialog(onDismissRequest = { save() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(24.dp), shape = MaterialTheme.shapes.extraLarge, tonalElevation = 6.dp) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp).onPreviewKeyEvent { e ->
                    if (e.type == KeyEventType.KeyDown && (e.isCtrlPressed || e.isMetaPressed) && (e.key == Key.Enter || e.key == Key.NumPadEnter)) { save(); true } else false
                },
            ) {
                val focus = remember { FocusRequester() }
                LaunchedEffect(Unit) { if (existing == null) runCatching { focus.requestFocus() } }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (existing != null) TaskCheck(existing.isDone, Color(colls.firstOrNull { it.id == existing.collectionId }?.shownColor ?: 0xFF2E7D5B.toInt()), {
                        if (!deleting) { deleting = true; toggleTask(graph, existing); onDismiss() }
                    })
                    OutlinedTextField(
                        draft.title, { draft = draft.copy(title = it) }, Modifier.weight(1f).focusRequester(focus),
                        placeholder = { Text(if ((target as? TaskTarget.New)?.parentUid != null) "Subtask" else "What needs doing?") },
                        textStyle = MaterialTheme.typography.titleMedium, singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { save() }),
                    )
                    if (existing != null) IconButton(onClick = {
                        if (deleting) return@IconButton
                        deleting = true
                        // Its subtasks go with it, in the same undo.
                        val ids = listOf(existing.id) + allTasks.filter { it.parentUid == existing.uid }.map { it.id }
                        graph.change { graph.store.deleteAll(ids, "“${existing.title}” deleted") }
                        onDismiss()
                    }) { Icon(Icons.Outlined.Delete, "Delete") }
                }
                OutlinedTextField(draft.notes, { draft = draft.copy(notes = it) }, Modifier.fillMaxWidth().padding(top = 8.dp), placeholder = { Text("Notes") }, minLines = 2)

                Label("When")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(draft.day == null, { draft = draft.copy(day = null, time = null) }, { Text("No date") })
                    FilterChip(draft.day == today, { draft = draft.copy(day = today) }, { Text("Today") })
                    FilterChip(draft.day == today.plusDays(1), { draft = draft.copy(day = today.plusDays(1)) }, { Text("Tomorrow") })
                    val day = draft.day
                    val other = day != null && day != today && day != today.plusDays(1)
                    FilterChip(other, { pickDate = true }, { Text(if (other && day != null) shortDate(day) else "Pick a date") })
                    if (day != null) {
                        val time = draft.time
                        if (time == null) FilterChip(false, { pickTime = true }, { Text("Add a time") })
                        else {
                            InputChip(true, { pickTime = true }, { Text(Fmt.time(time)) })
                            TextButton(onClick = { draft = draft.copy(time = null) }) { Text("All day") }
                        }
                    }
                }
                if (draft.day != null) {
                    Label("Repeat")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((f, label) in listOf(null to "Does not repeat", Freq.DAILY to "Every day", Freq.WEEKLY to "Every week", Freq.MONTHLY to "Monthly", Freq.YEARLY to "Every year"))
                            FilterChip(draft.repeat == f, { draft = draft.copy(repeat = f) }, { Text(label) })
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Remind me", Modifier.weight(1f))
                        Switch(draft.remind, { draft = draft.copy(remind = it) })
                    }
                }
                Label("Priority")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((v, label) in listOf(0 to "None", 9 to "Low", 5 to "Medium", 1 to "High"))
                        FilterChip(draft.priority == v, { draft = draft.copy(priority = v) }, { Text(label) })
                }
                if (lists.size > 1) {
                    Label("List")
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
                    Label("Subtasks")
                    for (s in subs) TaskRow(s, Color(colls.firstOrNull { it.id == s.collectionId }?.shownColor ?: 0), today, 0, 0, { toggleTask(graph, s) }, { onOpenSubtask(TaskTarget.Edit(s.id)) }, {})
                    TextButton(onClick = { save(close = false); onOpenSubtask(TaskTarget.New(null, existing.uid, existing.collectionId)) }) { Text("Add a subtask") }
                }
                Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.End) {
                    Button(onClick = { save() }, enabled = draft.title.isNotBlank()) { Text("Save") }
                }
            }
        }
    }

    if (pickDate) DateDialog(draft.day ?: today, onPick = { draft = draft.copy(day = it); pickDate = false }, onDismiss = { pickDate = false })
    if (pickTime) TimeDialog(draft.time ?: LocalTime(9, 0), onPick = { draft = draft.copy(time = it); pickTime = false }, onDismiss = { pickTime = false })
}

@Composable
private fun Label(text: String) {
    Text(text, Modifier.padding(top = 16.dp, bottom = 6.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
