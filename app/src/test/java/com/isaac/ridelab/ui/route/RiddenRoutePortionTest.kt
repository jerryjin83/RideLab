package com.isaac.ridelab.ui.route

import com.isaac.ridelab.data.model.SimulatedRoute
import com.isaac.ridelab.data.model.SimulatedRoutePoint
import com.isaac.ridelab.data.model.SimulatedRouteSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class RiddenRoutePortionTest {
    private val route = SimulatedRoute(
        summary = SimulatedRouteSummary("r1", "测试路段", 300.0, 10.0),
        points = listOf(
            SimulatedRoutePoint(0.0, 0.0, 0.0, 0.0, 0.0),
            SimulatedRoutePoint(0.001, 0.0, 5.0, 100.0, 5.0),
            SimulatedRoutePoint(0.002, 0.0, 10.0, 200.0, 5.0),
            SimulatedRoutePoint(0.003, 0.0, 15.0, 300.0, 5.0),
        ),
    )

    @Test fun riddenPrefixEndsAtInterpolatedDistance() {
        val portion = riddenRoutePortion(route, 150.0)!!
        assertEquals(3, portion.points.size)
        assertEquals(150.0, portion.points.last().distanceMeters, 0.0)
        assertEquals(0.0015, portion.points.last().lat, 0.000001)
        assertEquals(7.5, portion.points.last().elevationM!!, 0.0001)
    }

    @Test fun fullRideShowsEntireRoute() {
        assertSame(route, riddenRoutePortion(route, 300.0))
        assertSame(route, riddenRoutePortion(route, 999.0))
    }

    @Test fun missingDistanceDoesNotInventARiddenPart() {
        assertNull(riddenRoutePortion(route, null))
        assertNull(riddenRoutePortion(route, 0.0))
        assertNull(riddenRoutePortion(route, Double.NaN))
    }

    @Test fun prefixIsUsableForTheExistingMap() {
        val portion = riddenRoutePortion(route, 100.0)
        assertNotNull(portion)
        assertEquals(100.0, portion!!.totalDistanceMeters, 0.0)
    }
}
