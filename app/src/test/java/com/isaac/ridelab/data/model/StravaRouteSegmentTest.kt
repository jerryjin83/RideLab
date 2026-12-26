package com.isaac.ridelab.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StravaRouteSegmentTest {
    private fun route(points: List<SimulatedRoutePoint>) = SimulatedRoute(
        summary = SimulatedRouteSummary("r", "Route", points.last().distanceMeters, 0.0),
        points = points,
    )

    private val straight = route(listOf(
        SimulatedRoutePoint(30.0, 120.0, 0.0, 0.0),
        SimulatedRoutePoint(30.001, 120.0, 5.0, 111.0),
        SimulatedRoutePoint(30.002, 120.0, 10.0, 222.0),
        SimulatedRoutePoint(30.003, 120.0, 15.0, 333.0),
    ))

    private fun candidate(
        id: Long = 1,
        distance: Double = 222.0,
        start: Pair<Double, Double> = 30.0001 to 120.0,
        end: Pair<Double, Double> = 30.0031 to 120.0,
    ) = StravaSegmentCandidate(id, "Climb", distance, 5.0, 12.0, 2,
        start.first, start.second, end.first, end.second)

    @Test fun projectsStartAndEndToRouteDistances() {
        val matched = StravaRouteSegments.match(straight, listOf(candidate()))
        assertEquals(1, matched.size)
        assertEquals(1L, matched[0].id)
        assertTrue(matched[0].startDistanceMeters in 0.0..222.0)
        assertEquals(333.0, matched[0].endDistanceMeters, 0.01)
    }

    @Test fun wrongDirectionAndOffRouteSegmentsAreRejected() {
        val reversed = candidate(2, start = 30.0031 to 120.0, end = 30.0001 to 120.0)
        val farAway = candidate(3, start = 31.0 to 120.0, end = 31.001 to 120.0)
        assertTrue(StravaRouteSegments.match(straight, listOf(reversed, farAway)).isEmpty())
    }

    @Test fun activeSegmentUsesCurrentVirtualDistanceAndPrefersNestedLatestStart() {
        val outer = StravaRouteSegment(1, "Outer", 300.0, 2.0, null, null, 0.0, 330.0)
        val inner = StravaRouteSegment(2, "Inner", 200.0, 5.0, null, null, 100.0, 300.0)
        val segments = listOf(outer, inner)
        assertEquals(2L, StravaRouteSegments.active(segments, 150.0)!!.id)
        assertEquals(1L, StravaRouteSegments.active(segments, 320.0)!!.id)
        assertNull(StravaRouteSegments.active(segments, null))
        assertNull(StravaRouteSegments.active(segments, 500.0))
        assertEquals(0.5f, StravaRouteSegments.progress(inner, 200.0), 0.001f)
    }

    @Test fun zeroAndOutOfRangeSegmentsAreNotActive() {
        val bad = StravaRouteSegment(1, "Bad", 10.0, null, null, null, 100.0, 100.0)
        assertNull(StravaRouteSegments.active(listOf(bad), 100.0))
        assertEquals(0f, StravaRouteSegments.progress(bad, 100.0), 0f)
    }

    @Test fun queryBoxesCoverTheWholeRouteWithinBudget() {
        val longRoute = route((0..20).map { i ->
            val lat = 30.0 + i * 0.005
            SimulatedRoutePoint(lat, 120.0, 0.0, i * 550.0)
        })
        val boxes = StravaRouteSegments.queryBoxes(longRoute, maxBoxes = 2)
        assertEquals(2, boxes.size)
        for (point in longRoute.points) {
            assertTrue(boxes.any { b -> point.lat in b.south..b.north && point.lng in b.west..b.east })
        }
        assertTrue(boxes.all { it.south < it.north && it.west < it.east })
    }

    @Test fun emptyRouteHasNoBoxes() {
        val empty = SimulatedRoute(SimulatedRouteSummary("e", "empty", 0.0, 0.0), emptyList())
        assertTrue(StravaRouteSegments.queryBoxes(empty).isEmpty())
        assertNull(StravaRouteSegments.active(emptyList(), 10.0))
    }
    @Test fun liveGapsCompareRiderWithKomAtSameProgress() {
        val segment = StravaRouteSegment(1, "Climb", 1000.0, 5.0, null, null, 0.0, 1000.0,
            komElapsedTimeSeconds = 100, komAverageWatts = 300.0, komAthleteName = "KOM")
        val stats = StravaRouteSegments.liveStats(segment, 500.0, 60.0, 30.0, 250.0, 70.0)
        assertEquals(0.5f, stats.progress, 0.001f)
        assertEquals(36.0, stats.komAverageSpeedKph!!, 0.001)
        assertEquals(-6.0, stats.speedGapKph!!, 0.001)
        assertEquals(10.0, stats.timeGapSeconds!!, 0.001)
        assertEquals(250.0 / 70.0, stats.currentWkg!!, 0.001)
        assertEquals(300.0 / 70.0, stats.komEquivalentWkg!!, 0.001)
        assertEquals(-50.0 / 70.0, stats.wkgGap!!, 0.001)
    }

    @Test fun liveGapsStayNullWhenKomOrRiderDataIsMissing() {
        val noKom = StravaRouteSegment(1, "Climb", 1000.0, 5.0, null, null, 0.0, 1000.0)
        val stats = StravaRouteSegments.liveStats(noKom, 500.0, 60.0, 30.0, 250.0, 70.0)
        assertEquals(false, stats.hasKomComparison)
        assertEquals(null, stats.timeGapSeconds)
        assertEquals(null, stats.speedGapKph)
        val noPower = noKom.copy(komElapsedTimeSeconds = 100)
        val stats2 = StravaRouteSegments.liveStats(noPower, 500.0, 60.0, 30.0, null, 70.0)
        assertEquals(true, stats2.hasKomComparison)
        assertEquals(null, stats2.currentWkg)
        assertEquals(null, stats2.wkgGap)
    }

}
