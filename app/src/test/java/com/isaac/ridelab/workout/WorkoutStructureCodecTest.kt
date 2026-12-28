package com.isaac.ridelab.workout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkoutStructureCodecTest {
    @Test fun sweetSpotRoundTripPreservesNameStepsAndDurations() {
        val original = BuiltInWorkouts.find(WorkoutId.SWEET_SPOT)
        val snapshot = WorkoutStructureCodec.decode(WorkoutStructureCodec.encode(original, "Sweet Spot 3x10"))
        assertEquals("Sweet Spot 3x10", snapshot?.name)
        assertEquals(original.steps, snapshot?.definition?.steps)
        assertEquals(original.totalDurationSeconds, snapshot?.definition?.totalDurationSeconds)
        assertEquals(original.rampTest, snapshot?.definition?.rampTest)
    }

    @Test fun preservesRampTestAndFixedRampConfiguration() {
        val initial = BuiltInWorkouts.find(WorkoutId.INITIAL_FTP_RAMP)
        val decoded = WorkoutStructureCodec.decode(WorkoutStructureCodec.encode(initial, "Initial FTP"))
        assertEquals(true, decoded?.definition?.rampTest)
        assertEquals(initial.fixedRamp, decoded?.definition?.fixedRamp)
        assertEquals(initial.steps, decoded?.definition?.steps)
    }

    @Test fun rampAndAbsolutePowerTargetsSurviveTheSnapshot() {
        val definition = WorkoutDefinition(
            id = null, customName = "Mixed", steps = listOf(
                WorkoutStep(WorkoutStepType.WARMUP, 60, WorkoutTarget.Ramp(0.5, 0.8)),
                WorkoutStep(WorkoutStepType.WORK, 120, WorkoutTarget.AbsolutePower(200)),
                WorkoutStep(WorkoutStepType.FREE_RIDE, 30, WorkoutTarget.FreeRide),
            )
        )
        val decoded = WorkoutStructureCodec.decode(WorkoutStructureCodec.encode(definition, "Mixed"))
        assertEquals(definition.steps, decoded?.definition?.steps)
        assertTrue(decoded!!.definition.steps[0].target is WorkoutTarget.Ramp)
        assertEquals(200, (decoded.definition.steps[1].target as WorkoutTarget.AbsolutePower).watts)
        assertEquals(WorkoutTarget.FreeRide, decoded.definition.steps[2].target)
    }

    @Test fun malformedOrUnknownSnapshotsFailClosed() {
        assertNull(WorkoutStructureCodec.decode(null))
        assertNull(WorkoutStructureCodec.decode("not json"))
        assertNull(WorkoutStructureCodec.decode("""{"version":999,"name":"x","steps":[]}"""))
        assertNull(WorkoutStructureCodec.decode("""{"version":1,"name":"x","steps":[{"type":"UNKNOWN","seconds":60,"target":{"kind":"free"}}]}"""))
    }
}
