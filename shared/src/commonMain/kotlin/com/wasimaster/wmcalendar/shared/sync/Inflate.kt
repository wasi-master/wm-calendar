package com.wasimaster.wmcalendar.shared.sync

/*
 * Zip files in plain Kotlin, for backups: a raw-DEFLATE inflater (RFC 1951) to read the
 * phone's backups, which java.util.zip compresses, and a writer of stored entries. The
 * browser has no java.util.zip, and one reader in common code keeps the limits the same on
 * every platform.
 */

/** A zip or a compressed entry that cannot be read, or that grew past its limit. */
internal class ZipFormatException(message: String) : IllegalArgumentException(message)

/**
 * Raw DEFLATE, as zip entries hold it: stored, fixed-Huffman and dynamic-Huffman blocks. Written
 * after Mark Adler's puff.c, for being short and easy to check rather than fast; a backup is a
 * few megabytes at most.
 */
internal object Inflate {
    private val LEN_BASE = intArrayOf(3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31, 35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258)
    private val LEN_EXTRA = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0)
    private val DIST_BASE = intArrayOf(
        1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193, 257, 385, 513, 769, 1025, 1537, 2049, 3073, 4097, 6145, 8193, 12289, 16385, 24577,
    )
    private val DIST_EXTRA = intArrayOf(0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13)
    private val ORDER = intArrayOf(16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15)
    private const val MAX_BITS = 15

    /** The data inflated from [input] between [from] and [to], or a [ZipFormatException] past [maxOut] bytes. */
    fun inflate(input: ByteArray, from: Int = 0, to: Int = input.size, maxOut: Int): ByteArray {
        val s = State(input, from, to, maxOut)
        do {
            val last = s.bits(1)
            when (s.bits(2)) {
                0 -> stored(s)
                1 -> codes(s, FIXED_LEN, FIXED_DIST)
                2 -> dynamic(s)
                else -> throw ZipFormatException("Bad block type")
            }
        } while (last == 0)
        return s.result()
    }

    private class State(val input: ByteArray, var pos: Int, val end: Int, val maxOut: Int) {
        private var bitBuf = 0
        private var bitCount = 0
        var out = ByteArray(minOf(maxOut, maxOf(1024, (end - pos) * 3)))
        var size = 0

        fun bits(need: Int): Int {
            var v = bitBuf
            while (bitCount < need) {
                if (pos >= end) throw ZipFormatException("The data ends too soon")
                v = v or ((input[pos++].toInt() and 0xFF) shl bitCount)
                bitCount += 8
            }
            bitBuf = v ushr need
            bitCount -= need
            return v and ((1 shl need) - 1)
        }

        /** Drops the bits left in the current byte, as a stored block starts on a byte. */
        fun align() {
            bitBuf = 0
            bitCount = 0
        }

        fun put(b: Byte) {
            if (size == out.size) grow(size + 1)
            out[size++] = b
        }

        fun grow(atLeast: Int) {
            if (atLeast > maxOut) throw ZipFormatException("Too large")
            var n = out.size.toLong() * 2
            if (n < atLeast) n = atLeast.toLong()
            out = out.copyOf(minOf(n, maxOut.toLong()).toInt())
        }

        fun result(): ByteArray = out.copyOf(size)
    }

    private fun stored(s: State) {
        s.align()
        if (s.pos + 4 > s.end) throw ZipFormatException("The data ends too soon")
        val i = s.input
        val len = (i[s.pos].toInt() and 0xFF) or ((i[s.pos + 1].toInt() and 0xFF) shl 8)
        val nlen = (i[s.pos + 2].toInt() and 0xFF) or ((i[s.pos + 3].toInt() and 0xFF) shl 8)
        if (len != (nlen.inv() and 0xFFFF)) throw ZipFormatException("Bad stored block")
        s.pos += 4
        if (s.pos + len > s.end) throw ZipFormatException("The data ends too soon")
        if (s.size + len > s.out.size) s.grow(s.size + len)
        i.copyInto(s.out, s.size, s.pos, s.pos + len)
        s.size += len
        s.pos += len
    }

    /** A canonical Huffman code: how many codes of each length, and the symbols in code order. */
    private class Huffman(val count: IntArray, val symbol: IntArray)

    /** The code for [lengths] (one per symbol, 0 for unused); throws for a set of lengths no code has. */
    private fun huffman(lengths: IntArray, n: Int = lengths.size, allowIncomplete: Boolean = true): Huffman {
        val count = IntArray(MAX_BITS + 1)
        for (k in 0 until n) count[lengths[k]]++
        val symbol = IntArray(n)
        if (count[0] == n) return Huffman(count, symbol)
        var left = 1
        for (len in 1..MAX_BITS) {
            left = (left shl 1) - count[len]
            if (left < 0) throw ZipFormatException("Bad code lengths")
        }
        if (left > 0 && !allowIncomplete) throw ZipFormatException("Incomplete code")
        val offs = IntArray(MAX_BITS + 1)
        for (len in 1 until MAX_BITS) offs[len + 1] = offs[len] + count[len]
        for (k in 0 until n) if (lengths[k] != 0) symbol[offs[lengths[k]]++] = k
        return Huffman(count, symbol)
    }

    private fun decode(s: State, h: Huffman): Int {
        var code = 0
        var first = 0
        var index = 0
        for (len in 1..MAX_BITS) {
            code = code or s.bits(1)
            val count = h.count[len]
            if (code - count < first) return h.symbol[index + (code - first)]
            index += count
            first += count
            first = first shl 1
            code = code shl 1
        }
        throw ZipFormatException("Bad code")
    }

    private val FIXED_LEN: Huffman = huffman(IntArray(288) { k -> when { k < 144 -> 8; k < 256 -> 9; k < 280 -> 7; else -> 8 } })
    private val FIXED_DIST: Huffman = huffman(IntArray(30) { 5 })

    private fun codes(s: State, lencode: Huffman, distcode: Huffman) {
        while (true) {
            var symbol = decode(s, lencode)
            when {
                symbol < 256 -> s.put(symbol.toByte())
                symbol == 256 -> return
                else -> {
                    symbol -= 257
                    if (symbol >= 29) throw ZipFormatException("Bad length")
                    val len = LEN_BASE[symbol] + s.bits(LEN_EXTRA[symbol])
                    val d = decode(s, distcode)
                    if (d >= 30) throw ZipFormatException("Bad distance")
                    val dist = DIST_BASE[d] + s.bits(DIST_EXTRA[d])
                    if (dist > s.size) throw ZipFormatException("Distance too far back")
                    if (s.size + len > s.out.size) s.grow(s.size + len)
                    // Byte by byte: a copy may overlap what it is writing (a run of one byte).
                    var from = s.size - dist
                    repeat(len) { s.out[s.size++] = s.out[from++] }
                }
            }
        }
    }

    private fun dynamic(s: State) {
        val nlen = s.bits(5) + 257
        val ndist = s.bits(5) + 1
        val ncode = s.bits(4) + 4
        if (nlen > 286 || ndist > 30) throw ZipFormatException("Bad counts")
        val lengths = IntArray(320)
        for (k in 0 until ncode) lengths[ORDER[k]] = s.bits(3)
        val lencode = huffman(lengths, 19, allowIncomplete = false)
        var index = 0
        while (index < nlen + ndist) {
            var symbol = decode(s, lencode)
            if (symbol < 16) {
                lengths[index++] = symbol
            } else {
                var len = 0
                when (symbol) {
                    16 -> {
                        if (index == 0) throw ZipFormatException("Repeat with no length")
                        len = lengths[index - 1]
                        symbol = 3 + s.bits(2)
                    }
                    17 -> symbol = 3 + s.bits(3)
                    else -> symbol = 11 + s.bits(7)
                }
                if (index + symbol > nlen + ndist) throw ZipFormatException("Too many lengths")
                repeat(symbol) { lengths[index++] = len }
            }
        }
        if (lengths[256] == 0) throw ZipFormatException("No end code")
        val lit = huffman(lengths.copyOfRange(0, nlen))
        val dist = huffman(lengths.copyOfRange(nlen, nlen + ndist))
        codes(s, lit, dist)
    }
}

