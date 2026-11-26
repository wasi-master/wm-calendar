package com.wasimaster.wmcalendar.web

import com.wasimaster.wmcalendar.data.Sql
import com.wasimaster.wmcalendar.shared.Host
import com.wasimaster.wmcalendar.shared.HostKind
import com.wasimaster.wmcalendar.shared.Incoming
import com.wasimaster.wmcalendar.shared.KeyValueStore
import com.wasimaster.wmcalendar.shared.Notice
import com.wasimaster.wmcalendar.shared.NoticeAction
import com.wasimaster.wmcalendar.shared.OAuthService
import com.wasimaster.wmcalendar.shared.OpenRequest
import com.wasimaster.wmcalendar.shared.PickedFile
import com.wasimaster.wmcalendar.shared.RedirectSession
import com.wasimaster.wmcalendar.shared.SecretStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.await
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlin.js.JsAny

/**
 * [Host] in a browser tab. The browser work itself is in resources/wmcal.js; this class turns
 * the shared app's requests into calls to it (Interop.kt) and its events into flows.
 *
 * - Settings: localStorage, each key behind "wmcal:".
 * - Secrets: IndexedDB, encrypted with a non-extractable AES-GCM key (wmcal.js).
 * - The database: sql.js in memory, saved to OPFS or IndexedDB; one tab owns it at a time
 *   (wmcal.js explains how).
 * - The network: through the sync proxy set in Settings ("web_proxy") for servers that send no
 *   CORS headers.
 * - Sign-in: a popup that comes back to oauth.html.
 */
class WebHost : Host {
    override val kind: HostKind = HostKind.WEB

    override val appVersion: String = APP_VERSION

    override val keyValue: KeyValueStore = LocalStorageKeyValue

    override val secrets: SecretStore = IndexedDbSecrets

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var sql: SqlJsSql? = null

    private val _externalChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val externalChanges: Flow<Unit> = _externalChanges

    private val _noticeActions = MutableSharedFlow<NoticeAction>(extraBufferCapacity = 64)
    override val noticeActions: Flow<NoticeAction> = _noticeActions

    // A hand-off: each item goes to the one collector, and what arrives before it waits.
    private val incomingChannel = Channel<Incoming>(Channel.UNLIMITED)
    override val incoming: Flow<Incoming> = incomingChannel.receiveAsFlow()

    /**
     * Starts listening to the page: notifications pressed, files and addresses the app was opened
     * with, other tabs' saves. Call once, before the app opens; what comes in early is kept.
     */
    fun attach() {
        bridgeSetHandlers(
            notice = { id, button ->
                val action = NoticeAction(id, button.ifEmpty { null })
                // A press that opened the app comes in before anything collects; hold it till then.
                scope.launch {
                    _noticeActions.subscriptionCount.first { it > 0 }
                    _noticeActions.emit(action)
                }
            },
            subscribe = { url -> incomingChannel.trySend(Incoming.Subscribe(url)) },
            quickAdd = { text -> incomingChannel.trySend(Incoming.QuickAdd(text)) },
            file = { name, type, latin1 ->
                incomingChannel.trySend(Incoming.File(PickedFile(name, latin1ToBytes(latin1), type.ifEmpty { null })))
            },
            externalChange = {
                sql?.reloaded()
                _externalChanges.tryEmit(Unit)
            },
        )
    }

    /** Waits until this tab owns the calendar (another tab may have it), then opens it. */
    override suspend fun openDatabase(): Sql {
        sql?.let { return it }
        bridgeOpenDb().await<JsAny?>()
        return sql ?: SqlJsSql().also { sql = it }
    }

    /**
     * A browser may fetch from another site only when that site allows it (CORS). Google's and
     * Microsoft's APIs, the weather service and the AI providers do, and go direct; anything else
     * goes through the person's proxy (web/proxy/) when one is set, as "<proxy>/?url=<address>".
     *
     * The proxy renames a 401's WWW-Authenticate header to X-WWW-Authenticate, so the browser does
     * not show its own password box for a server's challenge. Code that reads the challenge (the
     * CalDAV client) has to look for X-WWW-Authenticate as well when it goes through the proxy.
     */
    override fun networkUrl(url: String): String {
        val proxy = proxyBase() ?: return url
        val target = when {
            url.startsWith("webcal://", ignoreCase = true) -> "https://" + url.substring("webcal://".length)
            url.startsWith("webcals://", ignoreCase = true) -> "https://" + url.substring("webcals://".length)
            else -> url
        }
        if (target.startsWith("$proxy/")) return url
        val host = jsHttpHost(target) ?: return url
        if (host == jsPageHost() || isLocal(host) || CORS_HOSTS.any { host == it || host.endsWith(".$it") }) return url
        return "$proxy/?url=" + jsEncodeUriComponent(target)
    }

