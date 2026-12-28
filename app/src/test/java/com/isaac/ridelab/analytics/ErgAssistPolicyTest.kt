package com.isaac.ridelab.analytics

import com.isaac.ridelab.ble.fec.TrainerErgProfile
import com.isaac.ridelab.data.model.SmartErgIntent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ErgAssistPolicyTest {
    private val profile = TrainerErgProfile(minErgWatts = 50, maxErgWatts = 1500, incrementWatts = 5)

    @Test fun intentRangesAreNonEmptyAndMidpointInside() {
        for (intent in SmartErgIntent.entries) {
            val range = intent.range(250)
            assertTrue(range.first <= range.last)
            assertTrue(intent.midpoint(250) in range.first..range.last)
        }
        assertEquals(140..187, SmartErgIntent.ENDURANCE.range(250))
        assertEquals(220..255, SmartErgIntent.THRESHOLD.range(250))
    }

    @Test fun smartBoundsAlignToTrainerIncrementAndZone() {
        val bounds = ErgAssistPolicy.smartBounds(SmartErgIntent.ENDURANCE, 250, profile)
        assertNotNull(bounds)
        bounds!!
        assertEquals(140, bounds.low) // aligned up to 5
        assertEquals(185, bounds.high) // aligned down to 5
        assertEquals(165, bounds.start) // nearest accepted midpoint
        assertTrue(profile.accepts(bounds.start))
        assertEquals(10, bounds.step) // 5 % FTP, capped at 15, multiple of 5
    }

    @Test fun checkedSmartTargetRejectsJumpsAndOutsideZone() {
        val bounds = ErgAssistPolicy.smartBounds(SmartErgIntent.ENDURANCE, 250, profile)!!
        assertEquals(175, ErgAssistPolicy.checkedSmartTarget(165, 175, bounds, profile))
        assertNull(ErgAssistPolicy.checkedSmartTarget(165, 185, bounds, profile))
        assertNull(ErgAssistPolicy.checkedSmartTarget(165, 210, bounds, profile))
        assertNull(ErgAssistPolicy.checkedSmartTarget(165, 148, bounds, profile))
    }

    @Test fun heartLockUsesTwoBpmDeadbandAndBoundedSteps() {
        val bounds = ErgAssistPolicy.heartLockBounds(150, 250, profile)
        assertEquals(150, ErgAssistPolicy.heartLockNextTarget(137.0, 135, 150, bounds, 10, profile))
        assertEquals(140, ErgAssistPolicy.heartLockNextTarget(142.0, 135, 150, bounds, 10, profile))
        assertEquals(160, ErgAssistPolicy.heartLockNextTarget(127.0, 135, 150, bounds, 10, profile))
        // The requested +10 W is aligned to the 5 W trainer increment.
        assertEquals(160, ErgAssistPolicy.heartLockNextTarget(120.0, 135, 150, bounds, 10, profile))
        assertEquals(263, bounds.last)
    }

    @Test fun heartLockBoundsKeepStartingTargetAndCeiling() {
        assertEquals(50..300, ErgAssistPolicy.heartLockBounds(300, 250, profile))
        assertEquals(50..263, ErgAssistPolicy.heartLockBounds(150, 250, profile))
        assertEquals(50..200, ErgAssistPolicy.heartLockBounds(150, null, profile))
    }

    @Test fun heartLockAlignsToCoarseTrainerIncrementWithoutOvershoot() {
        val coarse = TrainerErgProfile(minErgWatts = 50, maxErgWatts = 500, incrementWatts = 10)
        assertEquals(10, ErgAssistPolicy.heartLockStep(250, coarse))
        assertEquals(150, ErgAssistPolicy.heartLockNextTarget(137.0, 135, 150, 50..500, 7, coarse))
    }
}
