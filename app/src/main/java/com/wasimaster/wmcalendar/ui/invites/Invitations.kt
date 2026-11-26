package com.wasimaster.wmcalendar.ui.invites

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.engine.Attendee
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.engine.Invites
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.Partstat
import com.wasimaster.wmcalendar.engine.SenderPolicy
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.ics.Itip
import com.wasimaster.wmcalendar.prefs.PrefStore
import com.wasimaster.wmcalendar.settings.Looks
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmcalendar.ui.AppHost
import com.wasimaster.wmcalendar.ui.LocalHost
import com.wasimaster.wmcalendar.ui.editor.timeRange
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Block
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Close
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Mail
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.VerifiedUser
import com.wasimaster.wmsuite.settings.SettingsGroup
import com.wasimaster.wmsuite.settings.WmRow
import com.wasimaster.wmsuite.settings.WmScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.toJavaLocalDate
import kotlinx.datetime.toJavaLocalDateTime
import java.io.File
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Who the person is and whose invitations show, read from accounts and settings. */
object InviteSetup {
    /** The person's addresses: their accounts' and any they listed. */
    fun mine(store: CalendarStore, p: PrefStore): Set<String> =
        (store.accounts.value.map { it.user }.filter { '@' in it } + SenderPolicy.read(p[S.myAddresses])).map(Invites::norm).toSet()

    fun policy(store: CalendarStore, p: PrefStore) = SenderPolicy(
        mine = mine(store, p),
        trusted = SenderPolicy.read(p[S.trustedSenders]),
        blocked = SenderPolicy.read(p[S.blockedSenders]),
        quarantine = p[S.inviteQuarantine],
    )

    fun trust(p: PrefStore, sender: String) {
        p[S.trustedSenders] = SenderPolicy.write(SenderPolicy.read(p[S.trustedSenders]) + Invites.norm(sender))
    }

    fun block(p: PrefStore, sender: String) {
        // As the policy compares it: "mailto:" kept on would never match, nor take the sender off the trusted list.
        val s = Invites.norm(sender)
        p[S.blockedSenders] = SenderPolicy.write(SenderPolicy.read(p[S.blockedSenders]) + s)
        p[S.trustedSenders] = SenderPolicy.write(SenderPolicy.read(p[S.trustedSenders]) - s)
    }

    /**
     * Answers the invitation [masterId] (every occurrence) and offers to undo. Saying yes or
     * maybe also trusts the sender, so later invitations from them are never held back.
     */
    suspend fun answer(host: AppHost, context: Context, masterId: Long, answer: Partstat) {
        val (m, overrides) = host.store.series(masterId) ?: return
        val mine = host.store.senderPolicy.mine
        val changed = (listOf(m) + overrides).map { Invites.respond(it, mine, answer) }
        val word = context.getString(answerLabel(answer))
        // Refused (a calendar gone read-only meanwhile): said, rather than a crash from a scope with no handler.
        val token = try {
            host.store.putAll(changed, context.getString(R.string.invite_answered, m.title.ifBlank { context.getString(R.string.no_title) }, word))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            host.say(e.message ?: e.javaClass.simpleName)
            return
        }
        host.offerUndo(token)
        if (answer != Partstat.DECLINED) m.organizer?.let { trust(host.prefs, it) }
    }

    fun answerLabel(p: Partstat) = when (p) {
        Partstat.ACCEPTED -> R.string.rsvp_yes
        Partstat.TENTATIVE -> R.string.rsvp_maybe
        Partstat.DECLINED -> R.string.rsvp_no
        else -> R.string.rsvp_none
    }

