package com.wasimaster.wmcalendar.ui.habits

import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.engine.Habit
import com.wasimaster.wmcalendar.engine.HabitSchedule
import com.wasimaster.wmcalendar.engine.Habits
import com.wasimaster.wmcalendar.settings.Looks
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmcalendar.ui.AppHost
import com.wasimaster.wmcalendar.ui.LocalHost
import com.wasimaster.wmcalendar.ui.common.CALENDAR_COLORS
import com.wasimaster.wmcalendar.ui.common.ColorPicker
import com.wasimaster.wmcalendar.ui.common.orNull
import com.wasimaster.wmcalendar.ui.kit.LocalMotion
import com.wasimaster.wmcalendar.ui.kit.rememberHaptics
import com.wasimaster.wmkeyboard.core.icons.symbols.automirrored.outlined.ArrowBack
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Add
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.LocalFireDepartment
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import com.wasimaster.wmsuite.time.isBefore
import com.wasimaster.wmsuite.time.minusDays
import com.wasimaster.wmsuite.time.plus
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toJavaDayOfWeek
import kotlinx.datetime.toJavaLocalDate
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Sets [habit]'s count on [day] with an Undo, and marks a streak milestone once when reached.
 * The write is off the main thread (a sync holding the database would stall the tap), in order.
 */
fun checkIn(host: AppHost, habit: Habit, day: LocalDate, count: Int, onMilestone: (Int) -> Unit = {}) {
    val store = host.store.habits
    val today = host.today
    host.write({
        val before = Habits.streak(habit, store.log.value[habit.id].orEmpty(), today).length
        val was = store.set(habit.id, day, count)
        Triple(before, was, Habits.streak(habit, store.log.value[habit.id].orEmpty(), today).length)
    }) { (before, was, after) ->
        if (host.prefs[S.habitMilestones]) Habits.milestone(before, after)?.let(onMilestone)
        com.wasimaster.wmcalendar.widgets.WidgetClock.refresh(host.context)
        host.sayUndo(host.context.getString(if (count > was) R.string.habit_checked else R.string.habit_unchecked, habit.name)) {
            host.write({ store.set(habit.id, day, was) }) { com.wasimaster.wmcalendar.widgets.WidgetClock.refresh(host.context) }
        }
    }
}

/** A habit field by field, so an open dialog and what was typed in it survive a rotation or the app being killed. */
internal val HabitSaver = listSaver<Habit, Any?>(
    save = { listOf(it.id, it.name, it.icon, it.color, it.schedule.encode(), it.target, it.remindAt?.toString(), it.archived, it.order, it.created.toString()) },
    // A shape this build does not know (saved by another version) is dropped rather than crashing.
    restore = {
        runCatching {
            Habit(
                it[0] as Long, it[1] as String, it[2] as String?, it[3] as Int, HabitSchedule.decode(it[4] as String), it[5] as Int,
                (it[6] as String?)?.let { t -> kotlinx.datetime.LocalTime.parse(t) }, it[7] as Boolean, it[8] as Int, LocalDate.parse(it[9] as String),
            )
        }.getOrNull()
    },
)

