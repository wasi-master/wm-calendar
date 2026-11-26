package com.wasimaster.wmcalendar.shared.ui.grids

import androidx.compose.runtime.saveable.SaverScope
import kotlinx.datetime.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** The time grid's saved state: given back whole, and a shape another version saved starts afresh. */
class GridSaverTest {
    private val scope = object : SaverScope { override fun canBeSaved(value: Any) = true }

    @Test
    fun comesBackWhereItWasLeft() {
        val s = TimeGridState(LocalDate(2026, 11, 23), 7, 72f, 9f).also { it.scrollY = 340f }
        val saved = with(TimeGridState.Saver) { scope.save(s) }!!
        val back = TimeGridState.Saver.restore(saved)
        assertNotNull(back)
        assertEquals(s.position.targetValue, back!!.position.targetValue, 0f)
        assertEquals(7f, back.daysVisible.targetValue, 0f)
        assertEquals(72f, back.hourHeightDp, 0f)
        assertEquals(340f, back.scrollY, 0f)
    }

    @Test
    fun anUnknownShapeIsDroppedNotACrash() {
        // Fewer values than this build writes, or values of another type.
        assertNull(TimeGridState.Saver.restore(listOf(1f, 2f)))
        assertNull(TimeGridState.Saver.restore(listOf("a", "b", "c", "d", "e")))
    }
}
