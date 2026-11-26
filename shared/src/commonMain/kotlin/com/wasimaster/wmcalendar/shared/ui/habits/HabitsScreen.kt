@file:OptIn(ExperimentalLayoutApi::class)

package com.wasimaster.wmcalendar.shared.ui.habits

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wasimaster.wmcalendar.engine.Habit
import com.wasimaster.wmcalendar.engine.HabitSchedule
import com.wasimaster.wmcalendar.engine.Habits
import com.wasimaster.wmcalendar.shared.AppGraph
import com.wasimaster.wmcalendar.shared.LocalGraph
import com.wasimaster.wmcalendar.shared.S
import com.wasimaster.wmcalendar.shared.ui.common.ColorPickerDialog
import com.wasimaster.wmcalendar.shared.ui.common.Fmt
import com.wasimaster.wmcalendar.shared.ui.common.ScreenScaffold
import com.wasimaster.wmcalendar.shared.ui.countdowns.iconText
import com.wasimaster.wmcalendar.shared.ui.editor.EVENT_COLORS
import com.wasimaster.wmcalendar.shared.ui.editor.firstDayOfWeek
import com.wasimaster.wmcalendar.shared.ui.editor.plural
import com.wasimaster.wmcalendar.shared.ui.editor.rememberNow
import com.wasimaster.wmcalendar.shared.ui.editor.sayUndo
import com.wasimaster.wmcalendar.shared.ui.editor.write
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Add
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.LocalFireDepartment
import com.wasimaster.wmsuite.platform.dayName
import com.wasimaster.wmsuite.time.minusDays
import com.wasimaster.wmsuite.time.plus
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Sets [habit]'s count on [day] with an Undo, and marks a streak milestone once when reached.
 * The write is off the screen's thread, in order.
 */
fun checkIn(graph: AppGraph, habit: Habit, day: LocalDate, count: Int, today: LocalDate, onMilestone: (Int) -> Unit = {}) {
    val store = graph.store.habits
    graph.write({
        val before = Habits.streak(habit, store.log.value[habit.id].orEmpty(), today).length
        val was = store.set(habit.id, day, count)
        Triple(before, was, Habits.streak(habit, store.log.value[habit.id].orEmpty(), today).length)
    }) { (before, was, after) ->
        if (graph.prefs[S.habitMilestones]) Habits.milestone(before, after)?.let(onMilestone)
        graph.sayUndo(if (count > was) "“${habit.name}” checked in" else "“${habit.name}” taken back") {
            graph.write({ store.set(habit.id, day, was) })
        }
    }
}

