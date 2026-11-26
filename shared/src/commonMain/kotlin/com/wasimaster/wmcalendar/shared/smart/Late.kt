package com.wasimaster.wmcalendar.shared.smart

import com.wasimaster.wmcalendar.data.CalendarStore
import com.wasimaster.wmcalendar.engine.DayRange
import com.wasimaster.wmcalendar.engine.Instance
import com.wasimaster.wmcalendar.engine.Invites
import com.wasimaster.wmcalendar.engine.Ripple
import com.wasimaster.wmcalendar.engine.platform.IoDispatcher
import com.wasimaster.wmcalendar.shared.Prefs
import com.wasimaster.wmcalendar.shared.S
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * "Running late", from a reminder's button: the event and the person's own back-to-back events
 * after it move later as one change, which can be undone. When others are invited, a note to
 * them is made ready for the person to send or not.
 */
object Late {
    /**
     * What a shift did: [label] to say (with the Undo the service offers for [undo]), and a
     * mailto: address with the guests, subject and text filled in, or null when no one else is invited.
     */
    data class Result(val label: String?, val undo: com.wasimaster.wmcalendar.engine.UndoToken?, val mailto: String?)

    /** Occurrences being moved now: a second press on the button while one runs does nothing. */
    private val running = HashSet<String>()
    private val lock = Mutex()

    /**
     * Moves the occurrence [occurrence] of [masterId] and its chain [minutes] later. [start] is the
     * occurrence's start as the reminder knew it, which says what day it is on here; null falls back
     * to the occurrence's own date. Null when the occurrence is gone or already being moved.
     */
    suspend fun shift(store: CalendarStore, prefs: Prefs, masterId: Long, occurrence: LocalDateTime, start: Instant?, minutes: Int, zone: TimeZone): Result? {
        val once = "$masterId|$occurrence"
        if (!lock.withLock { running.add(once) }) return null
        try {
            return withContext(IoDispatcher) {
                // The occurrence time is the series' own wall time: one moved to another day, or kept in
                // another zone, is on a different day here. Its start says which.
                var day = emptyList<Instance>()
                var target: Instance? = null
                for (d in listOfNotNull(start?.toLocalDateTime(zone)?.date, occurrence.date).distinct()) {
                    day = store.queryInstances(DayRange.of(d), zone)
                    target = day.firstOrNull { it.masterId == masterId && it.key.occurrence == occurrence }
                    if (target != null) break
                }
                val t = target ?: return@withContext null
                val mine = store.senderPolicy.mine
                val chain = Ripple.chain(day, t, prefs[S.rippleGap].minutes) { Ripple.ownAndWritable(it, mine) }
                val moving = (listOf(t).filter { Ripple.ownAndWritable(it, mine) } + chain).map { it.masterId to it.key.occurrence }
                val title = t.title.ifBlank { "(No title)" }
                val token = store.shiftAll(moving, minutes.minutes, "Running $minutes min late for “$title”")
                // Others are expecting the person: a note to them, which the person sends or drops.
                val item = store.itemNow(t.itemId)
                val others = item?.attendees.orEmpty().filter { !it.isSelf && Invites.norm(it.email) !in mine }.map { Invites.norm(it.email) }.filter { it.contains('@') }
                val body = if (minutes == 1) "I’m running about 1 minute late for ${t.title}." else "I’m running about $minutes minutes late for ${t.title}."
                val mail = if (others.isEmpty()) null else "mailto:" + others.joinToString(",") { urlEncode(it).replace("%40", "@") } +
                    "?subject=" + urlEncode("Running late: ${t.title}") + "&body=" + urlEncode(body)
                Result(token?.label, token, mail)
            }
        } finally {
            lock.withLock { running.remove(once) }
        }
    }
}
