@file:OptIn(ExperimentalLayoutApi::class)

package com.wasimaster.wmcalendar.shared.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.engine.Alarm
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.Planner
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmcalendar.engine.platform.IoDispatcher
import com.wasimaster.wmcalendar.shared.EditorPrefill
import com.wasimaster.wmcalendar.shared.LocalGraph
import com.wasimaster.wmcalendar.shared.LocalHost
import com.wasimaster.wmcalendar.shared.OpenRequest
import com.wasimaster.wmcalendar.shared.Pending
import com.wasimaster.wmcalendar.shared.S
import com.wasimaster.wmcalendar.shared.ui.common.Fmt
import com.wasimaster.wmcalendar.shared.ui.ai.AiSetup
import com.wasimaster.wmcalendar.shared.ui.common.ScreenScaffold
import com.wasimaster.wmcalendar.sync.ai.AiEvent
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.BookmarkAdd
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.DocumentScanner
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Psychology
import com.wasimaster.wmsuite.calendar.RRuleCodec
import com.wasimaster.wmsuite.platform.localeTag
import com.wasimaster.wmsuite.time.atStartOfDay
import com.wasimaster.wmsuite.time.between
import com.wasimaster.wmsuite.time.minusDays
import com.wasimaster.wmsuite.time.plus
import com.wasimaster.wmsuite.time.plusDays
import com.wasimaster.wmsuite.time.plusMinutes
import com.wasimaster.wmsuite.whenparse.Options
import com.wasimaster.wmsuite.whenparse.PACKS
import com.wasimaster.wmsuite.whenparse.Parsed
import com.wasimaster.wmsuite.whenparse.SpanKind
import com.wasimaster.wmsuite.whenparse.When
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** A saved quick-add starting point: "Gym" for an hour at the gym. */
data class Template(val name: String, val title: String, val minutes: Int?, val location: String?)

/** The templates setting ([S.templates]) as a list, in the phone's JSON. */
object Templates {
    fun read(json: String): List<Template> = runCatching {
        (Json.parseToJsonElement(json) as JsonArray).mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
            Template(s("name") ?: return@mapNotNull null, s("title").orEmpty(), (o["minutes"] as? JsonPrimitive)?.intOrNull, s("location"))
        }
    }.getOrDefault(emptyList())

    fun write(list: List<Template>): String = buildJsonArray {
        list.forEach { t -> add(buildJsonObject { put("name", t.name); put("title", t.title); t.minutes?.let { put("minutes", it) }; t.location?.let { put("location", it) } }) }
    }.toString()
}

/** What was read and what the person picked over it. */
private data class Reading(val title: String, val start: LocalDateTime?, val end: LocalDateTime?, val allDay: Boolean, val rrule: String?, val reminders: List<Int>, val location: String?)

/**
 * Type an event the way you would say it: "Lunch with Sam tomorrow at 1 for an hour". The
 * words read as a date, a time or a place light up as you type, and what will be saved shows
 * underneath. Read on this machine; an AI reading is asked for only on a press, if set up.
 * Enter saves (Shift+Enter starts a new line); Escape goes back.
 */
