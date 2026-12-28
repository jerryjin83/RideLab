package com.isaac.ridelab.service

import com.isaac.ridelab.data.model.GattFailure
import com.isaac.ridelab.data.model.SimulatedRouteRef
import org.junit.Assert.*
import org.junit.Test

class RideSessionTest {
    @Test fun startPromotesExistingConnectionsWithoutDisconnecting() {
        var disconnects = 0
        val session = RideSession { disconnects++ }
        assertTrue(session.begin())
        assertEquals(RidePhase.STARTING, session.state.value.phase)
        assertFalse(session.begin())
        session.activate(1000)
        assertEquals(RidePhase.ACTIVE, session.state.value.phase)
        assertFalse(session.begin())
        session.activate(5000)
        assertEquals(1000L, session.state.value.startedAtMs)
        assertEquals(0, disconnects)
    }

    @Test fun homeLockRotationUnbindAndViewModelClearCannotDisconnectActiveRide() {
        var disconnects = 0
        val session = RideSession { disconnects++ }
        session.begin()
        session.uiHidden() // Also protect the brief FGS promotion window.
        session.activate(1000)
        repeat(10) { session.uiHidden() }
        assertEquals(0, disconnects)
        assertEquals(RidePhase.ACTIVE, session.state.value.phase)
    }

    @Test fun previewConnectionsCloseWhenUiDisappears() {
        var disconnects = 0
        RideSession { disconnects++ }.uiHidden()
        assertEquals(1, disconnects)
    }

    @Test fun elapsedIncludesTwentyFiveMinutesWithoutAnyUiTicks() {
        val session = RideSession {}
        session.begin(); session.activate(1000)
        session.uiHidden()
        assertEquals(25 * 60 * 1000L, session.state.value.elapsedMs(1000 + 25 * 60 * 1000L))
        assertEquals(0, session.state.value.elapsedMs(999))
    }

    @Test fun explicitEndRetainsConnectionsAndResetsTimer() {
        lateinit var session: RideSession
        var disconnects = 0
        session = RideSession {
            assertEquals(RidePhase.STOPPING, session.state.value.phase)
            assertTrue(session.keepsConnections) // STOPPING preserves BLE until storage finalization.
            disconnects++
        }
        session.begin(); session.activate(1000); session.end()
        assertEquals(0, disconnects)
        assertEquals(RidePhase.IDLE, session.state.value.phase)
        assertNull(session.state.value.startedAtMs)
        session.uiHidden()
        assertEquals(0, disconnects)
        assertTrue(session.begin())
    }

    @Test fun startupFailurePublishesTypedErrorAndClosesConnections() {
        var disconnects = 0
        val session = RideSession { disconnects++ }
        session.begin(); session.fail(RideError.START_FAILED)
        assertEquals(RidePhase.ERROR, session.state.value.phase)
        assertEquals(RideError.START_FAILED, session.state.value.error)
        assertFalse(session.keepsConnections)
        assertEquals(1, disconnects)
        session.activate(1000)
        assertEquals(RidePhase.ERROR, session.state.value.phase)
        assertTrue(session.begin())
    }

    @Test fun recoveryRetriesUseBackoffAndResetAfterSuccess() {
        val backoff = ReconnectBackoff()
        assertEquals(3_000L, backoff.nextDelayMs(true, GattFailure.CONNECTION_LOST))
        assertEquals(5_000L, backoff.nextDelayMs(true, GattFailure.CONNECT_FAILED))
        assertEquals(10_000L, backoff.nextDelayMs(true, GattFailure.TIMEOUT))
        assertEquals(20_000L, backoff.nextDelayMs(true, GattFailure.BLUETOOTH_UNAVAILABLE))
        assertEquals(30_000L, backoff.nextDelayMs(true, GattFailure.CONNECTION_LOST))
        assertEquals(30_000L, backoff.nextDelayMs(true, GattFailure.CONNECTION_LOST))
        backoff.reset()
        assertEquals(3_000L, backoff.nextDelayMs(true, GattFailure.TIMEOUT))
    }

