package com.wasimaster.wmcalendar.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.wasimaster.wmcalendar.ui.files.Files
import com.wasimaster.wmcalendar.BuildConfig
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.prefs.Control
import com.wasimaster.wmcalendar.prefs.Setting
import com.wasimaster.wmcalendar.settings.Looks
import com.wasimaster.wmcalendar.settings.Page
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmcalendar.ui.LocalHost
import com.wasimaster.wmcalendar.ui.files.BackupRows
import com.wasimaster.wmcalendar.ui.files.SyncRows
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.RestartAlt
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Search
import com.wasimaster.wmsuite.settings.ActionRow
import com.wasimaster.wmsuite.settings.ChoiceSetting
import com.wasimaster.wmsuite.settings.DepthControl
import com.wasimaster.wmsuite.settings.LocalSettingsDepth
import com.wasimaster.wmsuite.settings.MultiChoiceSetting
import com.wasimaster.wmsuite.settings.NavRow
import com.wasimaster.wmsuite.settings.SettingsDepth
import com.wasimaster.wmsuite.settings.SettingsGroup
import com.wasimaster.wmsuite.settings.SettingsHighlight
import com.wasimaster.wmsuite.settings.SettingsTables
import com.wasimaster.wmsuite.settings.SliderSetting
import com.wasimaster.wmsuite.settings.StepperSetting
import com.wasimaster.wmsuite.settings.ToggleSetting
import com.wasimaster.wmsuite.settings.WmRow
import com.wasimaster.wmsuite.settings.WmScreen
import java.time.ZoneId

/** Fills in the suite settings kit's tables: each page's colour and glyph, and the depth in force. */
@Composable
fun ProvideSettingsKit(nav: NavController, content: @Composable () -> Unit) {
    val p = LocalHost.current.prefs
    SideEffect {
        SettingsTables.routeAccent = { route -> Page.of(route)?.let { Color(it.accent) } }
        SettingsTables.routeIcon = { route -> Page.of(route)?.icon }
    }
    val depth = Looks.depth(p)
    CompositionLocalProvider(LocalSettingsDepth provides DepthControl(depth, hiddenRows = false) { p[S.depth] = (if (it == SettingsDepth.AUTO) SettingsDepth.STANDARD else it).name }) {
        content()
    }
}

@Composable
fun SettingsHome(open: (String) -> Unit, onBack: () -> Unit) {
    WmScreen(title = stringResource(R.string.settings), onBack = onBack, route = "settings", actions = {
        IconButton(onClick = { open("settings/search") }) { Icon(Icons.Outlined.Search, stringResource(R.string.settings_search_hint)) }
    }) {
        SettingsGroup {
            for (page in Page.entries) item {
                NavRow(title = stringResource(page.title), subtitle = stringResource(page.summary), route = page.route, icon = page.icon) { open(page.route) }
            }
        }
    }
}

