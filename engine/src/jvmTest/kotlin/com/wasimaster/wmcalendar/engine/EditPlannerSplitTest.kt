package com.wasimaster.wmcalendar.engine

import com.wasimaster.wmsuite.calendar.RRuleCodec
import com.wasimaster.wmsuite.time.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration

/** "This and following" from a changed occurrence, and deleting from an invitation. */
class EditPlannerSplitTest {
    private val ny = TimeZone.of("America/New_York")
    private fun at(d: Int, h: Int) = TimeSpec.Zoned(LocalDateTime.of(2026, 11, d, h, 0), ny)
    private val master = Item(id = 1, collectionId = 1, uid = "s", title = "Standup", start = at(2, 9), end = at(2, 10), rules = listOf(RRuleCodec.parse("FREQ=DAILY")), sequence = 3)

    @Test fun theChangedOccurrenceSplitAtGivesWayToTheEdit() {
        // The 10th was moved to 11:00 before; now it is opened and changed "this and following".
        val moved = master.copy(id = 7, rules = emptyList(), masterId = 1, recurrenceId = at(10, 9), start = at(10, 11), end = at(10, 12), title = "Standup (late)")
        val later = moved.copy(id = 8, recurrenceId = at(12, 9), start = at(12, 13), end = at(12, 14))
        val edited = master.copy(start = at(10, 15), end = at(10, 16), title = "Standup (afternoons)")
        val plan = EditPlanner.planEdit(master, listOf(moved, later), LocalDateTime.of(2026, 11, 10, 9, 0), edited, EditScope.FOLLOWING)
        assertTrue(plan.ops.toString(), ItemOp.Delete(7) in plan.ops)
        assertTrue(plan.ops.none { it is ItemOp.Reparent && it.item.id == 7L })
        // The one after still follows the new series.
        assertTrue(plan.ops.any { it is ItemOp.Reparent && it.item.id == 8L })
        val tail = plan.ops.filterIsInstance<ItemOp.Insert>().single().item
        val first = Expansion.occurrences(tail.copy(id = 2), emptyList(), DayRange.of(LocalDate.of(2026, 11, 10)), ny, Collection(id = 1, accountId = 1, source = SourceKind.LOCAL, name = "C", color = 0))
        assertEquals(listOf("Standup (afternoons)" to LocalDateTime.of(2026, 11, 10, 15, 0)), first.map { it.title to it.startLocal })
    }

    @Test fun deletingFromAnInvitationLeavesItsSequenceToTheOrganiser() {
        val mine = setOf("me@example.org")
        val invite = master.copy(organizer = "boss@example.com", attendees = listOf(Attendee("me@example.org"), Attendee("boss@example.com", isOrganizer = true)))
        val occ = LocalDateTime.of(2026, 11, 5, 9, 0)
        for (scope in listOf(EditScope.THIS, EditScope.FOLLOWING)) {
            val kept = (EditPlanner.planDelete(invite, emptyList(), occ, scope, mine).ops[0] as ItemOp.Update).item
            assertEquals("$scope", 3, kept.sequence)
            // Their own events, and ones they organise, still count up.
            assertEquals(4, (EditPlanner.planDelete(master, emptyList(), occ, scope, mine).ops[0] as ItemOp.Update).item.sequence)
            val organised = invite.copy(organizer = "me@example.org")
            assertEquals(4, (EditPlanner.planDelete(organised, emptyList(), occ, scope, mine).ops[0] as ItemOp.Update).item.sequence)
        }
        assertEquals(Duration.ofHours(1), master.duration)
    }

    @Test fun aCountedSeriesSplitAtAnExtraDateKeepsItsLastOne() {
        // Five weekdays from Monday the 2nd, and an extra one on Saturday the 7th at 14:00.
        val m = master.copy(rules = listOf(RRuleCodec.parse("FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR;COUNT=10")), rdates = listOf(at(7, 14)))
        val k = LocalDateTime.of(2026, 11, 7, 14, 0)
        val plan = EditPlanner.planEdit(m, emptyList(), k, m.copy(start = at(7, 14), end = at(7, 15), title = "From here"), EditScope.FOLLOWING)
        val head = (plan.ops[0] as ItemOp.Update).item
        val tail = (plan.ops[1] as ItemOp.Insert).item
        fun occ(i: Item) = Expansion.recurrenceSet(i).occurrences().take(100).toList()
        // The Saturday starts the new series, and the five weekdays after it still follow: none lost to COUNT.
        // Their time of day comes from the new start (14:00), a known limit of splitting at an extra date,
        // so only the days are compared here.
        fun days(l: List<LocalDateTime>) = l.map { it.toLocalDate() }
        assertEquals(days(occ(m)), days(occ(head) + occ(tail)))
        assertEquals(listOf(k.toLocalDate()) + (9..13).map { LocalDate.of(2026, 11, it) }, days(occ(tail)))
    }
}
