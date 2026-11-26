package com.wasimaster.wmcalendar.ui.editor

import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.engine.Alarm
import com.wasimaster.wmcalendar.engine.EditScope
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmcalendar.settings.Looks
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmcalendar.ui.LocalHost
import com.wasimaster.wmcalendar.ui.grids.clock
import com.wasimaster.wmcalendar.ui.kit.LocalMotion
import com.wasimaster.wmcalendar.ui.kit.rememberHaptics
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Notes
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Close
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.LocationOn
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Notifications
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Palette
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Repeat
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Weekend
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Schedule
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.CalendarMonth
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Add
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Public
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Info
import com.wasimaster.wmsuite.calendar.Freq
import com.wasimaster.wmsuite.calendar.RRuleCodec
import com.wasimaster.wmsuite.calendar.RecurrenceRule
import com.wasimaster.wmsuite.calendar.Until
import com.wasimaster.wmsuite.calendar.WeekdayNum
import kotlinx.coroutines.launch
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toJavaDayOfWeek
import kotlinx.datetime.toJavaLocalDate
import kotlin.time.Duration
import kotlin.time.Instant
import java.time.format.TextStyle
import java.util.Locale

/** The colours an event can wear on its own, over its calendar's. Named so they can be told apart without seeing them. */
val EVENT_COLORS: List<Pair<Long, String>> = listOf(
    0xFFD50000 to "Tomato", 0xFFE67C73 to "Flamingo", 0xFFF4511E to "Tangerine", 0xFFF6BF26 to "Banana",
    0xFF33B679 to "Sage", 0xFF0B8043 to "Basil", 0xFF039BE5 to "Peacock", 0xFF3F51B5 to "Blueberry",
    0xFF7986CB to "Lavender", 0xFF8E24AA to "Grape", 0xFF616161 to "Graphite", 0xFF795548 to "Cocoa",
)

/** The editor's own copy of an event while it is being changed. */
private data class Draft(
    val title: String = "",
    val allDay: Boolean = false,
    val start: LocalDateTime,
    val end: LocalDateTime,
    /** Null for a floating event. */
    val zone: TimeZone?,
    val rules: List<RecurrenceRule> = emptyList(),
    val alarms: List<Int> = emptyList(),
    val collectionId: Long = 0,
    val color: Int? = null,
    val location: String = "",
    val notes: String = "",
    val busy: Boolean = true,
    /** What the series does on days off: "" keeps them; else a [com.wasimaster.wmcalendar.engine.SkipRule]. */
    val skip: String = "",
)

