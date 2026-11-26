package com.wasimaster.wmcalendar.engine.ics

import com.wasimaster.wmcalendar.engine.Alarm
import com.wasimaster.wmcalendar.engine.AlertLevel
import com.wasimaster.wmcalendar.engine.Attendee
import com.wasimaster.wmcalendar.engine.Expansion
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.ItemType
import com.wasimaster.wmcalendar.engine.Partstat
import com.wasimaster.wmcalendar.engine.Privacy
import com.wasimaster.wmcalendar.engine.Status
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmsuite.calendar.RRuleCodec
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** One series from a file: its master (or a lone event) and its changed occurrences, all with one UID. */
data class IcsSeries(val master: Item, val overrides: List<Item> = emptyList()) {
    val uid: String get() = master.uid
}

/** What a calendar file holds, read into items with no calendar yet ([Item.collectionId] 0). */
data class IcsCalendar(
    val name: String? = null,
    val description: String? = null,
    val color: Int? = null,
    val zone: TimeZone? = null,
    val series: List<IcsSeries> = emptyList(),
    /** Components read but not kept: journals, free/busy blocks, events with no start. */
    val skipped: Int = 0,
    /** The iTIP method (REQUEST, REPLY, CANCEL…) of a file sent as an invitation; null for a plain calendar. */
    val method: String? = null,
)

/**
 * Calendar files to items and back. What the model holds is read into its fields; every
 * property and sub-component it does not hold is kept, as written, in [Item.extra], and
 * written back out in place, so a file read and written again loses nothing that matters to
 * another calendar.
 */
object IcsCodec {
    /** Unmodelled property lines, one per line. */
    const val EXTRA_PROPS = "ics"

    /** Unmodelled sub-components (an EMAIL alarm, a vendor block), as BEGIN…END lines. */
    const val EXTRA_COMPS = "ics:comps"

    /** A task written without DTSTART: its start here is only a stand-in. */
    const val EXTRA_NO_START = "ics:nostart"

    /** An attendee's parameters as the file gave them, so RSVP, CUTYPE and the rest survive. */
    const val EXTRA_ATTENDEE = "ics:att:"

    /** The organiser's parameters as the file gave them (CN, SENT-BY…), by address, so they survive a round trip. */
    const val EXTRA_ORGANIZER = "ics:org:"

    /** A changed occurrence written with RECURRENCE-ID;RANGE=THISANDFUTURE: it changes every later one too. */
    const val EXTRA_RANGE = "ics:range"

    /**
     * The UID of the series a series was split off ("this and following"), written as
     * RELATED-TO;RELTYPE=SIBLING: the two are one series cut in two, neither the other's parent.
     */
    const val EXTRA_SPLIT_FROM = "RELATED-TO"

    /** The PARTSTAT and ROLE values the model holds; any other (CHAIR, COMPLETED, an X- value) is kept as written. */
    private val PARTSTATS = Partstat.entries.map { it.name.replace('_', '-') }.toSet()
    private val ROLES = setOf("REQ-PARTICIPANT", "OPT-PARTICIPANT")

    private val MODELLED = setOf(
        "UID", "DTSTART", "DTEND", "DURATION", "DUE", "SUMMARY", "DESCRIPTION", "LOCATION", "URL", "RRULE", "RDATE", "EXDATE",
        "RECURRENCE-ID", "STATUS", "TRANSP", "CLASS", "ATTENDEE", "ORGANIZER", "CATEGORIES", "PRIORITY", "PERCENT-COMPLETE",
        "COMPLETED", "RELATED-TO", "SEQUENCE", "CREATED", "LAST-MODIFIED", "DTSTAMP", "X-WM-ICON", "X-WM-COLOR",
    )

    // ---- reading ----