/** Habits: each with today's ring, the streak, and the last days to fill in or correct. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HabitsScreen(onBack: () -> Unit) {
    val host = LocalHost.current
    val habits by host.store.habits.habits.collectAsState()
    val log by host.store.habits.log.collectAsState()
    var editing by rememberSaveable(stateSaver = HabitSaver.orNull()) { mutableStateOf<Habit?>(null) }
    var burst by remember { mutableStateOf<Pair<Int, Long>?>(null) }
    var showArchived by rememberSaveable { mutableStateOf(false) }
    val today = host.today
    val firstDay = Looks.firstDay(host.prefs)

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.habits_title)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back)) } },
                actions = { if (habits.any { it.archived }) TextButton(onClick = { showArchived = !showArchived }) { Text(stringResource(if (showArchived) R.string.habits_hide_archived else R.string.habits_show_archived)) } },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { editing = Habit(name = "", color = CALENDAR_COLORS[habits.size % CALENDAR_COLORS.size].first.toInt(), created = today) },
                icon = { Icon(Icons.Outlined.Add, null) }, text = { Text(stringResource(R.string.habit_new)) },
            )
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            val shown = habits.filter { showArchived || !it.archived }
            if (shown.isEmpty()) Text(stringResource(R.string.habits_empty), Modifier.align(Alignment.Center).padding(32.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(shown, key = { it.id }) { h ->
                    HabitCard(h, log[h.id].orEmpty(), today, firstDay, Modifier.animateItem(), onEdit = { editing = h }, onMilestone = { burst = it to System.nanoTime() })
                }
            }
            burst?.let { (n, key) -> Confetti(key) { burst = null }; LaunchedEffect(key) { host.say(host.context.getString(R.string.habit_milestone, n)) } }
        }
    }
    editing?.let { h -> HabitDialog(h, onDismiss = { editing = null }) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HabitCard(h: Habit, log: Map<LocalDate, Int>, today: LocalDate, firstDay: DayOfWeek, modifier: Modifier, onEdit: () -> Unit, onMilestone: (Int) -> Unit) {
    val host = LocalHost.current
    val color = Color(h.color)
    val streak = Habits.streak(h, log, today, firstDay)
    val best = Habits.best(h, log, today, firstDay)
    val count = log[today] ?: 0
    val days = host.prefs[S.habitDays]
    Surface(modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).clickable(onClick = onEdit), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(listOfNotNull(h.icon, h.name).joinToString(" "), style = MaterialTheme.typography.titleMedium)
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                        Icon(Icons.Outlined.LocalFireDepartment, null, Modifier.size(16.dp), tint = if (streak.length > 0) color else MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            " " + (if (streak.inWeeks) pluralStringResource(R.plurals.streak_weeks, streak.length, streak.length) else pluralStringResource(R.plurals.streak_days, streak.length, streak.length)) +
                                "  ·  " + stringResource(R.string.habit_best, best),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(scheduleText(h), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (Habits.isDue(h, today) && !h.archived) TodayRing(h, count, color) { next -> checkIn(host, h, today, next, onMilestone) }
            }
            // The last days, oldest first; tap one to fill it in or clear it.
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                for (i in (days - 1) downTo 0) {
                    val d = today.minusDays(i.toLong())
                    val c = log[d] ?: 0
                    val due = Habits.isDue(h, d) && !d.isBefore(h.created)
                    val fill = (c.toFloat() / h.target).coerceIn(0f, 1f)
                    val label = d.dayOfWeek.toJavaDayOfWeek().getDisplayName(TextStyle.NARROW, Locale.getDefault())
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Box(
                            Modifier.padding(top = 4.dp).size(28.dp).clip(CircleShape)
                                .background(if (fill > 0) color.copy(alpha = 0.25f + 0.75f * fill) else if (due) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent)
                                .clickable(enabled = !d.isBefore(h.created), role = Role.Checkbox) { checkIn(host, h, d, if (c >= h.target) 0 else h.target, onMilestone) }
                                // The date as words, not "2026-11-26"; ticked as any checkbox is, with the count beside it.
                                .semantics {
                                    contentDescription = d.toJavaLocalDate().format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.FULL))
                                    stateDescription = "$c/${h.target}"
                                    toggleableState = androidx.compose.ui.state.ToggleableState(c >= h.target)
                                },
                            contentAlignment = Alignment.Center,
                        ) { Text(d.day.toString(), fontSize = 11.sp, color = if (fill >= 1f) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface) }
                    }
                }
            }
        }
    }
}

@Composable
private fun scheduleText(h: Habit): String = when (val s = h.schedule) {
    HabitSchedule.Daily -> stringResource(R.string.habit_daily) + if (h.target > 1) " · ${h.target}×" else ""
    is HabitSchedule.OnDays -> s.days.sorted().joinToString(", ") { it.toJavaDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.getDefault()) }
    is HabitSchedule.PerWeek -> pluralStringResource(R.plurals.habit_per_week, s.times, s.times)
}

/**
 * Today's check-in. Held, the ring fills and counts one when full (a brushed tap does not);
 * with holding turned off a tap counts. A tap when done takes one back.
 */
