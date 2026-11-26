package com.wasimaster.wmcalendar.shared.ui.files

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.engine.AlertOwner
import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.CollectionKeys
import com.wasimaster.wmcalendar.engine.CollectionType
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.shared.AppGraph
import com.wasimaster.wmcalendar.shared.HostKind
import com.wasimaster.wmcalendar.shared.LocalGraph
import com.wasimaster.wmcalendar.shared.OAuthService
import com.wasimaster.wmcalendar.shared.S
import com.wasimaster.wmcalendar.shared.putSecret
import com.wasimaster.wmcalendar.shared.secret
import com.wasimaster.wmcalendar.shared.sync.Online
import com.wasimaster.wmcalendar.shared.sync.SignIn
import com.wasimaster.wmcalendar.shared.ui.settings.SettingsGroup
import com.wasimaster.wmcalendar.shared.ui.settings.WmRow
import com.wasimaster.wmcalendar.shared.ui.settings.WmScreen
import com.wasimaster.wmcalendar.sync.IcsSubscriptions
import com.wasimaster.wmcalendar.sync.google.GoogleApi
import com.wasimaster.wmcalendar.sync.graph.GraphApi
import com.wasimaster.wmcalendar.sync.oauth.RestJson
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import com.wasimaster.wmcalendar.engine.Route as CollectionRoute

/** One calendar or task list found on the account. */
private data class Found(val id: String, val name: String, val color: Int?, val writable: Boolean, val tasks: Boolean, val primary: Boolean, val zone: String?)

/**
 * A sign-in and what it found, held by the screen while it is open. Never saved: the refresh
 * token stays in memory until Add puts it in the secret store, so a screen closed before then
 * leaves nothing behind. The fetch and the Add run in the app's scope, so they finish even if
 * the screen is left half way (an account added without its token).
 */
@Stable
private class OnlineModel(private val graph: AppGraph, private val online: Online) {
    private val google = online == Online.GOOGLE
    /** Waiting on the browser. */
    var signingIn by mutableStateOf(false)
    /** Fetching the account's calendars, or adding them. */
    var busy by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var email by mutableStateOf("")
    var found by mutableStateOf<List<Found>?>(null)
    var picked by mutableStateOf(setOf<String>())
    var direct by mutableStateOf(true)
    var advanced by mutableStateOf(SignIn.ownId(graph, online).isNotEmpty())
    var ownId by mutableStateOf(SignIn.ownId(graph, online))
    var ownSecret by mutableStateOf("")
    /** What to say once the account is added; the screen then closes. */
    var added by mutableStateOf<String?>(null)
    private var refresh: String? = null

    init {
        graph.scope.launch {
            val kept = runCatching { graph.secret(online.secretName) }.getOrNull().orEmpty()
            if (ownSecret.isEmpty()) ownSecret = kept
        }
    }

    fun keyOf(f: Found) = when {
        f.tasks -> "gtasks:${email.lowercase()}:${f.id}"
        google -> CollectionKeys.google(f.id)
        else -> "msgraph:${f.id}"
    }

