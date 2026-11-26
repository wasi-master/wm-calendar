package com.wasimaster.wmcalendar.sync

/**
 * How a calendar file's bytes become text, without java.nio.charset: UTF-8 unless the server
 * names another; UTF-16 and UTF-32 by name or by their byte order mark; the single-byte
 * Western sets read as ISO-8859-1. A name not known here reads as UTF-8, as before.
 */
internal enum class TextEncoding(val wide: Boolean) {
    UTF_8(false), LATIN_1(false), UTF_16(true), UTF_16BE(true), UTF_16LE(true), UTF_32(true), UTF_32BE(true), UTF_32LE(true);

    fun decode(b: ByteArray): String = when (this) {
        UTF_8 -> (if (b.size >= 3 && b[0] == 0xEF.toByte() && b[1] == 0xBB.toByte() && b[2] == 0xBF.toByte()) b.copyOfRange(3, b.size) else b).decodeToString()
        LATIN_1 -> b.latin1()
        UTF_16 -> when {
            b.size >= 2 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte() -> utf16(b, 2, bigEndian = false)
            b.size >= 2 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte() -> utf16(b, 2, bigEndian = true)
            else -> utf16(b, 0, bigEndian = true)
        }
        UTF_16BE -> utf16(b, if (b.size >= 2 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte()) 2 else 0, bigEndian = true)
        UTF_16LE -> utf16(b, if (b.size >= 2 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte()) 2 else 0, bigEndian = false)
        UTF_32 -> when {
            startsWith(b, 0xFF, 0xFE, 0x00, 0x00) -> utf32(b, 4, bigEndian = false)
            startsWith(b, 0x00, 0x00, 0xFE, 0xFF) -> utf32(b, 4, bigEndian = true)
            else -> utf32(b, 0, bigEndian = true)
        }
        UTF_32BE -> utf32(b, if (startsWith(b, 0x00, 0x00, 0xFE, 0xFF)) 4 else 0, bigEndian = true)
        UTF_32LE -> utf32(b, if (startsWith(b, 0xFF, 0xFE, 0x00, 0x00)) 4 else 0, bigEndian = false)
    }

    companion object {
        /** The encoding for a charset [label] (from Content-Type; null when none), a byte order mark in [body] deciding when the label does not. */
        fun of(label: String?, body: ByteArray): TextEncoding {
            val named = label?.let(::named) ?: UTF_8
            if (named != UTF_8) return named
            return when {
                startsWith(body, 0xFF, 0xFE, 0x00, 0x00) || startsWith(body, 0x00, 0x00, 0xFE, 0xFF) -> UTF_32
                startsWith(body, 0xFF, 0xFE) || startsWith(body, 0xFE, 0xFF) -> UTF_16
                else -> UTF_8
            }
        }

        private fun named(label: String): TextEncoding? {
            val n = label.trim().uppercase().replace('_', '-')
            return when {
                n == "UTF-8" || n == "UTF8" -> UTF_8
                n == "UTF-16" || n == "UTF16" || n == "UNICODE" || n == "UNICODEBIG" -> UTF_16
                n == "UTF-16BE" || n == "X-UTF-16BE" || n == "UNICODEBIGUNMARKED" || n == "ISO-10646-UCS-2" -> UTF_16BE
                n == "UTF-16LE" || n == "X-UTF-16LE" || n == "UNICODELITTLEUNMARKED" -> UTF_16LE
                n == "UTF-32" || n == "UTF32" -> UTF_32
                n == "UTF-32BE" || n == "X-UTF-32BE" -> UTF_32BE
                n == "UTF-32LE" || n == "X-UTF-32LE" -> UTF_32LE
                n.startsWith("ISO-8859-") || n.startsWith("ISO8859") || n.startsWith("LATIN") || n == "L1" || n == "ISO-LATIN-1" ||
                    n.startsWith("WINDOWS-125") || n.startsWith("CP125") || n == "CP819" || n == "IBM819" ||
                    n == "US-ASCII" || n == "ASCII" || n == "ISO646-US" -> LATIN_1
                else -> null
            }
        }

        private fun startsWith(b: ByteArray, vararg bytes: Int) = b.size >= bytes.size && bytes.indices.all { b[it] == bytes[it].toByte() }

        private fun utf16(b: ByteArray, from: Int, bigEndian: Boolean): String {
            val out = StringBuilder((b.size - from) / 2)
            var i = from
            val units = CharArray((b.size - from) / 2)
            var n = 0
            while (i + 1 < b.size) {
                val hi = b[i].toInt() and 0xFF
                val lo = b[i + 1].toInt() and 0xFF
                units[n++] = (if (bigEndian) (hi shl 8) or lo else (lo shl 8) or hi).toChar()
                i += 2
            }
            // Halves of a pair that came alone, and a byte left over, are replacement characters.
            var k = 0
            while (k < n) {
                val c = units[k]
                when {
                    c.isHighSurrogate() && k + 1 < n && units[k + 1].isLowSurrogate() -> { out.append(c).append(units[k + 1]); k++ }
                    c.isSurrogate() -> out.append('�')
                    else -> out.append(c)
                }
                k++
            }
            if (i < b.size) out.append('�')
            return out.toString()
        }

        private fun utf32(b: ByteArray, from: Int, bigEndian: Boolean): String {
            val out = StringBuilder((b.size - from) / 4)
            var i = from
            while (i + 3 < b.size) {
                val x = IntArray(4) { b[i + it].toInt() and 0xFF }
                val cp = if (bigEndian) (x[0] shl 24) or (x[1] shl 16) or (x[2] shl 8) or x[3] else (x[3] shl 24) or (x[2] shl 16) or (x[1] shl 8) or x[0]
                when {
                    cp in 0xD800..0xDFFF || cp !in 0..0x10FFFF -> out.append('�')
                    cp < 0x10000 -> out.append(cp.toChar())
                    else -> {
                        val v = cp - 0x10000
                        out.append((0xD800 + (v shr 10)).toChar()).append((0xDC00 + (v and 0x3FF)).toChar())
                    }
                }
                i += 4
            }
            if (i < b.size) out.append('�')
            return out.toString()
        }
    }
}
