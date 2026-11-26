package com.wasimaster.wmcalendar.shared.ui.files

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.UndoToken
import com.wasimaster.wmcalendar.engine.ics.IcsCalendar
import com.wasimaster.wmcalendar.engine.ics.IcsCodec
import com.wasimaster.wmcalendar.engine.ics.ImportMode
import com.wasimaster.wmcalendar.engine.ics.ImportResult
import com.wasimaster.wmcalendar.engine.ics.Itip
import com.wasimaster.wmcalendar.engine.ics.ItipMethod
import com.wasimaster.wmcalendar.engine.platform.IoDispatcher
import com.wasimaster.wmcalendar.shared.AppGraph
import com.wasimaster.wmcalendar.shared.LocalGraph
import com.wasimaster.wmcalendar.shared.OpenRequest
import com.wasimaster.wmcalendar.shared.Pending
import com.wasimaster.wmcalendar.shared.PickedFile
import com.wasimaster.wmcalendar.shared.sync.BackupContents
import com.wasimaster.wmcalendar.shared.sync.Backups
import com.wasimaster.wmcalendar.shared.ui.common.Fmt
import com.wasimaster.wmcalendar.shared.ui.settings.ChoiceSetting
import com.wasimaster.wmcalendar.shared.ui.settings.SettingsGroup
import com.wasimaster.wmcalendar.shared.ui.settings.ToggleSetting
import com.wasimaster.wmcalendar.shared.ui.settings.WmRow
import com.wasimaster.wmcalendar.shared.ui.settings.WmScreen
import com.wasimaster.wmsuite.time.now
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toLocalDateTime

private sealed interface Loaded {
    /** Nothing handed over yet: the screen offers to pick a file. */
    data object Empty : Loaded
    data object Loading : Loaded
    data class Failed(val message: String) : Loaded
    data class Calendar(val file: String?, val cal: IcsCalendar, val invite: Boolean) : Loaded
    data class Backup(val file: String?, val backup: BackupContents) : Loaded
}

/** How an import or a restore ended: an Undo to offer, words to say, and whether the screen closes. */
private data class Outcome(val undo: UndoToken?, val say: String?, val close: Boolean)

/**
 * The file as read and the import under way. The work runs in the app's scope, so leaving the
 * screen does not cut an import off half way; the button stays off while it runs.
 */
@Stable
private class ImportModel(private val graph: AppGraph) {
    var loaded by mutableStateOf<Loaded>(Loaded.Empty)
    var busy by mutableStateOf(false)
    var outcome by mutableStateOf<Outcome?>(null)

    /** Runs [block] once, however often it is pressed; a failure is said and the button freed. */
    fun start(block: suspend () -> Outcome) {
        if (busy) return
        busy = true
        graph.scope.launch {
            outcome = try {
                block()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                busy = false
                Outcome(null, e.message ?: "Import failed", close = false)
            }
        }
    }

    fun load(scope: CoroutineScope, file: PickedFile) {
        loaded = Loaded.Loading
        scope.launch {
            loaded = withContext(IoDispatcher) { read(file) }
        }
    }

    private fun read(file: PickedFile): Loaded = runCatching<Loaded> {
        val bytes = file.bytes
        if (bytes.size > Files.MAX) return@runCatching Loaded.Failed(Files.TOO_BIG)
        val zone = graph.zone.value
        if (Files.isZip(bytes)) {
            Backups.read(bytes, zone)?.let { Loaded.Backup(file.name, it) } ?: Loaded.Failed("This zip is not a WM Calendar backup")
        } else {
            val text = Files.text(bytes)
            // An invitation (not a published calendar) is better answered from the event than imported.
            val invite = Itip.read(text, zone)?.let { it.method != ItipMethod.PUBLISH } ?: false
            val cal = IcsCodec.decode(text, zone)
            if (cal.series.isEmpty()) Loaded.Failed("This file has no events in it") else Loaded.Calendar(file.name, cal, invite)
        }
    }.getOrElse {
        if (it is Backups.TooNewException) Loaded.Failed("This backup is from a newer version of WM Calendar. Update the app to restore it.")
        else Loaded.Failed(it.message ?: Files.UNREADABLE)
    }
}

private fun events(n: Int) = if (n == 1) "1 event" else "$n events"

