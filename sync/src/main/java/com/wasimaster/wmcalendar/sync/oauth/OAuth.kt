package com.wasimaster.wmcalendar.sync.oauth

import com.wasimaster.wmcalendar.sync.SyncProblem
import com.wasimaster.wmcalendar.sync.dav.DavHttp
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.jsonObject
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** A service that signs in through the browser: where to send people, and where to trade codes. */
data class OAuthService(
    val authorizeUrl: String,
    val tokenUrl: String,
    val scopes: List<String>,
    val extraAuthorize: Map<String, String> = emptyMap(),
)

/** The two halves of PKCE: the secret kept here and the hash sent with the browser. */
data class Pkce(val verifier: String, val challenge: String, val state: String) {
    companion object {
        private fun b64(b: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(b)

        fun make(random: SecureRandom = SecureRandom()): Pkce {
            val verifier = b64(ByteArray(48).also { random.nextBytes(it) })
            val challenge = b64(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
            return Pkce(verifier, challenge, b64(ByteArray(16).also { random.nextBytes(it) }))
        }
    }
}

data class Tokens(val access: String, val refresh: String?, val expiresAtMs: Long)

/**
 * Codes for tokens and refresh tokens for access tokens, with no client secret unless the
 * person brought their own desktop client. Access tokens are cached in memory only.
 */
class OAuthClient(
    private val http: DavHttp,
    private val service: OAuthService,
    private val clientId: String,
    private val clientSecret: String? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true }
    @Volatile private var cached: Pair<String, Tokens>? = null
    /** The refresh token [cached]'s replaced: a caller may still hold it for a moment, and it no longer works. */
    private var rotatedFrom: String? = null

    fun authorizeUrl(pkce: Pkce, redirect: String, loginHint: String? = null): String {
        val q = linkedMapOf(
            "client_id" to clientId, "redirect_uri" to redirect, "response_type" to "code", "scope" to service.scopes.joinToString(" "),
            "code_challenge" to pkce.challenge, "code_challenge_method" to "S256", "state" to pkce.state,
        ) + service.extraAuthorize + listOfNotNull(loginHint?.let { "login_hint" to it })
        return service.authorizeUrl + "?" + q.entries.joinToString("&") { (k, v) -> "$k=" + URLEncoder.encode(v, "UTF-8") }
    }

    private fun post(form: Map<String, String>): JsonObject {
        val body = (form + listOfNotNull("client_id" to clientId, clientSecret?.let { "client_secret" to it }))
            .entries.joinToString("&") { (k, v) -> "$k=" + URLEncoder.encode(v, "UTF-8") }
        val r = http.request("POST", service.tokenUrl, mapOf("Accept" to "application/json"), body.toByteArray(), "application/x-www-form-urlencoded")
        val text = r.body?.let { String(it) }.orEmpty()
        val o = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
        if (r.code in 400..401) {
            throw SyncProblem("Sign in again: the account no longer lets WM Calendar in (" + ((o?.get("error") as? JsonPrimitive)?.contentOrNull ?: r.code) + ")", SyncProblem.Kind.AUTH)
        }
        if (r.code !in 200..299 || o == null) throw SyncProblem("The sign-in server answered ${r.code}", SyncProblem.Kind.SERVER, com.wasimaster.wmcalendar.sync.IcsSubscriptions.retryAfterOf(r))
        return o
    }

    private fun tokensOf(o: JsonObject, refresh: String?): Tokens {
        val access = (o["access_token"] as? JsonPrimitive)?.contentOrNull ?: throw SyncProblem("No access token came back", SyncProblem.Kind.AUTH)
        val life = (o["expires_in"] as? JsonPrimitive)?.longOrNull ?: 3600
        // A minute's margin, or half the life of a token that lives less than two; never past its end.
        val keep = (if (life > 120) life - 60 else life / 2).coerceIn(1, 366L * 24 * 3600)
        return Tokens(access, (o["refresh_token"] as? JsonPrimitive)?.contentOrNull ?: refresh, clock() + keep * 1000L)
    }

    /** The code the browser brought back, traded for tokens. */
    @Synchronized
    fun exchange(code: String, pkce: Pkce, redirect: String): Tokens =
        tokensOf(post(mapOf("grant_type" to "authorization_code", "code" to code, "code_verifier" to pkce.verifier, "redirect_uri" to redirect)), null)
            .also { cached = (it.refresh ?: "") to it; rotatedFrom = null }

    /**
     * An access token for [refresh]. [onRotated] is told when the service sent a new refresh
     * token in its place (Microsoft does every time, and the old one stops working).
     * One at a time: two refreshes at once would both spend the same refresh token.
     */
    @Synchronized
    fun access(refresh: String, onRotated: (String) -> Unit = {}): String {
        // A caller still holding the token traded in a moment ago gets the one that replaced it.
        val current = cached?.first?.takeIf { refresh == rotatedFrom } ?: refresh
        cached?.let { (r, t) -> if (r == current && clock() < t.expiresAtMs) return t.access }
        val t = tokensOf(post(mapOf("grant_type" to "refresh_token", "refresh_token" to current)), current)
        if (t.refresh != null && t.refresh != current) {
            onRotated(t.refresh)
            rotatedFrom = current
        }
        cached = (t.refresh ?: current) to t
        return t.access
    }

    init {
        synchronized(live) { live += this }
    }

    /** Forgets [access] if it is the token kept here, so the next call fetches another. */
    @Synchronized
    private fun forget(access: String) {
        cached?.let { (r, t) -> if (t.access == access) cached = r to t.copy(expiresAtMs = 0) }
    }

    companion object {
        /** The clients in use, so a token a service refused can be forgotten by the one that issued it. */
        private val live: MutableSet<OAuthClient> = java.util.Collections.newSetFromMap(java.util.WeakHashMap())

        /** [access] was refused (401) before it was due to run out: taken back, or the clock here is off. */
        fun refused(access: String) {
            synchronized(live) { live.toList() }.forEach { it.forget(access) }
        }

        val GOOGLE = OAuthService(
            "https://accounts.google.com/o/oauth2/v2/auth", "https://oauth2.googleapis.com/token",
            listOf("https://www.googleapis.com/auth/calendar", "https://www.googleapis.com/auth/tasks", "openid", "email"),
            // Both, or a second sign-in brings no refresh token.
            mapOf("access_type" to "offline", "prompt" to "select_account consent"),
        )
        val MICROSOFT = OAuthService(
            "https://login.microsoftonline.com/common/oauth2/v2.0/authorize", "https://login.microsoftonline.com/common/oauth2/v2.0/token",
            listOf("offline_access", "Calendars.ReadWrite", "User.Read"),
            mapOf("prompt" to "select_account"),
        )

        /** Reads code and state out of a redirect URL; error when the person said no. */
        fun parseRedirect(url: String): Map<String, String> = url.substringAfter('?', "").substringBefore('#').split('&').filter { '=' in it }
            .associate { it.substringBefore('=') to it.substringAfter('=').let { v -> runCatching { java.net.URLDecoder.decode(v, "UTF-8") }.getOrDefault(v) } }
    }
}

/** JSON over HTTP with a bearer token, for the REST services. */
class RestJson(private val http: DavHttp, private val token: () -> String) {
    private val json = Json { ignoreUnknownKeys = true }

