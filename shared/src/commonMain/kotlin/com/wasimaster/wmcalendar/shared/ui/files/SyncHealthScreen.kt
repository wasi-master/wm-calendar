package com.wasimaster.wmcalendar.shared.ui.files

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.data.SyncRun
import com.wasimaster.wmcalendar.engine.Account
import com.wasimaster.wmcalendar.engine.AlertOwner
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.platform.IoDispatcher
import com.wasimaster.wmcalendar.shared.LocalGraph
import com.wasimaster.wmcalendar.shared.LocalNavigator
import com.wasimaster.wmcalendar.shared.Route
import com.wasimaster.wmcalendar.shared.S
import com.wasimaster.wmcalendar.shared.ui.settings.ActionRow
import com.wasimaster.wmcalendar.shared.ui.settings.SettingsGroup
import com.wasimaster.wmcalendar.shared.ui.settings.StepperSetting
import com.wasimaster.wmcalendar.shared.ui.settings.ToggleSetting
import com.wasimaster.wmcalendar.shared.ui.settings.WmRow
import com.wasimaster.wmcalendar.shared.ui.settings.WmScreen
import com.wasimaster.wmcalendar.sync.IcsSubscriptions
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Sync
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Sync Health: for every calendar that comes from elsewhere, when it last came in, what went
 * wrong if anything, when it is next due, and the record of every run. Everything here can
 * be acted on: sync now, change how often, take a held copy, unsubscribe.
 */
