package com.isaac.ridelab.data.model

import com.isaac.ridelab.ble.BleUuids

/**
 * Debug-only device identities for exercising simulated-route rides without BLE
 * hardware. All readings produced for them are synthetic and clearly labelled.
 */
object SimulatedDevices {
    const val T3_ADDRESS = "SIM-CYCPLUS-T3"
    const val HEART_RATE_ADDRESS = "SIM-HEART-RATE"
    const val POWER_METER_1_ADDRESS = "SIM-POWER-METER-1"
    const val POWER_METER_2_ADDRESS = "SIM-POWER-METER-2"
    const val T3_NAME = "CYCPLUS T3（模拟）"
    const val HEART_RATE_NAME = "心率带（模拟）"
    const val POWER_METER_1_NAME = "功率计 1（模拟）"
    const val POWER_METER_2_NAME = "功率计 2（模拟）"

    val t3 = DiscoveredDevice(
        name = T3_NAME,
        address = T3_ADDRESS,
        rssi = -42,
        advertisedServices = setOf(BleUuids.FITNESS_MACHINE),
        possibleTypes = setOf(DeviceType.TRAINER)
    )

    val heartRate = DiscoveredDevice(
        name = HEART_RATE_NAME,
        address = HEART_RATE_ADDRESS,
        rssi = -48,
        advertisedServices = setOf(BleUuids.HEART_RATE),
        possibleTypes = setOf(DeviceType.HEART_RATE_SENSOR)
    )

    val powerMeter1 = DiscoveredDevice(
        name = POWER_METER_1_NAME,
        address = POWER_METER_1_ADDRESS,
        rssi = -45,
        advertisedServices = setOf(BleUuids.CYCLING_POWER),
        possibleTypes = setOf(DeviceType.POWER_METER)
    )

    val powerMeter2 = DiscoveredDevice(
        name = POWER_METER_2_NAME,
        address = POWER_METER_2_ADDRESS,
        rssi = -46,
        advertisedServices = setOf(BleUuids.CYCLING_POWER),
        possibleTypes = setOf(DeviceType.POWER_METER)
    )

    fun forType(type: DeviceType): List<DiscoveredDevice> = when (type) {
        DeviceType.TRAINER -> listOf(t3)
        DeviceType.HEART_RATE_SENSOR -> listOf(heartRate)
        DeviceType.POWER_METER -> listOf(powerMeter1, powerMeter2)
    }

    fun isSimulated(address: String?): Boolean =
        address == T3_ADDRESS || address == HEART_RATE_ADDRESS ||
            address == POWER_METER_1_ADDRESS || address == POWER_METER_2_ADDRESS
}
