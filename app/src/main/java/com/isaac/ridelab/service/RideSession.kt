package com.isaac.ridelab.service

import com.isaac.ridelab.data.model.GattFailure
import com.isaac.ridelab.data.model.SimulatedRouteRef
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class RidePhase { IDLE, STARTING, ACTIVE, PAUSED, STOPPING, ERROR }
enum class RideError { START_FAILED, BLUETOOTH_PERMISSION, NOTIFICATIONS_DISABLED, SERVICE_LOST, RECORDING_FAILED }
data class RideState(val phase: RidePhase = RidePhase.IDLE, val startedAtMs: Long? = null, val error: RideError? = null,
    val sessionId: Long? = null, val pausedAtMs: Long? = null, val pausedDurationMs: Long = 0,
    val virtualDistanceMeters: Double? = null, val virtualSpeedKph: Double? = null,
    val simulatedRoute: SimulatedRouteRef? = null) {
    val ongoing get() = phase == RidePhase.ACTIVE || phase == RidePhase.PAUSED
    fun elapsedMs(nowMs: Long): Long = startedAtMs?.let {
        ((pausedAtMs ?: nowMs) - it - pausedDurationMs).coerceAtLeast(0)
    } ?: 0
    fun recordingClock(nowMs: Long): Long = (startedAtMs ?: nowMs) + elapsedMs(nowMs)
}

/** Lifecycle policy shared by the service and unit tests. No Activity owns this object. */
class RideSession(private val disconnectAll: () -> Unit) {
    private val mutableState = MutableStateFlow(RideState())
    val state = mutableState.asStateFlow()
    private var retainPreview = false
    val keepsConnections get() = retainPreview || state.value.phase in setOf(RidePhase.STARTING, RidePhase.ACTIVE, RidePhase.PAUSED, RidePhase.STOPPING)

    fun begin(): Boolean {
        if (state.value.phase !in setOf(RidePhase.IDLE, RidePhase.ERROR)) return false
        mutableState.value = RideState(RidePhase.STARTING)
        return true
    }

    fun activate(nowMs: Long, sessionId: Long? = null) {
        if (state.value.phase == RidePhase.STARTING) mutableState.value = RideState(RidePhase.ACTIVE, nowMs, sessionId = sessionId)
    }

    /**
     * Rehydrate a previously ACTIVE ride as active without counting the outage
     * as riding time. The old elapsed value becomes the starting point.
     */
    fun restoreInterrupted(
        nowMs: Long,
        sessionId: Long,
        elapsedMillis: Long,
        simulatedRoute: SimulatedRouteRef? = null,
        virtualDistanceMeters: Double? = null,
        virtualSpeedKph: Double? = null,
    ): Boolean {
        if (state.value.phase != RidePhase.STARTING) return false
        val elapsed = elapsedMillis.coerceAtLeast(0)
        mutableState.value = RideState(
            phase = RidePhase.ACTIVE,
            startedAtMs = nowMs - elapsed,
            sessionId = sessionId,
            virtualDistanceMeters = virtualDistanceMeters,
            virtualSpeedKph = virtualSpeedKph,
            simulatedRoute = simulatedRoute,
        )
        return true
    }

    fun pause(nowMs: Long): Boolean {
        if (state.value.phase != RidePhase.ACTIVE) return false
        mutableState.value = state.value.copy(phase = RidePhase.PAUSED, pausedAtMs = nowMs)
        return true
    }

    fun resume(nowMs: Long): Boolean {
        val current = state.value
        if (current.phase != RidePhase.PAUSED) return false
        mutableState.value = current.copy(phase = RidePhase.ACTIVE, pausedAtMs = null,
            pausedDurationMs = current.pausedDurationMs + (nowMs - current.pausedAtMs!!).coerceAtLeast(0))
        return true
    }

    fun beginStop(): Boolean {
        if (state.value.phase !in setOf(RidePhase.STARTING, RidePhase.ACTIVE, RidePhase.PAUSED)) return false
        mutableState.value = state.value.copy(phase = RidePhase.STOPPING)
        return true
    }

    fun uiHidden() { if (!keepsConnections) disconnectAll() }

    fun setSimulatedRoute(route: SimulatedRouteRef?) {
        val current = state.value
        if (current.ongoing) mutableState.value = current.copy(simulatedRoute = route)
    }

    fun updateVirtualDistance(meters: Double?, speedKph: Double? = null) {
        val current = state.value
        if (current.phase == RidePhase.ACTIVE || current.phase == RidePhase.PAUSED) {
            mutableState.value = current.copy(
                virtualDistanceMeters = meters,
                virtualSpeedKph = speedKph
            )
        }
    }

    fun end() {
        retainPreview = true
        mutableState.value = RideState()
    }

    fun releasePreview() { retainPreview = false }

    fun fail(error: RideError) {
        retainPreview = false
        mutableState.value = RideState(RidePhase.ERROR, error = error)
        disconnectAll()
    }
}

/** Backoff schedule for automatic recovery while a ride is ongoing. Resets after success or a new selection. */
class ReconnectBackoff(
    private val delaysMs: LongArray = longArrayOf(3_000, 5_000, 10_000, 20_000, 30_000),
) {
    private var attempts = 0

    fun reset() { attempts = 0 }

    /** Null means no retry for an inactive ride or a non-transient GATT failure. */
    fun nextDelayMs(active: Boolean, failure: GattFailure?): Long? {
        if (!active || failure !in RETRYABLE) return null
        val delay = delaysMs[minOf(attempts, delaysMs.lastIndex)]
        attempts += 1
        return delay
    }

    companion object {
        val RETRYABLE = setOf(
            GattFailure.CONNECTION_LOST, GattFailure.TIMEOUT,
            GattFailure.CONNECT_FAILED, GattFailure.BLUETOOTH_UNAVAILABLE,
        )
    }
}