    fun signIn() {
        // A second press before the spinner shows would start a second sign-in over the first.
        if (signingIn || busy) return
        signingIn = true
        error = null
        val prefs = graph.prefs
        // The id typed here is the one used; cleared, the built-in one is.
        prefs[if (google) S.googleOwnClientId else S.msOwnClientId] = if (advanced) ownId.trim() else ""
        val secret = if (advanced && google) ownSecret.trim().ifEmpty { null } else null
        graph.scope.launch {
            val kept = runCatching { graph.putSecret(online.secretName, secret) }
            kept.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it }
            if (kept.isFailure) {
                error = kept.exceptionOrNull()?.message ?: "The client secret could not be kept"
                signingIn = false
                return@launch
            }
            val r = runCatching { SignIn.signIn(graph, online) }.getOrElse {
                if (it is kotlinx.coroutines.CancellationException) throw it
                SignIn.Result.Failed(it.message ?: "Sign-in failed")
            }
            signingIn = false
            when (r) {
                is SignIn.Result.Ok -> fetch(r)
                is SignIn.Result.Failed -> error = r.message
                SignIn.Result.Cancelled -> {}
            }
        }
    }

    private suspend fun fetch(r: SignIn.Result.Ok) {
        val rt = r.tokens.refresh
        if (rt == null) {
            error = "The service gave no lasting access. Remove WM Calendar from your account’s connected apps, then sign in again."
            return
        }
        busy = true
        val access = r.tokens.access
        val rest = RestJson(SignIn.plainHttp(graph)) { access }
        val res = runCatching {
            if (google) {
                val api = GoogleApi(rest)
                val who = (rest.get("https://openidconnect.googleapis.com/v1/userinfo").body?.get("email") as? JsonPrimitive)?.contentOrNull.orEmpty()
                val cals = api.calendars().map { Found(it.id, it.name, it.color, it.writable, false, it.primary, it.zone) }
                val lists = runCatching { api.taskLists() }.getOrDefault(emptyList()).map { Found(it.id, it.name, null, true, true, false, null) }
                who to (cals + lists)
            } else {
                val me = rest.get("https://graph.microsoft.com/v1.0/me").body
                val who = (me?.get("mail") as? JsonPrimitive)?.contentOrNull ?: (me?.get("userPrincipalName") as? JsonPrimitive)?.contentOrNull.orEmpty()
                who to GraphApi(rest).calendars().map { Found(it.id, it.name, it.color, it.writable, false, it.primary, null) }
            }
        }
        res.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it }
        busy = false
        res.onSuccess { (who, list) ->
            refresh = rt; email = who; found = list
            picked = list.filter { it.primary || it.tasks }.map { it.id }.toSet().ifEmpty { list.map { it.id }.toSet() }
        }.onFailure { error = it.message ?: "The account's calendars could not be read" }
    }

    fun add(title: String) {
        // A second press before the spinner shows would add the account twice.
        if (busy) return
        val list = found ?: return
        busy = true
        val store = graph.store
        graph.scope.launch {
            val chosen = list.filter { it.id in picked }
            val label = email.ifBlank { title }
            val r = runCatching {
                val colls = store.collections.value
                val id = store.accountStore.addWithCalendars(online.kind, label, "", email, mapOf(IcsSubscriptions.REFRESH to "30")) { acct ->
                    chosen.mapIndexed { n, f ->
                        val taken = colls.any { it.key == keyOf(f) && it.route == CollectionRoute.ACTIVE }
                        Collection(
                            accountId = acct, source = if (f.tasks) SourceKind.GOOGLE_TASKS else online.kind, name = f.name,
                            color = f.color ?: FILE_COLORS[n % FILE_COLORS.size].toInt(), readOnly = !f.writable, key = keyOf(f), remoteId = f.id,
                            route = if (taken) CollectionRoute.SHADOW else CollectionRoute.ACTIVE, alertOwner = AlertOwner.WM, zone = f.zone,
                            type = if (f.tasks) CollectionType.TASKS else CollectionType.EVENTS,
                            defaultAlarms = if (f.tasks) emptyList() else listOf(10), defaultAllDayAlarms = if (f.tasks) emptyList() else listOf(-9 * 60),
                        )
                    }
                }
                graph.putSecret(SignIn.tokenName(id), refresh)
                graph.putSecret(SignIn.clientName(id), SignIn.clientRecord(graph, online))
                if (direct) for (mine in store.collections.value.filter { it.accountId == id && it.route == CollectionRoute.SHADOW }) {
                    store.collections.value.firstOrNull { it.key == mine.key && it.route == CollectionRoute.ACTIVE }?.let { store.swapRoute(it.id, mine.id) }
                }
                graph.sync.sync(id)
            }
            r.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it }
            busy = false
            r.onSuccess { run -> added = if (run.ok) "Account added and synced" else (run.message ?: "") }
                .onFailure { error = it.message ?: "The account could not be added" }
        }
    }
}

