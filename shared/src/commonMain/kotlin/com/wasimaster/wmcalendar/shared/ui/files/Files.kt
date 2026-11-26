package com.wasimaster.wmcalendar.shared.ui.files

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.wasimaster.wmcalendar.engine.ics.ContentLines
import com.wasimaster.wmcalendar.engine.ics.IcsCodec
import com.wasimaster.wmcalendar.engine.ics.IcsSeries
import com.wasimaster.wmcalendar.engine.platform.IoDispatcher
import com.wasimaster.wmcalendar.shared.AppGraph
import com.wasimaster.wmcalendar.shared.LocalHost
import com.wasimaster.wmcalendar.shared.LocalNavigator
import com.wasimaster.wmcalendar.shared.Route
import com.wasimaster.wmcalendar.shared.putSecret
import com.wasimaster.wmcalendar.shared.sync.SignIn
import com.wasimaster.wmcalendar.shared.ui.common.ColorPickerDialog
import com.wasimaster.wmcalendar.shared.ui.common.Fmt
import com.wasimaster.wmcalendar.shared.ui.settings.WmRow
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.CheckCircle
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.ErrorOutline
import com.wasimaster.wmkeyboard.core.icons.symbols.outlined.Warning
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Instant

/** Files in and out: the bytes the host hands over read as text, and events saved as .ics. */
object Files {
    /** The most a calendar file or backup may be. */
    const val MAX = 50 * 1024 * 1024

    /** A settings or theme file: a few kilobytes; anything near this is not one. */
    const val SMALL = 1 * 1024 * 1024

    const val TOO_BIG = "This file is larger than 50 MB"
    const val UNREADABLE = "This file could not be opened"

    /**
     * [bytes] as text. Calendar files are UTF-8, but files saved on Windows often start with a byte
     * order mark, and some are UTF-16: read as plain UTF-8 their first line is not BEGIN:VCALENDAR.
     */
    fun text(bytes: ByteArray): String {
        fun at(i: Int) = bytes[i].toInt() and 0xFF
        // Lines fold at 75 octets, which can split a UTF-8 character: join the folds before decoding.
        fun utf8(from: Int) = ContentLines.unfoldBytes(bytes.copyOfRange(from, bytes.size)).decodeToString()
        return when {
            bytes.size >= 3 && at(0) == 0xEF && at(1) == 0xBB && at(2) == 0xBF -> utf8(3)
            bytes.size >= 2 && at(0) == 0xFF && at(1) == 0xFE -> utf16(bytes, 2, littleEndian = true)
            bytes.size >= 2 && at(0) == 0xFE && at(1) == 0xFF -> utf16(bytes, 2, littleEndian = false)
            else -> utf8(0)
        }
    }

    /** UTF-16 by hand: common Kotlin decodes only UTF-8. Surrogate pairs come through as the two chars they are. */
    private fun utf16(bytes: ByteArray, from: Int, littleEndian: Boolean): String {
        val sb = StringBuilder((bytes.size - from) / 2)
        var i = from
        while (i + 1 < bytes.size) {
            val a = bytes[i].toInt() and 0xFF
            val b = bytes[i + 1].toInt() and 0xFF
            sb.append((if (littleEndian) (b shl 8) or a else (a shl 8) or b).toChar())
            i += 2
        }
        return sb.toString()
    }

    fun isZip(bytes: ByteArray) = bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()

    /** A title as a file name: letters, digits, spaces, "_" and "-", at most 60 of them. */
    fun safeName(title: String, fallback: String): String =
        title.filter { it.isLetterOrDigit() || it == ' ' || it == '_' || it == '-' }.trim().take(60).ifEmpty { fallback }

    /** Saves one event (with its changed occurrences) as an .ics file other calendars can add. False when nothing was saved. */
    suspend fun saveSeries(graph: AppGraph, masterId: Long): Boolean {
        val (m, o) = graph.store.series(masterId) ?: return false
        val text = withContext(IoDispatcher) { IcsCodec.encode(listOf(IcsSeries(m, o))) }
        return graph.host.saveFile(safeName(m.title, "event") + ".ics", "text/calendar", text.encodeToByteArray())
    }

