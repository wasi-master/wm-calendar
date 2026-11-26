package com.wasimaster.wmcalendar.widgets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import com.wasimaster.wmsuite.time.minusSeconds
import com.wasimaster.wmsuite.time.plusSeconds
import org.junit.Test
import kotlin.time.Instant

class NextBoundaryTest {
    private val now = Instant.parse("2026-11-25T10:00:00Z")

    @Test fun beforeTheStartItIsTheStart() {
        val start = now.plusSeconds(12 * 60)
        assertEquals(start, WidgetClock.boundary(start, start.plusSeconds(3600), now))
    }

    @Test fun underWayItIsTheEnd() {
        val end = now.plusSeconds(600)
        assertEquals(end, WidgetClock.boundary(now.minusSeconds(600), end, now))
        // At the very start "Now" is drawn already; the next change is the end.
        assertEquals(end, WidgetClock.boundary(now, end, now))
    }

    @Test fun nothingNextOrOverIsNothing() {
        assertNull(WidgetClock.boundary(null, null, now))
        assertNull(WidgetClock.boundary(now.minusSeconds(7200), now.minusSeconds(3600), now))
    }
}
