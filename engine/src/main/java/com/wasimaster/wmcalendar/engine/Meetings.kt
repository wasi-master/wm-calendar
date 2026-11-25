package com.wasimaster.wmcalendar.engine

/**
 * The ways into an online meeting written in an event: the join link, and a phone number with
 * its meeting code, so one tap dials both. Read from the URL, location and notes, in that order.
 */
object Meetings {
    data class Way(
        /** The link that opens the meeting, if one was found. */
        val join: String? = null,
        /** Who runs it, for the button: "Zoom", "Meet", "Teams", or null for an unknown host. */
        val service: String? = null,
        /** A number to dial, digits and a leading + only. */
        val phone: String? = null,
        /** The meeting code or PIN to send after the number, digits only. */
        val pin: String? = null,
    ) {
        val found: Boolean get() = join != null || phone != null

        /**
         * The number with its code, as a `tel:` URI: the pauses (`,`) wait for the line to answer
         * and the `#` ends the code, which every conference bridge accepts.
         */
        val dial: String? get() = phone?.let { p -> "tel:" + p + (pin?.let { ",,,$it#" } ?: "") }
    }

    private val SERVICES = listOf(
        Regex("""https?://(?:[\w-]+\.)?zoom\.us/(?:j|my|w)/[^\s<>"')\]]+""", RegexOption.IGNORE_CASE) to "Zoom",
        Regex("""https?://meet\.google\.com/[a-z]{3}-[a-z]{4}-[a-z]{3}[^\s<>"')\]]*""", RegexOption.IGNORE_CASE) to "Meet",
        Regex("""https?://teams\.(?:microsoft|live)\.com/[^\s<>"')\]]+""", RegexOption.IGNORE_CASE) to "Teams",
        Regex("""https?://(?:[\w-]+\.)?webex\.com/[^\s<>"')\]]+""", RegexOption.IGNORE_CASE) to "Webex",
        Regex("""https?://(?:[\w-]+\.)?whereby\.com/[^\s<>"')\]]+""", RegexOption.IGNORE_CASE) to "Whereby",
        Regex("""https?://meet\.jit\.si/[^\s<>"')\]]+""", RegexOption.IGNORE_CASE) to "Jitsi",
        Regex("""https?://(?:[\w-]+\.)?gotomeeting\.com/[^\s<>"')\]]+""", RegexOption.IGNORE_CASE) to "GoTo",
        Regex("""https?://(?:[\w-]+\.)?bluejeans\.com/[^\s<>"')\]]+""", RegexOption.IGNORE_CASE) to "BlueJeans",
        Regex("""https?://(?:[\w-]+\.)?chime\.aws/[^\s<>"')\]]+""", RegexOption.IGNORE_CASE) to "Chime",
        Regex("""https?://discord\.gg/[^\s<>"')\]]+""", RegexOption.IGNORE_CASE) to "Discord",
        Regex("""https?://(?:[\w-]+\.)?slack\.com/huddle/[^\s<>"')\]]+""", RegexOption.IGNORE_CASE) to "Slack",
    )

    /** "tel:+1 646 558 8656,,123456#" and the like, as calendar services write them. */
    private val TEL = Regex("""tel:([+\d][\d\s().-]{6,})(?:[,;]+(\d{3,})#?)?""", RegexOption.IGNORE_CASE)

    /**
     * A phone number with a word for it nearby: "Dial: +44 20 3481 5237", "Phone +1 (646) 558-8656".
     * Whole words only, or the "tel" of "Hotel" and the "call" of "Recall" would make a room number one.
     */
    private val PHONE = Regex("""\b(?:dial|phone|call|tel(?:ephone)?)([^\d+]{0,24})(\+?\d[\d\s().-]{6,}\d)""", RegexOption.IGNORE_CASE)

    /** Words that make the number after them a meeting code, not a phone number: "Phone Conference ID: 987 654 321". */
    private val CODE_WORDS = Regex("""\b(?:id|code|pin|passcode|password)\b""", RegexOption.IGNORE_CASE)

    /** The code that goes with it: "Meeting ID: 812 3456 7890", "PIN: 123 456#", "Conference ID: 98765". */
    private val PIN = Regex("""\b(?:meeting id|meeting code|webinar id|conference id|access code|participant code|passcode|pin|code)\s*[:#]?\s*(\d[\d\s-]{2,18}\d)""", RegexOption.IGNORE_CASE)

    fun find(item: Item): Way = find(listOf(item.url, item.location, item.description))

    fun find(texts: List<String>): Way {
        val all = texts.filter { it.isNotBlank() }.joinToString("\n")
        if (all.isBlank()) return Way()
        var join: String? = null
        var service: String? = null
        for ((re, name) in SERVICES) {
            val m = re.find(all) ?: continue
            join = m.value.trimEnd('.', ',', ';', ':')
            service = name
            break
        }
        // A link with no known host is still a way in when it is the event's own URL field.
        if (join == null) texts.firstOrNull()?.trim()?.takeIf { it.startsWith("http://") || it.startsWith("https://") }?.let { join = it }

        var phone: String? = null
        var pin: String? = null
        TEL.find(all)?.let { m ->
            phone = digits(m.groupValues[1])
            m.groupValues[2].takeIf { it.isNotEmpty() }?.let { pin = it }
        }
        if (phone == null) PHONE.findAll(all).firstOrNull { !CODE_WORDS.containsMatchIn(it.groupValues[1]) }?.let { phone = digits(it.groupValues[2]) }
        if (pin == null && phone != null) PIN.find(all)?.let { pin = it.groupValues[1].filter(Char::isDigit) }
        // Zoom links carry the meeting id; its phone bridges ask for the same number.
        if (pin == null && phone != null && service == "Zoom") join?.let { Regex("""/j/(\d{9,11})""").find(it)?.groupValues?.get(1)?.let { id -> pin = id } }
        return Way(join, service, phone?.takeIf { p -> p.count(Char::isDigit) >= 7 }, pin?.takeIf { it.length in 3..16 })
    }

    private fun digits(s: String): String = (if (s.trim().startsWith("+")) "+" else "") + s.filter(Char::isDigit)
}
