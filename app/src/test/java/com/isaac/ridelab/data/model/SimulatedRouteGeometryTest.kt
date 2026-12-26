package com.isaac.ridelab.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SimulatedRouteGeometryTest {
    private fun point(lat: Double, lng: Double) = SimulatedRoutePoint(lat, lng)

    @Test fun cumulativeDistancesFollowGpsGeometry() {
        val points = SimulatedRouteGeometry.cumulative(listOf(
            point(0.0, 0.0), point(0.001, 0.0), point(0.001, 0.001)
        ))
        assertEquals(0.0, points[0].distanceMeters, 0.0)
        assertTrue(points[1].distanceMeters in 110.0..113.0)
        assertTrue(points[2].distanceMeters > points[1].distanceMeters)
        assertEquals(2.0, points[2].distanceMeters / points[1].distanceMeters, 0.01)
    }

    @Test fun positionAtInterpolatesCoordinatesAndClampsToRoute() {
        val route = SimulatedRoute(
            summary = SimulatedRouteSummary("r1", "R", 100.0, 10.0),
            points = listOf(
                SimulatedRoutePoint(0.0, 0.0, 0.0, 0.0, 0.0),
                SimulatedRoutePoint(1.0, 2.0, 5.0, 100.0, 4.0)
            )
        )
        val start = route.positionAt(0.0)!!
        val middle = route.positionAt(50.0)!!
        val end = route.positionAt(100.0)!!
        assertEquals(0.0, start.lat, 0.0)
        assertEquals(0.5, middle.lat, 0.0001)
        assertEquals(1.0, middle.lng, 0.0001)
        assertEquals(2.5, middle.elevationM!!, 0.0001)
        assertEquals(5.0, middle.gradePct!!, 0.0001)
        assertEquals(1.0, end.lat, 0.0)
        assertEquals(1.0, route.positionAt(999.0)!!.lat, 0.0)
        assertNotNull(route.positionAt(-5.0))
    }

    @Test fun gradeComesFromElevationOverASmoothedWindow() {
        val route = SimulatedRoute(
            summary = SimulatedRouteSummary("r1", "R", 1000.0, 0.0),
            points = listOf(
                SimulatedRoutePoint(0.0, 0.0, 0.0, 0.0),
                SimulatedRoutePoint(0.0, 0.0, 25.0, 500.0),
                SimulatedRoutePoint(0.0, 0.0, 0.0, 1000.0)
            )
        )
        assertEquals(5.0, route.gradePctAt(200.0), 0.0001)
        assertEquals(5.0, route.gradePctAt(450.0), 0.0001)
        assertEquals(0.0, route.gradePctAt(500.0), 0.0001)
        assertEquals(-5.0, route.gradePctAt(550.0), 0.0001)
        assertEquals(-5.0, route.gradePctAt(800.0), 0.0001)
        assertEquals(route.gradePctAt(200.0), route.positionAt(200.0)!!.gradePct)
    }

    @Test fun steepGradesAreClampedAndMissingElevationFallsBackToRawGrade() {
        val steep = SimulatedRoute(
            summary = SimulatedRouteSummary("r1", "R", 100.0, 0.0),
            points = listOf(SimulatedRoutePoint(0.0, 0.0, 0.0, 0.0),
                SimulatedRoutePoint(0.0, 0.0, 100.0, 100.0))
        )
        assertEquals(25.0, steep.gradePctAt(50.0), 0.0001)

        val withoutElevation = SimulatedRoute(
            summary = SimulatedRouteSummary("r2", "R", 100.0, 0.0),
            points = listOf(SimulatedRoutePoint(0.0, 0.0, null, 0.0, 3.0),
                SimulatedRoutePoint(0.0, 0.0, null, 100.0, 3.0))
        )
        assertEquals(3.0, withoutElevation.gradePctAt(50.0), 0.0001)
    }

    @Test fun bearingLooksForwardAndUsesTheLastSegmentAtTheSummit() {
        val points = SimulatedRouteGeometry.cumulative(listOf(
            SimulatedRoutePoint(0.0, 0.0, 0.0),
            SimulatedRoutePoint(0.001, 0.0, 10.0),
            SimulatedRoutePoint(0.001, 0.001, 20.0)
        ))
        val route = SimulatedRoute(SimulatedRouteSummary("b", "b", points.last().distanceMeters, 20.0), points)
        val north = route.bearingDegreesAt(0.0)!!
        val east = route.bearingDegreesAt(route.totalDistanceMeters)!!
        assertEquals(0.0, north, 0.5)
        assertEquals(90.0, east, 0.5)
    }

    @Test fun elevationProfileIsSampledAcrossTheWholeRoute() {
        val route = SimulatedRoute(
            summary = SimulatedRouteSummary("r1", "R", 1000.0, 25.0),
            points = listOf(
                SimulatedRoutePoint(0.0, 0.0, 0.0, 0.0),
                SimulatedRoutePoint(0.0, 0.0, 25.0, 500.0),
                SimulatedRoutePoint(0.0, 0.0, 0.0, 1000.0)
            )
        )
        val profile = route.elevationProfile(11)!!
        assertEquals(11, profile.size)
        assertEquals(0.0, profile.first().distanceMeters, 0.0)
        assertEquals(1000.0, profile.last().distanceMeters, 0.0)
        assertEquals(0.0, profile.first().elevationM, 0.0001)
        assertEquals(25.0, profile[5].elevationM, 0.0001)
        assertEquals(0.0, profile.last().elevationM, 0.0001)
        assertTrue(profile.zipWithNext().all { (a, b) -> b.distanceMeters > a.distanceMeters })

        val noElevation = SimulatedRoute(
            summary = SimulatedRouteSummary("r2", "R", 10.0, 0.0),
            points = listOf(SimulatedRoutePoint(0.0, 0.0, null, 0.0),
                SimulatedRoutePoint(0.0, 0.0, null, 10.0))
        )
        assertNull(noElevation.elevationProfile())
    }

    @Test fun duplicateDistancePointsStillResolveToAPosition() {
        val route = SimulatedRoute(
            summary = SimulatedRouteSummary("r1", "R", 10.0, 0.0),
            points = listOf(
                SimulatedRoutePoint(0.0, 0.0, distanceMeters = 0.0),
                SimulatedRoutePoint(1.0, 1.0, distanceMeters = 0.0),
                SimulatedRoutePoint(2.0, 2.0, distanceMeters = 10.0)
            )
        )
        assertEquals(2.0, route.positionAt(10.0)!!.lat, 0.0)
    }
}
