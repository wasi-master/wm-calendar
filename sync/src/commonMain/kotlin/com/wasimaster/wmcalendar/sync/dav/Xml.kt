package com.wasimaster.wmcalendar.sync.dav

import com.wasimaster.wmcalendar.sync.latin1

/**
 * An element of a server's XML answer, read with namespaces: what Dav needed of a DOM
 * Element. [namespaceURI] is null for an element in no namespace.
 */
class XmlElement internal constructor(
    val namespaceURI: String?,
    val localName: String,
    /** The prefix it was written with, or null. */
    val prefix: String?,
    /** Attributes by qualified name, as written ("name", "xml:lang"); namespace declarations included, as in a DOM. */
    internal val attributes: List<XmlAttribute>,
) {
    /** The child nodes in order: [XmlElement]s and [String]s of text (CDATA included). */
    internal val nodes: MutableList<Any> = ArrayList()

    /** The child elements, in order. */
    val children: List<XmlElement> get() = nodes.filterIsInstance<XmlElement>()

    /** All the text inside, nested elements' too, as DOM's textContent. */
    val textContent: String get() = buildString { collectText(this) }

    private fun collectText(out: StringBuilder) {
        for (n in nodes) if (n is String) out.append(n) else (n as XmlElement).collectText(out)
    }

    /** The attribute's value; "" when there is none, as DOM's getAttribute. */
    fun getAttribute(name: String): String = attributes.firstOrNull { it.qualifiedName == name }?.value ?: ""

    /** The attribute in [namespace] (null for none) named [localName]; "" when there is none. */
    fun getAttributeNS(namespace: String?, localName: String): String =
        attributes.firstOrNull { it.namespaceURI == namespace && it.localName == localName }?.value ?: ""

    /** Every element under this one in [namespace] named [localName], in document order; "*" matches any, as in a DOM. */
    fun getElementsByTagNameNS(namespace: String, localName: String): List<XmlElement> {
        val out = ArrayList<XmlElement>()
        fun walk(e: XmlElement) {
            for (c in e.nodes) if (c is XmlElement) {
                if ((namespace == "*" || c.namespaceURI == namespace) && (localName == "*" || c.localName == localName)) out += c
                walk(c)
            }
        }
        walk(this)
        return out
    }

    override fun toString(): String = "<" + (prefix?.let { "$it:" } ?: "") + localName + ">"
}

internal class XmlAttribute(val qualifiedName: String, val namespaceURI: String?, val localName: String, val value: String)

/** What a server's XML had wrong: it is not read at all, as the DOM parser would not read it. */
internal class XmlException(message: String) : Exception(message)

/**
 * A small namespace-aware XML reader for WebDAV answers: elements, attributes, namespaces
 * (prefixed and default), text, CDATA, comments, processing instructions, and the five named
 * and all numeric character references. Like the DOM parser it replaces (set to refuse a
 * DOCTYPE and outside entities), it throws on a DOCTYPE, an undeclared entity, an unbound
 * prefix, a character XML does not allow, bytes that are not the encoding's, and anything not
 * well-formed.
 */
internal object Xml {
    private const val XML_NS = "http://www.w3.org/XML/1998/namespace"
    /** XMLDecl from the XML 1.0 grammar: '<?xml' VersionInfo EncodingDecl? SDDecl? S? '?>'. */
    private val XML_DECL = Regex("""<\?xml[ \t\r\n]+version[ \t\r\n]*=[ \t\r\n]*(["'])1\.[01]\1(?:[ \t\r\n]+encoding[ \t\r\n]*=[ \t\r\n]*(["'])[A-Za-z][A-Za-z0-9._-]*\2)?(?:[ \t\r\n]+standalone[ \t\r\n]*=[ \t\r\n]*(["'])(?:yes|no)\3)?[ \t\r\n]*\?>""")
    private const val XMLNS_NS = "http://www.w3.org/2000/xmlns/"

    /** The document element of [bytes]. */
    fun parse(bytes: ByteArray): XmlElement = Parser(decode(bytes)).document()

