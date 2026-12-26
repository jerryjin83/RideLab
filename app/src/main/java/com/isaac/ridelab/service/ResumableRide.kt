package com.isaac.ridelab.service

/** An ACTIVE database session found after process/service interruption. */
data class ResumableRide(
    val sessionId: Long,
    val startTimeEpochMillis: Long,
    val elapsedMillis: Long,
    val simulatedRouteId: String? = null,
    val simulatedRouteName: String? = null,
)
