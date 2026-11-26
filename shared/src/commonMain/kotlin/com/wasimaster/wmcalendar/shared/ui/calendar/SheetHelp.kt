package com.wasimaster.wmcalendar.shared.ui.calendar

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.engine.EditScope
import com.wasimaster.wmcalendar.engine.Expansion
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.engine.Invites
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.Meetings
import com.wasimaster.wmcalendar.engine.Partstat
import com.wasimaster.wmcalendar.engine.SenderPolicy
import com.wasimaster.wmcalendar.engine.SeriesPatterns
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmcalendar.engine.platform.IoDispatcher
import com.wasimaster.wmcalendar.shared.LocalHost
import com.wasimaster.wmcalendar.shared.Looks
import com.wasimaster.wmcalendar.shared.Prefs
import com.wasimaster.wmcalendar.shared.S
import com.wasimaster.wmcalendar.shared.ui.common.words
import com.wasimaster.wmcalendar.shared.ui.grids.clock
import com.wasimaster.wmcalendar.shared.ui.invites.InviteSetup
import com.wasimaster.wmsuite.platform.dayName
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Dialpad
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Mail
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Public
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Videocam
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.offsetAt
import kotlinx.datetime.toLocalDateTime

/** Join and Dial in, read out of the event's link, place and notes. Each opens in the person's own apps. */
@Composable
internal fun MeetingButtons(item: Item?) {
    val host = rememberCal()
    val platform = LocalHost.current
    if (item == null || !host.prefs[S.joinButtons]) return
    val way = remember(item.url, item.location, item.description) { Meetings.find(item) }
    if (!way.found) return
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        way.join?.let { link ->
            AssistChip(
                onClick = { platform.openUrl(link) },
                label = { Text(way.service?.let { "Join $it" } ?: "Join") },
                leadingIcon = { Icon(Icons.Outlined.Videocam, null, Modifier.size(18.dp)) },
            )
        }
        way.dial?.let { tel ->
            AssistChip(
                onClick = { platform.openUrl(tel) },
                label = { Text(way.pin?.let { "Dial in, code $it" } ?: "Dial in") },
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
internal fun ZoneLine(i: Instance, item: Item?) {
    val host = rememberCal()
    val p = host.prefs
    if (!p[S.inviteZones] || i.allDay) return
    val start = item?.start as? TimeSpec.Zoned ?: return
    if (start.zone.offsetAt(i.start) == host.zone.offsetAt(i.start)) return
    val use24 = Looks.use24h(p)
    val there = i.start.toLocalDateTime(start.zone)
    val here = i.start.toLocalDateTime(host.zone)
    val dayNote = if (there.date != here.date) " (" + dayName(there.dayOfWeek, short = true) + ")" else ""
    val minute = here.hour * 60 + here.minute
    val night = if (p[S.nightFrom] > p[S.nightTo]) minute >= p[S.nightFrom] || minute < p[S.nightTo] else minute in p[S.nightFrom] until p[S.nightTo]
    Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)) {
        Icon(Icons.Outlined.Public, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.padding(start = 16.dp)) {
            Text(clock(there.hour * 60 + there.minute, use24) + dayNote + " in " + start.zone.id.replace('_', ' '), style = MaterialTheme.typography.bodyMedium)
            if (night) Text("That is ${clock(minute, use24)} for you, in your night", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

/**
 * What the series has turned into: moved to the same other slot most weeks, or skipped every
 * time. Each comes with the one change that follows from it.
 */
@Composable
internal fun SeriesHints(i: Instance, master: Item?, onDone: () -> Unit) {
    val host = rememberCal()
    val p = host.prefs
    if (master == null || !master.isRecurring || i.readOnly) return
    val changed = host.store.changes.collectAsState().value
    val driftOn = p[S.driftHints]
    val skipOn = p[S.skipHints]
    val skipRun = p[S.skipRun]
    val hints by produceState<Pair<SeriesPatterns.Drift?, Int?>>(null to null, master.id, changed, driftOn, skipOn, skipRun) {
        value = withContext(IoDispatcher) {
            val (m, o) = host.store.seriesNowOf(master.id) ?: return@withContext null to null
            val now = host.now
            val drift = if (driftOn) runCatching { SeriesPatterns.drift(m, o, now) }.getOrNull() else null
            val skipped = if (skipOn) runCatching { SeriesPatterns.skipped(m, o, host.store.senderPolicy.mine, now) }.getOrNull()?.takeIf { it >= skipRun } else null
            drift to skipped
        }
    }
    val (drift, skipped) = hints
    if (drift == null && skipped == null) return
    val use24 = Looks.use24h(p)
    Surface(color = MaterialTheme.colorScheme.tertiaryContainer, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Column(Modifier.padding(start = 16.dp, top = 10.dp, end = 8.dp, bottom = 4.dp)) {
            drift?.let { d ->
                val time = clock(d.time.hour * 60 + d.time.minute, use24)
                Text("Moved to ${dayName(d.day)} $time in ${d.moved} of the last ${d.of} weeks", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onTertiaryContainer)
                TextButton(onClick = {
                    host.scope.launch {
                        // From the next meeting on; the past stays as it happened. A series that has ended
                        // or gone meanwhile has no next meeting: nothing to change, rather than a crash.
                        val (m, next) = withContext(IoDispatcher) {
                            val m = host.store.seriesNowOf(master.id)?.first ?: return@withContext null
                            Expansion.recurrenceSet(m).occurrences(host.now).firstOrNull()?.let { m to it }
                        } ?: return@launch
                        val edited = SeriesPatterns.applyDrift(m, next, d, Looks.firstDay(p))
                        // The series may have gone or turned read-only meanwhile: said, not a crash from the app's scope.
                        try {
                            host.offerUndo(host.store.edit(m.id, next, edited, EditScope.FOLLOWING, "you"))
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            host.say(e.words())
                        }
                    }
                    onDone()
                }) { Text("Move the series there") }
            }
            skipped?.let { n ->
                Text("You declined or did not answer the last $n", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onTertiaryContainer)
                TextButton(onClick = {
                    host.scope.launch { answerInvite(host, master.id, Partstat.DECLINED) }
                    onDone()
                }) { Text("Decline the rest") }
            }
        }
    }
}

/** "Yes", "Maybe", "No": an answer to an invitation in words. */
internal fun answerLabel(p: Partstat) = when (p) {
    Partstat.ACCEPTED -> "Yes"
    Partstat.TENTATIVE -> "Maybe"
    Partstat.DECLINED -> "No"
    else -> "No answer"
}

/** Keeps [sender] among those whose invitations always show. */
private fun trust(p: Prefs, sender: String) {
    p[S.trustedSenders] = SenderPolicy.write(SenderPolicy.read(p[S.trustedSenders]) + Invites.norm(sender))
}

/**
 * Answers the invitation [masterId] (every occurrence) and offers to undo. Saying yes or maybe
 * to someone also trusts them, so their next invitation is not held back.
 */
internal suspend fun answerInvite(host: Cal, masterId: Long, answer: Partstat) {
    val (m, overrides) = host.store.series(masterId) ?: return
    val mine = host.store.senderPolicy.mine
    val changed = (listOf(m) + overrides).map { Invites.respond(it, mine, answer) }
    val token = try {
        host.store.putAll(changed, "Answered “${m.title.ifBlank { "(No title)" }}”: ${answerLabel(answer)}")
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        host.say(e.words())
        return
    }
    host.offerUndo(token)
    if (answer != Partstat.DECLINED) m.organizer?.let { trust(host.prefs, it) }
}

/**
 * The invitation part of an event's details: who sent it and the person's answer. Shown only
 * for events someone else organises with the person on the guest list. An invitation that came
 * as a file has nothing to pass the answer on, so it offers a mail to the organiser.
 */
@Composable
internal fun InviteBlock(i: Instance, master: Item?) {
    val host = rememberCal()
    val platform = LocalHost.current
    val mine = host.store.senderPolicy.mine
    val m = master ?: return
    if (i.readOnly || !Invites.isInvite(m, mine)) return
    val me = Invites.self(m, mine) ?: return
    val organizer = m.organizer ?: return
    val from = m.attendees.firstOrNull { Invites.norm(it.email) == Invites.norm(organizer) }?.label ?: organizer
    val coll = host.store.collections.collectAsState().value.firstOrNull { it.id == m.collectionId }
    var answered by remember(m.id) { mutableStateOf<Partstat?>(null) }
    val current = answered ?: me.partstat.takeIf { it != Partstat.NEEDS_ACTION }
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)) {
        Text("From $from", style = MaterialTheme.typography.labelLarge)
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (a in listOf(Partstat.ACCEPTED, Partstat.TENTATIVE, Partstat.DECLINED)) {
                FilterChip(current == a, {
                    answered = a
                    host.scope.launch { answerInvite(host, m.id, a) }
                }, { Text(answerLabel(a)) })
            }
        }
        val a = answered
        if (a != null && coll?.source == SourceKind.LOCAL) {
            // As the phone does: the reply file is saved for the person to attach, then a mail to the organiser opens.
            TextButton(onClick = { host.scope.launch { runCatching { InviteSetup.emailReply(platform, m, me, a) } } }) {
                Icon(Icons.Outlined.Mail, null)
                Text("  Email ${Invites.norm(organizer)}")
            }
        }
    }
}