    /** The text of [bytes]: a byte order mark or the declaration's encoding decides, UTF-8 when neither does. */
    internal fun decode(bytes: ByteArray): String {
        fun at(i: Int) = if (i < bytes.size) bytes[i].toInt() and 0xFF else -1
        if (at(0) == 0xEF && at(1) == 0xBB && at(2) == 0xBF) return utf8(bytes.copyOfRange(3, bytes.size))
        if (at(0) == 0xFE && at(1) == 0xFF) return utf16(bytes, 2, true)
        if (at(0) == 0xFF && at(1) == 0xFE) return utf16(bytes, 2, false)
        // UTF-16 without a mark, told by the "<?" it begins with.
        if (at(0) == 0x00 && at(1) == 0x3C) return utf16(bytes, 0, true)
        if (at(0) == 0x3C && at(1) == 0x00) return utf16(bytes, 0, false)
        val head = bytes.latin1(0, minOf(bytes.size, 200))
        val declared = Regex("""^<\?xml[^>]*encoding\s*=\s*["']([A-Za-z0-9._-]+)["']""").find(head)?.groupValues?.get(1)?.uppercase()
        return when (declared) {
            null, "UTF-8", "UTF8" -> utf8(bytes)
            "ISO-8859-1", "LATIN1", "ISO8859-1", "ISO-LATIN-1", "US-ASCII", "ASCII" -> bytes.latin1()
            "UTF-16", "UTF-16BE" -> utf16(bytes, 0, true)
            "UTF-16LE" -> utf16(bytes, 0, false)
            else -> throw XmlException("Encoding $declared is not supported")
        }
    }

    private fun utf8(b: ByteArray): String = try {
        b.decodeToString(throwOnInvalidSequence = true)
    } catch (e: CharacterCodingException) {
        throw XmlException("Invalid byte in UTF-8 text")
    }

    private fun utf16(b: ByteArray, from: Int, bigEndian: Boolean): String {
        if ((b.size - from) % 2 != 0) throw XmlException("A byte left over in UTF-16 text")
        val chars = CharArray((b.size - from) / 2) { k ->
            val hi = b[from + 2 * k].toInt() and 0xFF
            val lo = b[from + 2 * k + 1].toInt() and 0xFF
            (if (bigEndian) (hi shl 8) or lo else (lo shl 8) or hi).toChar()
        }
        return chars.concatToString()
    }

    private class Parser(raw: String) {
        // Line ends as XML reads them: CR LF and a lone CR are LF.
        val s = raw.replace("\r\n", "\n").replace('\r', '\n')
        var p = 0

        fun fail(what: String): Nothing = throw XmlException("$what at $p")

        fun document(): XmlElement {
            if (s.startsWith("<?xml") && s.length > 5 && (s[5] == ' ' || s[5] == '\t' || s[5] == '\n' || s[5] == '?')) {
                val end = s.indexOf("?>")
                if (end < 0) fail("Unclosed XML declaration")
                // As the JVM's parser does: the declaration as XML's grammar writes it (version 1.0
                // or 1.1, then an encoding name and a standalone, each optional, in that order).
                if (!XML_DECL.matches(s.substring(0, end + 2))) fail("Malformed XML declaration")
                p = end + 2
            }
            misc()
            if (p >= s.length || s[p] != '<') fail("No root element")
            val root = element(listOf(mapOf("xml" to XML_NS)))
            misc()
            if (p < s.length) fail("Content after the root element")
            return root
        }

        /** Whitespace, comments and processing instructions outside the root; a DOCTYPE is refused. */
        private fun misc() {
            while (p < s.length) {
                when {
                    s[p] == ' ' || s[p] == '\t' || s[p] == '\n' -> p++
                    s.startsWith("<!--", p) -> comment()
                    s.startsWith("<!DOCTYPE", p) -> fail("DOCTYPE is disallowed")
                    s.startsWith("<?", p) -> pi()
                    else -> return
                }
            }
        }

        private fun comment() {
            val end = s.indexOf("-->", p + 4)
            if (end < 0) fail("Unclosed comment")
            val body = s.substring(p + 4, end)
            if (body.contains("--") || body.endsWith("-")) fail("\"--\" in a comment")
            checkChars(p + 4, end)
            p = end + 3
        }

