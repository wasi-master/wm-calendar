package com.wasimaster.wmcalendar.sync

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.wasimaster.wmcalendar.BuildConfig
import com.wasimaster.wmcalendar.Wiring
import com.wasimaster.wmcalendar.engine.Account
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.platform.Secrets
import com.wasimaster.wmcalendar.settings.S
import com.wasimaster.wmcalendar.sync.oauth.OAuthClient
import com.wasimaster.wmcalendar.sync.oauth.OAuthService
import com.wasimaster.wmcalendar.sync.oauth.OkPlainHttp
import com.wasimaster.wmcalendar.sync.oauth.Pkce
import com.wasimaster.wmcalendar.sync.oauth.RestJson
import com.wasimaster.wmcalendar.sync.oauth.Tokens
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.ConcurrentHashMap

/** The services signed in to through the browser. */
enum class Online(val kind: SourceKind, val service: OAuthService, val secretName: String) {
    GOOGLE(SourceKind.GOOGLE, OAuthClient.GOOGLE, "oauth_google_secret"),
    MICROSOFT(SourceKind.MSGRAPH, OAuthClient.MICROSOFT, "oauth_ms_secret"),
}

/**
 * Signing in to Google or Microsoft in the person's own browser with PKCE, never a WebView,
 * so WM Calendar never sees the password. What is kept is the refresh token, sealed in
 * [Secrets] and left out of backups.
 *
 * The built-in ids come in at build time (`wmcalendar.googleClientId`, `wmcalendar.msClientId`);
 * a build without one does not offer that service. Anyone can bring their own id instead: it
 * signs in through a one-time listener on this phone's loopback address, which Google's
 * desktop clients and Microsoft's public clients both accept.
 */
object SignIn {
    private const val MS_REDIRECT = "wmcalendar://oauth"

    fun ownId(context: Context, o: Online): String = Wiring.prefs(context)[if (o == Online.GOOGLE) S.googleOwnClientId else S.msOwnClientId].trim()

    fun clientId(context: Context, o: Online): String = ownId(context, o).ifEmpty { if (o == Online.GOOGLE) BuildConfig.GOOGLE_CLIENT_ID else BuildConfig.MS_CLIENT_ID }

    fun available(context: Context, o: Online) = !BuildConfig.OFFLINE && clientId(context, o).isNotEmpty()

    private fun builtInRedirect(o: Online): String = when (o) {
        // An iOS-type client: Google sends the code back on the reversed id as a scheme.
        Online.GOOGLE -> "com.googleusercontent.apps." + BuildConfig.GOOGLE_CLIENT_ID.removeSuffix(".apps.googleusercontent.com") + ":/oauth2redirect"
        Online.MICROSOFT -> MS_REDIRECT
    }

    private val clients = ConcurrentHashMap<String, OAuthClient>()

    fun client(context: Context, o: Online): OAuthClient {
        val id = clientId(context, o)
        val secret = if (ownId(context, o).isNotEmpty()) Secrets.get(context, o.secretName)?.ifBlank { null } else null
        return clients.getOrPut("${o.name}:$id:${secret != null}") { OAuthClient(OkPlainHttp(), o.service, id, secret) }
    }

    fun tokenName(accountId: Long) = "oauth:$accountId"

    /** JSON with a fresh access token for [a], for the sync engine. */
    fun rest(context: Context, a: Account): RestJson? {
        val o = Online.entries.firstOrNull { it.kind == a.kind } ?: return null
        val refresh = Secrets.get(context, tokenName(a.id)) ?: return null
        val c = client(context, o)
        return RestJson(OkPlainHttp()) { c.access(refresh) { rotated -> Secrets.put(context, tokenName(a.id), rotated) } }
    }

    sealed interface Result {
        data class Ok(val online: Online, val tokens: Tokens) : Result
        data class Failed(val message: String) : Result
        data object Cancelled : Result
    }

    private val _result = MutableStateFlow<Result?>(null)
    val result: StateFlow<Result?> = _result
    fun consume() { _result.value = null }

    private data class Pending(val online: Online, val pkce: Pkce, val redirect: String)
    @Volatile private var pending: Pending? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Survives the app being killed while the browser is in front; never backed up. */
    private fun file(context: Context) = File(context.noBackupFilesDir, "oauth_pending")

    fun start(activity: Activity, o: Online): Boolean {
        val pkce = Pkce.make()
        val own = ownId(activity, o).isNotEmpty()
        val redirect: String
        if (own) {
            // A one-time listener on 127.0.0.1 takes the browser's redirect.
            val socket = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
            redirect = "http://127.0.0.1:${socket.localPort}/"
            scope.launch { listen(activity.applicationContext, socket) }
        } else redirect = builtInRedirect(o)
        val p = Pending(o, pkce, redirect)
        pending = p
        runCatching { file(activity).writeText(listOf(o.name, pkce.verifier, pkce.challenge, pkce.state, redirect).joinToString("\n")) }
        val url = client(activity, o).authorizeUrl(pkce, redirect)
        return runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    }

    private fun listen(context: Context, socket: ServerSocket) {
        socket.use { s ->
            s.soTimeout = 10 * 60 * 1000
            val conn = runCatching { s.accept() }.getOrNull() ?: return
            conn.use { c ->
                val line = c.getInputStream().bufferedReader().readLine().orEmpty()
                val path = line.split(" ").getOrNull(1).orEmpty()
                val page = "<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width'><body style='font:18px sans-serif;padding:32px'>Signed in. You can go back to WM Calendar.</body>"
                c.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${page.toByteArray().size}\r\nConnection: close\r\n\r\n$page").toByteArray())
                deliver(context, "http://127.0.0.1$path")
                // Bring the app back over the browser.
                context.startActivity(Intent(context, com.wasimaster.wmcalendar.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            }
        }
    }

    private fun restore(context: Context): Pending? = runCatching {
        val l = file(context).readText().split("\n")
        Pending(Online.valueOf(l[0]), Pkce(l[1], l[2], l[3]), l[4])
    }.getOrNull()

    /** The redirect the browser came back with. */
    fun deliver(context: Context, url: String) {
        val p = pending ?: restore(context) ?: return
        val q = OAuthClient.parseRedirect(url)
        // Anything can open wmcalendar://oauth (a web page, another app) or reach the loopback port:
        // a redirect for another request is ignored, so it cannot cancel the sign-in under way.
        if (q["state"] != p.pkce.state) return
        pending = null
        file(context).delete()
        q["error"]?.let { _result.value = if (it == "access_denied") Result.Cancelled else Result.Failed(q["error_description"] ?: it); return }
        val code = q["code"] ?: run { _result.value = Result.Cancelled; return }
        scope.launch {
            _result.value = runCatching { Result.Ok(p.online, client(context, p.online).exchange(code, p.pkce, p.redirect)) }
                .getOrElse { Result.Failed(it.message ?: it.javaClass.simpleName) }
        }
    }
}