    /**
     * Hands the answer to the mail app, addressed to the organiser, for an invitation that came
     * as a file: no calendar service is there to pass it on. The person sends it themselves.
     */
    fun emailReply(context: Context, item: Item, me: Attendee, answer: Partstat) {
        val organizer = item.organizer ?: return
        val dir = File(context.cacheDir, "shared").apply { mkdirs() }
        val file = File(dir, "reply.ics").apply { writeText(Itip.reply(item, item.uid, me, answer)) }
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
        val subject = context.getString(answerLabel(answer)) + ": " + item.title
        val send = Intent(Intent.ACTION_SEND).setType("text/calendar")
            .putExtra(Intent.EXTRA_EMAIL, arrayOf(organizer))
            .putExtra(Intent.EXTRA_SUBJECT, subject)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(send, context.getString(R.string.invite_email)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** Yes, Maybe and No, with the current answer picked. */
@Composable
fun AnswerChips(current: Partstat?, onAnswer: (Partstat) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (p in listOf(Partstat.ACCEPTED, Partstat.TENTATIVE, Partstat.DECLINED)) {
            FilterChip(current == p, { onAnswer(p) }, { Text(stringResource(InviteSetup.answerLabel(p))) })
        }
    }
}

/**
 * The invitation part of an event's details: who sent it and the person's answer. Shown only
 * for events someone else organises with the person on the guest list.
 */
@Composable
fun InviteBlock(i: Instance, master: Item?) {
    val host = LocalHost.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val mine = host.store.senderPolicy.mine
    val m = master ?: return
    if (i.readOnly || !Invites.isInvite(m, mine)) return
    val me = Invites.self(m, mine) ?: return
    val from = m.attendees.firstOrNull { Invites.norm(it.email) == Invites.norm(m.organizer!!) }?.label ?: m.organizer!!
    val coll = host.store.collections.collectAsState().value.firstOrNull { it.id == m.collectionId }
    var answered by remember(m.id) { mutableStateOf<Partstat?>(null) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)) {
        Text(stringResource(R.string.invite_from, from), style = MaterialTheme.typography.labelLarge)
        Row(Modifier.padding(top = 8.dp)) {
            AnswerChips(me.partstat.takeIf { it != Partstat.NEEDS_ACTION }) { p ->
                answered = p
                scope.launch { InviteSetup.answer(host, context, m.id, p) }
            }
        }
        // A file-only invitation: nothing passes the answer on, so offer the mail app.
        val a = answered
        if (a != null && coll?.source == SourceKind.LOCAL) {
            TextButton(onClick = { InviteSetup.emailReply(context, m, me, a) }) {
                Icon(Icons.Outlined.Mail, null); Text("  " + stringResource(R.string.invite_email_to, m.organizer!!))
            }
        }
    }
}

/**
 * Every unanswered invitation, the held-back ones apart, with who counts as the person and
 * which senders are trusted or blocked.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InvitationsScreen(onBack: () -> Unit) {
    val host = LocalHost.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val p = host.prefs
    val changes = host.store.changes.collectAsState().value
    val list by produceState(emptyList<Pair<Instance, SenderPolicy.Verdict>>(), changes, host.store.senderPolicy) {
        value = withContext(Dispatchers.IO) { host.store.invitations(host.today, host.zone) }
    }
    val use24 = Looks.use24h(context, p)
    val day = remember { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM) }
    WmScreen(title = stringResource(R.string.invites_title), onBack = onBack, route = "invites", icon = { Icon(Icons.Outlined.Mail, null) }) {
        val waiting = list.filter { it.second == SenderPolicy.Verdict.SHOW }.map { it.first }
        val held = list.filter { it.second == SenderPolicy.Verdict.HOLD }.map { it.first }
        @Composable
        fun Invite(i: Instance, isHeld: Boolean) {
            WmRow(
                title = i.title.ifBlank { stringResource(R.string.no_title) },
                subtitle = i.startDay.toJavaLocalDate().format(day) + ", " + timeRange(i, use24) + "\n" + stringResource(R.string.invite_from, i.organizer.orEmpty()),
                supporting = {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        AnswerChips(null) { a -> scope.launch { InviteSetup.answer(host, context, i.masterId, a) } }
                        if (isHeld) {
                            TextButton(onClick = { InviteSetup.trust(p, i.organizer!!) }) { Icon(Icons.Outlined.VerifiedUser, null); Text("  " + stringResource(R.string.invite_trust)) }
                        }
                        TextButton(onClick = {
                            val before = p[S.blockedSenders] to p[S.trustedSenders]
                            InviteSetup.block(p, i.organizer!!)
                            host.sayUndo(context.getString(R.string.invite_blocked, i.organizer)) { p[S.blockedSenders] = before.first; p[S.trustedSenders] = before.second }
                        }) { Icon(Icons.Outlined.Block, null); Text("  " + stringResource(R.string.invite_block)) }
                    }
                },
            )
        }
        SettingsGroup(stringResource(R.string.invites_waiting)) {
            if (waiting.isEmpty()) item { WmRow(title = stringResource(R.string.invites_none)) }
            for (i in waiting) item(i.key.toString()) { Invite(i, false) }
        }
        if (held.isNotEmpty() || p[S.inviteQuarantine]) SettingsGroup(stringResource(R.string.invites_held), info = stringResource(R.string.invites_held_info)) {
            if (held.isEmpty()) item { WmRow(title = stringResource(R.string.invites_none_held)) }
            for (i in held) item(i.key.toString()) { Invite(i, true) }
        }
        AddressList(stringResource(R.string.invites_mine), stringResource(R.string.invites_mine_info), S.myAddresses, fixed = host.store.accounts.collectAsState().value.map { it.user }.filter { '@' in it }.map(Invites::norm).toSet())
        AddressList(stringResource(R.string.invites_trusted), stringResource(R.string.invites_trusted_info), S.trustedSenders)
        AddressList(stringResource(R.string.invites_blocked), stringResource(R.string.invites_blocked_info), S.blockedSenders)
    }
}

/** A list of addresses kept in [setting], each removable, with a field to add one. [fixed] are shown but not removable. */
@Composable
private fun AddressList(title: String, info: String, setting: com.wasimaster.wmcalendar.prefs.Setting<String>, fixed: Set<String> = emptySet()) {
    val host = LocalHost.current
    val context = LocalContext.current
    val p = host.prefs
    val set = SenderPolicy.read(p[setting])
    var adding by remember { mutableStateOf("") }
    SettingsGroup(title, info = info) {
        for (a in fixed.sorted()) item("fixed:$a") { WmRow(title = a, subtitle = stringResource(R.string.invites_from_account)) }
        for (a in set.sorted()) item(a) {
            WmRow(title = a, trailing = {
                IconButton(onClick = {
                    val before = p[setting]
                    p[setting] = SenderPolicy.write(set - a)
                    host.sayUndo(context.getString(R.string.invites_removed, a)) { p[setting] = before }
                }) { Icon(Icons.Outlined.Close, stringResource(R.string.delete)) }
            })
        }
        item("add") {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(adding, { adding = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text(stringResource(R.string.invites_add_hint)) })
                TextButton(enabled = adding.contains('@'), onClick = {
                    p[setting] = SenderPolicy.write(set + adding.trim().lowercase()); adding = ""
                }) { Text(stringResource(R.string.add)) }
            }
        }
    }
}

