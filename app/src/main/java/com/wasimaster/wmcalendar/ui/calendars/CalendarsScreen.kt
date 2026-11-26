package com.wasimaster.wmcalendar.ui.calendars

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.BuildConfig
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.Wiring
import com.wasimaster.wmcalendar.engine.AlertOwner
import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.Route
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.platform.device.Birthdays
import com.wasimaster.wmcalendar.platform.device.DeviceCalendars
import com.wasimaster.wmcalendar.platform.device.DeviceMirror
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmcalendar.sync.Phone
import com.wasimaster.wmsuite.settings.ToggleSetting
import com.wasimaster.wmcalendar.engine.ics.IcsCodec
import com.wasimaster.wmcalendar.ui.LocalHost
import com.wasimaster.wmcalendar.ui.common.CALENDAR_COLORS
import com.wasimaster.wmcalendar.ui.common.ColorPicker
import com.wasimaster.wmcalendar.ui.common.orNull
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Add
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Event
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.FileDownload
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Link
import com.wasimaster.wmsuite.settings.SettingsGroup
import com.wasimaster.wmsuite.settings.WmRow
import com.wasimaster.wmsuite.settings.WmScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.wasimaster.wmsuite.time.between
import com.wasimaster.wmsuite.time.now
import com.wasimaster.wmsuite.time.toDays
import com.wasimaster.wmsuite.time.toHours
import com.wasimaster.wmsuite.time.toMinutes
import kotlin.time.Duration
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Calendars: add one (on this phone, by address, or from a file), rename, recolour, export,
 * delete or unsubscribe. Anything that can be added can be changed and removed here.
 */