/** A [Draft] as plain values, so the edits survive a rotation or the process being stopped. */
@Suppress("UNCHECKED_CAST")
private val DraftSaver: Saver<Draft?, Any> = Saver(
    save = { d ->
        d?.let {
            arrayListOf<Any?>(
                it.title, it.allDay, it.start.toString(), it.end.toString(), it.zone?.id, ArrayList(it.rules.map(RRuleCodec::format)), ArrayList(it.alarms),
                it.collectionId, it.color, it.location, it.notes, it.busy, it.skip,
            )
        }
    },
    // A shape this build does not know (saved by another version) gives no draft, and the event is read afresh.
    restore = { v ->
        (v as? List<Any?>)?.takeIf { it.size == 13 }?.let { a -> runCatching { Draft(
            title = a[0] as String, allDay = a[1] as Boolean, start = LocalDateTime.parse(a[2] as String), end = LocalDateTime.parse(a[3] as String),
            zone = (a[4] as String?)?.let { TimeZone.of(it) }, rules = (a[5] as List<String>).mapNotNull { RRuleCodec.parseOrNull(it) },
            alarms = a[6] as List<Int>, collectionId = a[7] as Long, color = a[8] as Int?, location = a[9] as String,
            notes = a[10] as String, busy = a[11] as Boolean, skip = a[12] as String,
        ) }.getOrNull() }
    },
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EditorScreen(target: EditorTarget, onDone: () -> Unit) {
    val host = LocalHost.current
    val p = host.prefs
    val context = LocalContext.current
    val haptics = rememberHaptics()
    val motion = LocalMotion.current
    val scope = rememberCoroutineScope()
    val calendars by host.store.collections.collectAsState()
    val writable = calendars.filter { !it.readOnly && it.holdsEvents }
    var base by remember { mutableStateOf<Item?>(null) }
    var draft by rememberSaveable(stateSaver = DraftSaver) { mutableStateOf<Draft?>(null) }
    var original by rememberSaveable(stateSaver = DraftSaver) { mutableStateOf<Draft?>(null) }
    var saving by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf<Item?>(null) }
    var discard by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf<String?>(null) }
    val use24 = Looks.use24h(context, p)

    LaunchedEffect(target, writable.isNotEmpty()) {
        if (writable.isEmpty()) return@LaunchedEffect
        // After a rotation the draft comes back on its own, but an existing event's stored copy still has to be read again.
        if (draft != null && (target is EditorTarget.New || base != null)) return@LaunchedEffect
        val d = when (target) {
            is EditorTarget.New -> {
                val s = target.start ?: LocalDateTime.now().withMinute(0).plusHours(1)
                val e = target.end ?: s.plusMinutes(p[S.defaultLength].toLong())
                val cal = writable.firstOrNull { it.id.toString() == p[S.defaultCalendar] } ?: writable.first()
                val base = Draft(allDay = target.allDay, start = s, end = if (target.allDay) e.toLocalDate().plusDays(if (e.toLocalDate() > s.toLocalDate()) 0 else 1).atStartOfDay() else e,
                    zone = host.zone, collectionId = cal.id, alarms = if (target.allDay) cal.defaultAllDayAlarms else cal.defaultAlarms)
                // What another app sent with the request to add an event.
                val pre = if (target.prefill) com.wasimaster.wmcalendar.Wiring.pendingInsert.value.also { com.wasimaster.wmcalendar.Wiring.pendingInsert.value = null } else null
                if (pre == null) base else base.copy(
                    title = pre.title, location = pre.location, notes = pre.description, busy = pre.busy,
                    rules = pre.rrule?.let { com.wasimaster.wmsuite.calendar.RRuleCodec.parseOrNull(it) }?.let { listOf(it) } ?: emptyList(),
                )
            }
            is EditorTarget.Existing -> {
                val (m, overrides) = host.store.series(target.masterId) ?: return@LaunchedEffect onDone()
                val o = overrides.firstOrNull { com.wasimaster.wmcalendar.engine.Expansion.wallInSeries(m, it.recurrenceId!!) == target.occurrence }
                val item = o ?: m.copy(start = m.start.withLocal(target.occurrence), end = m.start.withLocal(target.occurrence).plus(m.duration))
                base = item.copy(rules = m.rules, rdates = m.rdates, exdates = m.exdates)
                if (draft != null) return@LaunchedEffect
                Draft(
                    title = item.title, allDay = item.isAllDay, start = item.start.local,
                    // A whole-day event read from a file with DTEND equal to DTSTART (or none) is one day long, not an error to fix.
                    // An end kept in another zone than the start (a flight) is read in the start's: the draft has one zone, and saving
                    // the end's own wall time in it would move the landing by the difference between the two.
                    end = (if (item.start is TimeSpec.Zoned && item.end is TimeSpec.Zoned) item.end.localIn((item.start as TimeSpec.Zoned).zone) else item.end.local)
                        .let { if (item.isAllDay && !it.isAfter(item.start.local)) item.start.local.plusDays(1) else it },
                    // A whole day has no zone of its own; turned into a timed event it should keep to the phone's, not float.
                    zone = when (val st = item.start) { is TimeSpec.Zoned -> st.zone; is TimeSpec.AllDay -> host.zone; else -> null }, rules = m.rules, alarms = item.alarms.map { it.minutesBefore },
                    collectionId = item.collectionId, color = item.color, location = item.location, notes = item.description, busy = item.busy,
                    skip = m.extra[com.wasimaster.wmcalendar.engine.SkipRule.KEY] ?: "",
                )
            }
        }
        draft = d
        original = d
    }
    val d = draft ?: return
    val dirty = d != original
    val coll = calendars.firstOrNull { it.id == d.collectionId }
    val endsBefore = !d.end.isAfter(d.start)

    fun build(): Item {
        fun spec(t: LocalDateTime): TimeSpec = when {
            d.allDay -> TimeSpec.AllDay(t.toLocalDate())
            d.zone == null -> TimeSpec.Floating(t)
            else -> TimeSpec.Zoned(t, d.zone)
        }
        val b = base
        return (b ?: Item(collectionId = d.collectionId, uid = "", start = spec(d.start))).copy(
            collectionId = d.collectionId, title = d.title.trim(), start = spec(d.start), end = spec(d.end), rules = d.rules,
            alarms = d.alarms.map { m -> b?.alarms?.firstOrNull { it.minutesBefore == m } ?: Alarm(m) },
            color = d.color, location = d.location.trim(), description = d.notes, busy = d.busy,
            extra = (b?.extra ?: emptyMap()).let { e -> if (d.skip.isEmpty() || d.rules.isEmpty()) e - com.wasimaster.wmcalendar.engine.SkipRule.KEY else e + (com.wasimaster.wmcalendar.engine.SkipRule.KEY to d.skip) },
        )
    }

    fun save(scopeChoice: EditScope? = null) {
        // A second tap while the first save is still running would add the event twice.
        if (endsBefore || saving || (target is EditorTarget.Existing && base == null)) return
        val item = build()
        p[S.defaultCalendar] = d.collectionId.toString()
        saving = true
        scope.launch {
            var savedId = 0L
            // A refused write (a calendar gone read-only, a full disk, the event removed by a sync) is said and the
            // edits stay on screen with Save live again: these coroutines have no handler, so a throw would end the app.
            val token = try {
                when (target) {
                    is EditorTarget.New -> host.store.create(item).also { savedId = it.first }.second
                    is EditorTarget.Existing -> {
                        val master = host.store.item(target.masterId)
                        if (master?.isRecurring == true && scopeChoice == null) {
                            asking = item
                            saving = false
                            return@launch
                        }
                        savedId = target.masterId
                        host.store.edit(target.masterId, target.occurrence, item, scopeChoice ?: EditScope.ALL)
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                saving = false
                host.say(e.message ?: e.javaClass.simpleName)
                return@launch
            }
            // Days off: skipped or moved occurrences written into the series now.
            if (item.isRecurring && (d.skip.isNotEmpty() || original?.skip?.isNotEmpty() == true) && savedId != 0L) {
                runCatching { com.wasimaster.wmcalendar.sync.WorkdayRules.applyOne(context, savedId) }
            }
            haptics.confirm()
            onDone()
            host.offerUndo(token)
        }
    }

    BackHandler(enabled = dirty) { discard = true }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = { if (dirty) discard = true else onDone() }) { Icon(Icons.Outlined.Close, stringResource(R.string.close)) } },
                title = {},
                actions = {
                    Button(onClick = { save() }, enabled = !endsBefore, modifier = Modifier.padding(end = 12.dp)) { Text(stringResource(R.string.save)) }
                },
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState())) {
            val focus = remember { FocusRequester() }
            LaunchedEffect(Unit) { if (target is EditorTarget.New) runCatching { focus.requestFocus() } }
            TextField(
                value = d.title,
                onValueChange = { draft = d.copy(title = it) },
                placeholder = { Text(stringResource(R.string.title_hint), fontSize = 26.sp) },
                textStyle = MaterialTheme.typography.headlineSmall,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                colors = TextFieldDefaults.colors(focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent, focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp).focusRequester(focus),
            )
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            Field(Icons.Outlined.Schedule) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.all_day), Modifier.weight(1f))
                    Switch(d.allDay, onCheckedChange = { on ->
                        haptics.click()
                        draft = if (on) d.copy(allDay = true, start = d.start.toLocalDate().atStartOfDay(), end = d.end.toLocalDate().let { if (it > d.start.toLocalDate()) it else it.plusDays(1) }.atStartOfDay(), alarms = coll?.defaultAllDayAlarms ?: d.alarms)
                        else d.copy(allDay = false, start = d.start.toLocalDate().atTime(9, 0), end = d.start.toLocalDate().atTime(9, 0).plusMinutes(p[S.defaultLength].toLong()), alarms = coll?.defaultAlarms ?: d.alarms)
                    })
                }
            }
            DateTimeRow(stringResource(R.string.starts), d.start, d.allDay, use24, onDate = { picking = "start_date" }, onTime = { picking = "start_time" })
            DateTimeRow(stringResource(R.string.ends), if (d.allDay) d.end.minusDays(1) else d.end, d.allDay, use24, onDate = { picking = "end_date" }, onTime = { picking = "end_time" }, error = endsBefore)
            AnimatedVisibility(endsBefore, enter = expandVertically(motion.glide()) + fadeIn(), exit = shrinkVertically(motion.glide()) + fadeOut()) {
                Text(stringResource(R.string.ends_before_starts), Modifier.padding(start = 64.dp, bottom = 8.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            if (!d.allDay) {
                Field(Icons.Outlined.Public) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.floating_time))
                            Text(d.zone?.id ?: stringResource(R.string.floating_time), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(d.zone == null, onCheckedChange = { on -> draft = d.copy(zone = if (on) null else host.zone) })
                    }
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            RepeatField(d.rules, d.start.toLocalDate(), d.allDay, d.zone) { draft = d.copy(rules = it) }
            if (d.rules.isNotEmpty()) SkipField(d.skip) { draft = d.copy(skip = it) }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            ReminderField(d.alarms, d.allDay) { draft = d.copy(alarms = it) }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            CalendarField(writable, d.collectionId) { id ->
                val next = writable.firstOrNull { it.id == id }
                draft = d.copy(collectionId = id, alarms = if (d.alarms == (if (d.allDay) coll?.defaultAllDayAlarms else coll?.defaultAlarms)) (if (d.allDay) next?.defaultAllDayAlarms else next?.defaultAlarms) ?: d.alarms else d.alarms)
            }
            if (coll?.source == SourceKind.LOCAL && calendars.any { it.source != SourceKind.LOCAL && !it.readOnly }) {
                Row(Modifier.padding(start = 64.dp, end = 16.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Info, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.tertiary)
                    Text(stringResource(R.string.local_only_warning), Modifier.padding(start = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                }
            }
            ColorField(d.color, coll?.shownColor) { draft = d.copy(color = it) }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            Field(Icons.Outlined.LocationOn) {
                OutlinedTextField(d.location, { draft = d.copy(location = it) }, Modifier.fillMaxWidth(), placeholder = { Text(stringResource(R.string.location)) }, singleLine = true)
            }
            Field(Icons.Outlined.Notes) {
                OutlinedTextField(d.notes, { draft = d.copy(notes = it) }, Modifier.fillMaxWidth(), placeholder = { Text(stringResource(R.string.notes)) }, minLines = 3)
            }
            Field(Icons.Outlined.CalendarMonth) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.busy), Modifier.weight(1f))
                    Switch(d.busy, onCheckedChange = { draft = d.copy(busy = it) })
                }
            }
            Spacer(Modifier.height(48.dp))
        }
    }

    when (picking) {
        "start_date", "end_date" -> {
            val isStart = picking == "start_date"
            val shown = if (isStart) d.start.toLocalDate() else (if (d.allDay) d.end.minusDays(1) else d.end).toLocalDate()
            val state = rememberDatePickerState(initialSelectedDateMillis = shown.atStartOfDay(TimeZone.UTC).toInstant().toEpochMilli())
            DatePickerDialog(
                onDismissRequest = { picking = null },
                confirmButton = {
                    TextButton(onClick = {
                        state.selectedDateMillis?.let { ms ->
                            val date = Instant.ofEpochMilli(ms).atZone(TimeZone.UTC).toLocalDate()
                            draft = if (isStart) {
                                val len = Duration.between(d.start, d.end)
                                val s = date.atTime(d.start.toLocalTime())
                                d.copy(start = s, end = s.plus(len), rules = followStart(d.rules, d.start.toLocalDate(), date))
                            } else {
                                d.copy(end = if (d.allDay) date.plusDays(1).atStartOfDay() else date.atTime(d.end.toLocalTime()))
                            }
                        }
                        picking = null
                    }) { Text(stringResource(R.string.save)) }
                },
                dismissButton = { TextButton(onClick = { picking = null }) { Text(stringResource(R.string.cancel)) } },
            ) { DatePicker(state) }
        }
        "start_time", "end_time" -> {
            val isStart = picking == "start_time"
            val t = if (isStart) d.start.toLocalTime() else d.end.toLocalTime()
            val state = rememberTimePickerState(t.hour, t.minute, use24)
            AlertDialog(
                onDismissRequest = { picking = null },
                confirmButton = {
                    TextButton(onClick = {
                        val chosen = LocalTime.of(state.hour, state.minute)
                        draft = if (isStart) {
                            val len = Duration.between(d.start, d.end)
                            val s = d.start.toLocalDate().atTime(chosen)
                            d.copy(start = s, end = s.plus(len))
                        } else {
                            var e = d.end.toLocalDate().atTime(chosen)
                            // An end before the start on the same day means the next day: 10 PM to 1 AM.
                            if (!e.isAfter(d.start) && e.toLocalDate() == d.start.toLocalDate()) e = e.plusDays(1)
                            d.copy(end = e)
                        }
                        picking = null
                    }) { Text(stringResource(R.string.save)) }
                },
                dismissButton = { TextButton(onClick = { picking = null }) { Text(stringResource(R.string.cancel)) } },
                text = { TimePicker(state) },
            )
        }
    }

    asking?.let { item ->
        val t = target as EditorTarget.Existing
        ScopeDialog(t.masterId, t.occurrence, item, deleting = false, onPick = { s -> asking = null; save(s) }, onCancel = { asking = null })
    }
    if (discard) {
        AlertDialog(
            onDismissRequest = { discard = false },
            title = { Text(stringResource(R.string.discard_changes)) },
            confirmButton = { TextButton(onClick = { discard = false; onDone() }) { Text(stringResource(R.string.discard)) } },
            dismissButton = { TextButton(onClick = { discard = false }) { Text(stringResource(R.string.keep_editing)) } },
        )
    }
}

