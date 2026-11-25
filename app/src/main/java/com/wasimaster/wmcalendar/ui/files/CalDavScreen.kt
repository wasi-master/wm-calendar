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
import androidx.compose.runtime.rememberCoroutineScope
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Connecting a CalDAV account (Nextcloud, iCloud, Fastmail…): pick the service or type the
 * server, sign in, see the calendars found, pick which to add. Nothing is kept until Add.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CalDavScreen(onBack: () -> Unit) {
    val host = LocalHost.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var preset by remember { mutableStateOf(DavPreset.NEXTCLOUD) }
    var server by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var found by remember { mutableStateOf<CalDavDiscovery.Found?>(null) }
    var picked by remember { mutableStateOf(setOf<String>()) }
    val needsServer = preset.url.isEmpty()
    val address = if (needsServer) server else preset.url

    WmScreen(title = stringResource(R.string.caldav_title), onBack = onBack, route = "caldav", icon = { Icon(Icons.Outlined.CloudSync, null) }) {
        if (found == null) {
            FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (p in DavPreset.entries) FilterChip(selected = p == preset, onClick = { preset = p; error = null }, label = { Text(p.label.ifEmpty { stringResource(R.string.caldav_other) }) })
            }
            Column(Modifier.padding(16.dp)) {
                if (needsServer) OutlinedTextField(server, { server = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.caldav_server)) },
                    placeholder = { Text("cloud.example.com") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                OutlinedTextField(user, { user = it }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true, label = { Text(stringResource(R.string.caldav_user)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true, label = { Text(stringResource(R.string.caldav_password)) },
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    supportingText = { Text(stringResource(if (preset in setOf(DavPreset.ICLOUD, DavPreset.FASTMAIL, DavPreset.YAHOO)) R.string.caldav_app_password else R.string.caldav_password_sum)) })
                error?.let { Text(it, Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.error) }
                Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.End) {
                    if (busy) CircularProgressIndicator(Modifier.size(28.dp))
                    else Button(enabled = address.isNotBlank() && user.isNotBlank() && password.isNotBlank(), onClick = {
                        busy = true; error = null
                        scope.launch {
                            val r = withContext(Dispatchers.IO) { runCatching { CalDavDiscovery.discover(Dav(OkDavHttp(user.trim(), password)), address) } }
                            busy = false
                            r.onSuccess { f -> found = f; picked = f.calendars.filter { it.events || it.tasks }.map { it.url }.toSet() }
                                .onFailure { error = it.message ?: it.javaClass.simpleName }
                        }
                    }) { Text(stringResource(R.string.caldav_connect)) }
                }
            }
            return@WmScreen
        }
        val f = found!!
        SettingsGroup(stringResource(R.string.caldav_found, f.calendars.size)) {
            for (c in f.calendars) item(key = c.url) {
                val key = CollectionKeys.dav(c.url)
                val elsewhere = host.store.collections.value.firstOrNull { it.key == key && it.route == Route.ACTIVE }
                WmRow(
                    title = c.name,
                    subtitle = listOfNotNull(
                        if (!c.writable) stringResource(R.string.read_only) else null,
                        if (c.tasks && !c.events) stringResource(R.string.caldav_tasks_only) else null,
                        elsewhere?.let { stringResource(R.string.caldav_already, it.title) },
                    ).joinToString(" · ").ifEmpty { null },
                    leading = { Box(Modifier.size(18.dp).clip(CircleShape).background(Color(c.color ?: 0xFF1E5BC6.toInt()))) },
                    trailing = { Checkbox(c.url in picked, { on -> picked = if (on) picked + c.url else picked - c.url }) },
                    onClick = { picked = if (c.url in picked) picked - c.url else picked + c.url },
                )
            }
        }
        error?.let { Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) }
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.End) {
            if (busy) CircularProgressIndicator(Modifier.size(28.dp))
            else Button(enabled = picked.isNotEmpty(), onClick = {
                busy = true
                scope.launch {
                    val label = user.trim() + " · " + (preset.label.ifEmpty { runCatching { java.net.URI(CalDavDiscovery.normalise(address)).host }.getOrNull() ?: address })
                    val chosen: List<DavCalendar> = f.calendars.filter { it.url in picked }
                    val r = runCatching {
                        val id = host.store.accountStore.addWithCalendars(SourceKind.CALDAV, label, f.home, user.trim(), mapOf(IcsSubscriptions.REFRESH to "30")) { acct ->
                            chosen.mapIndexed { n, c ->
                                val key = CollectionKeys.dav(c.url)
                                val taken = host.store.collections.value.any { it.key == key && it.route == Route.ACTIVE }
                                Collection(
                                    accountId = acct, source = SourceKind.CALDAV, name = c.name, color = c.color ?: CALENDAR_COLORS[n % CALENDAR_COLORS.size].first.toInt(),
                                    readOnly = !c.writable, key = key, remoteId = c.url, route = if (taken) Route.SHADOW else Route.ACTIVE, alertOwner = AlertOwner.WM,
                                    type = if (c.tasks && !c.events) CollectionType.TASKS else if (c.tasks) CollectionType.BOTH else CollectionType.EVENTS,
                                )
                            }
                        }
                        Secrets.put(context, "dav:$id", password)
                        Wiring.sync(context).sync(id)
                    }
                    busy = false
                    r.onSuccess { run -> host.say(if (run.ok) context.getString(R.string.caldav_added) else (run.message ?: "")); onBack() }
                        .onFailure { error = it.message }
                }
            }) { Text(stringResource(R.string.caldav_add)) }
        }
    }
}
