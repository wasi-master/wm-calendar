package com.wasimaster.wmcalendar.engine.ics

import com.wasimaster.wmcalendar.engine.platform.ReentrantLock
import com.wasimaster.wmcalendar.engine.platform.withLock
import com.wasimaster.wmsuite.platform.availableZoneIds
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.FixedOffsetTimeZone
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlin.time.Clock

/**
 * Time zones as calendar files name them. Most files use IANA names; Outlook and Exchange
 * write Windows names; some old clients prefix a vendor path. A name none of those match is
 * read from the file's own VTIMEZONE, by its offsets.
 *
 * A zone's rules are not read from a rules table (kotlinx-datetime has none to give) but from
 * the zone itself, by [ZoneProbe]: when its offset changes, and the yearly rule those changes
 * follow.
 */
object IcsZones {
    /** Windows names Outlook, Exchange and Teams write, to the IANA zone of the same rules. */
    private val windows = mapOf(
        "Dateline Standard Time" to "Etc/GMT+12", "UTC-11" to "Etc/GMT+11", "Hawaiian Standard Time" to "Pacific/Honolulu",
        "Alaskan Standard Time" to "America/Anchorage", "Pacific Standard Time" to "America/Los_Angeles",
        "Pacific Standard Time (Mexico)" to "America/Tijuana", "US Mountain Standard Time" to "America/Phoenix",
        "Mountain Standard Time" to "America/Denver", "Central America Standard Time" to "America/Guatemala",
        "Central Standard Time" to "America/Chicago", "Central Standard Time (Mexico)" to "America/Mexico_City",
        "Canada Central Standard Time" to "America/Regina", "SA Pacific Standard Time" to "America/Bogota",
        "Eastern Standard Time" to "America/New_York", "US Eastern Standard Time" to "America/Indianapolis",
        "Venezuela Standard Time" to "America/Caracas", "Atlantic Standard Time" to "America/Halifax",
        "SA Western Standard Time" to "America/La_Paz", "Pacific SA Standard Time" to "America/Santiago",
        "Newfoundland Standard Time" to "America/St_Johns", "E. South America Standard Time" to "America/Sao_Paulo",
        "Argentina Standard Time" to "America/Buenos_Aires", "SA Eastern Standard Time" to "America/Cayenne",
        "Greenland Standard Time" to "America/Godthab", "UTC-02" to "Etc/GMT+2", "Azores Standard Time" to "Atlantic/Azores",
        "Cape Verde Standard Time" to "Atlantic/Cape_Verde", "UTC" to "Etc/UTC", "Coordinated Universal Time" to "Etc/UTC",
        "GMT Standard Time" to "Europe/London", "Greenwich Standard Time" to "Atlantic/Reykjavik",
        "W. Europe Standard Time" to "Europe/Berlin", "Central Europe Standard Time" to "Europe/Budapest",
        "Romance Standard Time" to "Europe/Paris", "Central European Standard Time" to "Europe/Warsaw",
        "W. Central Africa Standard Time" to "Africa/Lagos", "Jordan Standard Time" to "Asia/Amman",
        "GTB Standard Time" to "Europe/Bucharest", "Middle East Standard Time" to "Asia/Beirut",
        "Egypt Standard Time" to "Africa/Cairo", "South Africa Standard Time" to "Africa/Johannesburg",
        "FLE Standard Time" to "Europe/Kiev", "Israel Standard Time" to "Asia/Jerusalem", "E. Europe Standard Time" to "Europe/Chisinau",
        "Arabic Standard Time" to "Asia/Baghdad", "Turkey Standard Time" to "Europe/Istanbul", "Arab Standard Time" to "Asia/Riyadh",
        "Russian Standard Time" to "Europe/Moscow", "E. Africa Standard Time" to "Africa/Nairobi", "Iran Standard Time" to "Asia/Tehran",
        "Arabian Standard Time" to "Asia/Dubai", "Azerbaijan Standard Time" to "Asia/Baku", "Caucasus Standard Time" to "Asia/Yerevan",
        "Afghanistan Standard Time" to "Asia/Kabul", "West Asia Standard Time" to "Asia/Tashkent", "Pakistan Standard Time" to "Asia/Karachi",
        "India Standard Time" to "Asia/Kolkata", "Sri Lanka Standard Time" to "Asia/Colombo", "Nepal Standard Time" to "Asia/Kathmandu",
        "Central Asia Standard Time" to "Asia/Almaty", "Bangladesh Standard Time" to "Asia/Dhaka", "Myanmar Standard Time" to "Asia/Rangoon",
        "SE Asia Standard Time" to "Asia/Bangkok", "North Asia Standard Time" to "Asia/Krasnoyarsk", "China Standard Time" to "Asia/Shanghai",
        "Singapore Standard Time" to "Asia/Singapore", "W. Australia Standard Time" to "Australia/Perth", "Taipei Standard Time" to "Asia/Taipei",
        "Tokyo Standard Time" to "Asia/Tokyo", "Korea Standard Time" to "Asia/Seoul", "Cen. Australia Standard Time" to "Australia/Adelaide",
        "AUS Central Standard Time" to "Australia/Darwin", "E. Australia Standard Time" to "Australia/Brisbane",
        "AUS Eastern Standard Time" to "Australia/Sydney", "West Pacific Standard Time" to "Pacific/Port_Moresby",
        "Tasmania Standard Time" to "Australia/Hobart", "Central Pacific Standard Time" to "Pacific/Guadalcanal",
        "New Zealand Standard Time" to "Pacific/Auckland", "Fiji Standard Time" to "Pacific/Fiji", "Tonga Standard Time" to "Pacific/Tongatapu",
        "Samoa Standard Time" to "Pacific/Apia", "Line Islands Standard Time" to "Pacific/Kiritimati",
    )

