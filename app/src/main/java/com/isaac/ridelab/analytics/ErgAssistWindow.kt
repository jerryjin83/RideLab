package com.isaac.ridelab.analytics

import com.isaac.ridelab.data.model.LiveRideData
import kotlin.math.sqrt

data class ErgAssistBucket(
    val startSeconds: Int,
    val powerWatts: Double?,
    val cadenceRpm: Double?,
    val heartRateBpm: Double?,
)

/** Summary of the trailing window; all values are derived from live samples only. */
data class ErgWindowSummary(
    val windowStartElapsedMs: Long,
    val windowSeconds: Int,
    val buckets: List<ErgAssistBucket>,
    val trainerAvgWatts: Double,
    val trainerStdWatts: Double,
    val external1AvgWatts: Double?,
    val external2AvgWatts: Double?,
    val cadenceAvgRpm: Double,
    val cadenceMinRpm: Double,
    val cadenceZeroSeconds: Double,
    val heartRateAvgBpm: Double,
    val heartRateMaxBpm: Double,
    val heartRateStartBpm: Double,
    val heartRateEndBpm: Double,
    val powerValidSeconds: Int,
    val cadenceValidSeconds: Int,
    val heartRateValidSeconds: Int,
) {
    val smartWindowValid: Boolean
        get() = powerValidSeconds >= ErgAssistPolicy.SMART_MIN_VALID_SECONDS &&
            heartRateValidSeconds >= ErgAssistPolicy.SMART_MIN_VALID_SECONDS &&
            cadenceValidSeconds >= ErgAssistPolicy.SMART_MIN_CADENCE_SECONDS

    val heartLockWindowValid: Boolean
        get() = heartRateValidSeconds >= ErgAssistPolicy.HEART_LOCK_MIN_HR_SECONDS &&
            cadenceValidSeconds >= ErgAssistPolicy.HEART_LOCK_MIN_CADENCE_SECONDS &&
            cadenceAvgRpm >= ErgAssistPolicy.HEART_LOCK_MIN_CADENCE_RPM
}

/**
 * Bounded in-memory live ring for the assist controller. It receives the same
 * snapshots as recording (1–4 Hz); it never reads or writes Room. Call clear()
 * on pause/loss of continuity so a window never joins separate segments.
 */
class ErgWindowAggregator(private val maxRetainedMs: Long = 70_000L) {
    private data class Sample(
        val elapsedMs: Long,
        val trainerPowerW: Int?,
        val external1W: Int?,
        val external2W: Int?,
        val cadenceRpm: Double?,
        val heartRateBpm: Int?,
    )

    private val samples = ArrayDeque<Sample>()

    fun clear() { samples.clear() }

    fun add(elapsedMs: Long, live: LiveRideData) {
        if (elapsedMs < 0) return
        if (samples.lastOrNull()?.elapsedMs == elapsedMs) samples.removeLast()
        samples.addLast(Sample(
            elapsedMs = elapsedMs,
            trainerPowerW = live.trainerPowerWatts,
            external1W = live.externalPowerWatts,
            external2W = live.externalPowerWatts2,
            cadenceRpm = live.cadenceRpm,
            heartRateBpm = live.heartRateBpm,
        ))
        val cutoff = elapsedMs - maxRetainedMs
        while (samples.isNotEmpty() && samples.first().elapsedMs < cutoff) samples.removeFirst()
    }

    /** Null when a complete requested window has not yet been collected. */
    fun summarize(nowElapsedMs: Long, windowSeconds: Int): ErgWindowSummary? {
        val startMs = maxOf(0L, nowElapsedMs - windowSeconds * 1000L)
        val inWindow = samples.filter { it.elapsedMs in startMs..nowElapsedMs }
        if (inWindow.isEmpty()) return null

        val powerValues = inWindow.mapNotNull { it.trainerPowerW?.toDouble() }
        val hrValues = inWindow.mapNotNull { it.heartRateBpm?.toDouble() }
        val cadenceValues = inWindow.mapNotNull { it.cadenceRpm }
        val external1 = inWindow.mapNotNull { it.external1W?.toDouble() }
        val external2 = inWindow.mapNotNull { it.external2W?.toDouble() }

        val validPowerSeconds = distinctSeconds(inWindow.filter { it.trainerPowerW != null })
        val validCadenceSeconds = distinctSeconds(inWindow.filter { it.cadenceRpm != null })
        val validHrSeconds = distinctSeconds(inWindow.filter { it.heartRateBpm != null })

        val bucketCount = (windowSeconds * 1000 / 5_000).coerceAtLeast(1)
        data class Acc(var power: Double = 0.0, var powerN: Int = 0, var cadence: Double = 0.0,
                       var cadenceN: Int = 0, var hr: Double = 0.0, var hrN: Int = 0)
        val acc = List(bucketCount) { Acc() }
        for (sample in inWindow) {
            val index = ((sample.elapsedMs - startMs) / 5_000L).toInt().coerceIn(0, bucketCount - 1)
            sample.trainerPowerW?.let { acc[index].power += it; acc[index].powerN++ }
            sample.cadenceRpm?.let { acc[index].cadence += it; acc[index].cadenceN++ }
            sample.heartRateBpm?.let { acc[index].hr += it; acc[index].hrN++ }
        }
        val buckets = acc.mapIndexed { index, a ->
            ErgAssistBucket(
                startSeconds = index * 5,
                powerWatts = if (a.powerN > 0) a.power / a.powerN else null,
                cadenceRpm = if (a.cadenceN > 0) a.cadence / a.cadenceN else null,
                heartRateBpm = if (a.hrN > 0) a.hr / a.hrN else null,
            )
        }

        val avgPower = powerValues.average().takeIf { powerValues.isNotEmpty() } ?: 0.0
        val variance = powerValues.sumOf { (it - avgPower) * (it - avgPower) } /
            powerValues.size.coerceAtLeast(1)
        val cadenceZeroMs = inWindow.filter { (it.cadenceRpm ?: 1.0) <= 0.5 && it.cadenceRpm != null }
            .map { it.elapsedMs / 1000L }.distinct().size.toDouble()
        val firstHr = inWindow.firstOrNull { it.heartRateBpm != null }?.heartRateBpm?.toDouble() ?: 0.0
        val lastHr = inWindow.lastOrNull { it.heartRateBpm != null }?.heartRateBpm?.toDouble() ?: 0.0

        return ErgWindowSummary(
            windowStartElapsedMs = startMs,
            windowSeconds = windowSeconds,
            buckets = buckets,
            trainerAvgWatts = avgPower,
            trainerStdWatts = sqrt(variance),
            external1AvgWatts = external1.average().takeIf { external1.isNotEmpty() },
            external2AvgWatts = external2.average().takeIf { external2.isNotEmpty() },
            cadenceAvgRpm = cadenceValues.average().takeIf { cadenceValues.isNotEmpty() } ?: 0.0,
            cadenceMinRpm = cadenceValues.minOrNull() ?: 0.0,
            cadenceZeroSeconds = cadenceZeroMs,
            heartRateAvgBpm = hrValues.average().takeIf { hrValues.isNotEmpty() } ?: 0.0,
            heartRateMaxBpm = hrValues.maxOrNull() ?: 0.0,
            heartRateStartBpm = firstHr,
            heartRateEndBpm = lastHr,
            powerValidSeconds = validPowerSeconds,
            cadenceValidSeconds = validCadenceSeconds,
            heartRateValidSeconds = validHrSeconds,
        )
    }

    private fun distinctSeconds(samples: List<Sample>): Int =
        samples.map { it.elapsedMs / 1000L }.toSet().size
}
