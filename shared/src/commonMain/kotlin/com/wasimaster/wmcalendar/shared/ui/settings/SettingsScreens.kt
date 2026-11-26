package com.wasimaster.wmcalendar.shared.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.shared.AppGraph
import com.wasimaster.wmcalendar.shared.Control
import com.wasimaster.wmcalendar.shared.HostKind
import com.wasimaster.wmcalendar.shared.LocalGraph
import com.wasimaster.wmcalendar.shared.LocalHost
import com.wasimaster.wmcalendar.shared.LocalNavigator
import com.wasimaster.wmcalendar.shared.LocalPrefs
import com.wasimaster.wmcalendar.shared.OpenRequest
import com.wasimaster.wmcalendar.shared.Page
import com.wasimaster.wmcalendar.shared.Prefs
import com.wasimaster.wmcalendar.shared.Route
import com.wasimaster.wmcalendar.shared.S
import com.wasimaster.wmcalendar.shared.Setting
import com.wasimaster.wmcalendar.shared.sync.SettingsFile
import com.wasimaster.wmcalendar.shared.ui.common.ColorPickerDialog
import com.wasimaster.wmcalendar.shared.ui.files.BackupRows
import com.wasimaster.wmcalendar.shared.ui.files.SyncRows
import com.wasimaster.wmcalendar.shared.weather.PlaceRow
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.RestartAlt
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Search
import com.wasimaster.wmsuite.platform.availableZoneIds
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/*
 * The settings: a home listing the pages, one page per Page made from what S declares for it,
 * and a search across every setting. The phone's ui/settings/SettingsScreens.kt, for a mouse
 * and a keyboard: Ctrl+F (Cmd+F on a Mac) searches from any settings screen, Escape goes back.
 */

/** The custom rows a settings page draws; other custom settings are kept by their own screens. */
private val SHOWN_CUSTOM: Set<String> by lazy {
    setOf(
        S.secondZone.key, S.themeStudio.key, S.weatherPlace.key, S.aiSource.key, S.invitesScreen.key, S.keysScreen.key,
        S.freeScreen.key, S.freeZone.key, S.customAccent.key, S.viewsOffered.key, S.webProxy.key, S.homePlace.key,
    )
}

/** Whether [s] has a row on its page here: every plain one, and the custom ones drawn above. */
private fun drawn(s: Setting<*>): Boolean = s.page != null && (s.control !is Control.Custom || s.key in SHOWN_CUSTOM)

/** Pages with something to show off the phone; the widgets page has nothing here. */
private fun hasRows(page: Page): Boolean =
    page == Page.NOTIFICATIONS || page == Page.SYNC || page == Page.BACKUP || page == Page.ABOUT || S.onPage(page.route).any(::drawn)

/** Ctrl+F or Cmd+F, anywhere on a settings screen, opens the search. */
private fun Modifier.searchKey(open: () -> Unit): Modifier = onPreviewKeyEvent {
    if (it.type == KeyEventType.KeyDown && it.key == Key.F && (it.isCtrlPressed || it.isMetaPressed)) { open(); true } else false
}

@Composable
fun SettingsHome(onBack: () -> Unit) {
    val nav = LocalNavigator.current
    Box(Modifier.searchKey { nav.go(Route.SettingsSearch) }) {
        WmScreen(title = "Settings", onBack = onBack, actions = {
            IconButton(onClick = { nav.go(Route.SettingsSearch) }) { Icon(Icons.Outlined.Search, contentDescription = "Search settings") }
        }) {
            SettingsGroup {
                for (page in Page.entries) item(visible = hasRows(page), key = page.route) {
                    NavRow(title = page.title, subtitle = page.summary, icon = page.icon, accent = Color(page.accent)) { nav.go(Route.SettingsPage(page.route)) }
                }
            }
        }
    }
}

/** Shows [label] with Undo; [undo] runs if it is pressed. */
private fun AppGraph.offerUndo(label: String, undo: () -> Unit) {
    scope.launch {
        snackbar.currentSnackbarData?.dismiss()
        val r = snackbar.showSnackbar(label, actionLabel = "Undo", withDismissAction = true, duration = SnackbarDuration.Long)
        if (r == SnackbarResult.ActionPerformed) undo()
    }
}