    data class Reply(val code: Int, val body: JsonObject?, val etag: String?)

    fun call(method: String, url: String, body: JsonObject? = null, headers: Map<String, String> = emptyMap()): Reply {
        fun send(bearer: String) = http.request(method, url, headers + ("Authorization" to "Bearer $bearer") + ("Accept" to "application/json"),
            body?.toString()?.toByteArray(), if (body != null) "application/json; charset=utf-8" else null)
        val bearer = token()
        var r = send(bearer)
        // A token taken back before it ran out: once more with a fresh one, if one comes.
        if (r.code == 401) {
            OAuthClient.refused(bearer)
            val next = token()
            if (next != bearer) r = send(next)
        }
        val wait = com.wasimaster.wmcalendar.sync.IcsSubscriptions.retryAfterOf(r)
        val parsed = r.body?.takeIf { it.isNotEmpty() }?.let { runCatching { json.parseToJsonElement(String(it)).jsonObject }.getOrNull() }
        when (r.code) {
            401 -> throw SyncProblem("Sign in again: the account's access ran out or was taken back", SyncProblem.Kind.AUTH)
            403 -> if (parsed?.toString()?.contains("rateLimit", true) == true || parsed?.toString()?.contains("quota", true) == true)
                throw SyncProblem("The service asked to slow down; trying again later", SyncProblem.Kind.SERVER)
            429 -> throw SyncProblem("The service asked to slow down; trying again later", SyncProblem.Kind.SERVER, wait)
            in 500..599 -> throw SyncProblem("The service answered ${r.code}", SyncProblem.Kind.SERVER, wait)
        }
        return Reply(r.code, parsed, r.header("ETag") ?: (parsed?.get("etag") as? JsonPrimitive)?.contentOrNull)
    }

    fun get(url: String) = call("GET", url)
}

