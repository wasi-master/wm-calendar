package com.wasimaster.wmcalendar.ui.files

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.Wiring
import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.ics.IcsCalendar
import com.wasimaster.wmcalendar.engine.ics.IcsCodec
import com.wasimaster.wmcalendar.engine.ics.ImportMode
import com.wasimaster.wmcalendar.engine.ics.ImportResult
import com.wasimaster.wmcalendar.sync.BackupContents
import com.wasimaster.wmcalendar.sync.Backups
import com.wasimaster.wmcalendar.ui.LocalHost
import com.wasimaster.wmcalendar.ui.common.CALENDAR_COLORS
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.FileDownload
import com.wasimaster.wmsuite.settings.ChoiceSetting
import com.wasimaster.wmsuite.settings.SettingsGroup
import com.wasimaster.wmsuite.settings.ToggleSetting
import com.wasimaster.wmsuite.settings.WmRow
import com.wasimaster.wmsuite.settings.WmScreen
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.wasimaster.wmsuite.time.toEpochMilli
import kotlinx.datetime.toJavaLocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private sealed interface Loaded {
    data object Loading : Loaded
    data class Failed(val message: String) : Loaded
    data class Calendar(val file: String?, val cal: IcsCalendar) : Loaded
    data class Backup(val file: String?, val backup: BackupContents) : Loaded
    data class Invite(val message: com.wasimaster.wmcalendar.engine.ics.Itip.Message) : Loaded
}

/** How an import or a restore ended: an Undo to offer, words to say, and whether the screen closes. */
private data class Outcome(val undo: com.wasimaster.wmcalendar.engine.UndoToken?, val say: String?, val close: Boolean)

/**
 * The file as read and the import under way, held by the screen's place in the back stack: a
 * rotation neither reads the file again nor cuts the import off (which left the button live,
 * for a second import over the first).
 */
private class ImportModel : ViewModel() {
    var loaded by mutableStateOf<Loaded>(Loaded.Loading)
    var loadedFrom: Uri? = null
    var busy by mutableStateOf(false)
    var outcome by mutableStateOf<Outcome?>(null)

    /** Runs [block] once, however often it is tapped; a failure is said and the button freed. */
    fun start(block: suspend () -> Outcome) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            outcome = try {
                block()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                busy = false
                Outcome(null, e.message ?: e.javaClass.simpleName, close = false)
            }
        }
    }
}

/**
 * Opening a calendar file or a backup: what is in it, where it goes, what happens to events
 * already here, and the counts before anything is written. One Undo takes the import back.
 */
@Composable
fun ImportScreen(onBack: () -> Unit) {
    val host = LocalHost.current
    val context = LocalContext.current
    // Saved, not just remembered: the hand-over is taken once, so after a rotation it would be gone.
    val uri: Uri? = rememberSaveable { mutableStateOf(Wiring.pendingImport.value.also { Wiring.pendingImport.value = null }) }.value
    val m = viewModel { ImportModel() }
    LaunchedEffect(m.outcome) {
        val o = m.outcome ?: return@LaunchedEffect
        m.outcome = null
        o.undo?.let { host.offerUndo(it) }
        o.say?.let { host.say(it) }
        if (o.close) onBack()
    }
    LaunchedEffect(uri) {
        if (uri == null) {
            m.loaded = Loaded.Failed(context.getString(R.string.file_unreadable)); return@LaunchedEffect
        }
        if (m.loadedFrom == uri && m.loaded !is Loaded.Loading) return@LaunchedEffect
        m.loaded = withContext(Dispatchers.IO) {
            runCatching {
                val bytes = Files.read(context, uri)
                val name = Files.name(context, uri)
                if (Files.isZip(bytes)) Backups.read(bytes)?.let { Loaded.Backup(name, it) } ?: Loaded.Failed(context.getString(R.string.import_not_backup))
                else {
                    val text = Files.text(bytes)
                    // An invitation (not a published calendar): answered rather than imported.
                    val invite = com.wasimaster.wmcalendar.engine.ics.Itip.read(text, host.zone)?.takeIf { it.method != com.wasimaster.wmcalendar.engine.ics.ItipMethod.PUBLISH }
                    val cal = IcsCodec.decode(text, host.zone)
                    if (invite != null) Loaded.Invite(invite)
                    else if (cal.series.isEmpty()) Loaded.Failed(context.getString(R.string.import_empty)) else Loaded.Calendar(name, cal)
                }
            }.getOrElse {
                // Said in the person's language, not the reader's English.
                if (it is Backups.TooNewException) Loaded.Failed(context.getString(R.string.import_backup_too_new))
                else Loaded.Failed(it.message ?: context.getString(R.string.file_unreadable))
            }
        }
        m.loadedFrom = uri
    }
    WmScreen(title = stringResource(R.string.import_title), onBack = onBack, route = "import", icon = { Icon(Icons.Outlined.FileDownload, null) }) {
        when (val l = m.loaded) {
            Loaded.Loading -> Box(Modifier.fillMaxWidth().padding(48.dp)) { CircularProgressIndicator(Modifier.size(32.dp)) }
            is Loaded.Failed -> Text(l.message, Modifier.padding(24.dp), color = MaterialTheme.colorScheme.error)
            is Loaded.Calendar -> CalendarImport(l, m)
            is Loaded.Backup -> BackupRestore(l, m)
            is Loaded.Invite -> com.wasimaster.wmcalendar.ui.invites.InviteFile(l.message, onBack)
        }
    }
}

