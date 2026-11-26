package com.wasimaster.wmcalendar.ui.health

import android.Manifest
import android.app.usage.UsageStatsManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.engine.ReminderRecord
import com.wasimaster.wmcalendar.engine.ReminderState
import com.wasimaster.wmcalendar.reminders.Reminders
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmcalendar.ui.LocalHost
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.CheckCircle
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.ErrorOutline
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.NotificationsActive
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Warning
import com.wasimaster.wmsuite.settings.ActionRow
import com.wasimaster.wmsuite.settings.SettingsGroup
import com.wasimaster.wmsuite.settings.WmRow
import com.wasimaster.wmsuite.settings.WmScreen
import androidx.compose.material.icons.Icons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.time.Instant
import kotlin.time.toJavaInstant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * Reminder Health: every switch that can stop a reminder, read from the phone as it is now,
 * each with the way to its fix; a real test reminder; and the record of what rang and how late.
 */
@Composable
fun HealthScreen(onBack: () -> Unit) {
    val host = LocalHost.current
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        tick++
        onPauseOrDispose { }
    }
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }
    val testPending = remember(tick) { Reminders.testPending(context) }
    // While a test is on its way, look again every second, so its result shows the moment it rings.
    LaunchedEffect(testPending) {
        while (testPending) {
            delay(1000)
            tick++
        }
    }
    val records by produceState(Triple(emptyList<ReminderRecord>(), emptyList<ReminderRecord>(), 0), tick) {
        value = withContext(Dispatchers.IO) { Triple(host.store.ledger.upcoming(8), host.store.ledger.log(30), Reminders.mirrorSize(context)) }
    }
    val fmt = remember { DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT) }
    fun at(i: Instant) = i.toJavaInstant().atZone(ZoneId.systemDefault()).format(fmt)

    WmScreen(title = stringResource(R.string.health_title), onBack = onBack, route = "health", icon = { Icon(Icons.Outlined.NotificationsActive, null) }) {
        val allowed = remember(tick) { Probes.notificationsAllowed(context) }
        val blocked = remember(tick) { Probes.blockedChannels(context) }
        val exact = remember(tick) { Probes.exactAlarms(context) }
        val full = remember(tick) { Probes.fullScreen(context) }
        val battery = remember(tick) { Probes.batteryUnrestricted(context) }
        val restricted = remember(tick) { Probes.backgroundRestricted(context) }
        val bucket = remember(tick) { Probes.bucket(context) }
        val maker = remember { Probes.aggressiveMaker() }
        val usesFull = host.prefs[S.alertLevel] == "FULLSCREEN"

        SettingsGroup(stringResource(R.string.health_checks)) {
            item {
                Check(
                    stringResource(R.string.health_notifications),
                    stringResource(if (allowed) R.string.health_notifications_ok else R.string.health_notifications_off),
                    if (allowed) Verdict.OK else Verdict.BAD,
                ) {
                    if (Probes.needsNotificationPermission(context) && Build.VERSION.SDK_INT >= 33) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else Probes.open(context, Probes.appNotificationSettings(context))
                }
            }
            if (blocked.isNotEmpty()) item {
                Check(stringResource(R.string.health_channels), stringResource(R.string.health_channels_off, blocked.size), Verdict.BAD) {
                    Probes.open(context, Probes.channelSettings(context, blocked.first()))
                }
            }
            item {
                Check(
                    stringResource(R.string.health_exact),
                    stringResource(if (exact) R.string.health_exact_ok else R.string.health_exact_off),
                    if (exact) Verdict.OK else Verdict.BAD,
                ) { Probes.open(context, Probes.exactAlarmSettings(context)) }
            }
            if (Build.VERSION.SDK_INT >= 34) item {
                Check(
                    stringResource(R.string.health_full),
                    stringResource(if (full) R.string.health_full_ok else R.string.health_full_off),
                    when { full -> Verdict.OK; usesFull -> Verdict.BAD; else -> Verdict.WARN },
                ) { Probes.open(context, Probes.fullScreenSettings(context)) }
            }
            item {
                Check(
                    stringResource(R.string.health_battery),
                    stringResource(if (battery) R.string.health_battery_ok else R.string.health_battery_off),
                    if (battery) Verdict.OK else Verdict.WARN,
                ) { Probes.open(context, Probes.batterySettings(context)) }
            }
            if (restricted) item {
                Check(stringResource(R.string.health_background), stringResource(R.string.health_background_off), Verdict.BAD) { Probes.open(context, Probes.appDetails(context)) }
            }
            if (bucket != null && Build.VERSION.SDK_INT >= 28) item {
                val (label, verdict) = when {
                    bucket <= UsageStatsManager.STANDBY_BUCKET_WORKING_SET -> R.string.health_bucket_active to Verdict.OK
                    bucket <= UsageStatsManager.STANDBY_BUCKET_FREQUENT -> R.string.health_bucket_frequent to Verdict.OK
                    bucket <= UsageStatsManager.STANDBY_BUCKET_RARE -> R.string.health_bucket_rare to Verdict.WARN
                    else -> R.string.health_bucket_restricted to Verdict.BAD
                }
                Check(stringResource(R.string.health_bucket), stringResource(label), verdict, null)
            }
            if (maker != null) item {
                Check(stringResource(R.string.health_maker, maker), stringResource(R.string.health_maker_sum), Verdict.WARN) { Probes.open(context, Probes.makerPage()) }
            }
        }

        SettingsGroup(stringResource(R.string.health_test)) {
            item {
                ActionRow(R.string.health_test_send, subtitle = stringResource(R.string.health_test_sum), action = stringResource(R.string.health_test_go), enabled = !testPending) {
                    Reminders.test(context, 30)
                    tick++
                }
            }
            item {
                val result = remember(tick) { Reminders.testResult(context) }
                val text = when {
                    testPending -> stringResource(R.string.health_test_waiting)
                    result == null -> stringResource(R.string.health_test_none)
                    result.first < 5_000 -> stringResource(R.string.health_test_on_time, "%.1f".format(result.first / 1000.0), at(result.second))
                    else -> stringResource(R.string.health_test_late, "%.0f".format(result.first / 1000.0), at(result.second))
                }
                val verdict = when {
                    testPending || result == null -> null
                    result.first < 5_000 -> Verdict.OK
                    result.first < 60_000 -> Verdict.WARN
                    else -> Verdict.BAD
                }
                if (verdict == null) WmRow(title = stringResource(R.string.health_test_result), subtitle = text)
                else Check(stringResource(R.string.health_test_result), text, verdict, null)
            }
        }

        SettingsGroup(stringResource(R.string.health_engine)) {
            item {
                val (last, reason) = remember(tick) { Reminders.lastRearm(context) }
                WmRow(title = stringResource(R.string.health_last_plan), subtitle = last?.let { at(it) + " · " + reasonLabel(reason) } ?: stringResource(R.string.health_never))
            }
            item { WmRow(title = stringResource(R.string.health_locked), subtitle = pluralStringResource(R.plurals.health_locked_sum, records.third, records.third)) }
            if (records.first.isEmpty()) item { WmRow(title = stringResource(R.string.health_next), subtitle = stringResource(R.string.health_next_none)) }
            for (r in records.first) item(key = "u" + r.key) {
                WmRow(title = r.title.ifBlank { stringResource(R.string.untitled) }, subtitle = at(r.snoozeUntil ?: r.fireAt) + " · " + stateLabel(r.state))
            }
        }

        if (records.second.isNotEmpty()) SettingsGroup(stringResource(R.string.health_log)) {
            for (r in records.second) item(key = "l" + r.key) {
                val late = r.latencyMs ?: 0
                val detail = at(r.fireAt) + " · " + stateLabel(r.state) + if (r.state == ReminderState.FIRED && late >= 5_000) " · " + stringResource(R.string.health_late_by, late / 1000) else ""
                Check(r.title.ifBlank { stringResource(R.string.untitled) }, detail, when {
                    r.state == ReminderState.MISSED -> Verdict.BAD
                    late >= 60_000 -> Verdict.WARN
                    else -> Verdict.OK
                }, null)
            }
        }
    }
}