    fun decode(text: String, defaultZone: TimeZone = TimeZone.UTC, keepOrphans: Boolean = false): IcsCalendar {
        val roots = ContentLines.parse(text)
        val cals = roots.filter { it.name == "VCALENDAR" }.ifEmpty {
            // A bare VEVENT with no VCALENDAR around it: some apps share events that way.
            listOf(Comp("VCALENDAR").also { it.children += roots })
        }
        var skipped = 0
        val byUid = LinkedHashMap<String, Pair<MutableList<Item>, MutableList<Item>>>()
        var name: String? = null
        var desc: String? = null
        var color: Int? = null
        var calZone: TimeZone? = null
        var method: String? = null
        for (cal in cals) {
            method = method ?: cal.value("METHOD")?.trim()?.uppercase()
            name = name ?: (cal.value("X-WR-CALNAME") ?: cal.value("NAME"))?.let(ContentLines::unescape)
            desc = desc ?: (cal.value("X-WR-CALDESC") ?: cal.value("DESCRIPTION"))?.let(ContentLines::unescape)
            color = color ?: (cal.value("X-APPLE-CALENDAR-COLOR") ?: cal.value("X-WR-CALCOLOR") ?: cal.value("COLOR"))?.let(::parseColor)
            val tzs = cal.children.filter { it.name == "VTIMEZONE" }.mapNotNull { c -> c.value("TZID")?.trim()?.let { it to c } }.toMap()
            calZone = calZone ?: cal.value("X-WR-TIMEZONE")?.let { IcsZones.resolve(it, tzs) }
            val ctx = Ctx(tzs, calZone ?: defaultZone, calZone)
            for (c in cal.children) {
                if (c.name != "VEVENT" && c.name != "VTODO") {
                    if (c.name != "VTIMEZONE") skipped++
                    continue
                }
                val item = runCatching { item(c, ctx) }.getOrNull()
                if (item == null) {
                    skipped++
                    continue
                }
                val slot = byUid.getOrPut(item.uid) { ArrayList<Item>() to ArrayList() }
                if (item.recurrenceId != null) slot.second += item else slot.first += item
            }
        }
        val series = ArrayList<IcsSeries>()
        for ((_, pair) in byUid) {
            val (masters, all) = pair
            // One occurrence changed twice in the file: the first copy is kept, as before.
            val overrides = all.distinctBy { it.recurrenceId!!.local }
            // Two masters with one UID: the later one in the file is the newer copy.
            val master = masters.lastOrNull()
            when {
                // An invitation to one occurrence: it belongs to a series the reader already has.
                master == null && keepOrphans -> overrides.forEach { o -> series += IcsSeries(o) }
                master == null -> overrides.forEach { o ->
                    // A changed occurrence whose series is not in the file stands on its own.
                    series += IcsSeries(o.copy(recurrenceId = null, uid = o.uid + "-" + o.recurrenceId!!.local.toString().filter(Char::isDigit)))
                }
                master.isRecurring -> series += IcsSeries(master, overrides.distinctBy { Expansion.wallInSeries(master, it.recurrenceId!!) })
                else -> {
                    series += IcsSeries(master)
                    // Overrides of a series that does not repeat: kept as events of their own.
                    overrides.forEach { o -> series += IcsSeries(o.copy(recurrenceId = null, uid = o.uid + "-" + o.recurrenceId!!.local.toString().filter(Char::isDigit))) }
                }
            }
        }
        return IcsCalendar(name, desc, color, calZone, series, skipped, method)
    }

    private class Ctx(val tzs: Map<String, Comp>, val zone: TimeZone, val calZone: TimeZone?) {
        /** Each TZID once per file: one the name does not give is matched against every zone there is. */
        val zones = HashMap<String, TimeZone>()
    }