@Composable
private fun CalendarImport(l: Loaded.Calendar, m: ImportModel) {
    val host = LocalHost.current
    val context = LocalContext.current
    val calendars by host.store.collections.collectAsState()
    val writable = calendars.filter { !it.readOnly && it.holdsEvents }
    val NEW = "new"
    // A file named like a calendar here goes back into it; any other file gets a calendar of its own.
    val sameName = writable.firstOrNull { l.cal.name != null && it.title.equals(l.cal.name, ignoreCase = true) }
    var target by rememberSaveable { mutableStateOf(sameName?.id?.toString() ?: if (l.cal.name != null || writable.isEmpty()) NEW else writable.first().id.toString()) }
    var mode by rememberSaveable { mutableStateOf(ImportMode.SKIP_EXISTING) }
    var preview by remember { mutableStateOf<ImportResult?>(null) }
    val newName = l.cal.name ?: l.file?.substringBeforeLast('.') ?: context.getString(R.string.imported)
    LaunchedEffect(target, mode) {
        // The counts of the last choice are not shown, nor imported by, under a new one.
        preview = null
        preview = host.store.previewImport(target.toLongOrNull() ?: -1L, l.cal.series, mode)
    }
    val fmt = remember { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM) }
    val recurring = l.cal.series.count { it.master.isRecurring }
    SettingsGroup(l.file ?: newName) {
        item {
            WmRow(
                title = pluralStringResource(R.plurals.import_events, l.cal.series.size, l.cal.series.size),
                subtitle = listOfNotNull(
                    if (recurring > 0) pluralStringResource(R.plurals.import_repeating, recurring, recurring) else null,
                    l.cal.series.minOfOrNull { it.master.start.date }?.let { a -> l.cal.series.maxOf { it.master.start.date }.let { b -> a.toJavaLocalDate().format(fmt) + " – " + b.toJavaLocalDate().format(fmt) } },
                    if (l.cal.skipped > 0) stringResource(R.string.import_skipped, l.cal.skipped) else null,
                ).joinToString("\n"),
            )
        }
    }
    SettingsGroup(stringResource(R.string.import_where)) {
        item {
            ChoiceSetting(
                title = stringResource(R.string.calendar),
                options = listOf(NEW to stringResource(R.string.import_new_calendar, newName)) + writable.map { it.id.toString() to it.title },
                selected = target,
            ) { target = it }
        }
        item {
            ChoiceSetting(
                title = stringResource(R.string.import_existing),
                subtitle = stringResource(R.string.import_existing_sum),
                options = listOf(ImportMode.SKIP_EXISTING to stringResource(R.string.import_skip), ImportMode.REPLACE to stringResource(R.string.import_replace), ImportMode.KEEP_BOTH to stringResource(R.string.import_both)),
                selected = mode,
            ) { mode = it }
        }
    }
    preview?.let { p ->
        SettingsGroup(stringResource(R.string.import_what)) {
            item {
                WmRow(
                    title = pluralStringResource(R.plurals.import_will_add, p.added, p.added),
                    subtitle = listOfNotNull(
                        if (p.updated > 0) pluralStringResource(R.plurals.import_will_update, p.updated, p.updated) else null,
                        if (p.same > 0) pluralStringResource(R.plurals.import_already, p.same, p.same) else null,
                        if (p.elsewhere > 0) pluralStringResource(R.plurals.import_elsewhere, p.elsewhere, p.elsewhere) else null,
                    ).joinToString("\n").ifEmpty { null },
                )
            }
        }
    }
    SettingsGroup(stringResource(R.string.import_sample)) {
        // By place as well as uid: a file can hold one uid twice, and a key twice would throw.
        for ((n, s) in l.cal.series.sortedBy { it.master.start.local }.take(8).withIndex()) item(key = "$n:${s.uid}") {
            WmRow(title = s.master.title.ifBlank { stringResource(R.string.untitled) }, subtitle = s.master.start.date.toJavaLocalDate().format(fmt) + if (s.master.isRecurring) " · " + stringResource(R.string.repeats) else "")
        }
    }
    Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.End) {
        Button(enabled = !m.busy && (preview?.let { it.added + it.updated > 0 } ?: false), onClick = {
            val into = target
            val how = mode
            val color = l.cal.color ?: CALENDAR_COLORS[(calendars.size * 5) % CALENDAR_COLORS.size].first.toInt()
            val res = context.applicationContext
            val store = host.store
            m.start {
                val id = into.toLongOrNull() ?: store.saveCollection(
                    Collection(
                        accountId = withContext(Dispatchers.IO) { store.localAccount(res.getString(R.string.starter_account)) }, source = SourceKind.LOCAL,
                        name = newName, color = color,
                    ),
                    actor = "import",
                )
                val (r, token) = store.import(id, l.cal.series, how, res.getString(R.string.import_title))
                Outcome(token?.copy(label = res.resources.getQuantityString(R.plurals.import_done, r.added + r.updated, r.added + r.updated)), null, close = true)
            }
        }) { Text(stringResource(R.string.import_go)) }
    }
}

