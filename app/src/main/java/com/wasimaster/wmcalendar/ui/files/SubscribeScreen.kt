package com.wasimaster.wmcalendar.ui.files

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.Wiring
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmcalendar.sync.IcsSubscriptions
import com.wasimaster.wmcalendar.sync.OkHttp
import com.wasimaster.wmcalendar.ui.LocalHost
import com.wasimaster.wmcalendar.ui.common.CALENDAR_COLORS
import com.wasimaster.wmcalendar.ui.common.ColorPicker
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Link
import com.wasimaster.wmsuite.settings.SettingsGroup
import com.wasimaster.wmsuite.settings.StepperSetting
import com.wasimaster.wmsuite.settings.ToggleSetting
import com.wasimaster.wmsuite.settings.WmRow
import com.wasimaster.wmsuite.settings.WmScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.toJavaLocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * Subscribing to a calendar by its address. The address is checked first, so the person sees
 * the calendar's name and events before anything is added; a wrong link says what is wrong.
 */
@Composable
fun SubscribeScreen(onBack: () -> Unit) {
    val host = LocalHost.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Saved: the hand-over is taken once, so a rotation would otherwise empty the field.
    var url by rememberSaveable { mutableStateOf(Wiring.pendingSubscribe.value.orEmpty().also { Wiring.pendingSubscribe.value = null }) }
    var checking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var probe by remember { mutableStateOf<IcsSubscriptions.Probe?>(null) }
    // Saved, with whether the person chose them: a rotation checks the address again, and its
    // answer must not replace a name or colour the person had already picked.
    var name by rememberSaveable { mutableStateOf("") }
    var nameTyped by rememberSaveable { mutableStateOf(false) }
    var color by rememberSaveable { mutableIntStateOf(CALENDAR_COLORS[(host.store.collections.value.size * 7 + 3) % CALENDAR_COLORS.size].first.toInt()) }
    var colorPicked by rememberSaveable { mutableStateOf(false) }
    var refresh by rememberSaveable { mutableIntStateOf(host.prefs[S.subscriptionRefresh]) }
    var remind by rememberSaveable { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    val fmt = remember { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM) }

    fun check() {
        if (url.isBlank() || checking) return
        checking = true
        error = null
        probe = null
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { IcsSubscriptions.probe(OkHttp(), url, host.zone) } }
            checking = false
            r.onSuccess {
                probe = it
                if (!nameTyped || name.isBlank()) name = it.calendar.name?.trim()?.ifEmpty { null } ?: (runCatching { java.net.URI(it.url).host }.getOrNull() ?: "").removePrefix("www.")
                if (!colorPicked) it.calendar.color?.let { c -> color = c }
            }.onFailure { error = it.message ?: it.javaClass.simpleName }
        }
    }
    LaunchedEffect(Unit) { if (url.isNotBlank()) check() }

    WmScreen(title = stringResource(R.string.subscribe_title), onBack = onBack, route = "subscribe", icon = { Icon(Icons.Outlined.Link, null) }) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            OutlinedTextField(
                url, { if (it != url) { url = it; probe = null; error = null; nameTyped = false; colorPicked = false } }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.subscribe_address)) },
                placeholder = { Text("webcal://… or https://….ics") },
                singleLine = true,
                isError = error != null,
                supportingText = { Text(error ?: stringResource(R.string.subscribe_address_sum)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { check() }),
            )
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.End) {
                if (checking) CircularProgressIndicator(Modifier.size(24.dp))
                else if (probe == null) OutlinedButton(onClick = ::check, enabled = url.isNotBlank()) { Text(stringResource(R.string.subscribe_check)) }
            }
        }
        val p = probe ?: return@WmScreen
        SettingsGroup(stringResource(R.string.subscribe_found)) {
            item {
                WmRow(
                    title = pluralStringResource(R.plurals.import_events, p.calendar.series.size, p.calendar.series.size),
                    subtitle = p.calendar.series.sortedBy { it.master.start.local }.filter { it.master.start.date >= host.today }.take(3)
                        .joinToString("\n") { it.master.start.date.toJavaLocalDate().format(fmt) + "  " + it.master.title }.ifEmpty { null },
                )
            }
        }
        SettingsGroup(stringResource(R.string.calendar)) {
            item {
                Column(Modifier.padding(16.dp)) {
                    OutlinedTextField(name, { name = it; nameTyped = true }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.calendar_name)) })
                    ColorPicker(color, { color = it; colorPicked = true }, Modifier.padding(top = 16.dp))
                }
            }
            item {
                StepperSetting(
                    title = stringResource(R.string.s_sub_refresh), value = refresh, range = listOf(30, 60, 180, 360, 720, 1440, 10080),
                    display = S::refreshLabel,
                ) { refresh = it }
            }
            item { ToggleSetting(title = stringResource(R.string.subscribe_remind), subtitle = stringResource(R.string.subscribe_remind_sum), checked = remind) { remind = it } }
        }
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.End) {
            Button(enabled = name.isNotBlank() && !adding, onClick = {
                // A second tap before the button greys out would subscribe twice.
                if (adding) return@Button
                adding = true
                scope.launch {
                    // Off the main thread: the account, its calendar and every event go in here.
                    runCatching { withContext(Dispatchers.IO) { IcsSubscriptions.add(host.store, p, name.trim(), color, refresh, remind) } }
                        .onSuccess { host.say(context.getString(R.string.subscribed, name.trim())); onBack() }
                        .onFailure { error = it.message; adding = false }
                }
            }) { Text(stringResource(R.string.subscribe_go)) }
        }
        error?.let { Text(it, Modifier.padding(horizontal = 24.dp), color = MaterialTheme.colorScheme.error) }
    }
}