/** Puts every setting in [settings] back to its default, with Undo. */
private fun AppGraph.resetSettings(settings: List<Setting<*>>) {
    val p = prefs
    val before = settings.associate { it.key to p.raw(it.key) }
    val changed = before.count { it.value != null }
    settings.forEach { p.reset(it) }
    offerUndo("Reset $changed settings") { before.forEach { (k, v) -> p.putRaw(k, v) } }
}

/** A page made from the declarations: every setting declared for it, grouped, at the depth in force. */
@Composable
fun SettingsPageScreen(page: String, onBack: () -> Unit) {
    val graph = LocalGraph.current
    val nav = LocalNavigator.current
    val p = LocalPrefs.current
    val pg = Page.of(page)
    if (pg == null) {
        WmScreen(title = "Settings", onBack = onBack) { SettingsNote("There is no such settings page.") }
        return
    }
    val settings = remember(pg) { S.onPage(pg.route).filter(::drawn) }
    val groups = remember(settings) { settings.groupBy { it.group } }
    val web = LocalHost.current.kind == HostKind.WEB
    Box(Modifier.searchKey { nav.go(Route.SettingsSearch) }) {
        WmScreen(title = pg.title, onBack = onBack, actions = {
            IconButton(onClick = { nav.go(Route.SettingsSearch) }) { Icon(Icons.Outlined.Search, contentDescription = "Search settings") }
            if (settings.isNotEmpty()) IconButton(onClick = { graph.resetSettings(settings) }) { Icon(Icons.Outlined.RestartAlt, contentDescription = "Reset this page") }
        }) {
            for ((group, list) in groups) {
                SettingsGroup(group.ifEmpty { null }) {
                    for (s in list) item(visible = visible(p, s, web), key = s.key, level = s.level) { AutoRow(s) }
                }
            }
            when (pg) {
                Page.NOTIFICATIONS -> SettingsGroup("Reminder Health") {
                    item { NavRow(title = "Reminder Health", subtitle = "Check that reminders can ring on time here") { nav.go(Route.Health) } }
                }
                Page.SYNC -> SyncRows()
                Page.BACKUP -> BackupRows()
                Page.ABOUT -> AboutRows()
                else -> Unit
            }
        }
    }
}

/** Whether [s]'s row shows now: its own condition, and the web proxy only in a browser ([web]). */
private fun visible(p: Prefs, s: Setting<*>, web: Boolean): Boolean {
    if (s.key == S.webProxy.key && !web) return false
    return s.visibleWhen?.invoke(p) ?: true
}

/** One setting's row, drawn from what its declaration says it is. */
@Suppress("UNCHECKED_CAST")
@Composable
fun AutoRow(s: Setting<*>) {
    val p = LocalPrefs.current
    val nav = LocalNavigator.current
    val summary = s.summary.ifEmpty { null }
    when (val c = s.control) {
        Control.Toggle -> {
            val t = s as Setting<Boolean>
            ToggleSetting(title = s.title, subtitle = summary, checked = p[t]) { p[t] = it }
        }
        is Control.Choice -> {
            val t = s as Setting<String>
            ChoiceSetting(title = s.title, subtitle = summary, options = c.options, selected = p[t]) { p[t] = it }
        }
        is Control.Stepper -> {
            val t = s as Setting<Int>
            StepperSetting(title = s.title, subtitle = summary, value = p[t], range = c.values, display = c.format) { p[t] = it }
        }
        is Control.Slider -> {
            val t = s as Setting<Float>
            SliderSetting(title = s.title, subtitle = summary, value = p[t], range = c.range, display = c.format, steps = c.steps) { v ->
                p[t] = if (c.steps > 0) {
                    val step = (c.range.endInclusive - c.range.start) / (c.steps + 1)
                    (c.range.start + ((v - c.range.start) / step).roundToInt() * step).coerceIn(c.range)
                } else v
            }
        }
        Control.Custom -> when (s.key) {
            S.secondZone.key, S.freeZone.key -> ZoneRow(s as Setting<String>)
            S.weatherPlace.key -> PlaceRow()
            S.homePlace.key -> PlaceRow(S.homePlace, s.title)
            S.customAccent.key -> AccentRow()
            S.viewsOffered.key -> {
                val options = S.viewOptions
                MultiChoiceSetting(title = s.title, subtitle = summary, options = options, selected = p[S.viewsOffered].toSet()) { picked ->
                    // Kept in the declared order, so the menu lists views the way they are listed here; never none.
                    p[S.viewsOffered] = options.map { it.first }.filter { it in picked }.ifEmpty { listOf(options.first().first) }
                }
            }
            S.webProxy.key -> ProxyRow()
            S.themeStudio.key -> NavRow(title = s.title, subtitle = summary) { nav.go(Route.ThemeStudio) }
            S.keysScreen.key -> NavRow(title = s.title, subtitle = summary) { nav.go(Route.Keys) }
            S.invitesScreen.key -> NavRow(title = s.title, subtitle = summary) { nav.go(Route.Invitations) }
            S.freeScreen.key -> NavRow(title = s.title, subtitle = summary) { nav.go(Route.FreeTime) }
            S.aiSource.key -> {
                val now = when (p[S.aiSource]) { "keyboard" -> "WM Keyboard’s"; "own" -> "My own"; else -> "Off" }
                NavRow(title = s.title, subtitle = summary, value = now) { nav.go(Route.Ai) }
            }
            else -> Unit
        }
    }
}