        private fun pi() {
            p += 2
            val target = name()
            if (target.equals("xml", ignoreCase = true)) fail("XML declaration not at the start")
            val end = s.indexOf("?>", p)
            if (end < 0) fail("Unclosed processing instruction")
            if (end > p && s[p] != ' ' && s[p] != '\t' && s[p] != '\n') fail("Bad processing instruction")
            checkChars(p, end)
            p = end + 2
        }

        private fun element(scopes: List<Map<String, String>>): XmlElement {
            p++ // '<'
            val qname = name()
            val raw = ArrayList<Pair<String, String>>()
            while (true) {
                val ws = skipSpace()
                if (p >= s.length) fail("Unclosed tag <$qname>")
                if (s[p] == '>' || s.startsWith("/>", p)) break
                if (!ws) fail("Expected whitespace before an attribute")
                val an = name()
                skipSpace()
                if (p >= s.length || s[p] != '=') fail("Expected = after $an")
                p++
                skipSpace()
                val q = s.getOrNull(p) ?: fail("Expected a quoted value for $an")
                if (q != '"' && q != '\'') fail("Expected a quoted value for $an")
                p++
                val end = s.indexOf(q, p)
                if (end < 0) fail("Unclosed attribute value")
                val text = s.substring(p, end)
                if ('<' in text) fail("\"<\" in an attribute value")
                // Attribute-value normalization: each whitespace character written a space; one given by reference stays.
                val value = references(text.replace('\t', ' ').replace('\n', ' '), p)
                if (raw.any { it.first == an }) fail("Attribute $an given twice")
                raw += an to value
                p = end + 1
            }
            // Namespaces declared here, then names read against them.
            val declared = HashMap<String, String>()
            for ((n, v) in raw) {
                if (n == "xmlns") declared[""] = v
                else if (n.startsWith("xmlns:")) {
                    val pre = n.substring(6)
                    if (v.isEmpty()) fail("Prefix $pre bound to nothing")
                    declared[pre] = v
                }
            }
            val scope = if (declared.isEmpty()) scopes else scopes + declared
            fun lookup(prefix: String): String? {
                for (i in scope.indices.reversed()) scope[i][prefix]?.let { return it }
                return null
            }
            val (prefix, local) = split(qname)
            val ns = if (prefix == null) lookup("")?.ifEmpty { null } else lookup(prefix) ?: fail("The prefix \"$prefix\" for element \"$qname\" is not bound")
            val attrs = raw.map { (n, v) ->
                val (ap, al) = split(n)
                val ans = when {
                    n == "xmlns" || ap == "xmlns" -> XMLNS_NS
                    ap == null -> null
                    else -> lookup(ap) ?: fail("The prefix \"$ap\" for attribute \"$n\" is not bound")
                }
                XmlAttribute(n, ans, al, v)
            }
            for (i in attrs.indices) for (j in 0 until i) {
                if (attrs[i].namespaceURI != null && attrs[i].namespaceURI == attrs[j].namespaceURI && attrs[i].localName == attrs[j].localName) fail("Attribute ${attrs[i].qualifiedName} given twice")
            }
            val e = XmlElement(ns, local, prefix, attrs)
            if (s.startsWith("/>", p)) {
                p += 2
                return e
            }
            p++ // '>'
            content(e, scope)
            // The end tag, which must name the start tag.
            p += 2
            val close = name()
            if (close != qname) fail("End tag </$close> does not match <$qname>")
            skipSpace()
            if (p >= s.length || s[p] != '>') fail("Unclosed end tag")
            p++
            return e
        }

        private fun content(e: XmlElement, scope: List<Map<String, String>>) {
            val text = StringBuilder()
            fun flush() {
                if (text.isNotEmpty()) { e.nodes += text.toString(); text.clear() }
            }
            while (true) {
                if (p >= s.length) fail("Unclosed element <${e.localName}>")
                val c = s[p]
                when {
                    c == '<' && s.startsWith("</", p) -> { flush(); return }
                    c == '<' && s.startsWith("<!--", p) -> comment()
                    c == '<' && s.startsWith("<![CDATA[", p) -> {
                        val end = s.indexOf("]]>", p + 9)
                        if (end < 0) fail("Unclosed CDATA section")
                        checkChars(p + 9, end)
                        text.append(s, p + 9, end)
                        p = end + 3
                    }
                    c == '<' && s.startsWith("<!", p) -> fail("Markup declaration in content")
                    c == '<' && s.startsWith("<?", p) -> pi()
                    c == '<' -> { flush(); e.nodes += element(scope) }
                    else -> {
                        var end = s.indexOf('<', p)
                        if (end < 0) end = s.length
                        val raw = s.substring(p, end)
                        if (raw.contains("]]>")) fail("\"]]>\" in text")
                        text.append(references(raw, p))
                        p = end
                    }
                }
            }
        }

