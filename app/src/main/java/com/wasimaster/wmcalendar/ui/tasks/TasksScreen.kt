package com.wasimaster.wmcalendar.ui.tasks

import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.Status
import com.wasimaster.wmcalendar.engine.Tasks
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmcalendar.ui.LocalHost
import com.wasimaster.wmcalendar.ui.common.orNull
import com.wasimaster.wmkeyboard.core.icons.symbols.automirrored.outlined.ArrowBack
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.ChevronRight
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Dashboard
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.ExpandLess
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.ExpandMore
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Schedule
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.ViewAgenda
import com.wasimaster.wmsuite.time.*
import kotlin.time.Duration
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Every task in one place: grouped by when (overdue, today, tomorrow, this week, later, some
 * day, done), or as a board of to do, doing and done. A field at the top adds one at once.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TasksScreen(onBack: () -> Unit, open: (String) -> Unit) {
    val host = LocalHost.current
    val p = host.prefs
    val context = LocalContext.current
    val colls by host.store.collections.collectAsState()
    val all by remember { host.store.tasksFlow() }.collectAsState(initial = emptyList())
    val today = host.today
    // Saved, so the sheet open on a task, and what was typed on it, come back after a rotation.
    var sheet by rememberSaveable(stateSaver = TaskTargetSaver.orNull()) { mutableStateOf<TaskTarget?>(null) }
    var menuFor by remember { mutableStateOf<Item?>(null) }
    var board by rememberSaveable { mutableStateOf(p[S.taskBoard]) }
    var showDone by rememberSaveable { mutableStateOf(false) }
    var listFilter by rememberSaveable { mutableStateOf<Long?>(null) }
    val color = { t: Item -> Color(t.color ?: colls.firstOrNull { it.id == t.collectionId }?.shownColor ?: 0xFF2E7D5B.toInt()) }

    val keepDone = p[S.doneKeep]
    val now = Clock.System.now()
    val tasks = all.filter { listFilter == null || it.collectionId == listFilter }.filter { t ->
        !t.isDone || when (keepDone) {
            "0" -> false
            "1" -> t.completedAt?.let { Duration.between(it, now) < Duration.ofDays(1) } ?: true
            "7" -> t.completedAt?.let { Duration.between(it, now) < Duration.ofDays(7) } ?: true
            else -> true
        }
    }
    val tops = tasks.filter { t -> t.parentUid == null || tasks.none { it.uid == t.parentUid } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.tasks_title)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back)) } },
                actions = {
                    IconButton(onClick = { open("planner") }) { Icon(Icons.Outlined.Schedule, stringResource(R.string.planner_title)) }
                    IconButton(onClick = { board = !board; p[S.taskBoard] = board }) {
                        Icon(if (board) Icons.Outlined.ViewAgenda else Icons.Outlined.Dashboard, stringResource(if (board) R.string.tasks_as_list else R.string.tasks_as_board))
                    }
                },
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            QuickAdd(onAdd = { title, day, priority ->
                // Through change(): a refused write is said rather than ending the app.
                val filter = listFilter
                host.change {
                    val list = TaskLists.target(host, filter)
                    host.store.create(Tasks.new(list, title, day, today = today, priority = priority), "you").second
                }
            })
            val lists = TaskLists.writable(colls) + colls.filter { it.holdsTasks && it.readOnly }
            if (lists.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(listFilter == null, { listFilter = null }, { Text(stringResource(R.string.all_lists)) })
                for (l in lists) FilterChip(listFilter == l.id, { listFilter = if (listFilter == l.id) null else l.id }, { Text(l.title) },
                    leadingIcon = { Box(Modifier.size(10.dp).clip(CircleShape).background(Color(l.shownColor))) })
            }
            if (tasks.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.tasks_empty), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else if (board) Board(tops, color, today, onOpen = { sheet = TaskTarget.Edit(it.id) })
            else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
                val groups = tops.groupBy { Tasks.group(it, today, host.zone) }
                // Two lists can hold tasks with one uid (a synced list and its copy): a subtask is then a child of both,
                // and a second row with its id would crash the list. Each task gets one row.
                val placed = HashSet<Long>()
                val expandedWord = context.getString(R.string.a11y_expanded)
                val collapsedWord = context.getString(R.string.a11y_collapsed)
                for (g in Tasks.Group.entries) {
                    val list = groups[g]?.let { if (g == Tasks.Group.DONE) it.sortedByDescending { t -> t.completedAt } else it.sortedWith(Tasks.order) } ?: continue
                    val collapsible = g == Tasks.Group.DONE
                    item(key = "h-$g") {
                        Row(
                            Modifier.fillMaxWidth().let { if (collapsible) it.clickable { showDone = !showDone } else it }
                                // Said open or shut: the arrow alone tells only by its look.
                                .let { if (collapsible) it.semantics { stateDescription = if (showDone) expandedWord else collapsedWord } else it }
                                .padding(start = 20.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                stringResource(groupLabel(g)) + "  " + list.size, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                                color = if (g == Tasks.Group.OVERDUE) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                            )
                            if (collapsible) Icon(if (showDone) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null)
                        }
                    }
                    if (collapsible && !showDone) continue
                    for (t in list) {
                        if (!placed.add(t.id)) continue
                        val subs = Tasks.children(t, tasks)
                        item(key = t.id) {
                            Box(Modifier.animateItem()) {
                                TaskRow(t, color(t), today, subs.size, subs.count { it.isDone }, { toggleTask(host, t) }, { sheet = TaskTarget.Edit(t.id) }, { menuFor = t })
                                DropdownMenu(menuFor == t, { menuFor = null }) { TaskMenu(t, onDone = { menuFor = null }, open = open, edit = { sheet = TaskTarget.Edit(t.id) }) }
                            }
                        }
                        for (s in subs.filter { (!it.isDone || showDone || g == Tasks.Group.DONE) && placed.add(it.id) }) item(key = s.id) {
                            Box(Modifier.animateItem()) {
                                TaskRow(s, color(s), today, 0, 0, { toggleTask(host, s) }, { sheet = TaskTarget.Edit(s.id) }, { menuFor = s }, indent = true)
                                DropdownMenu(menuFor == s, { menuFor = null }) { TaskMenu(s, onDone = { menuFor = null }, open = open, edit = { sheet = TaskTarget.Edit(s.id) }) }
                            }
                        }
                    }
                }
            }
        }
    }
    sheet?.let { t -> TaskSheet(t, onDismiss = { sheet = null }, onOpenSubtask = { sheet = it }) }
}

