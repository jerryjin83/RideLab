package com.isaac.ridelab.widget

import org.junit.Assert.assertEquals
import org.junit.Test

class RideWidgetUpdaterTest {
    @Test
    fun elapsedTimeIsCompactAndDoesNotDrift() {
        assertEquals("00:00", RideWidgetUpdater.formatElapsed(0))
        assertEquals("00:59", RideWidgetUpdater.formatElapsed(59_999))
        assertEquals("01:00", RideWidgetUpdater.formatElapsed(60_000))
        assertEquals("59:59", RideWidgetUpdater.formatElapsed(3_599_000))
        assertEquals("1:00:00", RideWidgetUpdater.formatElapsed(3_600_000))
        assertEquals("1:02:03", RideWidgetUpdater.formatElapsed(3_723_999))
        assertEquals("00:00", RideWidgetUpdater.formatElapsed(-1))
    }
}