    /**
     * The zone [tzid] names, or null. [vtimezones] are the file's own definitions, by TZID,
     * used when the name itself means nothing.
     */
    fun resolve(tzid: String, vtimezones: Map<String, Comp> = emptyMap()): TimeZone? {
        val name = tzid.trim().removeSurrounding("\"")
        direct(name)?.let { return it }
        windows[name]?.let(::zoneOrNull)?.let { return it }
        // "/mozilla.org/20050126_1/Europe/Berlin", "/softwarestudio.org/Olson_20011030_5/America/New_York",
        // "/mozilla.org/20050126_1/America/Argentina/Buenos_Aires"
        val parts = name.split('/')
        for (k in 3 downTo 1) if (parts.size >= k) direct(parts.takeLast(k).joinToString("/"))?.let { return it }
        // "(UTC+01:00) Amsterdam, Berlin" and other display names.
        Regex("""(?:GMT|UTC)\s*([+-])\s*(\d{1,2})(?::?(\d{2}))?""").find(name)?.let { m ->
            val off = (m.groupValues[2].toInt() * 3600 + (m.groupValues[3].toIntOrNull() ?: 0) * 60) * if (m.groupValues[1] == "-") -1 else 1
            // A named city after the offset is a better guess than the bare offset.
            val city = name.substringAfter(')', "").split(',').map { it.trim().replace(' ', '_') }.firstOrNull { it.isNotEmpty() }
            city?.let { c -> availableZoneIds().firstOrNull { it.endsWith("/$c") } }?.let(::zoneOrNull)?.let { return it }
            // The file's own definition knows its summer time; the offset in the name does not.
            vtimezones[name]?.let(::fromDefinition)?.let { return it }
            return offsetZone(off)
        }
        return vtimezones[name]?.let(::fromDefinition)
    }

    /**
     * [name] as a zone id: an IANA name (in any case), UTC, GMT, or an offset ("+05:30"), as
     * java.time's ZoneId.of read them. Other bare words ("EST", "Turkey") are not taken: they
     * name a zone only by accident.
     */
    private fun direct(name: String): TimeZone? {
        val zone = runCatching { TimeZone.of(name) }.getOrNull() ?: byLowerCase[name.lowercase()]?.let(::zoneOrNull) ?: return null
        val offset = name == "Z" || name.startsWith('+') || name.startsWith('-')
        return zone.takeIf { '/' in name || name.equals("UTC", true) || name.equals("GMT", true) || offset }
    }