@Composable
private fun ZoneRow(s: Setting<String>) {
    val p = LocalPrefs.current
    var open by remember { mutableStateOf(false) }
    WmRow(
        title = s.title,
        subtitle = p[s].ifEmpty { "None" }.replace('_', ' ') + (s.summary.ifEmpty { null }?.let { "\n$it" } ?: ""),
        onClick = { open = true },
    )
    if (open) ZonePicker(s.title, withNone = true, onPick = { p[s] = it.orEmpty(); open = false }, onDismiss = { open = false })
}

/** A searchable list of time zones; [withNone] adds a "None" line that picks null. Enter takes the first match. */
@Composable
fun ZonePicker(title: String, withNone: Boolean, onPick: (String?) -> Unit, onDismiss: () -> Unit) {
    var q by remember { mutableStateOf("") }
    val zones = remember { availableZoneIds().filter { '/' in it && !it.startsWith("Etc") }.sorted() }
    val shown = zones.filter { q.isBlank() || it.contains(q.trim().replace(' ', '_'), ignoreCase = true) }
    val focus = remember { FocusRequester() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(
                    q, { q = it }, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true,
                    placeholder = { Text("Search") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { shown.firstOrNull()?.let(onPick) }),
                )
                LazyColumn(Modifier.padding(top = 8.dp).fillMaxWidth().heightIn(max = 360.dp)) {
                    if (withNone) item { Text("None", Modifier.fillMaxWidth().clickable { onPick(null) }.padding(12.dp)) }
                    items(shown) { z -> Text(z.replace('_', ' '), Modifier.fillMaxWidth().clickable { onPick(z) }.padding(12.dp)) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
}

/** The accent when it is "Any colour": a swatch, and the colour picker. */
@Composable
private fun AccentRow() {
    val p = LocalPrefs.current
    var open by remember { mutableStateOf(false) }
    WmRow(title = S.customAccent.title, onClick = { open = true }, trailing = {
        Box(Modifier.size(28.dp).background(Color(p[S.customAccent]), CircleShape))
    })
    if (open) {
        ColorPickerDialog(
            initial = p[S.customAccent],
            onPick = { c -> if (c != null) p[S.customAccent] = c else p.reset(S.customAccent); open = false },
            onDismiss = { open = false },
        )
    }
}

/** The browser's sync proxy: its address, typed and kept, with what it means said plainly. */
@Composable
private fun ProxyRow() {
    val graph = LocalGraph.current
    val p = LocalPrefs.current
    var text by remember { mutableStateOf(p[S.webProxy]) }
    var error by remember { mutableStateOf<String?>(null) }
    WmRow(title = S.webProxy.title, subtitle = S.webProxy.summary, supporting = {
        Column(Modifier.padding(top = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val problem = error
                OutlinedTextField(
                    text, { text = it; error = null }, Modifier.weight(1f), singleLine = true,
                    placeholder = { Text("https://proxy.example.com/") },
                    isError = problem != null,
                    supportingText = if (problem != null) ({ Text(problem) }) else null,
                )
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = {
                    val t = text.trim()
                    val local = t.startsWith("http://localhost") || t.startsWith("http://127.0.0.1")
                    if (t.isNotEmpty() && !t.startsWith("https://") && !local) {
                        error = "Use an https:// address, so what passes through stays encrypted on the way"
                    } else {
                        p[S.webProxy] = t
                        graph.say(if (t.isEmpty()) "Sync proxy removed" else "Sync proxy saved")
                    }
                }) { Text("Save") }
            }
        }
    })
}

@Composable
private fun AboutRows() {
    val graph = LocalGraph.current
    val host = LocalHost.current
    val p = LocalPrefs.current
    SettingsGroup("Settings") {
        item {
            ActionRow(title = "Export settings", subtitle = "Every setting that is yours, as a file the phone app opens too", action = "Export") {
                graph.scope.launch {
                    val ok = runCatching { host.saveFile("wmcalendar-settings.json", "application/json", SettingsFile.export(p).encodeToByteArray()) }
                    ok.exceptionOrNull()?.let { graph.say(it.message ?: "The file could not be saved") }
                }
            }
        }
        item {
            ActionRow(title = "Import settings", subtitle = "From a settings file made here or on the phone", action = "Import") {
                graph.scope.launch {
                    val picked = runCatching { host.openFiles(OpenRequest("Import settings", listOf("json", "txt"), mimeTypes = listOf("application/json", "text/plain"))) }
                        .getOrElse { graph.say(it.message ?: "The file could not be opened"); return@launch }
                    val file = picked.firstOrNull() ?: return@launch
                    // A wrong file picked could be a video: settings are never this big.
                    if (file.bytes.size > 2_000_000) { graph.say("That is not a settings file."); return@launch }
                    val before = S.all.associate { it.key to p.raw(it.key) }
                    runCatching { SettingsFile.import(p, file.bytes.decodeToString()) }
                        .onSuccess { n -> graph.offerUndo("Changed $n settings") { before.forEach { (k, v) -> p.putRaw(k, v) } } }
                        .onFailure { graph.say(it.message ?: "That is not a settings file.") }
                }
            }
        }
        item {
            ActionRow(
                title = "Reset all settings", subtitle = "Every page back to how it came; your calendars stay as they are",
                action = "Reset", confirm = "Put every setting back to its default?",
            ) { graph.resetSettings(S.all.filter(::drawn)) }
        }
    }
    SettingsGroup("WM Calendar") {
        item { WmRow(title = "Version ${host.appVersion}", subtitle = "MIT licence. Free, no ads, no tracking.") }
    }
}

/** Every setting, findable by its words, its summary, its choices' names and its page's name. */
@Composable
fun SettingsSearchScreen(onBack: () -> Unit) {
    val nav = LocalNavigator.current
    val p = LocalPrefs.current
    val host = LocalHost.current
    var q by remember { mutableStateOf("") }
    val index = remember {
        S.all.filter { drawn(it) && Page.of(it.page) != null }.map { s ->
            val words = buildList {
                add(s.title)
                add(s.summary)
                add(s.group)
                when (val c = s.control) {
                    is Control.Choice -> c.options.forEach { add(it.second) }
                    else -> Unit
                }
                if (s.key == S.viewsOffered.key) S.viewOptions.forEach { add(it.second) }
                Page.of(s.page)?.let { add(it.title) }
            }.joinToString(" ")
            s to words
        }
    }
    val terms = q.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    val hits = if (terms.isEmpty()) emptyList() else index
        .filter { (s, words) -> (s.key != S.webProxy.key || host.kind == HostKind.WEB) && (s.visibleWhen?.invoke(p) ?: true) && terms.all { words.contains(it, ignoreCase = true) } }
        .sortedBy { (s, _) -> if (s.title.contains(terms.first(), ignoreCase = true)) 0 else 1 }
    val focus = remember { FocusRequester() }
    WmScreen(title = "Search settings", onBack = onBack) {
        OutlinedTextField(
            q, { q = it }, Modifier.fillMaxWidth().padding(16.dp).focusRequester(focus), singleLine = true,
            placeholder = { Text("Search settings") },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
            // Enter opens the first result's page.
            keyboardActions = KeyboardActions(onGo = {
                hits.firstOrNull()?.let { (s, _) -> DepthReveal.key = s.key; nav.go(Route.SettingsPage(s.page!!)) }
            }),
        )
        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
        if (terms.isNotEmpty() && hits.isEmpty()) {
            Text("No setting matches.", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        SettingsGroup {
            for ((s, _) in hits.take(60)) item(key = s.key) {
                val page = Page.of(s.page)!!
                NavRow(title = s.title, subtitle = page.title + (s.group.takeIf { it.isNotEmpty() && it != page.title }?.let { " · $it" } ?: ""), icon = page.icon, accent = Color(page.accent)) {
                    // Shown on its page whatever the settings depth, as the phone's search reveals it.
                    DepthReveal.key = s.key
                    nav.go(Route.SettingsPage(page.route))
                }
            }
        }
    }
}