@Composable
private fun TodayRing(h: Habit, count: Int, color: Color, onSet: (Int) -> Unit) {
    val host = LocalHost.current
    val motion = LocalMotion.current
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val hold = remember { Animatable(0f) }
    val done = count >= h.target
    val shown by animateFloatAsState((count.toFloat() / h.target).coerceIn(0f, 1f), motion.glide(), label = "habit")
    val needHold = host.prefs[S.habitHold]
    var job by remember { mutableStateOf<Job?>(null) }
    val label = stringResource(R.string.habit_check_in, h.name)
    Box(
        Modifier.size(64.dp).clip(CircleShape)
            .semantics { contentDescription = label; stateDescription = "$count/${h.target}"; onClick { onSet(if (done) count - 1 else count + 1); true } }
            // Keyed on the whole habit: a changed target or schedule must not leave the gesture judging "done" by the old one.
            .pointerInput(h, count, needHold) {
                detectTapGestures(
                    onPress = {
                        if (done) { haptics.click(); onSet(count - 1); return@detectTapGestures }
                        if (!needHold) { haptics.confirm(); onSet(count + 1); return@detectTapGestures }
                        job = scope.launch {
                            hold.snapTo(0f)
                            hold.animateTo(1f, tween(if (motion.still) 1 else (650 / motion.speed).toInt(), easing = LinearEasing))
                            haptics.confirm()
                            onSet(count + 1)
                            hold.snapTo(0f)
                        }
                        tryAwaitRelease()
                        if (hold.value < 1f) { job?.cancel(); scope.launch { hold.animateTo(0f, motion.snap()) } }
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

/** One burst of confetti from the top of the screen, for a streak milestone. Not drawn with motion off. */
@Composable
private fun Confetti(key: Long, onEnd: () -> Unit) {
    val motion = LocalMotion.current
    if (motion.still || motion.reduced) { LaunchedEffect(key) { onEnd() }; return }
    val t = remember(key) { Animatable(0f) }
    val colors = CALENDAR_COLORS.map { Color(it.first) }
    val bits = remember(key) { List(70) { Triple(Random.nextFloat(), Random.nextFloat() * 2f - 1f, Random.nextFloat()) } }
    LaunchedEffect(key) {
        t.animateTo(1f, tween((1600 / motion.speed).toInt(), easing = LinearEasing))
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
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HabitDialog(start: Habit, onDismiss: () -> Unit) {
    val host = LocalHost.current
    val context = LocalContext.current
    var h by rememberSaveable(stateSaver = HabitSaver) { mutableStateOf(start) }
    // Save, Archive and Delete act once: a second tap before the dialog closes would add the habit twice.
    var done by remember { mutableStateOf(false) }
    val store = host.store.habits
    val firstDay = Looks.firstDay(host.prefs)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (start.id == 0L) R.string.habit_new else R.string.habit_edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(h.icon.orEmpty(), { h = h.copy(icon = com.wasimaster.wmcalendar.ui.countdowns.iconText(it)) }, Modifier.width(72.dp).heightIn(min = 64.dp), singleLine = true, label = { Text(stringResource(R.string.habit_icon)) })
                    OutlinedTextField(h.name, { h = h.copy(name = it) }, Modifier.weight(1f).padding(start = 8.dp), singleLine = true, label = { Text(stringResource(R.string.habit_name)) })
                }
                Text(stringResource(R.string.habit_how_often), Modifier.padding(top = 12.dp, bottom = 4.dp), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(h.schedule == HabitSchedule.Daily, { h = h.copy(schedule = HabitSchedule.Daily) }, { Text(stringResource(R.string.habit_daily)) })
                    FilterChip(h.schedule is HabitSchedule.OnDays, { h = h.copy(schedule = HabitSchedule.OnDays(setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY))) }, { Text(stringResource(R.string.habit_on_days)) })
                    FilterChip(h.schedule is HabitSchedule.PerWeek, { h = h.copy(schedule = HabitSchedule.PerWeek(3)) }, { Text(stringResource(R.string.habit_times_week)) })
                }
                when (val s = h.schedule) {
                    is HabitSchedule.OnDays -> FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (i in 0 until 7) {
                            val d = firstDay.plus(i.toLong())
                            FilterChip(d in s.days, {
                                val next = if (d in s.days) s.days - d else s.days + d
                                if (next.isNotEmpty()) h = h.copy(schedule = HabitSchedule.OnDays(next))
                            }, { Text(d.toJavaDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.getDefault())) })
                        }
                    }
                    is HabitSchedule.PerWeek -> Stepper(s.times, 1..7, { pluralStringResource(R.plurals.habit_per_week, it, it) }) { h = h.copy(schedule = HabitSchedule.PerWeek(it)) }
                    else -> {}
                }
                Text(stringResource(R.string.habit_target), Modifier.padding(top = 12.dp, bottom = 4.dp), style = MaterialTheme.typography.labelLarge)
                Stepper(h.target, 1..30, { stringResource(R.string.habit_target_n, it) }) { h = h.copy(target = it) }
                Text(stringResource(R.string.color), Modifier.padding(top = 12.dp, bottom = 4.dp), style = MaterialTheme.typography.labelLarge)
                ColorPicker(h.color, { h = h.copy(color = it) })
                if (start.id != 0L) Row(Modifier.padding(top = 12.dp)) {
                    TextButton(onClick = {
                        if (done) return@TextButton
                        done = true
                        val next = h.copy(archived = !h.archived)
                        host.write({ store.save(next) })
                        onDismiss()
                    }) { Text(stringResource(if (h.archived) R.string.habit_unarchive else R.string.habit_archive)) }
                    TextButton(onClick = {
                        if (done) return@TextButton
                        done = true
                        host.write({ store.delete(start.id) }) { undo ->
                            host.sayUndo(context.getString(R.string.habit_deleted, start.name)) { host.write({ undo() }) }
                        }
                        onDismiss()
                    }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = h.name.isNotBlank() && !done, onClick = {
                if (done) return@TextButton
                done = true
                val next = h.copy(name = h.name.trim())
                host.write({ store.save(next) })
                onDismiss()
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

@Composable
private fun Stepper(value: Int, range: IntRange, label: @Composable (Int) -> String, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(enabled = value > range.first, onClick = { onChange(value - 1) }) { Text("−", style = MaterialTheme.typography.titleLarge) }
        Text(label(value), Modifier.padding(horizontal = 8.dp))
        TextButton(enabled = value < range.last, onClick = { onChange(value + 1) }) { Text("+", style = MaterialTheme.typography.titleLarge) }
    }
}
