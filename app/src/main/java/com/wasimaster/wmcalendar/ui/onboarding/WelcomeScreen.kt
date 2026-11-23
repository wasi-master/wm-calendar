package com.wasimaster.wmcalendar.ui.onboarding

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.engine.CollectionType
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmcalendar.ui.LocalHost
import com.wasimaster.wmcalendar.ui.health.Check
import com.wasimaster.wmcalendar.ui.health.Probes
import com.wasimaster.wmcalendar.ui.health.Verdict
import com.wasimaster.wmcalendar.ui.settings.AutoRow
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Today
import com.wasimaster.wmsuite.settings.ChoiceSetting
import com.wasimaster.wmsuite.settings.SettingsGroup
import com.wasimaster.wmsuite.settings.WmScreen
import androidx.compose.material.icons.Icons

/**
 * The first run, on one page: what reminders need from the phone, where new events go, and
 * how many settings to show. Each part can be skipped and changed later in Settings.
 */
@Composable
fun WelcomeScreen(onDone: () -> Unit) {
    val host = LocalHost.current
    val p = host.prefs
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        tick++
        onPauseOrDispose { }
    }
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }
    val askCalendar = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        tick++
        host.scope.launch(kotlinx.coroutines.Dispatchers.IO) { runCatching { com.wasimaster.wmcalendar.sync.Phone.run(context) } }
    }
    val collections by host.store.collections.collectAsState()
    val writable = collections.filter { !it.readOnly && it.type != CollectionType.TASKS }
    fun finish() {
        p[S.onboarded] = true
        onDone()
    }

    WmScreen(
        title = stringResource(R.string.welcome_title),
        icon = { Icon(Icons.Outlined.Today, null) },
        subtitle = stringResource(R.string.welcome_sum),
        subtitleMaxLines = 3,
        actions = { TextButton(onClick = ::finish) { Text(stringResource(R.string.welcome_skip)) } },
    ) {
        val allowed = remember(tick) { Probes.notificationsAllowed(context) }
        val exact = remember(tick) { Probes.exactAlarms(context) }
        val battery = remember(tick) { Probes.batteryUnrestricted(context) }
        SettingsGroup(stringResource(R.string.welcome_reminders)) {
            item {
                Check(
                    stringResource(R.string.health_notifications),
                    stringResource(if (allowed) R.string.health_notifications_ok else R.string.welcome_notifications_ask),
                    if (allowed) Verdict.OK else Verdict.BAD,
                ) {
                    if (Probes.needsNotificationPermission(context) && Build.VERSION.SDK_INT >= 33) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else Probes.open(context, Probes.appNotificationSettings(context))
                }
            }
            if (!exact) item {
                Check(stringResource(R.string.health_exact), stringResource(R.string.health_exact_off), Verdict.BAD) { Probes.open(context, Probes.exactAlarmSettings(context)) }
            }
            item {
                Check(
                    stringResource(R.string.health_battery),
                    stringResource(if (battery) R.string.health_battery_ok else R.string.welcome_battery_ask),
                    if (battery) Verdict.OK else Verdict.WARN,
                ) { Probes.open(context, Probes.batterySettings(context)) }
            }
        }
        val phone = remember(tick) { com.wasimaster.wmcalendar.platform.device.DeviceCalendars.canRead(context) }
        SettingsGroup(stringResource(R.string.g_phone)) {
            item {
                Check(
                    stringResource(R.string.phone_show),
                    stringResource(if (phone) R.string.welcome_phone_ok else R.string.phone_show_sum),
                    if (phone) Verdict.OK else Verdict.WARN,
                ) { if (!phone) askCalendar.launch(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)) }
            }
        }
        if (writable.isNotEmpty()) SettingsGroup(stringResource(R.string.welcome_where)) {
            item {
                val chosen = writable.firstOrNull { it.id.toString() == p[S.defaultCalendar] } ?: writable.first()
                val localOnly = chosen.source == SourceKind.LOCAL
                ChoiceSetting(
                    title = stringResource(R.string.welcome_default_calendar),
                    subtitle = if (localOnly) stringResource(R.string.welcome_local_only) else null,
                    options = writable.map { it.id.toString() to (it.nameOverride ?: it.name) },
                    selected = chosen.id.toString(),
                ) { p[S.defaultCalendar] = it }
            }
        }
        SettingsGroup(stringResource(R.string.welcome_depth)) {
            item { AutoRow(S.depth) }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 24.dp), horizontalArrangement = Arrangement.End) {
            Button(onClick = ::finish) { Text(stringResource(R.string.welcome_done)) }
        }
        Text(stringResource(R.string.welcome_later), Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
