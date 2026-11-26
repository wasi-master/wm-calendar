package com.wasimaster.wmcalendar.shared.ui.health

import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import com.wasimaster.wmcalendar.engine.ReminderRecord
import com.wasimaster.wmcalendar.engine.ReminderState
import com.wasimaster.wmcalendar.engine.platform.IoDispatcher
import com.wasimaster.wmcalendar.shared.LocalGraph
import com.wasimaster.wmcalendar.shared.LocalPrefs
import com.wasimaster.wmcalendar.shared.S
import com.wasimaster.wmcalendar.shared.reminders.ReminderService
import com.wasimaster.wmcalendar.shared.ui.common.Fmt
import com.wasimaster.wmcalendar.shared.ui.settings.ActionRow
import com.wasimaster.wmcalendar.shared.ui.settings.SettingsGroup
import com.wasimaster.wmcalendar.shared.ui.settings.WmRow
import com.wasimaster.wmcalendar.shared.ui.settings.WmScreen
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.CheckCircle
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.ErrorOutline
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Warning
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.toLocalDateTime
import kotlin.math.roundToLong
import kotlin.time.Instant

/**
 * Reminder Health: what can stop a reminder here, each with its fix; a real test reminder;
 * and the record of what rang and how late.
 */
@Composable
fun HealthScreen(onBack: () -> Unit) {
    val graph = LocalGraph.current
    val host = graph.host
    val p = LocalPrefs.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableIntStateOf(0) }
    // Null until known: a browser is asked only after a click.
    var allowed by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) { if (Probes.canAskUnprompted(host)) allowed = Probes.notificationsAllowed(host) }
    val test by ReminderService.testResult.collectAsState()
    val lastPlan by ReminderService.lastPlan.collectAsState()
    val testPending = test != null && test?.rangAt == null
    // While a test is on its way, look again every second, so its result shows the moment it rings;
    // otherwise every half minute, for the lists below.
    LaunchedEffect(testPending) {
        while (true) {
            delay(if (testPending) 1000 else 30_000)
            tick++
        }
    }
    val records by produceState(emptyList<ReminderRecord>() to emptyList<ReminderRecord>(), tick, test, lastPlan) {
        value = runCatching { withContext(IoDispatcher) { graph.store.ledger.upcoming(8) to graph.store.ledger.log(30) } }.getOrDefault(value)
    }
    val zone by graph.zone.collectAsState()
    fun at(i: Instant) = Fmt.dayTime(i.toLocalDateTime(zone))

    WmScreen(title = "Reminder Health", onBack = onBack) {
        SettingsGroup(if (Probes.ringsOnlyWhileOpen(host)) "This browser" else "This computer") {
            item {
                val a = allowed
                Check(
                    "Notifications",
                    when (a) {
                        true -> "Allowed"
                        false -> "Turned off. No reminder can show. Click to allow, or allow them in the browser’s or system’s settings."
                        null -> "Click to check, and to allow them if they are not yet"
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
            } else item {
                Check("While the app runs", "Reminders ring while WM Calendar is running, in its window or the tray.", Verdict.OK, null)
            }
        }

        SettingsGroup("Test") {
            item {
                ActionRow(
                    "Send a test reminder",
                    subtitle = "Rings in 30 seconds through the same path as real reminders.",
                    action = "Send",
                    enabled = !testPending,
                ) {
                    ReminderService.test(graph, 30)
                    tick++
                }
            }
            item {
                val result = test
                val late = result?.let { r -> r.rangAt?.let { rang -> (rang - r.dueAt).inWholeMilliseconds.coerceAtLeast(0) } }
                val text = when {
                    result == null -> "No test run yet"
                    late == null -> "Waiting for it to ring…"
                    late < 5_000 -> "On time: ${tenths(late)} s after it was due (${at(result.rangAt!!)})"
                    else -> "${(late / 1000.0).roundToLong()} s late (${at(result.rangAt!!)}). Check the items above."
                }
                val verdict = when {
                    late == null -> null
                    late < 5_000 -> Verdict.OK
                    late < 60_000 -> Verdict.WARN
                    else -> Verdict.BAD
                }
                if (verdict == null) WmRow(title = "Last test", subtitle = text)
                else Check("Last test", text, verdict, null)
            }
        }

        SettingsGroup("Reminders set") {
            item {
                val plan = lastPlan
                WmRow(title = "Last planned", subtitle = plan?.let { at(it.first) + " · " + reasonLabel(it.second) } ?: "Not yet")
            }
            item {
                val n = ReminderService.queued()
                WmRow(title = "Waiting to ring", subtitle = if (n == 1) "1 reminder is set to ring while the app is open" else "$n reminders are set to ring while the app is open")
            }
            if (p[S.alertLevel] == "FULLSCREEN") item {
                Check("Full screen alarms", "Off the phone a full screen alarm rings as an urgent notification that stays until answered.", Verdict.WARN, null)
            }
            if (records.first.isEmpty()) item { WmRow(title = "Next reminders", subtitle = "None in the next 8 days") }
            for (r in records.first) item(key = "u" + r.key) {
                WmRow(title = r.title.ifBlank { "(No title)" }, subtitle = at(r.snoozeUntil ?: r.fireAt) + " · " + stateLabel(r.state))
            }
        }

        if (records.second.isNotEmpty()) SettingsGroup("What rang") {
            for (r in records.second) item(key = "l" + r.key) {
                val late = r.latencyMs ?: 0
                val detail = at(r.fireAt) + " · " + stateLabel(r.state) + if (r.state == ReminderState.FIRED && late >= 5_000) " · ${late / 1000} s late" else ""
                Check(
                    r.title.ifBlank { "(No title)" }, detail,
                    when {
                        r.state == ReminderState.MISSED -> Verdict.BAD
                        late >= 60_000 -> Verdict.WARN
                        else -> Verdict.OK
                    },
                    null,
                )
            }
        }
    }
}

/** "1.2" seconds from milliseconds: one decimal, which common Kotlin has no format string for. */
private fun tenths(ms: Long): String {
    val t = (ms + 50) / 100
    return "${t / 10}.${t % 10}"
}

/** Why the reminders were last planned, from the word the planner gave. */
private fun reasonLabel(reason: String?): String = when (reason) {
    "start" -> "when the app started"
    "change" -> "after a change to events"
    "settings" -> "after a setting changed"
    "timer", "wake" -> "when the last set ran out"
    "fired" -> "after a reminder rang"
    "snoozed" -> "after a snooze"
    "zone" -> "after the time zone changed"
    else -> reason.orEmpty()
}

private fun stateLabel(s: ReminderState): String = when (s) {
    ReminderState.PENDING -> "Planned"
    ReminderState.ARMED -> "Set"
    ReminderState.FIRED -> "Rang"
    ReminderState.SNOOZED -> "Snoozed"
    ReminderState.DISMISSED -> "Dismissed"
    ReminderState.MISSED -> "Missed"
}

/** A row with what was found and a mark for how well it is; a click runs [onFix] where there is one. */
@Composable
internal fun Check(title: String, detail: String, verdict: Verdict, onFix: (() -> Unit)?) {
    val (icon, tint) = when (verdict) {
        Verdict.OK -> Icons.Outlined.CheckCircle to MaterialTheme.colorScheme.primary
        Verdict.WARN -> Icons.Outlined.Warning to Color(0xFFB26A00)
        Verdict.BAD -> Icons.Outlined.ErrorOutline to MaterialTheme.colorScheme.error
    }
    WmRow(title = title, subtitle = detail, leading = { Icon(icon, contentDescription = null, tint = tint) }, onClick = onFix)
}
