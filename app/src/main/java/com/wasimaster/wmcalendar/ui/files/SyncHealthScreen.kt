package com.wasimaster.wmcalendar.ui.files

import android.content.ClipData
import android.content.ClipboardManager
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.Wiring
import com.wasimaster.wmcalendar.data.SyncRun
import com.wasimaster.wmcalendar.engine.Account
import com.wasimaster.wmcalendar.engine.AlertOwner
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmcalendar.sync.IcsSubscriptions
import com.wasimaster.wmcalendar.ui.LocalHost
import com.wasimaster.wmcalendar.ui.health.Check
import com.wasimaster.wmcalendar.ui.health.Verdict
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.CloudSync
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Sync
import com.wasimaster.wmsuite.settings.ActionRow
import com.wasimaster.wmsuite.settings.SettingsGroup
import com.wasimaster.wmsuite.settings.StepperSetting
import com.wasimaster.wmsuite.settings.ToggleSetting
import com.wasimaster.wmsuite.settings.WmRow
import com.wasimaster.wmsuite.settings.WmScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.wasimaster.wmsuite.time.now
import com.wasimaster.wmsuite.time.ofMillis
import com.wasimaster.wmsuite.time.toMillis
import kotlin.time.Duration
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.time.toJavaInstant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * Sync Health: for every calendar that comes from elsewhere, when it last came in, what went
 * wrong if anything, when it is next due, and the record of every run. Everything here can
 * be acted on: sync now, change how often, take a held copy, unsubscribe.
 */