/** Habits: each with today's ring, the streak, and the last days to fill in or correct. */
@Composable
fun HabitsScreen(onBack: () -> Unit) {
    val graph = LocalGraph.current
    val habits by graph.store.habits.habits.collectAsState()
    val log by graph.store.habits.log.collectAsState()
    var editing by remember { mutableStateOf<Habit?>(null) }
    var burst by remember { mutableStateOf<Pair<Int, Long>?>(null) }
    var bursts by remember { mutableStateOf(0L) }
    var showArchived by remember { mutableStateOf(false) }
    val today = rememberNow().date
    val firstDay = firstDayOfWeek()

    ScreenScaffold(
        title = "Habits",
        onBack = onBack,
        actions = { if (habits.any { it.archived }) TextButton(onClick = { showArchived = !showArchived }) { Text(if (showArchived) "Hide archived" else "Show archived") } },
        floating = {
            ExtendedFloatingActionButton(
                onClick = { editing = Habit(name = "", color = EVENT_COLORS[habits.size % EVENT_COLORS.size].first.toInt(), created = today) },
                icon = { Icon(Icons.Outlined.Add, null) }, text = { Text("New habit") },
            )
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            val shown = habits.filter { showArchived || !it.archived }
            if (shown.isEmpty()) Text("No habits yet. Add one to track it day by day.", Modifier.align(Alignment.Center).padding(32.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            LazyColumn(Modifier.widthIn(max = 760.dp).fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(shown, key = { it.id }) { h ->
                    HabitCard(h, log[h.id].orEmpty(), today, firstDay, Modifier.animateItem(), onEdit = { editing = h }, onMilestone = { bursts += 1; burst = it to bursts })
                }
            }
            burst?.let { (n, key) ->
                Confetti(key) { burst = null }
                LaunchedEffect(key) { graph.say("$n in a row") }
            }
        }
    }
    editing?.let { h -> HabitDialog(h, onDismiss = { editing = null }) }
}

@Composable
private fun HabitCard(h: Habit, log: Map<LocalDate, Int>, today: LocalDate, firstDay: DayOfWeek, modifier: Modifier, onEdit: () -> Unit, onMilestone: (Int) -> Unit) {
    val graph = LocalGraph.current
    val color = Color(h.color)
    val streak = Habits.streak(h, log, today, firstDay)
    val best = Habits.best(h, log, today, firstDay)
    val count = log[today] ?: 0
    val days = graph.prefs[S.habitDays]
    Surface(modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).clickable(onClick = onEdit), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(listOfNotNull(h.icon, h.name).joinToString(" "), style = MaterialTheme.typography.titleMedium)
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                        Icon(Icons.Outlined.LocalFireDepartment, null, Modifier.size(16.dp), tint = if (streak.length > 0) color else MaterialTheme.colorScheme.onSurfaceVariant)
                        val n = streak.length
                        Text(
                            " " + (if (streak.inWeeks) "$n " + plural(n, "week", "weeks") else "$n " + plural(n, "day", "days")) + "  ·  best $best",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(scheduleText(h), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (Habits.isDue(h, today) && !h.archived) TodayRing(h, count, color) { next -> checkIn(graph, h, today, next, today, onMilestone) }
            }
            // The last days, oldest first; press one to fill it in or clear it.
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                for (i in (days - 1) downTo 0) {
                    val d = today.minusDays(i)
                    val c = log[d] ?: 0
                    val due = Habits.isDue(h, d) && d >= h.created
                    val fill = (c.toFloat() / h.target).coerceIn(0f, 1f)
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(dayName(d.dayOfWeek, short = true).take(2), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Box(
                            Modifier.padding(top = 4.dp).size(28.dp).clip(CircleShape)
                                .background(if (fill > 0) color.copy(alpha = 0.25f + 0.75f * fill) else if (due) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent)
                                .clickable(enabled = d >= h.created, role = Role.Checkbox) { checkIn(graph, h, d, if (c >= h.target) 0 else h.target, today, onMilestone) }
                                // The date as words; ticked as any checkbox is, with the count beside it.
                                .semantics {
                                    contentDescription = Fmt.dayLong(d)
                                    stateDescription = "$c/${h.target}"
                                    toggleableState = ToggleableState(c >= h.target)
                                },
                            contentAlignment = Alignment.Center,
                        ) { Text(d.day.toString(), fontSize = 11.sp, color = if (fill >= 1f) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface) }
                    }
                }
            }
        }
    }
}

private fun perWeek(n: Int) = if (n == 1) "Once a week" else "$n times a week"

private fun scheduleText(h: Habit): String = when (val s = h.schedule) {
    HabitSchedule.Daily -> "Every day" + if (h.target > 1) " · ${h.target}×" else ""
    is HabitSchedule.OnDays -> s.days.sorted().joinToString(", ") { dayName(it, short = true) }
    is HabitSchedule.PerWeek -> perWeek(s.times)
}

/**
 * Today's check-in. Held, the ring fills and counts one when full (a brushed click does not);
 * with holding turned off a click counts. A click when done takes one back. Enter or Space
 * counts one from the keyboard.
 */
