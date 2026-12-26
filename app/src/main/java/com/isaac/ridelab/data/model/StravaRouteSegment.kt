package com.isaac.ridelab.data.model

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Route-derived bounding box sent to CyclingClaw's read-only Strava segment lookup. */
data class StravaSegmentQueryBox(
    val south: Double,
    val west: Double,
    val north: Double,
    val east: Double,
)

/** Top leaderboard entry (KOM) for one Strava segment. */
data class StravaSegmentLeaderboard(
    val segmentId: Long,
    val elapsedTimeSeconds: Int,
    val averageWatts: Double?,
    val athleteName: String?,
)

/** One explorer/starred segment as returned by CyclingClaw, before route projection. */
data class StravaSegmentCandidate(
    val id: Long,
    val name: String,
    val distanceMeters: Double,
    val averageGradePct: Double?,
    val maximumGradePct: Double?,
    val climbCategory: Int?,
    val startLat: Double,
    val startLng: Double,
    val endLat: Double,
    val endLng: Double,
)

/** A Strava segment projected onto the currently simulated roadbook. */
data class StravaRouteSegment(
    val id: Long,
    val name: String,
    val distanceMeters: Double,
    val averageGradePct: Double?,
    val maximumGradePct: Double?,
    val climbCategory: Int?,
    val startDistanceMeters: Double,
    val endDistanceMeters: Double,
    val komElapsedTimeSeconds: Int? = null,
    val komAverageWatts: Double? = null,
    val komAthleteName: String? = null,
)

/** Live comparison against the Strava KOM at the rider's current progress. */
data class StravaSegmentLiveStats(
    val progress: Float,
    val komAverageSpeedKph: Double?,
    val currentSpeedKph: Double?,
    val speedGapKph: Double?,
    /** Positive means the rider is behind the KOM at the same progress. */
    val timeGapSeconds: Double?,
    val currentWkg: Double?,
    /** KOM average watts divided by the rider's weight: an equal-weight equivalent. */
    val komEquivalentWkg: Double?,
    val wkgGap: Double?,
) {
    val hasKomComparison: Boolean get() = timeGapSeconds != null || speedGapKph != null || wkgGap != null
}

/**
 * Match Strava segments to a roadbook by their start/end coordinates.
 *
 * Strava's segment distance can differ slightly from the imported roadbook.
 * Ride progress uses the projected route distances (so the KOM marker and the
 * rider's current position are on the same axis); the Strava distance is kept
 * only as segment metadata.
 */
object StravaRouteSegments {
    const val ON_ROUTE_TOLERANCE_METERS = 150.0
    private const val BASE_CELL_DEGREES = 0.04
    private const val MAX_QUERY_BOXES = 20

    /**
     * Cover the route with small boxes to keep the top-10-per-box Explore
     * response useful. Cell size grows when a long route would exceed the
     * server's query-count budget.
     */
    fun queryBoxes(route: SimulatedRoute, maxBoxes: Int = MAX_QUERY_BOXES): List<StravaSegmentQueryBox> {
        if (route.points.isEmpty()) return emptyList()
        val limit = maxBoxes.coerceIn(1, 24)
        var cell = BASE_CELL_DEGREES
        var boxes = boxesAt(route, cell)
        while (boxes.size > limit && cell < 10.0) {
            cell *= 1.6
            boxes = boxesAt(route, cell)
        }
        return boxes.values.sortedBy { it.south + it.west }.take(limit)
    }

    private fun boxesAt(route: SimulatedRoute, cell: Double): LinkedHashMap<Pair<Int, Int>, StravaSegmentQueryBox> {
        val margin = min(0.01, cell * 0.25)
        val result = LinkedHashMap<Pair<Int, Int>, StravaSegmentQueryBox>()
        for (point in route.points) {
            if (!point.lat.isFinite() || !point.lng.isFinite()) continue
            if (point.lat !in -90.0..90.0 || point.lng !in -180.0..180.0) continue
            val row = floor(point.lat / cell).toInt()
            val column = floor(point.lng / cell).toInt()
            result.getOrPut(row to column) {
                StravaSegmentQueryBox(
                    south = max(-90.0, row * cell - margin),
                    west = max(-180.0, column * cell - margin),
                    north = min(90.0, (row + 1) * cell + margin),
                    east = min(180.0, (column + 1) * cell + margin),
                )
            }
        }
        return result
    }