/** Connecting a Google or Microsoft account: sign in in the browser, pick what to add. Nothing is kept until Add. */
@Composable
fun OnlineScreen(service: OAuthService, onBack: () -> Unit) {
    val graph = LocalGraph.current
    val online = Online.of(service)
    val m = remember(online) { OnlineModel(graph, online) }
    LaunchedEffect(m.added) {
        val said = m.added ?: return@LaunchedEffect
        m.added = null
        graph.say(said)
        onBack()
    }
    val busy = m.signingIn || m.busy
    val google = online == Online.GOOGLE
    val title = if (google) "Google account" else "Microsoft account"
    val colls by graph.store.collections.collectAsState()
    val desktop = graph.host.kind == HostKind.DESKTOP

    WmScreen(title = title, onBack = onBack) {
        val list = m.found
        if (list == null) {
            Column(Modifier.padding(16.dp)) {
                Text(
                    if (google) "Connect Google Calendar and Google Tasks directly. You sign in on Google’s own page in your browser, so WM Calendar never sees your password."
                    else "Connect Outlook.com or Microsoft 365 calendars. You sign in on Microsoft’s own page in your browser, so WM Calendar never sees your password.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                m.error?.let { Text(it, Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.error) }
                if (!SignIn.available(graph, online) && !m.advanced) {
                    Text("This build has no client id for this service. Use your own client id to connect.", Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (m.advanced) {
                    OutlinedTextField(m.ownId, { m.ownId = it }, Modifier.fillMaxWidth().padding(top = 12.dp), singleLine = true, label = { Text("Client id") })
                    if (google) OutlinedTextField(
                        m.ownSecret, { m.ownSecret = it }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true, label = { Text("Client secret (desktop clients)") },
                        visualTransformation = PasswordVisualTransformation(), supportingText = { Text("Kept with your other passwords, apart from the settings") },
                    )
                    Text(
                        if (desktop) "Make a desktop or public client in the service’s console. The sign-in comes back to this computer’s own loopback address, 127.0.0.1."
                        else "Make a web (single-page) client in the service’s console, with this app’s address as its redirect address.",
                        Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { m.advanced = !m.advanced }) { Text(if (m.advanced) "Use the built-in one" else "Use my own client id") }
                    if (busy) CircularProgressIndicator(Modifier.size(28.dp))
                    else Button(enabled = SignIn.available(graph, online) || (m.advanced && m.ownId.isNotBlank()), onClick = { m.signIn() }) { Text("Sign in") }
                }
            }
            return@WmScreen
        }
        val overlaps = list.filter { f -> colls.any { it.key == m.keyOf(f) && it.route == CollectionRoute.ACTIVE } }
        SettingsGroup("On ${m.email}") {
            for (f in list) item(key = f.id) {
                val elsewhere = colls.firstOrNull { it.key == m.keyOf(f) && it.route == CollectionRoute.ACTIVE }
                WmRow(
                    title = f.name,
                    subtitle = listOfNotNull(
                        if (f.tasks) "Tasks" else null,
                        if (!f.writable) "This calendar is read-only." else null,
                        elsewhere?.let { "Also here as “${it.title}”" },
                    ).joinToString(" · ").ifEmpty { null },
                    leading = { ColorDot(f.color ?: 0xFF1E5BC6.toInt(), 18) },
                    trailing = { Checkbox(f.id in m.picked, { on -> m.picked = if (on) m.picked + f.id else m.picked - f.id }) },
                    onClick = { m.picked = if (f.id in m.picked) m.picked - f.id else m.picked + f.id },
                )
            }
        }
        if (overlaps.any { it.id in m.picked }) Column(Modifier.padding(horizontal = 16.dp)) {
            Text("Some of these calendars already come in another way. Each one is shown once, from one of the two.", style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(m.direct, { m.direct = true }, { Text("Connect directly") })
                FilterChip(!m.direct, { m.direct = false }, { Text("Use the other copy") })
            }
            Text(
                if (m.direct) "The direct connection is used and the other copy is kept hidden. You can switch back under Calendars, Hidden copies."
                else "The other copy stays in use; the direct one is kept hidden, ready to switch to.",
                Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        m.error?.let { Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) }
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.End) {
            if (m.busy) CircularProgressIndicator(Modifier.size(28.dp))
            else Button(enabled = m.picked.isNotEmpty(), onClick = { m.add(title) }) { Text("Add") }
        }
    }
}
