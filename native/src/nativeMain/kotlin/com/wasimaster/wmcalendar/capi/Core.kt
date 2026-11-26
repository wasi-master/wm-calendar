package com.wasimaster.wmcalendar.capi

import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.data.Sql
import com.wasimaster.wmcalendar.engine.Account
import com.wasimaster.wmcalendar.engine.SourceKind
import com.wasimaster.wmcalendar.engine.platform.ReentrantLock
import com.wasimaster.wmcalendar.engine.platform.withLock
import com.wasimaster.wmcalendar.sqlite.SqliteSql
import com.wasimaster.wmcalendar.sqlite.openCalendarDatabase
import com.wasimaster.wmcalendar.sync.KtorHttp
import com.wasimaster.wmcalendar.sync.SyncEngine
import com.wasimaster.wmcalendar.sync.SyncProblem
import com.wasimaster.wmcalendar.sync.dav.DavHttp
import com.wasimaster.wmcalendar.sync.dav.KtorDavHttp
import com.wasimaster.wmcalendar.sync.oauth.KtorPlainHttp
import com.wasimaster.wmcalendar.sync.oauth.OAuthClient
import com.wasimaster.wmcalendar.sync.oauth.RestJson
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Everything one open data folder holds: the store, its settings and secrets, and sync. */
internal class State(val dir: String, val sql: Sql, val store: CalendarStore, val settings: Settings, val secrets: Secrets) {
    val zone: TimeZone get() = TimeZone.currentSystemDefault()
    val signIn = SignIn(settings, secrets)

    val sync = SyncEngine(
        store,
        KtorHttp(),
        davFor = { a: Account -> davFor(a) },
        restFor = { a: Account -> signIn.rest(a) },
    )

    private fun davFor(a: Account): DavHttp? = secrets.get("dav:${a.id}")?.let { KtorDavHttp(a.user, it) }

    /** Applies the settings the store itself reads, as the phone does when it opens. */
    fun applySettings() {
        store.tasksInViews = settings.bool("tasks_in_views", true)
        store.doneTasksInViews = settings.bool("done_tasks_in_views", true)
        store.foldDuplicates = settings.bool("fold_duplicates", true)
    }
}

/**
 * Google and Microsoft accounts the desktop app signed in to: the refresh token it kept under
 * `oauth:<account id>`, traded here for access tokens as the phone's SignIn does. A refresh
 * token only works with the client id that got it, so the id is the one the desktop kept beside
 * the token (`oauth_client:<account id>`, "id" or "id\nsecret"); for an account signed in before
 * that was kept, the person's own (`google_own_client_id`, `ms_own_client_id` in settings), or
 * the build's, passed to this app as WMCAL_GOOGLE_CLIENT_ID and WMCAL_MS_CLIENT_ID.
 */
internal class SignIn(private val settings: Settings, private val secrets: Secrets) {
    private val lock = ReentrantLock()
    private val clients = HashMap<String, OAuthClient>()

    /** Rotated refresh tokens the secret store would not take: kept for this process, saved again at each use. */
    private val unsaved = HashMap<Long, String>()

    private fun keep(accountId: Long, token: String) {
        val saved = runCatching { secrets.put(tokenName(accountId), token) }.getOrDefault(false)
        lock.withLock {
            if (saved) unsaved.remove(accountId) else unsaved[accountId] = token
            Unit
        }
    }

    fun rest(a: Account): RestJson? {
        val google = when (a.kind) {
            SourceKind.GOOGLE -> true
            SourceKind.MSGRAPH -> false
            else -> return null
        }
        val kept = secrets.get("oauth_client:${a.id}")?.takeIf { it.substringBefore('\n').isNotBlank() }
        val own = settings[if (google) "google_own_client_id" else "ms_own_client_id"]?.trim().orEmpty()
        val id = kept?.substringBefore('\n')?.trim()
            ?: own.ifEmpty { Files.env(if (google) "WMCAL_GOOGLE_CLIENT_ID" else "WMCAL_MS_CLIENT_ID")?.trim().orEmpty() }
        if (id.isEmpty()) return null
        val secret = when {
            kept != null -> kept.substringAfter('\n', "").ifBlank { null }
            own.isNotEmpty() -> secrets.get(if (google) "oauth_google_secret" else "oauth_ms_secret")?.ifBlank { null }
            else -> null
        }
        lock.withLock { unsaved[a.id] }?.let { keep(a.id, it) }
        val refresh = lock.withLock { unsaved[a.id] } ?: secrets.get(tokenName(a.id)) ?: return null
        val service = if (google) OAuthClient.GOOGLE else OAuthClient.MICROSOFT
        val client = lock.withLock { clients.getOrPut("$google:$id:${secret.hashCode()}") { OAuthClient(KtorPlainHttp(), service, id, secret) } }
        return RestJson(KtorPlainHttp()) { client.access(refresh) { rotated -> keep(a.id, rotated) } }
    }