/** CRC-32 as zip uses it (the IEEE polynomial). */
internal object Crc32 {
    private val TABLE = IntArray(256) { n ->
        var c = n
        repeat(8) { c = if (c and 1 != 0) (c ushr 1) xor 0xEDB88320.toInt() else c ushr 1 }
        c
    }

    fun of(bytes: ByteArray): Int {
        var c = -1
        for (b in bytes) c = TABLE[(c xor b.toInt()) and 0xFF] xor (c ushr 8)
        return c.inv()
    }
}

/** One file of a zip, with its bytes still as stored. */
internal class ZipEntryRef(val name: String, val method: Int, val compressedSize: Int, val size: Long, val dataStart: Int)

internal object Zip {
    private fun u16(b: ByteArray, at: Int): Int {
        if (at < 0 || at + 2 > b.size) throw ZipFormatException("Not a zip")
        return (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)
    }

    private fun u32(b: ByteArray, at: Int): Long {
        if (at < 0 || at + 4 > b.size) throw ZipFormatException("Not a zip")
        return (u16(b, at).toLong()) or (u16(b, at + 2).toLong() shl 16)
    }

    /**
     * The entries of [zip], read from its central directory (the local headers of a zip written
     * with data descriptors carry no sizes). At most [maxEntries]; no ZIP64.
     */
    fun entries(zip: ByteArray, maxEntries: Int): List<ZipEntryRef> {
        // The end record is in the last 22 bytes, or before a comment of up to 64 KB.
        var eocd = -1
        var i = zip.size - 22
        val stop = maxOf(0, zip.size - 22 - 65_535)
        while (i >= stop) {
            if (u32(zip, i) == 0x06054b50L) { eocd = i; break }
            i--
        }
        if (eocd < 0) throw ZipFormatException("Not a zip")
        val count = u16(zip, eocd + 10)
        if (count > maxEntries) throw ZipFormatException("Too many files")
        var at = u32(zip, eocd + 16).toInt()
        val out = ArrayList<ZipEntryRef>(count)
        repeat(count) {
            if (u32(zip, at) != 0x02014b50L) throw ZipFormatException("Bad central directory")
            val method = u16(zip, at + 10)
            val csize = u32(zip, at + 20)
            val usize = u32(zip, at + 24)
            val nameLen = u16(zip, at + 28)
            val extraLen = u16(zip, at + 30)
            val commentLen = u16(zip, at + 32)
            val local = u32(zip, at + 42).toInt()
            if (at + 46 + nameLen > zip.size) throw ZipFormatException("Bad central directory")
            val name = zip.decodeToString(at + 46, at + 46 + nameLen)
            if (u32(zip, local) != 0x04034b50L) throw ZipFormatException("Bad local header")
            val start = local + 30 + u16(zip, local + 26) + u16(zip, local + 28)
            if (csize > Int.MAX_VALUE || start + csize > zip.size) throw ZipFormatException("Entry past the end")
            out += ZipEntryRef(name, method, csize.toInt(), usize, start)
            at += 46 + nameLen + extraLen + commentLen
        }
        return out
    }

