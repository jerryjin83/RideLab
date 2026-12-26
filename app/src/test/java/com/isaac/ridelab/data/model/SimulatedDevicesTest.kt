package com.isaac.ridelab.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SimulatedDevicesTest {
    @Test fun simulatedDevicesAreClearlyLabelledAndTyped() {
        assertTrue(SimulatedDevices.t3.name!!.contains("模拟"))
        assertTrue(SimulatedDevices.heartRate.name!!.contains("模拟"))
        assertEquals(setOf(DeviceType.TRAINER), SimulatedDevices.t3.possibleTypes)
        assertEquals(setOf(DeviceType.HEART_RATE_SENSOR), SimulatedDevices.heartRate.possibleTypes)
        assertTrue(SimulatedDevices.isSimulated(SimulatedDevices.T3_ADDRESS))
        assertTrue(SimulatedDevices.isSimulated(SimulatedDevices.HEART_RATE_ADDRESS))
        assertTrue(SimulatedDevices.isSimulated(SimulatedDevices.POWER_METER_1_ADDRESS))
        assertTrue(SimulatedDevices.isSimulated(SimulatedDevices.POWER_METER_2_ADDRESS))
        assertFalse(SimulatedDevices.isSimulated("AA:BB:CC:DD:EE:FF"))
        val meters = SimulatedDevices.forType(DeviceType.POWER_METER)
        assertEquals(2, meters.size)
        assertTrue(meters.all { DeviceType.POWER_METER in it.possibleTypes })
        assertTrue(meters.all { it.name!!.contains("模拟") })
    }
}
