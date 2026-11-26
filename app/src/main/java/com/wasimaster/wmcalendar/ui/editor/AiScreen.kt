package com.wasimaster.wmcalendar.ui.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.ai.AiSetup
import com.wasimaster.wmcalendar.ai.KeyboardAi
import com.wasimaster.wmcalendar.platform.Secrets
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmcalendar.sync.ai.AiService
import com.wasimaster.wmcalendar.ui.LocalHost
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Psychology
import com.wasimaster.wmsuite.settings.WmScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.wasimaster.wmsuite.time.now
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone

/**
 * Where quick add's optional AI comes from: off, the model already set up in WM Keyboard, or
 * one set up here. Nothing is sent anywhere until "Ask AI" is tapped in quick add.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiScreen(onBack: () -> Unit) {
    val host = LocalHost.current
    val context = LocalContext.current
    val p = host.prefs
    val scope = rememberCoroutineScope()
    var source by remember { mutableStateOf(p[S.aiSource]) }
    var service by remember { mutableStateOf(AiService.of(p[S.aiService]) ?: AiService.ANTHROPIC) }
    var url by remember { mutableStateOf(p[S.aiUrl]) }
    var model by remember { mutableStateOf(p[S.aiModel]) }
    var key by remember { mutableStateOf(Secrets.get(context, AiSetup.KEY).orEmpty()) }
    var kb by remember { mutableStateOf<KeyboardAi.Answer?>(null) }
    var testing by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(source) { if (source == "keyboard") kb = withContext(Dispatchers.IO) { KeyboardAi.read(context) } }

    fun save() {
        p[S.aiSource] = source; p[S.aiService] = service.id; p[S.aiUrl] = url.trim(); p[S.aiModel] = model.trim()
        Secrets.put(context, AiSetup.KEY, key.trim().ifEmpty { null })
    }
    // The system back gesture pops this page without the top bar's back, and rotation rebuilds it:
    // either way what was typed is kept, read back from the settings when the page is made again.
    DisposableEffect(Unit) { onDispose { save() } }

    WmScreen(title = stringResource(R.string.s_ai), onBack = { save(); onBack() }, route = "ai", icon = { Icon(Icons.Outlined.Psychology, null) }) {
        Column(Modifier.padding(16.dp)) {
            Text(stringResource(R.string.ai_intro), style = MaterialTheme.typography.bodyMedium)
            FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(source == "off", { source = "off" }, { Text(stringResource(R.string.ai_off)) })
                FilterChip(source == "keyboard", { source = "keyboard" }, { Text(stringResource(R.string.ai_from_keyboard)) })
                FilterChip(source == "own", { source = "own" }, { Text(stringResource(R.string.ai_own)) })
            }
            when (source) {
                "keyboard" -> {
                    val a = kb
                    val text = when (a?.state) {
                        null -> stringResource(R.string.ai_kb_checking)
                        KeyboardAi.State.MISSING -> stringResource(R.string.ai_kb_missing)
                        KeyboardAi.State.UNTRUSTED -> stringResource(R.string.ai_kb_untrusted)
                        KeyboardAi.State.OLD -> stringResource(R.string.ai_kb_old)
                        KeyboardAi.State.OFF -> stringResource(R.string.ai_kb_off)
                        KeyboardAi.State.OK -> a.rows.firstOrNull()?.let { stringResource(R.string.ai_kb_ok, it.name + (it.model.takeIf { m -> m.isNotBlank() }?.let { m -> " · $m" } ?: "")) } ?: stringResource(R.string.ai_kb_empty)
                    }
                    Text(text, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodyMedium)
                }
                "own" -> {
                    FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (s in AiService.entries) FilterChip(s == service, { service = s }, { Text(s.label) })
                    }
                    if (service.needsUrl || service == AiService.OPENAI_COMPATIBLE) OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true,
                        label = { Text(stringResource(R.string.ai_url)) }, placeholder = { Text(if (service == AiService.OLLAMA) "http://192.168.1.10:11434" else "http://192.168.1.10:1234") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                    OutlinedTextField(key, { key = it }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true, visualTransformation = PasswordVisualTransformation(),
                        label = { Text(stringResource(if (service.needsKey) R.string.ai_key else R.string.ai_key_optional)) }, supportingText = { Text(stringResource(R.string.ai_key_sum)) })
                    OutlinedTextField(model, { model = it }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true, label = { Text(stringResource(R.string.ai_model)) },
                        placeholder = { Text(service.defaultModel) })
                }
            }
            if (source != "off") {
                Text(stringResource(R.string.ai_sends), Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.End) {
                    if (testing) CircularProgressIndicator(Modifier.size(28.dp))
                    else Button(onClick = {
                        save(); testing = true; result = null
                        scope.launch {
                            result = withContext(Dispatchers.IO) {
                                val row = AiSetup.current(context) ?: return@withContext context.getString(R.string.ai_not_ready)
                                runCatching { AiSetup.parser(row).parse("Lunch with Sam tomorrow at 1", LocalDateTime.now(), TimeZone.currentSystemDefault(), "en") }
                                    .fold({ context.getString(R.string.ai_test_ok, it.title, it.start?.toString() ?: "") }, { it.message ?: it.javaClass.simpleName })
                            }
                            testing = false
                        }
                    }) { Text(stringResource(R.string.ai_test)) }
                }
                result?.let { Text(it, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium) }
            }
        }
    }
}