@Composable
fun SyncHealthScreen(onBack: () -> Unit) {
    val graph = LocalGraph.current
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val engine = graph.sync
    val accounts by graph.store.accounts.collectAsState()
    val calendars by graph.store.collections.collectAsState()
    val subs = accounts.filter { it.kind in setOf(SourceKind.ICS_URL, SourceKind.CALDAV, SourceKind.GOOGLE, SourceKind.MSGRAPH) }
    var busy by remember { mutableStateOf(setOf<Long>()) }
    var tick by remember { mutableIntStateOf(0) }
    var removing by remember { mutableStateOf<Account?>(null) }
    val zone = graph.zone.value

    fun run(id: Long, accept: Boolean = false) {
        // A second press before the row greys out would sync the account twice at once.
        if (id in busy) return
        busy = busy + id
        scope.launch {
            val r = engine.sync(id, force = true, acceptShrink = accept)
            busy = busy - id
            tick++
            graph.say(if (r.ok) "Synced" else (r.message ?: "Sync failed"))
        }
    }

    WmScreen(
        title = "Sync Health", onBack = onBack,
        actions = {
            if (subs.isNotEmpty()) IconButton(onClick = { subs.forEach { run(it.id) } }, enabled = busy.isEmpty()) { Icon(Icons.Outlined.Sync, contentDescription = "Sync all now") }
        },
    ) {
        ProxyNotice()
        if (subs.isEmpty()) {
            Text(
                "No calendars come from elsewhere yet. Subscribe to one by its address, or connect an account.",
                Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.End) {
                Button(onClick = { nav.go(Route.Subscribe()) }) { Text("Subscribe by address") }
            }
            return@WmScreen
        }
        fun at(i: Instant) = Files.at(i, zone)
        // Keyed by account, so a removed account does not hand its rows' state to the next one.
        for (a in subs) key(a.id) {
            val coll = calendars.firstOrNull { it.accountId == a.id }
            val extra by produceState(emptyMap<String, String>(), a, tick) { value = withContext(IoDispatcher) { graph.store.accountStore.extra(a.id) } }
            val due by produceState<Instant?>(null, a, tick) { value = withContext(IoDispatcher) { engine.nextDue(a) } }
            val log by produceState(emptyList<SyncRun>(), a, tick) { value = withContext(IoDispatcher) { graph.store.accountStore.log(a.id, 8) } }
            val held = extra[IcsSubscriptions.HELD]
            SettingsGroup(coll?.title ?: a.label) {
                item {
                    val lastError = a.lastError
                    val lastSuccess = a.lastSuccess
                    val (verdict, text) = when {
                        a.id in busy -> FileVerdict.OK to "Syncing…"
                        held != null -> FileVerdict.WARN to (lastError ?: "")
                        lastError != null -> FileVerdict.BAD to lastError
                        lastSuccess != null -> FileVerdict.OK to "Up to date as of ${at(lastSuccess)}"
                        else -> FileVerdict.WARN to "Not synced yet"
                    }
                    FileCheck("State", text, verdict)
                }
                item {
                    val count = extra[IcsSubscriptions.COUNT]?.toIntOrNull()
                    WmRow(
                        title = "Next check",
                        subtitle = due?.let { if (it <= Clock.System.now()) "Due now" else at(it) }.orEmpty() +
                            (count?.let { " · " + if (it == 1) "1 event" else "$it events" } ?: ""),
                    )
                }
                if (a.baseUrl.isNotEmpty()) item {
                    WmRow(title = "Address", subtitle = a.baseUrl, onClick = {
                        graph.host.copyText(a.baseUrl)
                        graph.say("Copied")
                    })
                }
                item {
                    StepperSetting(
                        title = "How often to check for changes",
                        value = extra[IcsSubscriptions.REFRESH]?.toIntOrNull() ?: IcsSubscriptions.DEFAULT_REFRESH,
                        range = listOf(30, 60, 180, 360, 720, 1440, 10080), display = S::refreshLabel,
                    ) { v -> scope.launch { withContext(IoDispatcher) { graph.store.accountStore.setExtra(a.id, mapOf(IcsSubscriptions.REFRESH to v.toString())) }; tick++ } }
                }
                if (coll != null) item {
                    ToggleSetting(title = "Remind me of these events", subtitle = "Off: they show, but never ring. Uses the file’s own reminders.", checked = coll.alertOwner == AlertOwner.WM) {
                        scope.launch {
                            runCatching { graph.store.saveCollection(coll.copy(alertOwner = if (it) AlertOwner.WM else AlertOwner.NONE)) }
                                .onFailure { e -> if (e is kotlinx.coroutines.CancellationException) throw e else graph.say(e.message ?: "Could not change it") }
                        }
                    }
                }
                if (held != null) item {
                    ActionRow(
                        title = "Use the smaller file",
                        subtitle = "The file now has ${held.toIntOrNull() ?: 0} events, far fewer than before. If that is right, use it; if not, keep waiting.",
                        action = "Use it",
                    ) { run(a.id, accept = true) }
                }
                item { ActionRow(title = "Sync now", subtitle = null, action = "Sync", enabled = a.id !in busy) { run(a.id) } }
                item {
                    WmRow(title = "Unsubscribe", subtitle = "Removes the calendar and its events from WM Calendar", onClick = { removing = a })
                }
            }
            if (log.isNotEmpty()) SettingsGroup("Recent syncs of ${coll?.title ?: a.label}") {
                for ((n, r) in log.withIndex()) item(key = "${a.id}-$n") {
                    val what = when {
                        !r.ok -> r.message ?: "Sync failed"
                        r.message == "unchanged" -> "No change"
                        else -> "${r.added} added, ${r.updated} changed, ${r.removed} removed"
                    }
                    FileCheck(at(r.at), what + " · " + Files.seconds(r.durationMs), if (r.ok) FileVerdict.OK else FileVerdict.BAD)
                }
            }
        }
    }
    removing?.let { a ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Unsubscribe") },
            text = { Text("Unsubscribe from “${a.label}”? Its events leave WM Calendar; subscribing again brings them back.") },
            confirmButton = {
                TextButton(onClick = {
                    removing = null
                    graph.scope.launch { unsubscribe(graph, a.id, a.label) }
                }) { Text("Unsubscribe", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
        )
    }
}