    /** IANA names in any case: some clients write "america/new_york". */
    private val byLowerCase by lazy { availableZoneIds().associateBy { it.lowercase() } }

    /** A fixed offset of [seconds] as a zone; null past ±18:00, which is no offset at all. */
    private fun offsetZone(seconds: Int): TimeZone? =
        if (kotlin.math.abs(seconds) > 18 * 3600) null else runCatching { fixedOffsetZone(seconds) }.getOrNull()

    /** A zone from a VTIMEZONE's newest observances: an IANA zone with the same offsets if one exists, else a fixed offset. */
    private fun fromDefinition(tz: Comp): TimeZone? {
        fun offset(c: Comp) = c.value("TZOFFSETTO")?.let { offsetSeconds(it) }

        // The month an observance begins in: its rule's BYMONTH, else its DTSTART's.
        fun month(c: Comp) = c.value("RRULE")?.let { Regex("""BYMONTH=(\d+)""").find(it.uppercase())?.groupValues?.get(1)?.toIntOrNull() }
            ?: c.value("DTSTART")?.trim()?.takeIf { it.length >= 6 }?.substring(4, 6)?.toIntOrNull()
        // An observance whose rule ran out (UNTIL in the past), or a one-off with a later one after it,
        // no longer applies: a zone that dropped summer time still lists its last summer.
        val today = IcsTime.formatDate(LocalDate.now(TimeZone.UTC))
        val latest = tz.children.mapNotNull { it.value("DTSTART")?.trim() }.maxOrNull() ?: ""
        fun over(c: Comp): Boolean {
            val rule = c.value("RRULE")?.uppercase() ?: return (c.value("DTSTART")?.trim() ?: "") < latest
            val until = Regex("""UNTIL=(\d{8})""").find(rule)?.groupValues?.get(1) ?: return false
            return until < today
        }
        val stds = tz.children.filter { it.name == "STANDARD" }
        val stdC = (stds.filterNot(::over).ifEmpty { stds }).maxByOrNull { it.value("DTSTART") ?: "" }
        val dstC = tz.children.filter { it.name == "DAYLIGHT" && !over(it) }.maxByOrNull { it.value("DTSTART") ?: "" }
        val std = stdC?.let(::offset)
        val dst = dstC?.let(::offset)
        std ?: dst ?: return null
        val zones = summaries()
        // A definition with no summer time matches only a zone with none ahead: Arizona's is not Boise's.
        fun sameOffsets(z: Summary) = z.standard == (std ?: dst) &&
            if (dst == null) z.next.isEmpty() else z.next.firstOrNull()?.let { t -> t.after == dst || t.before == dst } == true

        // Summer time in the same months too: Chile's and Nova Scotia's have the same offsets, half a year apart.
        fun sameMonths(z: Summary): Boolean {
            if (dst == null) return true
            val a = z.next.getOrNull(0) ?: return false
            val b = z.next.getOrNull(1) ?: return false
            val on = listOf(a, b).firstOrNull { it.after == dst } ?: return false
            val off = listOf(a, b).firstOrNull { it.before == dst } ?: return false
            return dstC?.let(::month).let { it == null || it == on.wallBefore.monthValue } && stdC?.let(::month).let { it == null || it == off.wallBefore.monthValue }
        }
        val match = zones.firstOrNull { sameOffsets(it) && sameMonths(it) } ?: zones.firstOrNull { sameOffsets(it) }
        return match?.zone ?: offsetZone(std ?: dst!!)
    }

    /** What [fromDefinition] compares of a zone: its standard offset now, and its next two changes. */
    private class Summary(val zone: TimeZone, val standard: Int, val next: List<ZoneProbe.Change>)

    private val lock = ReentrantLock()

    /** Every zone's [Summary], by id, made once a day: reading a year of every zone is not quick. */
    private var summaryCache: Pair<Long, List<Summary>>? = null