    private fun item(c: Comp, ctx: Ctx): Item? {
        val isTask = c.name == "VTODO"
        val uid = c.value("UID")?.trim()?.ifEmpty { null } ?: synthUid(c)
        val due = c.first("DUE")?.let { time(it, ctx) }
        val startProp = c.first("DTSTART")
        var start = startProp?.let { time(it, ctx) }
        val noStart = start == null
        if (start == null) {
            if (!isTask) return null
            start = due ?: TimeSpec.AllDay((c.value("DTSTAMP") ?: c.value("CREATED"))?.let { parseInstant(it) }?.atZone(ctx.zone)?.toLocalDate() ?: LocalDate.now(ctx.zone))
        }
        val rules = c.all("RRULE").mapNotNull { rule(it.value) }
        // A lone event written in UTC reads better in the calendar's own zone; the instant is the same.
        if (rules.isEmpty() && start is TimeSpec.Zoned && start.zone == TimeZone.UTC && ctx.calZone != null) start = inZone(start, ctx.calZone)
        var end: TimeSpec = c.first("DTEND")?.let { time(it, ctx) }
            ?: c.value("DURATION")?.let { d -> parseDuration(d)?.let { runCatching { start.plus(it) }.getOrNull() } }
            ?: if (start.isAllDay) start.plus(Duration.ofDays(1)) else start
        // An end in another zone (UTC, or a flight's arrival) is read in the start's: the model keeps one zone per event.
        if (end is TimeSpec.Zoned && start is TimeSpec.Zoned && end.zone != start.zone) end = inZone(end, start.zone)
        // Exchange writes a whole-day event as midnight to midnight in a zone, marked as all day.
        val outlookAllDay = listOf("X-MICROSOFT-CDO-ALLDAYEVENT", "X-MICROSOFT-MSNCALENDAR-ALLDAYEVENT").any { c.value(it)?.trim().equals("TRUE", ignoreCase = true) }
        if (outlookAllDay && !start.isAllDay && start.local.toLocalTime() == LocalTime.MIDNIGHT && end.local.toLocalTime() == LocalTime.MIDNIGHT && end > start) {
            start = TimeSpec.AllDay(start.local.toLocalDate())
            end = TimeSpec.AllDay(end.local.toLocalDate())
        }
        // An all-day start with a timed end (or the reverse) is broken; follow the start.
        if (start.isAllDay != end.isAllDay) end = if (start.isAllDay) TimeSpec.AllDay(maxOf(start.date.plusDays(1), end.date)) else start.withLocal(end.local)
        if (end < start) end = start
        if (start.isAllDay && end.date == start.date) end = start.plus(Duration.ofDays(1))

        val extraProps = ArrayList<String>()
        val extra = LinkedHashMap<String, String>()
        val attendees = ArrayList<Attendee>()
        val parent = c.all("RELATED-TO").firstOrNull { (it.param("RELTYPE") ?: "PARENT").equals("PARENT", true) }
        val sibling = c.all("RELATED-TO").firstOrNull { it.param("RELTYPE")?.equals("SIBLING", true) == true && it.value.isNotBlank() }
        sibling?.let { extra[EXTRA_SPLIT_FROM] = it.value.trim() }
        for (p in c.props) {
            if (p.name == "ATTENDEE") {
                attendee(p)?.let { a ->
                    attendees += a
                    val rest = p.params.filter { (k, v) ->
                        when (k) {
                            "CN" -> false
                            "PARTSTAT" -> v.uppercase() !in PARTSTATS
                            "ROLE" -> v.uppercase() !in ROLES
                            else -> true
                        }
                    }
                    if (rest.isNotEmpty()) extra[EXTRA_ATTENDEE + a.email.lowercase()] = Prop.paramsText(rest)
                }
            } else if (p.name !in MODELLED || (p.name == "RRULE" && rule(p.value) == null) || (p.name == "RELATED-TO" && p !== parent && p !== sibling)) {
                extraProps += p.line()
            }
        }
        val alarms = ArrayList<Alarm>()
        val comps = ArrayList<String>()
        for (sub in c.children) {
            val a = if (sub.name == "VALARM") alarm(sub, ctx) else null
            if (a != null) alarms += a else if (!isPlaceholderAlarm(sub)) comps += sub.lines()
        }
        if (extraProps.isNotEmpty()) extra[EXTRA_PROPS] = extraProps.joinToString("\n")
        if (comps.isNotEmpty()) extra[EXTRA_COMPS] = comps.joinToString("\n")
        if (noStart) extra[EXTRA_NO_START] = "1"
        val ridProp = c.first("RECURRENCE-ID")
        val rid = ridProp?.let { time(it, ctx) }
        if (rid != null) ridProp.param("RANGE")?.trim()?.uppercase()?.takeIf { it == "THISANDFUTURE" }?.let { extra[EXTRA_RANGE] = it }

        val organizerProp = c.first("ORGANIZER")
        val organizer = organizerProp?.let { email(it.value) }
        if (organizer != null && organizerProp.params.isNotEmpty()) extra[EXTRA_ORGANIZER + organizer.lowercase()] = Prop.paramsText(organizerProp.params)
        return Item(
            collectionId = 0,
            uid = uid,
            type = if (isTask) ItemType.TASK else ItemType.EVENT,
            title = c.value("SUMMARY")?.let(ContentLines::unescape)?.trim() ?: "",
            description = c.value("DESCRIPTION")?.let(ContentLines::unescape) ?: "",
            location = c.value("LOCATION")?.let(ContentLines::unescape) ?: "",
            url = c.value("URL")?.trim() ?: "",
            color = c.value("X-WM-COLOR")?.let(::parseColor) ?: c.value("COLOR")?.let(::parseColor),
            start = start,
            end = end,
            rules = rules,
            rdates = c.all("RDATE").flatMap { times(it, ctx) },
            exdates = c.all("EXDATE").flatMap { times(it, ctx) },
            recurrenceId = rid,
            status = when (c.value("STATUS")?.trim()?.uppercase()) {
                "CONFIRMED" -> Status.CONFIRMED; "TENTATIVE" -> Status.TENTATIVE; "CANCELLED" -> Status.CANCELLED
                "NEEDS-ACTION" -> Status.NEEDS_ACTION; "IN-PROCESS" -> Status.IN_PROCESS; "COMPLETED" -> Status.COMPLETED
                else -> Status.NONE
            },
            busy = c.value("TRANSP")?.trim()?.uppercase() != "TRANSPARENT",
            privacy = when (c.value("CLASS")?.trim()?.uppercase()) {
                "PRIVATE" -> Privacy.PRIVATE; "CONFIDENTIAL" -> Privacy.CONFIDENTIAL; else -> Privacy.PUBLIC
            },
            alarms = alarms,
            attendees = attendees.map { if (organizer != null && it.email.equals(organizer, ignoreCase = true)) it.copy(isOrganizer = true) else it },
            organizer = organizer,
            categories = c.all("CATEGORIES").flatMap { ContentLines.splitText(it.value) }.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
            icon = c.value("X-WM-ICON")?.let(ContentLines::unescape),
            due = due,
            completedAt = c.value("COMPLETED")?.let(::parseInstant),
            priority = c.value("PRIORITY")?.trim()?.toIntOrNull()?.coerceIn(0, 9) ?: 0,
            percent = c.value("PERCENT-COMPLETE")?.trim()?.toIntOrNull()?.coerceIn(0, 100) ?: 0,
            parentUid = parent?.value?.trim(),
            sequence = c.value("SEQUENCE")?.trim()?.toIntOrNull() ?: 0,
            extra = extra,
            created = c.value("CREATED")?.let(::parseInstant),
            modified = c.value("LAST-MODIFIED")?.let(::parseInstant),
        )
    }

