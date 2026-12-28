package com.isaac.ridelab.analytics

import com.isaac.ridelab.ble.fec.TrainerErgProfile
import com.isaac.ridelab.data.model.SmartErgIntent
import kotlin.math.abs
import kotlin.math.roundToInt

/** Pure, deterministic limits shared by the service and unit tests. */
object ErgAssistPolicy {
    const val SMART_WINDOW_SECONDS = 60
    const val HEART_LOCK_WINDOW_SECONDS = 15
    const val HEART_LOCK_MIN_CADENCE_RPM = 40.0
    const val HEART_LOCK_BAND_BPM = 2.0
    const val HEART_LOCK_COOLDOWN_MS = 30_000L
    const val HEART_LOCK_STEP_CAP_W = 15
    const val HEART_LOCK_MINUTES_WINDOW_MS = 60_000L
    const val SMART_MIN_VALID_SECONDS = 54
    const val SMART_MIN_CADENCE_SECONDS = 30
    const val HEART_LOCK_MIN_HR_SECONDS = 12
    const val HEART_LOCK_MIN_CADENCE_SECONDS = 10
    const val MAX_HR_UPWARD_GUARD_FRACTION = 0.92
    const val MAX_HR_STOP_FRACTION = 0.97

    fun smartMaxStep(ftp: Int, profile: TrainerErgProfile? = null): Int {
        val byFtp = (ftp * 0.05).roundToInt().coerceIn(5, 15)
        val increment = profile?.incrementWatts?.coerceAtLeast(1) ?: 1
        // The physical increment can make a requested step impossible; round down
        // to a whole number of increments but never silently exceed the cap.
        val aligned = (byFtp / increment) * increment
        return if (aligned > 0) aligned else increment
    }

    fun heartLockStep(ftp: Int?, profile: TrainerErgProfile? = null): Int {
        val raw = if (ftp != null && ftp > 0) (ftp * 0.03).roundToInt().coerceIn(5, 15) else 5
        val increment = profile?.incrementWatts?.coerceAtLeast(1) ?: 1
        val aligned = (raw / increment) * increment
        return if (aligned > 0) aligned else increment
    }

    fun alignDown(watts: Int, profile: TrainerErgProfile): Int {
        val step = profile.incrementWatts.coerceAtLeast(1)
        val clamped = profile.clamp(watts)
        return profile.minErgWatts + ((clamped - profile.minErgWatts) / step) * step
    }

    fun alignUp(watts: Int, profile: TrainerErgProfile): Int {
        val step = profile.incrementWatts.coerceAtLeast(1)
        val clamped = profile.clamp(watts)
        val aligned = alignDown(clamped, profile)
        return if (aligned == clamped) clamped else (aligned + step).coerceAtMost(profile.maxErgWatts)
    }

    data class SmartBounds(val low: Int, val high: Int, val start: Int, val step: Int)

    /** Zone ∩ trainer range, inclusive, aligned to what the trainer accepts. */
    fun smartBounds(intent: SmartErgIntent, ftp: Int, profile: TrainerErgProfile): SmartBounds? {
        val zone = intent.range(ftp)
        val low = maxOf(zone.first, profile.minErgWatts)
        val high = minOf(zone.last, profile.maxErgWatts)
        if (low > high) return null
        val first = alignUp(low, profile).takeIf { it <= high } ?: return null
        val last = alignDown(high, profile).takeIf { it >= low } ?: return null
        if (first > last) return null
        val midpoint = ((first + last) / 2.0).roundToInt()
        val start = if (profile.accepts(midpoint)) midpoint
        else alignUp(midpoint, profile).takeIf { it <= last } ?: alignDown(midpoint, profile)
        return SmartBounds(first, last, start.coerceIn(first, last), smartMaxStep(ftp, profile))
    }

    /**
     * Validate an advice target against local limits. Returns null to mean
     * "hold" for any malformed or out-of-policy answer.
     */
    fun checkedSmartTarget(
        current: Int,
        suggested: Int,
        bounds: SmartBounds,
        profile: TrainerErgProfile,
    ): Int? {
        if (suggested !in bounds.low..bounds.high) return null
        if (abs(suggested - current) > bounds.step) return null
        val accepted = if (profile.accepts(suggested)) suggested else alignDown(suggested, profile)
        if (accepted !in bounds.low..bounds.high) return null
        if (!profile.accepts(accepted)) return null
        return accepted
    }

    fun heartLockBounds(
        startTarget: Int,
        ftp: Int?,
        profile: TrainerErgProfile,
    ): IntRange {
        val low = maxOf(profile.minErgWatts, 30)
        val ceiling = if (ftp != null) (ftp * 1.05).roundToInt() else startTarget + 50
        // Include the user's starting manual target so a high starting target
        // cannot cause a large first correction outside the step limit.
        val high = minOf(profile.maxErgWatts, maxOf(startTarget, ceiling))
        return low..high
    }

    /** Smallest deterministic HR-lock ERG step. Returns current on hold. */
    fun heartLockNextTarget(
        avgHeartRateBpm: Double,
        targetHeartRateBpm: Int,
        currentTarget: Int,
        bounds: IntRange,
        step: Int,
        profile: TrainerErgProfile,
    ): Int {
        val delta = avgHeartRateBpm - targetHeartRateBpm
        val desired = when {
            delta > HEART_LOCK_BAND_BPM -> currentTarget - step
            delta < -HEART_LOCK_BAND_BPM -> currentTarget + step
            else -> currentTarget
        }
        val clamped = desired.coerceIn(maxOf(bounds.first, profile.minErgWatts),
            minOf(bounds.last, profile.maxErgWatts))
        if (clamped == currentTarget) return currentTarget
        return alignDown(clamped, profile).takeIf { it != currentTarget && it in bounds } ?: currentTarget
    }

    fun smartDifference(current: Int, target: Int): Int = target - current
}
