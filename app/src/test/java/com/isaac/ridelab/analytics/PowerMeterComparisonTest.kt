package com.isaac.ridelab.analytics

import com.isaac.ridelab.data.model.RideSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PowerMeterComparisonTest {
    private fun sample(elapsed: Long, trainer: Int?, external: Int?, second: Int?) = RideSample(
        sessionId = 1, timestampEpochMillis = elapsed, elapsedMillis = elapsed,
        trainerPowerWatts = trainer, cadenceRpm = null, heartRateBpm = null, targetPowerWatts = null,
        externalPowerWatts = external, externalPowerWatts2 = second,
    )

    @Test fun twoExternalMetersAreComparedWithMeanSignedAndAbsoluteDifference() {
        val result = PowerMeterComparisonCalculator.calculate(listOf(
            sample(0, 200, 198, 201),
            sample(1000, 210, 207, 210),
            sample(2000, 220, 218, 220),
        ))!!
        assertEquals(PowerSource.EXTERNAL_1, result.left)
        assertEquals(PowerSource.EXTERNAL_2, result.right)
        assertEquals(3, result.pairedSamples)
        assertEquals(207.666, result.leftMeanW, 0.01)
        assertEquals(210.333, result.rightMeanW, 0.01)
        assertEquals(-2.667, result.meanDifferenceW, 0.01)
        assertEquals(2.667, result.meanAbsoluteDifferenceW, 0.01)
        assertEquals(3, result.maxAbsoluteDifferenceW)
    }

    @Test fun oneExternalMeterIsComparedAgainstTrainerPower() {
        val result = PowerMeterComparisonCalculator.calculate(listOf(
            sample(0, 200, 197, null),
            sample(1000, 210, 208, null),
        ))!!
        assertEquals(PowerSource.TRAINER, result.left)
        assertEquals(PowerSource.EXTERNAL_1, result.right)
        assertEquals(2, result.pairedSamples)
        assertEquals(2.5, result.meanDifferenceW, 0.01)
    }

    @Test fun pairsRequireBothReadingsAndNeverUseZeroForMissingData() {
        val result = PowerMeterComparisonCalculator.calculate(listOf(
            sample(0, 200, 190, null),
            sample(1000, 210, null, null),
            sample(2000, null, 200, null),
        ))!!
        assertEquals(1, result.pairedSamples)
        assertEquals(10.0, result.meanDifferenceW, 0.01)
        assertNull(PowerMeterComparisonCalculator.calculate(listOf(sample(0, 200, null, null))))
    }
}
