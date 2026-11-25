package com.wasimaster.wmcalendar.ui.files

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.Wiring
import com.wasimaster.wmcalendar.engine.AlertOwner
import com.wasimaster.wmcalendar.engine.Collection
import com.wasimaster.wmcalendar.engine.CollectionKeys
import com.wasimaster.wmcalendar.engine.CollectionType
import com.wasimaster.wmcalendar.engine.Route
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.platform.Secrets
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmcalendar.sync.IcsSubscriptions
import com.wasimaster.wmcalendar.sync.Online
import com.wasimaster.wmcalendar.sync.SignIn
import com.wasimaster.wmcalendar.sync.google.GoogleApi
import com.wasimaster.wmcalendar.sync.graph.GraphApi
import com.wasimaster.wmcalendar.sync.oauth.OkPlainHttp
import com.wasimaster.wmcalendar.sync.oauth.RestJson
import com.wasimaster.wmcalendar.ui.LocalHost
import com.wasimaster.wmcalendar.ui.common.CALENDAR_COLORS
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.CloudSync
import com.wasimaster.wmsuite.settings.SettingsGroup
import com.wasimaster.wmsuite.settings.WmRow
import com.wasimaster.wmsuite.settings.WmScreen
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

private fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

/** One calendar or task list found on the account. */
private data class Found(val id: String, val name: String, val color: Int?, val writable: Boolean, val tasks: Boolean, val primary: Boolean, val zone: String?)

/**
 * A sign-in and what it found, held by the screen's place in the back stack rather than by its
 * composition: turning the phone keeps the list, and the fetch and the Add run on to the end
 * instead of being cut off half way (an account added without its token). Never saved: the
 * refresh token stays out of saved state, so after the app has been killed the screen simply
 * asks to sign in again.
 */
private class OnlineModel(private val app: Context, private val online: Online) : ViewModel() {
    private val google = online == Online.GOOGLE
    /** Fetching the account's calendars, or adding them. */
    var busy by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var email by mutableStateOf("")
    var found by mutableStateOf<List<Found>?>(null)
    var picked by mutableStateOf(setOf<String>())
    var direct by mutableStateOf(true)
    var advanced by mutableStateOf(SignIn.ownId(app, online).isNotEmpty())
    var ownId by mutableStateOf(SignIn.ownId(app, online))
    var ownSecret by mutableStateOf("")
    /** Counts the sign-in results taken, so the screen can stop waiting on the browser. */
    var results by mutableStateOf(0)
    /** What to say once the account is added; the screen then closes. */
    var added by mutableStateOf<String?>(null)
    private var refresh: String? = null