private fun groupLabel(g: Tasks.Group) = when (g) {
    Tasks.Group.OVERDUE -> R.string.tasks_overdue
    Tasks.Group.TODAY -> R.string.today
    Tasks.Group.TOMORROW -> R.string.tomorrow
    Tasks.Group.WEEK -> R.string.tasks_week
    Tasks.Group.LATER -> R.string.tasks_later
    Tasks.Group.SOMEDAY -> R.string.tasks_someday
    Tasks.Group.DONE -> R.string.tasks_done
}

/** The long-press menu of a task. */
@Composable
private fun TaskMenu(t: Item, onDone: () -> Unit, open: (String) -> Unit, edit: () -> Unit) {
    val host = LocalHost.current
    val context = androidx.compose.ui.platform.LocalResources.current
    val today = host.today
    DropdownMenuItem(text = { Text(stringResource(R.string.edit)) }, onClick = { onDone(); edit() })
    DropdownMenuItem(text = { Text(stringResource(R.string.today)) }, onClick = {
        onDone(); host.change { host.store.put(Tasks.withDate(t, today, null, host.zone, today), context.getString(R.string.task_changed, t.title)) }
    })
    DropdownMenuItem(text = { Text(stringResource(R.string.tomorrow)) }, onClick = {
        onDone(); host.change { host.store.put(Tasks.withDate(t, today.plusDays(1), null, host.zone, today), context.getString(R.string.task_changed, t.title)) }
    })
    DropdownMenuItem(text = { Text(stringResource(R.string.no_date)) }, onClick = {
        onDone(); host.change { host.store.put(Tasks.withDate(t, null, null, host.zone, today), context.getString(R.string.task_changed, t.title)) }
    })
    DropdownMenuItem(text = { Text(stringResource(R.string.plan_in_calendar)) }, onClick = { onDone(); open("planner?task=${t.id}") })
    DropdownMenuItem(text = { Text(stringResource(R.string.delete)) }, onClick = {
        onDone(); host.change { host.store.deleteAll(listOf(t.id), context.getString(R.string.task_deleted, t.title)) }
    })
}

