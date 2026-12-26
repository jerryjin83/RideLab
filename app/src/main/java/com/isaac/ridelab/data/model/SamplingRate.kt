package com.isaac.ridelab.data.model

/** Bounded recording sample-rate choices: 1 Hz (default) through 4 Hz. */
object SamplingRate {
    const val MIN_HZ = 1
    const val MAX_HZ = 4
    const val DEFAULT_HZ = 1

    fun valid(hz: Int): Boolean = hz in MIN_HZ..MAX_HZ

    /**
     * Next sample boundary after [afterMillis] for a schedule anchored at [startMillis].
     * Uses a rational slot so 3 Hz stays exactly 9 samples per 3 seconds instead of
     * drifting with a truncated 333 ms period. Callers skip missed slots instead of
     * creating catch-up samples.
     */
    fun nextSampleAt(startMillis: Long, afterMillis: Long, hz: Int): Long {
        val rate = hz.coerceIn(MIN_HZ, MAX_HZ)
        val elapsed = (afterMillis - startMillis).coerceAtLeast(0)
        val slot = elapsed * rate / 1_000L + 1L
        return startMillis + (slot * 1_000L + rate - 1L) / rate
    }
}
