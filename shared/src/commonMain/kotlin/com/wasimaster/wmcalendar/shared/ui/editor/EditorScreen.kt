@file:OptIn(ExperimentalLayoutApi::class)

package com.wasimaster.wmcalendar.shared.ui.editor

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.minimumInteractiveComponentSize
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wasimaster.wmcalendar.engine.Alarm
import com.wasimaster.wmcalendar.engine.EditScope
import com.wasimaster.wmcalendar.engine.Expansion
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.SkipRule
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmcalendar.shared.EditorPrefill
import com.wasimaster.wmcalendar.shared.EditorTarget
import com.wasimaster.wmcalendar.shared.HostKind
import com.wasimaster.wmcalendar.shared.LocalGraph
import com.wasimaster.wmcalendar.shared.LocalHost
import com.wasimaster.wmcalendar.shared.Pending
import com.wasimaster.wmcalendar.shared.S
import com.wasimaster.wmcalendar.shared.smart.WorkdayRules
import com.wasimaster.wmcalendar.shared.ui.common.Fmt
import com.wasimaster.wmcalendar.shared.ui.tasks.TaskSheet
import com.wasimaster.wmcalendar.shared.ui.tasks.TaskTarget
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Add
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.CalendarMonth
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Close
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Info
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.LocationOn
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Notes
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Notifications
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Palette
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Public
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Repeat
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Schedule
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Weekend
import com.wasimaster.wmsuite.calendar.Freq
import com.wasimaster.wmsuite.calendar.RRuleCodec
import com.wasimaster.wmsuite.calendar.RecurrenceRule
import com.wasimaster.wmsuite.calendar.Until
import com.wasimaster.wmsuite.calendar.WeekdayNum
import com.wasimaster.wmsuite.platform.dayName
import com.wasimaster.wmsuite.platform.monthName
import com.wasimaster.wmsuite.time.atStartOfDay
import com.wasimaster.wmsuite.time.between
import com.wasimaster.wmsuite.time.minusDays
import com.wasimaster.wmsuite.time.plus
import com.wasimaster.wmsuite.time.plusDays
import com.wasimaster.wmsuite.time.plusHours
import com.wasimaster.wmsuite.time.plusMinutes
import com.wasimaster.wmsuite.time.plusMonths
import com.wasimaster.wmsuite.time.plusWeeks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration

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
    /** What the series does on days off: "" keeps them; else a [SkipRule]. */
    val skip: String = "",
)

/**
 * The full editor: a new event, or one occurrence of an existing one. Ctrl+Enter (Cmd+Enter
 * on a Mac) or Ctrl+S saves from anywhere on it, Enter saves from the title, and Escape closes,
 * asking first when something was changed. A new task ([EditorTarget.New.task]) opens the task
 * sheet instead.
 */
@Composable
fun EditorScreen(target: EditorTarget, onClose: () -> Unit) {
    // Quick add's "More": what it read, taken once.
    val pre: EditorPrefill? = remember(target) {
        if (target is EditorTarget.New && target.prefill) Pending.prefill.value.also { Pending.prefill.value = null } else null
    }
    if (target is EditorTarget.New && (target.task || pre?.task == true)) {
        TaskSheet(
            TaskTarget.New(day = target.start?.date ?: pre?.start?.date, listId = target.collectionId ?: pre?.collectionId, title = pre?.title.orEmpty()),
            onDismiss = onClose,
            onOpenSubtask = {},
        )
        return
    }
    EventEditor(target, pre, onClose)
}

