package com.isaac.ridelab.ui.route

import com.isaac.ridelab.cyclingclaw.CyclingClawError
import kotlin.math.floor

internal data class StreetViewRequestKey(val distanceBucket: Int, val headingBucket: Int) {
    fun distanceBucketStart(bucketMeters: Double): Double = distanceBucket * bucketMeters
}

/**
 * Decides when a new Street View image is worth requesting. Distance and heading
 * are bucketed so a 4 Hz sample stream does not become a 4 Hz network stream.
 */
internal class StreetViewRequestGate(
    private val distanceBucketMeters: Double = 100.0,
    private val headingBucketDegrees: Double = 45.0,
    private val minIntervalMs: Long = 8_000L,
    private val noCoverageBackoffMeters: Double = 400.0
) {
    private var lastKey: StreetViewRequestKey? = null
    private var lastRequestAtMs: Long = Long.MIN_VALUE
    private var noCoverageRetryAtDistance: Double = Double.NaN

    fun take(distanceMeters: Double, headingDegrees: Double, nowMs: Long): StreetViewRequestKey? {
        if (!distanceMeters.isFinite() || !headingDegrees.isFinite()) return null
        val retryAt = noCoverageRetryAtDistance
        if (!retryAt.isNaN() && distanceMeters < retryAt) return null
        val key = StreetViewRequestKey(
            distanceBucket = floor(distanceMeters.coerceAtLeast(0.0) / distanceBucketMeters).toInt(),
            headingBucket = headingBucket(headingDegrees)
        )
        if (key == lastKey) return null
        if (lastRequestAtMs != Long.MIN_VALUE && nowMs - lastRequestAtMs < minIntervalMs) return null
        lastKey = key
        lastRequestAtMs = nowMs
        return key
    }

    fun markNoCoverage(distanceMeters: Double) {
        noCoverageRetryAtDistance = distanceMeters + noCoverageBackoffMeters
    }

    /** Let a failed/stale request be retried after the normal minimum interval. */
    fun retryCurrent() {
        lastKey = null
    }

    fun reset() {
        lastKey = null
        lastRequestAtMs = Long.MIN_VALUE
        noCoverageRetryAtDistance = Double.NaN
    }

    private fun headingBucket(headingDegrees: Double): Int {
        val count = (360.0 / headingBucketDegrees).toInt().coerceAtLeast(1)
        val normalized = ((headingDegrees % 360.0) + 360.0) % 360.0
        return (floor((normalized + headingBucketDegrees / 2.0) / headingBucketDegrees).toInt()) % count
    }
}

enum class StreetViewStatus {
    OFF, IDLE, LOADING, READY, NO_COVERAGE, NOT_CONFIGURED, SIGN_IN_REQUIRED, ERROR
}

/** UI snapshot for the single in-memory Street View image. image is never persisted. */
data class StreetViewUiState(
    val status: StreetViewStatus = StreetViewStatus.OFF,
    val image: ByteArray? = null,
    val distanceMeters: Double? = null,
    val panoId: String? = null,
    val provider: String? = null,
    val attribution: String? = null,
    val error: CyclingClawError? = null
)