    private val LEAP_UNTIL = Regex("""(UNTIL=\d{8}T\d{4})60""", RegexOption.IGNORE_CASE)

    /** An RRULE, with a leap second in its UNTIL read as the second before. */
    private fun rule(text: String) = RRuleCodec.parseOrNull(if ('6' in text) text.replace(LEAP_UNTIL) { it.groupValues[1] + "59" } else text)

    /**
     * "yyyyMMddTHHmmss" (or without seconds) as a wall time. RFC 5545 allows second 60, a leap
     * second, which the date types do not: it is read as :59, keeping the minute and the day.
     */
    private fun parseLocal(core: String): LocalDateTime? =
        if (core.length >= 15) IcsTime.parseLocal(core.take(15).let { if (it.endsWith("60")) it.dropLast(2) + "59" else it })
        else IcsTime.parseLocal(core.take(13), seconds = false)

    private fun inZone(t: TimeSpec.Zoned, zone: TimeZone) = TimeSpec.Zoned(t.local.atZone(t.zone).withZoneSameInstant(zone).toLocalDateTime(), zone)

    /** A stable UID for a component that has none, from what it says, so two reads of one file agree. */
    private fun synthUid(c: Comp): String {
        val basis = listOf("DTSTART", "SUMMARY", "DTEND", "LOCATION").joinToString("|") { c.value(it) ?: "" }
        val md = Sha1.digest(basis.encodeToByteArray())
        return md.take(12).joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') } + "@generated.wmcalendar"
    }

    /** Apple writes an alarm in 1976 as a placeholder for "none"; it is not a reminder. */
    private fun isPlaceholderAlarm(c: Comp) = c.name == "VALARM" && (c.value("X-APPLE-DEFAULT-ALARM") != null && c.value("TRIGGER")?.startsWith("1976") == true)

    private fun alarm(c: Comp, ctx: Ctx): Alarm? {
        val action = c.value("ACTION")?.trim()?.uppercase() ?: "DISPLAY"
        if (action != "DISPLAY" && action != "AUDIO") return null
        // Only what the model holds fully; anything more (repeats, attachments, a link to another
        // alarm) stays as written. A client's own bookkeeping (when it was dismissed or snoozed,
        // its ids) changes nothing about when it rings: the reminder is read, the bookkeeping let go.
        if (c.props.any { it.name !in ALARM_PROPS && it.name !in ALARM_BOOKKEEPING && !it.name.startsWith("X-MOZ-SNOOZE-TIME") }) return null
        if (c.children.isNotEmpty()) return null
        val trig = c.first("TRIGGER") ?: return null
        val level = c.value("X-WM-LEVEL")?.let { runCatching { AlertLevel.valueOf(it.trim()) }.getOrNull() }
        if (trig.param("VALUE")?.uppercase() == "DATE-TIME") {
            val at = parseInstant(trig.value) ?: return null
            if (at.toLocalDateTime(TimeZone.UTC).year < 1980) return null
            return Alarm(minutesBefore = 0, at = at, level = level)
        }
        val d = parseDuration(trig.value) ?: return null
        // Further off than the model holds: kept as written rather than wrapped around.
        if (kotlin.math.abs(d.toMinutes()) > Int.MAX_VALUE) return null
        return Alarm(minutesBefore = (-d.toMinutes()).toInt(), fromEnd = trig.param("RELATED")?.uppercase() == "END", level = level)
    }

