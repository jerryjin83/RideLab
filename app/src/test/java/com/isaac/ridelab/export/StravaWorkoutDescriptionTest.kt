package com.isaac.ridelab.export

import com.isaac.ridelab.ble.fec.ThinkRiderX2MaxProfile
import com.isaac.ridelab.workout.BuiltInWorkouts
import com.isaac.ridelab.workout.WorkoutDefinition
import com.isaac.ridelab.workout.WorkoutId
import com.isaac.ridelab.workout.WorkoutStep
import com.isaac.ridelab.workout.WorkoutStepType
import com.isaac.ridelab.workout.WorkoutTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StravaWorkoutDescriptionTest {
    private val labels = StravaWorkoutLabels(
        header = "Course: %1\$s",
        total = "Total time: %1\$s",
        step = "%1\$d. %2\$s · %3\$s · %4\$s",
        ftpTarget = "%1\$d W (%2\$d%% FTP)",
        wattsTarget = "%1\$d W",
        rampTarget = "%1\$d→%2\$d W (%3\$d%%→%4\$d%% FTP)",
        ftpTargetOnly = "%1\$d%% FTP",
        rampTargetOnly = "%1\$d%%→%2\$d%% FTP",
        freeRide = "Free ride",
        rampAfterPercent = "Then: +%2\$d%% FTP each minute from %1\$d%% FTP; end manually",
        rampAfterFixed = "Then: start at %1\$d W, add %2\$d W every minute; end manually",
        truncated = "…remaining steps omitted",
    )

    private fun format(definition: WorkoutDefinition, ftp: Int? = 255, maxChars: Int = StravaWorkoutDescription.MAX_CHARS) =
        StravaWorkoutDescription.format(
            "Sweet Spot 3x10", definition, ftp, ThinkRiderX2MaxProfile, labels,
            stepTypeLabel = { it.name }, maxChars = maxChars,
        )

    @Test fun includesCourseNameTotalDurationEveryStepAndPowerTarget() {
        val text = format(BuiltInWorkouts.find(WorkoutId.SWEET_SPOT))
        assertEquals(
            listOf(
                "Course: Sweet Spot 3x10",
                "Total time: 55:00",
                "1. WARMUP · 05:00 · 128 W (50% FTP)",
                "2. WARMUP · 05:00 · 166 W (65% FTP)",
                "3. WORK · 10:00 · 230 W (90% FTP)",
                "4. RECOVERY · 05:00 · 140 W (55% FTP)",
                "5. WORK · 10:00 · 230 W (90% FTP)",
                "6. RECOVERY · 05:00 · 140 W (55% FTP)",
                "7. WORK · 10:00 · 230 W (90% FTP)",
                "8. COOLDOWN · 05:00 · 115 W (45% FTP)",
            ).joinToString("\n"),
            text,
        )
    }

    @Test fun describesOpenEndedRampInsteadOfInventingAFixedTotal() {
        val text = format(BuiltInWorkouts.find(WorkoutId.INITIAL_FTP_RAMP))
        assertTrue(text.startsWith("Course: Sweet Spot 3x10\n1. WARMUP · 05:00 · 50 W"))
        assertTrue(text.endsWith("Then: start at 50 W, add 10 W every minute; end manually"))
        assertTrue(!text.contains("Total time"))
    }

    @Test fun includesAbsolutePowerAndFreeRideWithoutAnFtpSnapshot() {
        val definition = WorkoutDefinition(
            id = null, customName = "Custom", steps = listOf(
                WorkoutStep(WorkoutStepType.WORK, 90, WorkoutTarget.AbsolutePower(100)),
                WorkoutStep(WorkoutStepType.FREE_RIDE, 120, WorkoutTarget.FreeRide),
            )
        )
        val text = format(definition, ftp = null)
        assertEquals(
            "Course: Sweet Spot 3x10\nTotal time: 03:30\n" +
                "1. WORK · 01:30 · 100 W\n2. FREE_RIDE · 02:00 · Free ride",
            text,
        )
    }

    @Test fun truncatesAtALineBoundaryAndKeepsTheNotice() {
        val text = format(BuiltInWorkouts.find(WorkoutId.SWEET_SPOT), maxChars = 130)
        assertTrue(text.length <= 130)
        assertTrue(text.endsWith("\n…remaining steps omitted"))
        assertTrue(text.contains("1. WARMUP"))
        assertTrue(!text.contains("8. COOLDOWN"))
    }
}
