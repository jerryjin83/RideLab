package com.isaac.ridelab.ui.screen

import com.isaac.ridelab.ble.fec.FecProtocol
import com.isaac.ridelab.data.model.DeviceType
import com.isaac.ridelab.data.model.DiscoveredDevice
import java.util.Locale

/** Presentation filtering only. Preserve the exact scan objects for connection dispatch. */
internal fun pickerDevices(devices: List<DiscoveredDevice>, role: DeviceType, showUnknown: Boolean = false): List<DiscoveredDevice> {
    fun included(device: DiscoveredDevice): Boolean {
        val trainer = DeviceType.TRAINER in device.possibleTypes || FecProtocol.SERVICE in device.advertisedServices
        val power = DeviceType.POWER_METER in device.possibleTypes
        val hr = DeviceType.HEART_RATE_SENSOR in device.possibleTypes
        return when {
            role == DeviceType.TRAINER && trainer -> true
            role == DeviceType.TRAINER && power -> true // CPS-only trainer advertisements remain selectable.
            role == DeviceType.HEART_RATE_SENSOR && hr -> true
            role == DeviceType.POWER_METER && power -> true
            showUnknown && !trainer && !power && !hr -> true
            else -> false
        }
    }
    return devices.filter(::included)
        // Deliberately exclude RSSI and changing capability ranks: advertising
        // strength changes every packet and must not make rows jump under the
        // user's finger. Keep a fixed alphabetical order for compatible and
        // optional-unknown rows alike, breaking ties by address.
        .sortedWith(compareBy<DiscoveredDevice> { it.name.isNullOrBlank() }
            .thenBy { it.name.orEmpty().lowercase(Locale.ROOT) }
            .thenBy { it.name.orEmpty() }
            .thenBy { it.address })
}
