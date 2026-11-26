package com.wasimaster.wmcalendar.shared.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.engine.SearchQuery
import com.wasimaster.wmcalendar.engine.platform.IoDispatcher
import com.wasimaster.wmcalendar.shared.Looks
import com.wasimaster.wmcalendar.shared.S
import com.wasimaster.wmcalendar.shared.ui.calendar.CalendarBus
import com.wasimaster.wmcalendar.shared.ui.calendar.rememberCal
import com.wasimaster.wmcalendar.shared.ui.calendar.shortDate
import com.wasimaster.wmcalendar.shared.ui.calendar.timeRange
import com.wasimaster.wmkeyboard.core.icons.symbols.automirrored.outlined.ArrowBack
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Close
import com.wasimaster.wmsuite.platform.localeTag
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Search over every event ever kept, not only the last year: titles, places, notes, guests, tags.
 * A result opens on the calendar, at its day, with its details shown. Up and down move through
 * the results, Enter opens the marked one, Escape goes back.
 */
@Composable
fun SearchScreen(onBack: () -> Unit) {
    val host = rememberCal()
    val p = host.prefs
    val use24 = Looks.use24h(p)
    var q by rememberSaveable { mutableStateOf("") }
    var settled by remember { mutableStateOf("") }
    LaunchedEffect(q) {
        delay(150)
        settled = q
    }
    // "dentist last year": the days come out of the words, the rest is searched for in them.
    val read = remember(settled, host.today, p[S.searchDates]) {
        if (!p[S.searchDates]) SearchQuery.Read(settled, null)
        else SearchQuery.read(settled, host.today, Looks.firstDay(p)).let { r ->
            if (r.range != null) r else {
                // An exact date in the person's language: "3 March", "12/04/2026".
                val parsed = runCatching { com.wasimaster.wmsuite.whenparse.When.parseAny(settled, host.now, localeTag().substringBefore('-')) }.getOrNull()
                val d = parsed?.date?.takeIf { parsed.time == null && parsed.spans.isNotEmpty() }
                if (d == null) r else SearchQuery.Read(parsed.title, DayRange.of(d))
            }
        }
    }
    val changed = host.store.changes.collectAsState().value
    // Held with the search they answer: "nothing found" is said only once this search has come back,
    // not while it is still running over the last one's empty list.
    val answer by produceState<Pair<SearchQuery.Read, List<Instance>>?>(null, read, host.zone, changed) {
        value = read to withContext(IoDispatcher) {
            runCatching {
                (if (read.range == null) host.store.runSearch(read.words, host.zone) else host.store.runSearch(read, host.zone))
                    // One row an occurrence: the list is keyed by it, and a key twice would throw.
                    .distinctBy { it.key }
            }.getOrDefault(emptyList())
        }
    }
    val results = answer?.second.orEmpty()
    var marked by remember(results) { mutableIntStateOf(0) }
    val list = rememberLazyListState()
    LaunchedEffect(marked) { if (marked in results.indices) list.animateScrollToItem(marked) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    fun open(i: Instance) {
        CalendarBus.open.value = i
        onBack()
    }

    Box(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).onPreviewKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (e.key) {
                Key.Escape -> {
                    onBack()
                    true
                }
                Key.DirectionDown -> {
                    if (results.isNotEmpty()) marked = (marked + 1).coerceAtMost(results.lastIndex)
                    true
                }
                Key.DirectionUp -> {
                    if (results.isNotEmpty()) marked = (marked - 1).coerceAtLeast(0)
                    true
                }
                Key.Enter, Key.NumPadEnter -> {
                    results.getOrNull(marked)?.let { open(it) }
                    true
                }
                else -> false
            }
        },
        contentAlignment = Alignment.TopCenter,
    ) {
        // A readable column on a wide window rather than rows stretched across it.
        Column(Modifier.fillMaxSize().widthIn(max = 880.dp)) {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }
                TextField(
                    q, { q = it }, Modifier.weight(1f).focusRequester(focus), singleLine = true,
                    placeholder = { Text("Search events, places, people") },
                    trailingIcon = {
                        if (q.isNotEmpty()) IconButton(onClick = { q = "" }) { Icon(Icons.Outlined.Close, "Clear") }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { results.getOrNull(marked)?.let { open(it) } }),
                    colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
                    shape = RoundedCornerShape(28.dp),
                )
            }
            read.range?.let { r ->
                val words = if (r.first == r.last) shortDate(r.first, host.today.year) else shortDate(r.first, host.today.year) + " – " + shortDate(r.last, host.today.year)
                AssistChip(onClick = {}, label = { Text("In $words") }, modifier = Modifier.padding(horizontal = 20.dp))
            }
            if (settled.isNotBlank() && answer?.first == read && results.isEmpty()) {
                Text("Nothing found for “$settled”", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            LazyColumn(Modifier.fillMaxSize(), state = list) {
                items(results.size, key = { results[it].key.toString() }) { n ->
                    val i = results[n]
                    val on = n == marked
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).clip(RoundedCornerShape(12.dp))
                            .background(if (on) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                            .clickable { open(i) }.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.width(4.dp).height(36.dp).clip(RoundedCornerShape(2.dp)).background(Color(i.color)))
                        Column(Modifier.padding(start = 12.dp)) {
                            Text(i.title.ifBlank { "(No title)" }, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                timeRange(i, use24) + if (i.location.isNotBlank()) " · ${i.location}" else "",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}
