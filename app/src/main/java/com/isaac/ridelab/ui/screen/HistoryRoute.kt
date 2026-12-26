package com.isaac.ridelab.ui.screen

import com.isaac.ridelab.data.model.RideSession
import com.isaac.ridelab.data.model.SimulatedRoute

/**
 * Name of the simulated route matched to this ride.
 *
 * New rides carry a name snapshot so the record survives roadbook deletion.
 * Older rows only have the route id and are resolved against the available
 * roadbooks by the history ViewModel.
 */
internal fun simulatedRouteLabel(session: RideSession, routeNames: Map<String, String>): String? {
    val snapshot = session.simulatedRouteName?.takeIf { it.isNotBlank() }
    if (snapshot != null) return snapshot
    val routeId = session.simulatedRouteId?.takeIf { it.isNotBlank() } ?: return null
    return routeNames[routeId]?.takeIf { it.isNotBlank() }
}

/**
 * Route name used in the uploaded activity title. New sessions use their
 * snapshot; legacy sessions use the name resolved from the roadbook loaded
 * for the TCX merge.
 */
internal fun simulatedRouteNameForUpload(session: RideSession, loadedRoute: SimulatedRoute?): String? {
    val names = loadedRoute?.let { mapOf(it.summary.id to it.summary.name) } ?: emptyMap()
    return simulatedRouteLabel(session, names)
}
