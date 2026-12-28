package com.isaac.ridelab.data.repository

import android.content.Context
import com.isaac.ridelab.data.model.DeviceType
import com.isaac.ridelab.data.model.DiscoveredDevice
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Remembers the last successfully connected device for each RideLab role. */
class LastConnectedDeviceStore(context: Context) {
    private val preferences = context.applicationContext
        .getSharedPreferences("last_connected_devices", Context.MODE_PRIVATE)

    fun save(role: String, device: DiscoveredDevice) {
        if (role !in ROLES || device.address.isBlank()) return
        val json = JSONObject()
            .put("name", device.name ?: JSONObject.NULL)
            .put("address", device.address)
            .put("rssi", device.rssi)
            .put("advertisedServices", JSONArray(device.advertisedServices.map(UUID::toString)))
            .put("possibleTypes", JSONArray(device.possibleTypes.map(DeviceType::name)))
        preferences.edit().putString(role, json.toString()).apply()
    }

    fun read(role: String): DiscoveredDevice? {
        if (role !in ROLES) return null
        val raw = preferences.getString(role, null) ?: return null
        return try {
            val json = JSONObject(raw)
            val address = json.optString("address").takeIf { it.isNotBlank() } ?: return null
            val services = json.optJSONArray("advertisedServices").orEmptyStrings()
                .mapNotNull { runCatching { UUID.fromString(it) }.getOrNull() }.toSet()
            val types = json.optJSONArray("possibleTypes").orEmptyStrings()
                .mapNotNull { name -> DeviceType.entries.firstOrNull { it.name == name } }.toSet()
            DiscoveredDevice(
                name = if (json.isNull("name")) null else json.optString("name"),
                address = address,
                rssi = json.optInt("rssi", 0),
                advertisedServices = services,
                possibleTypes = types,
            )
        } catch (_: Exception) {
            null
        }
    }

    /** Explicit user disconnect means "do not automatically reconnect this role". */
    fun clear(role: String) {
        if (role in ROLES) preferences.edit().remove(role).apply()
    }

    private fun JSONArray?.orEmptyStrings(): List<String> {
        if (this == null) return emptyList()
        return buildList {
            for (i in 0 until length()) optString(i).takeIf { it.isNotBlank() }?.let(::add)
        }
    }

    companion object {
        const val TRAINER = "trainer"
        const val HEART_RATE = "heartRate"
        const val POWER_METER_1 = "powerMeter1"
        const val POWER_METER_2 = "powerMeter2"
        val ROLES = setOf(TRAINER, HEART_RATE, POWER_METER_1, POWER_METER_2)
    }
}
