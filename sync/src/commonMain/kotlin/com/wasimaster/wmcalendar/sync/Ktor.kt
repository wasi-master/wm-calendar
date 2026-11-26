package com.wasimaster.wmcalendar.sync

import com.wasimaster.wmcalendar.engine.platform.ReentrantLock
import com.wasimaster.wmcalendar.engine.platform.withLock
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.content.ByteArrayContent
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.io.IOException

/*
 * What KtorHttp, KtorPlainHttp and KtorDavHttp share: one client for the process, one
 * exchange of a request for an answer, and reading a body only so far. Redirects are followed
 * by each of them by hand, as the OkHttp ones do, so a redirect is judged against the address
 * asked for, not against the proxy a browser may send it through.
 */

/** The platform's engine, picked by Ktor (OkHttp or Java on the desktop, fetch in a browser, Darwin or Curl natively). */
internal val defaultKtorClient: HttpClient by lazy { HttpClient() }

/**
 * [this] with redirects left to the caller, every status an answer, and the given timeouts (null: none).
 * Each `config` is a client of its own that is never closed, so those made from [defaultKtorClient]
 * are made once per set of timeouts and shared: the apps make a KtorDavHttp or KtorPlainHttp per sync.
 */
internal fun HttpClient.configured(connectMs: Long, socketMs: Long, requestMs: Long?): HttpClient {
    if (this !== defaultKtorClient) return withSettings(connectMs, socketMs, requestMs)
    return configuredLock.withLock { configuredClients.getOrPut(Triple(connectMs, socketMs, requestMs)) { withSettings(connectMs, socketMs, requestMs) } }
}

private val configuredLock = ReentrantLock()
private val configuredClients = HashMap<Triple<Long, Long, Long?>, HttpClient>()

private fun HttpClient.withSettings(connectMs: Long, socketMs: Long, requestMs: Long?): HttpClient = config {
    followRedirects = false
    expectSuccess = false
    install(HttpTimeout) {
        connectTimeoutMillis = connectMs
        socketTimeoutMillis = socketMs
        requestTimeoutMillis = requestMs
    }
}

/** An answer as the Ktor classes hand it on: headers as received, the body when it was read. */
internal class Answer(val code: Int, val headers: List<Pair<String, String>>, val body: ByteArray?) {
    fun header(name: String): String? = headers.lastOrNull { it.first.equals(name, ignoreCase = true) }?.second

    /** As OkHttp's toMultimap, joined: names in lower case, values of one name joined by ", ". */
    fun joined(): Map<String, String> {
        val out = LinkedHashMap<String, MutableList<String>>()
        for ((k, v) in headers) out.getOrPut(k.lowercase()) { ArrayList() } += v
        return out.mapValues { it.value.joinToString(", ") }
    }
}

/** Headers OkHttp works out from the body itself, and Ktor refuses to be given. */
private val BODY_HEADERS = setOf("content-type", "content-length", "transfer-encoding")

/** Sets [name] to [value] in [headers], replacing any of that name, as OkHttp's Request.Builder.header does. */
internal fun MutableList<Pair<String, String>>.setHeader(name: String, value: String) {
    removeAll { it.first.equals(name, ignoreCase = true) }
    add(name to value)
}

/**
 * Sends [method] to [target] (already rewritten for a proxy, if there is one) and hands the
 * status, headers, Content-Length and body to [read] while the answer is open.
 */
internal suspend fun <T> HttpClient.exchange(
    method: String,
    target: String,
    headers: List<Pair<String, String>>,
    body: ByteArray?,
    contentType: String?,
    read: suspend (code: Int, headers: List<Pair<String, String>>, length: Long?, body: ByteReadChannel) -> T,
): T = network {
    prepareRequest {
        url(target)
        this.method = HttpMethod(method)
        for ((k, v) in headers) if (k.lowercase() !in BODY_HEADERS) this.headers.append(k, v)
        if (body != null) setBody(ByteArrayContent(body, contentType?.let { runCatching { ContentType.parse(it) }.getOrNull() }))
    }.execute { r ->
        val hs = r.headers.entries().flatMap { (k, vs) -> vs.map { k to it } }
        val length = hs.lastOrNull { it.first.equals("Content-Length", ignoreCase = true) }?.second?.trim()?.toLongOrNull()
        read(r.status.value, hs, length, r.bodyAsChannel())
    }
}

/**
 * [block] with what the engine threw as an [IOException], as the interfaces promise: a
 * browser's fetch fails with errors of its own. Cancellation and the sources' own problems pass.
 */
internal suspend fun <T> network(block: suspend () -> T): T = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: IOException) {
    throw e
} catch (e: SyncProblem) {
    throw e
} catch (e: Exception) {
    throw IOException(e.message ?: "No connection", e)
}

/** The whole body, or null as soon as it is longer than [max]. */
internal suspend fun ByteReadChannel.readCapped(max: Long): ByteArray? {
    val sink = ByteSink(8192)
    val buf = ByteArray(8192)
    while (true) {
        val n = readAvailable(buf, 0, buf.size)
        if (n < 0) break
        if (n == 0) {
            if (isClosedForRead) break
            continue
        }
        if (sink.size.toLong() + n > max) return null
        sink.write(buf, 0, n)
    }
    return sink.toByteArray()
}

/*
 * The web app's CORS proxy (web/proxy) follows redirects itself and says where it ended in
 * X-Final-URL, and passes a server's WWW-Authenticate on as X-WWW-Authenticate, so the
 * browser does not ask for a password itself. Both are read only from an answer that came
 * through the proxy, that is when the address was rewritten.
 */

/** Where the proxy ended up, from X-Final-URL, when [proxied] and it names a web address. */
internal fun proxiedFinalUrl(proxied: Boolean, headers: List<Pair<String, String>>): WebUrl? =
    if (!proxied) null else headers.lastOrNull { it.first.equals("X-Final-URL", ignoreCase = true) }?.second?.let { WebUrl.parse(it) }

/** The server's sign-in challenges: WWW-Authenticate, or, when [proxied] and there is none, the proxy's X-WWW-Authenticate. */
internal fun challenges(proxied: Boolean, headers: List<Pair<String, String>>): List<String> {
    val direct = headers.filter { it.first.equals("WWW-Authenticate", ignoreCase = true) }.map { it.second }
    if (direct.isNotEmpty() || !proxied) return direct
    return headers.filter { it.first.equals("X-WWW-Authenticate", ignoreCase = true) }.map { it.second }
}

/** The statuses OkHttp follows when it follows redirects. */
internal val FOLLOWED = setOf(300, 301, 302, 303, 307, 308)