@Composable
private fun EventEditor(target: EditorTarget, pre: EditorPrefill?, onClose: () -> Unit) {
    val graph = LocalGraph.current
    val host = LocalHost.current
    val p = graph.prefs
    val scope = rememberCoroutineScope()
    val zone = rememberZone()
    val now = rememberNow()
    val calendars by graph.store.collections.collectAsState()
    val writable = calendars.filter { !it.readOnly && it.holdsEvents }
    var base by remember { mutableStateOf<Item?>(null) }
    var draft by remember { mutableStateOf<Draft?>(null) }
    var original by remember { mutableStateOf<Draft?>(null) }
    var saving by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf<Item?>(null) }
    var discard by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(target, writable.isNotEmpty()) {
        if (writable.isEmpty() || draft != null) return@LaunchedEffect
        val d = when (target) {
            is EditorTarget.New -> {
                val s = target.start ?: pre?.start ?: LocalDateTime(now.date, LocalTime(now.hour, 0)).plusHours(1)
                val e = target.end ?: pre?.end ?: s.plusMinutes(p[S.defaultLength])
                val allDay = target.allDay || pre?.allDay == true
                val wanted = target.collectionId ?: pre?.collectionId
                val cal = writable.firstOrNull { it.id == wanted } ?: writable.firstOrNull { it.id.toString() == p[S.defaultCalendar] } ?: writable.first()
                val fresh = Draft(
                    allDay = allDay, start = s,
                    end = if (allDay) e.date.plusDays(if (e.date > s.date) 0 else 1).atStartOfDay() else e,
                    zone = zone, collectionId = cal.id,
                    alarms = pre?.reminders ?: if (allDay) cal.defaultAllDayAlarms else cal.defaultAlarms,
                )
                if (pre == null) fresh else fresh.copy(
                    title = pre.title, location = pre.location, notes = pre.notes,
                    rules = pre.rrule?.let { RRuleCodec.parseOrNull(it) }?.let { listOf(it) } ?: emptyList(),
                )
            }
            is EditorTarget.Existing -> {
                val found = graph.store.series(target.masterId)
                if (found == null) { onClose(); return@LaunchedEffect }
                val (m, overrides) = found
                val o = overrides.firstOrNull { Expansion.wallInSeries(m, it.recurrenceId!!) == target.occurrence }
                val item = o ?: m.copy(start = m.start.withLocal(target.occurrence), end = m.start.withLocal(target.occurrence).plus(m.duration))
                base = item.copy(rules = m.rules, rdates = m.rdates, exdates = m.exdates)
                val startZone = (item.start as? TimeSpec.Zoned)?.zone
                Draft(
                    title = item.title, allDay = item.isAllDay, start = item.start.local,
                    // A whole-day event read from a file with DTEND equal to DTSTART (or none) is one day long, not an error to fix.
                    // An end kept in another zone than the start (a flight) is read in the start's: the draft has one zone, and saving
                    // the end's own wall time in it would move the landing by the difference between the two.
                    end = (if (startZone != null && item.end is TimeSpec.Zoned) item.end.localIn(startZone) else item.end.local)
                        .let { if (item.isAllDay && it <= item.start.local) item.start.local.plusDays(1) else it },
                    // A whole day has no zone of its own; turned into a timed event it should keep to this machine's, not float.
                    zone = when (val st = item.start) { is TimeSpec.Zoned -> st.zone; is TimeSpec.AllDay -> zone; else -> null },
                    rules = m.rules, alarms = item.alarms.map { it.minutesBefore },
                    collectionId = item.collectionId, color = item.color, location = item.location, notes = item.description, busy = item.busy,
                    skip = m.extra[SkipRule.KEY] ?: "",
                )
            }
        }
        draft = d
        original = d
    }
    val d = draft ?: return
    val dirty = d != original
    val coll = calendars.firstOrNull { it.id == d.collectionId }
    val endsBefore = d.end <= d.start

    // Read from the draft's state when called, not from [d]: a click handler kept from an earlier
    // composition would otherwise save the draft as it was then (the title typed since, lost).
    fun build(d: Draft): Item {
        fun spec(t: LocalDateTime): TimeSpec = when {
            d.allDay -> TimeSpec.AllDay(t.date)
            d.zone == null -> TimeSpec.Floating(t)
            else -> TimeSpec.Zoned(t, d.zone)
        }
        val b = base
        return (b ?: Item(collectionId = d.collectionId, uid = "", start = spec(d.start))).copy(
            collectionId = d.collectionId, title = d.title.trim(), start = spec(d.start), end = spec(d.end), rules = d.rules,
            alarms = d.alarms.map { m -> b?.alarms?.firstOrNull { it.minutesBefore == m } ?: Alarm(m) },
            color = d.color, location = d.location.trim(), description = d.notes, busy = d.busy,
            extra = (b?.extra ?: emptyMap()).let { e -> if (d.skip.isEmpty() || d.rules.isEmpty()) e - SkipRule.KEY else e + (SkipRule.KEY to d.skip) },
        )
    }

    fun save(scopeChoice: EditScope? = null) {
        val d = draft ?: return
        // A second press while the first save is still running would add the event twice.
        if (d.end <= d.start || saving || (target is EditorTarget.Existing && base == null)) return
        val item = build(d)
        p[S.defaultCalendar] = d.collectionId.toString()
        saving = true
        scope.launch {
            var savedId = 0L
            // A refused write (a calendar gone read-only, a full disk, the event removed by a sync) is said and the
            // edits stay on screen with Save live again.
            val token = try {
                when (target) {
                    is EditorTarget.New -> graph.store.create(item, "you").also { savedId = it.first }.second
                    is EditorTarget.Existing -> {
                        val master = graph.store.item(target.masterId)
                        if (master?.isRecurring == true && scopeChoice == null) {
                            asking = item
                            saving = false
                            return@launch
                        }
                        savedId = target.masterId
                        graph.store.edit(target.masterId, target.occurrence, item, scopeChoice ?: EditScope.ALL, "you")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                saving = false
                graph.say(e.message ?: e::class.simpleName ?: "Could not save")
                return@launch
            }
            // Days off: skipped or moved occurrences written into the series now.
            if (item.isRecurring && (d.skip.isNotEmpty() || original?.skip?.isNotEmpty() == true) && savedId != 0L) {
                runCatching { WorkdayRules.applyOne(graph.store, p, savedId, zone) }
            }
            onClose()
            graph.offerUndo(token)
        }
    }

    fun close() { if (draft != original) discard = true else onClose() }

    Scaffold(
        modifier = Modifier.onPreviewKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            val mod = e.isCtrlPressed || e.isMetaPressed
            when {
                e.key == Key.Escape -> { close(); true }
                mod && (e.key == Key.Enter || e.key == Key.NumPadEnter || e.key == Key.S) -> { save(); true }
                else -> false
            }
        },
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = { close() }) { Icon(Icons.Outlined.Close, "Close") } },
                title = {},
                actions = {
                    Button(onClick = { save() }, enabled = !endsBefore && !saving, modifier = Modifier.padding(end = 12.dp)) { Text("Save") }
                },
            )
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState())) {
                val focus = remember { FocusRequester() }
                LaunchedEffect(Unit) { if (target is EditorTarget.New) runCatching { focus.requestFocus() } }
                TextField(
                    value = d.title,
                    onValueChange = { draft = d.copy(title = it) },
                    placeholder = { Text("Title", fontSize = 26.sp) },
                    textStyle = MaterialTheme.typography.headlineSmall,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { save() }),
                    colors = TextFieldDefaults.colors(focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent, focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp).focusRequester(focus),
                )
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                Field(Icons.Outlined.Schedule) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("All day", Modifier.weight(1f))
                        Switch(d.allDay, onCheckedChange = { on ->
                            draft = if (on) d.copy(allDay = true, start = d.start.date.atStartOfDay(), end = d.end.date.let { if (it > d.start.date) it else it.plusDays(1) }.atStartOfDay(), alarms = coll?.defaultAllDayAlarms ?: d.alarms)
                            else LocalDateTime(d.start.date, LocalTime(9, 0)).let { s -> d.copy(allDay = false, start = s, end = s.plusMinutes(p[S.defaultLength]), alarms = coll?.defaultAlarms ?: d.alarms) }
                        })
                    }
                }
                DateTimeRow("Starts", d.start, d.allDay, onDate = { picking = "start_date" }, onTime = { picking = "start_time" })
                DateTimeRow("Ends", if (d.allDay) d.end.date.minusDays(1).atStartOfDay() else d.end, d.allDay, onDate = { picking = "end_date" }, onTime = { picking = "end_time" }, error = endsBefore)
                AnimatedVisibility(endsBefore, enter = expandVertically(tween(220)) + fadeIn(), exit = shrinkVertically(tween(220)) + fadeOut()) {
                    Text("The end is before the start.", Modifier.padding(start = 64.dp, bottom = 8.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                if (!d.allDay) {
                    Field(Icons.Outlined.Public) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Same clock time everywhere")
                                Text(d.zone?.id ?: "Same clock time everywhere", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(d.zone == null, onCheckedChange = { on -> draft = d.copy(zone = if (on) null else zone) })
                        }
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                RepeatField(d.rules, d.start.date, d.allDay, d.zone) { draft = d.copy(rules = it) }
                if (d.rules.isNotEmpty()) SkipField(d.skip) { draft = d.copy(skip = it) }
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                ReminderField(d.alarms, d.allDay) { draft = d.copy(alarms = it) }
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                CalendarField(writable, d.collectionId) { id ->
                    val next = writable.firstOrNull { it.id == id }
                    val wasDefault = d.alarms == (if (d.allDay) coll?.defaultAllDayAlarms else coll?.defaultAlarms)
                    draft = d.copy(collectionId = id, alarms = if (wasDefault) (if (d.allDay) next?.defaultAllDayAlarms else next?.defaultAlarms) ?: d.alarms else d.alarms)
                }
                if (coll?.source == SourceKind.LOCAL && calendars.any { it.source != SourceKind.LOCAL && !it.readOnly }) {
                    Row(Modifier.padding(start = 64.dp, end = 16.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Info, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.tertiary)
                        Text(
                            if (host.kind == HostKind.WEB) "Saved in this browser only; it will not sync." else "Saved on this computer only; it will not sync.",
                            Modifier.padding(start = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary,
                        )
                    }
                }
                ColorField(d.color, coll?.shownColor) { draft = d.copy(color = it) }
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                Field(Icons.Outlined.LocationOn) {
                    OutlinedTextField(d.location, { draft = d.copy(location = it) }, Modifier.fillMaxWidth(), placeholder = { Text("Location") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { save() }))
                }
                Field(Icons.Outlined.Notes) {
                    OutlinedTextField(d.notes, { draft = d.copy(notes = it) }, Modifier.fillMaxWidth(), placeholder = { Text("Notes") }, minLines = 3)
                }
                Field(Icons.Outlined.CalendarMonth) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Show as busy", Modifier.weight(1f))
                        Switch(d.busy, onCheckedChange = { draft = d.copy(busy = it) })
                    }
                }
                Spacer(Modifier.height(48.dp))
            }
        }
    }

    when (picking) {
        "start_date", "end_date" -> {
            val isStart = picking == "start_date"
            val shown = if (isStart) d.start.date else (if (d.allDay) d.end.date.minusDays(1) else d.end.date)
            DateDialog(shown, onPick = { date ->
                draft = if (isStart) {
                    val len = Duration.between(d.start, d.end)
                    val s = LocalDateTime(date, d.start.time)
                    d.copy(start = s, end = s + len, rules = followStart(d.rules, d.start.date, date))
                } else {
                    d.copy(end = if (d.allDay) date.plusDays(1).atStartOfDay() else LocalDateTime(date, d.end.time))
                }
                picking = null
            }, onDismiss = { picking = null })
        }
        "start_time", "end_time" -> {
            val isStart = picking == "start_time"
            TimeDialog(if (isStart) d.start.time else d.end.time, onPick = { chosen ->
                draft = if (isStart) {
                    val len = Duration.between(d.start, d.end)
                    val s = LocalDateTime(d.start.date, chosen)
                    d.copy(start = s, end = s + len)
                } else {
                    var e = LocalDateTime(d.end.date, chosen)
                    // An end before the start on the same day means the next day: 10 PM to 1 AM.
                    if (e <= d.start && e.date == d.start.date) e = e.plusDays(1)
                    d.copy(end = e)
                }
                picking = null
            }, onDismiss = { picking = null })
        }
    }

    asking?.let { item ->
        val t = target as EditorTarget.Existing
        ScopeDialog(t.masterId, t.occurrence, item, deleting = false, onPick = { s -> asking = null; save(s) }, onCancel = { asking = null })
    }
    if (discard) {
        AlertDialog(
            onDismissRequest = { discard = false },
            title = { Text("Discard your changes?") },
            confirmButton = { TextButton(onClick = { discard = false; onClose() }) { Text("Discard") } },
            dismissButton = { TextButton(onClick = { discard = false }) { Text("Keep editing") } },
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

/** "Tue, 3 Dec 2026". */
private fun editorDate(d: LocalDate): String = "${dayName(d.dayOfWeek, short = true)}, ${d.day} ${monthName(d.month, short = true)} ${d.year}"

@Composable
private fun DateTimeRow(label: String, at: LocalDateTime, allDay: Boolean, onDate: () -> Unit, onTime: () -> Unit, error: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(start = 64.dp, end = 12.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(64.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            editorDate(at.date),
            Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "$label date", onClick = onDate).padding(horizontal = 6.dp, vertical = 10.dp),
            color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
        if (!allDay) {
            Text(
                Fmt.time(at.time),
                Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "$label time", onClick = onTime).padding(horizontal = 8.dp, vertical = 10.dp),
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
        "" to "On holidays: as usual", "skip:h" to "Skip holidays", "skip:hw" to "Skip holidays and weekends",
        "next:hw" to "Move to the next working day", "previous:hw" to "Move to the working day before",
    )
    Field(Icons.Outlined.Weekend) {
        Box {
            Text(
                options.firstOrNull { it.first == value }?.second ?: options[0].second,
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { menu = true }.padding(vertical = 10.dp),
            )
            DropdownMenu(menu, onDismissRequest = { menu = false }) {
                for ((v, label) in options) DropdownMenuItem(text = { Text(label) }, onClick = { menu = false; onChange(v) })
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
    fun presetNth(d: LocalDate) = if (d.plusWeeks(1).month != d.month && nth(d) >= 4) -1 else nth(d)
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
    var menu by remember { mutableStateOf(false) }
    var custom by remember { mutableStateOf(false) }
    val nth = (start.day - 1) / 7 + 1
    val last = start.plusWeeks(1).month != start.month
    val nthRule = RecurrenceRule(Freq.MONTHLY, byDay = listOf(WeekdayNum(if (last && nth >= 4) -1 else nth, start.dayOfWeek)))
    val presets: List<Pair<String, RecurrenceRule?>> = listOf(
        "Does not repeat" to null,
        "Every day" to RecurrenceRule(Freq.DAILY),
        "Every weekday" to RecurrenceRule(Freq.WEEKLY, byDay = listOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY).map { WeekdayNum(0, it) }),
        "Every week on ${dayName(start.dayOfWeek)}" to RecurrenceRule(Freq.WEEKLY, byDay = listOf(WeekdayNum(0, start.dayOfWeek))),
        "Every month on day ${start.day}" to RecurrenceRule(Freq.MONTHLY),
        describe(nthRule, start) to nthRule,
        "Every year on ${dayMonth(start)}" to RecurrenceRule(Freq.YEARLY),
    )
    Field(Icons.Outlined.Repeat) {
        Box {
            Text(
                if (rules.isEmpty()) "Does not repeat" else rules.joinToString("; ") { describe(it, start) },
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "Repeat") { menu = true }.padding(vertical = 10.dp),
            )
            DropdownMenu(menu, onDismissRequest = { menu = false }) {
                for ((label, rule) in presets) DropdownMenuItem(text = { Text(label) }, onClick = { menu = false; onChange(listOfNotNull(rule)) })
                DropdownMenuItem(text = { Text("Custom…") }, onClick = { menu = false; custom = true })
            }
        }
    }
    if (custom) CustomRepeatDialog(rules.firstOrNull() ?: RecurrenceRule(Freq.WEEKLY, byDay = listOf(WeekdayNum(0, start.dayOfWeek))), start, allDay, zone, onDone = { r ->
        custom = false
        if (r != null) onChange(listOf(r))
    })
}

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
                is Until.Floating -> u.dateTime.date
                is Until.AtInstant -> u.instant.toLocalDateTime(zone ?: TimeZone.currentSystemDefault()).date
                null -> start.plusMonths(3)
            },
        )
    }
    var pickUntil by remember { mutableStateOf(false) }
    fun done() {
        val n = interval.toIntOrNull()?.coerceAtLeast(1) ?: 1
        val untilValue: Until? = if (end != "until") null else when {
            allDay -> Until.OnDate(until)
            zone == null -> Until.Floating(LocalDateTime(until, LocalTime(23, 59, 59)))
            else -> Until.AtInstant(LocalDateTime(until, LocalTime(23, 59, 59)).toInstant(zone))
        }
        val countValue = if (end == "count") count.toIntOrNull()?.coerceAtLeast(1) ?: 1 else null
        val weekly = days.sortedBy { (it.isoDayNumber + 6) % 7 }.map { WeekdayNum(0, it) }
        onDone(
            // Same frequency: keep what this dialog cannot show (the last Friday, BYMONTHDAY, BYSETPOS...).
            if (freq == initial.freq) {
                initial.copy(interval = n, count = countValue, until = untilValue, byDay = if (freq == Freq.WEEKLY) weekly else initial.byDay)
            } else {
                RecurrenceRule(freq = freq, interval = n, count = countValue, until = untilValue, byDay = if (freq == Freq.WEEKLY) weekly else emptyList(), wkst = initial.wkst)
            },
        )
    }
    AlertDialog(
        onDismissRequest = { onDone(null) },
        title = { Text("Custom") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Every")
                    OutlinedTextField(interval, { interval = it.filter(Char::isDigit).take(3) }, Modifier.width(72.dp).padding(horizontal = 8.dp), singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { done() }))
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((f, label) in listOf(Freq.DAILY to "day", Freq.WEEKLY to "week", Freq.MONTHLY to "month", Freq.YEARLY to "year")) {
                        FilterChip(selected = freq == f, onClick = { freq = f }, label = { Text(label) })
                    }
                }
                if (freq == Freq.WEEKLY) {
                    Text("On", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (day in Fmt.weekDays()) {
                            val on = day in days
                            // Named in full and ticked or not for a screen reader: "T" alone could be Tuesday or Thursday, and the fill is only a colour.
                            val full = dayName(day)
                            Box(
                                Modifier.size(36.dp).clip(CircleShape).background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh)
                                    .toggleable(on, role = Role.Checkbox) { days = if (on && days.size > 1) days - day else days + day }
                                    .clearAndSetSemantics { contentDescription = full },
                                contentAlignment = Alignment.Center,
                            ) { Text(dayName(day, short = true).take(2), color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.labelMedium) }
                        }
                    }
                }
                Text("Ends", style = MaterialTheme.typography.labelLarge)
                for (option in listOf("never", "count", "until")) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.selectable(end == option, role = Role.RadioButton) { end = option }) {
                        RadioButton(end == option, onClick = null, modifier = Modifier.minimumInteractiveComponentSize())
                        when (option) {
                            "never" -> Text("Never")
                            "count" -> Row(verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(count, { count = it.filter(Char::isDigit).take(4); end = "count" }, Modifier.width(80.dp), singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { done() }))
                                Text(" ×")
                            }
                            else -> Text(shortDate(until), Modifier.clip(RoundedCornerShape(8.dp)).clickable { end = "until"; pickUntil = true }.padding(8.dp))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { done() }) { Text("Save") } },
        dismissButton = { TextButton(onClick = { onDone(null) }) { Text("Cancel") } },
    )
    if (pickUntil) DateDialog(until, onPick = { until = it; pickUntil = false }, onDismiss = { pickUntil = false })
}

