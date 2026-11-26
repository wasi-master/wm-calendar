package com.wasimaster.wmcalendar.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.settings.Looks
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmcalendar.ui.LocalHost
import com.wasimaster.wmcalendar.ui.editor.timeRange
import com.wasimaster.wmkeyboard.core.icons.symbols.automirrored.outlined.ArrowBack
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.datetime.toJavaLocalDate

/** Search over every event ever kept, not only the last year: titles, places, notes, guests, tags. */
@OptIn(FlowPreview::class)
@Composable
fun SearchScreen(onBack: () -> Unit, onOpen: (Instance) -> Unit) {
    val host = LocalHost.current
    val context = LocalContext.current
    val use24 = Looks.use24h(context, host.prefs)
    var q by rememberSaveable { mutableStateOf("") }
    var settled by remember { mutableStateOf("") }
    LaunchedEffect(q) {
        delay(150)
        settled = q
    }
    // "dentist last year": the days come out of the words, the rest is searched for in them.
    val read = remember(settled, host.today, host.prefs[S.searchDates]) {
        if (!host.prefs[S.searchDates]) com.wasimaster.wmcalendar.engine.SearchQuery.Read(settled, null)
        else com.wasimaster.wmcalendar.engine.SearchQuery.read(settled, host.today, Looks.firstDay(host.prefs)).let { r ->
            if (r.range != null) r else {
                // An exact date in the person's language: "3 March", "12/04/2026".
                val p = runCatching { com.wasimaster.wmsuite.whenparse.When.parseAny(settled, host.now, java.util.Locale.getDefault().language) }.getOrNull()
                val d = p?.date?.takeIf { p.time == null && p.spans.isNotEmpty() }
                if (d == null) r else com.wasimaster.wmcalendar.engine.SearchQuery.Read(p.title, com.wasimaster.wmcalendar.engine.DayRange.of(d))
            }
        }
    }
    val changed = host.store.changes.collectAsState().value
    // Held with the search they answer: "nothing found" is said only once this search has come back,
    // not while it is still running over the last one's empty list.
    val answer by androidx.compose.runtime.produceState<Pair<com.wasimaster.wmcalendar.engine.SearchQuery.Read, List<Instance>>?>(null, read, host.zone, changed) {
        value = read to kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            (if (read.range == null) host.store.runSearch(read.words, host.zone) else host.store.runSearch(read, host.zone))
                // One row an occurrence: the list is keyed by it, and a key twice would throw.
                .distinctBy { it.key }
        }
    }
    val results = answer?.second.orEmpty()
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back)) }
            TextField(
                q, { q = it }, Modifier.weight(1f).focusRequester(focus), singleLine = true,
                placeholder = { Text(stringResource(R.string.search_hint)) },
                colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
                shape = RoundedCornerShape(28.dp),
            )
        }
        val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
        read.range?.let { r ->
            val fmt = java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", locale)
            val words = if (r.first == r.last) r.first.toJavaLocalDate().format(fmt) else r.first.toJavaLocalDate().format(fmt) + " – " + r.last.toJavaLocalDate().format(fmt)
            androidx.compose.material3.AssistChip(onClick = {}, label = { Text(stringResource(R.string.search_in, words)) }, modifier = Modifier.padding(horizontal = 20.dp))
        }
        if (settled.isNotBlank() && answer?.first == read && results.isEmpty()) {
            Text(stringResource(R.string.search_none, settled), Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(results, key = { it.key.toString() }) { i ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).clip(RoundedCornerShape(12.dp)).clickable { onOpen(i) }.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.width(4.dp).height(36.dp).clip(RoundedCornerShape(2.dp)).background(Color(i.color)))
                    Column(Modifier.padding(start = 12.dp)) {
                        Text(i.title.ifBlank { stringResource(R.string.no_title) }, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(timeRange(i, use24) + if (i.location.isNotBlank()) " · ${i.location}" else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                }
            }
        }
    }
}