/** A page made from the registry: every setting declared for it, grouped, at the depth in force. */
@Composable
fun SettingsPageScreen(page: Page, onBack: () -> Unit, open: (String) -> Unit) {
    val host = LocalHost.current
    val p = host.prefs
    val context = LocalContext.current
    val settings = remember(page) { S.onPage(page.route) }
    val groups = remember(settings) { settings.groupBy { it.group } }
    WmScreen(title = stringResource(page.title), onBack = onBack, route = page.route, icon = { Icon(page.icon, null) }, actions = {
        IconButton(onClick = {
            val before = p.snapshot(settings)
            val changed = settings.count { !p.isDefault(it) }
            p.resetAll(settings)
            host.scope.launchUndo(host, context.getString(R.string.reset_done, changed)) { p.restore(before) }
        }) { Icon(Icons.Outlined.RestartAlt, stringResource(R.string.reset_page)) }
    }) {
        for ((group, list) in groups) {
            SettingsGroup(stringResource(group)) {
                for (s in list) {
                    if (s.control is Control.Custom && s.key !in SHOWN_CUSTOM) continue
                    item(visible = p.visible(s), level = s.level) { AutoRow(s) }
                }
            }
        }
        if (page == Page.NOTIFICATIONS) SettingsGroup(stringResource(R.string.health_title)) {
            item { NavRow(title = stringResource(R.string.health_title), subtitle = stringResource(R.string.health_row_sum), route = "health") { open("health") } }
        }
        if (page == Page.SYNC) SyncRows(open)
        if (page == Page.BACKUP) BackupRows(open)
        if (page == Page.EXTRAS) androidx.compose.runtime.DisposableEffect(Unit) {
            onDispose { host.scope.launch { com.wasimaster.wmcalendar.weather.Weather.refreshIfStale(context, force = true) } }
        }
        if (page == Page.WIDGETS || page == Page.LOOK) androidx.compose.runtime.DisposableEffect(Unit) {
            onDispose { com.wasimaster.wmcalendar.widgets.WidgetClock.refresh(context) }
        }
        if (page == Page.SYNC || page == Page.BACKUP) androidx.compose.runtime.DisposableEffect(Unit) {
            // Wi-Fi only, and backup timing, apply to the background jobs as soon as the page is left.
            onDispose {
                com.wasimaster.wmcalendar.sync.Jobs.schedule(context)
                host.scope.launch(kotlinx.coroutines.Dispatchers.IO) { runCatching { com.wasimaster.wmcalendar.sync.Phone.run(context) } }
            }
        }
        if (page == Page.ABOUT) AboutRows()
    }
}

/** Opens a route from inside a setting's row. */
val LocalSettingsOpen = androidx.compose.runtime.staticCompositionLocalOf<((String) -> Unit)?> { null }

/** One setting's row, drawn from what its declaration says it is. */
@Suppress("UNCHECKED_CAST")
@Composable
fun AutoRow(s: Setting<*>) {
    val p = LocalHost.current.prefs
    val title = stringResource(s.title)
    val summary = if (s.summary != 0) stringResource(s.summary) else null
    when (val c = s.control) {
        Control.Toggle -> {
            val t = s as Setting<Boolean>
            ToggleSetting(title = title, subtitle = summary, checked = p[t], highlightKey = s.title, default = t.default) { p[t] = it }
        }
        is Control.Choice -> {
            val t = s as Setting<String>
            ChoiceSetting(title = title, subtitle = summary, options = c.labels.map { it.first to stringResource(it.second) }, selected = p[t], highlightKey = s.title, default = t.default) { p[t] = it }
        }
        is Control.Stepper -> {
            val t = s as Setting<Int>
            StepperSetting(title = title, subtitle = summary, value = p[t], range = c.values, display = c.format, highlightKey = s.title, default = t.default) { p[t] = it }
        }
        is Control.Slider -> {
            val t = s as Setting<Float>
            SliderSetting(title = title, subtitle = summary, value = p[t], range = c.range, display = c.format, highlightKey = s.title, default = t.default) { v ->
                p[t] = if (c.steps > 0) {
                    val step = (c.range.endInclusive - c.range.start) / (c.steps + 1)
                    c.range.start + Math.round((v - c.range.start) / step) * step
                } else v
            }
        }
        is Control.Multi -> {
            val t = s as Setting<List<String>>
            MultiChoiceSetting(title = s.title, subtitle = summary, options = c.labels.map { it.first to stringResource(it.second) }, selected = p[t].toSet(), default = t.default.toSet()) { picked ->
                // Keep the declared order, so the menu lists views the way they were listed here.
                p[t] = c.labels.map { it.first }.filter { it in picked }.ifEmpty { listOf(c.labels.first().first) }
            }
        }
        Control.Custom -> when (s.key) {
            S.secondZone.key, S.freeZone.key -> ZoneRow(s as Setting<String>, title, summary)
            S.homePlace.key -> com.wasimaster.wmcalendar.weather.PlaceRow(S.homePlace, R.string.s_home_place)
            S.freeScreen.key -> {
                val openRoute = LocalSettingsOpen.current
                NavRow(title = title, subtitle = summary, route = "free", highlightKey = s.title) { openRoute?.invoke("free") }
            }
            S.backupFolder.key -> com.wasimaster.wmcalendar.ui.files.BackupFolderRow()
            S.weatherPlace.key -> com.wasimaster.wmcalendar.weather.PlaceRow()
            S.themeStudio.key -> {
                val openRoute = LocalSettingsOpen.current
                NavRow(title = title, subtitle = summary, route = "theme", highlightKey = s.title) { openRoute?.invoke("theme") }
            }
            S.appsScreen.key -> {
                val openRoute = LocalSettingsOpen.current
                NavRow(title = title, subtitle = summary, route = "apps", highlightKey = s.title) { openRoute?.invoke("apps") }
            }
            S.keysScreen.key -> {
                val openRoute = LocalSettingsOpen.current
                NavRow(title = title, subtitle = summary, route = "keys", highlightKey = s.title) { openRoute?.invoke("keys") }
            }
            S.invitesScreen.key -> {
                val openRoute = LocalSettingsOpen.current
                NavRow(title = title, subtitle = summary, route = "invites", highlightKey = s.title) { openRoute?.invoke("invites") }
            }
            S.aiSource.key -> {
                val openRoute = LocalSettingsOpen.current
                val now = when (LocalHost.current.prefs[S.aiSource]) { "keyboard" -> stringResource(R.string.ai_from_keyboard); "own" -> stringResource(R.string.ai_own); else -> stringResource(R.string.ai_off) }
                NavRow(title = title, subtitle = now, route = "ai", highlightKey = s.title) { openRoute?.invoke("ai") }
            }
        }
    }
}

