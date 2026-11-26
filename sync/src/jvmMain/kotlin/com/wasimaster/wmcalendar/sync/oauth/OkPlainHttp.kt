package com.wasimaster.wmcalendar.sync.oauth

import com.wasimaster.wmcalendar.sync.HttpResponse
import com.wasimaster.wmcalendar.sync.SyncProblem
import com.wasimaster.wmcalendar.sync.dav.DavHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Plain HTTPS for the REST services and token endpoints, on the phone; the bearer token is added by [RestJson]. */
class OkPlainHttp(private val maxBytes: Long = 50L * 1024 * 1024) : DavHttp {
    private val client = shared

    override suspend fun request(method: String, url: String, headers: Map<String, String>, body: ByteArray?, contentType: String?): HttpResponse =
        withContext(Dispatchers.IO) { send(method, url, headers, body, contentType) }

    private fun send(method: String, url: String, headers: Map<String, String>, body: ByteArray?, contentType: String?): HttpResponse {
        // OkHttp throws IllegalArgumentException for an address or a header it cannot send (a
        // next-page link from a service, a line break in a value): a sync problem, not a crash.
        val target = url.toHttpUrlOrNull() ?: throw SyncProblem("Not a web address: $url", SyncProblem.Kind.SERVER)
        val rb = body?.toRequestBody(contentType?.toMediaTypeOrNull()) ?: if (method in setOf("POST", "PUT", "PATCH")) ByteArray(0).toRequestBody(null) else null
        val b = Request.Builder().url(target).method(method, rb).header("User-Agent", "WMCalendar/1 (Android)")
        try {
            headers.forEach { (k, v) -> b.header(k, v) }
        } catch (e: IllegalArgumentException) {
            throw SyncProblem(e.message ?: "A header could not be sent", SyncProblem.Kind.SERVER)
        }
        return try {
            client.newCall(b.build()).execute().use { r ->
                // Answers are held whole; a reply without end (a broken proxy, a captive portal) stops at the cap.
                val src = r.body.source()
                src.request(maxBytes + 1)
                if (src.buffer.size > maxBytes) throw SyncProblem("The service sent more than ${maxBytes / 1_048_576} MB at once", SyncProblem.Kind.SERVER)
                HttpResponse(r.code, r.headers.toMap(), src.buffer.readByteArray(), r.request.url.toString())
            }
        } catch (e: IOException) {
            throw SyncProblem(e.message ?: "No connection", SyncProblem.Kind.NETWORK)
        }
    }

    companion object {
        /**
         * One client for every instance: the app's sign-in makes one per
         * sync, and each OkHttpClient keeps its own connection pool and threads.
         */
        private val shared: OkHttpClient by lazy {
            OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).callTimeout(3, TimeUnit.MINUTES).build()
        }
    }
}
