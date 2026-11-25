package com.wasimaster.wmcalendar.engine.ics

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.time.zone.ZoneOffsetTransitionRule

/**
 * Time zones as calendar files name them. Most files use IANA names; Outlook and Exchange
 * write Windows names; some old clients prefix a vendor path. A name none of those match is
 * read from the file's own VTIMEZONE, by its offsets.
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
    fun resolve(tzid: String, vtimezones: Map<String, Comp> = emptyMap()): ZoneId? {
        val name = tzid.trim().removeSurrounding("\"")
        direct(name)?.let { return it }
        windows[name]?.let { return ZoneId.of(it) }
        // "/mozilla.org/20050126_1/Europe/Berlin", "/softwarestudio.org/Olson_20011030_5/America/New_York",
        // "/mozilla.org/20050126_1/America/Argentina/Buenos_Aires"
        val parts = name.split('/')
        for (k in 3 downTo 1) if (parts.size >= k) direct(parts.takeLast(k).joinToString("/"))?.let { return it }
        // "(UTC+01:00) Amsterdam, Berlin" and other display names.
        Regex("""(?:GMT|UTC)\s*([+-])\s*(\d{1,2})(?::?(\d{2}))?""").find(name)?.let { m ->
            val off = (m.groupValues[2].toInt() * 3600 + (m.groupValues[3].toIntOrNull() ?: 0) * 60) * if (m.groupValues[1] == "-") -1 else 1
            // A named city after the offset is a better guess than the bare offset.
            val city = name.substringAfter(')', "").split(',').map { it.trim().replace(' ', '_') }.firstOrNull { it.isNotEmpty() }
            city?.let { c -> ZoneId.getAvailableZoneIds().firstOrNull { it.endsWith("/$c") } }?.let { return ZoneId.of(it) }
            // The file's own definition knows its summer time; the offset in the name does not.
            vtimezones[name]?.let(::fromDefinition)?.let { return it }
            return runCatching { ZoneOffset.ofTotalSeconds(off) }.getOrNull()
        }
        return vtimezones[name]?.let(::fromDefinition)
    }

    private fun direct(name: String): ZoneId? = (runCatching { ZoneId.of(name) }.getOrNull() ?: byLowerCase[name.lowercase()]?.let(ZoneId::of))
        ?.takeIf { '/' in name || name.equals("UTC", true) || name.equals("GMT", true) || it is ZoneOffset }

    /** IANA names in any case: some clients write "america/new_york". */
    private val byLowerCase by lazy { ZoneId.getAvailableZoneIds().associateBy { it.lowercase() } }

    /** A zone from a VTIMEZONE's newest observances: an IANA zone with the same offsets if one exists, else a fixed offset. */
    private fun fromDefinition(tz: Comp): ZoneId? {
        fun offset(c: Comp) = c.value("TZOFFSETTO")?.let { parseOffset(it) }

        // The month an observance begins in: its rule's BYMONTH, else its DTSTART's.
        fun month(c: Comp) = c.value("RRULE")?.let { Regex("""BYMONTH=(\d+)""").find(it.uppercase())?.groupValues?.get(1)?.toIntOrNull() }
            ?: c.value("DTSTART")?.trim()?.takeIf { it.length >= 6 }?.substring(4, 6)?.toIntOrNull()
        // An observance whose rule ran out (UNTIL in the past), or a one-off with a later one after it,
        // no longer applies: a zone that dropped summer time still lists its last summer.
        val today = LocalDate.now(ZoneOffset.UTC).format(DateTimeFormatter.BASIC_ISO_DATE)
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
        val now = java.time.Instant.now()
        val ids = ZoneId.getAvailableZoneIds().sorted()
        // A definition with no summer time matches only a zone with none ahead: Arizona's is not Boise's.
        fun sameOffsets(rules: java.time.zone.ZoneRules) = rules.getStandardOffset(now) == (std ?: dst) &&
            if (dst == null) rules.nextTransition(now) == null else rules.nextTransition(now)?.let { t -> t.offsetAfter == dst || t.offsetBefore == dst } == true

        // Summer time in the same months too: Chile's and Nova Scotia's have the same offsets, half a year apart.
        fun sameMonths(rules: java.time.zone.ZoneRules): Boolean {
            if (dst == null) return true
            val a = rules.nextTransition(now) ?: return false
            val b = rules.nextTransition(a.instant) ?: return false
            val on = listOf(a, b).firstOrNull { it.offsetAfter == dst } ?: return false
            val off = listOf(a, b).firstOrNull { it.offsetBefore == dst } ?: return false
            return dstC?.let(::month).let { it == null || it == on.dateTimeBefore.monthValue } && stdC?.let(::month).let { it == null || it == off.dateTimeBefore.monthValue }
        }
        val match = ids.firstOrNull { id -> ZoneId.of(id).rules.let { sameOffsets(it) && sameMonths(it) } }
            ?: ids.firstOrNull { id -> sameOffsets(ZoneId.of(id).rules) }
        return match?.let(ZoneId::of) ?: (std ?: dst)
    }

    fun parseOffset(s: String): ZoneOffset? {
        val m = Regex("""([+-])(\d{2})(\d{2})(\d{2})?""").matchEntire(s.trim()) ?: return null
        val secs = m.groupValues[2].toInt() * 3600 + m.groupValues[3].toInt() * 60 + (m.groupValues[4].toIntOrNull() ?: 0)
        // Past ±18:00 is no offset at all.
        return runCatching { ZoneOffset.ofTotalSeconds(if (m.groupValues[1] == "-") -secs else secs) }.getOrNull()
    }

    private fun formatOffset(o: ZoneOffset): String {
        val t = o.totalSeconds
        val a = kotlin.math.abs(t)
        return (if (t < 0) "-" else "+") + "%02d%02d".format(a / 3600, a / 60 % 60) + if (a % 60 != 0) "%02d".format(a % 60) else ""
    }

    private val local = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")

    /**
     * A VTIMEZONE for [zone] that other calendars can read without knowing the name: its
     * current yearly rules, or its present offset where it has none.
     */
    fun definition(zone: ZoneId): Comp {
        val tz = Comp("VTIMEZONE").add("TZID", zone.id)
        val rules = zone.rules
        if (zone is ZoneOffset || rules.isFixedOffset) {
            val o = rules.getOffset(java.time.Instant.EPOCH)
            tz.children += Comp("STANDARD").add("DTSTART", "19700101T000000").add("TZOFFSETFROM", formatOffset(o)).add("TZOFFSETTO", formatOffset(o)).add("TZNAME", o.id)
            return tz
        }
        val yearly = rules.transitionRules
        if (yearly.isEmpty()) {
            // No yearly rule today (the zone stopped changing clocks): its offset since the last change.
            val last = rules.previousTransition(java.time.Instant.now())
            val o = rules.getOffset(java.time.Instant.now())
            val start = last?.dateTimeBefore ?: LocalDateTime.of(1970, 1, 1, 0, 0)
            tz.children += Comp("STANDARD").add("DTSTART", start.format(local)).add("TZOFFSETFROM", formatOffset(last?.offsetBefore ?: o)).add("TZOFFSETTO", formatOffset(o))
            return tz
        }
        for (r in yearly) {
            val t = r.createTransition(1970)
            val daylight = t.offsetAfter.totalSeconds > r.standardOffset.totalSeconds
            tz.children += Comp(if (daylight) "DAYLIGHT" else "STANDARD")
                .add("DTSTART", t.dateTimeBefore.format(local))
                .add("TZOFFSETFROM", formatOffset(t.offsetBefore))
                .add("TZOFFSETTO", formatOffset(t.offsetAfter))
                .add("RRULE", rrule(r, t.dateTimeBefore.toLocalDate()))
        }
        return tz
    }

    /**
     * The yearly rule of [r] as RRULE, on the wall-clock day the change falls on in 1970 ([on]):
     * a rule kept in UTC can change clocks on the evening before its own day (Greenland, Easter Island).
     */
    private fun rrule(r: ZoneOffsetTransitionRule, on: LocalDate): String {
        val month = r.month
        val dom0 = r.dayOfMonthIndicator
        val nominal = runCatching {
            val d = LocalDate.of(1970, month, if (dom0 > 0) dom0 else month.length(false) + 1 + dom0)
            r.dayOfWeek?.let { d.with(if (dom0 > 0) TemporalAdjusters.nextOrSame(it) else TemporalAdjusters.previousOrSame(it)) } ?: d
        }.getOrNull() ?: on
        val shift = ChronoUnit.DAYS.between(nominal, on).toInt()
        val dom = if ((dom0 > 0 && dom0 + shift >= 1) || (dom0 < 0 && dom0 + shift <= -1)) dom0 + shift else dom0
        val base = "FREQ=YEARLY;BYMONTH=${month.value}"
        val dow = r.dayOfWeek?.plus((dom - dom0).toLong()) ?: return if (shift == 0) "$base;BYMONTHDAY=$dom0" else "FREQ=YEARLY;BYMONTH=${on.monthValue};BYMONTHDAY=${on.dayOfMonth}"
        val code = when (dow) {
            DayOfWeek.MONDAY -> "MO"; DayOfWeek.TUESDAY -> "TU"; DayOfWeek.WEDNESDAY -> "WE"; DayOfWeek.THURSDAY -> "TH"
            DayOfWeek.FRIDAY -> "FR"; DayOfWeek.SATURDAY -> "SA"; DayOfWeek.SUNDAY -> "SU"
        }
        return when {
            dom == -1 -> "$base;BYDAY=-1$code"
            dom < 0 -> "$base;BYDAY=$code;BYMONTHDAY=${(dom - 6..dom).joinToString(",")}"
            // "On or after the 25th" of a 31-day month is its last week: the usual way to write it.
            month.minLength() == month.maxLength() && dom + 6 == month.maxLength() -> "$base;BYDAY=-1$code"
            // A week that runs into the next month (Egypt's "Friday on or after 26 October" can be
            // 1 November): counted in days of the year, which BYMONTH would cut short. From March
            // on they are counted from the year's end, so leap years do not move them.
            dom + 6 > month.minLength() -> {
                val first = LocalDate.of(1970, month, dom)
                val days = (0L..6L).map { first.plusDays(it) }.map { if (month.value <= 2) it.dayOfYear else it.dayOfYear - 366 }
                "FREQ=YEARLY;BYYEARDAY=${days.joinToString(",")};BYDAY=$code"
            }
            (dom - 1) % 7 == 0 -> "$base;BYDAY=${(dom - 1) / 7 + 1}$code"
            else -> "$base;BYDAY=$code;BYMONTHDAY=${(dom..dom + 6).joinToString(",")}"
        }
    }
}