@Composable
private fun ReminderField(alarms: List<Int>, allDay: Boolean, onChange: (List<Int>) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val presets = if (allDay) listOf(-540, -480, -720, 900, 1440 + 900, 6 * 1440 + 900) else listOf(0, 5, 10, 15, 30, 60, 120, 1440, 2 * 1440, 7 * 1440)
    Field(Icons.Outlined.Notifications) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (m in alarms.sorted()) {
                val label = alarmLabel(m, allDay)
                InputChip(selected = false, onClick = { onChange(alarms - m) }, label = { Text(label) }, trailingIcon = { Icon(Icons.Outlined.Close, "Remove $label", Modifier.size(16.dp)) })
            }
            Box {
                InputChip(selected = false, onClick = { menu = true }, label = { Text("Add a reminder") }, leadingIcon = { Icon(Icons.Outlined.Add, null, Modifier.size(16.dp)) })
                DropdownMenu(menu, onDismissRequest = { menu = false }) {
                    for (m in presets.filter { it !in alarms }) DropdownMenuItem(text = { Text(alarmLabel(m, allDay)) }, onClick = { menu = false; onChange(alarms + m) })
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
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "Calendar") { menu = true }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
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

@Composable
private fun ColorField(selected: Int?, calendarColor: Int?, onPick: (Int?) -> Unit) {
    Field(Icons.Outlined.Palette) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Swatch(Color(calendarColor ?: 0), selected == null, "Calendar’s colour") { onPick(null) }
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