@Composable
fun CalendarsScreen(onBack: () -> Unit, open: (String) -> Unit) {
    val host = LocalHost.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val calendars by host.store.collections.collectAsState()
    val accounts by host.store.accounts.collectAsState()
    // Saved as the calendar's id (or, for a new one, its account and colour), so the dialog and
    // what was typed in it come back after a rotation or the app being killed.
    var editing by rememberSaveable(stateSaver = remember { editingSaver(host.store) }) { mutableStateOf<Collection?>(null) }
    var menu by remember { mutableStateOf(false) }
    // By id and saved: the system's file picker can outlive this activity, and the export must still know its calendar.
    var exportingId by rememberSaveable { mutableStateOf<Long?>(null) }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        // The root sees it and opens the import screen.
        Wiring.pendingImport.value = uri
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/calendar")) { uri ->
        val c = calendars.firstOrNull { it.id == exportingId } ?: return@rememberLauncherForActivityResult
        exportingId = null
        uri ?: return@rememberLauncherForActivityResult
        // The app's scope: leaving this screen mid-write would otherwise leave half a file.
        host.scope.launch {
            val r = runCatching {
                val series = host.store.exportSeries(listOf(c.id))
                withContext(Dispatchers.IO) {
                    // Encoded off the main thread: a big calendar takes a while.
                    val bytes = IcsCodec.encode(series, c.title, c.shownColor).toByteArray()
                    (context.contentResolver.openOutputStream(uri) ?: throw java.io.IOException(uri.toString())).use { it.write(bytes) }
                }
                series.size
            }
            host.say(r.fold({ context.resources.getQuantityString(R.plurals.exported, it, it, c.title) }, { it.message ?: "" }))
        }
    }
    val p = host.prefs
    // Off the main thread and caught: the provider queries are slow, and a permission taken back
    // or a phone calendar app that fails throws, which would end the app from here.
    fun runPhone() = host.scope.launch(Dispatchers.IO) { runCatching { Phone.run(context) } }
    fun applyOwner(wm: Boolean) = host.scope.launch(Dispatchers.IO) { runCatching { Phone.applyAlertOwner(context, wm) } }
    var permTick by remember { mutableStateOf(0) }
    val askCalendar = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permTick++
        runPhone()
    }
    val askContacts = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) p[S.birthdays] = true
        runPhone()
    }
    var connecting by remember { mutableStateOf<com.wasimaster.wmcalendar.platform.device.TaskApp?>(null) }
    fun setTaskApp(app: com.wasimaster.wmcalendar.platform.device.TaskApp, on: Boolean) {
        val now = p[S.taskApps].split(",").filter { it.isNotBlank() }.toSet()
        p[S.taskApps] = (if (on) now + app.authority else now - app.authority).joinToString(",")
        runPhone()
    }
    val askTasks = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        val app = connecting ?: return@rememberLauncherForActivityResult
        connecting = null
        if (r.values.any { it } || app.canRead(context)) setTaskApp(app, true) else host.say(context.getString(R.string.task_app_refused, app.label))
    }
    var swapping by remember { mutableStateOf<Collection?>(null) }
    var pickingCountry by remember { mutableStateOf(false) }
    if (pickingCountry) HolidayCountries(onDone = { url ->
        pickingCountry = false
        // The subscribe screen checks the address and shows the holidays before adding them.
        if (url != null) Wiring.pendingSubscribe.value = url
    })
    WmScreen(
        title = stringResource(R.string.calendars), onBack = onBack, route = "calendars",
        actions = {
            androidx.compose.material3.IconButton(onClick = { pickFile.launch(arrayOf("text/calendar", "text/x-vcalendar", "application/ics", "application/zip", "application/octet-stream", "*/*")) }) {
                Icon(Icons.Outlined.FileDownload, stringResource(R.string.import_file))
            }
        },
        fab = {
            Box {
                FloatingActionButton(onClick = { menu = true }) { Icon(Icons.Outlined.Add, stringResource(R.string.add_calendar)) }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.add_local)) }, leadingIcon = { Icon(Icons.Outlined.Event, null) }, onClick = {
                        menu = false
                        val color = CALENDAR_COLORS[(calendars.size * 5) % CALENDAR_COLORS.size].first.toInt()
                        val account = accounts.firstOrNull { it.kind == SourceKind.LOCAL }?.id
                        if (account != null) editing = Collection(accountId = account, source = SourceKind.LOCAL, name = "", color = color)
                        // Made off the main thread the first time: it is a write.
                        else scope.launch {
                            runCatching { withContext(Dispatchers.IO) { host.store.localAccount(context.getString(R.string.starter_account)) } }
                                .onSuccess { editing = Collection(accountId = it, source = SourceKind.LOCAL, name = "", color = color) }
                                .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it else host.say(it.message ?: it.javaClass.simpleName) }
                        }
                    })
                    if (!BuildConfig.OFFLINE) DropdownMenuItem(text = { Text(stringResource(R.string.holidays_add)) }, leadingIcon = { Icon(Icons.Outlined.Event, null) }, onClick = {
                        menu = false
                        pickingCountry = true
                    })
                    if (!BuildConfig.OFFLINE) DropdownMenuItem(text = { Text(stringResource(R.string.google_title)) }, leadingIcon = { Icon(Icons.Outlined.Link, null) }, onClick = {
                        menu = false
                        open("google")
                    })
                    if (!BuildConfig.OFFLINE) DropdownMenuItem(text = { Text(stringResource(R.string.ms_title)) }, leadingIcon = { Icon(Icons.Outlined.Link, null) }, onClick = {
                        menu = false
                        open("microsoft")
                    })
                    if (!BuildConfig.OFFLINE) DropdownMenuItem(text = { Text(stringResource(R.string.caldav_title)) }, leadingIcon = { Icon(Icons.Outlined.Link, null) }, onClick = {
                        menu = false
                        open("caldav")
                    })
                    if (!BuildConfig.OFFLINE) DropdownMenuItem(text = { Text(stringResource(R.string.subscribe_title)) }, leadingIcon = { Icon(Icons.Outlined.Link, null) }, onClick = {
                        menu = false
                        open("subscribe")
                    })
                    DropdownMenuItem(text = { Text(stringResource(R.string.import_file)) }, leadingIcon = { Icon(Icons.Outlined.FileDownload, null) }, onClick = {
                        menu = false
                        pickFile.launch(arrayOf("text/calendar", "text/x-vcalendar", "application/ics", "application/zip", "application/octet-stream", "*/*"))
                    })
                }
            }
        },
    ) {
        val canRead = remember(permTick) { DeviceCalendars.canRead(context) }
        val devices = calendars.filter { it.source == SourceKind.DEVICE }
        SettingsGroup(stringResource(R.string.g_phone)) {
            if (p[S.deviceCalendars] && !canRead) item {
                WmRow(
                    title = stringResource(R.string.phone_show), subtitle = stringResource(R.string.phone_show_sum),
                    onClick = { askCalendar.launch(arrayOf(android.Manifest.permission.READ_CALENDAR, android.Manifest.permission.WRITE_CALENDAR)) },
                )
            }
            item {
                ToggleSetting(title = stringResource(R.string.s_birthdays), subtitle = stringResource(R.string.s_birthdays_sum), checked = p[S.birthdays] && Birthdays.canRead(context)) { on ->
                    if (on && !Birthdays.canRead(context)) askContacts.launch(android.Manifest.permission.READ_CONTACTS)
                    else {
                        p[S.birthdays] = on
                        runPhone()
                    }
                }
            }
        }
        val taskApps = remember { com.wasimaster.wmcalendar.platform.device.TaskApp.entries.filter { it.installed(context) } }
        if (taskApps.isNotEmpty()) SettingsGroup(stringResource(R.string.task_apps)) {
            for (app in taskApps) item(key = "app-" + app.authority) {
                val on = app.authority in p[S.taskApps].split(",") && app.canRead(context)
                ToggleSetting(title = app.label, subtitle = stringResource(R.string.task_app_sum, app.label), checked = on) { want ->
                    if (want && !app.canRead(context)) { connecting = app; askTasks.launch(app.permissions) }
                    else setTaskApp(app, want)
                }
            }
        }
        if (devices.isNotEmpty() && p[S.deviceAlerts] == "ask") {
            val others = remember { DeviceMirror.otherReminderApps(context).map { appLabel(context, it) } }
            SettingsGroup(stringResource(R.string.owner_title)) {
                item {
                    WmRow(
                        title = stringResource(R.string.owner_wm),
                        subtitle = if (others.isEmpty()) stringResource(R.string.owner_wm_sum_alone) else stringResource(R.string.owner_wm_sum, others.joinToString(", ")),
                        onClick = { p[S.deviceAlerts] = "wm"; applyOwner(wm = true) },
                    )
                }
                if (others.isNotEmpty()) item {
                    WmRow(
                        title = stringResource(R.string.owner_system, others.joinToString(", ")), subtitle = stringResource(R.string.owner_system_sum),
                        onClick = { p[S.deviceAlerts] = "system"; applyOwner(wm = false) },
                    )
                }
            }
        }
        val active = calendars.filter { it.route == Route.ACTIVE }
        for ((accountId, list) in active.groupBy { it.accountId }) {
            val account = accounts.firstOrNull { it.id == accountId }
            SettingsGroup(account?.let { accountTitle(it) } ?: "") {
                for (c in list) item(key = c.id) {
                    val sub = c.source in setOf(SourceKind.ICS_URL, SourceKind.CALDAV, SourceKind.GOOGLE, SourceKind.GOOGLE_TASKS, SourceKind.MSGRAPH)
                    val subtitle = when {
                        sub && account?.lastError != null -> stringResource(R.string.sync_problem)
                        sub && account?.lastSuccess != null -> stringResource(R.string.sync_ago, ago(account.lastSuccess!!))
                        c.source == SourceKind.LOCAL -> stringResource(R.string.on_this_phone)
                        c.source == SourceKind.DEVICE && c.readOnly -> stringResource(R.string.read_only)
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
        val shadows = calendars.filter { it.route == Route.SHADOW }
        if (shadows.isNotEmpty()) SettingsGroup(stringResource(R.string.shadows_title)) {
            for (c in shadows) item(key = "s${c.id}") {
                val twin = active.firstOrNull { it.key == c.key }
                WmRow(
                    title = c.title,
                    subtitle = stringResource(R.string.shadow_sum, twin?.title ?: "", accounts.firstOrNull { it.id == c.accountId }?.let { accountTitle(it) } ?: ""),
                    leading = { Box(Modifier.size(20.dp).clip(CircleShape).background(Color(c.shownColor).copy(alpha = 0.5f))) },
                    onClick = { swapping = c },
                )
            }
        }
    }
    swapping?.let { c ->
        val twin = calendars.firstOrNull { it.key == c.key && it.route == Route.ACTIVE }
        AlertDialog(
            onDismissRequest = { swapping = null },
            title = { Text(c.title) },
            text = { Text(stringResource(R.string.shadow_explain)) },
            confirmButton = {
                TextButton(enabled = twin != null, onClick = {
                    swapping = null
                    if (twin != null) scope.launch {
                        runCatching { host.store.swapRoute(twin.id, c.id) }
                            .onSuccess { host.say(context.getString(R.string.shadow_swapped)) }
                            .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it else host.say(it.message ?: it.javaClass.simpleName) }
                    }
                }) { Text(stringResource(R.string.shadow_use)) }
            },
            dismissButton = { TextButton(onClick = { swapping = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    editing?.let { c ->
        CalendarDialog(
            c, canDelete = c.id != 0L && c.source != SourceKind.DEVICE && c.source != SourceKind.CONTACTS && (c.source != SourceKind.LOCAL || calendars.count { it.source == SourceKind.LOCAL } > 1),
            onDone = { next ->
                editing = null
                // Caught: a refused write (a full disk) is said rather than ending the app.
                if (next != null) scope.launch {
                    runCatching { host.store.saveCollection(next) }
                        .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it else host.say(it.message ?: it.javaClass.simpleName) }
                }
            },
            onDelete = {
                editing = null
                if (c.source in setOf(SourceKind.ICS_URL, SourceKind.CALDAV, SourceKind.GOOGLE, SourceKind.GOOGLE_TASKS, SourceKind.MSGRAPH)) scope.launch {
                    com.wasimaster.wmcalendar.ui.files.unsubscribe(host, c.accountId, c.title)
                } else host.change { host.store.deleteCollection(c.id) }
            },
            onExport = {
                editing = null
                exportingId = c.id
                export.launch(c.title.replace(Regex("[^\\p{L}\\p{N} _-]"), "").trim().ifEmpty { "calendar" } + ".ics")
            },
            onSync = { editing = null; open("sync") },
        )
    }
}

/**
 * The calendar being edited, for saved state: an existing one by its id (found again in the
 * store, and gone if it went meanwhile), a new one by its account and colour.
 */
private fun editingSaver(store: com.wasimaster.wmcalendar.data.CalendarStore) = androidx.compose.runtime.saveable.listSaver<Collection, Long>(
    save = { if (it.id == 0L) listOf(0L, it.accountId, it.color.toLong()) else listOf(it.id) },
    restore = { l ->
        if (l[0] != 0L) store.collections.value.firstOrNull { it.id == l[0] }
        else if (l.size == 3) Collection(accountId = l[1], source = SourceKind.LOCAL, name = "", color = l[2].toInt())
        else null
    },
).orNull()

/** "you@gmail.com · Google", "Phone". */
@Composable
internal fun accountTitle(a: com.wasimaster.wmcalendar.engine.Account): String = when (a.kind) {
    SourceKind.DEVICE -> {
        val kind = when (a.baseUrl) {
            "com.google" -> "Google"
            "com.osp.app.signin", "com.samsung.android.calendar" -> "Samsung"
            "bitfire.at.davdroid", "at.bitfire.davdroid", "com.davdroid" -> "DAVx5"
            "at.bitfire.icsdroid" -> "ICSx5"
            "com.microsoft.office.outlook.USER_ACCOUNT", "com.microsoft.exchange" -> "Outlook"
            "LOCAL" -> stringResource(R.string.phone_only)
            else -> a.baseUrl.substringAfterLast('.').replaceFirstChar { it.uppercase() }
        }
        if (a.label.isBlank() || a.label == a.baseUrl) kind else "${a.label} · $kind"
    }
    else -> a.label
}

private fun appLabel(context: android.content.Context, pkg: String): String =
    runCatching { context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)

/** "5 min", "3 h", "2 days". */
@Composable
private fun ago(t: Instant): String {
    val d = Duration.between(t, Clock.System.now())
    return when {
        d.toMinutes() < 1 -> stringResource(R.string.just_now)
        d.toMinutes() < 60 -> pluralStringResource(R.plurals.minutes_ago, d.toMinutes().toInt(), d.toMinutes().toInt())
        d.toHours() < 48 -> pluralStringResource(R.plurals.hours_ago, d.toHours().toInt(), d.toHours().toInt())
        else -> pluralStringResource(R.plurals.days_ago, d.toDays().toInt(), d.toDays().toInt())
    }
}

@Composable
private fun CalendarDialog(c: Collection, canDelete: Boolean, onDone: (Collection?) -> Unit, onDelete: () -> Unit, onExport: () -> Unit, onSync: () -> Unit) {
    // Saved, so a rotation keeps what was typed.
    var name by rememberSaveable { mutableStateOf(c.title) }
    var color by rememberSaveable { mutableStateOf(c.shownColor) }
    var remind by rememberSaveable { mutableStateOf(c.alertOwner == AlertOwner.WM) }
    var confirm by rememberSaveable { mutableStateOf(false) }
    // A second tap on Save before the dialog closes would add a new calendar twice.
    var done by remember { mutableStateOf(false) }
    val sub = c.source in setOf(SourceKind.ICS_URL, SourceKind.CALDAV, SourceKind.GOOGLE, SourceKind.GOOGLE_TASKS, SourceKind.MSGRAPH)
    AlertDialog(
        onDismissRequest = { onDone(null) },
        title = { Text(stringResource(if (c.id == 0L) R.string.add_calendar else R.string.calendar)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.calendar_name)) })
                ColorPicker(color, { color = it }, Modifier.padding(top = 16.dp))
                if (c.id != 0L) {
                    Row(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                        androidx.compose.material3.Switch(remind, { remind = it })
                        Text(stringResource(R.string.calendar_remind), Modifier.padding(start = 12.dp).align(androidx.compose.ui.Alignment.CenterVertically))
                    }
                    TextButton(onClick = onExport, modifier = Modifier.padding(top = 8.dp)) { Text(stringResource(R.string.export_ics)) }
                    if (sub) TextButton(onClick = onSync) { Text(stringResource(R.string.sync_title)) }
                }
                if (canDelete) TextButton(onClick = { confirm = true }) {
                    Text(stringResource(if (sub) R.string.unsubscribe else R.string.delete_calendar), color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank() && !done, onClick = {
                if (done) return@TextButton
                done = true
                val owner = if (remind) AlertOwner.WM else AlertOwner.NONE
                onDone(
                    if (c.id == 0L) c.copy(name = name.trim(), color = color)
                    else c.copy(nameOverride = name.trim().takeIf { it != c.name }, colorOverride = color.takeIf { it != c.color }, alertOwner = owner),
                )
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = { onDone(null) }) { Text(stringResource(R.string.cancel)) } },
    )
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        text = { Text(stringResource(if (sub) R.string.unsubscribe_confirm else R.string.delete_calendar_confirm, c.title)) },
        confirmButton = { TextButton(onClick = { if (!done) { done = true; confirm = false; onDelete() } }) { Text(stringResource(if (sub) R.string.unsubscribe else R.string.delete), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.cancel)) } },
    )
}