/** The field that adds a task: type, pick when, press enter. */
@Composable
private fun QuickAdd(onAdd: (String, kotlinx.datetime.LocalDate?, Int) -> Unit) {
    val host = LocalHost.current
    val today = host.today
    var text by rememberSaveable { mutableStateOf("") }
    var day by remember { mutableStateOf<kotlinx.datetime.LocalDate?>(null) }
    var high by remember { mutableStateOf(false) }
    fun add() {
        if (text.isBlank()) return
        onAdd(text.trim(), day, if (high) 1 else 0)
        text = ""
    }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).animateContentSize()) {
        OutlinedTextField(
            text, { text = it }, Modifier.fillMaxWidth(), singleLine = true,
            placeholder = { Text(stringResource(R.string.task_add_hint)) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { add() }),
            trailingIcon = if (text.isNotBlank()) ({ IconButton(onClick = { add() }) { Icon(Icons.Outlined.ChevronRight, stringResource(R.string.add)) } }) else null,
        )
        if (text.isNotBlank()) Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(day == null, { day = null }, { Text(stringResource(R.string.no_date)) })
            FilterChip(day == today, { day = today }, { Text(stringResource(R.string.today)) })
            FilterChip(day == today.plusDays(1), { day = today.plusDays(1) }, { Text(stringResource(R.string.tomorrow)) })
            FilterChip(high, { high = !high }, { Text(stringResource(R.string.priority_high)) })
        }
    }
}

/** To do, doing and done side by side; a card moves on with a tap of its arrow. */
@Composable
private fun Board(tasks: List<Item>, color: (Item) -> Color, today: kotlinx.datetime.LocalDate, onOpen: (Item) -> Unit) {
    val host = LocalHost.current
    val context = androidx.compose.ui.platform.LocalResources.current
    val columns = listOf(
        R.string.board_todo to tasks.filter { !it.isDone && it.status != Status.IN_PROCESS },
        R.string.board_doing to tasks.filter { it.status == Status.IN_PROCESS },
        R.string.board_done to tasks.filter { it.isDone },
    )
    Row(Modifier.fillMaxSize().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        columns.forEachIndexed { i, (label, list) ->
            Surface(Modifier.width(280.dp).fillMaxHeight().padding(bottom = 16.dp), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(8.dp)) {
                    Text(stringResource(label) + "  " + list.size, Modifier.padding(8.dp), style = MaterialTheme.typography.titleSmall)
                    for (t in list.sortedWith(Tasks.order)) {
                        Surface(Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(MaterialTheme.shapes.medium).clickable { onOpen(t) }, shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surface) {
                            Row(Modifier.padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.width(4.dp).height(36.dp).clip(CircleShape).background(color(t)))
                                Column(Modifier.weight(1f).padding(10.dp)) {
                                    Text(t.title, style = MaterialTheme.typography.bodyMedium, maxLines = 3)
                                    taskWhen(t, today)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                }
                                if (i < 2) IconButton(onClick = {
                                    val next = if (i == 0) t.copy(status = Status.IN_PROCESS, percent = maxOf(t.percent, 10)) else Tasks.complete(t, Clock.System.now())
                                    host.change { host.store.put(next, context.getString(if (i == 0) R.string.task_started else R.string.task_completed, t.title)) }
                                }) { Icon(Icons.Outlined.ChevronRight, stringResource(if (i == 0) R.string.board_doing else R.string.board_done)) }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }
}
