package com.wasimaster.wmcalendar.shared.ui.calendars

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.engine.Account
import com.wasimaster.wmcalendar.engine.AlertOwner
import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.Route as CalendarRoute
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.ics.IcsCodec
import com.wasimaster.wmcalendar.engine.platform.IoDispatcher
import com.wasimaster.wmcalendar.shared.AppGraph
import com.wasimaster.wmcalendar.shared.HostKind
import com.wasimaster.wmcalendar.shared.LocalGraph
import com.wasimaster.wmcalendar.shared.LocalNavigator
import com.wasimaster.wmcalendar.shared.Route
import com.wasimaster.wmcalendar.shared.putSecret
import com.wasimaster.wmcalendar.shared.sync.SignIn
import com.wasimaster.wmcalendar.shared.ui.common.ColorPickerDialog
import com.wasimaster.wmcalendar.shared.ui.settings.SettingsGroup
import com.wasimaster.wmcalendar.shared.ui.settings.WmRow
import com.wasimaster.wmcalendar.shared.ui.settings.WmScreen
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Add
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Event
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.FileDownload
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Link
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Clock
import kotlin.time.Instant

/** The swatches a new calendar's colour is taken from in turn: the phone's calendar colours. */
private val NEW_COLORS: List<Long> = listOf(
    0xFFD50000, 0xFFE67C73, 0xFFF4511E, 0xFFF6BF26, 0xFF33B679, 0xFF0B8043, 0xFF039BE5, 0xFF3F51B5,
    0xFF7986CB, 0xFF8E24AA, 0xFF616161, 0xFF795548, 0xFFAD1457, 0xFFEF6C00, 0xFFC0CA33, 0xFF009688,
    0xFF1E5BC6, 0xFF4285F4, 0xFFB39DDB, 0xFFD81B60, 0xFFA79B8E, 0xFF0B6E79, 0xFF5B6B2F, 0xFF263238,
)

/** The sources a calendar is synced from, which are unsubscribed from rather than deleted. */
private val SYNCED = setOf(SourceKind.ICS_URL, SourceKind.CALDAV, SourceKind.GOOGLE, SourceKind.GOOGLE_TASKS, SourceKind.MSGRAPH)

/** Where a calendar kept here lives, in words: this computer, or this browser. */
private fun localLabel(kind: HostKind): String = if (kind == HostKind.WEB) "In this browser" else "On this computer"

/**
 * Calendars: add one (kept here, by address, from an account or from a file), rename,
 * recolour, export, delete or unsubscribe. Anything that can be added can be changed and
 * removed here. The phone's own sources (its calendars, contacts and task apps) are not here.
 */
