package com.isaac.ridelab.analytics

import com.isaac.ridelab.data.model.RideSample
import com.isaac.ridelab.data.model.RideSession
import com.isaac.ridelab.data.model.StoredRideStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VirtualDistanceTest {
    private fun session(
        weight: Double? = 70.0,
        duration: Long = 3000,
        bikeWeightKg: Double? = null,
        tirePressurePsi: Double? = null,
        cdaM2: Double? = null
    ) = RideSession(startTimeEpochMillis = 0, durationMillis = duration,
        status = StoredRideStatus.COMPLETED, bodyWeightKg = weight,
        simulationBikeWeightKg = bikeWeightKg, simulationTirePressurePsi = tirePressurePsi,
        simulationCdaM2 = cdaM2)

    private fun sample(elapsed: Long, watts: Int?) = RideSample(
        sessionId = 1, timestampEpochMillis = elapsed, elapsedMillis = elapsed,
        trainerPowerWatts = watts, cadenceRpm = null, heartRateBpm = null, targetPowerWatts = null)

    private fun trackerAtSpeed(seconds: Int = 30): VirtualDistanceTracker {
        val tracker = VirtualDistanceTracker(70.0)
        tracker.addSample(0, 200)
        for (i in 1..seconds) tracker.addSample(i * 1000L, 200)
        return tracker
    }

    @Test
    fun defaultParametersAndFlatRoadResistancePowerAreConsistent() {
        assertEquals(6.5, VirtualDistanceCalculator.BIKE_MASS_KG, 0.0)
        assertEquals(0.32, VirtualDistanceCalculator.CDA_M2, 0.0)
        assertEquals(0.2227, VirtualDistanceCalculator.LEGACY_CDA_M2, 0.0)
        assertEquals(0.0045, VirtualDistanceCalculator.CRR, 0.0)
        assertNull(VirtualDistanceCalculator.validRiderWeight(null))
        assertNull(VirtualDistanceCalculator.validRiderWeight(5.0))

        val atTenKmh = VirtualDistanceCalculator.requiredPowerWatts(10.0, 70.0)
        assertEquals(
            0.0045 * 76.5 * 9.80665 * 10.0 + 0.5 * 1.225 * 0.32 * 10.0 * 10.0 * 10.0,
            atTenKmh, 0.0001
        )
        assertTrue(VirtualDistanceCalculator.requiredPowerWatts(11.0, 70.0) > atTenKmh)
    }

    @Test
    fun cdaPresetsAndCustomRangeAreValidatedAndChangeAerodynamicDrag() {
        assertEquals(0.40, CdaPreset.NEWBIE.fixedCdaM2!!, 0.0)
        assertEquals(0.32, CdaPreset.EXPERIENCED.fixedCdaM2!!, 0.0)
        assertEquals(0.25, CdaPreset.PRO.fixedCdaM2!!, 0.0)
        assertNull(CdaPreset.CUSTOM.fixedCdaM2)

        assertEquals(0.31, VirtualDistanceCalculator.validCdaM2(0.31)!!, 0.0)
        assertNull(VirtualDistanceCalculator.validCdaM2(0.17))
        assertNull(VirtualDistanceCalculator.validCdaM2(0.61))
        assertNull(VirtualDistanceCalculator.validCdaM2(Double.NaN))

        val slowPosition = VirtualDistanceCalculator.advanceSpeedMps(8.0, 200, 1.0, 70.0,
            cdaM2 = CdaPreset.NEWBIE.fixedCdaM2!!)
        val fastPosition = VirtualDistanceCalculator.advanceSpeedMps(8.0, 200, 1.0, 70.0,
            cdaM2 = CdaPreset.PRO.fixedCdaM2!!)
        assertTrue(fastPosition > slowPosition)
    }

    @Test
    fun simulationSettingsUseTheRideCdaSnapshotAndFallBackToTheDefault() {
        assertEquals(CdaPreset.DEFAULT, CdaPreset.EXPERIENCED)
        assertEquals(VirtualDistanceCalculator.CDA_M2, SimulationRideSettings().cdaM2, 0.0)
        assertEquals(0.36, simulationSettingsFor(session(cdaM2 = 0.36)).cdaM2, 0.0)
        assertEquals(VirtualDistanceCalculator.CDA_M2, simulationSettingsFor(session()).cdaM2, 0.0)
        assertEquals(VirtualDistanceCalculator.CDA_M2,
            simulationSettingsFor(session(cdaM2 = 0.10)).cdaM2, 0.0)
    }

    @Test
    fun moreBikeWeightRaisesResistanceAndSlowsTheSamePower() {
        assertNull(VirtualDistanceCalculator.validBikeWeightKg(3.0))
        assertNull(VirtualDistanceCalculator.validBikeWeightKg(50.0))
        val standardPower = VirtualDistanceCalculator.requiredPowerWatts(10.0, 70.0)
        val heavyPower = VirtualDistanceCalculator.requiredPowerWatts(10.0, 70.0, 0.0, 10.0)
        assertTrue(heavyPower > standardPower)
        val standardSpeed = VirtualDistanceCalculator.advanceSpeedMps(8.0, 200, 1.0, 70.0)
        val heavySpeed = VirtualDistanceCalculator.advanceSpeedMps(8.0, 200, 1.0, 70.0, 0.0, 10.0)
        assertTrue(heavySpeed < standardSpeed)
    }

    @Test
    fun lowerTirePressureRaisesCrrAndReducesSpeedForTheSamePower() {
        assertEquals(VirtualDistanceCalculator.CRR,
            VirtualDistanceCalculator.crrForTirePressurePsi(VirtualDistanceCalculator.DEFAULT_TIRE_PRESSURE_PSI), 1e-9)
        val low = VirtualDistanceCalculator.crrForTirePressurePsi(40.0)
        val high = VirtualDistanceCalculator.crrForTirePressurePsi(140.0)
        assertTrue(low > VirtualDistanceCalculator.CRR)
        assertTrue(high < VirtualDistanceCalculator.CRR)
        val lowSpeed = VirtualDistanceCalculator.advanceSpeedMps(8.0, 200, 1.0, 70.0, 0.0,
            VirtualDistanceCalculator.BIKE_MASS_KG, low)
        val highSpeed = VirtualDistanceCalculator.advanceSpeedMps(8.0, 200, 1.0, 70.0, 0.0,
            VirtualDistanceCalculator.BIKE_MASS_KG, high)
        assertTrue(highSpeed > lowSpeed)
        assertNull(VirtualDistanceCalculator.validTirePressurePsi(39.0))
        assertNull(VirtualDistanceCalculator.validTirePressurePsi(141.0))
    }

    @Test
    fun historyReplayUsesTheRideSpecificSetupSnapshot() {
        val samples = listOf(sample(0, 200), sample(1000, 200), sample(2000, 200))
        val lowPressure = VirtualDistanceCalculator.distanceKm(samples,
            session(tirePressurePsi = 40.0))!!
        val highPressure = VirtualDistanceCalculator.distanceKm(samples,
            session(tirePressurePsi = 140.0))!!
        assertTrue(lowPressure < highPressure)
        val heavyBike = VirtualDistanceCalculator.distanceKm(samples,
            session(bikeWeightKg = 25.0))!!
        val default = VirtualDistanceCalculator.distanceKm(samples, session())!!
        assertTrue(heavyBike < default)
        assertEquals(default, VirtualDistanceCalculator.distanceKm(samples,
            session(tirePressurePsi = 90.0))!!, 1e-9)
    }

    @Test
    fun missingOrOutOfRangeRideSetupFallsBackToTheOriginalDefaults() {
        val missing = simulationSettingsFor(session())
        assertEquals(VirtualDistanceCalculator.BIKE_MASS_KG, missing.bikeWeightKg, 0.0)
        assertEquals(VirtualDistanceCalculator.CRR, missing.crr, 0.0)
        val invalid = simulationSettingsFor(session(bikeWeightKg = 1.0, tirePressurePsi = 999.0))
        assertEquals(VirtualDistanceCalculator.BIKE_MASS_KG, invalid.bikeWeightKg, 0.0)
        assertEquals(VirtualDistanceCalculator.DEFAULT_TIRE_PRESSURE_PSI, invalid.tirePressurePsi, 0.0)
    }

    @Test
    fun trackerStartsFromRestAndAcceleratesUnderPower() {
        val tracker = VirtualDistanceTracker(70.0)
        assertEquals(0.0, tracker.addSample(0, 200), 0.0)
        assertEquals(0.0, tracker.lastSpeedKph!!, 0.0)

        tracker.addSample(1000, 200)
        val speedAfterOneSecond = tracker.lastSpeedKph!!
        assertTrue(speedAfterOneSecond in 5.0..12.0)
        assertTrue(tracker.distanceMeters > 0.0)

        tracker.addSample(2000, 200)
        assertTrue(tracker.lastSpeedKph!! > speedAfterOneSecond)
        assertTrue(tracker.distanceMeters > 0.0)
    }

    @Test
    fun zeroPowerCoastsDownInsteadOfJumpingToZero() {
        val tracker = trackerAtSpeed(30)
        val cruiseKph = tracker.lastSpeedKph!!
        assertTrue(cruiseKph > 25.0)
        val cruiseDistance = tracker.distanceMeters

        // The 0 W sample closes the prior 200 W interval; the following interval
        // uses that 0 W and must decelerate smoothly.
        tracker.addSample(31000, 0)
        val atZeroPower = tracker.lastSpeedKph!!
        assertTrue(atZeroPower >= cruiseKph)
        tracker.addSample(32000, 0)
        val afterOneSecond = tracker.lastSpeedKph!!
        assertTrue(afterOneSecond < atZeroPower)
        assertTrue(afterOneSecond > atZeroPower * 0.8)
        assertTrue(tracker.distanceMeters > cruiseDistance)

        for (i in 2..20) tracker.addSample(32000L + i * 1000L, 0)
        val afterTwentySeconds = tracker.lastSpeedKph!!
        assertTrue(afterTwentySeconds < afterOneSecond)
        assertTrue(afterTwentySeconds > 0.0)
        assertTrue(tracker.distanceMeters > cruiseDistance)
    }

    @Test
    fun coastingThenPedalingSpeedsUpAgain() {
        val tracker = trackerAtSpeed(30)
        tracker.addSample(31000, 0)
        for (i in 1..20) tracker.addSample(31000L + i * 1000L, 0)
        val coastKph = tracker.lastSpeedKph!!

        tracker.addSample(52000, 200)
        tracker.addSample(53000, 200)
        assertTrue(tracker.lastSpeedKph!! > coastKph)
    }

    @Test
    fun uphillSlowsAndDownhillSpeedsUpWithTheSamePower() {
        val flat = VirtualDistanceCalculator.advanceSpeedMps(8.0, 200, 1.0, 70.0, 0.0)
        val uphill = VirtualDistanceCalculator.advanceSpeedMps(8.0, 200, 1.0, 70.0, 6.0)
        val downhill = VirtualDistanceCalculator.advanceSpeedMps(8.0, 200, 1.0, 70.0, -6.0)
        assertTrue(uphill < flat)
        assertTrue(downhill > flat)
        assertTrue(uphill < 8.0)
        assertTrue(downhill > 8.0)
    }

    @Test
    fun zeroPowerDeceleratesFasterUphillAndCanStartOnADescent() {
        val flat = VirtualDistanceCalculator.advanceSpeedMps(8.0, 0, 1.0, 70.0, 0.0)
        val uphill = VirtualDistanceCalculator.advanceSpeedMps(8.0, 0, 1.0, 70.0, 6.0)
        val downhill = VirtualDistanceCalculator.advanceSpeedMps(8.0, 0, 1.0, 70.0, -6.0)
        assertTrue(uphill < flat)
        assertTrue(downhill > flat)
        assertTrue(uphill < 8.0)
        assertTrue(downhill > 8.0)
        // A gradient also accelerates a rider who is stationary with zero power.
        assertTrue(VirtualDistanceCalculator.advanceSpeedMps(0.0, 0, 1.0, 70.0, -5.0) > 0.0)
        assertEquals(0.0, VirtualDistanceCalculator.advanceSpeedMps(0.0, 0, 1.0, 70.0, 0.0), 0.0)
    }

    @Test
    fun descentSpeedIsLimitedByTheRiderBrakingCeiling() {
        val after = VirtualDistanceCalculator.advanceSpeedMps(30.0, 0, 1.0, 70.0, -6.0)
        assertTrue(after <= VirtualDistanceCalculator.MAX_DESCENT_SPEED_MPS + 1e-9)
    }

    @Test
    fun trackerCanReadGradeAtTheCurrentRouteDistance() {
        val flat = VirtualDistanceTracker(70.0)
        val uphill = VirtualDistanceTracker(70.0, gradePctAtDistance = { 6.0 })
        listOf(0L to 200, 1000L to 200, 2000L to 200).forEach { (time, power) ->
            flat.addSample(time, power)
            uphill.addSample(time, power)
        }
        assertTrue(uphill.lastSpeedKph!! < flat.lastSpeedKph!!)
        assertTrue(uphill.distanceMeters < flat.distanceMeters)

        val samples = listOf(sample(0, 200), sample(1000, 200), sample(2000, 200))
        val withGrade = VirtualDistanceCalculator.distanceKm(samples, session()) { 6.0 }!!
        val withoutGrade = VirtualDistanceCalculator.distanceKm(samples, session())!!
        assertTrue(withGrade < withoutGrade)
    }

    @Test
    fun missingPowerAndLargeGapsDoNotInventSpeedOrDistance() {
        val tracker = VirtualDistanceTracker(70.0)
        tracker.addSample(0, 200)
        tracker.addSample(1000, 200)
        val speed = tracker.lastSpeedKph!!
        val distance = tracker.distanceMeters

        // Previous sample had no power: this interval is skipped but speed persists.
        tracker.addSample(2000, null)
        val afterNull = tracker.lastSpeedKph!!
        assertTrue(afterNull >= speed)
        val distanceAtNull = tracker.distanceMeters
        tracker.addSample(3000, 200)
        assertEquals(afterNull, tracker.lastSpeedKph!!, 1e-9)
        assertEquals(distanceAtNull, tracker.distanceMeters, 1e-9)

        // A gap outside 1..1500 ms is skipped; the next valid interval resumes.
        tracker.addSample(5000, 200)
        val afterGap = tracker.lastSpeedKph!!
        tracker.addSample(6000, 200)
        assertTrue(tracker.lastSpeedKph!! > afterGap)
        assertTrue(tracker.distanceMeters > distanceAtNull)
        assertTrue(distance >= 0.0)
    }

    @Test
    fun pauseBoundarySamplePreventsBridgingThePause() {
        val samples = listOf(
            sample(0, 200), sample(1000, 200), sample(1500, null),
            sample(2000, 200), sample(3000, 200)
        )
        val tracker = VirtualDistanceTracker(70.0)
        tracker.addSample(0, 200)
        tracker.addSample(1000, 200)
        val beforePause = tracker.lastSpeedKph!!
        tracker.addSample(1500, null)
        val atPause = tracker.lastSpeedKph!!
        val distanceAtPause = tracker.distanceMeters
        assertTrue(atPause > beforePause)

        // The post-resume sample must not change speed: the previous sample was the
        // null-power pause boundary. The following sample is the first real advance.
        tracker.addSample(2000, 200)
        assertEquals(atPause, tracker.lastSpeedKph!!, 1e-9)
        assertEquals(distanceAtPause, tracker.distanceMeters, 1e-9)
        tracker.addSample(3000, 200)
        assertTrue(tracker.lastSpeedKph!! > atPause)
        assertTrue(tracker.distanceMeters > distanceAtPause)
        assertEquals(
            VirtualDistanceCalculator.distanceKm(samples, session())!!,
            tracker.distanceMeters / 1000.0, 1e-9
        )
    }

    @Test
    fun replayMatchesTheLiveTrackerAndNeedsAWeightSnapshot() {
        val samples = listOf(sample(0, 200), sample(1000, 200), sample(2000, null), sample(3000, 200))
        val km = VirtualDistanceCalculator.distanceKm(samples, session())
        assertNotNull(km)
        val tracker = VirtualDistanceTracker(70.0)
        samples.forEach { tracker.addSample(it.elapsedMillis, it.trainerPowerWatts) }
        assertEquals(tracker.distanceMeters / 1000.0, km!!, 1e-9)
        assertNull(VirtualDistanceCalculator.distanceKm(samples, session(weight = null)))
        assertNull(VirtualDistanceCalculator.distanceKm(emptyList(), session()))
    }

    @Test
    fun rideInsightsCarriesVirtualDistanceAlongsideRecordedDistance() {
        val samples = listOf(sample(0, 200), sample(1000, 200), sample(2000, 200), sample(3000, 200))
        val insight = RideInsightsCalculator.calculate(samples, session())
        assertNotNull(insight.virtualDistanceKm)
        assertTrue(insight.virtualDistanceKm!! > 0.0)
        assertNull(RideInsightsCalculator.calculate(samples, session(weight = null)).virtualDistanceKm)
    }
}
