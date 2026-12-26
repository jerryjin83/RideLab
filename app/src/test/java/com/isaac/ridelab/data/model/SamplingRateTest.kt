package com.isaac.ridelab.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SamplingRateTest {
    @Test fun supportedRangeIsOneThroughFourHz() {
        assertEquals(1, SamplingRate.MIN_HZ)
        assertEquals(4, SamplingRate.MAX_HZ)
        assertTrue(SamplingRate.valid(1))
        assertTrue(SamplingRate.valid(2))
        assertTrue(SamplingRate.valid(3))
        assertTrue(SamplingRate.valid(4))
        assertFalse(SamplingRate.valid(0))
        assertFalse(SamplingRate.valid(5))
    }

    @Test fun oneHzKeepsTheExistingWholeSecondSchedule() {
        assertEquals(2_000L, SamplingRate.nextSampleAt(1_000, afterMillis = 1_000, hz = 1))
        assertEquals(2_000L, SamplingRate.nextSampleAt(1_000, afterMillis = 1_500, hz = 1))
        assertEquals(3_000L, SamplingRate.nextSampleAt(1_000, afterMillis = 2_000, hz = 1))
    }

    @Test fun fourHzStaysOnQuarterSecondBoundariesWithoutCatchUp() {
        assertEquals(250L, SamplingRate.nextSampleAt(0, afterMillis = 0, hz = 4))
        assertEquals(500L, SamplingRate.nextSampleAt(0, afterMillis = 250, hz = 4))
        assertEquals(500L, SamplingRate.nextSampleAt(0, afterMillis = 499, hz = 4))
        assertEquals(750L, SamplingRate.nextSampleAt(0, afterMillis = 500, hz = 4))
        assertEquals(1_250L, SamplingRate.nextSampleAt(0, afterMillis = 1_000, hz = 4))
        // After a long stall the loop skips slots instead of creating a burst.
        assertEquals(10_250L, SamplingRate.nextSampleAt(0, afterMillis = 10_100, hz = 4))
    }

    @Test fun threeHzUsesRationalSlotsWithoutDrift() {
        assertEquals(334L, SamplingRate.nextSampleAt(0, afterMillis = 0, hz = 3))
        assertEquals(667L, SamplingRate.nextSampleAt(0, afterMillis = 334, hz = 3))
        assertEquals(1_000L, SamplingRate.nextSampleAt(0, afterMillis = 667, hz = 3))
        assertEquals(1_334L, SamplingRate.nextSampleAt(0, afterMillis = 1_000, hz = 3))
    }

    @Test fun invalidRatesAreClampedSafely() {
        assertEquals(250L, SamplingRate.nextSampleAt(0, afterMillis = 0, hz = 99))
        assertEquals(1_000L, SamplingRate.nextSampleAt(0, afterMillis = 0, hz = 0))
    }
}
