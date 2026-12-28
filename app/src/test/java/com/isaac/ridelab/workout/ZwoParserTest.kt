package com.isaac.ridelab.workout

import com.isaac.ridelab.ble.fec.ThinkRiderX2MaxProfile
import com.isaac.ridelab.data.repository.WorkoutImportResult
import com.isaac.ridelab.data.repository.WorkoutRepository
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.nio.file.Files

class ZwoParserTest {
    private val sampleZwo = """
        <?xml version="1.0" encoding="UTF-8"?>
        <workout_file>
            <author>Zwift Coach</author>
            <name>SST Short</name>
            <description>Sweet spot intervals with cues and cadence targets.</description>
            <sportType>bike</sportType>
            <tags>
                <tag name="SST"/>
                <tag name="Intervals"/>
            </tags>
            <workout>
                <Warmup Duration="300" PowerLow="0.45" PowerHigh="0.75" Cadence="85">
                    <textevent timeoffset="10" message="Easy spin to warm up" />
                </Warmup>
                <SteadyState Duration="600" Power="0.88" Cadence="90">
                    <textevent timeoffset="0" message="Settle into sweet spot" />
                    <textevent timeoffset="300" message="Halfway there!" />
                </SteadyState>
                <IntervalsT Repeat="2" OnDuration="60" OffDuration="30" OnPower="1.10" OffPower="0.55" Cadence="100" CadenceResting="80">
                    <textevent timeoffset="15" message="Push hard!" />
                    <textevent timeoffset="70" message="Spin easy and recover" />
                    <textevent timeoffset="100" message="Second interval!" />
                </IntervalsT>
                <FreeRide Duration="120" FlatRoad="1" />
                <Cooldown Duration="180" PowerLow="0.40" PowerHigh="0.65" Cadence="80" />
            </workout>
        </workout_file>
    """.trimIndent()

    @Test
    fun parsesAllCommonZwoSegmentsCuesAndCadence() {
        val result = ZwoParser.parse(sampleZwo.toByteArray(), key = "zwo:test-1")
        assertTrue(result is ZwoParseResult.Success)
        val def = (result as ZwoParseResult.Success).definition

        assertEquals("SST Short", def.customName)
        assertEquals("Zwift Coach", def.author)
        assertEquals(WorkoutSource.IMPORTED_ZWO, def.source)
        assertEquals(listOf("SST", "Intervals"), def.tags)
        assertNull(def.id)
        assertTrue(def.requiresFtp)

        // 1 warmup + 1 steady + 4 expanded intervals + 1 freeride + 1 cooldown = 8 steps
        assertEquals(8, def.steps.size)
        assertEquals(300 + 600 + 2 * 90 + 120 + 180, def.totalDurationSeconds)

        // Warmup ramp + cue
        val warmup = def.steps[0]
        assertEquals(WorkoutStepType.WARMUP, warmup.type)
        assertEquals(WorkoutTarget.Ramp(0.45, 0.75), warmup.target)
        assertEquals(85, warmup.targetCadence)
        assertEquals(listOf(WorkoutCue(10, "Easy spin to warm up")), warmup.cues)

        // IntervalsT expansion & relative cue assignment
        val int1On = def.steps[2]
        val int1Off = def.steps[3]
        val int2On = def.steps[4]
        assertEquals(WorkoutStepType.WORK, int1On.type)
        assertEquals(100, int1On.targetCadence)
        assertEquals(listOf(WorkoutCue(15, "Push hard!")), int1On.cues)

        assertEquals(WorkoutStepType.RECOVERY, int1Off.type)
        assertEquals(80, int1Off.targetCadence)
        assertEquals(listOf(WorkoutCue(10, "Spin easy and recover")), int1Off.cues)

        assertEquals(WorkoutStepType.WORK, int2On.type)
        assertEquals(listOf(WorkoutCue(10, "Second interval!")), int2On.cues)

        // FreeRide
        assertEquals(WorkoutTarget.FreeRide, def.steps[6].target)

        // Cooldown always slopes downward even if PowerLow < PowerHigh in XML
        val cooldown = def.steps[7]
        assertEquals(WorkoutStepType.COOLDOWN, cooldown.type)
        assertEquals(WorkoutTarget.Ramp(0.65, 0.40), cooldown.target)
        assertNotNull(def.estimatedTss(200))
    }

    @Test
    fun rejectsDoctypeAndExternalEntitiesBeforeExpansion() {
        val xxe = """
            <?xml version="1.0"?>
            <!DOCTYPE workout_file [<!ENTITY xxe SYSTEM "file:///etc/hosts">]>
            <workout_file>
                <name>&xxe;</name>
                <sportType>bike</sportType>
                <workout><SteadyState Duration="60" Power="0.5" /></workout>
            </workout_file>
        """.trimIndent()
        val result = ZwoParser.parse(xxe.toByteArray(), key = "zwo:xxe")
        assertEquals(ZwoParseResult.Failure(ZwoParseError.INVALID_XML), result)
    }

    @Test
    fun rejectsUnsupportedSportAndOutOfBoundsPower() {
        val runXml = """
            <workout_file>
                <sportType>run</sportType>
                <workout><SteadyState Duration="300" Power="0.8" /></workout>
            </workout_file>
        """.trimIndent()
        assertEquals(
            ZwoParseResult.Failure(ZwoParseError.UNSUPPORTED_SPORT),
            ZwoParser.parse(runXml.toByteArray(), key = "zwo:run")
        )

        val dangerousPowerXml = """
            <workout_file>
                <workout><SteadyState Duration="300" Power="9.5" /></workout>
            </workout_file>
        """.trimIndent()
        assertEquals(
            ZwoParseResult.Failure(ZwoParseError.INVALID_POWER),
            ZwoParser.parse(dangerousPowerXml.toByteArray(), key = "zwo:bad-power")
        )

        assertEquals(
            ZwoParseResult.Failure(ZwoParseError.INVALID_XML),
            ZwoParser.parse("not xml".toByteArray(), key = "zwo:bad")
        )
    }

