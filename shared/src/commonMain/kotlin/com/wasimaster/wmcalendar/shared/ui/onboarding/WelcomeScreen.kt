package com.wasimaster.wmcalendar.shared.ui.onboarding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.engine.CollectionType
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.shared.Control
import com.wasimaster.wmcalendar.shared.HostKind
import com.wasimaster.wmcalendar.shared.LocalGraph
import com.wasimaster.wmcalendar.shared.LocalPrefs
import com.wasimaster.wmcalendar.shared.S
import com.wasimaster.wmcalendar.shared.ui.health.Check
import com.wasimaster.wmcalendar.shared.ui.health.Probes
import com.wasimaster.wmcalendar.shared.ui.health.Verdict
import com.wasimaster.wmcalendar.shared.ui.settings.ChoiceSetting
import com.wasimaster.wmcalendar.shared.ui.settings.SettingsGroup
import com.wasimaster.wmcalendar.shared.ui.settings.WmScreen
import kotlinx.coroutines.launch

/**
 * The first run, on one page: what reminders need here, where new events go, and how many
 * settings to show. Each part can be skipped and changed later in Settings. Done or skipped,
 * it is not shown again ([S.onboarded]).
 */
@Composable
fun WelcomeScreen(onDone: () -> Unit) {
    val graph = LocalGraph.current
    val host = graph.host
    val p = LocalPrefs.current
    val scope = rememberCoroutineScope()
    val collections by graph.store.collections.collectAsState()
    val writable = collections.filter { !it.readOnly && it.type != CollectionType.TASKS }
    // Null until known: a browser is asked only after a click.
    var allowed by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) { if (Probes.canAskUnprompted(host)) allowed = Probes.notificationsAllowed(host) }
    fun finish() {
        p[S.onboarded] = true
        onDone()
    }

    WmScreen(
        title = "Set up WM Calendar",
        onBack = { finish() },
        actions = { TextButton(onClick = { finish() }) { Text("Skip") } },
    ) {
        Text(
            "Three things, each one changeable later in Settings.",
            Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SettingsGroup("So reminders ring") {
            item {
                val a = allowed
                Check(
                    "Notifications",
                    when (a) {
                        true -> "Allowed"
                        false -> "Turned off. Allow them in the browser’s or system’s settings, or no reminder can show."
                        null -> "Click to allow, or no reminder can show"
                    },
                    when (a) { true -> Verdict.OK; false -> Verdict.BAD; null -> Verdict.WARN },
                ) { scope.launch { allowed = Probes.notificationsAllowed(host) } }
            }
            if (Probes.ringsOnlyWhileOpen(host)) item {
                Check(
                    "While the tab is open",
                    "Reminders ring only while a tab with WM Calendar is open. Keep one open, pinned if you like, or use the desktop app.",
                    Verdict.WARN, null,
                )
            }
        }
        if (writable.isNotEmpty()) SettingsGroup("Where new events go") {
            item {
                val chosen = writable.firstOrNull { it.id.toString() == p[S.defaultCalendar] } ?: writable.first()
                val localOnly = chosen.source == SourceKind.LOCAL
                val where = if (host.kind == HostKind.WEB) "Kept in this browser only. Back it up, or connect an account, so clearing the browser does not lose it."
                else "Kept on this computer only. Back it up, or connect an account, so a lost computer does not lose it."
                ChoiceSetting(
                    title = "Default calendar",
                    subtitle = if (localOnly) where else null,
                    options = writable.map { it.id.toString() to it.title },
                    selected = chosen.id.toString(),
                ) { p[S.defaultCalendar] = it }
            }
        }
        SettingsGroup("How many settings to show") {
            item {
                val options = (S.depth.control as? Control.Choice)?.options.orEmpty()
                ChoiceSetting(title = S.depth.title, subtitle = null, options = options, selected = p[S.depth]) { p[S.depth] = it }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 24.dp), horizontalArrangement = Arrangement.End) {
            Button(onClick = { finish() }) { Text("Start") }
        }
        Text(
            "Reminder Health, under Settings, Notifications, checks all of this again at any time.",
            Modifier.padding(horizontal = 24.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
