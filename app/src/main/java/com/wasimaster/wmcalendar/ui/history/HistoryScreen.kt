package com.wasimaster.wmcalendar.ui.history

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.engine.EditScope
import com.wasimaster.wmcalendar.engine.HistoryEntry
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.ui.LocalHost
import com.wasimaster.wmcalendar.ui.editor.describeRules
import com.wasimaster.wmcalendar.ui.editor.shortDate
import com.wasimaster.wmsuite.settings.SettingsGroup
import com.wasimaster.wmsuite.settings.WmRow
import com.wasimaster.wmsuite.settings.WmScreen
import com.wasimaster.wmsuite.time.*
import kotlinx.coroutines.launch
import kotlin.time.toJavaInstant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Every change to one event, newest first, with what changed and a way back to any earlier version. */
@Composable
fun HistoryScreen(uid: String, onBack: () -> Unit) {
    val host = LocalHost.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val changes by host.store.changes.collectAsState()
    val entries by produceState(emptyList<HistoryEntry>(), uid, changes) { value = host.store.history(uid) }
    // One restore at a time: a second tap while the first is written would write it twice.
    var restoring by remember { mutableStateOf(false) }
    val fmt = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
    WmScreen(title = stringResource(R.string.history), onBack = onBack, route = "history") {
        if (entries.isEmpty()) Text(stringResource(R.string.history_empty), Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        SettingsGroup {
            // A change to a whole series writes its exceptions too, under one uid, group and time:
            // a key from those alone repeats, and a list with a key twice throws.
            val seen = HashMap<String, Int>()
            for (e in entries) {
                val base = "${e.group}-${e.op}-${e.at.toEpochMilli()}-${(e.after ?: e.before)?.id}"
                val n = (seen[base] ?: 0) + 1
                seen[base] = n
                item(key = if (n == 1) base else "$base#$n") {
                    val what = when (e.op) {
                        "insert" -> R.string.history_insert
                        "delete" -> R.string.history_delete
                        else -> R.string.history_update
                    }
                    Column {
                        WmRow(
                            title = stringResource(what) + (if (e.undone) " (" + stringResource(R.string.history_undone) + ")" else ""),
                            subtitle = e.at.toJavaInstant().atZone(ZoneId.systemDefault()).format(fmt) + " · " + stringResource(R.string.history_by, e.actor) + "\n" + diff(context, e.before, e.after),
                        )
                        val before = e.before
                        if (e.op == "update" && before != null && before.masterId == null) {
                            TextButton(enabled = !restoring, onClick = {
                                if (restoring) return@TextButton
                                restoring = true
                                scope.launch {
                                  try {
                                    val current = host.store.item(before.id) ?: return@launch
                                    // A calendar now read-only, or a version the store refuses, is said rather than crashing.
                                    runCatching { host.store.edit(current.id, current.start.local, before.copy(sequence = current.sequence), EditScope.ALL) }
                                        .onSuccess { host.offerUndo(it) }
                                        .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it else host.say(it.message ?: it.javaClass.simpleName) }
                                  } finally {
                                    restoring = false
                                  }
                                }
                            }, modifier = Modifier.padding(start = 56.dp)) { Text(stringResource(R.string.restore_this)) }
                        }
                    }
                }
            }
        }
    }
}

/** What changed between two versions, in words. */
private fun diff(context: android.content.Context, a: Item?, b: Item?): String {
    if (a == null) return b?.let { "“${it.title}” · ${shortDate(it.start.date)}" } ?: ""
    if (b == null) return "“${a.title}”"
    return buildList {
        if (a.title != b.title) add("“${a.title}” → “${b.title}”")
        if (a.start != b.start) add("${shortDate(a.start.date)} ${a.start.local.toLocalTime()} → ${shortDate(b.start.date)} ${b.start.local.toLocalTime()}")
        if (a.end != b.end && a.duration != b.duration) add("${a.duration.toMinutes()} min → ${b.duration.toMinutes()} min")
        if (a.rules != b.rules) add(describeRules(context, a).ifEmpty { "—" } + " → " + describeRules(context, b).ifEmpty { "—" })
        if (a.location != b.location) add("${a.location.ifEmpty { "—" }} → ${b.location.ifEmpty { "—" }}")
        if (a.collectionId != b.collectionId) add(context.getString(R.string.move_to_calendar))
        if (a.alarms != b.alarms) add(context.getString(R.string.reminders))
        if (a.exdates != b.exdates) add(context.getString(R.string.delete) + " · " + (b.exdates - a.exdates.toSet()).joinToString { shortDate(it.date) })
        if (a.description != b.description) add(context.getString(R.string.notes))
        if (a.color != b.color) add(context.getString(R.string.color))
    }.joinToString("\n")
}
