package com.wasimaster.wmcalendar.engine.ics

import com.wasimaster.wmcalendar.engine.Expansion
import com.wasimaster.wmcalendar.engine.Partstat
import com.wasimaster.wmcalendar.engine.Status
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toJavaLocalDateTime
import kotlinx.datetime.toLocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.format.DateTimeFormatter
import java.util.TreeMap
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * An organiser keeps changing a series and emails each change (iTIP over iMIP, RFC 5546): the
 * whole series, one occurrence, one occurrence "and every later one" (RANGE=THISANDFUTURE),
 * cancels of each kind, guests' answers and counter-proposals. The emails arrive twice, out of
 * order and late, with RECURRENCE-IDs in the organiser's zone, in UTC or in a third zone. The
 * attendee's calendar, built by reading each with [Itip] and writing what it says the way the
 * invitation screen does, must show what a slow model of RFC 5546 says it should, occurrence
 * by occurrence.
 *
 * The model, per occurrence named by its original start (its RECURRENCE-ID):
 * - A copy of the whole series applies when its SEQUENCE is at least the series'. It replaces
 *   every occurrence, except one changed on its own by a newer email (a higher SEQUENCE than
 *   this copy's): components are numbered one by one.
 * - A change to one occurrence applies unless that occurrence has a copy of its own with a
 *   higher SEQUENCE. One never changed on its own has no number and takes any change
 *   (an organiser may number a new instance from 0).
 * - A change "from here on" changes every later occurrence not changed on its own, moved by as
 *   much as that one moved; from the start of such a change, an older one is out of date.
 * - A cancel takes out the occurrence (or every one from there on) on the same terms.
 * - A guest's answer is recorded on the occurrence (or every one) it names; the organiser's
 *   next copy carries the organiser's own record. An answer for a cancelled occurrence is not
 *   one. A counter-proposal changes nothing.
 *
 * Left out, as RFC 5546 leaves them open or the app splits instead of keeping ranges: a
 * change "from here on" starting before an earlier one, a whole copy read before a newer
 * change "from here on", and emails replayed out of order where the result depends on which
 * component's number counts. Those are not generated.
 */
class ItipPropertyTest {
    private val uid = "prop-series@example.com"
    private val me = "me@example.org"
    private val sam = "sam@example.com"
    private val local = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")

    /** [this] in [f], through java.time: the test writes its files with the formatter the phone used. */
    private fun LocalDateTime.format(f: DateTimeFormatter): String = f.format(toJavaLocalDateTime())

    // ---- the organiser ----

    private data class Ov(val start: LocalDateTime, val length: Duration, val title: String, val seq: Int, val sam: Partstat)
    private data class Rg(val from: Int, val delta: Duration, val length: Duration, val title: String, val seq: Int, val sam: Partstat)

    /** The organiser's own copy. Occurrence k starts at [orig] k, in [zone]. */
    private class Org(val zone: TimeZone, val t0: LocalDateTime, val stepDays: Long, val count: Int?) {
        var shift: Duration = Duration.ZERO
        var length: Duration = Duration.ofHours(1)
        var title = "Weekly sync"
        var seq = 0
        var sam = Partstat.NEEDS_ACTION
        val overrides = TreeMap<Int, Ov>()
        val exdates = sortedSetOf<Int>()
        val ranges = ArrayList<Rg>()
        var cut: Int? = null
        var cancelled = false

        fun orig(k: Int): LocalDateTime = t0.plus(shift).plusDays(stepDays * k)
        fun last(h: Int): Int = minOf(count ?: h, cut ?: h, h)
        fun live(h: Int): List<Int> = (0 until last(h)).filter { it !in exdates }
        fun rangeAt(k: Int): Rg? = ranges.lastOrNull { it.from <= k }
        fun copy(): Snap = Snap(shift, length, title, seq, sam, TreeMap(overrides), exdates.toSortedSet(), ArrayList(ranges), cut)
    }

    /** The organiser's copy at one moment, as a whole-series email carries it. */
    private data class Snap(
        val shift: Duration, val length: Duration, val title: String, val seq: Int, val sam: Partstat,
        val overrides: Map<Int, Ov>, val exdates: Set<Int>, val ranges: List<Rg>, val cut: Int?,
    )

    private enum class RidForm { ORG, UTC, OTHER }

    private sealed interface Msg {
        val seq: Int

        data class Whole(val snap: Snap) : Msg { override val seq get() = snap.seq }
        data class One(val wall: LocalDateTime, val start: LocalDateTime, val length: Duration, val title: String, override val seq: Int, val sam: Partstat, val form: RidForm, val utcStart: Boolean) : Msg
        data class Range(val wall: LocalDateTime, val delta: Duration, val length: Duration, val title: String, override val seq: Int, val sam: Partstat, val form: RidForm) : Msg
        data class CancelAll(override val seq: Int) : Msg
        data class CancelSome(val walls: List<LocalDateTime>, override val seq: Int, val form: RidForm) : Msg
        data class CancelFrom(val wall: LocalDateTime, override val seq: Int, val form: RidForm) : Msg
        data class Answer(val wall: LocalDateTime?, val answer: Partstat, override val seq: Int, val form: RidForm) : Msg
        data class Counter(val wall: LocalDateTime?, override val seq: Int) : Msg
    }

    // ---- the files ----

    private fun utc(zone: TimeZone, wall: LocalDateTime) = ZonedDateTime.of(wall, zone).withZoneSameInstant(TimeZone.UTC).toLocalDateTime().format(local) + "Z"

    private val other = TimeZone.of("Asia/Tokyo")

    private fun rid(zone: TimeZone, wall: LocalDateTime, form: RidForm, range: Boolean = false): String {
        val r = if (range) ";RANGE=THISANDFUTURE" else ""
        return when (form) {
            RidForm.ORG -> "RECURRENCE-ID$r;TZID=${zone.id}:${wall.format(local)}"
            RidForm.UTC -> "RECURRENCE-ID$r:${utc(zone, wall)}"
            RidForm.OTHER -> "RECURRENCE-ID$r;TZID=${other.id}:${ZonedDateTime.of(wall, zone).withZoneSameInstant(other).toLocalDateTime().format(local)}"
        }
    }

    private fun event(zone: TimeZone, seq: Int, start: LocalDateTime, length: Duration, title: String, samSays: Partstat, lines: List<String>, utcStart: Boolean = false): String {
        val times = if (utcStart) listOf("DTSTART:${utc(zone, start)}", "DTEND:${utc(zone, start.plus(length))}")
        else listOf("DTSTART;TZID=${zone.id}:${start.format(local)}", "DTEND;TZID=${zone.id}:${start.plus(length).format(local)}")
        return (listOf("BEGIN:VEVENT", "UID:$uid", "DTSTAMP:20260101T000000Z", "SEQUENCE:$seq") + lines + times + listOf(
            "SUMMARY:$title", "ORGANIZER;CN=Ana:mailto:ana@example.com",
            "ATTENDEE;CN=Me;PARTSTAT=NEEDS-ACTION;RSVP=TRUE:mailto:$me",
            "ATTENDEE;CN=Sam;PARTSTAT=${samSays.name.replace('_', '-')}:mailto:$sam",
            "END:VEVENT",
        )).joinToString("\r\n")
    }

    private fun file(method: String, vararg events: String) =
        "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//Test//Organiser//EN\r\nMETHOD:$method\r\n" + events.joinToString("\r\n") + "\r\nEND:VCALENDAR\r\n"

    private fun render(o: Org, m: Msg): String {
        val z = o.zone
        return when (m) {
            is Msg.Whole -> {
                val s = m.snap
                val orig = { k: Int -> o.t0.plus(s.shift).plusDays(o.stepDays * k) }
                val count = listOfNotNull(o.count, s.cut).minOrNull()
                val master = event(z, s.seq, orig(0), s.length, s.title, s.sam, listOfNotNull(
                    "RRULE:FREQ=${if (o.stepDays == 1L) "DAILY" else "WEEKLY"}" + (count?.let { ";COUNT=$it" } ?: ""),
                    s.exdates.takeIf { it.isNotEmpty() }?.let { ex -> "EXDATE;TZID=${z.id}:" + ex.joinToString(",") { orig(it).format(local) } },
                ))
                val ranges = s.ranges.map { r -> event(z, r.seq, orig(r.from).plus(r.delta), r.length, r.title, r.sam, listOf(rid(z, orig(r.from), RidForm.ORG, range = true))) }
                val overrides = s.overrides.map { (k, v) -> event(z, v.seq, v.start, v.length, v.title, v.sam, listOf(rid(z, orig(k), RidForm.ORG))) }
                file("REQUEST", master, *(ranges + overrides).toTypedArray())
            }
            is Msg.One -> file("REQUEST", event(z, m.seq, m.start, m.length, m.title, m.sam, listOf(rid(z, m.wall, m.form)), m.utcStart))
            is Msg.Range -> file("REQUEST", event(z, m.seq, m.wall.plus(m.delta), m.length, m.title, m.sam, listOf(rid(z, m.wall, m.form, range = true))))
            is Msg.CancelAll -> file("CANCEL", event(z, m.seq, o.orig(0), o.length, o.title, Partstat.NEEDS_ACTION, listOf("STATUS:CANCELLED")))
            is Msg.CancelSome -> file("CANCEL", *m.walls.map { w -> event(z, m.seq, w, o.length, o.title, Partstat.NEEDS_ACTION, listOf("STATUS:CANCELLED", rid(z, w, m.form))) }.toTypedArray())
            is Msg.CancelFrom -> file("CANCEL", event(z, m.seq, m.wall, o.length, o.title, Partstat.NEEDS_ACTION, listOf("STATUS:CANCELLED", rid(z, m.wall, m.form, range = true))))
            is Msg.Answer -> {
                // A REPLY holds only the guest's own line.
                val lines = listOfNotNull(
                    "BEGIN:VEVENT", "UID:$uid", "DTSTAMP:20260101T000000Z", "SEQUENCE:${m.seq}",
                    m.wall?.let { rid(z, it, m.form) },
                    "DTSTART;TZID=${z.id}:${(m.wall ?: o.orig(0)).format(local)}",
                    "ORGANIZER;CN=Ana:mailto:ana@example.com",
                    "ATTENDEE;CN=Sam;PARTSTAT=${m.answer.name}:mailto:$sam",
                    "END:VEVENT",
                )
                file("REPLY", lines.joinToString("\r\n"))
            }
            is Msg.Counter -> file("COUNTER", event(z, m.seq, (m.wall ?: o.orig(0)).plusHours(2), o.length, o.title, Partstat.NEEDS_ACTION, listOfNotNull(m.wall?.let { rid(z, it, RidForm.ORG) })))
        }
    }

    // ---- the model ----

    private data class Occ(val start: Instant, val end: Instant, val title: String, val sam: Partstat, val own: Int?)

    private class Model(val o: Org, val horizon: Int) {
        val occ = TreeMap<LocalDateTime, Occ>()
        var exists = false
        var seq = -1
        /** Where a change "from here on" starts, and its number. */
        val ranges = TreeMap<LocalDateTime, Int>()

        fun at(w: LocalDateTime) = ZonedDateTime.of(w, o.zone).toInstant()

        fun apply(m: Msg) {
            when (m) {
                is Msg.Whole -> {
                    if (exists && m.seq < seq) return
                    val s = m.snap
                    val orig = { k: Int -> o.t0.plus(s.shift).plusDays(o.stepDays * k) }
                    val next = TreeMap<LocalDateTime, Occ>()
                    val last = listOfNotNull(o.count, s.cut, horizon).min()
                    for (k in 0 until last) {
                        if (k in s.exdates) continue
                        val w = orig(k)
                        val ov = s.overrides[k]
                        val r = s.ranges.lastOrNull { it.from <= k }
                        next[w] = when {
                            ov != null -> Occ(at(ov.start), at(ov.start.plus(ov.length)), ov.title, ov.sam, ov.seq)
                            r != null -> Occ(at(w.plus(r.delta)), at(w.plus(r.delta).plus(r.length)), r.title, r.sam, null)
                            else -> Occ(at(w), at(w.plus(s.length)), s.title, s.sam, null)
                        }
                    }
                    // A newer change to one occurrence, read first, stays.
                    for ((w, c) in occ) if (c.own != null && c.own > m.seq) next[w] = c
                    occ.clear(); occ.putAll(next)
                    ranges.clear(); s.ranges.forEach { ranges[orig(it.from)] = it.seq }
                    seq = m.seq
                    exists = true
                }
                is Msg.One -> {
                    val c = occ[m.wall]
                    if (c?.own != null && m.seq < c.own) return
                    occ[m.wall] = Occ(at(m.start), at(m.start.plus(m.length)), m.title, m.sam, m.seq)
                }
                is Msg.Range -> {
                    val c = occ[m.wall]
                    if (c?.own != null && m.seq < c.own) return
                    ranges[m.wall]?.let { if (m.seq < it) return }
                    for ((w, x) in occ.tailMap(m.wall, true).toMap()) {
                        if (w != m.wall && x.own != null) continue
                        occ[w] = Occ(at(w.plus(m.delta)), at(w.plus(m.delta).plus(m.length)), m.title, m.sam, null)
                    }
                    ranges[m.wall] = m.seq
                }
                is Msg.CancelAll -> if (m.seq >= seq) { occ.clear(); exists = false }
                is Msg.CancelSome -> for (w in m.walls) {
                    val c = occ[w] ?: continue
                    if (c.own == null || m.seq >= c.own) occ.remove(w)
                }
                is Msg.CancelFrom -> {
                    val c = occ[m.wall]
                    if (c?.own != null && m.seq < c.own) return
                    occ.tailMap(m.wall, true).clear()
                    ranges.tailMap(m.wall, true).clear()
                }
                is Msg.Answer -> if (m.wall == null) {
                    if (m.seq >= seq) for ((w, c) in occ.toMap()) occ[w] = c.copy(sam = m.answer)
                } else {
                    val c = occ[m.wall] ?: return
                    if (c.own != null && m.seq < c.own) return
                    occ[m.wall] = c.copy(sam = m.answer)
                }
                is Msg.Counter -> Unit
            }
        }

        fun shown(until: Instant) = occ.values.filter { it.start < until }.map { Triple(it.start, it.end, it.title) to it.sam }.sortedBy { it.first.first }
    }

    // ---- the attendee's calendar ----

    /** The series in the calendar by UID, written as the invitation screen writes an outcome. */
    private class Calendar(val zone: TimeZone) {
        val series = LinkedHashMap<String, IcsSeries>()
        private var nextId = 1L

        /** As the store keeps it: ids of its own, overrides under their series. */
        private fun store(s: IcsSeries) {
            val id = series[s.uid]?.master?.id ?: nextId++
            series[s.uid] = IcsSeries(s.master.copy(id = id, masterId = null, recurrenceId = null), if (s.master.isRecurring) s.overrides.map { it.copy(id = nextId++, masterId = id, uid = s.uid) } else emptyList())
        }

        fun read(text: String) {
            val msg = Itip.read(text, zone) ?: return
            val head = series[msg.first!!.uid]
            val splits = head?.let { h -> Itip.family(h) { series[it] }.drop(1) } ?: emptyList()
            when (val out = Itip.outcome(msg, head, splits)) {
                is ItipOutcome.New -> (listOf(out.series) + out.splits).forEach(::store)
                is ItipOutcome.Update -> {
                    out.removed.forEach { series.remove(it) }
                    (listOf(out.series) + out.splits).forEach(::store)
                }
                is ItipOutcome.Cancel -> if (head != null) {
                    val w = Itip.cancelled(head, out, splits)
                    w.removed.forEach { series.remove(it) }
                    w.put.forEach(::store)
                }
                is ItipOutcome.Reply -> if (head != null) Itip.replied(head, out, splits).forEach(::store)
                ItipOutcome.Current, is ItipOutcome.Unsupported -> Unit
            }
        }

        fun shown(until: Instant): List<Pair<Triple<Instant, Instant, String>, Partstat>> = series.values.flatMap { s ->
            val m = s.master
            fun samOf(i: com.wasimaster.wmcalendar.engine.Item) = i.attendees.first { it.email == "sam@example.com" }.partstat
            val byRid = s.overrides.associateBy { Expansion.wallInSeries(m, it.recurrenceId!!) }
            val plain = if (!m.isRecurring) sequenceOf(m.start.local) else Expansion.recurrenceSet(m).occurrences()
            plain.map { m.start.withLocal(it) }.takeWhile { it.instant(zone) < until }.filter { it.local !in byRid }
                .map { st -> Triple(st.instant(zone), st.plus(m.duration).instant(zone), m.title) to samOf(m) }.toList() +
                byRid.values.filter { it.status != Status.CANCELLED && it.start.instant(zone) < until }.map { Triple(it.start.instant(zone), it.end.instant(zone), it.title) to samOf(it) }
        }.sortedBy { it.first.first }
    }

    // ---- the run ----

    private val zones = listOf("America/New_York", "Europe/Berlin", "Asia/Kolkata", "Australia/Sydney").map { TimeZone.of(it) }
    private val ours = listOf("UTC", "Asia/Dhaka", "America/Los_Angeles").map { TimeZone.of(it) }
    private val oddShifts = listOf(15L, 45L, -15L, -45L, 105L, -75L).map { Duration.ofMinutes(it) }
    private val rangeShifts = listOf(Duration.ZERO, Duration.ofMinutes(30), Duration.ofHours(1), Duration.ofHours(-1), Duration.ofDays(1))
    private val answers = listOf(Partstat.ACCEPTED, Partstat.DECLINED, Partstat.TENTATIVE)

    private fun run(seed: Int) {
        val rnd = Random(seed)
        val horizon = 24
        val org = Org(zones.random(rnd), LocalDateTime.of(2026, 3, 2, 9, 30), if (rnd.nextInt(3) == 0) 1 else 7, if (rnd.nextBoolean()) null else 10 + rnd.nextInt(10))
        val sent = ArrayList<Msg>()
        sent += Msg.Whole(org.copy())
        val form = { RidForm.entries.random(rnd) }
        repeat(6 + rnd.nextInt(14)) {
            if (org.cancelled) return@repeat
            val live = org.live(horizon)
            // Where a change "from here on" starts, its own component is that occurrence: the organiser
            // changes it there, so one RECURRENCE-ID never names two components in one file.
            val k = live.filter { j -> org.ranges.none { it.from == j } }.randomOrNull(rnd)
            when (rnd.nextInt(100)) {
                in 0..9 -> { org.title = "Sync " + rnd.nextInt(100); org.seq++; sent += Msg.Whole(org.copy()) }
                in 10..14 -> {
                    // A new time for every one: the organiser's calendar drops the changed ones (as Google does).
                    org.shift = org.shift.plus(listOf(Duration.ofHours(1), Duration.ofMinutes(-30), Duration.ofDays(1)).random(rnd))
                    org.length = listOf(Duration.ofHours(1), Duration.ofMinutes(90)).random(rnd)
                    org.overrides.clear(); org.ranges.clear(); org.seq++
                    sent += Msg.Whole(org.copy())
                }
                in 15..19 -> sent += Msg.Whole(org.copy())
                in 20..39 -> if (k != null) {
                    org.seq++
                    val ov = Ov(org.orig(k).plus(oddShifts.random(rnd)), listOf(Duration.ofHours(1), Duration.ofMinutes(45)).random(rnd), "Moved " + rnd.nextInt(100), org.seq, org.overrides[k]?.sam ?: org.rangeAt(k)?.sam ?: org.sam)
                    org.overrides[k] = ov
                    sent += Msg.One(org.orig(k), ov.start, ov.length, ov.title, org.seq, ov.sam, form(), rnd.nextInt(4) == 0)
                }
                in 40..51 -> {
                    val from = (org.ranges.lastOrNull()?.from ?: 1).coerceAtLeast(1)
                    val kk = live.filter { it >= from }.randomOrNull(rnd)
                    if (kk != null) {
                        org.seq++
                        val r = Rg(kk, rangeShifts.random(rnd), org.length, "From here " + rnd.nextInt(100), org.seq, org.sam)
                        org.ranges.removeAll { it.from >= kk }; org.ranges += r
                        org.overrides.remove(kk)
                        sent += Msg.Range(org.orig(kk), r.delta, r.length, r.title, r.seq, r.sam, form())
                    }
                }
                in 52..61 -> if (live.size > 2) {
                    val ks = live.filter { j -> org.ranges.none { it.from == j } }.shuffled(rnd).take(1 + rnd.nextInt(2)).sorted()
                    org.seq++
                    ks.forEach { org.exdates += it; org.overrides.remove(it) }
                    sent += Msg.CancelSome(ks.map(org::orig), org.seq, form())
                }
                in 62..67 -> if (live.size > 3) {
                    val kk = live.drop(1).random(rnd)
                    org.seq++
                    org.cut = kk
                    org.ranges.removeAll { it.from >= kk }
                    org.overrides.keys.removeAll { it >= kk }
                    sent += Msg.CancelFrom(org.orig(kk), org.seq, form())
                }
                in 68..69 -> { org.seq++; org.cancelled = true; sent += Msg.CancelAll(org.seq) }
                in 70..89 -> {
                    val a = answers.random(rnd)
                    val one = if (rnd.nextBoolean()) k else null
                    sent += Msg.Answer(one?.let(org::orig), a, org.seq, form())
                    // Sometimes the organiser has it before its next email.
                    if (rnd.nextBoolean()) {
                        if (one == null) {
                            org.sam = a
                            org.overrides.replaceAll { _, v -> v.copy(sam = a) }
                            org.ranges.replaceAll { it.copy(sam = a) }
                        } else org.overrides[one]?.let { org.overrides[one] = it.copy(sam = a) }
                    }
                }
                else -> sent += Msg.Counter(k?.let(org::orig), org.seq)
            }
        }

        // Delivery: in order, then with copies twice, neighbours swapped and old ones late.
        val delivered = ArrayList<Msg>()
        val probe = Model(org, horizon)
        for ((i, m) in sent.withIndex()) {
            val prev = delivered.lastOrNull()
            if (i > 1 && prev != null && swappable(prev, m) && rnd.nextInt(5) == 0) {
                delivered.add(delivered.size - 1, m)
            } else delivered += m
            if (rnd.nextInt(6) == 0) delivered += delivered.last()
            // An old email turning up late, when the model calls it out of date for sure.
            if (i > 0 && rnd.nextInt(6) == 0) {
                val old = sent.subList(0, i).random(rnd)
                probe.occ.clear(); probe.ranges.clear(); probe.exists = false; probe.seq = -1
                delivered.forEach(probe::apply)
                if (clearlyStale(probe, old)) delivered += old
            }
            if (delivered.last() is Msg.CancelAll) break
        }

        val us = ours.random(rnd)
        val cal = Calendar(us)
        val model = Model(org, horizon)
        val until = ZonedDateTime.of(org.t0.plusDays(org.stepDays * (horizon - 4)), org.zone).toInstant()
        for ((step, m) in delivered.withIndex()) {
            cal.read(render(org, m))
            model.apply(m)
            assertEquals("seed $seed, after email $step ${m::class.simpleName} (org ${org.zone}, us $us)\n" + delivered.take(step + 1).joinToString("\n"), model.shown(until), cal.shown(until))
        }
        // Read in order with nothing lost, the model is the organiser's own copy.
        if (!org.cancelled) {
            val inOrder = Model(org, horizon)
            sent.forEach(inOrder::apply)
            val truth = Model(org, horizon).also { it.apply(Msg.Whole(org.copy())) }
            assertEquals("seed $seed: the model itself", truth.shown(until).map { it.first }, inOrder.shown(until).map { it.first })
        }
    }

    /** Two emails whose order cannot matter: each about other occurrences, neither about the whole series. */
    private fun swappable(a: Msg, b: Msg): Boolean {
        fun walls(m: Msg): Set<LocalDateTime>? = when (m) {
            is Msg.One -> setOf(m.wall)
            is Msg.CancelSome -> m.walls.toSet()
            is Msg.Answer -> m.wall?.let(::setOf)
            else -> null
        }
        // A newer change to one occurrence read before an older copy of the whole series: that change stays.
        if (a is Msg.Whole && b is Msg.One) return true
        val x = walls(a) ?: return false
        val y = walls(b) ?: return false
        // An answer and a change to one occurrence touch the same day only if they name it.
        return x.intersect(y).isEmpty() && !(a is Msg.Answer || b is Msg.Answer)
    }

    /** Whether the model has a newer copy of everything [m] touches, so reading it again must change nothing. */
    private fun clearlyStale(model: Model, m: Msg): Boolean = when (m) {
        is Msg.Whole -> model.exists && m.seq < model.seq
        is Msg.One -> model.occ[m.wall]?.own?.let { m.seq < it } == true
        is Msg.CancelSome -> m.walls.all { w -> model.occ[w]?.own?.let { m.seq < it } == true }
        else -> false
    }

    @Test fun theAttendeesCalendarFollowsTheOrganiser() {
        for (seed in 0 until 1500) run(seed)
    }
}