    /** The host part of an address: "cloud.example.com" from "https://me@cloud.example.com:8443/dav". */
    fun hostOf(url: String): String =
        url.substringAfter("://", url).substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@').let { h ->
            if (h.startsWith("[")) h.substringBefore(']').removePrefix("[") else h.substringBefore(':')
        }

    /** "Tue 3 Dec, 14:00" for [at], in [zone]. */
    fun at(at: Instant, zone: TimeZone): String {
        val now = Clock.System.now().toLocalDateTime(zone)
        return Fmt.dayTime(at.toLocalDateTime(zone), thisYear = now.year)
    }

    /** "1.4 s" from milliseconds. */
    fun seconds(ms: Long): String {
        val tenths = (ms + 50) / 100
        return "${tenths / 10}.${tenths % 10} s"
    }
}

/** Calendar colours, the same twenty-four the phone offers, for a calendar this screen makes. */
internal val FILE_COLORS: List<Long> = listOf(
    0xFFD50000, 0xFFE67C73, 0xFFF4511E, 0xFFF6BF26, 0xFF33B679, 0xFF0B8043, 0xFF039BE5, 0xFF3F51B5,
    0xFF7986CB, 0xFF8E24AA, 0xFF616161, 0xFF795548, 0xFFAD1457, 0xFFEF6C00, 0xFFC0CA33, 0xFF009688,
    0xFF1E5BC6, 0xFF4285F4, 0xFFB39DDB, 0xFFD81B60, 0xFFA79B8E, 0xFF0B6E79, 0xFF5B6B2F, 0xFF263238,
)

/**
 * Removes [accountId] with its calendars and forgets its password or token, then says so. A
 * running sync can hold the write up; the caller's coroutine waits for it.
 */
suspend fun unsubscribe(graph: AppGraph, accountId: Long, title: String) {
    val r = runCatching {
        graph.store.accountStore.remove(accountId)
        graph.putSecret(SignIn.davName(accountId), null)
        graph.putSecret(SignIn.tokenName(accountId), null)
        graph.putSecret(SignIn.clientName(accountId), null)
    }
    r.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it }
    graph.say(r.fold({ "Unsubscribed from “$title”" }, { it.message ?: "Could not unsubscribe" }))
}

/** How a check came out, as the health screens mark it. */
internal enum class FileVerdict { OK, WARN, BAD }

/** A row that says how something stands: a mark, what was checked, what was found. */
@Composable
internal fun FileCheck(title: String, detail: String, verdict: FileVerdict, onClick: (() -> Unit)? = null) {
    val (icon, tint) = when (verdict) {
        FileVerdict.OK -> Icons.Outlined.CheckCircle to MaterialTheme.colorScheme.primary
        FileVerdict.WARN -> Icons.Outlined.Warning to Color(0xFFB26A00)
        FileVerdict.BAD -> Icons.Outlined.ErrorOutline to MaterialTheme.colorScheme.error
    }
    WmRow(title = title, subtitle = detail, leading = { Icon(icon, contentDescription = null, tint = tint) }, onClick = onClick)
}

/** A calendar's colour as a dot. */
@Composable
internal fun ColorDot(color: Int, size: Int = 16) {
    Box(Modifier.size(size.dp).clip(CircleShape).background(Color(color)))
}

/** A row of the twelve first calendar colours, and "Any colour" for the full picker. */
@Composable
internal fun ColorChoice(color: Int, modifier: Modifier = Modifier, onPick: (Int) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    Column(modifier) {
        Row {
            for (c in FILE_COLORS.take(12)) {
                val v = c.toInt()
                Box(
                    Modifier.padding(end = 6.dp).size(if (v == color) 28.dp else 24.dp).clip(CircleShape).background(Color(v)).clickable { onPick(v) },
                )
            }
        }
        TextButton(onClick = { picking = true }) { Text("Any colour") }
    }
    if (picking) {
        ColorPickerDialog(initial = color, onPick = { picked -> picking = false; if (picked != null) onPick(picked) }, onDismiss = { picking = false })
    }
}

/**
 * In a browser that has no sync proxy, most calendar servers cannot be reached: says so, with
 * the way to set one up. Draws nothing where every server can be reached.
 */
@Composable
internal fun ProxyNotice() {
    val host = LocalHost.current
    if (host.canReachAnyServer) return
    val nav = LocalNavigator.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(
            "A browser can reach most calendar servers only through a sync proxy you set up. Google and Microsoft accounts work without one.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = { nav.go(Route.SettingsPage("settings/sync")) }) { Text("Set up a sync proxy") }
    }
}
