package com.isaac.ridelab.data.model

import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Roadbook summary imported from CyclingClaw. Distances are in metres in-app. */
data class SimulatedRouteSummary(
    val id: String,
    val name: String,
    val totalDistanceMeters: Double,
    val totalElevationGainM: Double,
    val difficultyLabel: String = "",
    val climbsCount: Int = 0,
    val maxGradePct: Double = 0.0,
    val createdAt: String = ""
)

/** One route point. distanceMeters is cumulative from the route start. */
data class SimulatedRoutePoint(
    val lat: Double,
    val lng: Double,
    val elevationM: Double? = null,
    val distanceMeters: Double = 0.0,
    val gradePct: Double? = null
)

data class SimulatedRoute(
    val summary: SimulatedRouteSummary,
    val points: List<SimulatedRoutePoint>,
    val totalElevationLossM: Double = 0.0
) {
    val totalDistanceMeters: Double get() = points.lastOrNull()?.distanceMeters ?: summary.totalDistanceMeters

    fun ref() = SimulatedRouteRef(summary.id, summary.name, totalDistanceMeters)

    /** Interpolate the map position for an accumulated virtual distance. */
    fun positionAt(distanceMeters: Double): SimulatedRoutePosition? {
        if (points.isEmpty()) return null
        val target = distanceMeters.coerceIn(0.0, totalDistanceMeters.coerceAtLeast(0.0))
        val index = indexAt(target)
        val end = points[index]
        val start = if (index > 0) points[index - 1] else end
        val span = end.distanceMeters - start.distanceMeters
        val fraction = if (span <= 0.0) 1.0 else ((target - start.distanceMeters) / span).coerceIn(0.0, 1.0)
        val elevation = when {
            start.elevationM != null && end.elevationM != null ->
                start.elevationM + (end.elevationM - start.elevationM) * fraction
            else -> end.elevationM ?: start.elevationM
        }
        return SimulatedRoutePosition(
            lat = start.lat + (end.lat - start.lat) * fraction,
            lng = start.lng + (end.lng - start.lng) * fraction,
            elevationM = elevation,
            distanceMeters = target,
            gradePct = gradePctAt(target)
        )
    }

    /**
     * Compass bearing (0 = north, clockwise) looking forward along the route.
     * Uses the next ~30 m of road; at the end it uses the final 30 m segment.
     */
    fun bearingDegreesAt(distanceMeters: Double): Double? {
        if (points.size < 2) return null
        val total = totalDistanceMeters.coerceAtLeast(0.0)
        val target = distanceMeters.coerceIn(0.0, total)
        val end = positionAt(target) ?: return null
        var ahead = positionAt((target + 30.0).coerceAtMost(total))
        var from = end
        if (ahead == null || sameLocation(end, ahead)) {
            from = positionAt((target - 30.0).coerceAtLeast(0.0)) ?: end
            ahead = end
        }
        if (sameLocation(from, ahead!!)) return null
        val lat1 = Math.toRadians(from.lat)
        val lat2 = Math.toRadians(ahead.lat)
        val dLng = Math.toRadians(ahead.lng - from.lng)
        val y = sin(dLng) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLng)
        return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
    }

    private fun sameLocation(a: SimulatedRoutePosition, b: SimulatedRoutePosition): Boolean =
        kotlin.math.abs(a.lat - b.lat) < 1e-12 && kotlin.math.abs(a.lng - b.lng) < 1e-12

    /** Downsampled elevation cross-section for the route detail header chart. */
    fun elevationProfile(maxPoints: Int = 240): List<SimulatedRouteElevationPoint>? {
        if (points.size < 2 || totalDistanceMeters <= 0.0) return null
        if (points.count { it.elevationM != null } < 2) return null
        val count = maxPoints.coerceIn(2, 600)
        val result = ArrayList<SimulatedRouteElevationPoint>(count)
        for (index in 0 until count) {
            val distance = totalDistanceMeters * index / (count - 1)
            val elevation = elevationAt(distance) ?: continue
            if (elevation.isFinite()) result.add(SimulatedRouteElevationPoint(distance, elevation))
        }
        return result.takeIf { it.size >= 2 }
    }

    /**
     * Smoothed road grade (%) at a distance: elevation difference over a 100 m window.
     * Raw per-point GPS grades are noisy (the API reports spikes up to 45%); a rider
     * experiences the local 100 m average. Falls back to the raw grade if elevation is
     * missing. The result is clamped to ±25%.
     */
    fun gradePctAt(distanceMeters: Double): Double {
        if (points.size < 2 || totalDistanceMeters <= 0.0) return 0.0
        val target = distanceMeters.coerceIn(0.0, totalDistanceMeters)
        val left = (target - GRADE_WINDOW_METERS / 2.0).coerceAtLeast(0.0)
        val right = (target + GRADE_WINDOW_METERS / 2.0).coerceAtMost(totalDistanceMeters)
        val span = right - left
        if (span >= 1.0) {
            val a = elevationAt(left)
            val b = elevationAt(right)
            if (a != null && b != null) {
                val grade = (b - a) / span * 100.0
                if (grade.isFinite()) return grade.coerceIn(-MAX_ROAD_GRADE_PCT, MAX_ROAD_GRADE_PCT)
            }
        }
        val index = indexAt(target)
        val end = points[index]
        val start = if (index > 0) points[index - 1] else end
        return (end.gradePct ?: start.gradePct ?: 0.0)
            .coerceIn(-MAX_ROAD_GRADE_PCT, MAX_ROAD_GRADE_PCT)
    }

    private fun indexAt(target: Double): Int {
        var low = 0
        var high = points.lastIndex
        while (low < high) {
            val middle = (low + high) / 2
            if (points[middle].distanceMeters < target) low = middle + 1 else high = middle
        }
        return low
    }

    private fun elevationAt(target: Double): Double? {
        val index = indexAt(target)
        val end = points[index]
        val start = if (index > 0) points[index - 1] else end
        val span = end.distanceMeters - start.distanceMeters
        val fraction = if (span <= 0.0) 1.0 else ((target - start.distanceMeters) / span).coerceIn(0.0, 1.0)
        val a = start.elevationM
        val b = end.elevationM
        return when {
            a != null && b != null -> a + (b - a) * fraction
            b != null -> b
            else -> a
        }
    }

    private companion object {
        const val GRADE_WINDOW_METERS = 100.0
        const val MAX_ROAD_GRADE_PCT = 25.0
    }
}

