@file:OptIn(ExperimentalLayoutApi::class)

package com.wasimaster.wmcalendar.shared.ui.invites

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.engine.Attendee
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.engine.Invites
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.Partstat
import com.wasimaster.wmcalendar.engine.SenderPolicy
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.ics.IcsSeries
import com.wasimaster.wmcalendar.engine.ics.ImportMode
import com.wasimaster.wmcalendar.engine.ics.InviteChange
import com.wasimaster.wmcalendar.engine.ics.Itip
import com.wasimaster.wmcalendar.engine.ics.ItipOutcome
import com.wasimaster.wmcalendar.engine.platform.IoDispatcher
import com.wasimaster.wmcalendar.shared.AppGraph
import com.wasimaster.wmcalendar.shared.Host
import com.wasimaster.wmcalendar.shared.LocalGraph
import com.wasimaster.wmcalendar.shared.LocalHost
import com.wasimaster.wmcalendar.shared.Prefs
import com.wasimaster.wmcalendar.shared.S
import com.wasimaster.wmcalendar.shared.Setting
import com.wasimaster.wmcalendar.shared.smart.urlEncode
import com.wasimaster.wmcalendar.shared.ui.common.Fmt
import com.wasimaster.wmcalendar.shared.ui.editor.Group
import com.wasimaster.wmcalendar.shared.ui.editor.GroupScreen
import com.wasimaster.wmcalendar.shared.ui.editor.Line
import com.wasimaster.wmcalendar.shared.ui.editor.attempt
import com.wasimaster.wmcalendar.shared.ui.editor.mediumDate
import com.wasimaster.wmcalendar.shared.ui.editor.offerUndo
import com.wasimaster.wmcalendar.shared.ui.editor.rememberNow
import com.wasimaster.wmcalendar.shared.ui.editor.rememberZone
import com.wasimaster.wmcalendar.shared.ui.editor.sayUndo
import com.wasimaster.wmcalendar.shared.ui.editor.timeRange
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Block
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Close
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Mail
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.VerifiedUser
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Who the person is and whose invitations show, read from accounts and settings. */
object InviteSetup {
    /** The person's addresses: their accounts' and any they listed. */
    fun mine(store: CalendarStore, prefs: Prefs): Set<String> =
        (store.accounts.value.map { it.user }.filter { '@' in it } + SenderPolicy.read(prefs[S.myAddresses])).map(Invites::norm).toSet()

    /** The policy the store applies to every view: set it on [CalendarStore.senderPolicy] whenever accounts or these settings change. */
    fun policy(store: CalendarStore, prefs: Prefs): SenderPolicy = SenderPolicy(
        mine = mine(store, prefs),
        trusted = SenderPolicy.read(prefs[S.trustedSenders]),
        blocked = SenderPolicy.read(prefs[S.blockedSenders]),
        quarantine = prefs[S.inviteQuarantine],
    )

    fun trust(prefs: Prefs, sender: String) {
        prefs[S.trustedSenders] = SenderPolicy.write(SenderPolicy.read(prefs[S.trustedSenders]) + Invites.norm(sender))
    }

    fun block(prefs: Prefs, sender: String) {
        // As the policy compares it: "mailto:" kept on would never match, nor take the sender off the trusted list.
        val s = Invites.norm(sender)
        prefs[S.blockedSenders] = SenderPolicy.write(SenderPolicy.read(prefs[S.blockedSenders]) + s)
        prefs[S.trustedSenders] = SenderPolicy.write(SenderPolicy.read(prefs[S.trustedSenders]) - s)
    }

