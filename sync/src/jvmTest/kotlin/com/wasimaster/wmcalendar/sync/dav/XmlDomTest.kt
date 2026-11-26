package com.wasimaster.wmcalendar.sync.dav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.util.Random
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The common XML reader against the DOM parser Dav used before, set up as Dav set it up: the
 * same tree (names, namespaces, attributes, text) where the DOM read a document, and a refusal
 * where it refused one. And java.net.URI against [JavaUri], which Dav.resolve now stands on.
 */
class XmlDomTest {
    private fun dom(bytes: ByteArray): Element? {
        val f = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { isXIncludeAware = false }
            isExpandEntityReferences = false
        }
        return try {
            f.newDocumentBuilder().apply { setErrorHandler(null) }.parse(ByteArrayInputStream(bytes)).documentElement
        } catch (e: org.xml.sax.SAXException) {
            null
        } catch (e: java.io.IOException) {
            // An encoding the JVM does not have ("u"): refused, as the old reader refused it.
            null
        }
    }

    private fun mine(bytes: ByteArray): XmlElement? = try { Xml.parse(bytes) } catch (e: XmlException) { null }

    /** A tree written out: each element's namespace, name, attributes (namespace declarations left out) and its text runs. */
    private fun dump(e: Element, out: StringBuilder = StringBuilder()): String {
        out.append("<{").append(e.namespaceURI).append('}').append(e.localName)
        val attrs = (0 until e.attributes.length).map { e.attributes.item(it) }.filter { it.nodeName != "xmlns" && !it.nodeName.startsWith("xmlns:") }
            .map { "{${it.namespaceURI}}${it.localName}=${it.nodeValue}" }.sorted()
        attrs.forEach { out.append(' ').append(it) }
        out.append('>')
        var n = e.firstChild
        val text = StringBuilder()
        fun flush() { if (text.isNotEmpty()) { out.append('[').append(text).append(']'); text.clear() } }
        while (n != null) {
            when (n.nodeType) {
                Node.ELEMENT_NODE -> { flush(); dump(n as Element, out) }
                Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> text.append(n.nodeValue)
            }
            n = n.nextSibling
        }
        flush()
        out.append("</>")
        return out.toString()
    }

    private fun dump(e: XmlElement, out: StringBuilder = StringBuilder()): String {
        out.append("<{").append(e.namespaceURI).append('}').append(e.localName)
        val attrs = e.attributes.filter { it.qualifiedName != "xmlns" && !it.qualifiedName.startsWith("xmlns:") }
            .map { "{${it.namespaceURI}}${it.localName}=${it.value}" }.sorted()
        attrs.forEach { out.append(' ').append(it) }
        out.append('>')
        val text = StringBuilder()
        fun flush() { if (text.isNotEmpty()) { out.append('[').append(text).append(']'); text.clear() } }
        for (n in e.nodes) if (n is String) text.append(n) else { flush(); dump(n as XmlElement, out) }
        flush()
        out.append("</>")
        return out.toString()
    }

    private fun same(what: String, bytes: ByteArray) {
        val d = dom(bytes)
        val m = mine(bytes)
        assertEquals("$what: read by one and refused by the other\n" + String(bytes), d == null, m == null)
        if (d != null && m != null) {
            assertEquals(what, dump(d), dump(m))
            assertEquals(what, d.textContent, m.textContent)
        }
    }

    @Test fun theTestsMultistatusAnswersReadAsTheDomReadThem() {
        for ((i, s) in MultistatusSamples.all.withIndex()) {
            same("sample $i", s.toByteArray())
            same("sample $i unfolded", Dav.unfoldCalendarData(s.toByteArray()))
        }
    }

    private val cases = listOf(
        """<a/>""",
        """<?xml version="1.0"?><a xmlns="urn:x"><b xmlns="">t</b><c/></a>""",
        """<?xml version="1.0" encoding="ISO-8859-1"?><a>caf""" + "é" + """</a>""",
        """<a>&amp;&lt;&gt;&quot;&apos;&#65;&#x42;&#x1F600;</a>""",
        """<a><![CDATA[<not> & markup]]>after</a>""",
        """<!-- before --><a><!-- inside -->x<?pi data?>y</a><!-- after --><?tail?>""",
        """<p:a xmlns:p="urn:p" p:x="1" y='2'><p:b/></p:a>""",
        """<a x="one&#10;two" y="three
four">v</a>""",
        "<a>\r\nline\rend</a>",
        """<d:multistatus xmlns:d="DAV:"><d:response><d:href> /x </d:href></d:response></d:multistatus>""",
        // Refused by both.
        """<a>&nbsp;</a>""",
        """<!DOCTYPE a [<!ENTITY x "y">]><a>&x;</a>""",
        """<a><b></a></b>""",
        """<p:a/>""",
        """<a></a><b/>""",
        """<a>""",
        """  <?xml version="1.0"?><a/>""",
        "<a>\u0001</a>",
        """<a x="1" x="2"/>""",
        """<a>]]></a>""",
        """<a>&#0;</a>""",
        """<a x="<"/>""",
        "",
        "text",
    )

    @Test fun edgeCasesReadAndRefusedAsTheDomDoes() {
        for ((i, s) in cases.withIndex()) {
            val bytes = if (s.contains("ISO-8859-1")) s.toByteArray(Charsets.ISO_8859_1) else s.toByteArray()
            same("case $i", bytes)
        }
        // Not UTF-8, though it says nothing else.
        same("bad byte", byteArrayOf('<'.code.toByte(), 'a'.code.toByte(), '>'.code.toByte(), 0xC3.toByte(), 0x28, '<'.code.toByte(), '/'.code.toByte(), 'a'.code.toByte(), '>'.code.toByte()))
        // UTF-16 with its mark.
        same("utf-16", "﻿<a>wide</a>".toByteArray(Charsets.UTF_16BE))
    }

    @Test fun cutAndChangedSamplesAreTreatedAlike() {
        val rnd = Random(4)
        val noise = listOf("<", ">", "&", "&amp;", "\"", "]]>", "<!--", "-->", "xmlns:z=\"\"", " ", "/", "z:", "\u0000", "é")
        repeat(400) {
            val s = MultistatusSamples.all[rnd.nextInt(MultistatusSamples.all.size)]
            val cut = when (rnd.nextInt(3)) {
                0 -> s.substring(0, rnd.nextInt(s.length + 1))
                1 -> { val at = rnd.nextInt(s.length + 1); s.substring(0, at) + noise[rnd.nextInt(noise.size)] + s.substring(at) }
                else -> { val at = rnd.nextInt(s.length); s.removeRange(at, minOf(s.length, at + 1 + rnd.nextInt(4))) }
            }
            same("mutation $it", cut.toByteArray())
        }
    }

    private val hrefs = listOf(
        "/cal/a.ics", "a.ics", "../b.ics", "./c.ics", "x//y.ics", "/a/./b/../c.ics", "?q=1", "#f", "", "//other.example/z.ics",
        "https://h.example/abs.ics", "mailto:ana@example.com", "abc:def.ics", "20240101T10:00.ics", "a b.ics", "a|b.ics", "a[1].ics",
        "100%.ics", "%41.ics", "café.ics", " .ics", " x.ics", "a#b#c", "q?x=[1]", "😀.ics", "\ud83d.ics", "{x}.ics",
        "a\\b.ics", "a^b.ics", "a`b.ics", "a\"b.ics", "<x>.ics", "/../up.ics", "a/..", "a/.", "..", ".", "a:b/c.ics", "//", "http:/x",
    )
    // A base with no path at all ("https://h.example") is left out: newer JDKs resolve against it differently from the older ones, and Android, followed here.
    private val bases = listOf("https://h.example/cal/", "https://h.example/cal/x.ics", "https://h.example/", "https://user@h.example:8443/a/b?q#f", "https://[::1]/dav/")

    @Test fun javaUriReadsAndResolvesAsJavaNetUriDoes() {
        for (b in bases) for (h in hrefs) {
            val expected = runCatching { java.net.URI(b).resolve(java.net.URI(h)).toString() }.getOrNull()
            val got = JavaUri.parse(b)?.let { base -> JavaUri.parse(h)?.let { base.resolve(it).toString() } }
            assertEquals("$b + $h", expected, got)
        }
        for (h in hrefs + bases) {
            val j = runCatching { java.net.URI(h) }.getOrNull()
            val k = JavaUri.parse(h)
            assertEquals("parse $h", j == null, k == null)
            if (j != null && k != null) {
                assertEquals("path of $h", j.rawPath, k.rawPath)
                assertEquals("authority of $h", j.rawAuthority, k.rawAuthority)
                assertEquals("scheme of $h", j.scheme, k.scheme)
            }
        }
    }

    @Test fun resolveKeepsItsOldAnswers() {
        // What Dav.resolve gave with java.net.URI: the same now.
        fun old(base: String, href: String): String {
            val hh = href.replace(" ", "%20")
            return runCatching { java.net.URI(base).resolve(hh).toString() }.getOrDefault(href)
        }
        for (b in bases) for (h in hrefs) {
            val plain = old(b, h)
            val now = Dav.resolve(b, h)
            if (runCatching { java.net.URI(b).resolve(h.replace(" ", "%20")) }.isSuccess) assertEquals("$b + $h", plain, now)
            assertTrue("$b + $h gave $now", runCatching { java.net.URI(now) }.isSuccess || now == h)
        }
    }
}