    /** What an alarm the model holds is made of. */
    private val ALARM_PROPS = setOf("ACTION", "TRIGGER", "DESCRIPTION", "SUMMARY", "X-WM-LEVEL")

    /**
     * Alarm properties that only record a client's state or ids: Apple's ACKNOWLEDGED and default
     * mark, Thunderbird's last dismissal and snoozes (X-MOZ-SNOOZE-TIME and its per-occurrence
     * X-MOZ-SNOOZE-TIME-…), Evolution's and others' alarm ids.
     */
    private val ALARM_BOOKKEEPING = setOf(
        "UID", "X-WR-ALARMUID", "ACKNOWLEDGED", "X-APPLE-DEFAULT-ALARM", "X-APPLE-LOCAL-DEFAULT-ALARM",
        "X-MOZ-LASTACK", "X-EVOLUTION-ALARM-UID", "X-LIC-ERROR",
    )

    private fun attendee(p: Prop): Attendee? {
        val email = email(p.value) ?: return null
        return Attendee(
            email = email,
            // A parameter is not TEXT: a backslash in a name is a backslash.
            name = p.param("CN") ?: "",
            partstat = when (p.param("PARTSTAT")?.uppercase()) {
                "ACCEPTED" -> Partstat.ACCEPTED; "DECLINED" -> Partstat.DECLINED; "TENTATIVE" -> Partstat.TENTATIVE
                "DELEGATED" -> Partstat.DELEGATED; else -> Partstat.NEEDS_ACTION
            },
            optional = p.param("ROLE")?.uppercase() == "OPT-PARTICIPANT" || p.param("ROLE")?.uppercase() == "NON-PARTICIPANT",
        )
    }

    private fun email(v: String): String? = v.trim().let { if (it.startsWith("mailto:", ignoreCase = true)) it.substring(7) else it }.trim().ifEmpty { null }

    /** The address as a URI: mailto: for an email, as it was for any other scheme (urn:uuid:, tel:). */
    private fun uri(email: String) = if (':' in email) email else "mailto:$email"

    private fun time(p: Prop, ctx: Ctx): TimeSpec? = parseTime(p.value.trim(), p.param("VALUE"), p.param("TZID"), ctx)

    private fun times(p: Prop, ctx: Ctx): List<TimeSpec> = p.value.split(',').mapNotNull { v ->
        // A PERIOD keeps its start; the end comes from the event's own length.
        parseTime(v.substringBefore('/').trim(), p.param("VALUE")?.takeIf { it.uppercase() != "PERIOD" }, p.param("TZID"), ctx)
    }

    private fun parseTime(v0: String, valueType: String?, tzid: String?, ctx: Ctx): TimeSpec? {
        // "20260101t100000z" is not RFC 5545, but nothing else could be meant.
        val v = v0.uppercase()
        if (v.isEmpty()) return null
        if (valueType?.uppercase() == "DATE" || (v.length == 8 && v.all(Char::isDigit))) {
            return IcsTime.parseDate(v.take(8))?.let { TimeSpec.AllDay(it) }
        }
        val utc = v.endsWith("Z") || v.endsWith("z")
        val core = v.trimEnd('Z', 'z')
        val local = parseLocal(core) ?: return null
        if (utc) return TimeSpec.Zoned(local, TimeZone.UTC)
        if (tzid != null) {
            val z = ctx.zones.getOrPut(tzid) { IcsZones.resolve(tzid, ctx.tzs) ?: ctx.zone }
            return TimeSpec.Zoned(local, z)
        }
        return TimeSpec.Floating(local)
    }

    fun parseInstant(v: String): Instant? {
        val s = v.trim()
        val core = s.trimEnd('Z', 'z')
        val local = core.takeIf { it.length >= 15 }?.let(::parseLocal)
            ?: IcsTime.parseDate(core.take(8))?.atStartOfDay()
            ?: return null
        return runCatching { local.toInstant(TimeZone.UTC) }.getOrNull()
    }

