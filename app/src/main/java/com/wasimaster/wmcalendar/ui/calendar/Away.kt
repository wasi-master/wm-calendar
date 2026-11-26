package com.wasimaster.wmcalendar.ui.calendar

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.engine.Changes
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.settings.Looks
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmcalendar.ui.LocalHost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.toJavaLocalDateTime
import kotlin.time.Instant
import kotlin.time.toJavaInstant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Who made a change, in words: the journal keeps short names. */
private fun actorName(context: android.content.Context, actor: String): String = when {
    actor == "sync" -> context.getString(R.string.away_actor_sync)
    actor == "device" -> context.getString(R.string.away_actor_phone)
    actor == "import" -> context.getString(R.string.away_actor_import)
    actor.startsWith("suite:") || actor.startsWith("api:") -> actor.substringAfter(':')
    else -> actor
}

/**
 * One line at the top: what syncs, imports and invitations changed since the person last
 * looked. Tapping it lists the changes; Seen puts the line away until something else changes.
 */
/** The time in a stored "time" or "time:journal id" seen value. */
private fun seenAt(stored: String): Long? = stored.substringBefore(':').toLongOrNull()

@Composable
fun AwayStrip(onOpen: (Instance) -> Unit) {
    val host = LocalHost.current
    val p = host.prefs
    if (!p[S.awayStrip]) return
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // "time:journal id". The id decides what is new when there is one: the clock can go back.
    fun markSeen() = scope.launch { p[S.awaySeen] = withContext(Dispatchers.IO) { "${System.currentTimeMillis()}:${host.store.changesMark()}" } }
    // A first run starts the clock: everything before it is not news.
    androidx.compose.runtime.LaunchedEffect(Unit) { if (seenAt(p[S.awaySeen]) == null) markSeen() }
    val stored = p[S.awaySeen]
    val seen = seenAt(stored) ?: return
    val mark = stored.substringAfter(':', "").toLongOrNull()
    val changed = host.store.changes.collectAsState().value
    val list by produceState(emptyList<Changes.Change>(), stored, changed) {
        value = withContext(Dispatchers.IO) { Changes.summarize(host.store.changesSince(Instant.ofEpochMilli(seen), afterMark = mark)) }
    }
    if (list.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    val counts = list.groupingBy { it.kind }.eachCount()
    val parts = listOfNotNull(
        counts[Changes.Kind.MOVED]?.let { stringResource(R.string.away_moved, it) },
        counts[Changes.Kind.ADDED]?.let { stringResource(R.string.away_added, it) },
        counts[Changes.Kind.CANCELLED]?.let { stringResource(R.string.away_cancelled, it) },
        counts[Changes.Kind.REMOVED]?.let { stringResource(R.string.away_removed, it) },
        counts[Changes.Kind.CHANGED]?.let { stringResource(R.string.away_changed, it) },
    )
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.clickable { open = true }.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.away_title) + ": " + parts.joinToString(", "),
                Modifier.weight(1f).padding(vertical = 12.dp), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            TextButton(onClick = { markSeen() }) { Text(stringResource(R.string.away_seen)) }
        }
    }
    if (open) AwayDialog(list, onOpen = { c ->
        open = false
        val item = c.after ?: return@AwayDialog
        val zone = host.zone
        val day = item.start.localIn(zone).toLocalDate()
        val master = item.masterId ?: item.id
        // Found off the main thread: expanding a day's series is database work.
        scope.launch {
            val found = withContext(Dispatchers.IO) {
                host.store.queryInstances(DayRange.of(day), zone).firstOrNull { it.itemId == item.id || (it.masterId == master && it.startLocal == item.start.localIn(zone)) }
            }
            found?.let(onOpen)
        }
    }, onSeen = {
        open = false
        markSeen()
    }, onDismiss = { open = false })
}

@Composable
private fun AwayDialog(list: List<Changes.Change>, onOpen: (Changes.Change) -> Unit, onSeen: () -> Unit, onDismiss: () -> Unit) {
    val host = LocalHost.current
    val context = LocalContext.current
    val use24 = Looks.use24h(context, host.prefs)
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val fmt = DateTimeFormatter.ofPattern(if (use24) "EEE d MMM, HH:mm" else "EEE d MMM, h:mm a", locale)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.away_title)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(list) { c ->
                    val now = c.after?.start?.localIn(host.zone)
                    val what = when (c.kind) {
                        Changes.Kind.MOVED -> stringResource(R.string.away_kind_moved, c.was?.first?.localIn(host.zone)?.toJavaLocalDateTime()?.format(fmt) ?: "")
                        Changes.Kind.ADDED -> stringResource(R.string.away_kind_added)
                        Changes.Kind.CANCELLED -> stringResource(R.string.away_kind_cancelled)
                        Changes.Kind.REMOVED -> stringResource(R.string.away_kind_removed)
                        Changes.Kind.CHANGED -> stringResource(R.string.away_kind_changed)
                    }
                    Column(Modifier.fillMaxWidth().clickable(enabled = c.after != null && c.kind != Changes.Kind.REMOVED) { onOpen(c) }.padding(vertical = 10.dp)) {
                        Text(c.title.ifBlank { stringResource(R.string.no_title) }, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            listOfNotNull(now?.toJavaLocalDateTime()?.format(fmt)?.takeIf { c.kind != Changes.Kind.REMOVED }, what, stringResource(R.string.away_by, actorName(context, c.actor))).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onSeen) { Text(stringResource(R.string.away_seen)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/**
 * Looking back: a slider over the changes the journal holds, newest at the right. At each
 * point the calendar shows what it held just before that change. Nothing can be changed
 * while looking back.
 */
@Composable
fun LookBackBar(moments: List<CalendarStore.Moment>, index: Int, onIndex: (Int) -> Unit, onClose: () -> Unit) {
    val host = LocalHost.current
    val context = LocalContext.current
    val use24 = Looks.use24h(context, host.prefs)
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val fmt = DateTimeFormatter.ofPattern(if (use24) "EEE d MMM, HH:mm" else "EEE d MMM, h:mm a", locale)
    // Moments come newest first; the slider runs oldest to newest, with "now" past the end.
    val count = moments.size
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            val m = moments.getOrNull(index)
            Text(
                if (count == 0) stringResource(R.string.past_none)
                else if (m == null) stringResource(R.string.past_now)
                else stringResource(R.string.past_before, m.label) + " · " + m.at.toJavaInstant().atZone(ZoneId.systemDefault()).format(fmt),
                style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (count > 0) Slider(
                value = (count - 1 - index.coerceAtMost(count)).toFloat().let { if (index >= count) count.toFloat() else it },
                // Rounded: a snapped step can arrive as 2.9999, which toInt() would put one change back.
                onValueChange = { v -> val pos = kotlin.math.round(v).toInt(); onIndex(if (pos >= count) count else count - 1 - pos) },
                valueRange = 0f..count.toFloat(), steps = (count - 1).coerceAtLeast(0),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                // From "now" (past the end) the next older is the newest change, index 0.
                TextButton(enabled = index < count - 1 || (count > 0 && index >= count), onClick = { onIndex(if (index >= count) 0 else index + 1) }) { Text(stringResource(R.string.past_older)) }
                TextButton(enabled = index in 0 until count, onClick = { onIndex(if (index == 0) count else index - 1) }) { Text(stringResource(R.string.past_newer)) }
                Text("", Modifier.weight(1f))
                TextButton(onClick = onClose) { Text(stringResource(R.string.past_close)) }
            }
        }
    }
}