/**
 * An invitation opened as a file (the .ics attached to an invitation email): what it is, what
 * it changes in the calendar, and the buttons to act on it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InviteFile(message: Itip.Message, onDone: () -> Unit) {
    val host = LocalHost.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val p = host.prefs
    val calendars by host.store.collections.collectAsState()
    val writable = calendars.filter { !it.readOnly && it.holdsEvents }
    val incoming = message.first ?: return
    val one = incoming.master
    val changes = host.store.changes.collectAsState().value
    val found by produceState<Pair<Long, com.wasimaster.wmcalendar.engine.ics.IcsSeries>?>(null, changes) {
        value = withContext(Dispatchers.IO) { host.store.seriesByUid(one.uid) }
    }
    // The series split off this one by an earlier change to "this and every later" occurrence.
    val splits by produceState(emptyList<com.wasimaster.wmcalendar.engine.ics.IcsSeries>(), found) {
        val head = found?.second
        value = if (head == null) emptyList() else withContext(Dispatchers.IO) { Itip.family(head) { host.store.seriesByUid(it)?.second }.drop(1) }
    }
    val outcome = remember(found, splits, message) { Itip.outcome(message, found?.second, splits) }
    var target by remember { mutableStateOf(writable.firstOrNull { it.id.toString() == p[S.defaultCalendar] }?.id ?: writable.firstOrNull()?.id) }
    var sent by remember { mutableStateOf<Pair<Item, Partstat>?>(null) }
    val mine = InviteSetup.mine(host.store, p)
    val me = Invites.self(one, mine)
    val use24 = Looks.use24h(context, p)
    val day = remember { DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT) }
    val from = one.organizer?.let { o -> one.attendees.firstOrNull { Invites.norm(it.email) == Invites.norm(o) }?.label ?: o }

    SettingsGroup(one.title.ifBlank { stringResource(R.string.no_title) }) {
        item("what") {
            WmRow(
                title = when (outcome) {
                    is com.wasimaster.wmcalendar.engine.ics.ItipOutcome.New -> stringResource(R.string.invite_new, from.orEmpty())
                    is com.wasimaster.wmcalendar.engine.ics.ItipOutcome.Update -> stringResource(R.string.invite_update, outcome.changes.joinToString(", ") { context.getString(changeLabel(it)) }.ifEmpty { context.getString(R.string.invite_change_details) })
                    com.wasimaster.wmcalendar.engine.ics.ItipOutcome.Current -> stringResource(R.string.invite_current)
                    is com.wasimaster.wmcalendar.engine.ics.ItipOutcome.Cancel -> stringResource(R.string.invite_cancelled, from.orEmpty())
                    is com.wasimaster.wmcalendar.engine.ics.ItipOutcome.Reply -> stringResource(R.string.invite_reply, outcome.email, stringResource(InviteSetup.answerLabel(outcome.answer)))
                    is com.wasimaster.wmcalendar.engine.ics.ItipOutcome.Unsupported -> stringResource(R.string.invite_unsupported, outcome.method)
                },
                subtitle = listOfNotNull(
                    one.start.local.toJavaLocalDateTime().format(day),
                    one.location.takeIf { it.isNotBlank() },
                    one.attendees.takeIf { it.isNotEmpty() }?.joinToString(", ") { it.label },
                ).joinToString("\n"),
            )
        }
    }

    fun answerAndSave(answer: Partstat?) {
        val coll = target ?: return
        val new = outcome as? com.wasimaster.wmcalendar.engine.ics.ItipOutcome.New ?: return
        val all = (listOf(new.series) + new.splits).map { series ->
            if (answer == null) series else com.wasimaster.wmcalendar.engine.ics.IcsSeries(Invites.respond(series.master, mine, answer), series.overrides.map { Invites.respond(it, mine, answer) })
        }
        val answered = all.first()
        scope.launch {
            val token = try {
                host.store.import(coll, all, com.wasimaster.wmcalendar.engine.ics.ImportMode.REPLACE, context.getString(R.string.invite_added, one.title), actor = "you").second
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                host.say(e.message ?: e.javaClass.simpleName)
                return@launch
            }
            token?.let(host::offerUndo)
            if (answer != null && answer != Partstat.DECLINED) one.organizer?.let { InviteSetup.trust(p, it) }
            if (answer != null) sent = answered.master to answer
        }
    }

    when (outcome) {
        is com.wasimaster.wmcalendar.engine.ics.ItipOutcome.New -> SettingsGroup(stringResource(R.string.invite_add_to)) {
            item("cal") {
                FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (c in writable) FilterChip(target == c.id, { target = c.id }, { Text(c.title) })
                }
            }
            item("answer") {
                Column(Modifier.padding(16.dp)) {
                    val s = sent
                    if (me == null) {
                        // None of the guests is known to be the person: let them say which one they are.
                        Text(stringResource(R.string.invite_which_me), style = MaterialTheme.typography.bodyMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (a in one.attendees.filter { Invites.norm(it.email) != one.organizer?.let(Invites::norm) }) FilterChip(false, {
                                p[S.myAddresses] = SenderPolicy.write(SenderPolicy.read(p[S.myAddresses]) + Invites.norm(a.email))
                            }, { Text(a.label) })
                        }
                        TextButton(onClick = { answerAndSave(null) }, enabled = target != null) { Text(stringResource(R.string.invite_add_only)) }
                    } else if (s == null) {
                        AnswerChips(null) { answerAndSave(it) }
                        TextButton(onClick = { answerAndSave(null) }, enabled = target != null) { Text(stringResource(R.string.invite_add_only)) }
                    } else {
                        Text(stringResource(R.string.invite_saved, stringResource(InviteSetup.answerLabel(s.second))))
                        if (one.organizer != null) TextButton(onClick = { InviteSetup.emailReply(context, s.first, Invites.self(s.first, mine) ?: me, s.second) }) {
                            Icon(Icons.Outlined.Mail, null); Text("  " + stringResource(R.string.invite_email_to, one.organizer!!))
                        }
                        TextButton(onClick = onDone) { Text(stringResource(R.string.done)) }
                    }
                }
            }
        }
        is com.wasimaster.wmcalendar.engine.ics.ItipOutcome.Update -> SettingsGroup(null) {
            item("apply") {
                Row(Modifier.padding(16.dp)) {
                    TextButton(onClick = {
                        val (coll, _) = found ?: return@TextButton
                        scope.launch {
                            // A change from one occurrence on splits the series; a whole new copy replaces what split off before.
                            if (write(host, coll, listOf(outcome.series) + outcome.splits, splits.filter { it.uid in outcome.removed }, context.getString(R.string.invite_updated, one.title))) onDone()
                        }
                    }) { Text(stringResource(R.string.invite_apply)) }
                }
            }
        }
        is com.wasimaster.wmcalendar.engine.ics.ItipOutcome.Cancel -> if (found != null) SettingsGroup(null) {
            item("remove") {
                TextButton(modifier = Modifier.padding(16.dp), onClick = {
                    val (coll, s) = found ?: return@TextButton
                    scope.launch {
                        // Every occurrence (each matched in the series' own clock, whatever zone the organiser wrote it in),
                        // and from a "this and every later one" the rest of the series, written as one change: one Undo,
                        // here or from the history, brings it all back.
                        val w = Itip.cancelled(s, outcome, splits)
                        if (write(host, coll, w.put, (listOf(s) + splits).filter { it.uid in w.removed }, context.getString(R.string.invite_cancelled, from.orEmpty()))) onDone()
                    }
                }) { Text(stringResource(R.string.invite_remove)) }
            }
        }
        is com.wasimaster.wmcalendar.engine.ics.ItipOutcome.Reply -> if (found != null) SettingsGroup(null) {
            item("reply") {
                val applied = stringResource(R.string.invite_reply_applied, outcome.email)
                TextButton(modifier = Modifier.padding(16.dp), onClick = {
                    val (coll, s) = found ?: return@TextButton
                    // RFC 5545 names an occurrence by its moment, not its wall time: an id written in the
                    // organiser's zone or in UTC is matched in the series' own clock (by date for whole days).
                    // An answer for one occurrence with no copy of its own gets one, not the whole series.
                    val put = Itip.replied(s, outcome, splits)
                    scope.launch {
                        if (write(host, coll, put, emptyList(), applied)) onDone()
                    }
                }) { Text(stringResource(R.string.invite_reply_apply)) }
            }
        }
        else -> Unit
    }
}

/**
 * Writes [put] into [coll] (each series over the one with its UID) and deletes [removed], as one
 * change: one Undo, from the snackbar or the "Undo last change" menu, takes all of it back.
 */