    @Test fun inactiveAndNonRetryableFailuresDoNotScheduleRetry() {
        val backoff = ReconnectBackoff()
        assertNull(backoff.nextDelayMs(false, GattFailure.CONNECTION_LOST))
        assertNull(backoff.nextDelayMs(true, GattFailure.PERMISSION_REQUIRED))
        assertNull(backoff.nextDelayMs(true, GattFailure.CCCD_MISSING))
        assertNull(backoff.nextDelayMs(true, null))
        assertEquals(3_000L, backoff.nextDelayMs(true, GattFailure.CONNECTION_LOST))
    }

    @Test fun trainerAndHeartRateRetryBackoffsAreIndependent() {
        val trainer = ReconnectBackoff()
        val heartRate = ReconnectBackoff()
        assertEquals(3_000L, trainer.nextDelayMs(true, GattFailure.CONNECTION_LOST))
        assertEquals(5_000L, trainer.nextDelayMs(true, GattFailure.CONNECTION_LOST))
        assertEquals(3_000L, heartRate.nextDelayMs(true, GattFailure.CONNECTION_LOST))
    }

    @Test fun stoppingRetainsConnectionsAndSessionIdUntilFinalSampleCommits() {
        var disconnects = 0
        val session = RideSession { disconnects++ }
        session.begin(); session.activate(100, 42)
        assertTrue(session.beginStop())
        assertFalse(session.beginStop())
        assertFalse(session.begin())
        session.uiHidden()
        assertEquals(0, disconnects)
        assertEquals(42L, session.state.value.sessionId)
        session.end()
        assertEquals(0, disconnects)
    }

    @Test fun simulatedRouteContextSurvivesPauseAndClearsWithTheSession() {
        val session = RideSession {}
        session.begin(); session.activate(1000, 42)
        val route = SimulatedRouteRef("r1", "Route", 10_000.0)
        session.setSimulatedRoute(route)
        assertEquals(route, session.state.value.simulatedRoute)
        session.pause(2000)
        assertEquals(route, session.state.value.simulatedRoute)
        session.resume(3000)
        assertEquals(route, session.state.value.simulatedRoute)
        session.end()
        assertNull(session.state.value.simulatedRoute)
    }

    @Test fun pauseFreezesClockAndPreservesConnectionsAcrossBackgroundAndResume() {
        var disconnects = 0
        val session = RideSession { disconnects++ }
        session.begin(); session.activate(1000, 42)
        assertTrue(session.pause(11_000))
        assertFalse(session.pause(12_000))
        assertFalse(session.begin())
        session.uiHidden()
        assertEquals(10_000L, session.state.value.elapsedMs(311_000))
        assertEquals(11_000L, session.state.value.recordingClock(311_000))
        assertTrue(session.resume(311_000))
        assertFalse(session.resume(312_000))
        assertEquals(11_000L, session.state.value.elapsedMs(312_000))
        assertEquals(42L, session.state.value.sessionId)
        assertEquals(0, disconnects)
        assertTrue(session.pause(313_000))
        assertTrue(session.beginStop())
        assertEquals(12_000L, session.state.value.elapsedMs(999_000))
        session.end(); session.uiHidden()
        assertEquals(0, disconnects)
        session.releasePreview(); session.uiHidden()
        assertEquals(1, disconnects)
    }
    @Test fun restoredInterruptedRideContinuesClockWithoutCountingOutage() {
        val session = RideSession {}
        assertTrue(session.begin())
        val route = SimulatedRouteRef("r1", "Route", 10_000.0)
        assertTrue(session.restoreInterrupted(1_000, 42, 500, route, 250.0, 18.0))
        assertEquals(RidePhase.ACTIVE, session.state.value.phase)
        assertEquals(42L, session.state.value.sessionId)
        assertEquals(500L, session.state.value.elapsedMs(1_000))
        assertEquals(route, session.state.value.simulatedRoute)
        assertEquals(250.0, session.state.value.virtualDistanceMeters!!, 0.0)
        session.pause(2_000)
        session.resume(6_000)
        assertEquals(1_500L, session.state.value.elapsedMs(6_000))
        assertEquals(2_500L, session.state.value.elapsedMs(7_000))
    }

    @Test fun restoreInterruptedRequiresTheStartingTransition() {
        val session = RideSession {}
        assertFalse(session.restoreInterrupted(1_000, 42, 500))
        session.begin(); session.activate(1_000, 45)
        assertFalse(session.restoreInterrupted(1_000, 42, 500))
        assertEquals(45L, session.state.value.sessionId)
    }

}
