package com.wasimaster.wmcalendar.shared.weather

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.shared.LocalGraph
import com.wasimaster.wmcalendar.shared.LocalPrefs
import com.wasimaster.wmcalendar.shared.S
import com.wasimaster.wmcalendar.shared.Setting
import com.wasimaster.wmcalendar.shared.ui.settings.WmRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** The weather's place, the row the Extras settings page draws. */
@Composable
fun PlaceRow() = PlaceRow(S.weatherPlace, "Place")

/**
 * A place found by name, kept in [setting]: the machine's location is never asked for. Picking
 * a new weather place fetches its forecast at once.
 */
@Composable
fun PlaceRow(setting: Setting<String>, title: String) {
    val graph = LocalGraph.current
    val p = LocalPrefs.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    val place = Place.decode(p[setting])
    WmRow(
        title = title,
        subtitle = place?.let { it.name + if (it.detail.isNotEmpty()) ", " + it.detail else "" } ?: "None chosen",
        onClick = { open = true },
    )
    if (!open) return
    var q by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Place>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var searching by remember { mutableStateOf(false) }
    fun search() {
        if (q.isBlank() || searching) return
        searching = true
        error = null
        scope.launch {
            try {
                val found = Weather.search(q)
                results = found
                if (found.isEmpty()) error = "No place by that name"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Some failures (a timeout among them) carry no message, and a null error shows nothing at all.
                results = emptyList()
                error = e.message ?: e::class.simpleName ?: "Failed"
            } finally {
                searching = false
            }
        }
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(title) },
        text = {
            Column(Modifier.widthIn(min = 320.dp)) {
                OutlinedTextField(
                    q, { q = it }, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true, placeholder = { Text("A town or city") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { search() }),
                )
                error?.let { Text(it, Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.error) }
                LazyColumn(Modifier.heightIn(max = 320.dp).padding(top = 8.dp)) {
                    items(results) { r ->
                        Column(Modifier.fillMaxWidth().clickable {
                            p[setting] = r.encode()
                            open = false
                            if (setting.key == S.weatherPlace.key) graph.scope.launch { Weather.refreshIfStale(graph, force = true) }
                        }.padding(horizontal = 4.dp, vertical = 10.dp)) {
                            Text(r.name, style = MaterialTheme.typography.bodyLarge)
                            Text(r.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { search() }, enabled = q.isNotBlank() && !searching) { Text("Search") } },
        dismissButton = { TextButton(onClick = { open = false }) { Text("Cancel") } },
    )
}
