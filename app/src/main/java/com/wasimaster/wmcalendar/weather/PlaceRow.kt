package com.wasimaster.wmcalendar.weather

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmcalendar.ui.LocalHost
import com.wasimaster.wmsuite.settings.WmRow
import kotlinx.coroutines.launch

/** The weather's place, found by name: the phone's location is never asked for. */
@Composable
fun PlaceRow(setting: com.wasimaster.wmcalendar.prefs.Setting<String> = S.weatherPlace, titleRes: Int = R.string.s_weather_place) {
    val host = LocalHost.current
    val p = host.prefs
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    val place = Place.decode(p[setting])
    WmRow(
        title = stringResource(titleRes),
        subtitle = place?.let { it.name + if (it.detail.isNotEmpty()) ", " + it.detail else "" } ?: stringResource(R.string.weather_place_none),
        highlightKey = titleRes,
        onClick = { open = true },
    )
    if (!open) return
    var q by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Place>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    fun search() = scope.launch {
        error = null
        runCatching { Weather.search(q) }.onSuccess { results = it; if (it.isEmpty()) error = host.context.getString(R.string.weather_place_nothing) }
            // Some failures (a timeout among them) carry no message, and a null error shows nothing at all.
            .onFailure { results = emptyList(); error = it.message ?: it.javaClass.simpleName }
    }
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(stringResource(titleRes)) },
        text = {
            Column {
                OutlinedTextField(
                    q, { q = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text(stringResource(R.string.weather_place_hint)) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { search() }),
                )
                error?.let { Text(it, Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.error) }
                LazyColumn(Modifier.heightIn(max = 320.dp).padding(top = 8.dp)) {
                    items(results) { r ->
                        Column(Modifier.fillMaxWidth().clickable {
                            p[setting] = r.encode()
                            open = false
                            if (setting == S.weatherPlace) scope.launch { Weather.refreshIfStale(host.context, force = true) }
                        }.padding(vertical = 10.dp)) {
                            Text(r.name, style = MaterialTheme.typography.bodyLarge)
                            Text(r.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { search() }, enabled = q.isNotBlank()) { Text(stringResource(R.string.search)) } },
        dismissButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.cancel)) } },
    )
}
