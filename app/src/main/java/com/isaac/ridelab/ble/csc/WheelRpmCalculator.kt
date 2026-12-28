package com.isaac.ridelab.ble.csc

import com.isaac.ridelab.data.model.TimedMetric

/**
 * Converts successive CSC wheel-revolution counters into wheel RPM.
 * CSC event time wraps every 64 s (16-bit, 1/1024 s); a longer gap or counter reset
 * starts a new baseline. Speed is intentionally not derived because RideLab has no
 * wheel-circumference configuration for this trainer.
 */
class WheelRpmCalculator {
    private var previous: CscWheelRevolutionData? = null
    private var previousAtMs = 0L
    private var latest: TimedMetric<Double>? = null

    fun reset() { previous = null; latest = null }

    fun update(wheel: CscWheelRevolutionData, nowMs: Long): TimedMetric<Double>? {
        val old = previous
        if (old == null || nowMs - previousAtMs >= 64_000 || nowMs < previousAtMs) {
            previous = wheel
            previousAtMs = nowMs
            latest = null
            return null
        }
        if (wheel == old) return latest // Do not refresh the age of an unchanged reading.
        previous = wheel
        previousAtMs = nowMs
        val turns = wheel.revolutions - old.revolutions
        val ticks = (wheel.lastEventTime1024 - old.lastEventTime1024) and 0xffff
        val rpm = if (turns > 0 && ticks > 0) turns * 60.0 * 1024.0 / ticks else null
        // A wheel counter is uint32 and must not wrap; reject impossible/negative deltas.
        latest = if (rpm != null && rpm > 0 && rpm <= 3_000) TimedMetric(rpm, nowMs) else null
        return latest
    }
}