@Composable
private fun ZoneRow(s: Setting<String>, title: String, summary: String?) {
    val p = LocalHost.current.prefs
    var open by remember { mutableStateOf(false) }
    WmRow(title = title, subtitle = p[s].ifEmpty { stringResource(R.string.c_none) } + (summary?.let { "\n$it" } ?: ""), onClick = { open = true })
    if (open) ZonePicker(title, withNone = true, onPick = { p[s] = it.orEmpty(); open = false }, onDismiss = { open = false })
}

/** A searchable list of time zones; [withNone] adds a "None" line that picks null. */
@Composable
fun ZonePicker(title: String, withNone: Boolean, onPick: (String?) -> Unit, onDismiss: () -> Unit) {
    var q by remember { mutableStateOf("") }
    val zones = remember { ZoneId.getAvailableZoneIds().filter { '/' in it && !it.startsWith("Etc") }.sorted() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                val focus = remember { FocusRequester() }
                OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true, placeholder = { Text(stringResource(R.string.search)) }, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search))
                LazyColumn(Modifier.padding(top = 8.dp).fillMaxWidth().heightIn(max = 360.dp)) {
                    if (withNone) item { Text(stringResource(R.string.c_none), Modifier.fillMaxWidth().clickable { onPick(null) }.padding(12.dp)) }
                    items(zones.filter { q.isBlank() || it.contains(q.replace(' ', '_'), ignoreCase = true) }) { z ->
                        Text(z.replace('_', ' '), Modifier.fillMaxWidth().clickable { onPick(z) }.padding(12.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
private fun AboutRows() {
    val host = LocalHost.current
    val p = host.prefs
    val context = LocalContext.current
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        // A provider can refuse the file (a cloud folder offline, storage full): say so rather than crash.
        runCatching { context.contentResolver.openOutputStream(uri)?.use { it.write(p.exportJson().toString().toByteArray()) } }
            .onFailure { host.say(it.message ?: it.javaClass.simpleName) }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        // Read off the main thread, and only so much: a wrong file picked could be a video.
        host.scope.launch {
            val result = withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { Files.text(Files.read(context, uri, Files.SMALL)) } }
                .mapCatching { p.importJson(it) }
            host.say(result.fold({ context.getString(R.string.imported_n, it) }, { it.message ?: it.javaClass.simpleName }))
        }
    }
    SettingsGroup(stringResource(R.string.g_settings)) {
        item { ActionRow(R.string.export_settings, subtitle = null, action = stringResource(R.string.export_settings)) { export.launch("wmcalendar-settings.json") } }
        item { ActionRow(R.string.import_settings, subtitle = null, action = stringResource(R.string.import_settings)) { import.launch(arrayOf("application/json", "text/plain", "*/*")) } }
    }
    SettingsGroup(stringResource(R.string.app_name)) {
        item { WmRow(title = stringResource(R.string.version, BuildConfig.VERSION_NAME), subtitle = stringResource(R.string.licence)) }
    }
}

/** Every setting, findable by its words, its summary and its choices' names. */
@Composable
fun SettingsSearchScreen(open: (String) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val p = LocalHost.current.prefs
    var q by remember { mutableStateOf("") }
    val index = remember {
        // Only settings that live on a page: a result opens that page.
        S.all.filter { (it.control !is Control.Custom || it.key in SHOWN_CUSTOM) && Page.of(it.page) != null }.map { s ->
            val words = buildList {
                add(context.getString(s.title))
                if (s.summary != 0) add(context.getString(s.summary))
                if (s.keywords != 0) add(context.getString(s.keywords))
                when (val c = s.control) {
                    is Control.Choice -> c.labels.forEach { add(context.getString(it.second)) }
                    is Control.Multi -> c.labels.forEach { add(context.getString(it.second)) }
                    else -> Unit
                }
                Page.of(s.page)?.let { add(context.getString(it.title)) }
            }.joinToString(" ")
            s to words
        }
    }
    val terms = q.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    val hits = if (terms.isEmpty()) emptyList() else index.filter { (s, words) -> p.visible(s) && terms.all { words.contains(it, ignoreCase = true) } }
        .sortedBy { (s, _) -> if (context.getString(s.title).contains(terms.first(), ignoreCase = true)) 0 else 1 }
    WmScreen(title = stringResource(R.string.settings_search_hint), onBack = onBack, route = "settings/search") {
        val focus = remember { FocusRequester() }
        OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth().padding(16.dp).focusRequester(focus), singleLine = true, placeholder = { Text(stringResource(R.string.settings_search_hint)) })
        androidx.compose.runtime.LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
        if (terms.isNotEmpty() && hits.isEmpty()) Text(stringResource(R.string.settings_search_none), Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        SettingsGroup {
            for ((s, _) in hits.take(60)) item(key = s.key) {
                val page = Page.of(s.page)!!
                val title = stringResource(s.title)
                NavRow(title = title, subtitle = stringResource(page.title), icon = page.icon, accent = Color(page.accent)) {
                    SettingsHighlight.requestTitle(title)
                    open(page.route)
                }
            }
        }
    }
}

/** Runs [undo] if the person taps Undo on the message [label]. */
private fun kotlinx.coroutines.CoroutineScope.launchUndo(host: com.wasimaster.wmcalendar.ui.AppHost, label: String, undo: () -> Unit) {
    launch {
        host.snackbar.currentSnackbarData?.dismiss()
        val r = host.snackbar.showSnackbar(label, host.context.getString(R.string.undo), withDismissAction = true, duration = androidx.compose.material3.SnackbarDuration.Long)
        if (r == androidx.compose.material3.SnackbarResult.ActionPerformed) undo()
    }
}

/** The custom rows a settings page draws; other custom settings are kept by their own screens. */
private val SHOWN_CUSTOM: Set<String> by lazy {
    setOf(
        S.secondZone.key, S.backupFolder.key, S.themeStudio.key, S.weatherPlace.key, S.aiSource.key, S.invitesScreen.key, S.keysScreen.key, S.appsScreen.key,
        S.homePlace.key, S.freeScreen.key, S.freeZone.key,
    )
}
