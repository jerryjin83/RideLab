package com.isaac.ridelab.ui.route

import org.junit.Assert.assertEquals
import org.junit.Test

class ElevationProfileTouchTest {
    @Test fun touchPositionMapsToNearestProfileSample() {
        assertEquals(0, elevationSampleIndexAt(0f, 300f, 240))
        assertEquals(120, elevationSampleIndexAt(150f, 300f, 240))
        assertEquals(239, elevationSampleIndexAt(300f, 300f, 240))
        assertEquals(239, elevationSampleIndexAt(999f, 300f, 240))
        assertEquals(0, elevationSampleIndexAt(-5f, 300f, 240))
        assertEquals(-1, elevationSampleIndexAt(10f, 300f, 0))
    }
}
