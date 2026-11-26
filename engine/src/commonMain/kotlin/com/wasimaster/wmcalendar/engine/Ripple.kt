package com.wasimaster.wmcalendar.engine

import com.wasimaster.wmsuite.time.*
import kotlin.time.Duration

/**
 * The events that follow one another with no break: move the first and the rest come along,
 * as clips do in a video editor. Also what "Running late" pushes back.
 */
object Ripple {
    /**
     * The events after [first] on its day that form one unbroken run with it: each starts no
     * more than [gap] after the run so far ends. Whole-day events, tasks and events that cannot
     * be moved ([movable] false) end the search for them but not the run.
     */
    fun chain(day: List<Instance>, first: Instance, gap: Duration = Duration.ofMinutes(5), movable: (Instance) -> Boolean = { true }): List<Instance> {
        if (first.allDay) return emptyList()
        // In real time: across a clock going back, a wall time an hour on can come first.
        var edge = first.end
        val out = ArrayList<Instance>()
        val later = day.asSequence()
            .filter { !it.allDay && !it.isTask && it.key != first.key && it.start > first.start && it.status != Status.CANCELLED }
            .distinctBy { it.key }
            .sortedBy { it.start }
        for (i in later) {
            if (i.start > edge.plus(gap)) break
            if (i.end > edge) edge = i.end
            if (movable(i)) out += i
        }
        return out
    }

    /**
     * What may be moved without asking anyone: the person's own events, not invitations from
     * others or read-only ones. [mine] holds the person's addresses.
     */
    fun ownAndWritable(i: Instance, mine: Set<String>): Boolean =
        !i.readOnly && (i.organizer == null || i.organizer in mine)
}