    @Test
    fun controllerExposesActiveCueWindowAndTargetCadence() {
        val parsed = (ZwoParser.parse(sampleZwo.toByteArray(), key = "zwo:run-1") as ZwoParseResult.Success).definition
        val sent = mutableListOf<Int>()
        val controller = WorkoutController(ThinkRiderX2MaxProfile) { sent.add(it); true }
        assertTrue(controller.prepare(parsed))
        assertTrue(controller.start(ftpSnapshot = 200, now = 0L, origin = 0L))

        // At t=0s: warmup cadence 85, cue starts at 10s
        assertEquals(85, controller.state.value.targetCadence)
        assertNull(controller.state.value.activeCue)

        // At t=10s: cue becomes visible
        controller.tick(10_000L)
        assertEquals("Easy spin to warm up", controller.state.value.activeCue?.message)

        // At t=25s (past 12s window): cue auto-hides
        controller.tick(25_000L)
        assertNull(controller.state.value.activeCue)

        // At t=300s: transitions to SteadyState (0.88 * 200 = 176W, cadence 90, immediate cue)
        controller.tick(300_000L)
        assertEquals(176, controller.state.value.targetWatts)
        assertEquals(90, controller.state.value.targetCadence)
        assertEquals("Settle into sweet spot", controller.state.value.activeCue?.message)
    }

    @Test
    fun repositoryImportsPersistsReloadsAndDeletesZwoWorkouts() {
        val dir = Files.createTempDirectory("ridelab_zwo_test").toFile()
        try {
            val repo = WorkoutRepository(dir)
            val initialCount = repo.workouts.value.size
            assertEquals(BuiltInWorkouts.all.size, initialCount)

            val importResult = repo.importZwo(ByteArrayInputStream(sampleZwo.toByteArray()), "sst_short.zwo")
            assertTrue(importResult is WorkoutImportResult.Imported)
            val imported = (importResult as WorkoutImportResult.Imported).definition
            assertEquals(initialCount + 1, repo.workouts.value.size)
            assertNotNull(repo.find(imported.key))

            // Reload from disk in a fresh repository instance
            val reloaded = WorkoutRepository(dir)
            assertEquals(initialCount + 1, reloaded.workouts.value.size)
            assertEquals("SST Short", reloaded.find(imported.key)?.customName)

            // Built-in workouts cannot be deleted; imported workouts can
            assertFalse(reloaded.deleteImported(BuiltInWorkouts.keyOf(WorkoutId.RECOVERY_30)))
            assertTrue(reloaded.deleteImported(imported.key))
            assertEquals(initialCount, reloaded.workouts.value.size)
            assertNull(reloaded.find(imported.key))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun repositoryKeepsCyclingClawSourceAcrossReloadAndAllowsDelete() {
        val dir = Files.createTempDirectory("ridelab_cyclingclaw_test").toFile()
        try {
            val repo = WorkoutRepository(dir)
            val importResult = repo.importZwo(
                ByteArrayInputStream(sampleZwo.toByteArray()),
                "sst_short.zwo",
                WorkoutSource.CYCLINGCLAW
            )
            assertTrue(importResult is WorkoutImportResult.Imported)
            val definition = (importResult as WorkoutImportResult.Imported).definition
            assertEquals(WorkoutSource.CYCLINGCLAW, definition.source)
            assertTrue(definition.key.startsWith("zwo:cyclingclaw_"))

            // Source survives a cold reload and an imported CyclingClaw course can be deleted.
            val reloaded = WorkoutRepository(dir)
            assertEquals(WorkoutSource.CYCLINGCLAW, reloaded.find(definition.key)?.source)
            assertTrue(reloaded.deleteImported(definition.key))
            assertNull(reloaded.find(definition.key))
            assertEquals(BuiltInWorkouts.all.size, reloaded.workouts.value.size)

            // A normal .zwo import keeps the non-CyclingClaw source.
            val local = repo.importZwo(ByteArrayInputStream(sampleZwo.toByteArray()), "local.zwo")
            assertEquals(
                WorkoutSource.IMPORTED_ZWO,
                (local as WorkoutImportResult.Imported).definition.source
            )
        } finally {
            dir.deleteRecursively()
        }
    }
    @Test
    fun calendarWorkoutIsEphemeralAndKeyedByEvent() {
        val dir = Files.createTempDirectory("ridelab_calendar_test").toFile()
        try {
            val repo = WorkoutRepository(dir)
            val builtInCount = BuiltInWorkouts.all.size
            val imported = repo.importCalendarWorkout(
                ByteArrayInputStream(sampleZwo.toByteArray()), "Today SST", "evt-1"
            )
            assertTrue(imported is WorkoutImportResult.Imported)
            val definition = (imported as WorkoutImportResult.Imported).definition
            assertEquals("calendar:evt-1", definition.key)
            assertEquals(WorkoutSource.CYCLINGCLAW, definition.source)
            assertEquals(definition, repo.find(definition.key))
            assertEquals("evt-1", repo.calendarEventIdFor(definition.key))
            // It can be started by key but never appears in the persistent library.
            assertEquals(builtInCount, repo.workouts.value.size)
            assertTrue(repo.workouts.value.none { it.key == definition.key })

            // A cold repository reload has only the persistent files (not the ephemeral course).
            assertNull(WorkoutRepository(dir).find(definition.key))
            repo.clearCalendarWorkout(definition.key)
            assertNull(repo.find(definition.key))
        } finally {
            dir.deleteRecursively()
        }
    }

}