    companion object {
        fun tokenName(accountId: Long) = "oauth:$accountId"
    }
}

/**
 * The one store of the process and the calls on it. Every call runs to its end before it
 * answers (runBlocking), under one lock; the calls that wait on the network (sync, subscribe,
 * caldav_add) hold the lock only to find the store, so the terminal can keep reading while a
 * sync runs on another of its threads. Nothing is ever thrown across the C boundary: every
 * failure is an answer with state "error".
 */
internal object Core {
    private val lock = ReentrantLock()
    private var state: State? = null

    /** Network calls under way, so wmcal_close does not close the database under them. */
    private var running = 0

    private val NETWORK = setOf("sync", "subscribe", "caldav_add")

    fun open(dir: String): String = answer {
        lock.withLock {
            if (dir.isBlank()) throw ApiError("no_data_dir", "No data folder given")
            val d = dir.trimEnd('/')
            val open = state
            if (open != null && open.dir == d) return@withLock runBlocking { Api.status(open) }
            closeLocked()
            Files.ensureDir(d)
            val sql = openCalendarDatabase("$d/calendar.db")
            val store = CalendarStore(sql)
            val s = State(d, sql, store, Settings("$d/settings.json"), Secrets(d))
            s.applySettings()
            runBlocking {
                // As the phone does on first start: one calendar, so an event can be saved at once.
                store.ensureStarterCalendar(STARTER_ACCOUNT, STARTER_CALENDAR, STARTER_COLOR)
                state = s
                Api.status(s)
            }
        }
    }

    fun call(method: String, argsJson: String?): String = answer {
        val args = parseArgs(argsJson)
        if (method in NETWORK) {
            val s = lock.withLock {
                val s = state ?: throw ApiError("not_open", "wmcal_open was not called")
                running++
                s
            }
            try {
                runBlocking { Api.network(s, method, args) }
            } finally {
                lock.withLock { running-- }
            }
        } else {
            lock.withLock {
                val s = state ?: throw ApiError("not_open", "wmcal_open was not called")
                runBlocking { Api.call(s, method, args) }
            }
        }
    }

    fun close() {
        runCatching { lock.withLock { closeLocked() } }
    }

    private fun closeLocked() {
        val s = state ?: return
        state = null
        // A sync still running keeps the database it has; the process is ending anyway.
        if (running == 0) runCatching { (s.sql as? SqliteSql)?.close() }
    }

    private fun parseArgs(text: String?): JsonObject {
        if (text.isNullOrBlank()) return JsonObject(emptyMap())
        val e = runCatching { Json.parseToJsonElement(text) }.getOrElse { throw ApiError("bad_json", "The arguments are not JSON") }
        return e as? JsonObject ?: throw ApiError("bad_json", "The arguments must be a JSON object")
    }

    /** Runs [block] and wraps what it gives in the answer envelope; a throw becomes an error answer. */
    private fun answer(block: () -> JsonElement?): String = try {
        val body = block()
        buildJsonObject {
            put("state", "ok")
            put("version", API_VERSION)
            put("json", body ?: JsonNull)
        }.toString()
    } catch (t: Throwable) {
        failure(t)
    }

    private fun failure(t: Throwable): String {
        val (code, message) = when (t) {
            is ApiError -> t.code to (t.message ?: t.code)
            is SyncProblem -> ("sync_" + t.kind.name.lowercase()) to (t.message ?: "Sync failed")
            is IllegalArgumentException -> "bad_args" to (t.message ?: "Bad arguments")
            is IllegalStateException -> (t.message?.takeIf { it.matches(Regex("[a-z_]+")) } ?: "failed") to (t.message ?: "Failed")
            else -> "failed" to (t.message ?: t::class.simpleName ?: "Failed")
        }
        return runCatching {
            buildJsonObject {
                put("state", "error")
                put("version", API_VERSION)
                put("error", code)
                put("message", message)
            }.toString()
        }.getOrDefault("{\"state\":\"error\",\"error\":\"failed\",\"message\":\"\"}")
    }

    const val API_VERSION = 1
    private const val STARTER_ACCOUNT = "On this computer"
    private const val STARTER_CALENDAR = "Personal"
    private val STARTER_COLOR = 0xFF1E5BC6L.toInt()
}
