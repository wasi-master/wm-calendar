package com.wasimaster.wmcalendar.sync

import com.wasimaster.wmcalendar.engine.Alarm
import com.wasimaster.wmcalendar.engine.CollectionKeys
import com.wasimaster.wmcalendar.engine.Expansion
import com.wasimaster.wmcalendar.engine.Item
import com.wasimaster.wmcalendar.engine.TimeSpec
import com.wasimaster.wmcalendar.engine.ics.IcsSeries
import kotlinx.datetime.TimeZone

/**
 * What a server cannot hold, carried over from the copy here when its copy is read back: a
 * read would otherwise take from the event here everything the server never kept (tags,
 * reminders past the ones it takes, a floating time, a file's own properties).
 */
object Carry {
    /** A reminder a server's own reminder list can hold: some time before the start. */
    fun sendable(a: Alarm) = a.at == null && a.minutesBefore >= 0 && !a.fromEnd

    /**
     * The server's [remote] reminders, each as the one here it stands for (keeping what only
     * this app holds, such as its alert level), then those here that were never [sent].
     */
    fun alarms(remote: List<Alarm>, here: List<Alarm>, sent: List<Alarm>): List<Alarm> {
        val left = sent.toMutableList()
        val read = remote.map { r -> left.firstOrNull { it.minutesBefore == r.minutesBefore }?.also { left.remove(it) } ?: r }
        return read + here.filter { a -> sent.none { it === a } }
    }

    /** The fields no server here holds: tags, sticker, priority, a link, an organiser it did not name, and the properties a file brought as written. */
    fun common(remote: Item, here: Item): Item = remote.copy(
        categories = remote.categories.ifEmpty { here.categories },
        icon = remote.icon ?: here.icon,
        priority = if (remote.priority == 0) here.priority else remote.priority,
        url = remote.url.ifEmpty { here.url },
        organizer = remote.organizer ?: here.organizer,
        extra = CollectionKeys.unbound(here.extra) + remote.extra,
    )

    /**
     * [remote] as read from the server, with [keep] (remote, here) applied to its master and to
     * each changed occurrence that is also here. A floating time is written to servers in
     * [zone]; read back at the same wall time there, it stays floating.
     */
    fun series(remote: IcsSeries, here: IcsSeries?, zone: TimeZone, keep: (Item, Item) -> Item): IcsSeries {
        here ?: return remote
        val lm = here.master
        val rs = remote.master.start
        val floating = lm.start is TimeSpec.Floating && rs is TimeSpec.Zoned && rs.zone == zone && rs.local == lm.start.local
        fun f(t: TimeSpec) = if (floating && t is TimeSpec.Zoned && t.zone == zone) TimeSpec.Floating(t.local) else t
        fun unzoned(i: Item) = if (!floating) i else i.copy(
            start = f(i.start), end = f(i.end), rdates = i.rdates.map(::f), exdates = i.exdates.map(::f), recurrenceId = i.recurrenceId?.let(::f),
        )
        val master = keep(unzoned(remote.master), lm)
        val mine = here.overrides.associateBy { Expansion.wallInSeries(lm, it.recurrenceId!!) }
        val overrides = remote.overrides.map { o ->
            val u = unzoned(o)
            u.recurrenceId?.let { mine[Expansion.wallInSeries(lm, it)] }?.let { keep(u, it) } ?: u
        }
        return IcsSeries(master, overrides)
    }
}