    init {
        // Read off the main thread: opening it goes through the key store.
        viewModelScope.launch {
            val kept = withContext(Dispatchers.IO) { Secrets.get(app, online.secretName).orEmpty() }
            if (ownSecret.isEmpty()) ownSecret = kept
        }
        // Collected rather than keyed on: consume() empties the result, and an effect keyed on it
        // would be cancelled by that very change while it fetched the account's calendars.
        viewModelScope.launch {
            SignIn.result.collect { r ->
                when (r) {
                    is SignIn.Result.Ok -> {
                        SignIn.consume()
                        results++
                        if (r.online != online) return@collect
                        val rt = r.tokens.refresh
                        if (rt == null) { error = app.getString(R.string.online_no_refresh); return@collect }
                        busy = true
                        val rest = RestJson(OkPlainHttp()) { r.tokens.access }
                        val res = withContext(Dispatchers.IO) {
                            runCatching {
                                if (google) {
                                    val api = GoogleApi(rest)
                                    val who = rest.get("https://openidconnect.googleapis.com/v1/userinfo").body?.get("email")?.let { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
                                    who to (api.calendars().map { Found(it.id, it.name, it.color, it.writable, false, it.primary, it.zone) } +
                                        runCatching { api.taskLists() }.getOrDefault(emptyList()).map { Found(it.id, it.name, null, true, true, false, null) })
                                } else {
                                    val me = rest.get("https://graph.microsoft.com/v1.0/me").body
                                    val who = (me?.get("mail") as? JsonPrimitive)?.contentOrNull ?: (me?.get("userPrincipalName") as? JsonPrimitive)?.contentOrNull.orEmpty()
                                    who to GraphApi(rest).calendars().map { Found(it.id, it.name, it.color, it.writable, false, it.primary, null) }
                                }
                            }
                        }
                        busy = false
                        res.onSuccess { (who, list) ->
                            refresh = rt; email = who; found = list
                            picked = list.filter { it.primary || it.tasks }.map { it.id }.toSet().ifEmpty { list.map { it.id }.toSet() }
                        }.onFailure { error = it.message ?: it.javaClass.simpleName }
                    }
                    is SignIn.Result.Failed -> { SignIn.consume(); results++; error = r.message }
                    SignIn.Result.Cancelled -> { SignIn.consume(); results++ }
                    null -> {}
                }
            }
        }
    }

    fun keyOf(f: Found) = when {
        f.tasks -> "gtasks:${email.lowercase()}:${f.id}"
        google -> CollectionKeys.google(f.id)
        else -> "msgraph:${f.id}"
    }

    fun add(store: com.wasimaster.wmcalendar.data.CalendarStore, title: String) {
        // A second tap before the spinner shows would add the account twice.
        if (busy) return
        val list = found ?: return
        busy = true
        viewModelScope.launch {
            val chosen = list.filter { it.id in picked }
            val label = email.ifBlank { title }
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val colls = store.collections.value
                    val id = store.accountStore.addWithCalendars(online.kind, label, "", email, mapOf(IcsSubscriptions.REFRESH to "30")) { acct ->
                        chosen.mapIndexed { n, f ->
                            val taken = colls.any { it.key == keyOf(f) && it.route == Route.ACTIVE }
                            Collection(
                                accountId = acct, source = if (f.tasks) SourceKind.GOOGLE_TASKS else online.kind, name = f.name,
                                color = f.color ?: CALENDAR_COLORS[n % CALENDAR_COLORS.size].first.toInt(), readOnly = !f.writable, key = keyOf(f), remoteId = f.id,
                                route = if (taken) Route.SHADOW else Route.ACTIVE, alertOwner = AlertOwner.WM, zone = f.zone,
                                type = if (f.tasks) CollectionType.TASKS else CollectionType.EVENTS,
                                defaultAlarms = if (f.tasks) emptyList() else listOf(10), defaultAllDayAlarms = if (f.tasks) emptyList() else listOf(-9 * 60),
                            )
                        }
                    }
                    Secrets.put(app, SignIn.tokenName(id), refresh)
                    if (direct) for (mine in store.collections.value.filter { it.accountId == id && it.route == Route.SHADOW }) {
                        store.collections.value.firstOrNull { it.key == mine.key && it.route == Route.ACTIVE }?.let { store.swapRoute(it.id, mine.id) }
                    }
                    Wiring.sync(app).sync(id)
                }
            }
            busy = false
            r.onSuccess { run -> added = if (run.ok) app.getString(R.string.caldav_added) else (run.message ?: "") }
                .onFailure { error = it.message ?: it.javaClass.simpleName }
        }
    }
}