    /** "P1D", "-PT15M", "P1W", "PT1H30M", "P1DT2H". */
    fun parseDuration(v: String): Duration? {
        val m = Regex("""([+-])?P(?:(\d+)W)?(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?)?""").matchEntire(v.trim().uppercase()) ?: return null
        val g = m.groupValues
        // "P" or "PT" alone says nothing; a number too large for a Duration is not one either.
        if (g.drop(2).all { it.isEmpty() }) return null
        // In whole seconds, each step checked as java.time's Duration checked it.
        val total = run {
            fun n(i: Int) = if (g[i].isEmpty()) 0L else g[i].toLongOrNull()
            val weeks = n(2) ?: return null
            val days = IcsTime.addExact(IcsTime.multiplyExact(weeks, 7L) ?: return null, n(3) ?: return null) ?: return null
            var s = IcsTime.multiplyExact(days, 86_400L) ?: return null
            s = IcsTime.addExact(s, IcsTime.multiplyExact(n(4) ?: return null, 3600L) ?: return null) ?: return null
            s = IcsTime.addExact(s, IcsTime.multiplyExact(n(5) ?: return null, 60L) ?: return null) ?: return null
            IcsTime.addExact(s, n(6) ?: return null) ?: return null
        }
        val d = total.seconds
        return if (g[1] == "-") -d else d
    }

    fun formatDuration(d: Duration): String {
        if (d.isZero) return "PT0S"
        val neg = d.isNegative()
        var s = d.absoluteValue.inWholeSeconds
        val days = s / 86400; s %= 86400
        val h = s / 3600; s %= 3600
        val m = s / 60; s %= 60
        return buildString {
            if (neg) append('-')
            append('P')
            if (days > 0 && days % 7 == 0L && h == 0L && m == 0L && s == 0L) {
                append(days / 7).append('W'); return@buildString
            }
            if (days > 0) append(days).append('D')
            if (h > 0 || m > 0 || s > 0) {
                append('T')
                if (h > 0) append(h).append('H')
                if (m > 0) append(m).append('M')
                if (s > 0) append(s).append('S')
            }
        }
    }

    private val CSS = mapOf(
        "red" to 0xFFFF0000, "darkred" to 0xFF8B0000, "crimson" to 0xFFDC143C, "tomato" to 0xFFFF6347, "orange" to 0xFFFFA500,
        "darkorange" to 0xFFFF8C00, "gold" to 0xFFFFD700, "yellow" to 0xFFFFFF00, "olive" to 0xFF808000, "green" to 0xFF008000,
        "darkgreen" to 0xFF006400, "limegreen" to 0xFF32CD32, "teal" to 0xFF008080, "turquoise" to 0xFF40E0D0, "cyan" to 0xFF00FFFF,
        "skyblue" to 0xFF87CEEB, "steelblue" to 0xFF4682B4, "blue" to 0xFF0000FF, "navy" to 0xFF000080, "royalblue" to 0xFF4169E1,
        "purple" to 0xFF800080, "indigo" to 0xFF4B0082, "violet" to 0xFFEE82EE, "magenta" to 0xFFFF00FF, "pink" to 0xFFFFC0CB,
        "hotpink" to 0xFFFF69B4, "brown" to 0xFFA52A2A, "chocolate" to 0xFFD2691E, "gray" to 0xFF808080, "grey" to 0xFF808080,
        "black" to 0xFF000000, "silver" to 0xFFC0C0C0, "salmon" to 0xFFFA8072, "coral" to 0xFFFF7F50, "plum" to 0xFFDDA0DD,
    )

