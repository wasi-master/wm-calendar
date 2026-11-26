package com.wasimaster.wmcalendar.ui.files

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.wasimaster.wmcalendar.BuildConfig
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.Wiring
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmcalendar.sync.Backups
import com.wasimaster.wmcalendar.ui.LocalHost
import com.wasimaster.wmcalendar.ui.health.Check
import com.wasimaster.wmcalendar.ui.health.Verdict
import com.wasimaster.wmsuite.settings.ActionRow
import com.wasimaster.wmsuite.settings.NavRow
import com.wasimaster.wmsuite.settings.SettingsGroup
import com.wasimaster.wmsuite.settings.WmRow
import kotlinx.coroutines.launch
import com.wasimaster.wmsuite.time.toEpochMilli
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** The backup folder: chosen once through the system picker, kept with a lasting grant. */
@Composable
fun BackupFolderRow() {
    val host = LocalHost.current
    val context = LocalContext.current
    val p = host.prefs
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        // Let go of the folder this one replaces, so grants do not pile up.
        p[S.backupFolder].takeIf { it.isNotEmpty() && it != uri.toString() }?.let { old ->
            runCatching { context.contentResolver.releasePersistableUriPermission(Uri.parse(old), Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        }
        p[S.backupFolder] = uri.toString()
    }
    val current = p[S.backupFolder]
    val label = current.takeIf { it.isNotEmpty() }?.let { runCatching { DocumentsContract.getTreeDocumentId(Uri.parse(it)).substringAfter(':').ifEmpty { "/" } }.getOrNull() }
    WmRow(
        title = stringResource(R.string.s_backup_folder),
        subtitle = label ?: stringResource(R.string.backup_folder_none),
        highlightKey = R.string.s_backup_folder,
        onClick = { pick.launch(current.takeIf { it.isNotEmpty() }?.let(Uri::parse)) },
    )
}

/** Back up now, the last run, and restore. */
@Composable
fun BackupRows(open: (String) -> Unit) {
    val host = LocalHost.current
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    var running by remember { mutableStateOf(false) }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        // The root sees it and opens the import screen.
        Wiring.pendingImport.value = uri
    }
    val fmt = remember { DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT) }
    val folder = host.prefs[S.backupFolder]
    SettingsGroup(stringResource(R.string.g_backup_now)) {
        item {
            ActionRow(
                R.string.backup_now, subtitle = stringResource(if (folder.isEmpty()) R.string.backup_now_needs_folder else R.string.backup_now_sum),
                action = stringResource(R.string.backup_now_go), enabled = folder.isNotEmpty() && !running,
            ) {
                if (running) return@ActionRow
                running = true
                // The app's scope: leaving the page mid-backup must not cut the file short.
                host.scope.launch {
                    val r = Backups.toFolder(context, Uri.parse(folder))
                    running = false
                    tick++
                    host.say(r.fold({ context.getString(R.string.backup_done, it) }, { context.getString(R.string.backup_failed, it.message ?: "") }))
                }
            }
        }
        item {
            val (at, ok, message) = remember(tick) { Backups.lastRun(context) }
            if (at == null) WmRow(title = stringResource(R.string.backup_last), subtitle = stringResource(R.string.backup_never))
            else Check(
                stringResource(R.string.backup_last),
                java.time.Instant.ofEpochMilli(at.toEpochMilli()).atZone(ZoneId.systemDefault()).format(fmt) + "\n" + (if (ok) message.orEmpty() else stringResource(R.string.backup_failed, message.orEmpty())),
                if (ok) Verdict.OK else Verdict.BAD, null,
            )
        }
        item {
            ActionRow(R.string.restore_title, subtitle = stringResource(R.string.restore_sum), action = stringResource(R.string.restore_pick)) {
                restore.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
            }
        }
    }
}

/** Sync Health, and subscribing, from the Sync page. */
@Composable
fun SyncRows(open: (String) -> Unit) {
    val host = LocalHost.current
    // Collected, so the count follows subscriptions added or removed while the page is open.
    val accounts by host.store.accounts.collectAsState()
    val subs = accounts.count { it.kind == SourceKind.ICS_URL }
    SettingsGroup(stringResource(R.string.sync_title)) {
        item { NavRow(title = stringResource(R.string.sync_title), subtitle = androidx.compose.ui.res.pluralStringResource(R.plurals.sync_row_sum, subs, subs), route = "sync") { open("sync") } }
        if (!BuildConfig.OFFLINE) item { NavRow(title = stringResource(R.string.subscribe_title), subtitle = stringResource(R.string.subscribe_row_sum), route = "subscribe") { open("subscribe") } }
    }
}