    /**
     * Answers the invitation [masterId] (every occurrence) and offers to undo. Saying yes or
     * maybe also trusts the sender, so later invitations from them are never held back.
     */
    suspend fun answer(graph: AppGraph, masterId: Long, answer: Partstat) {
        val (m, overrides) = graph.store.series(masterId) ?: return
        val mine = graph.store.senderPolicy.mine
        val changed = (listOf(m) + overrides).map { Invites.respond(it, mine, answer) }
        // Refused (a calendar gone read-only meanwhile): said, rather than thrown.
        val token = graph.attempt { graph.store.putAll(changed, "Answered “${m.title.ifBlank { "(No title)" }}”: ${answerLabel(answer)}") } ?: return
        graph.offerUndo(token)
        if (answer != Partstat.DECLINED) m.organizer?.let { trust(graph.prefs, it) }
    }

    fun answerLabel(p: Partstat) = when (p) {
        Partstat.ACCEPTED -> "Yes"
        Partstat.TENTATIVE -> "Maybe"
        Partstat.DECLINED -> "No"
        else -> "No answer"
    }

    /**
     * The answer to an invitation that came as a file, for the person to send: no calendar
     * service is there to pass it on. The reply file is saved where they choose, then their mail
     * app opens on a message to the organiser, to attach it to.
     */
    suspend fun emailReply(host: Host, item: Item, me: Attendee, answer: Partstat) {
        val organizer = item.organizer?.let(Invites::norm) ?: return
        val saved = host.saveFile("reply.ics", "text/calendar", Itip.reply(item, item.uid, me, answer).encodeToByteArray())
        if (!saved) return
        val subject = answerLabel(answer) + ": " + item.title
        host.openUrl("mailto:" + organizer + "?subject=" + urlEncode(subject))
    }
}

/** Yes, Maybe and No, with the current answer picked. */
@Composable
fun AnswerChips(current: Partstat?, onAnswer: (Partstat) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (p in listOf(Partstat.ACCEPTED, Partstat.TENTATIVE, Partstat.DECLINED)) {
            FilterChip(current == p, { onAnswer(p) }, { Text(InviteSetup.answerLabel(p)) })
        }
    }
}

/**
 * The invitation part of an event's details: who sent it and the person's answer. Shown only
 * for events someone else organises with the person on the guest list.
 */
@Composable
fun InviteBlock(i: Instance, master: Item?) {
    val graph = LocalGraph.current
    val host = LocalHost.current
    val scope = rememberCoroutineScope()
    val mine = graph.store.senderPolicy.mine
    val m = master ?: return
    val organizer = m.organizer ?: return
    if (i.readOnly || !Invites.isInvite(m, mine)) return
    val me = Invites.self(m, mine) ?: return
    val from = m.attendees.firstOrNull { Invites.norm(it.email) == Invites.norm(organizer) }?.label ?: organizer
    val coll = graph.store.collections.collectAsState().value.firstOrNull { it.id == m.collectionId }
    var answered by remember(m.id) { mutableStateOf<Partstat?>(null) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)) {
        Text("From $from", style = MaterialTheme.typography.labelLarge)
        Row(Modifier.padding(top = 8.dp)) {
            AnswerChips(me.partstat.takeIf { it != Partstat.NEEDS_ACTION }) { p ->
                answered = p
                scope.launch { InviteSetup.answer(graph, m.id, p) }
            }
        }
        // A file-only invitation: nothing passes the answer on, so offer the mail app.
        val a = answered
        if (a != null && coll?.source == SourceKind.LOCAL) {
            TextButton(onClick = { scope.launch { InviteSetup.emailReply(host, m, me, a) } }) {
                Icon(Icons.Outlined.Mail, null); Text("  Email the answer to $organizer")
            }
        }
    }
}

/**
 * Every unanswered invitation, the held-back ones apart, with who counts as the person and
 * which senders are trusted or blocked.
 */