    /** "#RRGGBB", "#RRGGBBAA" (Apple), "#AARRGGBB" when marked by X-WM, or a CSS colour name. */
    fun parseColor(v: String): Int? {
        val s = v.trim().removeSurrounding("\"")
        if (s.startsWith("#")) {
            val hex = s.substring(1)
            if (!hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
            return when (hex.length) {
                6 -> (0xFF000000 or hex.toLong(16)).toInt()
                8 -> (0xFF000000 or (hex.toLong(16) ushr 8)).toInt()
                else -> null
            }
        }
        return CSS[s.lowercase()]?.toInt()
    }

    private fun hex(c: Int) = "#" + (c and 0xFFFFFF).toString(16).uppercase().padStart(6, '0')

    // ---- writing ----

    /** A whole calendar file: [series] with the time zones they use. */
    fun encode(series: List<IcsSeries>, name: String? = null, color: Int? = null, now: Instant = Clock.System.now(), method: String? = null): String {
        val cal = Comp("VCALENDAR").add("VERSION", "2.0").add("PRODID", "-//WM Suite//WM Calendar//EN").add("CALSCALE", "GREGORIAN")
        method?.let { cal.add("METHOD", it) }
        name?.let { cal.add("X-WR-CALNAME", ContentLines.escape(it)).add("NAME", ContentLines.escape(it)) }
        color?.let { cal.add("X-APPLE-CALENDAR-COLOR", hex(it)) }
        val zones = LinkedHashSet<TimeZone>()
        val comps = ArrayList<Comp>()
        for (s in series) {
            comps += component(s.master, null, now, zones)
            for (o in s.overrides) comps += component(o, s.master, now, zones)
        }
        zones.filter { it != TimeZone.UTC && it.id != "UTC" && it.id != "Z" }.forEach { cal.children += IcsZones.definition(it) }
        cal.children += comps
        return ContentLines.write(cal.lines())
    }

    private fun isUtc(z: TimeZone) = z == TimeZone.UTC || z.id == "UTC"

    private fun component(i: Item, master: Item?, now: Instant, zones: MutableSet<TimeZone>): Comp {
        val c = Comp(if (i.isTask) "VTODO" else "VEVENT")
        c.add("UID", master?.uid ?: i.uid)
        c.add("DTSTAMP", utc(now))
        fun put(name: String, t: TimeSpec) {
            when (t) {
                is TimeSpec.AllDay -> c.add(name, IcsTime.formatDate(t.date), "VALUE" to "DATE")
                is TimeSpec.Floating -> c.add(name, IcsTime.formatLocal(t.local))
                is TimeSpec.Zoned -> if (isUtc(t.zone)) c.add(name, IcsTime.formatLocal(t.local) + "Z") else {
                    zones += t.zone
                    c.add(name, IcsTime.formatLocal(t.local), "TZID" to t.zone.id)
                }
            }
        }
        fun putList(name: String, list: List<TimeSpec>) {
            // One line per kind of time, as a list.
            for ((_, group) in list.groupBy { Triple(it.isAllDay, it.zoneId, it is TimeSpec.Floating) }) {
                val first = group.first()
                val values = group.joinToString(",") { t ->
                    when (t) {
                        is TimeSpec.AllDay -> IcsTime.formatDate(t.date)
                        is TimeSpec.Zoned -> IcsTime.formatLocal(t.local) + if (isUtc(t.zone)) "Z" else ""
                        is TimeSpec.Floating -> IcsTime.formatLocal(t.local)
                    }
                }
                when (first) {
                    is TimeSpec.AllDay -> c.add(name, values, "VALUE" to "DATE")
                    is TimeSpec.Zoned -> if (isUtc(first.zone)) c.add(name, values) else {
                        zones += first.zone
                        c.add(name, values, "TZID" to first.zone.id)
                    }
                    is TimeSpec.Floating -> c.add(name, values)
                }
            }
        }
        i.recurrenceId?.let { put("RECURRENCE-ID", it) }
        i.extra[EXTRA_RANGE]?.takeIf { i.recurrenceId != null }?.let { r -> c.props[c.props.lastIndex] = c.props.last().let { it.copy(params = it.params + ("RANGE" to r)) } }
        if (i.extra[EXTRA_NO_START] == null) put("DTSTART", i.start)
        if (i.isTask) i.due?.let { put("DUE", it) } else put("DTEND", i.end)
        if (i.recurrenceId == null) {
            i.rules.forEach { c.add("RRULE", RRuleCodec.format(it)) }
            if (i.rdates.isNotEmpty()) putList("RDATE", i.rdates)
            if (i.exdates.isNotEmpty()) putList("EXDATE", i.exdates)
        }
        if (i.title.isNotEmpty()) c.add("SUMMARY", ContentLines.escape(i.title))
        if (i.description.isNotEmpty()) c.add("DESCRIPTION", ContentLines.escape(i.description))
        if (i.location.isNotEmpty()) c.add("LOCATION", ContentLines.escape(i.location))
        if (i.url.isNotEmpty()) c.add("URL", i.url)
        when (i.status) {
            Status.NONE -> Unit
            Status.NEEDS_ACTION -> c.add("STATUS", "NEEDS-ACTION")
            Status.IN_PROCESS -> c.add("STATUS", "IN-PROCESS")
            else -> c.add("STATUS", i.status.name)
        }
        if (!i.isTask) c.add("TRANSP", if (i.busy) "OPAQUE" else "TRANSPARENT")
        if (i.privacy != Privacy.PUBLIC) c.add("CLASS", i.privacy.name)
        i.organizer?.let { o ->
            // Its CN and the rest as read; else the name it has on the guest list.
            val params = i.extra[EXTRA_ORGANIZER + o.lowercase()]?.let { Prop.parseParams(it).filter { (k, _) -> k.isNotEmpty() } }
                ?: i.attendees.firstOrNull { it.email.equals(o, ignoreCase = true) && it.name.isNotEmpty() }?.let { listOf("CN" to it.name) }
                ?: emptyList()
            c.props += Prop("ORGANIZER", params, uri(o))
        }
        for (a in i.attendees) {
            val params = ArrayList<Pair<String, String>>()
            val kept = i.extra[EXTRA_ATTENDEE + a.email.lowercase()]?.let { Prop.parseParams(it).filter { (k, _) -> k.isNotEmpty() } } ?: emptyList()
            if (a.name.isNotEmpty()) params += "CN" to a.name
            // A PARTSTAT or ROLE the model has no word for (a task's COMPLETED, a CHAIR) goes back as
            // written while what the model holds still agrees with it.
            params += "PARTSTAT" to (kept.firstOrNull { it.first == "PARTSTAT" }?.second?.takeIf { a.partstat == Partstat.NEEDS_ACTION } ?: a.partstat.name.replace('_', '-'))
            val role = kept.firstOrNull { it.first == "ROLE" }?.second?.takeIf { it.equals("NON-PARTICIPANT", ignoreCase = true) == a.optional }
            (role ?: if (a.optional) "OPT-PARTICIPANT" else null)?.let { params += "ROLE" to it }
            params += kept.filter { it.first != "PARTSTAT" && it.first != "ROLE" }
            c.props += Prop("ATTENDEE", params, uri(a.email))
        }
        if (i.categories.isNotEmpty()) c.add("CATEGORIES", i.categories.joinToString(",") { ContentLines.escape(it) })
        if (i.priority != 0) c.add("PRIORITY", i.priority.toString())
        if (i.isTask && i.percent != 0) c.add("PERCENT-COMPLETE", i.percent.toString())
        i.completedAt?.let { c.add("COMPLETED", utc(it)) }
        i.parentUid?.let { c.add("RELATED-TO", it) }
        i.extra[EXTRA_SPLIT_FROM]?.takeIf { it.isNotBlank() }?.let { c.add("RELATED-TO", it.trim(), "RELTYPE" to "SIBLING") }
        if (i.sequence != 0) c.add("SEQUENCE", i.sequence.toString())
        i.created?.let { c.add("CREATED", utc(it)) }
        i.modified?.let { c.add("LAST-MODIFIED", utc(it)) }
        i.icon?.let { c.add("X-WM-ICON", ContentLines.escape(it)) }
        i.color?.let { c.add("X-WM-COLOR", hex(it)) }
        // What was read and not understood goes back out as it came in.
        i.extra[EXTRA_PROPS]?.split('\n')?.forEach { line -> Prop.parse(line)?.let { c.props += it } }
        for (a in i.alarms) {
            val v = Comp("VALARM").add("ACTION", "DISPLAY").add("DESCRIPTION", ContentLines.escape(i.title.ifEmpty { "Reminder" }))
            if (a.at != null) v.add("TRIGGER", utc(a.at), "VALUE" to "DATE-TIME")
            else if (a.fromEnd) v.add("TRIGGER", formatDuration(Duration.ofMinutes(-a.minutesBefore.toLong())), "RELATED" to "END")
            else v.add("TRIGGER", formatDuration(Duration.ofMinutes(-a.minutesBefore.toLong())))
            a.level?.let { v.add("X-WM-LEVEL", it.name) }
            c.children += v
        }
        i.extra[EXTRA_COMPS]?.let { text -> c.children += ContentLines.parse(text.replace("\n", "\r\n")) }
        return c
    }

    /** [t] as a UTC time: "20260101T100000Z". */
    private fun utc(t: Instant): String = IcsTime.formatLocal(t.toLocalDateTime(TimeZone.UTC)) + "Z"
}

/** What to do with an event a file brings that is already in some calendar (same UID). */
enum class ImportMode {
    /** Leave the one already here as it is. */
    SKIP_EXISTING,

    /** The file's copy wins. */
    REPLACE,

    /** Add the file's copy beside it, as a separate event. */
    KEEP_BOTH,
}

/** What an import did, or would do. */
data class ImportResult(val added: Int = 0, val updated: Int = 0, val same: Int = 0, val elsewhere: Int = 0, val removed: Int = 0)
