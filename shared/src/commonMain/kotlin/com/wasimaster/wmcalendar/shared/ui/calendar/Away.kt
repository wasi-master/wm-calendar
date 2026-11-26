package com.wasimaster.wmcalendar.shared.ui.calendar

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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.engine.Changes
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.engine.platform.IoDispatcher
import com.wasimaster.wmcalendar.shared.Looks
import com.wasimaster.wmcalendar.shared.S
import com.wasimaster.wmcalendar.shared.ui.grids.clock
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.toLocalDateTime
import kotlin.math.round
import kotlin.time.Clock
import kotlin.time.Instant

/** Who made a change, in words: the journal keeps short names. */
private fun actorName(actor: String): String = when {
    actor == "sync" -> "sync"
    actor == "device" -> "the phone’s calendar"
    actor == "import" -> "an import"
    actor.startsWith("suite:") || actor.startsWith("api:") -> actor.substringAfter(':')
    else -> actor
}

/** The time in a stored "time" or "time:journal id" seen value. */
private fun seenAt(stored: String): Long? = stored.substringBefore(':').toLongOrNull()

/** "Tue 24 Nov, 14:00". */
private fun dayTime(t: LocalDateTime, use24: Boolean): String = shortDate(t.date) + ", " + clock(t.hour * 60 + t.minute, use24)

/**
 * One line at the top: what syncs, imports and invitations changed since the person last
 * looked. A click lists the changes; Seen puts the line away until something else changes.
 */
@Composable
internal fun AwayStrip(onOpen: (Instance) -> Unit) {
    val host = rememberCal()
    val p = host.prefs
    if (!p[S.awayStrip]) return
    val scope = rememberCoroutineScope()
    // "time:journal id". The id decides what is new when there is one: the clock can go back.
    fun markSeen() = scope.launch {
        val mark = withContext(IoDispatcher) { host.store.changesMark() }
        p[S.awaySeen] = "${Clock.System.now().toEpochMilliseconds()}:$mark"
    }
    // A first run starts the clock: everything before it is not news.
    LaunchedEffect(Unit) { if (seenAt(p[S.awaySeen]) == null) markSeen() }
    val stored = p[S.awaySeen]
    val seen = seenAt(stored) ?: return
    val mark = stored.substringAfter(':', "").toLongOrNull()
    val changed = host.store.changes.collectAsState().value
    val list by produceState(emptyList<Changes.Change>(), stored, changed) {
        value = withContext(IoDispatcher) { runCatching { Changes.summarize(host.store.changesSince(Instant.fromEpochMilliseconds(seen), afterMark = mark)) }.getOrDefault(emptyList()) }
    }
    if (list.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    val counts = list.groupingBy { it.kind }.eachCount()
    val parts = listOfNotNull(
        counts[Changes.Kind.MOVED]?.let { "$it moved" },
        counts[Changes.Kind.ADDED]?.let { "$it new" },
        counts[Changes.Kind.CANCELLED]?.let { "$it cancelled" },
        counts[Changes.Kind.REMOVED]?.let { "$it removed" },
        counts[Changes.Kind.CHANGED]?.let { "$it changed" },
    )
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.clickable { open = true }.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "While you were away: " + parts.joinToString(", "),
                Modifier.weight(1f).padding(vertical = 12.dp), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            TextButton(onClick = { markSeen() }) { Text("Seen") }
        }
    }
    if (open) AwayDialog(list, onOpen = { c ->
        open = false
        val item = c.after ?: return@AwayDialog
        val zone = host.zone
        val at = item.start.localIn(zone)
        val master = item.masterId ?: item.id
        // Found off the main thread: expanding a day's series is database work.
        scope.launch {
            val found = withContext(IoDispatcher) {
                host.store.queryInstances(DayRange.of(at.date), zone).firstOrNull { it.itemId == item.id || (it.masterId == master && it.startLocal == at) }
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
    val host = rememberCal()
    val use24 = Looks.use24h(host.prefs)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("While you were away") },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(list) { c ->
                    val now = c.after?.start?.localIn(host.zone)
                    val what = when (c.kind) {
                        Changes.Kind.MOVED -> "Moved from " + (c.was?.first?.localIn(host.zone)?.let { dayTime(it, use24) } ?: "")
                        Changes.Kind.ADDED -> "New"
                        Changes.Kind.CANCELLED -> "Cancelled"
                        Changes.Kind.REMOVED -> "Removed"
                        Changes.Kind.CHANGED -> "Details changed"
                    }
                    Column(Modifier.fillMaxWidth().clickable(enabled = c.after != null && c.kind != Changes.Kind.REMOVED) { onOpen(c) }.padding(vertical = 10.dp)) {
                        Text(c.title.ifBlank { "(No title)" }, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            listOfNotNull(now?.let { dayTime(it, use24) }?.takeIf { c.kind != Changes.Kind.REMOVED }, what, "by " + actorName(c.actor)).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onSeen) { Text("Seen") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * Looking back: a slider over the changes the journal holds, newest at the right. At each
 * point the calendar shows what it held just before that change. Nothing can be changed
 * while looking back.
 */
@Composable
internal fun LookBackBar(moments: List<CalendarStore.Moment>, index: Int, onIndex: (Int) -> Unit, onClose: () -> Unit) {
    val host = rememberCal()
    val use24 = Looks.use24h(host.prefs)
    // Moments come newest first; the slider runs oldest to newest, with "now" past the end.
    val count = moments.size
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            val m = moments.getOrNull(index)
            Text(
                if (count == 0) "No changes recorded yet"
                else if (m == null) "As it is now"
                else "Before “${m.label}” · " + dayTime(m.at.toLocalDateTime(host.zone), use24),
                style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (count > 0) Slider(
                value = if (index >= count) count.toFloat() else (count - 1 - index).toFloat(),
                // Rounded: a snapped step can arrive as 2.9999, which toInt() would put one change back.
                onValueChange = { v ->
                    val pos = round(v).toInt()
                    onIndex(if (pos >= count) count else count - 1 - pos)
                },
                valueRange = 0f..count.toFloat(), steps = (count - 1).coerceAtLeast(0),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                // From "now" (past the end) the next older is the newest change, index 0.
                TextButton(enabled = index < count - 1 || (count > 0 && index >= count), onClick = { onIndex(if (index >= count) 0 else index + 1) }) { Text("Earlier") }
                TextButton(enabled = index in 0 until count, onClick = { onIndex(if (index == 0) count else index - 1) }) { Text("Later") }
                Text("", Modifier.weight(1f))
                TextButton(onClick = onClose) { Text("Back to now") }
            }
        }
    }
}