/**
 * Opening a calendar file or a backup: what is in it, where it goes, what happens to events
 * already here, and the counts before anything is written. One Undo takes the import back.
 * The file comes from [Pending.file] (a file opened with the app, a restore picked in
 * settings) or from the picker this screen offers.
 */
@Composable
fun ImportScreen(onBack: () -> Unit) {
    val graph = LocalGraph.current
    val host = graph.host
    val scope = rememberCoroutineScope()
    val m = remember { ImportModel(graph) }
    // The hand-over is taken once.
    LaunchedEffect(Unit) {
        val handed = Pending.file.value
        if (handed != null) {
            Pending.file.value = null
            m.load(this, handed)
        }
    }
    LaunchedEffect(m.outcome) {
        val o = m.outcome ?: return@LaunchedEffect
        m.outcome = null
        o.say?.let { graph.say(it, o.undo) } ?: o.undo?.let { graph.say(it.label, it) }
        if (o.close) onBack()
    }
    fun pick() {
        scope.launch {
            val f = host.openFiles(
                OpenRequest("Import", listOf("ics", "ical", "ifb", "zip"), mimeTypes = listOf("text/calendar", "application/zip")),
            ).firstOrNull() ?: return@launch
            m.load(this, f)
        }
    }
    WmScreen(title = "Import", onBack = onBack) {
        when (val l = m.loaded) {
            Loaded.Empty -> Column(Modifier.padding(24.dp)) {
                Text(
                    "Pick a calendar file (.ics) to add its events, or a WM Calendar backup (.zip) to restore it.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.End) {
                    Button(onClick = { pick() }) { Text("Choose file") }
                }
            }
            Loaded.Loading -> Box(Modifier.fillMaxWidth().padding(48.dp)) { CircularProgressIndicator(Modifier.size(32.dp)) }
            is Loaded.Failed -> Column(Modifier.padding(24.dp)) {
                Text(l.message, color = MaterialTheme.colorScheme.error)
                Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.End) {
                    Button(onClick = { pick() }) { Text("Choose another file") }
                }
            }
            is Loaded.Calendar -> CalendarImport(l, m)
            is Loaded.Backup -> BackupRestore(l, m)
        }
    }
}