@Composable
fun CalendarsScreen(onBack: () -> Unit) {
    val graph = LocalGraph.current
    val nav = LocalNavigator.current
    val host = graph.host
    val store = graph.store
    val scope = rememberCoroutineScope()
    val calendars by store.collections.collectAsState()
    val accounts by store.accounts.collectAsState()
    var editing by remember { mutableStateOf<Collection?>(null) }
    var menu by remember { mutableStateOf(false) }
    var swapping by remember { mutableStateOf<Collection?>(null) }
    var pickingCountry by remember { mutableStateOf(false) }
    val local = localLabel(host.kind)

    fun fail(e: Throwable) {
        if (e is CancellationException) throw e
        graph.say(e.message ?: e::class.simpleName ?: "Failed")
    }

    fun addLocal() {
        val color = NEW_COLORS[(calendars.size * 5) % NEW_COLORS.size].toInt()
        val account = accounts.firstOrNull { it.kind == SourceKind.LOCAL }?.id
        if (account != null) editing = Collection(accountId = account, source = SourceKind.LOCAL, name = "", color = color)
        // Made in the background the first time: it is a write.
        else scope.launch {
            runCatching { withContext(IoDispatcher) { store.localAccount(local) } }
                .onSuccess { editing = Collection(accountId = it, source = SourceKind.LOCAL, name = "", color = color) }
                .onFailure { fail(it) }
        }
    }

    fun export(c: Collection) {
        // The app's scope: leaving this screen mid-write must not cut the file short.
        graph.scope.launch {
            val r = runCatching {
                val series = store.exportSeries(listOf(c.id))
                val bytes = IcsCodec.encode(series, c.title, c.shownColor).encodeToByteArray()
                val name = c.title.filter { it.isLetterOrDigit() || it == ' ' || it == '_' || it == '-' }.trim().ifEmpty { "calendar" } + ".ics"
                if (host.saveFile(name, "text/calendar", bytes)) series.size else null
            }
            r.onSuccess { n -> if (n != null) graph.say(if (n == 1) "Exported 1 event from “${c.title}”" else "Exported $n events from “${c.title}”") }
                .onFailure { if (it is CancellationException) throw it else graph.say(it.message ?: "") }
        }
    }

    if (pickingCountry) HolidayCountries(onDone = { url ->
        pickingCountry = false
        // The subscribe screen checks the address and shows the holidays before adding them.
        if (url != null) nav.go(Route.Subscribe(url))
    })

    WmScreen(
        title = "Calendars",
        onBack = onBack,
        actions = {
            IconButton(onClick = { nav.go(Route.Import) }) { Icon(Icons.Outlined.FileDownload, contentDescription = "Import a file") }
        },
        floating = {
            Box {
                FloatingActionButton(onClick = { menu = true }) { Icon(Icons.Outlined.Add, contentDescription = "Add calendar") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(if (host.kind == HostKind.WEB) "Calendar in this browser" else "Calendar on this computer") },
                        leadingIcon = { Icon(Icons.Outlined.Event, contentDescription = null) },
                        onClick = { menu = false; addLocal() },
                    )
                    DropdownMenuItem(
                        text = { Text("Public holidays") },
                        leadingIcon = { Icon(Icons.Outlined.Event, contentDescription = null) },
                        onClick = { menu = false; pickingCountry = true },
                    )
                    DropdownMenuItem(
                        text = { Text("Google account") },
                        leadingIcon = { Icon(Icons.Outlined.Link, contentDescription = null) },
                        onClick = { menu = false; nav.go(Route.Google) },
                    )
                    DropdownMenuItem(
                        text = { Text("Microsoft account") },
                        leadingIcon = { Icon(Icons.Outlined.Link, contentDescription = null) },
                        onClick = { menu = false; nav.go(Route.Microsoft) },
                    )
                    DropdownMenuItem(
                        text = { Text("CalDAV account") },
                        leadingIcon = { Icon(Icons.Outlined.Link, contentDescription = null) },
                        onClick = { menu = false; nav.go(Route.CalDav) },
                    )
                    DropdownMenuItem(
                        text = { Text("Subscribe by address") },
                        leadingIcon = { Icon(Icons.Outlined.Link, contentDescription = null) },
                        onClick = { menu = false; nav.go(Route.Subscribe()) },
                    )
                    DropdownMenuItem(
                        text = { Text("Import a file") },
                        leadingIcon = { Icon(Icons.Outlined.FileDownload, contentDescription = null) },
                        onClick = { menu = false; nav.go(Route.Import) },
                    )
                }
            }
        },
    ) {
        val active = calendars.filter { it.route == CalendarRoute.ACTIVE }
        for ((accountId, list) in active.groupBy { it.accountId }) {
            val account = accounts.firstOrNull { it.id == accountId }
            SettingsGroup(account?.let { accountTitle(it, local) } ?: "") {
                for (c in list) item(key = c.id) {
                    val sub = c.source in SYNCED
                    val subtitle = when {
                        sub && account?.lastError != null -> "Last sync failed"
                        sub && account?.lastSuccess != null -> "Updated " + ago(account.lastSuccess!!)
                        c.source == SourceKind.LOCAL -> local
                        c.readOnly -> "This calendar is read-only."
                        else -> null
                    }
                    WmRow(
                        title = c.title,
                        subtitle = subtitle,
                        leading = { Box(Modifier.size(20.dp).clip(CircleShape).background(Color(c.shownColor))) },
                        onClick = { editing = c },
                    )
                }
            }
        }
        val shadows = calendars.filter { it.route == CalendarRoute.SHADOW }
        if (shadows.isNotEmpty()) SettingsGroup("Hidden copies") {
            for (c in shadows) item(key = "s${c.id}") {
                val twin = active.firstOrNull { it.key == c.key }
                val via = accounts.firstOrNull { it.id == c.accountId }?.let { accountTitle(it, local) } ?: ""
                WmRow(
                    title = c.title,
                    subtitle = "Same calendar as “${twin?.title ?: ""}”, reached through $via. Shown once.",
                    leading = { Box(Modifier.size(20.dp).clip(CircleShape).background(Color(c.shownColor).copy(alpha = 0.5f))) },
                    onClick = { swapping = c },
                )
            }
        }
    }

    swapping?.let { c ->
        val twin = calendars.firstOrNull { it.key == c.key && it.route == CalendarRoute.ACTIVE }
        AlertDialog(
            onDismissRequest = { swapping = null },
            title = { Text(c.title) },
            text = { Text("This calendar is reached two ways. Only one copy is shown and rings, so nothing appears twice. Use this copy instead of the one shown now?") },
            confirmButton = {
                TextButton(enabled = twin != null, onClick = {
                    swapping = null
                    if (twin != null) scope.launch {
                        runCatching { store.swapRoute(twin.id, c.id) }
                            .onSuccess { graph.say("Switched copies") }
                            .onFailure { fail(it) }
                    }
                }) { Text("Use this copy") }
            },
            dismissButton = { TextButton(onClick = { swapping = null }) { Text("Cancel") } },
        )
    }

    editing?.let { c ->
        CalendarDialog(
            c,
            canDelete = c.id != 0L && c.source != SourceKind.DEVICE && c.source != SourceKind.CONTACTS &&
                (c.source != SourceKind.LOCAL || calendars.count { it.source == SourceKind.LOCAL } > 1),
            onDone = { next ->
                editing = null
                // Caught: a refused write (a full disk) is said rather than ending the app.
                if (next != null) scope.launch { runCatching { store.saveCollection(next) }.onFailure { fail(it) } }
            },
            onDelete = {
                editing = null
                if (c.source in SYNCED) graph.scope.launch { removeAccount(graph, c.accountId, c.title) }
                else graph.scope.launch {
                    runCatching { store.deleteCollection(c.id) }
                        .onSuccess { graph.say(it.label, it) }
                        .onFailure { if (it !is CancellationException) graph.say(it.message ?: "") }
                }
            },
            onExport = { editing = null; export(c) },
            onSync = { editing = null; nav.go(Route.SyncHealth) },
        )
    }
}

