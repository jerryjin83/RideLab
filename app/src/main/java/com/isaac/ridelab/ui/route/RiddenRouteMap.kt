package com.isaac.ridelab.ui.route

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.isaac.ridelab.R
import com.isaac.ridelab.data.model.SimulatedRoute
import com.isaac.ridelab.data.model.SimulatedRoutePoint
import com.isaac.ridelab.ui.theme.RideLabCard

/**
 * Clip the route to the distance actually covered by this ride. The history
 * map only shows the ridden prefix (plus an interpolated end point), while the
 * live route screen keeps using the full roadbook.
 */
internal fun riddenRoutePortion(route: SimulatedRoute, distanceMeters: Double?): SimulatedRoute? {
    if (distanceMeters == null || !distanceMeters.isFinite() || distanceMeters <= 0.0) return null
    val total = route.totalDistanceMeters
    if (!total.isFinite() || total <= 0.0 || route.points.size < 2) return null
    val target = distanceMeters.coerceAtMost(total)
    if (target >= total) return route

    val points = ArrayList<SimulatedRoutePoint>()
    for (point in route.points) {
        if (point.distanceMeters >= target) break
        points.add(point)
    }
    val end = route.positionAt(target) ?: return null
    points.add(SimulatedRoutePoint(
        lat = end.lat,
        lng = end.lng,
        elevationM = end.elevationM,
        distanceMeters = target,
        gradePct = end.gradePct,
    ))
    if (points.size < 2) return null
    return route.copy(points = points)
}

/** History-detail map: only the part of the simulated route already ridden. */
@Composable
internal fun SimulatedHistoryRouteMap(
    route: SimulatedRoute,
    riddenDistanceMeters: Double?,
    loadTile: (Int, Int, Int) -> ByteArray?,
    modifier: Modifier = Modifier,
) {
    val portion = remember(route, riddenDistanceMeters) {
        riddenRoutePortion(route, riddenDistanceMeters)
    }
    RideLabCard(modifier.fillMaxWidth()) {
        Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)) {
            Text(
                stringResource(R.string.history_ridden_route_map_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                route.summary.name,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (portion == null) {
                Text(
                    stringResource(R.string.history_ridden_route_unavailable),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Box(Modifier.fillMaxWidth().height(230.dp)) {
                    SimulatedRouteMap(
                        route = portion,
                        position = portion.positionAt(portion.totalDistanceMeters),
                        loadTile = loadTile,
                        modifier = Modifier.fillMaxSize(),
                        interactive = false,
                    )
                }
                val totalMeters = route.totalDistanceMeters.coerceAtLeast(0.0)
                val riddenMeters = riddenDistanceMeters!!.coerceIn(0.0, totalMeters)
                val progress = if (totalMeters > 0.0) (riddenMeters / totalMeters * 100.0)
                    .toInt().coerceIn(0, 100) else 0
                Text(
                    stringResource(R.string.simulated_route_progress, progress) + " · " +
                        stringResource(
                            R.string.history_ridden_route_progress,
                            riddenMeters / 1000.0,
                            totalMeters / 1000.0,
                        ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    stringResource(R.string.simulated_route_map_attribution),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