@Composable
private fun TodayRing(h: Habit, count: Int, color: Color, onSet: (Int) -> Unit) {
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    val hold = remember { Animatable(0f) }
    val done = count >= h.target
    val shown by animateFloatAsState((count.toFloat() / h.target).coerceIn(0f, 1f), tween(260), label = "habit")
    val needHold = graph.prefs[S.habitHold]
    var job by remember { mutableStateOf<Job?>(null) }
    val label = "Check in “${h.name}”"
    Box(
        Modifier.size(64.dp).clip(CircleShape)
            .semantics { contentDescription = label; stateDescription = "$count/${h.target}"; onClick { onSet(if (done) count - 1 else count + 1); true } }
            .onKeyEvent { e ->
                if (e.type == KeyEventType.KeyDown && (e.key == Key.Enter || e.key == Key.NumPadEnter || e.key == Key.Spacebar)) { onSet(if (done) count - 1 else count + 1); true } else false
            }
            .focusable()
            // Keyed on the whole habit: a changed target or schedule must not leave the gesture judging "done" by the old one.
            .pointerInput(h, count, needHold) {
                detectTapGestures(
                    onPress = {
                        if (done) { onSet(count - 1); return@detectTapGestures }
                        if (!needHold) { onSet(count + 1); return@detectTapGestures }
                        job = scope.launch {
                            hold.snapTo(0f)
                            hold.animateTo(1f, tween(650, easing = LinearEasing))
                            onSet(count + 1)
                            hold.snapTo(0f)
                        }
                        tryAwaitRelease()
                        if (hold.value < 1f) { job?.cancel(); scope.launch { hold.animateTo(0f, tween(150)) } }
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        val track = MaterialTheme.colorScheme.surfaceContainerHighest
        Canvas(Modifier.size(56.dp)) {
            val w = 6.dp.toPx()
            val inset = w / 2
            val arc = Size(size.width - w, size.height - w)
            drawArc(track, 0f, 360f, false, Offset(inset, inset), arc, style = Stroke(w))
            drawArc(color, -90f, 360f * shown, false, Offset(inset, inset), arc, style = Stroke(w, cap = StrokeCap.Round))
            if (hold.value > 0f) {
                val next = ((count + hold.value) / h.target).coerceIn(0f, 1f)
                drawArc(color.copy(alpha = 0.45f), -90f + 360f * shown, 360f * (next - shown), false, Offset(inset, inset), arc, style = Stroke(w, cap = StrokeCap.Round))
            }
            if (done) drawCircle(color, size.minDimension / 2 - w * 1.6f)
        }
        Text(
            if (h.target > 1) "$count/${h.target}" else if (done) "✓" else "",
            style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
            color = if (done) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** One burst of confetti from the top of the screen, for a streak milestone. */
@Composable
private fun Confetti(key: Long, onEnd: () -> Unit) {
    val t = remember(key) { Animatable(0f) }
    val colors = EVENT_COLORS.map { Color(it.first) }
    val bits = remember(key) { List(70) { Triple(Random.nextFloat(), Random.nextFloat() * 2f - 1f, Random.nextFloat()) } }
    LaunchedEffect(key) {
        t.animateTo(1f, tween(1600, easing = LinearEasing))
        onEnd()
    }
    Canvas(Modifier.fillMaxSize()) {
        val p = t.value
        bits.forEachIndexed { i, (x0, drift, spin) ->
            val x = size.width * (x0 + drift * 0.15f * p)
            val y = -20f + size.height * (p * (0.6f + spin * 0.5f)) + 400f * p * p
            val a = spin * 6.28f + p * 12f
            val len = 10.dp.toPx()
            drawLine(colors[i % colors.size].copy(alpha = 1f - p), Offset(x, y), Offset(x + cos(a) * len, y + sin(a) * len), strokeWidth = 4.dp.toPx(), cap = StrokeCap.Round)
        }
    }
}

/** Making or changing a habit. */
@Composable
private fun HabitDialog(start: Habit, onDismiss: () -> Unit) {
    val graph = LocalGraph.current
    var h by remember { mutableStateOf(start) }
    var pickColor by remember { mutableStateOf(false) }
    // Save, Archive and Delete act once: a second press before the dialog closes would add the habit twice.
    var done by remember { mutableStateOf(false) }
    val store = graph.store.habits
    val firstDay = firstDayOfWeek()
    fun save() {
        if (done || h.name.isBlank()) return
        done = true
        val next = h.copy(name = h.name.trim())
        graph.write({ store.save(next) })
        onDismiss()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (start.id == 0L) "New habit" else "Edit habit") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(h.icon.orEmpty(), { h = h.copy(icon = iconText(it)) }, Modifier.width(72.dp).heightIn(min = 64.dp), singleLine = true, label = { Text("Emoji") })
                    OutlinedTextField(h.name, { h = h.copy(name = it) }, Modifier.weight(1f).padding(start = 8.dp), singleLine = true, label = { Text("Name") },
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { save() }))
                }
                Text("How often", Modifier.padding(top = 12.dp, bottom = 4.dp), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(h.schedule == HabitSchedule.Daily, { h = h.copy(schedule = HabitSchedule.Daily) }, { Text("Every day") })
                    FilterChip(h.schedule is HabitSchedule.OnDays, { h = h.copy(schedule = HabitSchedule.OnDays(setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY))) }, { Text("On some days") })
                    FilterChip(h.schedule is HabitSchedule.PerWeek, { h = h.copy(schedule = HabitSchedule.PerWeek(3)) }, { Text("Times a week") })
                }
                when (val s = h.schedule) {
                    is HabitSchedule.OnDays -> FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (i in 0 until 7) {
                            val d = firstDay.plus(i)
                            FilterChip(d in s.days, {
                                val next = if (d in s.days) s.days - d else s.days + d
                                if (next.isNotEmpty()) h = h.copy(schedule = HabitSchedule.OnDays(next))
                            }, { Text(dayName(d, short = true)) })
                        }
                    }
                    is HabitSchedule.PerWeek -> Stepper(s.times, 1..7, ::perWeek) { h = h.copy(schedule = HabitSchedule.PerWeek(it)) }
                    else -> {}
                }
                Text("Check-ins a day", Modifier.padding(top = 12.dp, bottom = 4.dp), style = MaterialTheme.typography.labelLarge)
                Stepper(h.target, 1..30, { "$it a day" }) { h = h.copy(target = it) }
                Text("Colour", Modifier.padding(top = 12.dp, bottom = 4.dp), style = MaterialTheme.typography.labelLarge)
                Box(
                    Modifier.size(36.dp).clip(CircleShape).background(Color(h.color)).border(2.dp, MaterialTheme.colorScheme.outline, CircleShape)
                        .clickable(onClickLabel = "Colour") { pickColor = true },
                )
                if (start.id != 0L) Row(Modifier.padding(top = 12.dp)) {
                    TextButton(onClick = {
                        if (done) return@TextButton
                        done = true
                        val next = h.copy(archived = !h.archived)
                        graph.write({ store.save(next) })
                        onDismiss()
                    }) { Text(if (h.archived) "Bring back" else "Archive") }
                    TextButton(onClick = {
                        if (done) return@TextButton
                        done = true
                        graph.write({ store.delete(start.id) }) { undo ->
                            graph.sayUndo("“${start.name}” deleted") { graph.write({ undo() }) }
                        }
                        onDismiss()
                    }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = { TextButton(enabled = h.name.isNotBlank() && !done, onClick = { save() }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
    if (pickColor) ColorPickerDialog(h.color, onPick = { c -> if (c != null) h = h.copy(color = c); pickColor = false }, onDismiss = { pickColor = false })
}

@Composable
private fun Stepper(value: Int, range: IntRange, label: (Int) -> String, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(enabled = value > range.first, onClick = { onChange(value - 1) }) { Text("−", style = MaterialTheme.typography.titleLarge) }
        Text(label(value), Modifier.padding(horizontal = 8.dp))
        TextButton(enabled = value < range.last, onClick = { onChange(value + 1) }) { Text("+", style = MaterialTheme.typography.titleLarge) }
    }
}
