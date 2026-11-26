package com.wasimaster.wmcalendar.ui.insights

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.engine.Availability
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.settings.Looks
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmcalendar.ui.LocalHost
import com.wasimaster.wmcalendar.ui.settings.ZonePicker
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Event
import com.wasimaster.wmsuite.settings.SettingsGroup
import com.wasimaster.wmsuite.settings.WmRow
import com.wasimaster.wmsuite.settings.WmScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toJavaLocalDate
import kotlinx.datetime.toJavaLocalTime
import kotlinx.datetime.toJavaZoneId
import kotlin.time.Duration
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The person's free times over the next days, written out to paste into a message: in the
 * other person's time zone when it differs, with the person's own beside it. No booking page,
 * no server; the text is all that leaves.
 */
@Composable
fun FreeScreen(onBack: () -> Unit) {
    val host = LocalHost.current
    val p = host.prefs
    val context = LocalContext.current
    val res = androidx.compose.ui.platform.LocalResources.current
    var picking by remember { mutableStateOf(false) }
    val theirs = p[S.freeZone].takeIf { it.isNotEmpty() }?.let { runCatching { TimeZone.of(it) }.getOrNull() } ?: host.zone
    val changed = host.store.changes.collectAsState().value
    val daysOff = Looks.weekend(p)
    // Keyed on all it reads: a new zone or weekend, and the minute moving on past a slot's start, give new times.
    val slots by produceState(emptyList<Availability.Slot>(), changed, p[S.freeDays], p[S.freeLength], p[S.workStart], p[S.workEnd], host.now, host.zone, daysOff) {
        value = withContext(Dispatchers.IO) {
            val days = p[S.freeDays].coerceAtLeast(1)
            // One query for the whole span; Planner.gaps keeps only what falls inside each day's hours.
            val all = host.store.queryInstances(DayRange(host.today, host.today.plusDays(days - 1L)), host.zone)
            Availability.free(
                busy = { d -> all.filter { it.startLocal.toLocalDate() <= d } },
                from = host.today, days = p[S.freeDays], workStart = p[S.workStart], workEnd = p[S.workEnd],
                min = Duration.ofMinutes(p[S.freeLength].toLong()), now = host.now, zone = host.zone, daysOff = daysOff,
            )
        }
    }
    val text = freeText(res, slots, theirs, host.zone, Looks.use24h(context, p))
    WmScreen(title = stringResource(R.string.free_title), onBack = onBack, route = "free", icon = { Icon(Icons.Outlined.Event, null) }) {
        SettingsGroup(stringResource(R.string.g_free)) {
            item("zone") {
                WmRow(title = stringResource(R.string.s_free_zone), subtitle = if (theirs == host.zone) stringResource(R.string.free_mine) else theirs.id, onClick = { picking = true })
            }
            item("text") {
                SelectionContainer {
                    Text(
                        if (slots.isEmpty()) stringResource(R.string.free_none) else text,
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            item("buttons") {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(enabled = slots.isNotEmpty(), onClick = {
                        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(res.getString(R.string.free_title), text))
                        host.say(res.getString(R.string.free_copied))
                    }) { Text(stringResource(R.string.free_copy)) }
                    Button(enabled = slots.isNotEmpty(), onClick = {
                        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                        context.startActivity(Intent.createChooser(send, res.getString(R.string.free_share)))
                    }) { Text(stringResource(R.string.free_share)) }
                }
            }
        }
    }
    if (picking) ZonePicker(stringResource(R.string.s_free_zone), withNone = true, onPick = { p[S.freeZone] = it.orEmpty(); picking = false }, onDismiss = { picking = false })
}

/** "Tue 25 Nov: 11:00–13:00, 14:00–17:00", one line a day, in [theirs]; the person's own times in brackets when it differs. */
fun freeText(context: android.content.res.Resources, slots: List<Availability.Slot>, theirs: TimeZone, mine: TimeZone, use24: Boolean): String {
    val day = DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault())
    val time = DateTimeFormatter.ofPattern(if (use24) "HH:mm" else "h:mm a", Locale.getDefault())
    fun hm(z: ZonedDateTime) = z.toLocalTime().toJavaLocalTime().format(time)
    val other = theirs.toJavaZoneId().rules != mine.toJavaZoneId().rules
    val lines = slots.map { Availability.inZone(it, theirs) to it }.groupBy { it.first.start.toLocalDate() }.map { (d, list) ->
        d.toJavaLocalDate().format(day) + ": " + list.joinToString(", ") { (t, m) ->
            hm(t.start) + "–" + hm(t.end) + if (other) " (" + hm(m.start) + "–" + hm(m.end) + ")" else ""
        }
    }
    val zoneName = theirs.toJavaZoneId().getDisplayName(java.time.format.TextStyle.FULL, Locale.getDefault())
    return context.getString(R.string.free_intro, zoneName) + "\n" + lines.joinToString("\n")
}
