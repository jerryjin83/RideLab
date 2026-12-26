package com.isaac.ridelab.ble.ftms

import com.isaac.ridelab.ble.control.ControlOwner
import com.isaac.ridelab.ble.control.ControlStatus
import com.isaac.ridelab.ble.control.TrainerControlPolicy
import com.isaac.ridelab.ble.control.TrainerControlState
import org.junit.Assert.assertTrue
import org.junit.Test

class SimulatedT3ErgTest {
    @Test fun simulatedT3AcceptsArbitraryIntegerCourseTargets() {
        val capabilities = simulatedT3TrainerCapabilities()
        val ready = TrainerControlState(capabilities, ControlStatus.READY)
        assertTrue(capabilities.automaticErg)
        assertTrue(capabilities.indoorSimulation)
        assertTrue(ready.canWorkout)
        // Regression: 128 W (50% FTP) must not be rejected by an artificial 5 W grid.
        assertTrue(TrainerControlPolicy.permits(ready, 128, ControlOwner.WORKOUT, workoutOwnsControl = true))
        assertTrue(TrainerControlPolicy.permits(ready, 129, ControlOwner.WORKOUT, workoutOwnsControl = true))
    }
}