@Composable
fun InvitationsScreen(onBack: () -> Unit) {
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    val p = graph.prefs
    val zone = rememberZone()
    val today = rememberNow().date
    val changes by graph.store.changes.collectAsState()
    val accounts by graph.store.accounts.collectAsState()
    val list by produceState(emptyList<Pair<Instance, SenderPolicy.Verdict>>(), changes, graph.store.senderPolicy, zone, today) {
        value = withContext(IoDispatcher) { graph.store.invitations(today, zone) }
    }
    GroupScreen(title = "Invitations", onBack = onBack) {
        val waiting = list.filter { it.second == SenderPolicy.Verdict.SHOW }.map { it.first }
        val held = list.filter { it.second == SenderPolicy.Verdict.HOLD }.map { it.first }

        @Composable
        fun Invite(i: Instance, isHeld: Boolean) {
            val organizer = i.organizer.orEmpty()
            Line(
                title = i.title.ifBlank { "(No title)" },
                subtitle = mediumDate(i.startDay) + ", " + timeRange(i) + "\nFrom $organizer",
                supporting = {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        AnswerChips(null) { a -> scope.launch { InviteSetup.answer(graph, i.masterId, a) } }
                        if (isHeld && organizer.isNotEmpty()) {
                            TextButton(onClick = { InviteSetup.trust(p, organizer) }) { Icon(Icons.Outlined.VerifiedUser, null); Text("  Trust sender") }
                        }
                        if (organizer.isNotEmpty()) TextButton(onClick = {
                            val before = p[S.blockedSenders] to p[S.trustedSenders]
                            InviteSetup.block(p, organizer)
                            graph.sayUndo("Blocked $organizer") { p[S.blockedSenders] = before.first; p[S.trustedSenders] = before.second }
                        }) { Icon(Icons.Outlined.Block, null); Text("  Block sender") }
                    }
                },
            )
        }
        Group("Waiting for your answer") {
            if (waiting.isEmpty()) Line(title = "Nothing waiting")
            for (i in waiting) Invite(i, false)
        }
        if (held.isNotEmpty() || p[S.inviteQuarantine]) Group(
            "Held back",
            info = "Invitations from senders you have not answered before. Calendar spam arrives this way, and answering it, even with No, tells the sender your address is read. Block a sender instead: nothing is sent to them.",
        ) {
            if (held.isEmpty()) Line(title = "Nothing held back")
            for (i in held) Invite(i, true)
        }
        AddressList(
            "Your addresses",
            "How WM Calendar knows which guest is you. Your accounts’ addresses count already; add any other address invitations reach you at.",
            S.myAddresses,
            fixed = accounts.map { it.user }.filter { '@' in it }.map(Invites::norm).toSet(),
        )
        AddressList(
            "Trusted senders",
            "Their invitations always show. Saying yes or maybe to someone trusts them. An entry like @example.com trusts a whole domain.",
            S.trustedSenders,
        )
        AddressList(
            "Blocked senders",
            "Their invitations never show and are never answered. An entry like @example.com blocks a whole domain.",
            S.blockedSenders,
        )
    }
}

/** A list of addresses kept in [setting], each removable, with a field to add one (Enter adds). [fixed] are shown but not removable. */
@Composable
private fun AddressList(title: String, info: String, setting: Setting<String>, fixed: Set<String> = emptySet()) {
    val graph = LocalGraph.current
    val p = graph.prefs
    val set = SenderPolicy.read(p[setting])
    var adding by remember { mutableStateOf("") }
    fun add() {
        if (!adding.contains('@')) return
        p[setting] = SenderPolicy.write(set + adding.trim().lowercase())
        adding = ""
    }
    Group(title, info = info) {
        for (a in fixed.sorted()) Line(title = a, subtitle = "From an account")
        for (a in set.sorted()) {
            Line(title = a, trailing = {
                IconButton(onClick = {
                    val before = p[setting]
                    p[setting] = SenderPolicy.write(set - a)
                    graph.sayUndo("Removed $a") { p[setting] = before }
                }) { Icon(Icons.Outlined.Close, "Delete") }
            })
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                adding, { adding = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text("name@example.com") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { add() }),
            )
            TextButton(enabled = adding.contains('@'), onClick = { add() }) { Text("Add") }
        }
    }
}

