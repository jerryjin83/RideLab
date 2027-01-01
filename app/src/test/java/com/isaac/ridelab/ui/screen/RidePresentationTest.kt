package com.isaac.ridelab.ui.screen

import com.isaac.ridelab.data.model.ConnectionState
import com.isaac.ridelab.workout.*
import org.junit.Assert.*
import org.junit.Test

class RidePresentationTest {
    @Test fun pendingTargetsStayWithinVerifiedRange() {
        assertEquals(50, adjustedErgTarget(50, -5))
        assertEquals(2000, adjustedErgTarget(2000, 5))
        assertEquals(105, adjustedErgTarget(100, 5))
        assertEquals(95, adjustedErgTarget(100, -5))
    }
    @Test fun connectingIsNotShownAsReadyToStart() {
        for (state in listOf(ConnectionState.DISCONNECTED, ConnectionState.CONNECTING, ConnectionState.DISCOVERING, ConnectionState.FAILED)) assertFalse(state.readyForRide())
        for (state in listOf(ConnectionState.CONNECTED, ConnectionState.SUBSCRIBING, ConnectionState.STREAMING)) assertTrue(state.readyForRide())
    }
    @Test fun eInkWorkoutTargetShowsFivePercentPowerBand() {
        assertEquals(228..252, workoutTargetDisplayRange(240))
        assertEquals(47..53, workoutTargetDisplayRange(50))
    }

    @Test fun eInkWorkoutPowerAxisUsesCourseRangeInsteadOfIntervalMarkers() {
        val axis = workoutPowerAxis(960)!!
        assertEquals(1_000, axis.maxWatts)
        assertEquals(listOf(0, 250, 500, 750, 1_000), axis.tickWatts)
        assertNull(workoutPowerAxis(0))
    }

    @Test fun eInkWorkoutPowerProfileConvertsCourseTargetsToWatts() {
        val definition = WorkoutDefinition(
            id = null,
            steps = listOf(
                WorkoutStep(WorkoutStepType.WORK, 60, WorkoutTarget.FtpPercent(0.5)),
                WorkoutStep(WorkoutStepType.WORK, 60, WorkoutTarget.AbsolutePower(200)),
                WorkoutStep(WorkoutStepType.WORK, 60, WorkoutTarget.Ramp(0.6, 0.8)),
            ),
        )
        val blocks = workoutPowerProfileBlocks(definition, 200)!!
        assertEquals(100f, blocks[0].startIntensity)
        assertEquals(200f, blocks[1].startIntensity)
        assertEquals(120f, blocks[2].startIntensity)
        assertEquals(160f, blocks[2].endIntensity)
        assertNull(workoutPowerProfileBlocks(definition, null))
    }

    @Test fun eInkRideUsesCourseLayoutOnlyWhenWorkoutStateIsActiveOrPaused() {
        assertTrue(isStructuredWorkoutDisplay(WorkoutPhase.ACTIVE, hasDefinition = true))
        assertTrue(isStructuredWorkoutDisplay(WorkoutPhase.PAUSED, hasDefinition = true))
        assertFalse(isStructuredWorkoutDisplay(WorkoutPhase.PREPARING, hasDefinition = true))
        assertFalse(isStructuredWorkoutDisplay(WorkoutPhase.ACTIVE, hasDefinition = false))
        assertFalse(isStructuredWorkoutDisplay(WorkoutPhase.IDLE, hasDefinition = false))
    }
}
