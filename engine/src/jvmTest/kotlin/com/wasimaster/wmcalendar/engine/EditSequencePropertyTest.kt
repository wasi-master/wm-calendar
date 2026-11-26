package com.wasimaster.wmcalendar.engine

import com.wasimaster.wmsuite.calendar.RRuleCodec
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.time.Duration

/**
 * Random series put through random runs of edits (this, following, all; moved or not) and
 * deletes, applied as the store applies a plan, against a slow model that tracks every original
 * occurrence one by one. After each step no occurrence may be lost, doubled or misplaced, and the
 * links between items must hold.
 */
class EditSequencePropertyTest {
    /** One occurrence as the model has it: which series holds it now, under which id, when, and called what. */
    private data class Occ(var uid: String, var rid: LocalDateTime, var start: LocalDateTime, var title: String, var changed: Boolean, var gone: Boolean = false)

    private class Store {
        val items = LinkedHashMap<Long, Item>()
        var next = 100L

        fun apply(ops: List<ItemOp>, msg: String) {
            val refs = HashMap<Int, Long>()
            for (op in ops) when (op) {
                is ItemOp.Insert -> {
                    val id = next++
                    items[id] = op.item.copy(id = id)
                    refs[op.ref] = id
                }
                is ItemOp.Update -> {
                    val old = items[op.item.id] ?: throw AssertionError("$msg: update of missing ${op.item.id}")
                    // The organiser's number only goes up.
                    assertTrue("$msg: SEQUENCE went down ${old.sequence} -> ${op.item.sequence}", op.item.sequence >= old.sequence)
                    items[op.item.id] = op.item
                }
                is ItemOp.Delete -> items.remove(op.itemId)
                is ItemOp.Reparent -> {
                    items.remove(op.item.id)
                    val id = next++
                    items[id] = op.item.copy(id = id, masterId = refs[op.masterRef])
                }
            }
        }

        fun masters() = items.values.filter { it.masterId == null }
        fun overridesOf(m: Item) = items.values.filter { it.masterId == m.id }
    }

    private val sourceKeys = mapOf("google:id" to "evt1", "google:etag" to "\"e1\"", "dav:href" to "/cal/u.ics")

    private fun rule(r: Random, start: TimeSpec): String {
        val days = listOf("MO", "TU", "WE", "TH", "FR", "SA", "SU")
        val parts = ArrayList<String>()
        when (r.nextInt(4)) {
            0 -> parts += "FREQ=DAILY"
            1, 2 -> {
                parts += "FREQ=WEEKLY"
                if (r.nextInt(3) == 0) parts += "INTERVAL=2"
                if (r.nextBoolean()) parts += "BYDAY=" + (listOf(days[start.date.dayOfWeek.value - 1]) + days.shuffled(r).take(r.nextInt(2))).distinct().joinToString(",")
            }
            else -> {
                parts += "FREQ=MONTHLY"
                if (start.date.day <= 20 && r.nextBoolean()) parts += "BYMONTHDAY=${start.date.day}"
            }
        }
        when (r.nextInt(3)) {
            0 -> parts += "COUNT=${2 + r.nextInt(25)}"
            1 -> {
                // Often exactly at an occurrence, as most clients write it.
                val base = Item(collectionId = 0, uid = "x", start = start, end = start, rules = listOf(RRuleCodec.parse(parts.joinToString(";"))))
                val last = Expansion.recurrenceSet(base).occurrences().take(2 + r.nextInt(25)).last().plusMinutes(if (r.nextBoolean()) 0L else r.nextInt(600).toLong())
                parts += "UNTIL=" + when (start) {
                    is TimeSpec.AllDay -> last.toLocalDate().toString().replace("-", "")
                    is TimeSpec.Floating -> last.toString().filter(Char::isDigit).let { it.take(8) + "T" + it.drop(8).padEnd(6, '0') }
                    is TimeSpec.Zoned -> LocalDateTime.ofInstant(last.atZone(start.zone).toInstant(), TimeZone.UTC).toString().filter(Char::isDigit).let { it.take(8) + "T" + it.drop(8).padEnd(6, '0') + "Z" }
                }
            }
        }
        return parts.joinToString(";")
    }

