package com.wasimaster.wmcalendar.shared.ui.files

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.shared.LocalGraph
import com.wasimaster.wmcalendar.shared.LocalNavigator
import com.wasimaster.wmcalendar.shared.OpenRequest
import com.wasimaster.wmcalendar.shared.Pending
import com.wasimaster.wmcalendar.shared.Route
import com.wasimaster.wmcalendar.shared.sync.Backups
import com.wasimaster.wmcalendar.shared.ui.settings.ActionRow
import com.wasimaster.wmcalendar.shared.ui.settings.NavRow
import com.wasimaster.wmcalendar.shared.ui.settings.SettingsGroup
import com.wasimaster.wmcalendar.shared.ui.settings.WmRow
import kotlinx.coroutines.launch

/**
 * Back up now, the last run, and restore, for the Backup page. A backup here is a file the
 * person saves (a download in a browser); the phone's automatic backups to a folder have no
 * counterpart, since the host offers no folder to write to unasked.
 */
@Composable
fun BackupRows() {
    val graph = LocalGraph.current
    val host = graph.host
    val nav = LocalNavigator.current
    var tick by remember { mutableIntStateOf(0) }
    var running by remember { mutableStateOf(false) }
    SettingsGroup("Now") {
        item {
            ActionRow(
                title = "Back up now", subtitle = "Saves a backup file and checks it reads back",
                action = "Back up", enabled = !running,
            ) {
                if (running) return@ActionRow
                running = true
                // The app's scope: leaving the page mid-backup must not cut the file short.
                graph.scope.launch {
                    val r = runCatching {
                        val bytes = Backups.export(graph)
                        // Read back before it is offered, as the phone checks each copy it writes.
                        check(Backups.read(bytes) != null) { "The backup did not read back" }
                        val name = Backups.fileName()
                        if (host.saveFile(name, "application/zip", bytes)) name else null
                    }
                    r.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it }
                    running = false
                    val saved = r.getOrNull()
                    if (r.isFailure || saved != null) {
                        Backups.noteRun(graph, r.isSuccess, r.fold({ it }, { it.message ?: "" }))
                        tick++
                    }
                    when {
                        r.isFailure -> graph.say("Backup failed: " + (r.exceptionOrNull()?.message ?: ""))
                        saved != null -> graph.say("Backed up as $saved")
                    }
                }
            }
        }
        item {
            val (at, ok, message) = remember(tick) { Backups.lastRun(graph) }
            if (at == null) WmRow(title = "Last backup", subtitle = "None yet")
            else FileCheck(
                "Last backup",
                Files.at(at, graph.zone.value) + "\n" + (if (ok) message.orEmpty() else "Backup failed: " + message.orEmpty()),
                if (ok) FileVerdict.OK else FileVerdict.BAD,
            )
        }
        item {
            ActionRow(title = "Restore from a backup", subtitle = "Brings back calendars and, if you choose, settings. Events already here stay.", action = "Choose file") {
                graph.scope.launch {
                    val picked = host.openFiles(OpenRequest("Restore from a backup", listOf("zip"), mimeTypes = listOf("application/zip"))).firstOrNull() ?: return@launch
                    // The import screen sees it and offers the restore.
                    Pending.file.value = picked
                    nav.go(Route.Import)
                }
            }
        }
    }
}

/** Sync Health, and subscribing, from the Sync page. */
@Composable
fun SyncRows() {
    val graph = LocalGraph.current
    val nav = LocalNavigator.current
    // Collected, so the count follows subscriptions added or removed while the page is open.
    val accounts by graph.store.accounts.collectAsState()
    val subs = accounts.count { it.kind == SourceKind.ICS_URL }
    SettingsGroup("Sync Health") {
        item {
            NavRow(
                title = "Sync Health",
                subtitle = if (subs == 1) "1 subscription: when it last came in, and what went wrong" else "$subs subscriptions: when each last came in, and what went wrong",
            ) { nav.go(Route.SyncHealth) }
        }
        item { NavRow(title = "Subscribe by address", subtitle = "Holidays, fixtures, a school or team calendar: any webcal or .ics link") { nav.go(Route.Subscribe()) } }
        item { NavRow(title = "CalDAV account", subtitle = "Nextcloud, iCloud, Fastmail and other CalDAV servers") { nav.go(Route.CalDav) } }
        item { NavRow(title = "Google account", subtitle = "Google Calendar and Google Tasks") { nav.go(Route.Google) } }
        item { NavRow(title = "Microsoft account", subtitle = "Outlook.com and Microsoft 365 calendars") { nav.go(Route.Microsoft) } }
    }
}
