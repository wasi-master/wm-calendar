package com.wasimaster.wmcalendar.shared.ui.tasks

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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.Status
import com.wasimaster.wmcalendar.engine.Tasks
import com.wasimaster.wmcalendar.shared.LocalGraph
import com.wasimaster.wmcalendar.shared.LocalNavigator
import com.wasimaster.wmcalendar.shared.Route
import com.wasimaster.wmcalendar.shared.S
import com.wasimaster.wmcalendar.shared.ui.common.ScreenScaffold
import com.wasimaster.wmcalendar.shared.ui.editor.change
import com.wasimaster.wmcalendar.shared.ui.editor.rememberNow
import com.wasimaster.wmcalendar.shared.ui.editor.rememberZone
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.ChevronRight
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Dashboard
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.ExpandLess
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.ExpandMore
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Schedule
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.ViewAgenda
import com.wasimaster.wmsuite.time.plusDays
import kotlinx.datetime.LocalDate
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days

/**
 * Every task in one place: grouped by when (overdue, today, tomorrow, this week, later, some
 * day, done), or as a board of to do, doing and done. A field at the top adds one on Enter.
 */
@Composable
fun TasksScreen(onBack: () -> Unit) {
    val graph = LocalGraph.current
    val nav = LocalNavigator.current
    val p = graph.prefs
    val zone = rememberZone()
    val today = rememberNow().date
    val colls by graph.store.collections.collectAsState()
    val all by remember { graph.store.tasksFlow() }.collectAsState(initial = emptyList())
    var sheet by remember { mutableStateOf<TaskTarget?>(null) }
    var menuFor by remember { mutableStateOf<Item?>(null) }
    var board by remember { mutableStateOf(p[S.taskBoard]) }
    var showDone by remember { mutableStateOf(false) }
    var listFilter by remember { mutableStateOf<Long?>(null) }
    val color = { t: Item -> Color(t.color ?: colls.firstOrNull { it.id == t.collectionId }?.shownColor ?: 0xFF2E7D5B.toInt()) }

    val keepDone = p[S.doneKeep]
    val now = Clock.System.now()
    val tasks = all.filter { listFilter == null || it.collectionId == listFilter }.filter { t ->
        !t.isDone || when (keepDone) {
            "0" -> false
            "1" -> t.completedAt?.let { now - it < 1.days } ?: true
            "7" -> t.completedAt?.let { now - it < 7.days } ?: true
            else -> true
        }
    }
    val tops = tasks.filter { t -> t.parentUid == null || tasks.none { it.uid == t.parentUid } }

    ScreenScaffold(
        title = "Tasks",
        onBack = onBack,
        actions = {
            IconButton(onClick = { nav.go(Route.Planner()) }) { Icon(Icons.Outlined.Schedule, "Plan the day") }
            IconButton(onClick = { board = !board; p[S.taskBoard] = board }) {
                Icon(if (board) Icons.Outlined.ViewAgenda else Icons.Outlined.Dashboard, if (board) "Show as a list" else "Show as a board")
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.fillMaxSize().let { if (board) it else it.widthIn(max = 760.dp) }) {
                QuickAdd(today, onAdd = { title, day, priority ->
                    val filter = listFilter
                    graph.change {
                        val list = TaskLists.target(graph, filter)
                        graph.store.create(Tasks.new(list, title, day, today = today, priority = priority), "you").second
                    }
                })
                val lists = TaskLists.writable(colls) + colls.filter { it.holdsTasks && it.readOnly }
                if (lists.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(listFilter == null, { listFilter = null }, { Text("All lists") })
                    for (l in lists) FilterChip(listFilter == l.id, { listFilter = if (listFilter == l.id) null else l.id }, { Text(l.title) },
                        leadingIcon = { Box(Modifier.size(10.dp).clip(CircleShape).background(Color(l.shownColor))) })
                }
                if (tasks.isEmpty()) {
                    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                        Text("Nothing to do. Type a task above to add it.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else if (board) Board(tops, color, today, onOpen = { sheet = TaskTarget.Edit(it.id) })
                else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
                    val groups = tops.groupBy { Tasks.group(it, today, zone) }
                    // Two lists can hold tasks with one uid (a synced list and its copy): a subtask is then a child of both,
                    // and a second row with its id would crash the list. Each task gets one row.
                    val placed = HashSet<Long>()
                    for (g in Tasks.Group.entries) {
                        val list = groups[g]?.let { if (g == Tasks.Group.DONE) it.sortedByDescending { t -> t.completedAt } else it.sortedWith(Tasks.order) } ?: continue
                        val collapsible = g == Tasks.Group.DONE
                        item(key = "h-$g") {
                            Row(
                                Modifier.fillMaxWidth().let { if (collapsible) it.clickable { showDone = !showDone } else it }
                                    // Said open or shut: the arrow alone tells only by its look.
                                    .let { if (collapsible) it.semantics { stateDescription = if (showDone) "Expanded" else "Collapsed" } else it }
                                    .padding(start = 20.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    groupLabel(g) + "  " + list.size, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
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
                                    TaskRow(t, color(t), today, subs.size, subs.count { it.isDone }, { toggleTask(graph, t) }, { sheet = TaskTarget.Edit(t.id) }, { menuFor = t })
                                    DropdownMenu(menuFor == t, { menuFor = null }) { TaskMenu(t, today, onDone = { menuFor = null }, edit = { sheet = TaskTarget.Edit(t.id) }) }
                                }
                            }
                            for (s in subs.filter { (!it.isDone || showDone || g == Tasks.Group.DONE) && placed.add(it.id) }) item(key = s.id) {
                                Box(Modifier.animateItem()) {
                                    TaskRow(s, color(s), today, 0, 0, { toggleTask(graph, s) }, { sheet = TaskTarget.Edit(s.id) }, { menuFor = s }, indent = true)
                                    DropdownMenu(menuFor == s, { menuFor = null }) { TaskMenu(s, today, onDone = { menuFor = null }, edit = { sheet = TaskTarget.Edit(s.id) }) }
                                }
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
    Tasks.Group.OVERDUE -> "Overdue"
    Tasks.Group.TODAY -> "Today"
    Tasks.Group.TOMORROW -> "Tomorrow"
    Tasks.Group.WEEK -> "This week"
    Tasks.Group.LATER -> "Later"
    Tasks.Group.SOMEDAY -> "No date"
    Tasks.Group.DONE -> "Done"
}

/** The menu of a task, from a long press or a right click. */
@Composable
private fun TaskMenu(t: Item, today: LocalDate, onDone: () -> Unit, edit: () -> Unit) {
    val graph = LocalGraph.current
    val nav = LocalNavigator.current
    val zone = rememberZone()
    DropdownMenuItem(text = { Text("Edit") }, onClick = { onDone(); edit() })
    DropdownMenuItem(text = { Text("Today") }, onClick = {
        onDone(); graph.change { graph.store.put(Tasks.withDate(t, today, null, zone, today), "“${t.title}” changed") }
    })
    DropdownMenuItem(text = { Text("Tomorrow") }, onClick = {
        onDone(); graph.change { graph.store.put(Tasks.withDate(t, today.plusDays(1), null, zone, today), "“${t.title}” changed") }
    })
    DropdownMenuItem(text = { Text("No date") }, onClick = {
        onDone(); graph.change { graph.store.put(Tasks.withDate(t, null, null, zone, today), "“${t.title}” changed") }
    })
    DropdownMenuItem(text = { Text("Plan a time for it") }, onClick = { onDone(); nav.go(Route.Planner(t.id)) })
    DropdownMenuItem(text = { Text("Delete") }, onClick = {
        onDone(); graph.change { graph.store.deleteAll(listOf(t.id), "“${t.title}” deleted") }
    })
}

/** The field that adds a task: type, pick when, press Enter. */
@Composable
private fun QuickAdd(today: LocalDate, onAdd: (String, LocalDate?, Int) -> Unit) {
    var text by remember { mutableStateOf("") }
    var day by remember { mutableStateOf<LocalDate?>(null) }
    var high by remember { mutableStateOf(false) }
    fun add() {
        if (text.isBlank()) return
        onAdd(text.trim(), day, if (high) 1 else 0)
        text = ""
    }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).widthIn(max = 760.dp).animateContentSize()) {
        OutlinedTextField(
            text, { text = it }, Modifier.fillMaxWidth(), singleLine = true,
            placeholder = { Text("Add a task") },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { add() }),
            trailingIcon = if (text.isNotBlank()) ({ IconButton(onClick = { add() }) { Icon(Icons.Outlined.ChevronRight, "Add") } }) else null,
        )
        if (text.isNotBlank()) Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(day == null, { day = null }, { Text("No date") })
            FilterChip(day == today, { day = today }, { Text("Today") })
            FilterChip(day == today.plusDays(1), { day = today.plusDays(1) }, { Text("Tomorrow") })
            FilterChip(high, { high = !high }, { Text("High") })
        }
    }
}

/** To do, doing and done side by side; a card moves on with its arrow. */
@Composable
private fun Board(tasks: List<Item>, color: (Item) -> Color, today: LocalDate, onOpen: (Item) -> Unit) {
    val graph = LocalGraph.current
    val zone = rememberZone()
    val columns = listOf(
        "To do" to tasks.filter { !it.isDone && it.status != Status.IN_PROCESS },
        "Doing" to tasks.filter { it.status == Status.IN_PROCESS },
        "Done" to tasks.filter { it.isDone },
    )
    Row(Modifier.fillMaxSize().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        columns.forEachIndexed { i, (label, list) ->
            Surface(Modifier.width(300.dp).fillMaxHeight().padding(bottom = 16.dp), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(8.dp)) {
                    Text(label + "  " + list.size, Modifier.padding(8.dp), style = MaterialTheme.typography.titleSmall)
                    for (t in list.sortedWith(Tasks.order)) {
                        Surface(Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(MaterialTheme.shapes.medium).clickable { onOpen(t) }, shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surface) {
                            Row(Modifier.padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.width(4.dp).height(36.dp).clip(CircleShape).background(color(t)))
                                Column(Modifier.weight(1f).padding(10.dp)) {
                                    Text(t.title, style = MaterialTheme.typography.bodyMedium, maxLines = 3)
                                    taskWhen(t, today, zone)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                }
                                if (i < 2) IconButton(onClick = {
                                    val next = if (i == 0) t.copy(status = Status.IN_PROCESS, percent = maxOf(t.percent, 10)) else Tasks.complete(t, Clock.System.now())
                                    graph.change { graph.store.put(next, if (i == 0) "“${t.title}” in progress" else "“${t.title}” done") }
                                }) { Icon(Icons.Outlined.ChevronRight, if (i == 0) "Doing" else "Done") }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }
}
