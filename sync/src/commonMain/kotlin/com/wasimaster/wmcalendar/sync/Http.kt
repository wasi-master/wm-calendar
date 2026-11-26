package com.wasimaster.wmcalendar.sync

/** What a fetch returned. [body] is null for 304 Not Modified. */
data class HttpResponse(val code: Int, val headers: Map<String, String>, val body: ByteArray?, val finalUrl: String) {
    fun header(name: String): String? = headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
}

/**
 * The network, narrowed to what sources need, so tests can stand in for it. Suspending, as a
 * browser has no blocking calls: [OkHttp] on the phone, [KtorHttp] everywhere else.
 */
interface Http {
    /** GETs [url] with [headers]. Throws [kotlinx.io.IOException] when nothing came back at all. */
    suspend fun get(url: String, headers: Map<String, String>): HttpResponse
}

/**
 * An [Http] from a lambda, for tests and small adapters: `Http { url, headers -> ... }`. A plain
 * interface and this function rather than a `fun interface`, which cannot hold a suspend function.
 */
fun Http(block: suspend (url: String, headers: Map<String, String>) -> HttpResponse): Http = object : Http {
    override suspend fun get(url: String, headers: Map<String, String>): HttpResponse = block(url, headers)
}