/** Why the reminders were last planned, from the word the caller gave. */
@Composable
private fun reasonLabel(reason: String?): String = when (reason) {
    "start" -> stringResource(R.string.why_start)
    "change" -> stringResource(R.string.why_change)
    "audit" -> stringResource(R.string.why_audit)
    "fired" -> stringResource(R.string.why_fired)
    "snoozed" -> stringResource(R.string.why_snoozed)
    "wake" -> stringResource(R.string.why_wake)
    "BOOT_COMPLETED", "LOCKED_BOOT_COMPLETED" -> stringResource(R.string.why_boot)
    "MY_PACKAGE_REPLACED" -> stringResource(R.string.why_update)
    "TIME_SET", "TIMEZONE_CHANGED" -> stringResource(R.string.why_clock)
    "SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED" -> stringResource(R.string.why_permission)
    else -> reason.orEmpty()
}

@Composable
private fun stateLabel(s: ReminderState): String = stringResource(
    when (s) {
        ReminderState.PENDING -> R.string.state_pending
        ReminderState.ARMED -> R.string.state_armed
        ReminderState.FIRED -> R.string.state_fired
        ReminderState.SNOOZED -> R.string.state_snoozed
        ReminderState.DISMISSED -> R.string.state_dismissed
        ReminderState.MISSED -> R.string.state_missed
    },
)

@Composable
internal fun Check(title: String, detail: String, verdict: Verdict, onFix: (() -> Unit)?) {
    val (icon, tint) = when (verdict) {
        Verdict.OK -> Icons.Outlined.CheckCircle to MaterialTheme.colorScheme.primary
        Verdict.WARN -> Icons.Outlined.Warning to Color(0xFFB26A00)
        Verdict.BAD -> Icons.Outlined.ErrorOutline to MaterialTheme.colorScheme.error
    }
    WmRow(title = title, subtitle = detail, leading = { Icon(icon, null, tint = tint) }, onClick = onFix)
}