@Composable
fun QuickAddScreen(text: String, onClose: () -> Unit, onMore: () -> Unit) {
    val graph = LocalGraph.current
    val host = LocalHost.current
    val p = graph.prefs
    val scope = rememberCoroutineScope()
    val zone = rememberZone()
    val now = rememberNow()
    val today = now.date
    val colls by graph.store.collections.collectAsState()
    val writable = colls.filter { !it.readOnly && it.holdsEvents }
    var field by remember { mutableStateOf(TextFieldValue(text, TextRange(text.length))) }
    var calendarId by remember { mutableStateOf(writable.firstOrNull { it.id.toString() == p[S.defaultCalendar] }?.id ?: writable.firstOrNull()?.id ?: 0L) }
    var calMenu by remember { mutableStateOf(false) }
    var pickedStart by remember { mutableStateOf<LocalDateTime?>(null) }
    var lengthFrom by remember { mutableStateOf<Int?>(null) }
    var placeFrom by remember { mutableStateOf<String?>(null) }
    var ai by remember { mutableStateOf<AiEvent?>(null) }
    var useAi by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var readingPicture by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    val tagLanguage = localeTag().substringBefore('-').lowercase()
    val lang = p[S.quickLanguage].takeIf { it != "auto" } ?: tagLanguage.takeIf { it in PACKS } ?: "en"
    val opts = Options(dayFirst = regionCode() != "US", firstDay = firstDayOfWeek())
    val parsed: Parsed = remember(field.text, now, lang) {
        if (p[S.quickLanguage] == "auto") When.parseAny(field.text, now, lang, opts) else When.parse(field.text, now, lang, opts)
    }
    val defaultLength: Duration = p[S.defaultLength].minutes

    val reading: Reading = remember(parsed, pickedStart, lengthFrom, placeFrom, ai, useAi) {
        val a = ai
        if (useAi && a != null) Reading(a.title, a.start, a.end ?: a.start?.let { if (a.allDay) it.plusDays(1) else it + defaultLength }, a.allDay, a.rrule, a.reminders, a.location)
        else {
            val len = lengthFrom?.minutes ?: parsed.duration ?: defaultLength
            val picked = pickedStart
            val s = picked ?: parsed.start(now)
            val e = if (picked != null) picked + len else parsed.end(now, len)
            Reading(parsed.title, s, e, parsed.allDay && picked == null, parsed.rule?.let(RRuleCodec::format), parsed.reminders, parsed.location ?: placeFrom)
        }
    }

    // Past titles that start with what is typed, with how long they usually ran and where.
    val suggestions by produceState(emptyList<Triple<String, Int?, String?>>(), parsed.title, zone) {
        val t = parsed.title.trim()
        if (!p[S.quickSuggest] || t.length < 2) { value = emptyList(); return@produceState }
        // A pause first: typing fast, each letter replaces the search before it starts.
        delay(150)
        value = withContext(IoDispatcher) {
            graph.store.runSearch(t, zone, 60).filter { it.title.startsWith(t, ignoreCase = true) && !it.title.equals(t, ignoreCase = true) && !it.isTask }
                .groupBy { it.title }.entries.sortedByDescending { it.value.size }.take(3)
                .map { (title, list) -> Triple(title, list.first().durationMinutes.takeIf { m -> !list.first().allDay && m > 0 }?.toInt(), list.first().location.ifBlank { null }) }
        }
    }

    // Free stretches for an event with no time yet.
    val free by produceState(emptyList<LocalDateTime>(), reading.start?.date, parsed.time, lengthFrom, parsed.duration, pickedStart, zone) {
        if (!p[S.quickFreeTime] || parsed.time != null || pickedStart != null || parsed.allDay && parsed.date != null && parsed.endDate != null) { value = emptyList(); return@produceState }
        val len = (lengthFrom ?: parsed.duration?.inWholeMinutes?.toInt() ?: p[S.defaultLength]).minutes
        val first = parsed.date ?: today
        value = withContext(IoDispatcher) {
            (0L..2L).flatMap { n ->
                val day = first.plusDays(n.toInt())
                val from = maxOf(day.atStartOfDay().plusMinutes(p[S.workStart]), if (day == today) now.plusMinutes(15) else day.atStartOfDay())
                val to = day.atStartOfDay().plusMinutes(p[S.workEnd])
                if (from >= to) return@flatMap emptyList()
                val busy = graph.store.queryInstances(DayRange.of(day), zone).filter { !it.allDay && it.busy }.map { it.startLocal to it.endLocal }
                Planner.gaps(busy, from, to, len).take(1).map { it.start }
            }.take(3)
        }
    }

    // A picture to read: the platform reads its text, on this machine, where it can.
    fun readPicture() {
        if (readingPicture) return
        readingPicture = true
        scope.launch {
            try {
                val file = host.openFiles(OpenRequest("Read a picture", listOf("png", "jpg", "jpeg", "webp", "gif", "bmp"), mimeTypes = listOf("image/png", "image/jpeg", "image/webp", "image/gif", "image/bmp"))).firstOrNull()
                    ?: return@launch
                val read = runCatching { host.readImageText(file) }.getOrNull()
                when {
                    read == null -> graph.say("Could not read the picture")
                    read.isBlank() -> graph.say("No text found in the picture")
                    else -> {
                        // Pictures hold many lines; the reader reads one line of words best.
                        val t = read.lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ").take(500)
                        field = TextFieldValue(t, TextRange(t.length))
                        useAi = false; ai = null
                    }
                }
            } finally {
                readingPicture = false
            }
        }
    }

    fun item(): Item? {
        val r = reading
        val start = r.start ?: return null
        // The calendars may still have been loading when the screen opened and calendarId was picked.
        val coll = writable.firstOrNull { it.id == calendarId } ?: writable.firstOrNull { it.id.toString() == p[S.defaultCalendar] } ?: writable.firstOrNull() ?: return null
        val s: TimeSpec = if (r.allDay) TimeSpec.AllDay(start.date) else TimeSpec.Zoned(start, zone)
        val e: TimeSpec = if (r.allDay) TimeSpec.AllDay((r.end ?: start.plusDays(1)).date.let { if (it <= start.date) start.date.plusDays(1) else it })
        else TimeSpec.Zoned(r.end?.takeIf { it > start } ?: (start + defaultLength), zone)
        val alarms = r.reminders.ifEmpty { if (r.allDay) coll.defaultAllDayAlarms else coll.defaultAlarms }.map { Alarm(it) }
        return Item(
            collectionId = coll.id, uid = "", title = r.title.ifBlank { "(No title)" },
            location = r.location.orEmpty(), start = s, end = e, alarms = alarms,
            rules = r.rrule?.let { RRuleCodec.parseOrNull(it) }?.let { listOf(it) } ?: emptyList(),
        )
    }

    fun save() {
        // Enter and the Save button both land here; a second press must not add the event twice.
        if (saving) return
        val it = item() ?: run { graph.say("Say when: a day, a time or both"); return }
        p[S.defaultCalendar] = it.collectionId.toString()
        saving = true
        scope.launch {
            // Refused (a calendar gone read-only, a full disk): say so and let it be tried again, rather than crash.
            val token = try { graph.store.create(it, "you").second } catch (e: CancellationException) { throw e } catch (e: Exception) {
                saving = false
                graph.say(e.message ?: e::class.simpleName ?: "Could not save")
                return@launch
            }
            graph.offerUndo(token)
            onClose()
        }
    }

    ScreenScaffold(
        title = "Quick add",
        onBack = onClose,
        actions = {
            if (p[S.pictureRead]) IconButton(enabled = !readingPicture, onClick = { readPicture() }) {
                if (readingPicture) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else Icon(Icons.Outlined.DocumentScanner, "Read a picture", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp)) {
                val colors = spanColors()
                OutlinedTextField(
                    field, { field = it; useAi = false; ai = null },
                    Modifier.fillMaxWidth().focusRequester(focus).onPreviewKeyEvent { e ->
                        if (e.type == KeyEventType.KeyDown && (e.key == Key.Enter || e.key == Key.NumPadEnter) && !e.isShiftPressed) { save(); true } else false
                    },
                    placeholder = { Text("Lunch with Sam tomorrow at 1 for an hour") }, minLines = 2,
                    textStyle = MaterialTheme.typography.titleMedium,
                    visualTransformation = Highlight(parsed, colors),
                )
                // Templates and past titles, one press away.
                val templates = Templates.read(p[S.templates])
                if (templates.isNotEmpty() || suggestions.isNotEmpty()) FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((title, minutes, place) in suggestions) AssistChip(onClick = {
                        val t = field.text
                        val at = t.indexOf(parsed.title)
                        val next = if (at >= 0 && parsed.title.isNotEmpty()) t.replaceRange(at, at + parsed.title.length, title) else "$title $t".trim()
                        field = TextFieldValue(next, TextRange(next.length)); lengthFrom = minutes; placeFrom = place
                    }, label = { Text(title) })
                    for (tp in templates) {
                        var menu by remember(tp) { mutableStateOf(false) }
                        Box {
                            Surface(
                                shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.secondaryContainer,
                                modifier = Modifier.clip(MaterialTheme.shapes.small).onSecondaryClick { menu = true }.combinedClickable(onClick = {
                                    val rest = field.text.trim()
                                    val next = (tp.title + " " + rest).trim()
                                    field = TextFieldValue(next, TextRange(next.length)); lengthFrom = tp.minutes; placeFrom = tp.location
                                }, onLongClick = { menu = true }),
                            ) { Text("★ " + tp.name, Modifier.padding(horizontal = 12.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge) }
                            DropdownMenu(menu, { menu = false }) {
                                DropdownMenuItem(text = { Text("Delete") }, onClick = {
                                    menu = false
                                    val before = p[S.templates]
                                    p[S.templates] = Templates.write(templates - tp)
                                    graph.sayUndo("Deleted template “${tp.name}”") { p[S.templates] = before }
                                })
                            }
                        }
                    }
                }

                // What will be saved.
                Surface(Modifier.fillMaxWidth().padding(top = 16.dp), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
                    Column(Modifier.padding(16.dp)) {
                        val r = reading
                        Text(r.title.ifBlank { "(No title)" }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(whenText(r), Modifier.padding(top = 4.dp), color = if (r.start == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                        r.rrule?.let { rule -> Text(item()?.let { describeRules(it) } ?: rule, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        if (r.reminders.isNotEmpty()) Text(r.reminders.joinToString(", ") { alarmLabel(it, r.allDay) }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        r.location?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        Box(Modifier.padding(top = 8.dp)) {
                            val c = writable.firstOrNull { it.id == calendarId } ?: writable.firstOrNull { it.id.toString() == p[S.defaultCalendar] } ?: writable.firstOrNull()
                            if (c != null) AssistChip(onClick = { calMenu = true }, label = { Text(c.title) }, leadingIcon = { Box(Modifier.size(10.dp).clip(CircleShape).background(Color(c.shownColor))) })
                            DropdownMenu(calMenu, { calMenu = false }) {
                                for (w in writable) DropdownMenuItem(text = { Text(w.title) }, onClick = { calendarId = w.id; calMenu = false },
                                    leadingIcon = { Box(Modifier.size(10.dp).clip(CircleShape).background(Color(w.shownColor))) })
                            }
                        }
                    }
                }

                // Another reading of an unclear date, and free times when none was given.
                if (!useAi && (parsed.alternatives.isNotEmpty() || free.isNotEmpty())) FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (alt in parsed.alternatives) AssistChip(onClick = { pickedStart = LocalDateTime(alt, parsed.time ?: LocalTime(9, 0)) }, label = { Text("Or " + shortDate(alt)) })
                    for (t in free) AssistChip(onClick = { pickedStart = t }, label = { Text("Free " + Fmt.dayTime(t)) })
                }

                // The AI's reading, beside this app's own, when asked for.
                if (p[S.aiSource] != "off") Column(Modifier.padding(top = 12.dp)) {
                    val a = ai
                    if (a == null) Row(verticalAlignment = Alignment.CenterVertically) {
                        if (asking) CircularProgressIndicator(Modifier.size(24.dp))
                        else TextButton(enabled = field.text.isNotBlank(), onClick = {
                            asking = true
                            scope.launch {
                                val r = runCatching {
                                    val row = AiSetup.current(graph) ?: throw IllegalStateException("No AI is set up")
                                    AiSetup.parser(graph, row).parse(field.text, now, zone, lang)
                                }
                                asking = false
                                r.onSuccess { ai = it }.onFailure { if (it is CancellationException) throw it else graph.say(it.message ?: "No AI is set up") }
                            }
                        }) { Icon(Icons.Outlined.Psychology, null, Modifier.size(18.dp)); Text("  Ask AI to read it") }
                    } else Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.secondaryContainer) {
                        Column(Modifier.padding(16.dp)) {
                            Text("The AI read it as", style = MaterialTheme.typography.labelLarge)
                            Text(a.title, style = MaterialTheme.typography.titleSmall)
                            Text(whenText(Reading(a.title, a.start, a.end, a.allDay, a.rrule, a.reminders, a.location)))
                            Row(Modifier.padding(top = 4.dp)) {
                                TextButton(onClick = { useAi = !useAi }) { Text(if (useAi) "Use the app’s reading" else "Use this reading") }
                            }
                        }
                    }
                }

                Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(enabled = reading.title.isNotBlank(), onClick = {
                        val r = reading
                        val s = r.start
                        val e = r.end
                        val mins = if (r.allDay || s == null || e == null) null else Duration.between(s, e).inWholeMinutes.toInt()
                        val list = Templates.read(p[S.templates]).filter { it.name != r.title } + Template(r.title, r.title, mins, r.location)
                        p[S.templates] = Templates.write(list)
                        graph.say("Saved “${r.title}” as a template")
                    }) { Icon(Icons.Outlined.BookmarkAdd, "Save as template") }
                    TextButton(onClick = {
                        val r = reading
                        Pending.prefill.value = EditorPrefill(
                            title = r.title, start = r.start, end = r.end, allDay = r.allDay, location = r.location.orEmpty(), rrule = r.rrule,
                            reminders = r.reminders.ifEmpty { null }, collectionId = calendarId.takeIf { it != 0L },
                        )
                        onMore()
                    }) { Text("More details") }
                    Button(enabled = reading.start != null && !saving, onClick = { save() }) { Text("Save") }
                }
            }
        }
    }
}

private fun whenText(r: Reading): String {
    val s = r.start ?: return "—"
    if (r.allDay) {
        val last = r.end?.date?.minusDays(1)?.takeIf { it > s.date }
        return weekdayDayMonth(s.date) + (last?.let { " – " + weekdayDayMonth(it) } ?: "")
    }
    val e = r.end
    return weekdayDayMonth(s.date) + ", " + Fmt.time(s.time) + (e?.let { " – " + (if (it.date != s.date) weekdayDayMonth(it.date) + ", " else "") + Fmt.time(it.time) } ?: "")
}

@Composable
private fun spanColors(): Map<SpanKind, Color> {
    val c = MaterialTheme.colorScheme
    return mapOf(
        SpanKind.DATE to c.primary, SpanKind.TIME to c.tertiary, SpanKind.DURATION to c.secondary,
        SpanKind.REPEAT to c.primary, SpanKind.REMINDER to c.error, SpanKind.LOCATION to c.secondary, SpanKind.ALL_DAY to c.tertiary,
    )
}

/** Colours the words read as a date, time, place or repeat; the text itself is unchanged. */
private class Highlight(val parsed: Parsed, val colors: Map<SpanKind, Color>) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val out = buildAnnotatedString {
            append(text)
            for (s in parsed.spans) {
                if (s.end > text.length) continue
                val c = colors[s.kind] ?: continue
                addStyle(SpanStyle(color = c, background = c.copy(alpha = 0.14f), fontWeight = FontWeight.SemiBold), s.start, s.end)
            }
        }
        return TransformedText(out, OffsetMapping.Identity)
    }

    override fun equals(other: Any?) = other is Highlight && other.parsed == parsed && other.colors == colors
    override fun hashCode() = parsed.hashCode()
}
