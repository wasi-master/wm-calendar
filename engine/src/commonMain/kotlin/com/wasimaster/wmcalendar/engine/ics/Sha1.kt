package com.wasimaster.wmcalendar.engine.ics

/**
 * SHA-1 (FIPS 180-4), for the stable UIDs [IcsCodec] makes for events written without one. Not
 * for anything secret: it only has to give every platform the same 20 bytes java.security gave.
 */
internal object Sha1 {
    fun digest(input: ByteArray): ByteArray {
        var h0 = 0x67452301
        var h1 = 0xEFCDAB89L.toInt()
        var h2 = 0x98BADCFEL.toInt()
        var h3 = 0x10325476
        var h4 = 0xC3D2E1F0L.toInt()

        // The message, a 1 bit, zeros, and its length in bits as 64 bits: a whole number of 64-byte blocks.
        val size = (input.size + 8) / 64 * 64 + 64
        val msg = ByteArray(size)
        input.copyInto(msg)
        msg[input.size] = 0x80.toByte()
        val bits = input.size.toLong() * 8
        for (i in 0 until 8) msg[size - 1 - i] = (bits ushr (8 * i)).toByte()

        val w = IntArray(80)
        for (block in 0 until size step 64) {
            for (i in 0 until 16) {
                val j = block + i * 4
                w[i] = ((msg[j].toInt() and 0xFF) shl 24) or ((msg[j + 1].toInt() and 0xFF) shl 16) or
                    ((msg[j + 2].toInt() and 0xFF) shl 8) or (msg[j + 3].toInt() and 0xFF)
            }
            for (i in 16 until 80) w[i] = (w[i - 3] xor w[i - 8] xor w[i - 14] xor w[i - 16]).rotateLeft(1)
            var a = h0
            var b = h1
            var c = h2
            var d = h3
            var e = h4
            for (i in 0 until 80) {
                val f: Int
                val k: Int
                when {
                    i < 20 -> {
                        f = (b and c) or (b.inv() and d)
                        k = 0x5A827999
                    }
                    i < 40 -> {
                        f = b xor c xor d
                        k = 0x6ED9EBA1
                    }
                    i < 60 -> {
                        f = (b and c) or (b and d) or (c and d)
                        k = 0x8F1BBCDCL.toInt()
                    }
                    else -> {
                        f = b xor c xor d
                        k = 0xCA62C1D6L.toInt()
                    }
                }
                val t = a.rotateLeft(5) + f + e + k + w[i]
                e = d
                d = c
                c = b.rotateLeft(30)
                b = a
                a = t
            }
            h0 += a
            h1 += b
            h2 += c
            h3 += d
            h4 += e
        }

        val out = ByteArray(20)
        for ((i, h) in intArrayOf(h0, h1, h2, h3, h4).withIndex()) {
            out[i * 4] = (h ushr 24).toByte()
            out[i * 4 + 1] = (h ushr 16).toByte()
            out[i * 4 + 2] = (h ushr 8).toByte()
            out[i * 4 + 3] = h.toByte()
        }
        return out
    }
}
