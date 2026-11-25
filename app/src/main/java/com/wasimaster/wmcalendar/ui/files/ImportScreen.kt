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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
    var loaded by remember { mutableStateOf<Loaded>(Loaded.Loading) }
    LaunchedEffect(uri) {
        if (uri == null) {
            loaded = Loaded.Failed(context.getString(R.string.file_unreadable)); return@LaunchedEffect
        }
        loaded = withContext(Dispatchers.IO) {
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
            }.getOrElse { Loaded.Failed(it.message ?: context.getString(R.string.file_unreadable)) }
        }
    }
    WmScreen(title = stringResource(R.string.import_title), onBack = onBack, route = "import", icon = { Icon(Icons.Outlined.FileDownload, null) }) {
        when (val l = loaded) {
            Loaded.Loading -> Box(Modifier.fillMaxWidth().padding(48.dp)) { CircularProgressIndicator(Modifier.size(32.dp)) }
            is Loaded.Failed -> Text(l.message, Modifier.padding(24.dp), color = MaterialTheme.colorScheme.error)
            is Loaded.Calendar -> CalendarImport(l, onBack)
            is Loaded.Backup -> BackupRestore(l, onBack)
            is Loaded.Invite -> com.wasimaster.wmcalendar.ui.invites.InviteFile(l.message, onBack)
        }
    }
}

@Composable
private fun CalendarImport(l: Loaded.Calendar, onDone: () -> Unit) {
    val host = LocalHost.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val calendars by host.store.collections.collectAsState()
    val writable = calendars.filter { !it.readOnly && it.holdsEvents }
    val NEW = "new"
    // A file named like a calendar here goes back into it; any other file gets a calendar of its own.
    val sameName = writable.firstOrNull { l.cal.name != null && it.title.equals(l.cal.name, ignoreCase = true) }
    var target by remember { mutableStateOf(sameName?.id?.toString() ?: if (l.cal.name != null || writable.isEmpty()) NEW else writable.first().id.toString()) }
    var mode by remember { mutableStateOf(ImportMode.SKIP_EXISTING) }
    var preview by remember { mutableStateOf<ImportResult?>(null) }
    var busy by remember { mutableStateOf(false) }
    val newName = l.cal.name ?: l.file?.substringBeforeLast('.') ?: context.getString(R.string.imported)
    LaunchedEffect(target, mode) {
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
                    l.cal.series.minOfOrNull { it.master.start.date }?.let { a -> l.cal.series.maxOf { it.master.start.date }.let { b -> a.format(fmt) + " – " + b.format(fmt) } },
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
        for (s in l.cal.series.sortedBy { it.master.start.local }.take(8)) item(key = s.uid) {
            WmRow(title = s.master.title.ifBlank { stringResource(R.string.untitled) }, subtitle = s.master.start.date.format(fmt) + if (s.master.isRecurring) " · " + stringResource(R.string.repeats) else "")
        }
    }
    Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.End) {
        Button(enabled = !busy && (preview?.let { it.added + it.updated > 0 } ?: false), onClick = {
            busy = true
            scope.launch {
                val id = target.toLongOrNull() ?: host.store.saveCollection(
                    Collection(
                        accountId = host.store.localAccount(context.getString(R.string.starter_account)), source = SourceKind.LOCAL,
                        name = newName, color = l.cal.color ?: CALENDAR_COLORS[(calendars.size * 5) % CALENDAR_COLORS.size].first.toInt(),
                    ),
                    actor = "import",
                )
                val (r, token) = host.store.import(id, l.cal.series, mode, context.getString(R.string.import_title))
                if (token != null) host.offerUndo(token.copy(label = context.resources.getQuantityString(R.plurals.import_done, r.added + r.updated, r.added + r.updated)))
                onDone()
            }
        }) { Text(stringResource(R.string.import_go)) }
    }
}

@Composable
private fun BackupRestore(l: Loaded.Backup, onDone: () -> Unit) {
    val host = LocalHost.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var settings by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val b = l.backup
    val fmt = remember { DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT) }
    SettingsGroup(stringResource(R.string.restore_title)) {
        item {
            WmRow(
                title = b.created?.atZone(ZoneId.systemDefault())?.format(fmt)?.let { stringResource(R.string.restore_from, it) } ?: (l.file ?: ""),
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
        Button(enabled = !busy, onClick = {
            busy = true
            scope.launch {
                val n = Backups.restore(context, b, settings)
                host.say(context.resources.getQuantityString(R.plurals.restore_done, n, n))
                onDone()
            }
        }) { Text(stringResource(R.string.restore_go)) }
    }
}
