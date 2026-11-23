package com.wasimaster.wmcalendar.sync.oauth

import com.wasimaster.wmcalendar.sync.HttpResponse
import com.wasimaster.wmcalendar.sync.SyncProblem
import com.wasimaster.wmcalendar.sync.dav.DavHttp
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Plain HTTPS for the REST services and token endpoints; the bearer token is added by [RestJson]. */
class OkPlainHttp : DavHttp {
    private val client = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()

    override fun request(method: String, url: String, headers: Map<String, String>, body: ByteArray?, contentType: String?): HttpResponse {
        val rb = body?.toRequestBody(contentType?.toMediaTypeOrNull()) ?: if (method in setOf("POST", "PUT", "PATCH")) ByteArray(0).toRequestBody(null) else null
        val b = Request.Builder().url(url).method(method, rb).header("User-Agent", "WMCalendar/1 (Android)")
        headers.forEach { (k, v) -> b.header(k, v) }
        return try {
            client.newCall(b.build()).execute().use { r -> HttpResponse(r.code, r.headers.toMap(), r.body.bytes(), r.request.url.toString()) }
        } catch (e: IOException) {
            throw SyncProblem(e.message ?: "No connection", SyncProblem.Kind.NETWORK)
        }
    }
}
