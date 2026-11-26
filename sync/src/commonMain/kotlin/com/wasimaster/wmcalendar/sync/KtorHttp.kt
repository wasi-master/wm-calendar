package com.wasimaster.wmcalendar.sync

import io.ktor.client.HttpClient
import kotlinx.io.IOException

/**
 * The real network off the phone, as [OkHttp] is on it: redirects followed (twenty at most),
 * gzip left to the engine, which undoes it, bodies capped at [maxBytes], a whole fetch capped
 * at five minutes. [client] is configured here (timeouts, redirects by hand); [rewrite] gives
 * the address actually fetched (a CORS proxy, in a browser), while redirects, the https check
 * and [HttpResponse.finalUrl] stay in terms of the address asked for. [userAgent] null sends
 * none (a browser sends its own).
 */
class KtorHttp(
    private val maxBytes: Long = 20L * 1024 * 1024,
    client: HttpClient = defaultKtorClient,
    private val rewrite: (String) -> String = { it },
    private val userAgent: String? = "WMCalendar/1",
) : Http {
    private val client = client.configured(connectMs = 20_000, socketMs = 60_000, requestMs = 5 * 60_000L)

    private sealed interface Step {
        class Follow(val next: WebUrl) : Step
        class Done(val answer: Answer, val ended: WebUrl) : Step
    }

    override suspend fun get(url: String, headers: Map<String, String>): HttpResponse {
        val target = WebUrl.parse(url) ?: throw IOException("Not a web address: $url")
        val sent = ArrayList<Pair<String, String>>()
        userAgent?.let { sent.setHeader("User-Agent", it) }
        sent.setHeader("Accept", "text/calendar, application/ics, text/plain;q=0.8, */*;q=0.5")
        // A value OkHttp would refuse (a line break, or a byte outside ASCII in an ETag a server sent
        // before) is left out rather than failing every refresh: these are only conditions.
        headers.forEach { (k, v) -> if (headerProblem(k, v) == null) sent.setHeader(k, v) }
        var current = target
        var followUps = 0
        while (true) {
            val here = current
            val address = here.toString()
            val sentTo = rewrite(address)
            val step = client.exchange("GET", sentTo, sent, null, null) { code, hs, length, body ->
                val next = if (code in FOLLOWED) hs.lastOrNull { it.first.equals("Location", ignoreCase = true) }?.second?.let { WebUrl.resolve(here, it) } else null
                if (next != null) return@exchange Step.Follow(next)
                // Through the proxy, which follows redirects itself, the address it ended at is the one that counts.
                val ended = proxiedFinalUrl(sentTo != address, hs) ?: here
                // A redirect from https down to plain http would bring the calendar in unprotected.
                if (target.isHttps && !ended.isHttps) throw IOException("The server sent the calendar on to an unencrypted address")
                if (length != null && length > maxBytes) throw IOException("The file is ${length / 1_048_576} MB, more than the ${maxBytes / 1_048_576} MB a calendar may be")
                // Read one byte past the cap: if it arrives, the file is too big.
                val bytes = if (code == 304) null else body.readCapped(maxBytes) ?: throw IOException("The file is larger than ${maxBytes / 1_048_576} MB")
                Step.Done(Answer(code, hs, bytes), ended)
            }
            when (step) {
                is Step.Follow -> {
                    if (++followUps > 20) throw IOException("Too many follow-up requests: $followUps")
                    current = step.next
                }
                is Step.Done -> return HttpResponse(step.answer.code, step.answer.joined(), step.answer.body, step.ended.toString())
            }
        }
    }
}
