package com.wasimaster.wmcalendar.shared.ui.history

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.engine.EditScope
import com.wasimaster.wmcalendar.engine.HistoryEntry
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.shared.LocalGraph
import com.wasimaster.wmcalendar.shared.ui.common.Fmt
import com.wasimaster.wmcalendar.shared.ui.editor.Group
import com.wasimaster.wmcalendar.shared.ui.editor.GroupScreen
import com.wasimaster.wmcalendar.shared.ui.editor.Line
import com.wasimaster.wmcalendar.shared.ui.editor.attempt
import com.wasimaster.wmcalendar.shared.ui.editor.describeRules
import com.wasimaster.wmcalendar.shared.ui.editor.offerUndo
import com.wasimaster.wmcalendar.shared.ui.editor.rememberZone
import com.wasimaster.wmcalendar.shared.ui.editor.shortDate
import kotlinx.coroutines.launch
import kotlinx.datetime.toLocalDateTime

/** Every change to one event, newest first, with what changed and a way back to any earlier version. */
@Composable
fun HistoryScreen(uid: String, onBack: () -> Unit) {
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    val zone = rememberZone()
    val changes by graph.store.changes.collectAsState()
    val entries by produceState(emptyList<HistoryEntry>(), uid, changes) { value = graph.store.history(uid) }
    // One restore at a time: a second press while the first is written would write it twice.
    var restoring by remember { mutableStateOf(false) }
    GroupScreen(title = "History", onBack = onBack) {
        if (entries.isEmpty()) Text("No changes recorded yet.", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        else Group {
            entries.forEachIndexed { n, e ->
                if (n > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                val what = when (e.op) {
                    "insert" -> "Added"
                    "delete" -> "Deleted"
                    else -> "Changed"
                }
                Column {
                    Line(
                        title = what + (if (e.undone) " (undone)" else ""),
                        subtitle = Fmt.dayTime(e.at.toLocalDateTime(zone)) + " · by " + e.actor + "\n" + diff(e.before, e.after),
                    )
                    val before = e.before
                    if (e.op == "update" && before != null && before.masterId == null) {
                        TextButton(enabled = !restoring, onClick = {
                            if (restoring) return@TextButton
                            restoring = true
                            scope.launch {
                                try {
                                    val current = graph.store.item(before.id) ?: return@launch
                                    // A calendar now read-only, or a version the store refuses, is said rather than crashing.
                                    graph.attempt { graph.store.edit(current.id, current.start.local, before.copy(sequence = current.sequence), EditScope.ALL, "you") }
                                        ?.let { graph.offerUndo(it) }
                                } finally {
                                    restoring = false
                                }
                            }
                        }, modifier = Modifier.padding(start = 8.dp, bottom = 4.dp)) { Text("Restore this version") }
                    }
                }
            }
        }
    }
}

/** What changed between two versions, in words. */
private fun diff(a: Item?, b: Item?): String {
    if (a == null) return b?.let { "“${it.title}” · ${shortDate(it.start.date)}" } ?: ""
    if (b == null) return "“${a.title}”"
    return buildList {
        if (a.title != b.title) add("“${a.title}” → “${b.title}”")
        if (a.start != b.start) add("${shortDate(a.start.date)} ${Fmt.time(a.start.local)} → ${shortDate(b.start.date)} ${Fmt.time(b.start.local)}")
        if (a.end != b.end && a.duration != b.duration) add("${a.duration.inWholeMinutes} min → ${b.duration.inWholeMinutes} min")
        if (a.rules != b.rules) add(describeRules(a).ifEmpty { "—" } + " → " + describeRules(b).ifEmpty { "—" })
        if (a.location != b.location) add("${a.location.ifEmpty { "—" }} → ${b.location.ifEmpty { "—" }}")
        if (a.collectionId != b.collectionId) add("Move to calendar")
        if (a.alarms != b.alarms) add("Reminders")
        if (a.exdates != b.exdates) add("Delete · " + (b.exdates - a.exdates.toSet()).joinToString { shortDate(it.date) })
        if (a.description != b.description) add("Notes")
        if (a.color != b.color) add("Colour")
    }.joinToString("\n")
}
