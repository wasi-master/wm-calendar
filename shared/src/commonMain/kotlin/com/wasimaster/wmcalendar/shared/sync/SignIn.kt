package com.wasimaster.wmcalendar.shared.sync

import com.wasimaster.wmcalendar.engine.Account
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.platform.ReentrantLock
import com.wasimaster.wmcalendar.engine.platform.withLock
import com.wasimaster.wmcalendar.shared.AppGraph
import com.wasimaster.wmcalendar.shared.HostKind
import com.wasimaster.wmcalendar.shared.S
import com.wasimaster.wmcalendar.shared.cachedSecret
import com.wasimaster.wmcalendar.shared.putSecret
import com.wasimaster.wmcalendar.shared.secret
import com.wasimaster.wmcalendar.sync.Http
import com.wasimaster.wmcalendar.sync.KtorHttp
import com.wasimaster.wmcalendar.sync.dav.DavHttp
import com.wasimaster.wmcalendar.sync.dav.KtorDavHttp
import com.wasimaster.wmcalendar.sync.oauth.KtorPlainHttp
import com.wasimaster.wmcalendar.sync.oauth.OAuthClient
import com.wasimaster.wmcalendar.sync.oauth.Pkce
import com.wasimaster.wmcalendar.sync.oauth.RestJson
import com.wasimaster.wmcalendar.sync.oauth.Tokens
import kotlinx.coroutines.launch
import com.wasimaster.wmcalendar.shared.OAuthService as HostService
import com.wasimaster.wmcalendar.sync.oauth.OAuthService as Service

/** The services signed in to through the browser, with the phone's names for their secrets. */
enum class Online(val kind: SourceKind, val service: Service, val secretName: String, val host: HostService) {
    GOOGLE(SourceKind.GOOGLE, OAuthClient.GOOGLE, "oauth_google_secret", HostService.GOOGLE),
    MICROSOFT(SourceKind.MSGRAPH, OAuthClient.MICROSOFT, "oauth_ms_secret", HostService.MICROSOFT),
    ;

    companion object {
        fun of(host: HostService): Online = entries.first { it.host == host }
    }
}

/**
 * Signing in to Google or Microsoft in the person's own browser with PKCE, as the phone does,
 * through the host's redirect: a loopback port on the desktop, the app's own page in a browser.
 * What is kept is the refresh token, under the phone's name for it ("oauth:<account id>"), in
 * the host's secret store.
 *
 * The client id is the person's own (Settings, Sync, kept in [S.googleOwnClientId] and
 * [S.msOwnClientId]) or the one this build was given ([com.wasimaster.wmcalendar.shared.Host.oauthClientId]).
 * Google's desktop clients also need their client secret in the token exchange and refresh:
 * the person's own, kept under [Online.secretName], or the build's ([com.wasimaster.wmcalendar.shared.Host.oauthClientSecret]).
 */
object SignIn {
    fun tokenName(accountId: Long): String = "oauth:$accountId"

    /**
     * The client a sign-in used, kept beside its token as "id" or "id\nsecret": a refresh token
     * works only with the client that got it, so a later change of the build's id or of the
     * person's own, or the terminal app reading the same account, still refreshes with this one.
     */
    fun clientName(accountId: Long): String = "oauth_client:$accountId"

    /** What [clientName] keeps for the client this build would sign in with now. */
    fun clientRecord(graph: AppGraph, o: Online): String = clientId(graph, o) + (clientSecret(graph, o)?.let { "\n$it" } ?: "")

    fun davName(accountId: Long): String = "dav:$accountId"

    private const val USER_AGENT = "WMCalendar/1"

    /** None in a browser: it sends its own, and refuses a page that sets one. */
    private fun agent(graph: AppGraph): String? = if (graph.host.kind == HostKind.WEB) null else USER_AGENT

    /** The network for .ics subscriptions, through the browser's proxy where there is one. */
    fun http(graph: AppGraph): Http = KtorHttp(rewrite = graph.host::networkUrl, userAgent = agent(graph))

    /** Plain HTTPS for the REST services and token endpoints. */
    fun plainHttp(graph: AppGraph): DavHttp = KtorPlainHttp(rewrite = graph.host::networkUrl, userAgent = agent(graph))

    /** WebDAV signed in as [user], for CalDAV. */
    fun davHttp(graph: AppGraph, user: String, password: String): DavHttp =
        KtorDavHttp(user, password, rewrite = graph.host::networkUrl, userAgent = agent(graph))

    fun ownId(graph: AppGraph, o: Online): String = graph.prefs[if (o == Online.GOOGLE) S.googleOwnClientId else S.msOwnClientId].trim()

