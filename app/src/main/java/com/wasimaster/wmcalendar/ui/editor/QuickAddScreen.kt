package com.wasimaster.wmcalendar.ui.editor

import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.Wiring
import com.wasimaster.wmcalendar.ai.AiSetup
import com.wasimaster.wmcalendar.engine.Alarm
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.Planner
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmcalendar.settings.Looks
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmcalendar.sync.Prefill
import com.wasimaster.wmcalendar.sync.ai.AiEvent
import com.wasimaster.wmcalendar.ui.LocalHost
import com.wasimaster.wmkeyboard.core.icons.symbols.automirrored.outlined.ArrowBack
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.BookmarkAdd
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Mic
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.DocumentScanner
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Psychology
import com.wasimaster.wmsuite.calendar.RRuleCodec
import com.wasimaster.wmsuite.whenparse.Options
import com.wasimaster.wmsuite.whenparse.PACKS
import com.wasimaster.wmsuite.whenparse.Parsed
import com.wasimaster.wmsuite.whenparse.SpanKind
import com.wasimaster.wmsuite.whenparse.When
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.toJavaLocalDate
import kotlinx.datetime.toJavaLocalDateTime
import kotlin.time.Duration
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A saved quick-add starting point: "Gym" for an hour at the gym. */
data class Template(val name: String, val title: String, val minutes: Int?, val location: String?)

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
 * underneath. Read on the phone; an AI reading is asked for only on a tap, if set up.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun QuickAddScreen(initial: String, onBack: () -> Unit, onMore: () -> Unit) {
    val host = LocalHost.current
    val context = LocalContext.current
    val p = host.prefs
    val scope = rememberCoroutineScope()
    val colls by host.store.collections.collectAsState()
    val writable = colls.filter { !it.readOnly && it.holdsEvents }
    var field by remember { mutableStateOf(TextFieldValue(initial)) }
    var calendarId by remember { mutableStateOf(writable.firstOrNull { it.id.toString() == p[S.defaultCalendar] }?.id ?: writable.firstOrNull()?.id ?: 0L) }
    var calMenu by remember { mutableStateOf(false) }
    var pickedStart by remember { mutableStateOf<LocalDateTime?>(null) }
    var lengthFrom by remember { mutableStateOf<Int?>(null) }
    var placeFrom by remember { mutableStateOf<String?>(null) }
    var ai by remember { mutableStateOf<AiEvent?>(null) }
    var useAi by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var listening by remember { mutableStateOf<Voice.Session?>(null) }
    val use24 = Looks.use24h(context, p)
    val now = host.now
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    DisposableEffect(Unit) { onDispose { listening?.cancel?.invoke() } }

    val lang = p[S.quickLanguage].takeIf { it != "auto" } ?: Locale.getDefault().language.takeIf { it in PACKS } ?: "en"
    val opts = Options(dayFirst = Locale.getDefault().country != "US", firstDay = Looks.firstDay(p))
    val parsed: Parsed = remember(field.text, now, lang) {
        if (p[S.quickLanguage] == "auto") When.parseAny(field.text, now, lang, opts) else When.parse(field.text, now, lang, opts)
    }
    val defaultLength = Duration.ofMinutes(p[S.defaultLength].toLong())

    val reading: Reading = remember(parsed, pickedStart, lengthFrom, placeFrom, ai, useAi) {
        val a = ai
        if (useAi && a != null) Reading(a.title, a.start, a.end ?: a.start?.let { if (a.allDay) it.plusDays(1) else it.plus(defaultLength) }, a.allDay, a.rrule, a.reminders, a.location)
        else {
            val len = lengthFrom?.let { Duration.ofMinutes(it.toLong()) } ?: parsed.duration ?: defaultLength
            val s = pickedStart ?: parsed.start(now)
            val e = when {
                pickedStart != null -> s!!.plus(len)
                else -> parsed.end(now, len)
            }
            Reading(parsed.title, s, e, parsed.allDay && pickedStart == null, parsed.rule?.let(RRuleCodec::format), parsed.reminders, parsed.location ?: placeFrom)
        }
    }

    // Past titles that start with what is typed, with how long they usually ran and where.
    val suggestions by remember(parsed.title) {
        kotlinx.coroutines.flow.flow {
            val t = parsed.title.trim()
            if (!p[S.quickSuggest] || t.length < 2) { emit(emptyList()); return@flow }
            // A pause first: typing fast, each letter replaces the flow before a search starts, rather than queueing a search per letter.
            kotlinx.coroutines.delay(150)
            emit(withContext(Dispatchers.IO) {
                host.store.runSearch(t, host.zone, 60).filter { it.title.startsWith(t, ignoreCase = true) && !it.title.equals(t, ignoreCase = true) && !it.isTask }
                    .groupBy { it.title }.entries.sortedByDescending { it.value.size }.take(3)
                    .map { (title, list) -> Triple(title, list.first().durationMinutes.takeIf { m -> !list.first().allDay && m > 0 }?.toInt(), list.first().location.ifBlank { null }) }
            })
        }
    }.collectAsState(initial = emptyList())

    // Free stretches for an event with no time yet.
    val free by remember(reading.start?.toLocalDate(), parsed.time, lengthFrom, parsed.duration, pickedStart) {
        kotlinx.coroutines.flow.flow {
            if (!p[S.quickFreeTime] || parsed.time != null || pickedStart != null || parsed.allDay && parsed.date != null && parsed.endDate != null) { emit(emptyList()); return@flow }
            val len = Duration.ofMinutes((lengthFrom ?: parsed.duration?.toMinutes()?.toInt() ?: p[S.defaultLength]).toLong())
            val first = parsed.date ?: host.today
            emit(withContext(Dispatchers.IO) {
                (0L..2L).flatMap { d ->
                    val day = first.plusDays(d)
                    val from = maxOf(day.atStartOfDay().plusMinutes(p[S.workStart].toLong()), if (day == host.today) now.plusMinutes(15) else day.atStartOfDay())
                    val to = day.atStartOfDay().plusMinutes(p[S.workEnd].toLong())
                    if (from >= to) return@flatMap emptyList()
                    val busy = host.store.queryInstances(DayRange.of(day), host.zone).filter { !it.allDay && it.busy }.map { it.startLocal to it.endLocal }
                    Planner.gaps(busy, from, to, len).take(1).map { it.start }
                }.take(3)
            })
        }
    }.collectAsState(initial = emptyList())

    val needsMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (!ok) host.say(context.getString(R.string.quick_mic_refused)) }
    fun listen() {
        if (listening != null) { listening?.stop?.invoke(); listening = null; return }
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { needsMic.launch(Manifest.permission.RECORD_AUDIO); return }
        val before = field.text.trimEnd()
        listening = Voice.listen(context, Locale.getDefault().toLanguageTag(),
            onPartial = { t -> field = TextFieldValue((if (before.isEmpty()) t else "$before $t")).let { it.copy(selection = androidx.compose.ui.text.TextRange(it.text.length)) } },
            onDone = { t -> listening = null; t?.let { field = TextFieldValue(if (before.isEmpty()) it else "$before $it").let { v -> v.copy(selection = androidx.compose.ui.text.TextRange(v.text.length)) } } },
            onError = { listening = null; host.say(context.getString(R.string.quick_mic_failed)) })
    }

    // A picture to read: shared from another app, or picked here. WM Keyboard reads it on the phone.
    var readingPicture by remember { mutableStateOf(false) }
    val res = androidx.compose.ui.platform.LocalResources.current
    fun readPicture(uri: android.net.Uri) {
        readingPicture = true
        scope.launch {
            val a = com.wasimaster.wmcalendar.bridge.KeyboardPictures.read(context, uri)
            readingPicture = false
            if (a.state == com.wasimaster.wmcalendar.bridge.KeyboardPictures.State.OK) {
                // Pictures hold many lines; the parser reads one line of words best.
                val text = a.text.lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ").take(500)
                field = TextFieldValue(text, androidx.compose.ui.text.TextRange(text.length))
                useAi = false; ai = null
            } else host.say(res.getString(when (a.state) {
                com.wasimaster.wmcalendar.bridge.KeyboardPictures.State.MISSING -> R.string.picture_missing
                com.wasimaster.wmcalendar.bridge.KeyboardPictures.State.UNTRUSTED -> R.string.picture_untrusted
                com.wasimaster.wmcalendar.bridge.KeyboardPictures.State.OLD -> R.string.picture_old
                com.wasimaster.wmcalendar.bridge.KeyboardPictures.State.OFF -> R.string.picture_off
                com.wasimaster.wmcalendar.bridge.KeyboardPictures.State.NOTHING -> R.string.picture_nothing
                else -> R.string.picture_failed
            }))
        }
    }
    val pickPicture = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> uri?.let(::readPicture) }
    LaunchedEffect(Unit) {
        com.wasimaster.wmcalendar.Wiring.pendingPicture.collect { uri ->
            if (uri != null) {
                com.wasimaster.wmcalendar.Wiring.pendingPicture.value = null
                if (p[S.pictureRead]) readPicture(uri)
            }
        }
    }

    fun item(): Item? {
        val r = reading
        val start = r.start ?: return null
        // The calendars may still have been loading when the screen opened and calendarId was picked.
        val coll = writable.firstOrNull { it.id == calendarId } ?: writable.firstOrNull { it.id.toString() == p[S.defaultCalendar] } ?: writable.firstOrNull() ?: return null
        val zone = host.zone
        val s: TimeSpec = if (r.allDay) TimeSpec.AllDay(start.toLocalDate()) else TimeSpec.Zoned(start, zone)
        val e: TimeSpec = if (r.allDay) TimeSpec.AllDay((r.end ?: start.plusDays(1)).toLocalDate().let { if (!it.isAfter(start.toLocalDate())) start.toLocalDate().plusDays(1) else it })
        else TimeSpec.Zoned(r.end?.takeIf { it.isAfter(start) } ?: start.plus(defaultLength), zone)
        val alarms = r.reminders.ifEmpty { if (r.allDay) coll.defaultAllDayAlarms else coll.defaultAlarms }.map { Alarm(it) }
        return Item(
            collectionId = coll.id, uid = "", title = r.title.ifBlank { context.getString(R.string.no_title) },
            location = r.location.orEmpty(), start = s, end = e, alarms = alarms,
            rules = r.rrule?.let { RRuleCodec.parseOrNull(it) }?.let { listOf(it) } ?: emptyList(),
        )
    }

    fun save() {
        // The Done key and the Save button both land here; a second press must not add the event twice.
        if (saving) return
        val it = item() ?: run { host.say(context.getString(R.string.quick_no_when)); return }
        p[S.defaultCalendar] = it.collectionId.toString()
        saving = true
        scope.launch {
            // Refused (a calendar gone read-only, a full disk): say so and let it be tried again, rather than crash.
            val token = try { host.store.create(it, "you").second } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                saving = false
                host.say(e.message ?: e.javaClass.simpleName)
                return@launch
            }
            host.offerUndo(token)
            onBack()
        }
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.quick_title)) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back)) } },
            actions = {
                if (p[S.pictureRead]) IconButton(enabled = !readingPicture, onClick = { pickPicture.launch("image/*") }) {
                    if (readingPicture) androidx.compose.material3.CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Outlined.DocumentScanner, stringResource(R.string.picture_read), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                // Listening is said, not only shown by the red of the microphone.
                val listeningWord = stringResource(R.string.quick_listening)
                if (Voice.available(context)) IconButton(onClick = { listen() }, modifier = Modifier.semantics { if (listening != null) stateDescription = listeningWord }) {
                    Icon(Icons.Outlined.Mic, stringResource(R.string.quick_speak), tint = if (listening != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
        )
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp)) {
            val colors = spanColors()
            OutlinedTextField(
                field, { field = it; useAi = false; ai = null }, Modifier.fillMaxWidth().focusRequester(focus),
                placeholder = { Text(stringResource(R.string.quick_hint)) }, minLines = 2,
                textStyle = MaterialTheme.typography.titleMedium,
                visualTransformation = Highlight(parsed, colors),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { save() }),
            )
            // Templates and past titles, one tap away.
            val templates = Templates.read(p[S.templates])
            if (templates.isNotEmpty() || suggestions.isNotEmpty()) FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((title, minutes, place) in suggestions) AssistChip(onClick = {
                    val t = field.text
                    val at = t.indexOf(parsed.title)
                    val next = if (at >= 0 && parsed.title.isNotEmpty()) t.replaceRange(at, at + parsed.title.length, title) else "$title $t".trim()
                    field = TextFieldValue(next, androidx.compose.ui.text.TextRange(next.length)); lengthFrom = minutes; placeFrom = place
                }, label = { Text(title) })
                for (tp in templates) {
                    var menu by remember(tp) { mutableStateOf(false) }
                    Box {
                        Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.secondaryContainer,
                            modifier = Modifier.clip(MaterialTheme.shapes.small).combinedClickable(onClick = {
                                val rest = field.text.trim()
                                val next = (tp.title + " " + rest).trim()
                                field = TextFieldValue(next, androidx.compose.ui.text.TextRange(next.length)); lengthFrom = tp.minutes; placeFrom = tp.location
                            }, onLongClick = { menu = true })) { Text("★ " + tp.name, Modifier.padding(horizontal = 12.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge) }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.delete)) }, onClick = {
                                menu = false
                                val before = p[S.templates]
                                p[S.templates] = Templates.write(templates - tp)
                                host.sayUndo(context.getString(R.string.quick_template_deleted, tp.name)) { p[S.templates] = before }
                            })
                        }
                    }
                }
            }

            // What will be saved.
            Surface(Modifier.fillMaxWidth().padding(top = 16.dp), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(Modifier.padding(16.dp)) {
                    val r = reading
                    Text(r.title.ifBlank { stringResource(R.string.no_title) }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(whenText(r, use24), Modifier.padding(top = 4.dp), color = if (r.start == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                    r.rrule?.let { rule -> item()?.let { Text(describeRules(context, it), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) } ?: Text(rule) }
                    if (r.reminders.isNotEmpty()) Text(r.reminders.joinToString(", ") { alarmLabel(context, it, r.allDay) }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                for (alt in parsed.alternatives) AssistChip(onClick = { pickedStart = alt.atTime(parsed.time ?: kotlinx.datetime.LocalTime(9, 0)) },
                    label = { Text(stringResource(R.string.quick_or, alt.toJavaLocalDate().format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault())))) })
                for (t in free) AssistChip(onClick = { pickedStart = t },
                    label = { Text(stringResource(R.string.quick_free, t.toJavaLocalDateTime().format(DateTimeFormatter.ofPattern(if (use24) "EEE d MMM, HH:mm" else "EEE d MMM, h:mm a", Locale.getDefault())))) })
            }

            // The AI's reading, beside the phone's, when asked for.
            val aiOn = p[S.aiSource] != "off"
            if (aiOn) Column(Modifier.padding(top = 12.dp)) {
                val a = ai
                if (a == null) Row(verticalAlignment = Alignment.CenterVertically) {
                    if (asking) CircularProgressIndicator(Modifier.size(24.dp))
                    else TextButton(enabled = field.text.isNotBlank(), onClick = {
                        asking = true
                        scope.launch {
                            val r = withContext(Dispatchers.IO) {
                                val row = AiSetup.current(context) ?: return@withContext Result.failure(IllegalStateException(context.getString(R.string.ai_not_ready)))
                                runCatching { AiSetup.parser(row).parse(field.text, now, host.zone, lang) }
                            }
                            asking = false
                            r.onSuccess { ai = it }.onFailure { host.say(it.message ?: "") }
                        }
                    }) { Icon(Icons.Outlined.Psychology, null, Modifier.size(18.dp)); Text("  " + stringResource(R.string.quick_ask_ai)) }
                } else Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.secondaryContainer) {
                    Column(Modifier.padding(16.dp)) {
                        Text(stringResource(R.string.quick_ai_read), style = MaterialTheme.typography.labelLarge)
                        Text(a.title, style = MaterialTheme.typography.titleSmall)
                        Text(whenText(Reading(a.title, a.start, a.end, a.allDay, a.rrule, a.reminders, a.location), use24))
                        Row(Modifier.padding(top = 4.dp)) {
                            TextButton(onClick = { useAi = !useAi }) { Text(stringResource(if (useAi) R.string.quick_use_phone else R.string.quick_use_ai)) }
                        }
                    }
                }
            }

            Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                IconButton(enabled = reading.title.isNotBlank(), onClick = {
                    val r = reading
                    val mins = if (r.allDay || r.start == null || r.end == null) null else Duration.between(r.start, r.end).toMinutes().toInt()
                    val list = Templates.read(p[S.templates]).filter { it.name != r.title } + Template(r.title, r.title, mins, r.location)
                    p[S.templates] = Templates.write(list)
                    host.say(context.getString(R.string.quick_template_saved, r.title))
                }) { Icon(Icons.Outlined.BookmarkAdd, stringResource(R.string.quick_save_template)) }
                TextButton(onClick = {
                    val r = reading
                    onMore()
                    Wiring.pendingInsert.value = Prefill(title = r.title, location = r.location.orEmpty(), start = r.start, end = r.end, allDay = r.allDay, rrule = r.rrule)
                }) { Text(stringResource(R.string.quick_more)) }
                Button(enabled = reading.start != null, onClick = { save() }) { Text(stringResource(R.string.save)) }
            }
        }
    }
}

private fun whenText(r: Reading, use24: Boolean): String {
    val s = r.start ?: return "—"
    val day = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.getDefault())
    val time = DateTimeFormatter.ofPattern(if (use24) "HH:mm" else "h:mm a", Locale.getDefault())
    if (r.allDay) {
        val last = r.end?.toLocalDate()?.minusDays(1)?.takeIf { it.isAfter(s.toLocalDate()) }
        return s.toJavaLocalDateTime().format(day) + (last?.let { " – " + it.toJavaLocalDate().format(day) } ?: "")
    }
    val e = r.end
    return s.toJavaLocalDateTime().format(day) + ", " + s.toJavaLocalDateTime().format(time) + (e?.let { " – " + (if (it.toLocalDate() != s.toLocalDate()) it.toJavaLocalDateTime().format(day) + ", " else "") + it.toJavaLocalDateTime().format(time) } ?: "")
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

    override fun equals(other: Any?) = other is Highlight && other.parsed == parsed
    override fun hashCode() = parsed.hashCode()
}