/**
 * An invitation opened as a file (the .ics attached to an invitation email): what it is, what
 * it changes in the calendar, and the buttons to act on it. For the import screen to show.
 */
@Composable
fun InviteFile(message: Itip.Message, onDone: () -> Unit) {
    val graph = LocalGraph.current
    val host = LocalHost.current
    val scope = rememberCoroutineScope()
    val p = graph.prefs
    val calendars by graph.store.collections.collectAsState()
    val writable = calendars.filter { !it.readOnly && it.holdsEvents }
    val incoming = message.first ?: return
    val one = incoming.master
    val changes by graph.store.changes.collectAsState()
    val found by produceState<Pair<Long, IcsSeries>?>(null, changes) {
        value = withContext(IoDispatcher) { graph.store.seriesByUid(one.uid) }
    }
    // The series split off this one by an earlier change to "this and every later" occurrence.
    val splits by produceState(emptyList<IcsSeries>(), found) {
        val head = found?.second
        value = if (head == null) emptyList() else withContext(IoDispatcher) { Itip.family(head) { graph.store.seriesByUid(it)?.second }.drop(1) }
    }
    val outcome = remember(found, splits, message) { Itip.outcome(message, found?.second, splits) }
    var target by remember { mutableStateOf(writable.firstOrNull { it.id.toString() == p[S.defaultCalendar] }?.id ?: writable.firstOrNull()?.id) }
    var sent by remember { mutableStateOf<Pair<Item, Partstat>?>(null) }
    val mine = InviteSetup.mine(graph.store, p)
    val me = Invites.self(one, mine)
    val organizer = one.organizer
    val from = organizer?.let { o -> one.attendees.firstOrNull { Invites.norm(it.email) == Invites.norm(o) }?.label ?: o }

    Group(one.title.ifBlank { "(No title)" }) {
        Line(
            title = when (outcome) {
                is ItipOutcome.New -> "Invitation from ${from.orEmpty()}"
                is ItipOutcome.Update -> "Updated by the organiser: " + outcome.changes.joinToString(", ") { changeLabel(it) }.ifEmpty { "details" }
                ItipOutcome.Current -> "Already in your calendar as it is here"
                is ItipOutcome.Cancel -> "Cancelled by ${from.orEmpty()}"
                is ItipOutcome.Reply -> "${outcome.email} answered ${InviteSetup.answerLabel(outcome.answer)}"
                is ItipOutcome.Unsupported -> "This invitation file asks for ${outcome.method}, which WM Calendar does not act on"
            },
            subtitle = listOfNotNull(
                mediumDate(one.start.local.date) + ", " + Fmt.time(one.start.local),
                one.location.takeIf { it.isNotBlank() },
                one.attendees.takeIf { it.isNotEmpty() }?.joinToString(", ") { it.label },
            ).joinToString("\n"),
        )
    }

    fun answerAndSave(answer: Partstat?) {
        val coll = target ?: return
        val new = outcome as? ItipOutcome.New ?: return
        val all = (listOf(new.series) + new.splits).map { series ->
            if (answer == null) series else IcsSeries(Invites.respond(series.master, mine, answer), series.overrides.map { Invites.respond(it, mine, answer) })
        }
        val answered = all.first()
        scope.launch {
            val result = graph.attempt { graph.store.import(coll, all, ImportMode.REPLACE, "Add invitation “${one.title}”", actor = "you") } ?: return@launch
            result.second?.let { graph.offerUndo(it) }
            if (answer != null && answer != Partstat.DECLINED) organizer?.let { InviteSetup.trust(p, it) }
            if (answer != null) sent = answered.master to answer
        }
    }

    when (outcome) {
        is ItipOutcome.New -> Group("Add it to") {
            FlowRow(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (c in writable) FilterChip(target == c.id, { target = c.id }, { Text(c.title) })
            }
            Column(Modifier.padding(16.dp)) {
                val s = sent
                if (me == null) {
                    // None of the guests is known to be the person: let them say which one they are.
                    Text("None of the guests is one of your addresses. Which one is you?", style = MaterialTheme.typography.bodyMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (a in one.attendees.filter { Invites.norm(it.email) != organizer?.let(Invites::norm) }) FilterChip(false, {
                            p[S.myAddresses] = SenderPolicy.write(SenderPolicy.read(p[S.myAddresses]) + Invites.norm(a.email))
                        }, { Text(a.label) })
                    }
                    TextButton(onClick = { answerAndSave(null) }, enabled = target != null) { Text("Add without answering") }
                } else if (s == null) {
                    AnswerChips(null) { answerAndSave(it) }
                    TextButton(onClick = { answerAndSave(null) }, enabled = target != null) { Text("Add without answering") }
                } else {
                    Text("Added, answered ${InviteSetup.answerLabel(s.second)}")
                    if (organizer != null) TextButton(onClick = { scope.launch { InviteSetup.emailReply(host, s.first, Invites.self(s.first, mine) ?: me, s.second) } }) {
                        Icon(Icons.Outlined.Mail, null); Text("  Email the answer to $organizer")
                    }
                    TextButton(onClick = onDone) { Text("Done") }
                }
            }
        }
        is ItipOutcome.Update -> Group {
            Row(Modifier.padding(16.dp)) {
                TextButton(onClick = {
                    val (coll, _) = found ?: return@TextButton
                    scope.launch {
                        // A change from one occurrence on splits the series; a whole new copy replaces what split off before.
                        if (write(graph, coll, listOf(outcome.series) + outcome.splits, splits.filter { it.uid in outcome.removed }, "Update “${one.title}” from the organiser")) onDone()
                    }
                }) { Text("Update the calendar") }
            }
        }
        is ItipOutcome.Cancel -> if (found != null) Group {
            TextButton(modifier = Modifier.padding(16.dp), onClick = {
                val (coll, s) = found ?: return@TextButton
                scope.launch {
                    // Every occurrence, and from a "this and every later one" the rest of the series, written as one
                    // change: one Undo, here or from the history, brings it all back.
                    val w = Itip.cancelled(s, outcome, splits)
                    if (write(graph, coll, w.put, (listOf(s) + splits).filter { it.uid in w.removed }, "Cancelled by ${from.orEmpty()}")) onDone()
                }
            }) { Text("Remove it from the calendar") }
        }
        is ItipOutcome.Reply -> if (found != null) Group {
            TextButton(modifier = Modifier.padding(16.dp), onClick = {
                val (coll, s) = found ?: return@TextButton
                // RFC 5545 names an occurrence by its moment, not its wall time: an id written in the
                // organiser's zone or in UTC is matched in the series' own clock (by date for whole days).
                val put = Itip.replied(s, outcome, splits)
                scope.launch {
                    if (write(graph, coll, put, emptyList(), "Answer from ${outcome.email}")) onDone()
                }
            }) { Text("Update the guest list") }
        }
        else -> Unit
    }
}

/**
 * Writes [put] into [coll] (each series over the one with its UID) and deletes [removed], as one
 * change: one Undo takes all of it back. False when the store refused it, which is said.
 */
private suspend fun write(graph: AppGraph, coll: Long, put: List<IcsSeries>, removed: List<IcsSeries>, label: String): Boolean {
    if (put.isEmpty() && removed.isEmpty()) return true
    val result = graph.attempt { graph.store.import(coll, put, ImportMode.REPLACE, label, actor = "you", remove = removed.map { it.master.id }) } ?: return false
    result.second?.let { graph.offerUndo(it) }
    return true
}

private fun changeLabel(c: InviteChange) = when (c) {
    InviteChange.TIME -> "time"
    InviteChange.PLACE -> "place"
    InviteChange.TITLE -> "name"
    InviteChange.REPEAT -> "repeat"
    InviteChange.NOTES -> "notes"
    InviteChange.GUESTS -> "guests"
}
