package com.isaac.ridelab.analytics

import com.isaac.ridelab.data.model.LiveRideData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ErgWindowAggregatorTest {
    private fun sample(
        power: Int? = 150,
        cadence: Double? = 85.0,
        heartRate: Int? = 140,
        external1: Int? = null,
        external2: Int? = null,
    ) = LiveRideData(
        trainerPowerWatts = power,
        cadenceRpm = cadence,
        heartRateBpm = heartRate,
        externalPowerWatts = external1,
        externalPowerWatts2 = external2,
    )

    @Test fun buildsTwelveBucketsAndAggregatesSixtySeconds() {
        val agg = ErgWindowAggregator()
        for (second in 0 until 60) agg.add(second * 1000L, sample())
        val sum = agg.summarize(60_000L, 60)
        assertNotNull(sum)
        sum!!
        assertTrue(sum.smartWindowValid)
        assertEquals(12, sum.buckets.size)
        assertEquals(150.0, sum.trainerAvgWatts, 0.001)
        assertEquals(140.0, sum.heartRateAvgBpm, 0.001)
        assertEquals(60, sum.powerValidSeconds)
        assertEquals(60, sum.heartRateValidSeconds)
    }

    @Test fun invalidHeartRateCoverageRejectsSmartWindow() {
        val agg = ErgWindowAggregator()
        for (second in 0 until 60) agg.add(second * 1000L, sample(heartRate = if (second < 10) null else 140))
        val sum = agg.summarize(60_000L, 60)!!
        assertEquals(50, sum.heartRateValidSeconds)
        assertFalse(sum.smartWindowValid)
    }

    @Test fun externalPowerMetersStaySeparateFromTrainerPower() {
        val agg = ErgWindowAggregator()
        for (second in 0 until 60) agg.add(second * 1000L, sample(external1 = 170, external2 = 180))
        val sum = agg.summarize(60_000L, 60)!!
        assertEquals(150.0, sum.trainerAvgWatts, 0.001)
        assertEquals(170.0, sum.external1AvgWatts!!, 0.001)
        assertEquals(180.0, sum.external2AvgWatts!!, 0.001)
    }

    @Test fun fifteenSecondHeartLockWindowNeedsValidHeartRateAndCadence() {
        val agg = ErgWindowAggregator()
        for (second in 0 until 15) agg.add(second * 1000L, sample(cadence = 50.0))
        val sum = agg.summarize(15_000L, 15)!!
        assertTrue(sum.heartLockWindowValid)
        assertEquals(15, sum.windowSeconds)
        assertEquals(3, sum.buckets.size)
        assertTrue(sum.heartRateValidSeconds >= 12)

        val lowCadence = ErgWindowAggregator()
        for (second in 0 until 15) lowCadence.add(second * 1000L, sample(cadence = 30.0))
        assertFalse(lowCadence.summarize(15_000L, 15)!!.heartLockWindowValid)
    }

    @Test fun fourHertzSamplesDoNotOvercountValidSeconds() {
        val agg = ErgWindowAggregator()
        for (second in 0 until 60) {
            for (quarter in 0 until 4) agg.add(second * 1000L + quarter * 250L, sample())
        }
        val sum = agg.summarize(60_000L, 60)!!
        assertEquals(60, sum.powerValidSeconds)
    }

    @Test fun clearDropsSamplesAcrossPause() {
        val agg = ErgWindowAggregator()
        for (second in 0 until 30) agg.add(second * 1000L, sample())
        agg.clear()
        for (second in 30 until 90) agg.add(second * 1000L, sample())
        val sum = agg.summarize(90_000L, 60)!!
        assertEquals(60, sum.powerValidSeconds)
    }
}