@Composable
private fun Field(icon: ImageVector, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Box(Modifier.padding(start = 22.dp).weight(1f)) { content() }
    }
}

@Composable
private fun DateTimeRow(label: String, at: LocalDateTime, allDay: Boolean, use24: Boolean, onDate: () -> Unit, onTime: () -> Unit, error: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(start = 64.dp, end = 12.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(64.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            at.toLocalDate().toJavaLocalDate().format(java.time.format.DateTimeFormatter.ofPattern("EEE, d MMM yyyy", Locale.getDefault())),
            Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).clickable(onClick = onDate).padding(horizontal = 6.dp, vertical = 10.dp),
            color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
        if (!allDay) {
            Text(
                clock(at.hour * 60 + at.minute, use24),
                Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onTime).padding(horizontal = 8.dp, vertical = 10.dp),
                color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

/** What a repeating event does on holidays and weekends. */
@Composable
private fun SkipField(value: String, onChange: (String) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val options = listOf(
        "" to R.string.skip_keep, "skip:h" to R.string.skip_holidays, "skip:hw" to R.string.skip_holidays_weekends,
        "next:hw" to R.string.skip_next, "previous:hw" to R.string.skip_previous,
    )
    Field(Icons.Outlined.Weekend) {
        Box {
            Text(
                stringResource(options.firstOrNull { it.first == value }?.second ?: R.string.skip_keep),
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { menu = true }.padding(vertical = 10.dp),
            )
            DropdownMenu(menu, onDismissRequest = { menu = false }) {
                for ((v, label) in options) DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = { menu = false; onChange(v) })
            }
        }
    }
}

/**
 * Rules said in terms of the start's own day, moved with it: "weekly on Monday" becomes "weekly on
 * Wednesday" when the start moves to a Wednesday, as the presets would have said for the new date.
 * Left alone, the series would start on a Wednesday and then repeat on Mondays.
 */
private fun followStart(rules: List<RecurrenceRule>, old: LocalDate, new: LocalDate): List<RecurrenceRule> {
    if (old == new) return rules
    fun nth(d: LocalDate) = (d.day - 1) / 7 + 1
    fun presetNth(d: LocalDate) = if (d.plusWeeks(1).monthValue != d.monthValue && nth(d) >= 4) -1 else nth(d)
    return rules.map { r ->
        val one = r.byDay.singleOrNull()
        when {
            r.freq == Freq.WEEKLY && one != null && one.ordinal == 0 && one.day == old.dayOfWeek -> r.copy(byDay = listOf(WeekdayNum(0, new.dayOfWeek)))
            r.freq == Freq.MONTHLY && one != null && one.day == old.dayOfWeek && (one.ordinal == nth(old) || one.ordinal == presetNth(old)) ->
                r.copy(byDay = listOf(WeekdayNum(presetNth(new), new.dayOfWeek)))
            r.freq == Freq.MONTHLY && r.byMonthDay == listOf(old.day) -> r.copy(byMonthDay = listOf(new.day))
            else -> r
        }
    }
}

/** The repeat presets for a start date, and the custom editor behind the last one. */
@Composable
private fun RepeatField(rules: List<RecurrenceRule>, start: LocalDate, allDay: Boolean, zone: TimeZone?, onChange: (List<RecurrenceRule>) -> Unit) {
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    var custom by remember { mutableStateOf(false) }
    val nth = (start.day - 1) / 7 + 1
    val last = start.plusWeeks(1).monthValue != start.monthValue
    val presets: List<Pair<String, RecurrenceRule?>> = listOf(
        context.getString(R.string.repeat_none) to null,
        context.getString(R.string.repeat_daily) to RecurrenceRule(Freq.DAILY),
        context.getString(R.string.repeat_weekdays) to RecurrenceRule(Freq.WEEKLY, byDay = listOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY).map { WeekdayNum(0, it) }),
        context.getString(R.string.repeat_weekly, start.dayOfWeek.toJavaDayOfWeek().getDisplayName(TextStyle.FULL, Locale.getDefault())) to RecurrenceRule(Freq.WEEKLY, byDay = listOf(WeekdayNum(0, start.dayOfWeek))),
        context.getString(R.string.repeat_monthly_day, start.day) to RecurrenceRule(Freq.MONTHLY),
        describe(context, RecurrenceRule(Freq.MONTHLY, byDay = listOf(WeekdayNum(if (last && nth >= 4) -1 else nth, start.dayOfWeek))), start) to RecurrenceRule(Freq.MONTHLY, byDay = listOf(WeekdayNum(if (last && nth >= 4) -1 else nth, start.dayOfWeek))),
        context.getString(R.string.repeat_yearly, start.toJavaLocalDate().format(java.time.format.DateTimeFormatter.ofPattern("d MMMM", Locale.getDefault()))) to RecurrenceRule(Freq.YEARLY),
    )
    Field(Icons.Outlined.Repeat) {
        Box {
            Text(
                if (rules.isEmpty()) context.getString(R.string.repeat_none) else rules.joinToString("; ") { describe(context, it, start) },
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { menu = true }.padding(vertical = 10.dp),
            )
            DropdownMenu(menu, onDismissRequest = { menu = false }) {
                for ((label, rule) in presets) DropdownMenuItem(text = { Text(label) }, onClick = { menu = false; onChange(listOfNotNull(rule)) })
                DropdownMenuItem(text = { Text(stringResource(R.string.repeat_custom)) }, onClick = { menu = false; custom = true })
            }
        }
    }
    if (custom) CustomRepeatDialog(rules.firstOrNull() ?: RecurrenceRule(Freq.WEEKLY, byDay = listOf(WeekdayNum(0, start.dayOfWeek))), start, allDay, zone, onDone = { r ->
        custom = false
        if (r != null) onChange(listOf(r))
    })
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun CustomRepeatDialog(initial: RecurrenceRule, start: LocalDate, allDay: Boolean, zone: TimeZone?, onDone: (RecurrenceRule?) -> Unit) {
    var freq by remember { mutableStateOf(if (initial.freq < Freq.DAILY) Freq.DAILY else initial.freq) }
    var interval by remember { mutableStateOf(initial.interval.toString()) }
    var days by remember { mutableStateOf(initial.byDay.map { it.day }.toSet().ifEmpty { setOf(start.dayOfWeek) }) }
    var end by remember { mutableStateOf(when { initial.count != null -> "count"; initial.until != null -> "until"; else -> "never" }) }
    var count by remember { mutableStateOf((initial.count ?: 10).toString()) }
    var until by remember {
        mutableStateOf(
            when (val u = initial.until) {
                is Until.OnDate -> u.date
                is Until.Floating -> u.dateTime.toLocalDate()
                is Until.AtInstant -> u.instant.atZone(zone ?: TimeZone.currentSystemDefault()).toLocalDate()
                null -> start.plusMonths(3)
            },
        )
    }
    var pickUntil by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { onDone(null) },
        title = { Text(stringResource(R.string.repeat_custom).trimEnd('…')) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.repeat_every))
                    OutlinedTextField(interval, { interval = it.filter(Char::isDigit).take(3) }, Modifier.width(72.dp).padding(horizontal = 8.dp), singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number))
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((f, label) in listOf(Freq.DAILY to R.string.freq_day, Freq.WEEKLY to R.string.freq_week, Freq.MONTHLY to R.string.freq_month, Freq.YEARLY to R.string.freq_year)) {
                        FilterChip(selected = freq == f, onClick = { freq = f }, label = { Text(stringResource(label)) })
                    }
                }
                if (freq == Freq.WEEKLY) {
                    Text(stringResource(R.string.repeat_on), style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (i in 0 until 7) {
                            val day = DayOfWeek.MONDAY.plus(i.toLong())
                            val on = day in days
                            // Named in full and ticked or not for TalkBack: "T" alone could be Tuesday or Thursday, and the fill is only a colour.
                            val dayName = day.toJavaDayOfWeek().getDisplayName(TextStyle.FULL, Locale.getDefault())
                            Box(
                                Modifier.size(36.dp).clip(CircleShape).background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh)
                                    .toggleable(on, role = androidx.compose.ui.semantics.Role.Checkbox) { days = if (on && days.size > 1) days - day else days + day }
                                    .clearAndSetSemantics { contentDescription = dayName },
                                contentAlignment = Alignment.Center,
                            ) { Text(day.toJavaDayOfWeek().getDisplayName(TextStyle.NARROW, androidx.compose.ui.platform.LocalConfiguration.current.locales[0]), color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface) }
                        }
                    }
                }
                Text(stringResource(R.string.repeat_ends), style = MaterialTheme.typography.labelLarge)
                for (option in listOf("never", "count", "until")) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.selectable(end == option, role = androidx.compose.ui.semantics.Role.RadioButton) { end = option }) {
                        RadioButton(end == option, onClick = null, modifier = Modifier.minimumInteractiveComponentSize())
                        when (option) {
                            "never" -> Text(stringResource(R.string.repeat_never))
                            "count" -> Row(verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(count, { count = it.filter(Char::isDigit).take(4) }, Modifier.width(80.dp), singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number))
                                Text(" ×")
                            }
                            else -> Text(shortDate(until), Modifier.clip(RoundedCornerShape(8.dp)).clickable { end = "until"; pickUntil = true }.padding(8.dp))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val n = interval.toIntOrNull()?.coerceAtLeast(1) ?: 1
                val untilValue: Until? = if (end != "until") null else when {
                    allDay -> Until.OnDate(until)
                    zone == null -> Until.Floating(until.atTime(23, 59, 59))
                    else -> Until.AtInstant(until.atTime(23, 59, 59).atZone(zone).toInstant())
                }
                val countValue = if (end == "count") count.toIntOrNull()?.coerceAtLeast(1) ?: 1 else null
                val weekly = days.sortedBy { (it.value + 6) % 7 }.map { WeekdayNum(0, it) }
                onDone(
                    // Same frequency: keep what this dialog cannot show (the last Friday, BYMONTHDAY, BYSETPOS...).
                    if (freq == initial.freq) {
                        initial.copy(interval = n, count = countValue, until = untilValue, byDay = if (freq == Freq.WEEKLY) weekly else initial.byDay)
                    } else {
                        RecurrenceRule(
                            freq = freq, interval = n,
                            count = countValue,
                            until = untilValue,
                            byDay = if (freq == Freq.WEEKLY) weekly else emptyList(),
                            wkst = initial.wkst,
                        )
                    },
                )
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = { onDone(null) }) { Text(stringResource(R.string.cancel)) } },
    )
    if (pickUntil) {
        val state = rememberDatePickerState(initialSelectedDateMillis = until.atStartOfDay(TimeZone.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { pickUntil = false },
            confirmButton = { TextButton(onClick = { state.selectedDateMillis?.let { until = Instant.ofEpochMilli(it).atZone(TimeZone.UTC).toLocalDate() }; pickUntil = false }) { Text(stringResource(R.string.save)) } },
        ) { DatePicker(state) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReminderField(alarms: List<Int>, allDay: Boolean, onChange: (List<Int>) -> Unit) {
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    val presets = if (allDay) listOf(-540, -480, -720, 900, 1440 + 900, 6 * 1440 + 900) else listOf(0, 5, 10, 15, 30, 60, 120, 1440, 2 * 1440, 7 * 1440)
    Field(Icons.Outlined.Notifications) {
        Column {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (m in alarms.sorted()) {
                    InputChip(selected = false, onClick = { onChange(alarms - m) }, label = { Text(alarmLabel(context, m, allDay)) }, trailingIcon = { Icon(Icons.Outlined.Close, null, Modifier.size(16.dp)) })
                }
                Box {
                    InputChip(selected = false, onClick = { menu = true }, label = { Text(stringResource(R.string.add_reminder)) }, leadingIcon = { Icon(Icons.Outlined.Add, null, Modifier.size(16.dp)) })
                    DropdownMenu(menu, onDismissRequest = { menu = false }) {
                        for (m in presets.filter { it !in alarms }) DropdownMenuItem(text = { Text(alarmLabel(context, m, allDay)) }, onClick = { menu = false; onChange(alarms + m) })
                    }
                }
            }
        }
    }
}

@Composable
private fun CalendarField(calendars: List<com.wasimaster.wmcalendar.engine.Collection>, selected: Long, onPick: (Long) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val c = calendars.firstOrNull { it.id == selected }
    Field(Icons.Outlined.CalendarMonth) {
        Box {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { menu = true }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(14.dp).clip(CircleShape).background(Color(c?.shownColor ?: 0)))
                Text(c?.title ?: "", Modifier.padding(start = 10.dp))
            }
            DropdownMenu(menu, onDismissRequest = { menu = false }) {
                for (cal in calendars) DropdownMenuItem(
                    text = { Text(cal.title) },
                    leadingIcon = { Box(Modifier.size(14.dp).clip(CircleShape).background(Color(cal.shownColor))) },
                    onClick = { menu = false; onPick(cal.id) },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColorField(selected: Int?, calendarColor: Int?, onPick: (Int?) -> Unit) {
    Field(Icons.Outlined.Palette) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Swatch(Color(calendarColor ?: 0), selected == null, stringResource(R.string.color_calendar)) { onPick(null) }
            for ((c, name) in EVENT_COLORS) Swatch(Color(c), selected == c.toInt(), name) { onPick(c.toInt()) }
        }
    }
}

@Composable
private fun Swatch(color: Color, on: Boolean, name: String, onClick: () -> Unit) {
    val ring = MaterialTheme.colorScheme.onSurface
    Box(
        Modifier.size(32.dp).clip(CircleShape).background(color)
            .then(if (on) Modifier.border(3.dp, ring, CircleShape) else Modifier)
            .clickable(onClickLabel = name, onClick = onClick)
            .semantics { contentDescription = name; selected = on },
    )
}

