package com.wasimaster.wmcalendar.shared.ui.files

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.shared.LocalGraph
import com.wasimaster.wmcalendar.shared.S
import com.wasimaster.wmcalendar.shared.sync.SignIn
import com.wasimaster.wmcalendar.shared.ui.common.Fmt
import com.wasimaster.wmcalendar.shared.ui.settings.SettingsGroup
import com.wasimaster.wmcalendar.shared.ui.settings.StepperSetting
import com.wasimaster.wmcalendar.shared.ui.settings.ToggleSetting
import com.wasimaster.wmcalendar.shared.ui.settings.WmRow
import com.wasimaster.wmcalendar.shared.ui.settings.WmScreen
import com.wasimaster.wmcalendar.sync.IcsSubscriptions
import com.wasimaster.wmsuite.time.now
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate

/**
 * Subscribing to a calendar by its address ([url] when another part of the app or the
 * platform handed one over). The address is checked first, so the person sees the calendar's
 * name and events before anything is added; a wrong link says what is wrong.
 */
@Composable
fun SubscribeScreen(url: String, onBack: () -> Unit) {
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    var address by remember { mutableStateOf(url) }
    var checking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var probe by remember { mutableStateOf<IcsSubscriptions.Probe?>(null) }
    // With whether the person chose them: a second check must not replace a name or colour
    // the person had already picked.
    var name by remember { mutableStateOf("") }
    var nameTyped by remember { mutableStateOf(false) }
    var color by remember { mutableIntStateOf(FILE_COLORS[(graph.store.collections.value.size * 7 + 3) % FILE_COLORS.size].toInt()) }
    var colorPicked by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(graph.prefs[S.subscriptionRefresh]) }
    var remind by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var added by remember { mutableStateOf(false) }
    LaunchedEffect(added) { if (added) onBack() }
    val today = LocalDate.now(graph.zone.value)

    fun check() {
        if (address.isBlank() || checking) return
        checking = true
        error = null
        probe = null
        scope.launch {
            val r = runCatching { IcsSubscriptions.probe(SignIn.http(graph), address, graph.zone.value) }
            r.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it }
            checking = false
            r.onSuccess {
                probe = it
                if (!nameTyped || name.isBlank()) name = it.calendar.name?.trim()?.ifEmpty { null } ?: Files.hostOf(it.url).removePrefix("www.")
                if (!colorPicked) it.calendar.color?.let { c -> color = c }
            }.onFailure { error = it.message ?: "This address could not be read" }
        }
    }
    LaunchedEffect(Unit) { if (address.isNotBlank()) check() }

    WmScreen(title = "Subscribe by address", onBack = onBack) {
        ProxyNotice()
        Column(Modifier.padding(horizontal = 16.dp)) {
            OutlinedTextField(
                address, { if (it != address) { address = it; probe = null; error = null; nameTyped = false; colorPicked = false } }, Modifier.fillMaxWidth(),
                label = { Text("Address") },
                placeholder = { Text("webcal://… or https://….ics") },
                singleLine = true,
                isError = error != null,
                supportingText = { Text(error ?: "A webcal:// or .ics link. Google Calendar’s public or secret iCal address works too.") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { check() }),
            )
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.End) {
                if (checking) CircularProgressIndicator(Modifier.size(24.dp))
                else if (probe == null) OutlinedButton(onClick = { check() }, enabled = address.isNotBlank()) { Text("Check") }
            }
        }
        val p = probe ?: return@WmScreen
        SettingsGroup("Found") {
            item {
                WmRow(
                    title = if (p.calendar.series.size == 1) "1 event" else "${p.calendar.series.size} events",
                    subtitle = p.calendar.series.sortedBy { it.master.start.local }.filter { it.master.start.date >= today }.take(3)
                        .joinToString("\n") { Fmt.dayShort(it.master.start.date, today.year) + "  " + it.master.title }.ifEmpty { null },
                )
            }
        }
        SettingsGroup("Calendar") {
            item {
                Column(Modifier.padding(16.dp)) {
                    OutlinedTextField(name, { name = it; nameTyped = true }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Name") })
                    ColorChoice(color, Modifier.padding(top = 16.dp)) { color = it; colorPicked = true }
                }
            }
            item {
                StepperSetting(
                    title = "How often to check for changes", value = refresh, range = listOf(30, 60, 180, 360, 720, 1440, 10080),
                    display = S::refreshLabel,
                ) { refresh = it }
            }
            item { ToggleSetting(title = "Remind me of these events", subtitle = "Off: they show, but never ring. Uses the file’s own reminders.", checked = remind) { remind = it } }
        }
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.End) {
            Button(enabled = name.isNotBlank() && !adding, onClick = {
                // A second press before the button greys out would subscribe twice.
                if (adding) return@Button
                adding = true
                val chosen = name.trim()
                // The app's scope: the account, its calendar and every event go in together.
                graph.scope.launch {
                    val r = runCatching { IcsSubscriptions.add(graph.store, p, chosen, color, refresh, remind) }
                    r.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it }
                    r.onSuccess { graph.say("Subscribed to “$chosen”") }.onFailure { error = it.message; adding = false }
                    if (r.isSuccess) added = true
                }
            }) { Text("Subscribe") }
        }
        error?.let { Text(it, Modifier.padding(horizontal = 24.dp), color = MaterialTheme.colorScheme.error) }
    }
}