@Composable
private fun BackupRestore(l: Loaded.Backup, m: ImportModel) {
    val context = LocalContext.current
    var settings by rememberSaveable { mutableStateOf(false) }
    val b = l.backup
    val fmt = remember { DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT) }
    SettingsGroup(stringResource(R.string.restore_title)) {
        item {
            WmRow(
                title = b.created?.let { java.time.Instant.ofEpochMilli(it.toEpochMilli()) }?.atZone(ZoneId.systemDefault())?.format(fmt)?.let { stringResource(R.string.restore_from, it) } ?: (l.file ?: ""),
                subtitle = pluralStringResource(R.plurals.import_events, b.events, b.events),
            )
        }
        for ((meta, cal) in b.calendars) item(key = "c" + meta.name) {
            WmRow(
                title = meta.name, subtitle = pluralStringResource(R.plurals.import_events, cal.series.size, cal.series.size),
                leading = { Box(Modifier.size(16.dp).clip(CircleShape).background(Color(meta.color))) },
            )
        }
        for (s in b.subscriptions) item(key = "s" + s.url) {
            WmRow(title = s.name, subtitle = stringResource(R.string.restore_subscription), leading = { Box(Modifier.size(16.dp).clip(CircleShape).background(Color(s.color))) })
        }
        if (b.settings != null) item {
            ToggleSetting(title = stringResource(R.string.restore_settings), subtitle = stringResource(R.string.restore_settings_sum), checked = settings) { settings = it }
        }
    }
    Text(stringResource(R.string.restore_note), Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.End) {
        Button(enabled = !m.busy, onClick = {
            val res = context.applicationContext
            val withSettings = settings
            m.start {
                // Off the main thread: the restore writes the habits and countdowns straight to the database.
                val n = withContext(Dispatchers.IO) { Backups.restore(res, b, withSettings) }
                Outcome(null, res.resources.getQuantityString(R.plurals.restore_done, n, n), close = true)
            }
        }) { Text(stringResource(R.string.restore_go)) }
    }
}
