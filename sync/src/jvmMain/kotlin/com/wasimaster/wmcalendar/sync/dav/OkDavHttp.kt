package com.wasimaster.wmcalendar.sync.dav

import com.wasimaster.wmcalendar.sync.HttpResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Authenticator
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.Route
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

/** The real network on the phone, signing in with Basic or Digest as the server asks. */
class OkDavHttp(private val user: String, private val password: String) : DavHttp {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(false)
        .authenticator(DigestOrBasic(user, password))
        .build()

    /** For a host the password does not belong to: it never answers a 401 with it. */
    private val anonymous = client.newBuilder().authenticator(Authenticator.NONE).build()

    override suspend fun request(method: String, url: String, headers: Map<String, String>, body: ByteArray?, contentType: String?): HttpResponse =
        withContext(Dispatchers.IO) { send(method, url, headers, body, contentType) }

    private fun send(method: String, url: String, headers: Map<String, String>, body: ByteArray?, contentType: String?): HttpResponse {
        var target = url
        // Redirects followed by hand, so PROPFIND stays PROPFIND (OkHttp would turn it into GET).
        repeat(5) {
            // The password goes only where it was meant to: the address asked for, or another host of the same site (iCloud sends
            // caldav.icloud.com on to p12-caldav.icloud.com), and never from https down to plain http.
            val trusted = sameSite(url, target)
            val b = Request.Builder().url(target)
                .method(method, body?.toRequestBody(contentType?.toMediaTypeOrNull()) ?: if (method in setOf("PROPFIND", "REPORT", "PUT")) ByteArray(0).toRequestBody() else null)
                .header("User-Agent", "WMCalendar/1 (Android)")
            // Basic up front over TLS: most servers want it and it saves a round trip.
            if (trusted && password.isNotEmpty() && target.startsWith("https://")) b.header("Authorization", Credentials.basic(user, password, Charsets.UTF_8))
            headers.forEach { (k, v) -> b.header(k, v) }
            (if (trusted) client else anonymous).newCall(b.build()).execute().use { res ->
                if (res.code in setOf(301, 302, 307, 308)) {
                    val loc = res.header("Location") ?: return HttpResponse(res.code, flatten(res), null, target)
                    target = res.request.url.resolve(loc)?.toString() ?: loc
                    return@repeat
                }
                return HttpResponse(res.code, flatten(res), res.body.bytes(), res.request.url.toString())
            }
        }
        throw java.io.IOException("Too many redirects")
    }

    private fun flatten(res: Response) = res.headers.toMultimap().mapValues { it.value.joinToString(", ") }

    companion object {
        fun sameSite(origin: String, target: String): Boolean {
            val a = origin.toHttpUrlOrNull() ?: return false
            val b = target.toHttpUrlOrNull() ?: return false
            if (a.isHttps && !b.isHttps) return false
            if (a.host == b.host) return true
            val site = site(a) ?: return false
            return site == site(b)
        }

        /** The registrable domain ("icloud.com", "example.co.uk"); null for an address or a bare name. */
        private fun site(u: HttpUrl): String? = runCatching { u.topPrivateDomain() }.getOrNull()
    }
}

/** Answers a 401: Digest when the server offers it, otherwise Basic. Gives up after one try. */
private class DigestOrBasic(private val user: String, private val password: String) : Authenticator {
    private val random = SecureRandom()

    override fun authenticate(route: Route?, response: Response): Request? {
        if (response.request.header("X-Auth-Tried") != null) return null
        val challenges = response.headers("WWW-Authenticate")
        val digest = challenges.firstOrNull { it.startsWith("Digest", ignoreCase = true) }
        val auth = if (digest != null) digest(response.request, digest) else Credentials.basic(user, password, Charsets.UTF_8)
        return response.request.newBuilder().header("Authorization", auth).header("X-Auth-Tried", "1").build()
    }

    private fun digest(req: Request, challenge: String): String {
        val p = Regex("""(\w+)=(?:"([^"]*)"|([^,\s]*))""").findAll(challenge.substringAfter(' ')).associate { it.groupValues[1].lowercase() to (it.groupValues[2].ifEmpty { it.groupValues[3] }) }
        val realm = p["realm"] ?: ""
        val nonce = p["nonce"] ?: ""
        val qop = p["qop"]?.split(',')?.map { it.trim() }?.firstOrNull { it == "auth" }
        val algorithm = p["algorithm"] ?: "MD5"
        val uri = req.url.encodedPath + (req.url.encodedQuery?.let { "?$it" } ?: "")
        fun md5(s: String) = MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
        val cnonce = ByteArray(8).also(random::nextBytes).joinToString("") { "%02x".format(it) }
        var ha1 = md5("$user:$realm:$password")
        if (algorithm.equals("MD5-sess", true)) ha1 = md5("$ha1:$nonce:$cnonce")
        val ha2 = md5("${req.method}:$uri")
        val nc = "00000001"
        val response = if (qop != null) md5("$ha1:$nonce:$nc:$cnonce:$qop:$ha2") else md5("$ha1:$nonce:$ha2")
        return buildString {
            append("Digest username=\"$user\", realm=\"$realm\", nonce=\"$nonce\", uri=\"$uri\", response=\"$response\", algorithm=$algorithm")
            p["opaque"]?.let { append(", opaque=\"$it\"") }
            if (qop != null) append(", qop=$qop, nc=$nc, cnonce=\"$cnonce\"")
        }
    }
}