/**
 * Removes [accountId] with its calendars and forgets its password or token, then says so.
 * In the app's scope: the account's rows go in one write, which a running sync can hold up.
 */
private suspend fun removeAccount(graph: AppGraph, accountId: Long, title: String) {
    val r = runCatching {
        graph.store.accountStore.remove(accountId)
        graph.putSecret(SignIn.davName(accountId), null)
        graph.putSecret(SignIn.tokenName(accountId), null)
        graph.putSecret(SignIn.clientName(accountId), null)
    }
    r.exceptionOrNull()?.let { if (it is CancellationException) throw it }
    graph.say(r.fold({ "Unsubscribed from “$title”" }, { it.message ?: it::class.simpleName ?: "Failed" }))
}

/** "you@gmail.com", or where a local calendar lives. */
internal fun accountTitle(a: Account, local: String): String = when (a.kind) {
    SourceKind.LOCAL -> local
    else -> a.label
}

/** "5 min ago", "3 hours ago", "2 days ago". */
private fun ago(t: Instant): String {
    val d = Clock.System.now() - t
    val m = d.inWholeMinutes
    val h = d.inWholeHours
    val days = d.inWholeDays
    return when {
        m < 1 -> "just now"
        m < 60 -> "$m min ago"
        h < 48 -> if (h == 1L) "1 hour ago" else "$h hours ago"
        else -> if (days == 1L) "1 day ago" else "$days days ago"
    }
}

@Composable
private fun CalendarDialog(c: Collection, canDelete: Boolean, onDone: (Collection?) -> Unit, onDelete: () -> Unit, onExport: () -> Unit, onSync: () -> Unit) {
    var name by remember { mutableStateOf(c.title) }
    var color by remember { mutableStateOf(c.shownColor) }
    var remind by remember { mutableStateOf(c.alertOwner == AlertOwner.WM) }
    var confirm by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    // A second click on Save before the dialog closes would add a new calendar twice.
    var done by remember { mutableStateOf(false) }
    val sub = c.source in SYNCED
    fun save() {
        if (done || name.isBlank()) return
        done = true
        val owner = if (remind) AlertOwner.WM else AlertOwner.NONE
        onDone(
            if (c.id == 0L) c.copy(name = name.trim(), color = color)
            else c.copy(nameOverride = name.trim().takeIf { it != c.name }, colorOverride = color.takeIf { it != c.color }, alertOwner = owner),
        )
    }
    AlertDialog(
        onDismissRequest = { onDone(null) },
        title = { Text(if (c.id == 0L) "Add calendar" else "Calendar") },
        text = {
            Column(Modifier.widthIn(min = 320.dp).verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Name") },
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { save() }),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                )
                Row(
                    Modifier.fillMaxWidth().padding(top = 12.dp).clip(MaterialTheme.shapes.small).clickable { picking = true }.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(28.dp).clip(CircleShape).background(Color(color)).border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape))
                    Text("Colour", Modifier.padding(start = 12.dp))
                }
                if (c.id != 0L) {
                    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Switch(remind, { remind = it })
                        Text("Remind me of its events", Modifier.padding(start = 12.dp))
                    }
                    TextButton(onClick = onExport, modifier = Modifier.padding(top = 8.dp)) { Text("Export as .ics") }
                    if (sub) TextButton(onClick = onSync) { Text("Sync Health") }
                }
                if (canDelete) TextButton(onClick = { confirm = true }) {
                    Text(if (sub) "Unsubscribe" else "Delete calendar", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = { TextButton(enabled = name.isNotBlank() && !done, onClick = { save() }) { Text("Save") } },
        dismissButton = { TextButton(onClick = { onDone(null) }) { Text("Cancel") } },
    )
    if (picking) ColorPickerDialog(initial = color, onPick = { picked -> picking = false; if (picked != null) color = picked }, onDismiss = { picking = false })
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        text = {
            Text(
                if (sub) "Unsubscribe from “${c.title}”? Its events are removed here; subscribing again brings them back."
                else "Delete “${c.title}” and its events? You can undo this.",
            )
        },
        confirmButton = {
            TextButton(onClick = { if (!done) { done = true; confirm = false; onDelete() } }) {
                Text(if (sub) "Unsubscribe" else "Delete", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
    )
}