    /** [e]'s bytes, inflated if it is compressed, up to [maxOut]. */
    fun read(zip: ByteArray, e: ZipEntryRef, maxOut: Int): ByteArray = when (e.method) {
        0 -> {
            if (e.compressedSize > maxOut) throw ZipFormatException("Too large")
            zip.copyOfRange(e.dataStart, e.dataStart + e.compressedSize)
        }
        8 -> Inflate.inflate(zip, e.dataStart, e.dataStart + e.compressedSize, maxOut)
        else -> throw ZipFormatException("Compression method ${e.method} is not supported")
    }

    /**
     * A zip of [files], in order, stored without compression: every zip reader, the phone's
     * included, opens it. [dosTime] and [dosDate] are the stamp every entry carries.
     */
    fun write(files: List<Pair<String, ByteArray>>, dosTime: Int, dosDate: Int): ByteArray {
        val out = Out()
        val central = Out()
        for ((name, data) in files) {
            val nameBytes = name.encodeToByteArray()
            val crc = Crc32.of(data)
            val offset = out.size
            out.u32(0x04034b50); out.u16(20); out.u16(0x0800); out.u16(0); out.u16(dosTime); out.u16(dosDate)
            out.u32(crc); out.u32(data.size); out.u32(data.size); out.u16(nameBytes.size); out.u16(0)
            out.bytes(nameBytes); out.bytes(data)
            central.u32(0x02014b50); central.u16(20); central.u16(20); central.u16(0x0800); central.u16(0); central.u16(dosTime); central.u16(dosDate)
            central.u32(crc); central.u32(data.size); central.u32(data.size); central.u16(nameBytes.size); central.u16(0); central.u16(0)
            central.u16(0); central.u16(0); central.u32(0); central.u32(offset)
            central.bytes(nameBytes)
        }
        val cdStart = out.size
        val cd = central.toByteArray()
        out.bytes(cd)
        out.u32(0x06054b50); out.u16(0); out.u16(0); out.u16(files.size); out.u16(files.size)
        out.u32(cd.size); out.u32(cdStart); out.u16(0)
        return out.toByteArray()
    }

    private class Out {
        private var buf = ByteArray(64 * 1024)
        var size = 0
            private set

        private fun room(n: Int) {
            if (size + n <= buf.size) return
            var cap = buf.size * 2
            while (cap < size + n) cap *= 2
            buf = buf.copyOf(cap)
        }

        fun u16(v: Int) {
            room(2)
            buf[size++] = v.toByte()
            buf[size++] = (v ushr 8).toByte()
        }

        fun u32(v: Int) {
            u16(v and 0xFFFF)
            u16(v ushr 16)
        }

        fun bytes(b: ByteArray) {
            room(b.size)
            b.copyInto(buf, size)
            size += b.size
        }

        fun toByteArray(): ByteArray = buf.copyOf(size)
    }
}