/** Small copy used by the service to identify a simulated-route ride. */
data class SimulatedRouteRef(val id: String, val name: String, val totalDistanceMeters: Double)

data class SimulatedRoutePosition(
    val lat: Double,
    val lng: Double,
    val elevationM: Double?,
    val distanceMeters: Double,
    val gradePct: Double?
)

/** One sampled point of the route's elevation cross-section (distance vs elevation). */
data class SimulatedRouteElevationPoint(val distanceMeters: Double, val elevationM: Double)

/** Rebuild smooth cumulative distances from GPS geometry (the API rounds distances). */
object SimulatedRouteGeometry {
    fun cumulative(points: List<SimulatedRoutePoint>): List<SimulatedRoutePoint> {
        if (points.isEmpty()) return emptyList()
        var meters = 0.0
        val result = ArrayList<SimulatedRoutePoint>(points.size)
        for (index in points.indices) {
            if (index > 0) meters += haversineMeters(points[index - 1], points[index])
            result.add(points[index].copy(distanceMeters = meters))
        }
        return result
    }

    private fun haversineMeters(a: SimulatedRoutePoint, b: SimulatedRoutePoint): Double {
        val earthRadius = 6_371_000.0
        val lat1 = Math.toRadians(a.lat)
        val lat2 = Math.toRadians(b.lat)
        val dLat = lat2 - lat1
        val dLng = Math.toRadians(b.lng - a.lng)
        val h = sin(dLat / 2).let { it * it } + cos(lat1) * cos(lat2) * sin(dLng / 2).let { it * it }
        return 2 * earthRadius * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }
}
