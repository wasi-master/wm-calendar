package com.wasimaster.wmcalendar.shared.ui.ai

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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.shared.AppGraph
import com.wasimaster.wmcalendar.shared.LocalGraph
import com.wasimaster.wmcalendar.shared.S
import com.wasimaster.wmcalendar.shared.putSecret
import com.wasimaster.wmcalendar.shared.secret
import com.wasimaster.wmcalendar.shared.ui.settings.WmScreen
import com.wasimaster.wmcalendar.sync.ai.AiService
import com.wasimaster.wmsuite.platform.localeTag
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

/**
 * Where quick add's optional AI comes from: off, or a model set up here. Nothing is sent
 * anywhere until "Ask AI" is pressed in quick add. WM Keyboard's model is the phone's alone.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiScreen(onBack: () -> Unit) {
    val graph = LocalGraph.current
    val p = graph.prefs
    val scope = rememberCoroutineScope()
    var source by remember { mutableStateOf(p[S.aiSource]) }
    var service by remember { mutableStateOf(AiService.of(p[S.aiService]) ?: AiService.ANTHROPIC) }
    var url by remember { mutableStateOf(p[S.aiUrl]) }
    var model by remember { mutableStateOf(p[S.aiModel]) }
    var key by remember { mutableStateOf("") }
    // The key comes from the secret store, which may take a moment; nothing is saved over it before then.
    var keyLoaded by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        key = runCatching { graph.secret(AiSetup.KEY) }.getOrNull().orEmpty()
        keyLoaded = true
    }

    fun saveSettings() {
        p[S.aiSource] = source; p[S.aiService] = service.id; p[S.aiUrl] = url.trim(); p[S.aiModel] = model.trim()
    }

    suspend fun saveKey() {
        if (keyLoaded) graph.putSecret(AiSetup.KEY, key.trim().ifEmpty { null })
    }

    // However the page is left (Escape, the back button, another screen opened over it), what was typed is kept.
    DisposableEffect(Unit) {
        onDispose {
            saveSettings()
            val k = key
            if (keyLoaded) graph.scope.launch { graph.putSecret(AiSetup.KEY, k.trim().ifEmpty { null }) }
        }
    }

    WmScreen(title = "AI reading", onBack = { saveSettings(); onBack() }) {
        Column(Modifier.padding(16.dp)) {
            Text(
                "Quick add reads dates and times here, on this machine. A model can read harder sentences too, but only when you press Ask AI, and only what you typed is sent.",
                style = MaterialTheme.typography.bodyMedium,
            )
            FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(source == "off", { source = "off" }, { Text("Off") })
                FilterChip(source == "own", { source = "own" }, { Text("My own") })
            }
            when (source) {
                "keyboard" -> Text(
                    "Set to WM Keyboard’s model, which only the phone can reach. Choose My own to set up a model here.",
                    Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodyMedium,
                )
                "own" -> {
                    FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (s in AiService.entries) FilterChip(s == service, { service = s }, { Text(s.label) })
                    }
                    if (service.needsUrl || service == AiService.OPENAI_COMPATIBLE) OutlinedTextField(
                        url, { url = it }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true,
                        label = { Text("Address") },
                        placeholder = { Text(if (service == AiService.OLLAMA) "http://localhost:11434" else "http://localhost:1234") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    )
                    OutlinedTextField(
                        key, { key = it }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true, enabled = keyLoaded,
                        visualTransformation = PasswordVisualTransformation(),
                        label = { Text(if (service.needsKey) "API key" else "API key (optional)") },
                        supportingText = { Text("Kept apart from your settings, and left out of settings files") },
                    )
                    OutlinedTextField(
                        model, { model = it }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true,
                        label = { Text("Model") }, placeholder = { Text(service.defaultModel) },
                    )
                }
            }
            if (source == "own") {
                Text(
                    "Only the text you typed, today’s date and your time zone are sent.",
                    Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.End) {
                    if (testing) CircularProgressIndicator(Modifier.size(28.dp))
                    else Button(onClick = {
                        saveSettings(); testing = true; result = null
                        scope.launch {
                            saveKey()
                            result = testAi(graph)
                            testing = false
                        }
                    }) { Text("Test") }
                }
                result?.let { Text(it, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium) }
            }
        }
    }
}

/** Asks the model set up now to read one sentence; what it made of it, or what went wrong. */
private suspend fun testAi(graph: AppGraph): String {
    val row = AiSetup.current(graph) ?: return "No AI is set up"
    val zone = graph.zone.value
    return try {
        val e = AiSetup.parser(graph, row).parse("Lunch with Sam tomorrow at 1", Clock.System.now().toLocalDateTime(zone), zone, localeTag().substringBefore('-'))
        "Read “${e.title}” at ${e.start?.toString() ?: ""}"
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        e.message ?: e::class.simpleName ?: "Failed"
    }
}
