package com.isaac.ridelab.analytics

import com.isaac.ridelab.data.model.RideSample
import kotlin.math.abs

/** A power source that can appear in the post-ride comparison. */
enum class PowerSource { TRAINER, EXTERNAL_1, EXTERNAL_2 }

/** Paired instantaneous-power comparison, computed only where both sources have a reading. */
data class PowerMeterComparison(
    val left: PowerSource,
    val right: PowerSource,
    val pairedSamples: Int,
    val leftMeanW: Double,
    val rightMeanW: Double,
    /** Mean of (left - right) over paired samples. */
    val meanDifferenceW: Double,
    val meanAbsoluteDifferenceW: Double,
    val maxAbsoluteDifferenceW: Int,
    val meanDifferencePctOfLeft: Double?,
)

object PowerMeterComparisonCalculator {
    private fun value(sample: RideSample, source: PowerSource): Int? = when (source) {
        PowerSource.TRAINER -> sample.trainerPowerWatts
        PowerSource.EXTERNAL_1 -> sample.externalPowerWatts
        PowerSource.EXTERNAL_2 -> sample.externalPowerWatts2
    }

    private fun compare(samples: List<RideSample>, left: PowerSource, right: PowerSource): PowerMeterComparison? {
        val pairs = samples.mapNotNull { sample ->
            val a = value(sample, left)
            val b = value(sample, right)
            if (a == null || b == null) null else a to b
        }
        if (pairs.isEmpty()) return null
        val leftMean = pairs.sumOf { it.first.toDouble() } / pairs.size
        val rightMean = pairs.sumOf { it.second.toDouble() } / pairs.size
        val meanDiff = pairs.sumOf { (it.first - it.second).toDouble() } / pairs.size
        val meanAbs = pairs.sumOf { abs(it.first - it.second).toDouble() } / pairs.size
        return PowerMeterComparison(
            left = left,
            right = right,
            pairedSamples = pairs.size,
            leftMeanW = leftMean,
            rightMeanW = rightMean,
            meanDifferenceW = meanDiff,
            meanAbsoluteDifferenceW = meanAbs,
            maxAbsoluteDifferenceW = pairs.maxOf { abs(it.first - it.second) },
            meanDifferencePctOfLeft = if (leftMean != 0.0) meanDiff / leftMean * 100.0 else null,
        )
    }

    /**
     * Prefer the two external meters when both have readings. With one external
     * meter, compare it against the trainer's power. Samples missing either side
     * are skipped; a missing source never becomes zero.
     */
    fun calculate(samples: List<RideSample>): PowerMeterComparison? {
        val candidates = listOf(
            PowerSource.EXTERNAL_1 to PowerSource.EXTERNAL_2,
            PowerSource.TRAINER to PowerSource.EXTERNAL_1,
            PowerSource.TRAINER to PowerSource.EXTERNAL_2,
        )
        for ((left, right) in candidates) {
            compare(samples, left, right)?.let { return it }
        }
        return null
    }
}
