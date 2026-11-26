package com.wasimaster.wmcalendar.shared.ui.files

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.engine.AlertOwner
import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.CollectionKeys
import com.wasimaster.wmcalendar.engine.CollectionType
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.shared.AppGraph
import com.wasimaster.wmcalendar.shared.LocalGraph
import com.wasimaster.wmcalendar.shared.putSecret
import com.wasimaster.wmcalendar.shared.sync.SignIn
import com.wasimaster.wmcalendar.shared.ui.settings.SettingsGroup
import com.wasimaster.wmcalendar.shared.ui.settings.WmRow
import com.wasimaster.wmcalendar.shared.ui.settings.WmScreen
import com.wasimaster.wmcalendar.sync.IcsSubscriptions
import com.wasimaster.wmcalendar.sync.dav.CalDavDiscovery
import com.wasimaster.wmcalendar.sync.dav.Dav
import com.wasimaster.wmcalendar.sync.dav.DavCalendar
import com.wasimaster.wmcalendar.sync.dav.DavPreset
import kotlinx.coroutines.launch
import com.wasimaster.wmcalendar.engine.Route as CollectionRoute

/**
 * The password, what the server was found to hold, and the work under way. Held by the
 * screen while it is open, never saved, so the password goes nowhere but the secret store, and
 * only once Add is pressed. The work runs in the app's scope: an Add cut off by leaving the
 * screen would leave an account without its password.
 */
@Stable
private class CalDavModel(private val graph: AppGraph) {
    var password by mutableStateOf("")
    var busy by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var found by mutableStateOf<CalDavDiscovery.Found?>(null)
    var picked by mutableStateOf(setOf<String>())
    /** What to say once the account is added; the screen then closes. */
    var added by mutableStateOf<String?>(null)

    fun connect(user: String, address: String) {
        // A second press before the spinner shows would look the server up twice.
        if (busy) return
        busy = true; error = null
        val pass = password
        graph.scope.launch {
            val r = runCatching { CalDavDiscovery.discover(Dav(SignIn.davHttp(graph, user.trim(), pass)), address) }
            r.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it }
            busy = false
            r.onSuccess { f -> found = f; picked = f.calendars.filter { it.events || it.tasks }.map { it.url }.toSet() }
                .onFailure { error = it.message ?: "The server could not be reached" }
        }
    }

    fun add(preset: DavPreset, user: String, address: String) {
        // A second press before the spinner shows would add the account twice.
        if (busy) return
        val f = found ?: return
        busy = true
        val pass = password
        val store = graph.store
        graph.scope.launch {
            val label = user.trim() + " · " + preset.label.ifEmpty { Files.hostOf(CalDavDiscovery.normalise(address)).ifEmpty { address } }
            val chosen: List<DavCalendar> = f.calendars.filter { it.url in picked }
            val r = runCatching {
                val id = store.accountStore.addWithCalendars(SourceKind.CALDAV, label, f.home, user.trim(), mapOf(IcsSubscriptions.REFRESH to "30")) { acct ->
                    chosen.mapIndexed { n, c ->
                        val key = CollectionKeys.dav(c.url)
                        val taken = store.collections.value.any { it.key == key && it.route == CollectionRoute.ACTIVE }
                        Collection(
                            accountId = acct, source = SourceKind.CALDAV, name = c.name, color = c.color ?: FILE_COLORS[n % FILE_COLORS.size].toInt(),
                            readOnly = !c.writable, key = key, remoteId = c.url, route = if (taken) CollectionRoute.SHADOW else CollectionRoute.ACTIVE, alertOwner = AlertOwner.WM,
                            type = if (c.tasks && !c.events) CollectionType.TASKS else if (c.tasks) CollectionType.BOTH else CollectionType.EVENTS,
                        )
                    }
                }
                graph.putSecret(SignIn.davName(id), pass)
                graph.sync.sync(id)
            }
            r.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it }
            busy = false
            r.onSuccess { run -> added = if (run.ok) "Account added and synced" else (run.message ?: "") }
                .onFailure { error = it.message ?: "The account could not be added" }
        }
    }
}

/**
 * Connecting a CalDAV account (Nextcloud, iCloud, Fastmail…): pick the service or type the
 * server, sign in, see the calendars found, pick which to add. Nothing is kept until Add.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CalDavScreen(onBack: () -> Unit) {
    val graph = LocalGraph.current
    val m = remember { CalDavModel(graph) }
    var preset by remember { mutableStateOf(DavPreset.NEXTCLOUD) }
    var server by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    val needsServer = preset.url.isEmpty()
    val address = if (needsServer) server else preset.url
    val colls by graph.store.collections.collectAsState()
    LaunchedEffect(m.added) {
        val said = m.added ?: return@LaunchedEffect
        m.added = null
        graph.say(said)
        onBack()
    }

    WmScreen(title = "CalDAV account", onBack = onBack) {
        ProxyNotice()
        val f = m.found
        if (f == null) {
            FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (p in DavPreset.entries) FilterChip(selected = p == preset, onClick = { preset = p; m.error = null }, label = { Text(p.label.ifEmpty { "Other server" }) })
            }
            Column(Modifier.padding(16.dp)) {
                if (needsServer) OutlinedTextField(
                    server, { server = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Server address") },
                    placeholder = { Text("cloud.example.com") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                OutlinedTextField(
                    user, { user = it }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true, label = { Text("User name or e-mail") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                )
                OutlinedTextField(
                    m.password, { m.password = it }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true, label = { Text("Password") },
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    supportingText = {
                        Text(
                            if (preset in setOf(DavPreset.ICLOUD, DavPreset.FASTMAIL, DavPreset.YAHOO)) "Use an app password made in your account’s security settings, not your main password"
                            else "Kept with your other passwords, apart from the settings, never in backups",
                        )
                    },
                )
                m.error?.let { Text(it, Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.error) }
                Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.End) {
                    if (m.busy) CircularProgressIndicator(Modifier.size(28.dp))
                    else Button(enabled = address.isNotBlank() && user.isNotBlank() && m.password.isNotBlank(), onClick = { m.connect(user, address) }) { Text("Connect") }
                }
            }
            return@WmScreen
        }
        SettingsGroup("Calendars found (${f.calendars.size})") {
            for (c in f.calendars) item(key = c.url) {
                val key = CollectionKeys.dav(c.url)
                val elsewhere = colls.firstOrNull { it.key == key && it.route == CollectionRoute.ACTIVE }
                WmRow(
                    title = c.name,
                    subtitle = listOfNotNull(
                        if (!c.writable) "This calendar is read-only." else null,
                        if (c.tasks && !c.events) "Tasks" else null,
                        elsewhere?.let { "Already here as “${it.title}”; added as a hidden copy" },
                    ).joinToString(" · ").ifEmpty { null },
                    leading = { ColorDot(c.color ?: 0xFF1E5BC6.toInt(), 18) },
                    trailing = { Checkbox(c.url in m.picked, { on -> m.picked = if (on) m.picked + c.url else m.picked - c.url }) },
                    onClick = { m.picked = if (c.url in m.picked) m.picked - c.url else m.picked + c.url },
                )
            }
        }
        m.error?.let { Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) }
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.End) {
            if (m.busy) CircularProgressIndicator(Modifier.size(28.dp))
            else Button(enabled = m.picked.isNotEmpty(), onClick = { m.add(preset, user, address) }) { Text("Add") }
        }
    }
}