    /** Project each candidate's start and end to the nearest roadbook point. */
    fun match(route: SimulatedRoute, candidates: List<StravaSegmentCandidate>): List<StravaRouteSegment> {
        if (route.points.size < 2) return emptyList()
        val matched = ArrayList<StravaRouteSegment>()
        val seen = HashSet<Long>()
        for (candidate in candidates.distinctBy { it.id }) {
            if (!seen.add(candidate.id)) continue
            val start = route.nearestRouteDistance(candidate.startLat, candidate.startLng) ?: continue
            val end = route.nearestRouteDistance(candidate.endLat, candidate.endLng) ?: continue
            if (start.distanceApartMeters > ON_ROUTE_TOLERANCE_METERS ||
                end.distanceApartMeters > ON_ROUTE_TOLERANCE_METERS) continue
            // Strava segments are directional: wrong-direction matches must not trigger.
            if (end.routeDistanceMeters <= start.routeDistanceMeters + 1.0) continue
            if (!candidate.distanceMeters.isFinite() || candidate.distanceMeters <= 0.0) continue
            matched.add(
                StravaRouteSegment(
                    id = candidate.id,
                    name = candidate.name,
                    distanceMeters = candidate.distanceMeters,
                    averageGradePct = candidate.averageGradePct,
                    maximumGradePct = candidate.maximumGradePct,
                    climbCategory = candidate.climbCategory,
                    startDistanceMeters = start.routeDistanceMeters,
                    endDistanceMeters = end.routeDistanceMeters,
                )
            )
        }
        return matched.sortedWith(compareBy<StravaRouteSegment> { it.startDistanceMeters }
            .thenByDescending { it.endDistanceMeters })
    }

    /** Segment currently containing the ride's virtual distance. */
    fun active(segments: List<StravaRouteSegment>, distanceMeters: Double?): StravaRouteSegment? {
        if (distanceMeters == null || !distanceMeters.isFinite()) return null
        return segments.filter {
            it.endDistanceMeters > it.startDistanceMeters + 1.0 &&
                distanceMeters >= it.startDistanceMeters && distanceMeters <= it.endDistanceMeters
        }.maxWithOrNull(compareBy<StravaRouteSegment> { it.startDistanceMeters }
            .thenBy { it.endDistanceMeters })
    }

    fun progress(segment: StravaRouteSegment, distanceMeters: Double): Float {
        val span = segment.endDistanceMeters - segment.startDistanceMeters
        if (!span.isFinite() || span <= 0.0) return 0f
        return ((distanceMeters - segment.startDistanceMeters) / span).toFloat().coerceIn(0f, 1f)
    }


    /**
     * Compare the rider with the KOM at the same progress. Strava exposes only
     * the KOM total time and optional average watts (no athlete weight), so the
     * time split assumes an even KOM pace and W/kg uses the rider's weight as
     * an explicitly equal-weight equivalent.
     */
    fun liveStats(
        segment: StravaRouteSegment,
        currentDistanceMeters: Double,
        elapsedInSegmentSeconds: Double?,
        currentSpeedKph: Double?,
        currentPowerWatts: Double?,
        bodyWeightKg: Double?,
    ): StravaSegmentLiveStats {
        val progress = progress(segment, currentDistanceMeters)
        val komTime = segment.komElapsedTimeSeconds?.takeIf { it > 0 }?.toDouble()
        val komSpeed = if (komTime != null && segment.distanceMeters > 0.0) {
            segment.distanceMeters / komTime * 3.6
        } else null
        val speed = currentSpeedKph?.takeIf { it.isFinite() && it >= 0.0 }
        val elapsed = elapsedInSegmentSeconds?.takeIf { it.isFinite() && it >= 0.0 }
        val weight = bodyWeightKg?.takeIf { it.isFinite() && it > 0.0 }
        val power = currentPowerWatts?.takeIf { it.isFinite() && it >= 0.0 }
        val currentWkg = if (power != null && weight != null) power / weight else null
        val komEquivalentWkg = if (weight != null && segment.komAverageWatts != null) {
            segment.komAverageWatts.takeIf { it.isFinite() && it >= 0.0 }?.div(weight)
        } else null
        return StravaSegmentLiveStats(
            progress = progress,
            komAverageSpeedKph = komSpeed,
            currentSpeedKph = speed,
            speedGapKph = if (speed != null && komSpeed != null) speed - komSpeed else null,
            timeGapSeconds = if (elapsed != null && komTime != null) elapsed - komTime * progress else null,
            currentWkg = currentWkg,
            komEquivalentWkg = komEquivalentWkg,
            wkgGap = if (currentWkg != null && komEquivalentWkg != null) currentWkg - komEquivalentWkg else null,
        )
    }

    private data class Nearest(val routeDistanceMeters: Double, val distanceApartMeters: Double)

    private fun SimulatedRoute.nearestRouteDistance(lat: Double, lng: Double): Nearest? {
        val targetLat = lat
        val targetLng = lng
        var best: Nearest? = null
        for (point in points) {
            val apart = haversineMeters(targetLat, targetLng, point.lat, point.lng)
            if (best == null || apart < best.distanceApartMeters) {
                best = Nearest(point.distanceMeters, apart)
            }
        }
        return best
    }

    private fun haversineMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val earthRadius = 6_371_000.0
        val phi1 = Math.toRadians(lat1)
        val phi2 = Math.toRadians(lat2)
        val dPhi = phi2 - phi1
        val dLambda = Math.toRadians(lng2 - lng1)
        val h = sin(dPhi / 2).let { it * it } + cos(phi1) * cos(phi2) * sin(dLambda / 2).let { it * it }
        return 2 * earthRadius * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }
}
