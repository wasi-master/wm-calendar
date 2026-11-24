package com.wasimaster.wmcalendar.bridge

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import androidx.core.content.FileProvider
import com.wasimaster.wmcalendar.ai.KeyboardAi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Text read out of a picture by WM Keyboard's own text reader, on the phone: a screenshot of a
 * ticket, a photo of a poster. The picture is copied into this app's cache and lent to the
 * keyboard for the one call, then taken back and deleted. See BRIDGES.md, `read_image`.
 */
object KeyboardPictures {
    const val CALL = "read_image"
    private const val MAX_BYTES = 12L * 1024 * 1024

    enum class State { OK, MISSING, UNTRUSTED, OLD, OFF, NOTHING, FAILED }

    data class Answer(val state: State, val text: String = "")

    /** Whether the keyboard is there and could be asked; the answer still says whether it shares. */
    fun available(context: Context): State {
        val pm = context.packageManager
        if (runCatching { pm.getPackageInfo(KeyboardAi.PACKAGE, 0) }.isFailure) return State.MISSING
        if (pm.checkSignatures(context.packageName, KeyboardAi.PACKAGE) != PackageManager.SIGNATURE_MATCH) return State.UNTRUSTED
        if (pm.resolveContentProvider(KeyboardAi.AUTHORITY, 0) == null) return State.OLD
        return State.OK
    }

    suspend fun read(context: Context, picture: Uri): Answer = withContext(Dispatchers.IO) {
        available(context).takeIf { it != State.OK }?.let { return@withContext Answer(it) }
        val dir = File(context.cacheDir, "shared").apply { mkdirs() }
        val copy = File(dir, "picture-${System.nanoTime()}.img")
        try {
            val copied = runCatching {
                context.contentResolver.openInputStream(picture)?.use { input ->
                    copy.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > MAX_BYTES) error("too big")
                            out.write(buf, 0, n)
                        }
                    }
                } != null
            }.getOrDefault(false)
            if (!copied) return@withContext Answer(State.FAILED)
            val lent = FileProvider.getUriForFile(context, context.packageName + ".files", copy)
            context.grantUriPermission(KeyboardAi.PACKAGE, lent, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val reply = runCatching {
                context.contentResolver.call(Uri.parse("content://${KeyboardAi.AUTHORITY}"), CALL, null, Bundle().apply { putString("uri", lent.toString()) })
            }.getOrNull()
            context.revokeUriPermission(lent, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            when {
                reply == null -> Answer(State.OLD)
                reply.getString("state") == "ok" -> reply.getString("text")?.trim()?.takeIf { it.isNotEmpty() }?.let { Answer(State.OK, it) } ?: Answer(State.NOTHING)
                reply.getString("state") == "off" -> Answer(State.OFF)
                reply.getString("error") == "no_text" -> Answer(State.NOTHING)
                reply.getString("error") == "unknown_call" || reply.getString("error") == null -> Answer(State.OLD)
                else -> Answer(State.FAILED)
            }
        } finally {
            copy.delete()
        }
    }
}