    fun clientId(graph: AppGraph, o: Online): String = ownId(graph, o).ifEmpty { graph.host.oauthClientId(o.host).orEmpty() }

    fun available(graph: AppGraph, o: Online): Boolean = clientId(graph, o).isNotEmpty()

    /** The client secret that goes with [clientId]: the person's own with their own id, else the build's. */
    internal fun clientSecret(graph: AppGraph, o: Online): String? =
        if (ownId(graph, o).isNotEmpty()) graph.cachedSecret(o.secretName)?.ifBlank { null }
        else graph.host.oauthClientSecret(o.host)?.ifBlank { null }

    /**
     * One client per service, id and secret, kept for the process: it holds the access token in
     * memory, so each sync does not trade the refresh token again.
     */
    private val clients = HashMap<String, OAuthClient>()
    private val lock = ReentrantLock()

    fun client(graph: AppGraph, o: Online, record: String? = null): OAuthClient {
        val id = record?.substringBefore('\n')?.takeIf { it.isNotBlank() } ?: clientId(graph, o)
        val secret = if (record != null && record.substringBefore('\n').isNotBlank()) record.substringAfter('\n', "").ifBlank { null } else clientSecret(graph, o)
        val name = "${o.name}:$id:${secret.hashCode()}"
        return lock.withLock { clients.getOrPut(name) { OAuthClient(plainHttp(graph), o.service, id, secret) } }
    }

    /**
     * Refresh tokens a service rotated that the secret store could not keep. The old one is
     * spent, so this copy is the only one: kept for the life of the app and saved again on each
     * use, as the phone does.
     */
    private val unsaved = HashMap<Long, String>()

    private fun keep(graph: AppGraph, accountId: Long, token: String) {
        lock.withLock { unsaved[accountId] = token }
        graph.scope.launch {
            if (runCatching { graph.putSecret(tokenName(accountId), token) }.isSuccess) {
                lock.withLock { if (unsaved[accountId] == token) unsaved.remove(accountId) }
            }
        }
    }

    /**
     * JSON with a fresh access token for [a], for the sync engine; null when signed out. Reads
     * the token from the secret cache [com.wasimaster.wmcalendar.shared.startServices] fills, so it
     * needs no suspending call.
     */
    fun rest(graph: AppGraph, a: Account): RestJson? {
        val o = Online.entries.firstOrNull { it.kind == a.kind } ?: return null
        val refresh = lock.withLock { unsaved[a.id] } ?: graph.cachedSecret(tokenName(a.id)) ?: return null
        val c = client(graph, o, graph.cachedSecret(clientName(a.id)))
        return RestJson(plainHttp(graph)) { c.access(lock.withLock { unsaved[a.id] } ?: refresh) { rotated -> keep(graph, a.id, rotated) } }
    }

    sealed interface Result {
        data class Ok(val online: Online, val tokens: Tokens) : Result
        data class Failed(val message: String) : Result
        data object Cancelled : Result
    }

    /**
     * The whole sign-in: the host opens the service's page in the browser and waits for it to
     * come back, and the code it brings is traded for tokens. A redirect that is not this
     * sign-in's (another state) counts as giving up, as anything could have opened it.
     */
    suspend fun signIn(graph: AppGraph, o: Online): Result {
        if (!available(graph, o)) return Result.Failed("This build has no sign-in for ${if (o == Online.GOOGLE) "Google" else "Microsoft"}; add your own client id under Advanced")
        // The person's own secret is read before the client is made, so the cache has it.
        if (ownId(graph, o).isNotEmpty()) graph.secret(o.secretName)
        val session = graph.host.beginRedirect(o.host) ?: return Result.Failed("Signing in is not possible here")
        val pkce = Pkce.make()
        val redirect = session.redirectUri
        val client = client(graph, o)
        val back = try {
            session.await(client.authorizeUrl(pkce, redirect))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return Result.Failed(e.message ?: "The browser could not be opened")
        } ?: return Result.Cancelled
        val q = OAuthClient.parseRedirect(back)
        if (q["state"] != pkce.state) return Result.Cancelled
        q["error"]?.let { return if (it == "access_denied") Result.Cancelled else Result.Failed(q["error_description"] ?: it) }
        val code = q["code"] ?: return Result.Cancelled
        return try {
            Result.Ok(o, client.exchange(code, pkce, redirect))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.Failed(e.message ?: "Signing in failed")
        }
    }

    /** Forgets what is held in memory for [accountId], when its account goes. */
    fun forget(accountId: Long) {
        lock.withLock { unsaved.remove(accountId) }
    }
}
