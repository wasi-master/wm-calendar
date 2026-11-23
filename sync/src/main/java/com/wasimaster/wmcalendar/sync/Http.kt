package com.wasimaster.wmcalendar.sync

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** What a fetch returned. [body] is null for 304 Not Modified. */
data class HttpResponse(val code: Int, val headers: Map<String, String>, val body: ByteArray?, val finalUrl: String) {
    fun header(name: String): String? = headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
}

/** The network, narrowed to what sources need, so tests can stand in for it. */
fun interface Http {
    /** GETs [url] with [headers]. Throws [IOException] when nothing came back at all. */
    fun get(url: String, headers: Map<String, String>): HttpResponse
}

/** The real network: redirects followed, gzip handled, bodies capped at [maxBytes]. */
class OkHttp(private val maxBytes: Long = 20L * 1024 * 1024) : Http {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    override fun get(url: String, headers: Map<String, String>): HttpResponse {
        val req = Request.Builder().url(url).apply {
            header("User-Agent", "WMCalendar/1 (Android)")
            header("Accept", "text/calendar, application/ics, text/plain;q=0.8, */*;q=0.5")
            headers.forEach { (k, v) -> header(k, v) }
        }.build()
        client.newCall(req).execute().use { res ->
            val len = res.body.contentLength()
            if (len > maxBytes) throw IOException("The file is ${len / 1_048_576} MB, more than the ${maxBytes / 1_048_576} MB a calendar may be")
            val bytes = if (res.code == 304) null else res.body.source().let { src ->
                // Read one byte past the cap: if it arrives, the file is too big.
                src.request(maxBytes + 1)
                if (src.buffer.size > maxBytes) throw IOException("The file is larger than ${maxBytes / 1_048_576} MB")
                src.buffer.readByteArray()
            }
            return HttpResponse(res.code, res.headers.toMultimap().mapValues { it.value.joinToString(", ") }, bytes, res.request.url.toString())
        }
    }
}
