package com.wasimaster.wmcalendar.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** The real network on the phone: redirects followed, gzip handled, bodies capped at [maxBytes]. */
class OkHttp(private val maxBytes: Long = 20L * 1024 * 1024) : Http {
    private val client = shared

    override suspend fun get(url: String, headers: Map<String, String>): HttpResponse = withContext(Dispatchers.IO) { fetch(url, headers) }

    private fun fetch(url: String, headers: Map<String, String>): HttpResponse {
        // OkHttp throws IllegalArgumentException for an address it cannot read, which callers
        // (catching IOException, as this interface promises) would not expect.
        val target = url.toHttpUrlOrNull() ?: throw IOException("Not a web address: $url")
        val req = Request.Builder().url(target).apply {
            header("User-Agent", "WMCalendar/1 (Android)")
            header("Accept", "text/calendar, application/ics, text/plain;q=0.8, */*;q=0.5")
            // A value OkHttp refuses (a line break, or a byte outside ASCII in an ETag a server sent
            // before) is left out rather than failing every refresh: these are only conditions.
            headers.forEach { (k, v) -> runCatching { header(k, v) } }
        }.build()
        client.newCall(req).execute().use { res ->
            // A redirect from https down to plain http would bring the calendar in unprotected.
            if (target.isHttps && !res.request.url.isHttps) throw IOException("The server sent the calendar on to an unencrypted address")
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

    companion object {
        /**
         * One client for every fetch, so connections and threads are shared. A whole fetch is
         * capped too: the read timeout alone lets a server that sends a byte a minute hold a
         * refresh forever.
         */
        private val shared: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .callTimeout(5, TimeUnit.MINUTES)
                .followRedirects(true)
                .followSslRedirects(true)
                .build()
        }
    }
}