    override val canReachAnyServer: Boolean get() = proxyBase() != null

    private fun proxyBase(): String? = keyValue.get("web_proxy")?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() }

    override suspend fun openFiles(request: OpenRequest): List<PickedFile> {
        val accept = (request.extensions.map { "." + it.removePrefix(".") } + request.mimeTypes).joinToString(",")
        val picked = bridgeOpenFiles(accept, request.multiple).await<JsAny?>() ?: return emptyList()
        val out = ArrayList<PickedFile>()
        for (i in 0 until jsLength(picked)) {
            val f = jsAt(picked, i) ?: continue
            out += PickedFile(jsText(f, "name"), latin1ToBytes(jsText(f, "data")), jsTextOrNull(f, "type")?.ifEmpty { null })
        }
        return out
    }

    override suspend fun saveFile(suggestedName: String, mimeType: String, bytes: ByteArray): Boolean =
        jsTruthy(bridgeSaveFile(suggestedName, mimeType, bytesToLatin1(bytes)).await<JsAny?>())

    override fun openUrl(url: String) = bridgeOpenUrl(url)

    override fun copyText(text: String) = bridgeCopyText(text)

    override suspend fun requestNotifications(): Boolean = jsTruthy(bridgeRequestNotifications().await<JsAny?>())

    /** Through the service worker, with the buttons as actions; a plain page notification where there is none. */
    override fun notify(notice: Notice) {
        val actions = jsNewArray()
        for (b in notice.buttons) jsPushAction(actions, b.id, b.label)
        bridgeNotify(notice.id, notice.title, notice.body, actions, notice.urgent, notice.silent)
    }

    override fun cancelNotice(id: String) = bridgeCancelNotice(id)

    override suspend fun beginRedirect(service: OAuthService): RedirectSession {
        val redirect = bridgeOAuthRedirectUri()
        return object : RedirectSession {
            override val redirectUri: String = redirect

            override suspend fun await(authorizationUrl: String): String? =
                bridgeOAuthAwait(authorizationUrl).await<JsAny?>()?.let { jsToText(it) }
        }
    }

    /**
     * From config.js (window.WMCAL_CONFIG), empty in the build. Google's "Web application"
     * clients want a client secret for the code exchange, which a page cannot keep secret, so
     * Google sign-in in a browser needs a client that allows PKCE alone (a "Desktop" client), or
     * Google Identity Services' token flow instead of the code flow. Microsoft's "Single-page
     * application" platform takes PKCE with no secret.
     */
    override fun oauthClientId(service: OAuthService): String? = when (service) {
        OAuthService.GOOGLE -> bridgeConfig("googleClientId")
        OAuthService.MICROSOFT -> bridgeConfig("msClientId")
    }.trim().ifEmpty { null }

    override fun bringToFront() = bridgeFocus()

    private companion object {
        /** Hosts that answer a browser's cross-site requests, so they need no proxy. */
        val CORS_HOSTS = listOf(
            "googleapis.com",
            "graph.microsoft.com",
            "login.microsoftonline.com",
            "api.open-meteo.com",
            "geocoding-api.open-meteo.com",
            "api.openai.com",
            "api.anthropic.com",
            "api.x.ai",
            "api.deepseek.com",
            "api.mistral.ai",
            "api.groq.com",
            "openrouter.ai",
        )

        /** This machine and the local network: the proxy could not reach them anyway, and a local AI server may allow the page. */
        fun isLocal(host: String): Boolean =
            host == "localhost" || host.endsWith(".localhost") || host == "[::1]" || host.startsWith("127.") ||
                host.endsWith(".local") || host.endsWith(".lan") || host.endsWith(".home.arpa")
    }
}

/** The settings, in localStorage behind "wmcal:". */
private object LocalStorageKeyValue : KeyValueStore {
    private const val PREFIX = "wmcal:"

    override fun get(key: String): String? = lsGet(PREFIX + key)

    override fun put(key: String, value: String?) {
        if (value == null) lsRemove(PREFIX + key) else lsSet(PREFIX + key, value)
    }

    override fun keys(): Set<String> {
        val all = lsKeys(PREFIX)
        val out = HashSet<String>()
        for (i in 0 until jsLength(all)) {
            val k = jsAt(all, i)?.let { jsToText(it) } ?: continue
            out += k.removePrefix(PREFIX)
        }
        return out
    }
}

/** Secrets in IndexedDB, encrypted (wmcal.js, secretGet and secretPut). */
private object IndexedDbSecrets : SecretStore {
    override suspend fun get(name: String): String? = bridgeSecretGet(name).await<JsAny?>()?.let { jsToText(it) }

    override suspend fun put(name: String, value: String?) {
        bridgeSecretPut(name, value).await<JsAny?>()
    }
}