/** Connecting a Google or Microsoft account: sign in in the browser, pick what to add. Nothing is kept until Add. */
@Composable
fun OnlineScreen(online: Online, onBack: () -> Unit) {
    val host = LocalHost.current
    val context = LocalContext.current
    val p = host.prefs
    val m = viewModel(key = "online-" + online.name) { OnlineModel(context.applicationContext, online) }
    // Waiting on the browser. Not kept across a rotation: a sign-in left unfinished there would
    // otherwise hold the spinner for good, with no button to start again.
    var signingIn by remember { mutableStateOf(false) }
    LaunchedEffect(m.results) { if (m.results > 0) signingIn = false }
    LaunchedEffect(m.added) {
        val said = m.added ?: return@LaunchedEffect
        m.added = null
        host.say(said)
        onBack()
    }
    val busy = signingIn || m.busy
    val google = online == Online.GOOGLE
    val title = stringResource(if (google) R.string.google_title else R.string.ms_title)
    val colls by host.store.collections.collectAsState()

    WmScreen(title = title, onBack = onBack, route = if (google) "google" else "microsoft", icon = { Icon(Icons.Outlined.CloudSync, null) }) {
        val list = m.found
        if (list == null) {
            Column(Modifier.padding(16.dp)) {
                Text(stringResource(if (google) R.string.google_intro else R.string.ms_intro), style = MaterialTheme.typography.bodyMedium)
                m.error?.let { Text(it, Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.error) }
                if (!SignIn.available(context, online) && !m.advanced) Text(stringResource(R.string.online_no_id), Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (m.advanced) {
                    OutlinedTextField(m.ownId, { m.ownId = it }, Modifier.fillMaxWidth().padding(top = 12.dp), singleLine = true, label = { Text(stringResource(R.string.online_own_id)) })
                    if (google) OutlinedTextField(m.ownSecret, { m.ownSecret = it }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true, label = { Text(stringResource(R.string.online_own_secret)) },
                        visualTransformation = PasswordVisualTransformation(), supportingText = { Text(stringResource(R.string.online_own_secret_sum)) })
                    Text(stringResource(R.string.online_own_sum), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { m.advanced = !m.advanced }) { Text(stringResource(if (m.advanced) R.string.online_builtin else R.string.online_use_own)) }
                    if (busy) CircularProgressIndicator(Modifier.size(28.dp))
                    else Button(enabled = SignIn.available(context, online) || m.ownId.isNotBlank(), onClick = {
                        // A second tap before the spinner shows would start a second sign-in over the first.
                        if (signingIn || m.busy) return@Button
                        // The id typed here is the one used; cleared, the built-in one is.
                        p[if (google) S.googleOwnClientId else S.msOwnClientId] = if (m.advanced) m.ownId.trim() else ""
                        // The key store can refuse to seal it: said, not a crash.
                        val kept = runCatching { Secrets.put(context, online.secretName, if (m.advanced && google) m.ownSecret.trim().ifEmpty { null } else null) }
                        m.error = kept.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName }
                        if (kept.isFailure) return@Button
                        val act = context.activity()
                        signingIn = act != null && SignIn.start(act, online)
                        if (!signingIn) m.error = context.getString(R.string.online_no_browser)
                    }) { Text(stringResource(R.string.online_sign_in)) }
                }
            }
            return@WmScreen
        }
        val overlaps = list.filter { f -> colls.any { it.key == m.keyOf(f) && it.route == Route.ACTIVE } }
        SettingsGroup(stringResource(R.string.online_found, m.email)) {
            for (f in list) item(key = f.id) {
                val elsewhere = colls.firstOrNull { it.key == m.keyOf(f) && it.route == Route.ACTIVE }
                WmRow(
                    title = f.name,
                    subtitle = listOfNotNull(
                        if (f.tasks) stringResource(R.string.caldav_tasks_only) else null,
                        if (!f.writable) stringResource(R.string.read_only) else null,
                        elsewhere?.let { stringResource(R.string.online_on_phone, it.title) },
                    ).joinToString(" · ").ifEmpty { null },
                    leading = { Box(Modifier.size(18.dp).clip(CircleShape).background(Color(f.color ?: 0xFF1E5BC6.toInt()))) },
                    trailing = { Checkbox(f.id in m.picked, { on -> m.picked = if (on) m.picked + f.id else m.picked - f.id }) },
                    onClick = { m.picked = if (f.id in m.picked) m.picked - f.id else m.picked + f.id },
                )
            }
        }
        if (overlaps.any { it.id in m.picked }) Column(Modifier.padding(horizontal = 16.dp)) {
            Text(stringResource(R.string.online_overlap), style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(m.direct, { m.direct = true }, { Text(stringResource(R.string.online_direct)) })
                FilterChip(!m.direct, { m.direct = false }, { Text(stringResource(R.string.online_phone_copy)) })
            }
            Text(stringResource(if (m.direct) R.string.online_direct_sum else R.string.online_phone_copy_sum), Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        m.error?.let { Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) }
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.End) {
            if (m.busy) CircularProgressIndicator(Modifier.size(28.dp))
            else Button(enabled = m.picked.isNotEmpty(), onClick = { m.add(host.store, title) }) { Text(stringResource(R.string.caldav_add)) }
        }
    }
}