private suspend fun write(host: AppHost, coll: Long, put: List<com.wasimaster.wmcalendar.engine.ics.IcsSeries>, removed: List<com.wasimaster.wmcalendar.engine.ics.IcsSeries>, label: String): Boolean {
    if (put.isEmpty() && removed.isEmpty()) return true
    // Refused (a calendar gone read-only, a full disk): said, and the screen stays, rather than a crash from a scope with no handler.
    return try {
        host.store.import(coll, put, com.wasimaster.wmcalendar.engine.ics.ImportMode.REPLACE, label, actor = "you", remove = removed.map { it.master.id }).second?.let(host::offerUndo)
        true
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        host.say(e.message ?: e.javaClass.simpleName)
        false
    }
}

private fun changeLabel(c: com.wasimaster.wmcalendar.engine.ics.InviteChange) = when (c) {
    com.wasimaster.wmcalendar.engine.ics.InviteChange.TIME -> R.string.invite_change_time
    com.wasimaster.wmcalendar.engine.ics.InviteChange.PLACE -> R.string.invite_change_place
    com.wasimaster.wmcalendar.engine.ics.InviteChange.TITLE -> R.string.invite_change_title
    com.wasimaster.wmcalendar.engine.ics.InviteChange.REPEAT -> R.string.invite_change_repeat
    com.wasimaster.wmcalendar.engine.ics.InviteChange.NOTES -> R.string.invite_change_notes
    com.wasimaster.wmcalendar.engine.ics.InviteChange.GUESTS -> R.string.invite_change_guests
}