@Composable
fun SyncHealthScreen(onBack: () -> Unit, onSubscribe: () -> Unit) {
    val host = LocalHost.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val engine = remember { Wiring.sync(context) }
    val accounts by host.store.accounts.collectAsState()
    val calendars by host.store.collections.collectAsState()
    val subs = accounts.filter { it.kind in setOf(SourceKind.ICS_URL, SourceKind.CALDAV, SourceKind.GOOGLE, SourceKind.MSGRAPH) }
    var busy by remember { mutableStateOf(setOf<Long>()) }
    var tick by remember { mutableIntStateOf(0) }
    var removing by remember { mutableStateOf<Account?>(null) }

    fun run(id: Long, accept: Boolean = false) {
        // A second tap before the row greys out would sync the account twice at once.
        if (id in busy) return
        busy = busy + id
        scope.launch {
            val r = engine.sync(id, force = true, acceptShrink = accept)
            busy = busy - id
            tick++
            host.say(if (r.ok) context.getString(R.string.sync_done) else (r.message ?: context.getString(R.string.sync_failed)))
        }
    }

    WmScreen(
        title = stringResource(R.string.sync_title), onBack = onBack, route = "sync", icon = { Icon(Icons.Outlined.CloudSync, null) },
        actions = {
            if (subs.isNotEmpty()) IconButton(onClick = { subs.forEach { run(it.id) } }, enabled = busy.isEmpty()) { Icon(Icons.Outlined.Sync, stringResource(R.string.sync_all)) }
        },
    ) {
        if (subs.isEmpty()) {
            Text(stringResource(R.string.sync_none), Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.End) { Button(onClick = onSubscribe) { Text(stringResource(R.string.subscribe_title)) } }
            return@WmScreen
        }
        val fmt = remember { DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT) }
        fun at(i: Instant) = i.toJavaInstant().atZone(ZoneId.systemDefault()).format(fmt)
        for (a in subs) {
            val coll = calendars.firstOrNull { it.accountId == a.id }
            val extra by produceState(emptyMap<String, String>(), a, tick) { value = withContext(Dispatchers.IO) { host.store.accountStore.extra(a.id) } }
            // Read off the main thread: it is a query, made for every account on the page.
            val due by produceState<Instant?>(null, a, tick) { value = withContext(Dispatchers.IO) { engine.nextDue(a) } }
            val log by produceState(emptyList<SyncRun>(), a, tick) { value = withContext(Dispatchers.IO) { host.store.accountStore.log(a.id, 8) } }
            val held = extra[IcsSubscriptions.HELD]
            SettingsGroup(coll?.title ?: a.label) {
                item {
                    val (verdict, text) = when {
                        a.id in busy -> Verdict.OK to stringResource(R.string.sync_running)
                        held != null -> Verdict.WARN to (a.lastError ?: "")
                        a.lastError != null -> Verdict.BAD to a.lastError!!
                        a.lastSuccess != null -> Verdict.OK to stringResource(R.string.sync_ok, at(a.lastSuccess!!))
                        else -> Verdict.WARN to stringResource(R.string.sync_never)
                    }
                    Check(stringResource(R.string.sync_state), text, verdict, null)
                }
                item {
                    WmRow(
                        title = stringResource(R.string.sync_next),
                        subtitle = due?.let { if (it <= Clock.System.now()) stringResource(R.string.sync_due_now) else at(it) }.orEmpty() +
                            (extra[IcsSubscriptions.COUNT]?.toIntOrNull()?.let { " · " + context.resources.getQuantityString(R.plurals.import_events, it, it) } ?: ""),
                    )
                }
                item {
                    WmRow(title = stringResource(R.string.subscribe_address), subtitle = a.baseUrl, onClick = {
                        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(a.label, a.baseUrl))
                        host.say(context.getString(R.string.copied))
                    })
                }
                item {
                    StepperSetting(
                        title = stringResource(R.string.s_sub_refresh),
                        value = extra[IcsSubscriptions.REFRESH]?.toIntOrNull() ?: IcsSubscriptions.DEFAULT_REFRESH,
                        range = listOf(30, 60, 180, 360, 720, 1440, 10080), display = S::refreshLabel,
                    ) { v -> scope.launch { withContext(Dispatchers.IO) { host.store.accountStore.setExtra(a.id, mapOf(IcsSubscriptions.REFRESH to v.toString())) }; tick++ } }
                }
                if (coll != null) item {
                    ToggleSetting(title = stringResource(R.string.subscribe_remind), subtitle = stringResource(R.string.subscribe_remind_sum), checked = coll.alertOwner == AlertOwner.WM) {
                        scope.launch {
                            runCatching { host.store.saveCollection(coll.copy(alertOwner = if (it) AlertOwner.WM else AlertOwner.NONE)) }
                                .onFailure { e -> if (e is kotlinx.coroutines.CancellationException) throw e else host.say(e.message ?: e.javaClass.simpleName) }
                        }
                    }
                }
                if (held != null) item {
                    ActionRow(R.string.sync_use_new, subtitle = stringResource(R.string.sync_use_new_sum, held.toIntOrNull() ?: 0), action = stringResource(R.string.sync_use_new_go)) { run(a.id, accept = true) }
                }
                item { ActionRow(R.string.sync_now, subtitle = null, action = stringResource(R.string.sync_now_go), enabled = a.id !in busy) { run(a.id) } }
                item {
                    WmRow(title = stringResource(R.string.unsubscribe), subtitle = stringResource(R.string.unsubscribe_sum), onClick = { removing = a })
                }
            }
            if (log.isNotEmpty()) SettingsGroup(stringResource(R.string.sync_log, coll?.title ?: a.label)) {
                for ((n, r) in log.withIndex()) item(key = "${a.id}-$n") {
                    val what = when {
                        !r.ok -> r.message ?: stringResource(R.string.sync_failed)
                        r.message == "unchanged" -> stringResource(R.string.sync_unchanged)
                        else -> stringResource(R.string.sync_counts, r.added, r.updated, r.removed)
                    }
                    Check(at(r.at), what + " · " + Duration.ofMillis(r.durationMs).let { "%.1f s".format(it.toMillis() / 1000.0) }, if (r.ok) Verdict.OK else Verdict.BAD, null)
                }
            }
        }
    }
    removing?.let { a ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(stringResource(R.string.unsubscribe)) },
            text = { Text(stringResource(R.string.unsubscribe_confirm, a.label)) },
            confirmButton = {
                TextButton(onClick = {
                    removing = null
                    scope.launch { unsubscribe(host, a.id, a.label) }
                }) { Text(stringResource(R.string.unsubscribe), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
