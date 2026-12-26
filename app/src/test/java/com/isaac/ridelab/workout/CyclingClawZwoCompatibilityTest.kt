package com.isaac.ridelab.workout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Golden sample produced by CyclingClaw's `.zwo` export endpoint. */
class CyclingClawZwoCompatibilityTest {
    private val sample = """
        <?xml version="1.0" encoding="UTF-8"?>
        <workout_file>
          <author>CyclingClaw</author>
          <name>CyclingClaw 阈值间歇</name>
          <description>Warmup
        - 10m ramp 45-70% 85rpm
        
        Main Set
        4x
        - 3m 115% 95rpm
        - 2m 50% 80rpm
        
        Cooldown
        - 8m ramp 65-45%</description>
          <sportType>bike</sportType>
          <tags>
            <tag name="CyclingClaw" />
          </tags>
          <workout>
            <Warmup Duration="600" PowerLow="0.45" PowerHigh="0.7" Cadence="85" />
            <SteadyState Duration="180" Power="1.15" Cadence="95" />
            <SteadyState Duration="120" Power="0.5" Cadence="80" />
            <SteadyState Duration="180" Power="1.15" Cadence="95" />
            <SteadyState Duration="120" Power="0.5" Cadence="80" />
            <SteadyState Duration="180" Power="1.15" Cadence="95" />
            <SteadyState Duration="120" Power="0.5" Cadence="80" />
            <SteadyState Duration="180" Power="1.15" Cadence="95" />
            <SteadyState Duration="120" Power="0.5" Cadence="80" />
            <Cooldown Duration="480" PowerLow="0.65" PowerHigh="0.45" />
          </workout>
        </workout_file>
    """.trimIndent()

    @Test
    fun importsCyclingClawExportedWorkout() {
        val result = ZwoParser.parse(sample.toByteArray(), key = "zwo:cyclingclaw-golden")
        assertTrue(result is ZwoParseResult.Success)
        val definition = (result as ZwoParseResult.Success).definition

        assertEquals("CyclingClaw 阈值间歇", definition.customName)
        assertEquals("CyclingClaw", definition.author)
        assertEquals(listOf("CyclingClaw"), definition.tags)
        assertEquals(10, definition.steps.size)
        assertEquals(2280, definition.totalDurationSeconds)

        val warmup = definition.steps.first()
        assertEquals(WorkoutStepType.WARMUP, warmup.type)
        assertEquals(WorkoutTarget.Ramp(0.45, 0.70), warmup.target)
        assertEquals(85, warmup.targetCadence)

        val interval = definition.steps[1]
        assertEquals(WorkoutStepType.WORK, interval.type)
        assertEquals(WorkoutTarget.FtpPercent(1.15), interval.target)
        assertEquals(95, interval.targetCadence)

        val cooldown = definition.steps.last()
        assertEquals(WorkoutStepType.COOLDOWN, cooldown.type)
        assertEquals(WorkoutTarget.Ramp(0.65, 0.45), cooldown.target)

        assertNotNull(definition.estimatedTss(250))
    }
}