@Composable
private fun CalendarImport(l: Loaded.Calendar, m: ImportModel) {
    val graph = LocalGraph.current
    val store = graph.store
    val calendars by store.collections.collectAsState()
    val writable = calendars.filter { !it.readOnly && it.holdsEvents }
    val new = "new"
    // A file named like a calendar here goes back into it; any other file gets a calendar of its own.
    val sameName = writable.firstOrNull { l.cal.name != null && it.title.equals(l.cal.name, ignoreCase = true) }
    var target by remember { mutableStateOf(sameName?.id?.toString() ?: if (l.cal.name != null || writable.isEmpty()) new else writable.first().id.toString()) }
    var mode by remember { mutableStateOf(ImportMode.SKIP_EXISTING) }
    var preview by remember { mutableStateOf<ImportResult?>(null) }
    val newName = l.cal.name ?: l.file?.substringBeforeLast('.') ?: "Imported"
    LaunchedEffect(target, mode) {
        // The counts of the last choice are not shown, nor imported by, under a new one.
        preview = null
        preview = store.previewImport(target.toLongOrNull() ?: -1L, l.cal.series, mode)
    }
    val thisYear = LocalDate.now(graph.zone.value).year
    val recurring = l.cal.series.count { it.master.isRecurring }
    if (l.invite) {
        Text(
            "This file is an invitation. Imported, its events are added as they are; to answer it, open it from the e-mail it came with.",
            Modifier.padding(horizontal = 24.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    SettingsGroup(l.file ?: newName) {
        item {
            WmRow(
                title = events(l.cal.series.size),
                subtitle = listOfNotNull(
                    if (recurring > 0) (if (recurring == 1) "1 of them repeats" else "$recurring of them repeat") else null,
                    l.cal.series.minOfOrNull { it.master.start.date }?.let { a -> l.cal.series.maxOf { it.master.start.date }.let { b -> Fmt.dayShort(a, thisYear) + " – " + Fmt.dayShort(b, thisYear) } },
                    if (l.cal.skipped > 0) "${l.cal.skipped} other entries (journals, free/busy) left out" else null,
                ).joinToString("\n"),
            )
        }
    }
    SettingsGroup("Where they go") {
        item {
            ChoiceSetting(
                title = "Calendar", subtitle = null,
                options = listOf(new to "New calendar “$newName”") + writable.map { it.id.toString() to it.title },
                selected = target,
            ) { target = it }
        }
        item {
            ChoiceSetting(
                title = "Events already in a calendar",
                subtitle = "Matched by their ID, so the same event imported twice is not doubled",
                options = listOf(ImportMode.SKIP_EXISTING.name to "Leave them as they are", ImportMode.REPLACE.name to "Use the file’s copy", ImportMode.KEEP_BOTH.name to "Keep both"),
                selected = mode.name,
            ) { mode = ImportMode.valueOf(it) }
        }
    }
    preview?.let { p ->
        SettingsGroup("What happens") {
            item {
                WmRow(
                    title = if (p.added == 1) "Adds 1 event" else "Adds ${p.added} events",
                    subtitle = listOfNotNull(
                        if (p.updated > 0) "Updates ${p.updated} already here" else null,
                        if (p.same > 0) (if (p.same == 1) "1 already here, left as it is" else "${p.same} already here, left as they are") else null,
                        if (p.elsewhere > 0) (if (p.elsewhere == 1) "1 already in another calendar, left there" else "${p.elsewhere} already in other calendars, left there") else null,
                    ).joinToString("\n").ifEmpty { null },
                )
            }
        }
    }
    SettingsGroup("First events") {
        // By place as well as uid: a file can hold one uid twice, and a key twice would throw.
        for ((n, s) in l.cal.series.sortedBy { it.master.start.local }.take(8).withIndex()) item(key = "$n:${s.uid}") {
            WmRow(title = s.master.title.ifBlank { "(No title)" }, subtitle = Fmt.dayShort(s.master.start.date, thisYear) + if (s.master.isRecurring) " · Repeats" else "")
        }
    }
    Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.End) {
        Button(enabled = !m.busy && (preview?.let { it.added + it.updated > 0 } ?: false), onClick = {
            val into = target
            val how = mode
            val color = l.cal.color ?: FILE_COLORS[(calendars.size * 5) % FILE_COLORS.size].toInt()
            m.start {
                val id = into.toLongOrNull() ?: store.saveCollection(
                    Collection(
                        accountId = withContext(IoDispatcher) { store.localAccount(Backups.LOCAL_ACCOUNT) }, source = SourceKind.LOCAL,
                        name = newName, color = color,
                    ),
                    actor = "import",
                )
                val (r, token) = store.import(id, l.cal.series, how, "Import")
                val n = r.added + r.updated
                Outcome(token, if (n == 1) "Imported 1 event" else "Imported $n events", close = true)
            }
        }) { Text("Import") }
    }
}

@Composable
private fun BackupRestore(l: Loaded.Backup, m: ImportModel) {
    val graph = LocalGraph.current
    var settings by remember { mutableStateOf(false) }
    val b = l.backup
    val zone = graph.zone.value
    SettingsGroup("Restore from a backup") {
        item {
            WmRow(
                title = b.created?.let { "Backup from " + Fmt.dayTime(it.toLocalDateTime(zone)) } ?: (l.file ?: ""),
                subtitle = events(b.events),
            )
        }
        for ((meta, cal) in b.calendars) item(key = "c" + meta.name) {
            WmRow(title = meta.name, subtitle = events(cal.series.size), leading = { ColorDot(meta.color) })
        }
        for (s in b.subscriptions) item(key = "s" + s.url) {
            WmRow(title = s.name, subtitle = "Subscription, subscribed again on restore", leading = { ColorDot(s.color) })
        }
        if (b.settings != null) item {
            ToggleSetting(title = "Also restore settings", subtitle = "Replaces your current settings with the backup’s", checked = settings) { settings = it }
        }
    }
    Text(
        "Each calendar goes into the calendar of the same name, or a new one. Nothing here is deleted.",
        Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.End) {
        Button(enabled = !m.busy, onClick = {
            val withSettings = settings
            m.start {
                val n = Backups.restore(graph, b, withSettings)
                Outcome(null, if (n == 1) "Restored 1 event" else "Restored $n events", close = true)
            }
        }) { Text("Restore") }
    }
}