    private fun summaries(): List<Summary> {
        val now = Clock.System.now().epochSeconds
        val day = Math2.floorDiv(now, ZoneProbe.DAY)
        lock.withLock { summaryCache?.takeIf { it.first == day }?.let { return it.second } }
        val list = availableZoneIds().sorted().mapNotNull { id ->
            val zone = zoneOrNull(id) ?: return@mapNotNull null
            val next = ZoneProbe.changes(zone, now, now + 2 * 366 * ZoneProbe.DAY, limit = 2)
            // The standard offset is the lower of a yearly pair; a zone with no such pair keeps the one it has.
            val standard = if (next.size == 2 && next[0].after == next[1].before && next[1].after == next[0].before) {
                minOf(next[0].before, next[0].after)
            } else {
                ZoneProbe.offset(zone, now)
            }
            Summary(zone, standard, next)
        }
        lock.withLock { summaryCache = day to list }
        return list
    }

    /** "+0530" or "-0800" as a zone, as ZoneOffset.ofTotalSeconds made it. */
    fun parseOffset(s: String): TimeZone? = offsetSeconds(s)?.let(::offsetZone)

    /** "+0530" in seconds; null for anything else, and past ±18:00. */
    private fun offsetSeconds(s: String): Int? {
        val m = Regex("""([+-])(\d{2})(\d{2})(\d{2})?""").matchEntire(s.trim()) ?: return null
        val secs = m.groupValues[2].toInt() * 3600 + m.groupValues[3].toInt() * 60 + (m.groupValues[4].toIntOrNull() ?: 0)
        // Past ±18:00 is no offset at all.
        return (if (m.groupValues[1] == "-") -secs else secs).takeIf { kotlin.math.abs(it) <= 18 * 3600 }
    }

    private fun formatOffset(t: Int): String {
        val a = kotlin.math.abs(t)
        return (if (t < 0) "-" else "+") + IcsTime.digits(a / 3600, 2) + IcsTime.digits(a / 60 % 60, 2) + if (a % 60 != 0) IcsTime.digits(a % 60, 2) else ""
    }

    /** ZoneOffset's id: "Z", "+06:00", "-09:30", "+05:45:30". */
    private fun offsetId(t: Int): String {
        if (t == 0) return "Z"
        val a = kotlin.math.abs(t)
        return (if (t < 0) "-" else "+") + IcsTime.digits(a / 3600, 2) + ":" + IcsTime.digits(a / 60 % 60, 2) + if (a % 60 != 0) ":" + IcsTime.digits(a % 60, 2) else ""
    }

    /** One STANDARD or DAYLIGHT block, as its properties in the order they are written. */
    private class Observance(val name: String, val props: List<Pair<String, String>>)

    /** Each zone's observances by id, with the day they were worked out on: they depend on what is past. */
    private val definitions = HashMap<String, Pair<Long, List<Observance>>>()

    /**
     * A VTIMEZONE for [zone] that other calendars can read without knowing the name: its
     * current yearly rules, or its present offset where it has none.
     */
    fun definition(zone: TimeZone): Comp {
        val tz = Comp("VTIMEZONE").add("TZID", zone.id)
        for (o in observances(zone)) {
            val c = Comp(o.name)
            for ((k, v) in o.props) c.add(k, v)
            tz.children += c
        }
        return tz
    }

    private fun observances(zone: TimeZone): List<Observance> {
        val now = Clock.System.now().epochSeconds
        val day = Math2.floorDiv(now, ZoneProbe.DAY)
        lock.withLock { definitions[zone.id]?.takeIf { it.first == day }?.let { return it.second } }
        val list = workOut(zone, now)
        lock.withLock {
            if (definitions.size > 256) definitions.clear()
            definitions[zone.id] = day to list
        }
        return list
    }

