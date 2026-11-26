package com.wasimaster.wmcalendar.desktop

import com.wasimaster.wmcalendar.shared.RedirectSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

/**
 * An OAuth sign-in on the desktop: a one-request HTTP server on 127.0.0.1, at a port the system
 * picks, that the service sends the browser back to (RFC 8252's loopback redirect). Only this
 * machine can reach it, and it closes after the first request to /callback or five minutes.
 */
internal class LoopbackRedirect(
    private val openUrl: (String) -> Unit,
    private val onReturn: () -> Unit,
) : RedirectSession {
    private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    private val port = server.localPort

    override val redirectUri: String = "http://127.0.0.1:$port/callback"

    override suspend fun await(authorizationUrl: String): String? = withContext(Dispatchers.IO) {
        try {
            openUrl(authorizationUrl)
            val deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(5)
            // Short accepts, so a cancelled sign-in stops within a second.
            server.soTimeout = 1000
            var result: String? = null
            while (result == null && System.nanoTime() < deadline) {
                ensureActive()
                val socket = try {
                    server.accept()
                } catch (e: SocketTimeoutException) {
                    continue
                }
                val query = try {
                    socket.use { answer(it) }
                } catch (e: IOException) {
                    null
                }
                if (query != null) result = "$redirectUri?$query"
            }
            if (result != null) onReturn()
            result
        } finally {
            try {
                server.close()
            } catch (e: IOException) {
                // Already closed.
            }
        }
    }

    /** Answers one request; returns its query when it was the redirect, and null for anything else (a favicon). */
    private fun answer(socket: Socket): String? {
        socket.soTimeout = 10_000
        val reader = socket.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        val requestLine = reader.readLine() ?: return null
        // Read the headers to the blank line, so the browser sees its request taken in full.
        var headers = 0
        while (headers < 200) {
            val line = reader.readLine() ?: break
            if (line.isEmpty()) break
            headers++
        }
        val parts = requestLine.split(' ')
        val target = parts.getOrNull(1).orEmpty()
        val path = target.substringBefore('?')
        val isRedirect = parts.getOrNull(0) == "GET" && path == "/callback"
        val failed = isRedirect && Regex("""(^|&)error=""").containsMatchIn(target.substringAfter('?', ""))
        val body = when {
            !isRedirect -> page("Not here", "This address is only for WM Calendar's sign-in.")
            failed -> page("Sign-in stopped", "The service did not sign you in. You can close this tab and try again in WM Calendar.")
            else -> page("Signed in", "You can close this tab and go back to WM Calendar.")
        }
        val bytes = body.toByteArray(Charsets.UTF_8)
        val status = if (isRedirect) "200 OK" else "404 Not Found"
        val head = "HTTP/1.1 $status\r\n" +
            "Content-Type: text/html; charset=utf-8\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Cache-Control: no-store\r\n" +
            "Referrer-Policy: no-referrer\r\n" +
            "Connection: close\r\n\r\n"
        val out = socket.getOutputStream()
        out.write(head.toByteArray(Charsets.ISO_8859_1))
        out.write(bytes)
        out.flush()
        return if (isRedirect) target.substringAfter('?', "") else null
    }

    private fun page(title: String, text: String): String = """
        <!DOCTYPE html>
        <html lang="en"><head><meta charset="utf-8"><title>WM Calendar: $title</title>
        <meta name="viewport" content="width=device-width, initial-scale=1">
        <style>body{font:16px system-ui,sans-serif;max-width:32em;margin:15vh auto;padding:0 1em;color:#222}
        @media (prefers-color-scheme: dark){body{background:#1f1b1a;color:#eee}}</style></head>
        <body><h1>$title</h1><p>$text</p></body></html>
    """.trimIndent()
}
