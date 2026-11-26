package com.wasimaster.wmcalendar.ui.calendar

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.engine.EditScope
import com.wasimaster.wmcalendar.engine.Expansion
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.Meetings
import com.wasimaster.wmcalendar.engine.Partstat
import com.wasimaster.wmcalendar.engine.SeriesPatterns
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmcalendar.settings.Looks
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmcalendar.ui.LocalHost
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Dialpad
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Public
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Videocam
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.wasimaster.wmsuite.time.offsetSecondsIn
import kotlinx.datetime.toJavaDayOfWeek
import kotlinx.datetime.toJavaZoneId
import kotlin.time.toJavaInstant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle

/** Join and Dial in, read out of the event's link, place and notes. */
@Composable
fun MeetingButtons(item: Item?) {
    val host = LocalHost.current
    val context = LocalContext.current
    if (item == null || !host.prefs[S.joinButtons]) return
    val way = remember(item.url, item.location, item.description) { Meetings.find(item) }
    if (!way.found) return
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        way.join?.let { link ->
            AssistChip(
                onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) } },
                label = { Text(way.service?.let { stringResource(R.string.join_service, it) } ?: stringResource(R.string.join_plain)) },
                leadingIcon = { Icon(Icons.Outlined.Videocam, null, Modifier.size(18.dp)) },
            )
        }
        way.dial?.let { tel ->
            AssistChip(
                onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse(tel))) } },
                label = { Text(way.pin?.let { stringResource(R.string.dial_in_code, it) } ?: stringResource(R.string.dial_in)) },
                leadingIcon = { Icon(Icons.Outlined.Dialpad, null, Modifier.size(18.dp)) },
            )
        }
    }
}

/**
 * The time where the event was set, when that is another zone: "10:00 in Europe/London".
 * When the time falls in the person's night, it says so.
 */
@Composable
fun ZoneLine(i: Instance, item: Item?) {
    val host = LocalHost.current
    val context = LocalContext.current
    val p = host.prefs
    if (!p[S.inviteZones] || i.allDay) return
    val start = item?.start as? TimeSpec.Zoned ?: return
    if (i.start.offsetSecondsIn(start.zone) == i.start.offsetSecondsIn(host.zone)) return
    val use24 = Looks.use24h(context, p)
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val fmt = DateTimeFormatter.ofPattern(if (use24) "HH:mm" else "h:mm a", locale)
    val there = ZonedDateTime.ofInstant(i.start.toJavaInstant(), start.zone.toJavaZoneId())
    val here = ZonedDateTime.ofInstant(i.start.toJavaInstant(), host.zone.toJavaZoneId())
    val dayNote = if (there.toLocalDate() != here.toLocalDate()) " (" + there.dayOfWeek.getDisplayName(TextStyle.SHORT, locale) + ")" else ""
    val minute = here.hour * 60 + here.minute
    val night = if (p[S.nightFrom] > p[S.nightTo]) minute >= p[S.nightFrom] || minute < p[S.nightTo] else minute in p[S.nightFrom] until p[S.nightTo]
    Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)) {
        Icon(Icons.Outlined.Public, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.padding(start = 16.dp)) {
            Text(stringResource(R.string.zone_theirs, there.format(fmt) + dayNote, start.zone.id.replace('_', ' ')), style = MaterialTheme.typography.bodyMedium)
            if (night) Text(stringResource(R.string.zone_night, here.format(fmt)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

/**
 * What the series has turned into: moved to the same other slot most weeks, or skipped every
 * time. Each comes with the one change that follows from it.
 */
@android.annotation.SuppressLint("StateFlowValueCalledInComposition") // Item.isRecurring is a plain property, not a StateFlow.
@Composable
fun SeriesHints(i: Instance, master: Item?, onDone: () -> Unit) {
    val host = LocalHost.current
    val context = LocalContext.current
    val p = host.prefs
    if (master == null || !master.isRecurring || i.readOnly) return
    val changed = host.store.changes.collectAsState().value
    val hints by produceState<Pair<SeriesPatterns.Drift?, Int?>>(null to null, master.id, changed, p[S.driftHints], p[S.skipHints], p[S.skipRun]) {
        value = withContext(Dispatchers.IO) {
            val (m, o) = host.store.seriesNowOf(master.id) ?: return@withContext null to null
            val now = host.now
            val drift = if (p[S.driftHints]) SeriesPatterns.drift(m, o, now) else null
            val skipped = if (p[S.skipHints]) SeriesPatterns.skipped(m, o, host.store.senderPolicy.mine, now)?.takeIf { it >= p[S.skipRun] } else null
            drift to skipped
        }
    }
    val (drift, skipped) = hints
    if (drift == null && skipped == null) return
    val use24 = Looks.use24h(context, p)
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    Surface(color = MaterialTheme.colorScheme.tertiaryContainer, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Column(Modifier.padding(start = 16.dp, top = 10.dp, end = 8.dp, bottom = 4.dp)) {
            drift?.let { d ->
                val day = d.day.toJavaDayOfWeek().getDisplayName(TextStyle.FULL, locale)
                val time = com.wasimaster.wmcalendar.ui.grids.clock(d.time.hour * 60 + d.time.minute, use24)
                Text(stringResource(R.string.drift_line, day, time, d.moved, d.of), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onTertiaryContainer)
                TextButton(onClick = {
                    host.scope.launch {
                        // From the next meeting on; the past stays as it happened. A series that has ended
                        // or gone meanwhile has no next meeting: nothing to change, rather than a crash.
                        val (m, next) = withContext(Dispatchers.IO) {
                            val m = host.store.seriesNowOf(master.id)?.first ?: return@withContext null
                            Expansion.recurrenceSet(m).occurrences(host.now).firstOrNull()?.let { m to it }
                        } ?: return@launch
                        val edited = SeriesPatterns.applyDrift(m, next, d, Looks.firstDay(p))
                        // The series may have gone or turned read-only meanwhile: no crash from the app's scope.
                        runCatching { host.store.edit(m.id, next, edited, EditScope.FOLLOWING, "you") }.getOrNull()?.let(host::offerUndo)
                    }
                    onDone()
                }) { Text(stringResource(R.string.drift_apply)) }
            }
            skipped?.let { n ->
                Text(stringResource(R.string.skip_line, n), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onTertiaryContainer)
                TextButton(onClick = {
                    host.scope.launch { com.wasimaster.wmcalendar.ui.invites.InviteSetup.answer(host, context, master.id, Partstat.DECLINED) }
                    onDone()
                }) { Text(stringResource(R.string.skip_decline)) }
            }
        }
    }
}
