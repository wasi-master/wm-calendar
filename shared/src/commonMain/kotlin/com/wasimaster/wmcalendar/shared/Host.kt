package com.wasimaster.wmcalendar.shared

import com.wasimaster.wmcalendar.data.Sql
import kotlinx.coroutines.flow.Flow

/**
 * Everything the shared app needs from the machine it runs on. The desktop app (:desktop)
 * and the web app (:web) each implement it once; every screen and service in :shared reaches the
 * platform only through here, so no screen knows which one it is on beyond [kind].
 */
interface Host {
    val kind: HostKind

    /** "0.1.0", shown in About. */
    val appVersion: String

    /** The settings, as plain strings by key. Writes are kept at once (or as soon as the platform can). */
    val keyValue: KeyValueStore

    /** Passwords and sign-in tokens, kept apart from the settings and encrypted where the platform can. */
    val secrets: SecretStore

    /**
     * The calendar's database, opened (and made if new). The desktop keeps it in the app's data
     * folder, shared with the terminal app; the browser keeps it in its own storage.
     */
    suspend fun openDatabase(): Sql

    /**
     * Bumps when another process changed the database (the terminal app writing to the
     * desktop's file, or another browser tab where the browser has no Web Locks). The shared app
     * reloads its lists and redraws.
     */
    val externalChanges: Flow<Unit>

    /**
     * The address a request to [url] should really go to. The browser cannot reach most
     * calendar servers directly (they send no CORS headers), so there this routes through the
     * sync proxy the person set up; the desktop returns [url] as it is.
     */
    fun networkUrl(url: String): String = url

    /** Whether [networkUrl] can reach servers that send no CORS headers: always on the desktop; in a browser, only with a proxy set. */
    val canReachAnyServer: Boolean get() = true

    /** Lets the person pick files to read. Empty when they cancel. */
    suspend fun openFiles(request: OpenRequest): List<PickedFile>

    /** Lets the person save [bytes] (a download in a browser). False when they cancel. */
    suspend fun saveFile(suggestedName: String, mimeType: String, bytes: ByteArray): Boolean

    /** Opens a web page in the person's browser (a new tab in a browser). */
    fun openUrl(url: String)

    fun copyText(text: String)

    /** Asks for leave to show notifications, where the platform asks. True when it may. */
    suspend fun requestNotifications(): Boolean

    /** Shows or replaces the notification with [notice]'s id. */
    fun notify(notice: Notice)

    fun cancelNotice(id: String)

    /** The person pressing a notification or one of its buttons. */
    val noticeActions: Flow<NoticeAction>

    /**
     * Starts an OAuth sign-in: the shared app builds the authorization address with
     * [RedirectSession.redirectUri], then [RedirectSession.await] opens it and waits for the
     * service to send the browser back. Null when this platform cannot sign in to [service].
     */
    suspend fun beginRedirect(service: OAuthService): RedirectSession?

    /** The OAuth client id this build was given for [service], or null when it has none. */
    fun oauthClientId(service: OAuthService): String?

    /**
     * The client secret that goes with [oauthClientId], for services that ask for one even from
     * an installed app (Google's "Desktop app" clients). Not a real secret in a shipped app, which
     * is how Google treats it; null where the service needs none.
     */
    fun oauthClientSecret(service: OAuthService): String? = null

    /** Reads text out of a picture, on this machine, for quick add; null where the platform cannot. */
    suspend fun readImageText(file: PickedFile): String? = null

    /** A file or address the platform was asked to open (a .ics double-clicked, a webcal: link). */
    val incoming: Flow<Incoming>

    /** Puts the app in front (from a notification, the tray, or a second launch). */
    fun bringToFront() {}

    /** Ends the app where that means something (the desktop's Quit). */
    fun quit() {}
}

enum class HostKind { DESKTOP, WEB }

/** A string store: the settings keep every value here as its text. */
interface KeyValueStore {
    fun get(key: String): String?
    fun put(key: String, value: String?)
    fun keys(): Set<String>
}

/** Secrets by name: "account:12:password", "account:12:refresh". */
interface SecretStore {
    suspend fun get(name: String): String?

    /** Keeps [value] under [name]; null deletes it. */
    suspend fun put(name: String, value: String?)
}

data class OpenRequest(
    val title: String,
    /** Extensions without the dot: "ics", "zip", "wmtheme". Empty for any file. */
    val extensions: List<String>,
    val multiple: Boolean = false,
    /** MIME types the browser's picker may filter on as well. */
    val mimeTypes: List<String> = emptyList(),
)

class PickedFile(val name: String, val bytes: ByteArray, val mimeType: String? = null)

/** A reminder (or any other notice) the shared app wants shown. */
data class Notice(
    val id: String,
    val title: String,
    val body: String,
    val buttons: List<NoticeButton> = emptyList(),
    /** Keeps ringing / stays on screen until handled, for an alarm-level reminder. */
    val urgent: Boolean = false,
    val silent: Boolean = false,
)

data class NoticeButton(val id: String, val label: String)

/** [buttonId] is null when the notification itself was pressed. */
data class NoticeAction(val noticeId: String, val buttonId: String?)

enum class OAuthService { GOOGLE, MICROSOFT }

interface RedirectSession {
    /** The redirect address to put in the authorization request: a loopback port on the desktop, the app's own page in a browser. */
    val redirectUri: String

    /** Opens [authorizationUrl] and waits for the redirect; returns the full address it came back on, or null if the person gave up. */
    suspend fun await(authorizationUrl: String): String?
}

sealed interface Incoming {
    data class File(val file: PickedFile) : Incoming
    /** A webcal:, https: (.ics) or other calendar address to subscribe to. */
    data class Subscribe(val url: String) : Incoming
    /** Text to read as quick add reads it (a share, a command line, a URL parameter). */
    data class QuickAdd(val text: String) : Incoming
}
