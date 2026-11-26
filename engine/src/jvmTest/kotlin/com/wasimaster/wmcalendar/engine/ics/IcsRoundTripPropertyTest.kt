package com.wasimaster.wmcalendar.engine.ics

import com.wasimaster.wmcalendar.engine.Attendee
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.Partstat
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmsuite.calendar.RRuleCodec
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * Random valid content written and read back: component trees at the content-line layer, and
 * items whose unmodelled parameters (an organiser's CN, a CHAIR, a MEMBER list) must survive.
 * The written text is also re-folded at random, with other line endings, and must read the same.
 */
class IcsRoundTripPropertyTest {
    private val now = Instant.parse("2026-11-25T08:00:00Z")

    private fun text(r: Random, max: Int, allowEmpty: Boolean = true): String {
        val sb = StringBuilder()
        val n = r.nextInt(max + 1).let { if (!allowEmpty && it == 0) 1 else it }
        repeat(n) {
            when (r.nextInt(10)) {
                0 -> sb.append(";,:\"^'\\=\n".let { it[r.nextInt(it.length)] })
                1 -> sb.appendCodePoint(0xE0 + r.nextInt(0x500))
                2 -> sb.appendCodePoint(0x4E00 + r.nextInt(0x1000))
                3 -> sb.appendCodePoint(0x1F300 + r.nextInt(0x300))
                4 -> sb.append(' ')
                else -> sb.append('a' + r.nextInt(26))
            }
        }
        return sb.toString()
    }

    private fun xname(r: Random) = "X-" + List(1 + r.nextInt(8)) { ('A' + r.nextInt(26)) }.joinToString("") + if (r.nextBoolean()) "-" + r.nextInt(100) else ""

    private fun comp(r: Random, depth: Int, budget: IntArray): Comp {
        val c = Comp(if (depth > 0 && r.nextInt(3) == 0) "VALARM" else xname(r))
        repeat(r.nextInt(5)) {
            val params = List(r.nextInt(3)) { xname(r) to text(r, 12).replace("\n", if (r.nextBoolean()) "\n" else "") }.distinctBy { it.first }
            // A raw line break cannot be in a value: the writer would drop it.
            c.props += Prop(xname(r), params, text(r, 120).replace("\n", ""))
        }
        while (budget[0] > 0 && depth < 6 && r.nextInt(3) == 0) {
            budget[0]--
            c.children += comp(r, depth + 1, budget)
        }
        return c
    }

    private fun same(a: Comp, b: Comp, path: String = a.name) {
        assertEquals(path, a.name, b.name)
        assertEquals(path, a.props, b.props)
        assertEquals(path, a.children.size, b.children.size)
        a.children.indices.forEach { same(a.children[it], b.children[it], "$path/${a.children[it].name}") }
    }

    /** [doc] unfolded and folded again at random points (never inside a character), with [eol]. */
    private fun refold(doc: String, r: Random, eol: String): String = buildString {
        for (line in ContentLines.unfold(doc)) {
            var i = 0
            var run = 0
            while (i < line.length) {
                val len = Character.charCount(line.codePointAt(i))
                if (run > 0 && r.nextInt(30) == 0) {
                    append(eol).append(if (r.nextBoolean()) ' ' else '\t')
                    run = 0
                }
                append(line, i, i + len)
                run++
                i += len
            }
            append(eol)
        }
    }

    @Test fun componentTreesSurviveWriteAndRead() {
        val r = Random(5545)
        repeat(3000) { n ->
            val root = comp(r, 0, intArrayOf(12))
            val out = ContentLines.write(root.lines())
            for (l in out.removeSuffix("\r\n").split("\r\n")) assertTrue("tree $n: $l", l.toByteArray().size <= 75)
            val back = ContentLines.parse(out).single()
            same(root, back)
            val again = ContentLines.parse(refold(out, r, listOf("\r\n", "\n", "\r")[r.nextInt(3)])).single()
            same(root, again)
        }
    }

    private val zones = listOf("UTC", "Europe/Berlin", "America/New_York", "Asia/Dhaka", "Australia/Lord_Howe", "America/Argentina/Buenos_Aires")

    private fun item(r: Random, n: Int): Item {
        val zone = TimeZone.of(zones[r.nextInt(zones.size)])
        val start = TimeSpec.Zoned(LocalDateTime.of(2020 + r.nextInt(10), 1 + r.nextInt(12), 1 + r.nextInt(28), r.nextInt(24), r.nextInt(60), r.nextInt(60)), zone)
        val org = if (r.nextBoolean()) "org$n@example.com" else null
        val guests = List(r.nextInt(4)) { i ->
            val email = if (i == 0 && org != null && r.nextBoolean()) org else "g$i@example.com"
            Attendee(email, text(r, 15).trim(), Partstat.entries[r.nextInt(Partstat.entries.size)], r.nextBoolean(), isOrganizer = email == org)
        }.distinctBy { it.email }
        val extra = LinkedHashMap<String, String>()
        if (org != null && r.nextBoolean()) {
            extra[IcsCodec.EXTRA_ORGANIZER + org] = Prop.paramsText(listOf("CN" to text(r, 20, allowEmpty = false), "SENT-BY" to "mailto:pa$n@example.com"))
        }
        for (g in guests) {
            val params = ArrayList<Pair<String, String>>()
            // In the order the writer puts them: PARTSTAT, ROLE, then the rest as read.
            if (r.nextInt(3) == 0 && g.partstat == Partstat.NEEDS_ACTION) params += "PARTSTAT" to "COMPLETED"
            if (r.nextInt(3) == 0) params += "ROLE" to if (g.optional) "NON-PARTICIPANT" else "CHAIR"
            if (r.nextInt(3) == 0) params += "MEMBER" to "mailto:list1@example.com,mailto:list2@example.com"
            if (r.nextInt(3) == 0) params += "X-NOTE" to text(r, 10)
            if (params.isNotEmpty()) extra[IcsCodec.EXTRA_ATTENDEE + g.email] = Prop.paramsText(params)
        }
        // A series split off another names it; a second sibling link, which the model does not hold, stays as written.
        if (r.nextInt(3) == 0) extra[IcsCodec.EXTRA_SPLIT_FROM] = "rt${n + 1}@x"
        val props = ArrayList<String>()
        if (r.nextBoolean()) props += Prop("X-APPLE-STRUCTURED-LOCATION", listOf("VALUE" to "URI", "X-TITLE" to text(r, 10)), "geo:1,2").line()
        if (IcsCodec.EXTRA_SPLIT_FROM in extra && r.nextBoolean()) props += Prop("RELATED-TO", listOf("RELTYPE" to "SIBLING"), "other$n@x").line()
        if (props.isNotEmpty()) extra[IcsCodec.EXTRA_PROPS] = props.joinToString("\n")
        return Item(
            collectionId = 0, uid = "rt$n@x", title = text(r, 40).trim(), description = text(r, 80), location = text(r, 20),
            start = start, end = start.plus(Duration.ofMinutes(r.nextInt(600).toLong())),
            rules = if (r.nextBoolean()) listOf(RRuleCodec.parse("FREQ=WEEKLY;COUNT=${1 + r.nextInt(9)}")) else emptyList(),
            organizer = org, attendees = guests, sequence = r.nextInt(4), extra = extra,
            parentUid = if (r.nextInt(4) == 0) "parent$n@x" else null,
        )
    }

    @Test fun itemsWithUnmodelledParametersSurvive() {
        val r = Random(6868)
        repeat(1500) { n ->
            val i = item(r, n)
            val once = IcsCodec.encode(listOf(IcsSeries(i)), now = now)
            val msg = "item $n\n$once"
            val back = IcsCodec.decode(once).series.single().master
            // The reader may add the organiser's CN it was given from the guest list; the rest is as made.
            val added = back.extra.filterKeys { it !in i.extra && it.startsWith(IcsCodec.EXTRA_ORGANIZER) }
            assertEquals(msg, i.copy(start = back.start, end = back.end), back.copy(extra = back.extra - added.keys))
            assertEquals(msg, i.start.instant(TimeZone.UTC), back.start.instant(TimeZone.UTC))
            assertEquals(msg, i.end.instant(TimeZone.UTC), back.end.instant(TimeZone.UTC))
            assertEquals(msg, once, IcsCodec.encode(listOf(IcsSeries(back)), now = now))
            // Re-folded by another writer, with other line endings: the same.
            val refolded = refold(once, r, listOf("\r\n", "\n", "\r")[r.nextInt(3)])
            assertEquals(msg, back, IcsCodec.decode(refolded).series.single().master)
            assertEquals(msg, back, IcsCodec.decode(String(ContentLines.unfoldBytes(refolded.toByteArray()), Charsets.UTF_8)).series.single().master)
        }
    }
}
