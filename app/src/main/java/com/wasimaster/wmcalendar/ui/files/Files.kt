package com.wasimaster.wmcalendar.ui.files

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.wasimaster.wmcalendar.R
import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.engine.ics.ContentLines
import com.wasimaster.wmcalendar.engine.ics.IcsCodec
import com.wasimaster.wmcalendar.engine.ics.IcsSeries
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Files in and out: reading what another app hands over, and sharing events as .ics. */
object Files {
    private const val MAX = 50L * 1024 * 1024

    /** A settings or theme file: a few kilobytes; anything near this is not one. */
    const val SMALL = 1L * 1024 * 1024

    /** Reads [uri] whole, up to [max] bytes (50 MB unless said). Blocking: call it off the main thread. */
    fun read(context: Context, uri: Uri, max: Long = MAX): ByteArray {
        val stream = context.contentResolver.openInputStream(uri) ?: throw IOException(context.getString(R.string.file_unreadable))
        return stream.use { s ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val n = s.read(buf)
                if (n < 0) break
                total += n
                if (total > max) throw IOException(context.getString(R.string.file_too_big))
                out.write(buf, 0, n)
            }
            out.toByteArray()
        }
    }

    /** The name the file was given, for showing. */
    fun name(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment

    /**
     * [bytes] as text. Calendar files are UTF-8, but files saved on Windows often start with a byte
     * order mark, and some are UTF-16: read as plain UTF-8 their first line is not BEGIN:VCALENDAR.
     */
    fun text(bytes: ByteArray): String {
        fun at(i: Int) = bytes[i].toInt() and 0xFF
        // Lines fold at 75 octets, which can split a UTF-8 character: join the folds before decoding.
        fun utf8(from: Int) = String(ContentLines.unfoldBytes(bytes.copyOfRange(from, bytes.size)), Charsets.UTF_8)
        return when {
            bytes.size >= 3 && at(0) == 0xEF && at(1) == 0xBB && at(2) == 0xBF -> utf8(3)
            bytes.size >= 2 && at(0) == 0xFF && at(1) == 0xFE -> String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
            bytes.size >= 2 && at(0) == 0xFE && at(1) == 0xFF -> String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
            else -> utf8(0)
        }
    }

    fun isZip(bytes: ByteArray) = bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()

    /** Shares one event (with its changed occurrences) as an .ics file other calendars can add. */
    suspend fun shareSeries(context: Context, store: CalendarStore, masterId: Long, summary: String) {
        val (m, o) = store.series(masterId) ?: return
        // Encoded and written off the main thread: a long series makes a big file.
        val file = withContext(Dispatchers.IO) {
            val text = IcsCodec.encode(listOf(IcsSeries(m, o)))
            val dir = File(context.cacheDir, "shared").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            File(dir, (m.title.replace(Regex("[^\\p{L}\\p{N} _-]"), "").trim().ifEmpty { "event" }).take(60) + ".ics").also { it.writeText(text) }
        }
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
        val send = Intent(Intent.ACTION_SEND).setType("text/calendar")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_TEXT, summary)
            .putExtra(Intent.EXTRA_SUBJECT, m.title)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(m.title, uri)
        context.startActivity(Intent.createChooser(send, context.getString(R.string.share_event)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/**
 * Removes [accountId] with its calendars and forgets its password or token, then says so. Off
 * the main thread: the account's rows go in one write, which a running sync can hold up.
 */
suspend fun unsubscribe(host: com.wasimaster.wmcalendar.ui.AppHost, accountId: Long, title: String) {
    val r = runCatching {
        withContext(Dispatchers.IO) {
            host.store.accountStore.remove(accountId)
            com.wasimaster.wmcalendar.platform.Secrets.put(host.context, "dav:$accountId", null)
            com.wasimaster.wmcalendar.platform.Secrets.put(host.context, com.wasimaster.wmcalendar.sync.SignIn.tokenName(accountId), null)
        }
    }
    r.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it }
    host.say(r.fold({ host.context.getString(R.string.unsubscribed, title) }, { it.message ?: it.javaClass.simpleName }))
}