    private fun workOut(zone: TimeZone, now: Long): List<Observance> {
        fun fixed(): List<Observance> {
            val o = ZoneProbe.offset(zone, 0)
            return listOf(Observance("STANDARD", listOf("DTSTART" to "19700101T000000", "TZOFFSETFROM" to formatOffset(o), "TZOFFSETTO" to formatOffset(o), "TZNAME" to offsetId(o))))
        }
        if (zone is FixedOffsetTimeZone) return fixed()
        // The rules of the years ahead are the zone's current ones.
        val year = LocalDateTime.ofEpochSecondUtc(now).year + 1
        val yearly = ZoneProbe.yearly(zone, year)
        if (yearly == null) {
            // Changing clocks, but on no yearly rule (Gaza and Hebron move theirs around Ramadan):
            // the changes themselves, from a year back to ten ahead, as dates. Only days the zone
            // keeps listing by hand in the years to come get this; an old file read later keeps
            // its own definition.
            val listed = ZoneProbe.changes(zone, now - 366 * ZoneProbe.DAY, now + 10 * 366 * ZoneProbe.DAY)
            if (listed.size >= 2) {
                val standard = listed.minOf { it.after }
                return listed.groupBy { it.before to it.after }.map { (offsets, list) ->
                    val walls = list.map { IcsTime.formatLocal(it.wallBefore) }
                    Observance(
                        if (offsets.second > standard) "DAYLIGHT" else "STANDARD",
                        listOf("DTSTART" to walls.first(), "TZOFFSETFROM" to formatOffset(offsets.first), "TZOFFSETTO" to formatOffset(offsets.second)) +
                            walls.drop(1).map { "RDATE" to it },
                    )
                }
            }
            // No yearly rule today (the zone stopped changing clocks): its offset since the last change.
            val last = ZoneProbe.previous(zone, now)
            val o = ZoneProbe.offset(zone, now)
            // A zone that has never changed is a fixed offset by another name.
            if (last == null && ZoneProbe.changes(zone, now, now + 2 * 366 * ZoneProbe.DAY, limit = 1).isEmpty()) return fixed()
            val start = last?.wallBefore ?: LocalDateTime.of(1970, 1, 1, 0, 0)
            return listOf(Observance("STANDARD", listOf("DTSTART" to IcsTime.formatLocal(start), "TZOFFSETFROM" to formatOffset(last?.before ?: o), "TZOFFSETTO" to formatOffset(o))))
        }
        val standard = yearly.minOf { it.after }
        return yearly.map { r ->
            val daylight = r.after > standard
            Observance(
                if (daylight) "DAYLIGHT" else "STANDARD",
                listOf(
                    "DTSTART" to IcsTime.formatLocal(r.date(1970).atTime(r.time)),
                    "TZOFFSETFROM" to formatOffset(r.before),
                    "TZOFFSETTO" to formatOffset(r.after),
                    "RRULE" to rrule(r),
                ),
            )
        }
    }

    /**
     * [r] as RRULE, on the wall-clock day the change falls on: a rule kept in UTC can change
     * clocks on the evening before its own day (Greenland, Easter Island), and that evening is
     * the day written.
     */
    private val DAY_CODES = listOf("MO", "TU", "WE", "TH", "FR", "SA", "SU")

    private fun rrule(r: ZoneProbe.Yearly): String {
        val month = r.month
        val dom = r.dom
        val base = "FREQ=YEARLY;BYMONTH=$month"
        val dow = r.dow ?: return "$base;BYMONTHDAY=$dom"
        val code = DAY_CODES[dow.value - 1]
        val minLength = monthLength(1970, month)
        val maxLength = monthLength(1972, month)
        return when {
            dom == -1 -> "$base;BYDAY=-1$code"
            dom < 0 -> "$base;BYDAY=$code;BYMONTHDAY=${(dom - 6..dom).joinToString(",")}"
            // "On or after the 25th" of a 31-day month is its last week: the usual way to write it.
            minLength == maxLength && dom + 6 == maxLength -> "$base;BYDAY=-1$code"
            // A week that runs into the next month (Egypt's "Friday on or after 26 October" can be
            // 1 November): counted in days of the year, which BYMONTH would cut short. From March
            // on they are counted from the year's end, so leap years do not move them.
            dom + 6 > minLength -> {
                val first = LocalDate(1970, month, 1).plusDays(dom - 1)
                val days = (0L..6L).map { first.plusDays(it) }.map { if (month <= 2) it.dayOfYear else it.dayOfYear - 366 }
                "FREQ=YEARLY;BYYEARDAY=${days.joinToString(",")};BYDAY=$code"
            }
            (dom - 1) % 7 == 0 -> "$base;BYDAY=${(dom - 1) / 7 + 1}$code"
            else -> "$base;BYDAY=$code;BYMONTHDAY=${(dom..dom + 6).joinToString(",")}"
        }
    }
}