    private fun series(r: Random): Item {
        val start = PropGen.start(r, PropGen.date(r))
        val m = Item(
            id = 1, collectionId = 1, uid = "s0", title = "t0", start = start, end = start.plus(if (start.isAllDay) Duration.ofDays(1) else Duration.ofMinutes(45)),
            rules = listOf(RRuleCodec.parse(rule(r, start))), extra = sourceKeys, sequence = r.nextInt(3),
        )
        val first = Expansion.recurrenceSet(m).occurrences().take(30).toList()
        val ex = first.drop(1).filter { r.nextInt(8) == 0 }.map { t ->
            val s = start.withLocal(t)
            if (s is TimeSpec.Zoned && r.nextBoolean()) TimeSpec.Zoned(s.local.atZone(s.zone).withZoneSameInstant(TimeZone.UTC).toLocalDateTime(), TimeZone.UTC) else s
        }
        // Now and then an extra date of its own, on another day and at another time.
        val rd = if (r.nextInt(4) == 0) listOf(start.withLocal(first[r.nextInt(first.size)].plusDays((1 + r.nextInt(5)).toLong()).plusHours(if (start.isAllDay) 0L else 2L))) else emptyList()
        return m.copy(exdates = ex, rdates = rd.filter { Expansion.wallInSeries(m, it) !in first })
    }

    /** A move that keeps every occurrence where the model can follow it: whole days and some time. */
    private fun delta(r: Random, m: Item): Duration {
        if (r.nextBoolean()) return Duration.ZERO
        val days = Duration.ofDays((r.nextInt(7) - 3).toLong())
        // A day in the month moved past the 28th has months without it, and one before the 1st
        // has no number: the model cannot follow either.
        val rule = m.rules.single()
        if (rule.freq == com.wasimaster.wmsuite.calendar.Freq.MONTHLY && m.start.date.day !in 4..25) return if (m.isAllDay) Duration.ZERO else Duration.ofMinutes((r.nextInt(5) * 30 - 60).toLong())
        return if (m.isAllDay) days else days.plusMinutes((r.nextInt(5) * 30 - 60).toLong())
    }

    private fun opened(m: Item, t: LocalDateTime): Item {
        val s = m.start.withLocal(t)
        return m.copy(start = s, end = s.plus(m.duration))
    }

    private fun actual(store: Store, horizon: LocalDateTime, msg: String): List<Occ> {
        val out = ArrayList<Occ>()
        for (m in store.masters()) {
            val all = Expansion.recurrenceSet(m).occurrences().takeWhile { it < horizon }.take(5000).toSet()
            val os = store.overridesOf(m)
            val byRid = os.associateBy { Expansion.wallInSeries(m, it.recurrenceId!!) }
            assertEquals("$msg: two overrides of one occurrence in ${m.uid}", os.size, byRid.size)
            for (t in all) if (t !in byRid) out += Occ(m.uid, t, t, m.title, false)
            for ((rid, o) in byRid) {
                assertEquals("$msg: override's UID is not its series'", m.uid, o.uid)
                if (rid >= horizon) continue
                assertTrue("$msg: override $rid of ${m.uid} names no occurrence (${m.start} ${m.rules} ex=${m.exdates})", rid in all)
                out += Occ(m.uid, rid, o.start.local, o.title, true)
            }
        }
        return out
    }

    private fun one(mine: List<Occ>, k: LocalDateTime, log: StringBuilder): Occ =
        mine.singleOrNull { it.rid == k } ?: throw AssertionError("$log\nthe model has no occurrence at $k: ${mine.map { it.rid }}")

    private fun key(o: Occ) = "${o.uid}|${o.rid}|${o.start}|${o.title}"

