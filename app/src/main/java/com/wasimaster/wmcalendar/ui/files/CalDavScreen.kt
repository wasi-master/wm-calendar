package com.wasimaster.wmcalendar.ui.files

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.Wiring
import com.wasimaster.wmcalendar.engine.AlertOwner
import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.CollectionKeys
import com.wasimaster.wmcalendar.engine.CollectionType
import com.wasimaster.wmcalendar.engine.Route
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.platform.Secrets
import com.wasimaster.wmcalendar.sync.IcsSubscriptions
import com.wasimaster.wmcalendar.sync.dav.CalDavDiscovery
import com.wasimaster.wmcalendar.sync.dav.Dav
import com.wasimaster.wmcalendar.sync.dav.DavCalendar
import com.wasimaster.wmcalendar.sync.dav.DavPreset
import com.wasimaster.wmcalendar.sync.dav.OkDavHttp
import com.wasimaster.wmcalendar.ui.LocalHost
import com.wasimaster.wmcalendar.ui.common.CALENDAR_COLORS
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.CloudSync
import com.wasimaster.wmsuite.settings.SettingsGroup
import com.wasimaster.wmsuite.settings.WmRow
import com.wasimaster.wmsuite.settings.WmScreen
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The password, what the server was found to hold, and the work under way, held by the
 * screen's place in the back stack: a rotation keeps them, and an Add cut off by one would leave
 * an account without its password. Not saved, so the password never goes into saved state.
 */
private class CalDavModel(private val app: android.content.Context) : ViewModel() {
    var password by mutableStateOf("")
    var busy by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var found by mutableStateOf<CalDavDiscovery.Found?>(null)
    var picked by mutableStateOf(setOf<String>())
    /** What to say once the account is added; the screen then closes. */
    var added by mutableStateOf<String?>(null)

    fun connect(user: String, address: String) {
        // A second tap before the spinner shows would look the server up twice.
        if (busy) return
        busy = true; error = null
        val pass = password
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { CalDavDiscovery.discover(Dav(OkDavHttp(user.trim(), pass)), address) } }
            busy = false
            r.onSuccess { f -> found = f; picked = f.calendars.filter { it.events || it.tasks }.map { it.url }.toSet() }
                .onFailure { error = it.message ?: it.javaClass.simpleName }
        }
    }

    fun add(store: com.wasimaster.wmcalendar.data.CalendarStore, preset: DavPreset, user: String, address: String) {
        // A second tap before the spinner shows would add the account twice.
        if (busy) return
        val f = found ?: return
        busy = true
        val pass = password
        viewModelScope.launch {
            val label = user.trim() + " · " + (preset.label.ifEmpty { runCatching { java.net.URI(CalDavDiscovery.normalise(address)).host }.getOrNull() ?: address })
            val chosen: List<DavCalendar> = f.calendars.filter { it.url in picked }
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val id = store.accountStore.addWithCalendars(SourceKind.CALDAV, label, f.home, user.trim(), mapOf(IcsSubscriptions.REFRESH to "30")) { acct ->
                        chosen.mapIndexed { n, c ->
                            val key = CollectionKeys.dav(c.url)
                            val taken = store.collections.value.any { it.key == key && it.route == Route.ACTIVE }
                            Collection(
                                accountId = acct, source = SourceKind.CALDAV, name = c.name, color = c.color ?: CALENDAR_COLORS[n % CALENDAR_COLORS.size].first.toInt(),
                                readOnly = !c.writable, key = key, remoteId = c.url, route = if (taken) Route.SHADOW else Route.ACTIVE, alertOwner = AlertOwner.WM,
                                type = if (c.tasks && !c.events) CollectionType.TASKS else if (c.tasks) CollectionType.BOTH else CollectionType.EVENTS,
                            )
                        }
                    }
                    Secrets.put(app, "dav:$id", pass)
                    Wiring.sync(app).sync(id)
                }
            }
            busy = false
            r.onSuccess { run -> added = if (run.ok) app.getString(R.string.caldav_added) else (run.message ?: "") }
                .onFailure { error = it.message ?: it.javaClass.simpleName }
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
    val host = LocalHost.current
    val context = LocalContext.current
    val m = viewModel { CalDavModel(context.applicationContext) }
    // Saved: what was typed comes back even after the app was killed. The password is not.
    var preset by rememberSaveable { mutableStateOf(DavPreset.NEXTCLOUD) }
    var server by rememberSaveable { mutableStateOf("") }
    var user by rememberSaveable { mutableStateOf("") }
    val needsServer = preset.url.isEmpty()
    val address = if (needsServer) server else preset.url
    val colls by host.store.collections.collectAsState()
    LaunchedEffect(m.added) {
        val said = m.added ?: return@LaunchedEffect
        m.added = null
        host.say(said)
        onBack()
    }

    WmScreen(title = stringResource(R.string.caldav_title), onBack = onBack, route = "caldav", icon = { Icon(Icons.Outlined.CloudSync, null) }) {
        val f = m.found
        if (f == null) {
            FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (p in DavPreset.entries) FilterChip(selected = p == preset, onClick = { preset = p; m.error = null }, label = { Text(p.label.ifEmpty { stringResource(R.string.caldav_other) }) })
            }
            Column(Modifier.padding(16.dp)) {
                if (needsServer) OutlinedTextField(server, { server = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.caldav_server)) },
                    placeholder = { Text("cloud.example.com") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                OutlinedTextField(user, { user = it }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true, label = { Text(stringResource(R.string.caldav_user)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                OutlinedTextField(m.password, { m.password = it }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true, label = { Text(stringResource(R.string.caldav_password)) },
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    supportingText = { Text(stringResource(if (preset in setOf(DavPreset.ICLOUD, DavPreset.FASTMAIL, DavPreset.YAHOO)) R.string.caldav_app_password else R.string.caldav_password_sum)) })
                m.error?.let { Text(it, Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.error) }
                Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.End) {
                    if (m.busy) CircularProgressIndicator(Modifier.size(28.dp))
                    else Button(enabled = address.isNotBlank() && user.isNotBlank() && m.password.isNotBlank(), onClick = { m.connect(user, address) }) { Text(stringResource(R.string.caldav_connect)) }
                }
            }
            return@WmScreen
        }
        SettingsGroup(stringResource(R.string.caldav_found, f.calendars.size)) {
            for (c in f.calendars) item(key = c.url) {
                val key = CollectionKeys.dav(c.url)
                val elsewhere = colls.firstOrNull { it.key == key && it.route == Route.ACTIVE }
                WmRow(
                    title = c.name,
                    subtitle = listOfNotNull(
                        if (!c.writable) stringResource(R.string.read_only) else null,
                        if (c.tasks && !c.events) stringResource(R.string.caldav_tasks_only) else null,
                        elsewhere?.let { stringResource(R.string.caldav_already, it.title) },
                    ).joinToString(" · ").ifEmpty { null },
                    leading = { Box(Modifier.size(18.dp).clip(CircleShape).background(Color(c.color ?: 0xFF1E5BC6.toInt()))) },
                    trailing = { Checkbox(c.url in m.picked, { on -> m.picked = if (on) m.picked + c.url else m.picked - c.url }) },
                    onClick = { m.picked = if (c.url in m.picked) m.picked - c.url else m.picked + c.url },
                )
            }
        }
        m.error?.let { Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) }
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.End) {
            if (m.busy) CircularProgressIndicator(Modifier.size(28.dp))
            else Button(enabled = m.picked.isNotEmpty(), onClick = { m.add(host.store, preset, user, address) }) { Text(stringResource(R.string.caldav_add)) }
        }
    }
}
