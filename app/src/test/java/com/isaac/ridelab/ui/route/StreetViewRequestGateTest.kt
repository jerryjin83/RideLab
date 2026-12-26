package com.isaac.ridelab.ui.route

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class StreetViewRequestGateTest {
    @Test fun distanceBucketsRequireAboutOneHundredMetresAndEightSeconds() {
        val gate = StreetViewRequestGate()
        assertEquals(StreetViewRequestKey(0, 0), gate.take(0.0, 0.0, 0L))
        assertNull("same position bucket", gate.take(50.0, 2.0, 9_000L))
        assertNull("within minimum interval", gate.take(200.0, 0.0, 7_999L))
        assertEquals(StreetViewRequestKey(2, 0), gate.take(200.0, 0.0, 8_000L))
    }

    @Test fun headingChangeAndZeroToThreeSixtyWrapAreHandled() {
        val gate = StreetViewRequestGate()
        assertEquals(StreetViewRequestKey(0, 0), gate.take(0.0, 359.0, 0L))
        assertNull(gate.take(0.0, 10.0, 9_000L))
        assertEquals(StreetViewRequestKey(0, 1), gate.take(0.0, 45.0, 16_000L))
    }

    @Test fun noCoverageBacksOffForFourHundredMetres() {
        val gate = StreetViewRequestGate()
        assertNotNull(gate.take(0.0, 0.0, 0L))
        gate.markNoCoverage(0.0)
        assertNull(gate.take(100.0, 0.0, 9_000L))
        assertNull(gate.take(399.0, 0.0, 18_000L))
        assertEquals(StreetViewRequestKey(4, 0), gate.take(400.0, 0.0, 27_000L))
    }

    @Test fun failureRetryWaitsForTheSameMinimumIntervalAndResetClearsState() {
        val gate = StreetViewRequestGate()
        assertNotNull(gate.take(0.0, 0.0, 100L))
        gate.retryCurrent()
        assertNull(gate.take(0.0, 0.0, 8_099L))
        assertNotNull(gate.take(0.0, 0.0, 8_200L))
        gate.reset()
        assertNotNull(gate.take(0.0, 0.0, 8_300L))
    }
}