        /** [t] with its character and entity references read; [at] is where it starts, for messages. */
        private fun references(t: String, at: Int): String {
            checkChars(at, at + t.length)
            if ('&' !in t) return t
            val out = StringBuilder(t.length)
            var i = 0
            while (i < t.length) {
                val c = t[i]
                if (c != '&') { out.append(c); i++; continue }
                val semi = t.indexOf(';', i)
                if (semi < 0) throw XmlException("Unterminated reference at ${at + i}")
                val ref = t.substring(i + 1, semi)
                when {
                    ref == "amp" -> out.append('&')
                    ref == "lt" -> out.append('<')
                    ref == "gt" -> out.append('>')
                    ref == "quot" -> out.append('"')
                    ref == "apos" -> out.append('\'')
                    ref.startsWith("#x") -> out.appendCodePoint(ref.substring(2).takeIf { r -> r.isNotEmpty() && r.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' } }?.toIntOrNull(16), at + i)
                    ref.startsWith("#") -> out.appendCodePoint(ref.substring(1).takeIf { r -> r.isNotEmpty() && r.all { it in '0'..'9' } }?.toIntOrNull(), at + i)
                    else -> throw XmlException("The entity \"$ref\" was referenced, but not declared")
                }
                i = semi + 1
            }
            return out.toString()
        }

        private fun StringBuilder.appendCodePoint(cp: Int?, at: Int) {
            if (cp == null || !allowed(cp)) throw XmlException("Bad character reference at $at")
            if (cp < 0x10000) append(cp.toChar()) else {
                val v = cp - 0x10000
                append((0xD800 + (v shr 10)).toChar()).append((0xDC00 + (v and 0x3FF)).toChar())
            }
        }

        private fun allowed(cp: Int) = cp == 0x9 || cp == 0xA || cp == 0xD || cp in 0x20..0xD7FF || cp in 0xE000..0xFFFD || cp in 0x10000..0x10FFFF

        /** Fails on a character XML 1.0 does not allow between [from] and [to]. */
        private fun checkChars(from: Int, to: Int) {
            var i = from
            while (i < to) {
                val c = s[i]
                if (c.isHighSurrogate() && i + 1 < to && s[i + 1].isLowSurrogate()) { i += 2; continue }
                if (c.isSurrogate() || !allowed(c.code)) throw XmlException("An invalid XML character (Unicode: 0x${c.code.toString(16)}) was found at $i")
                i++
            }
        }

        private fun skipSpace(): Boolean {
            val start = p
            while (p < s.length && (s[p] == ' ' || s[p] == '\t' || s[p] == '\n')) p++
            return p > start
        }

        private fun name(): String {
            val start = p
            if (p >= s.length || !nameStart(s[p])) fail("Expected a name")
            p++
            while (p < s.length && nameChar(s[p])) p++
            return s.substring(start, p)
        }

        private fun nameStart(c: Char) = c.isLetter() || c == '_' || c == ':' || (c.code >= 0xC0 && c.code != 0xD7 && c.code != 0xF7)
        private fun nameChar(c: Char) = nameStart(c) || c in '0'..'9' || c == '-' || c == '.' || c.code == 0xB7 || c.isLetterOrDigit()

        /** A qualified name as prefix and local name; a name with more than one colon, or an empty half, is refused. */
        private fun split(q: String): Pair<String?, String> {
            val i = q.indexOf(':')
            if (i < 0) return null to q
            if (i == 0 || i == q.lastIndex || q.indexOf(':', i + 1) >= 0) fail("Bad qualified name $q")
            return q.substring(0, i) to q.substring(i + 1)
        }
    }
}