    @Test fun randomEditsNeverLoseOrDoubleAnOccurrence() {
        val r = Random(20261126)
        var steps = 0
        repeat(400) { n ->
            val m0 = series(r)
            val store = Store()
            store.items[1] = m0
            val far = m0.start.local.plusYears(3)
            val model = Expansion.recurrenceSet(m0).occurrences().takeWhile { it < far }.take(5000).map { Occ(m0.uid, it, it, m0.title, false) }.toMutableList()
            var titles = 1
            val log = StringBuilder("case $n: ${m0.start} ${m0.rules} ex=${m0.exdates}")
            repeat(8) step@{ s ->
                val masters = store.masters()
                if (masters.isEmpty()) return@step
                val m = masters[r.nextInt(masters.size)]
                val os = store.overridesOf(m)
                val changed = os.map { Expansion.wallInSeries(m, it.recurrenceId!!) }.toSet()
                val horizon = m0.start.local.plusYears(2)
                val occs = Expansion.recurrenceSet(m).occurrences().take(20).takeWhile { it < horizon.minusMonths(2) }.toList()
                if (occs.isEmpty()) return@step
                val k = occs[r.nextInt(occs.size)]
                val title = "t${titles++}"
                val d = delta(r, m)
                val mine = model.filter { !it.gone && it.uid == m.uid }
                val kind = r.nextInt(6)
                // Following or all from an occurrence changed on its own is opened with its own fields: not modelled.
                if (kind in 1..2 && k in changed) return@step
                // Split at an extra date off the rule's days, the new series starts there: a rule that
                // takes its day or its every-other-week from DTSTART cannot be kept. Known, not modelled.
                val rule = m.rules.single()
                val onRule = com.wasimaster.wmsuite.calendar.RecurrenceExpander.expand(rule, m.start.local, Expansion.seriesZone(m), k).firstOrNull() == k
                val implicit = rule.interval > 1 || (rule.freq == com.wasimaster.wmsuite.calendar.Freq.WEEKLY && rule.byDay.isEmpty()) ||
                    (rule.freq == com.wasimaster.wmsuite.calendar.Freq.MONTHLY && rule.byMonthDay.isEmpty())
                if (kind == 1 && !onRule && implicit) return@step
                val first = k == m.start.local
                log.append("\n step $s: ").append(listOf("this", "following", "all", "delete this", "delete following", "this again")[kind]).append(" at $k by $d -> $title on ${m.uid} ${m.start} ${m.rules}")
                val ops: List<ItemOp>
                when (kind) {
                    0, 5 -> {
                        val base = os.firstOrNull { Expansion.wallInSeries(m, it.recurrenceId!!) == k } ?: opened(m, k)
                        val edited = base.copy(title = title, start = base.start.plus(d), end = base.end.plus(d))
                        ops = EditPlanner.planEdit(m, os, k, edited, EditScope.THIS).ops
                        one(mine, k, log).let { it.start = it.start.plus(d); it.title = title; it.changed = true }
                    }
                    1, 2 -> {
                        val edited = opened(m, k).let { it.copy(title = title, start = it.start.plus(d), end = it.end.plus(d)) }
                        val scope = if (kind == 1) EditScope.FOLLOWING else EditScope.ALL
                        ops = EditPlanner.planEdit(m, os, k, edited, scope).ops
                        val tail = ops.filterIsInstance<ItemOp.Insert>().firstOrNull { it.item.masterId == null && it.item.recurrenceId == null }?.item
                        if (scope == EditScope.FOLLOWING && !first) {
                            assertTrue("$log\nno new series", tail != null)
                            assertEquals("$log\nthe new series names the old", m.uid, tail!!.extra["RELATED-TO"])
                            assertTrue("$log\nnew uid", tail.uid != m.uid)
                        }
                        val from = if (scope == EditScope.FOLLOWING && !first) k else LocalDateTime.FAR_PAST
                        for (o in mine) {
                            if (o.rid < from) continue
                            if (o.start == o.rid) o.start = o.start.plus(d)
                            o.rid = o.rid.plus(d)
                            if (tail != null) o.uid = tail.uid
                            if (o.rid == k.plus(d)) o.changed = false
                            if (!o.changed) o.title = title
                        }
                    }
                    3 -> {
                        ops = EditPlanner.planDelete(m, os, k, EditScope.THIS).ops
                        one(mine, k, log).gone = true
                    }
                    else -> {
                        ops = EditPlanner.planDelete(m, os, k, EditScope.FOLLOWING).ops
                        mine.filter { it.rid >= k }.forEach { it.gone = true }
                    }
                }
                // Nothing new carries the source's ids of the item it was made from.
                for (op in ops) {
                    val made = when (op) {
                        is ItemOp.Insert -> op.item
                        is ItemOp.Reparent -> op.item
                        else -> null
                    } ?: continue
                    assertFalse("$log\nsource keys on a new item: ${made.extra.keys}", made.extra.keys.any(CollectionKeys::isSourceBound))
                }
                store.apply(ops, log.toString())
                steps++
                val want = model.filter { !it.gone && it.rid < horizon }.map(::key).sorted()
                val got = actual(store, horizon, log.toString()).map(::key).sorted()
                assertEquals("$log\nmissing ${want - got.toSet()}\nextra ${got - want.toSet()}", want, got)
            }
        }
        assertTrue(steps > 1500)
    }
}
