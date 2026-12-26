package com.isaac.ridelab.data.repository

import android.content.Context
import com.isaac.ridelab.analytics.CdaPreset
import com.isaac.ridelab.analytics.SimulationRideSettings
import com.isaac.ridelab.analytics.VirtualDistanceCalculator

/** Saved simulated-route setup. It is never applied to ordinary rides. */
class SimulationSetupSettings(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("simulation_setup", Context.MODE_PRIVATE)

    fun readCdaPreset(): CdaPreset =
        preferences.getString(CDA_PRESET_KEY, null)
            ?.let { stored -> CdaPreset.entries.firstOrNull { it.name == stored } }
            ?: CdaPreset.DEFAULT

    fun readCustomCdaM2(): Double? =
        VirtualDistanceCalculator.validCdaM2(
            preferences.getString(CUSTOM_CDA_KEY, null)?.toDoubleOrNull()
        )

    fun read(): SimulationRideSettings {
        val preset = readCdaPreset()
        val cdaM2 = preset.fixedCdaM2 ?: readCustomCdaM2() ?: VirtualDistanceCalculator.CDA_M2
        return SimulationRideSettings(
            bikeWeightKg = VirtualDistanceCalculator.validBikeWeightKg(
                preferences.getString(BIKE_WEIGHT_KEY, null)?.toDoubleOrNull()
            ) ?: VirtualDistanceCalculator.BIKE_MASS_KG,
            tirePressurePsi = VirtualDistanceCalculator.validTirePressurePsi(
                preferences.getString(TIRE_PRESSURE_KEY, null)?.toDoubleOrNull()
            ) ?: VirtualDistanceCalculator.DEFAULT_TIRE_PRESSURE_PSI,
            cdaM2 = cdaM2,
        )
    }

    fun saveBikeWeightKg(kg: Double) {
        require(VirtualDistanceCalculator.validBikeWeightKg(kg) != null)
        preferences.edit().putString(BIKE_WEIGHT_KEY, kg.toString()).apply()
    }

    fun saveTirePressurePsi(psi: Double) {
        require(VirtualDistanceCalculator.validTirePressurePsi(psi) != null)
        preferences.edit().putString(TIRE_PRESSURE_KEY, psi.toString()).apply()
    }

    fun saveCdaPreset(preset: CdaPreset) {
        preferences.edit().putString(CDA_PRESET_KEY, preset.name).apply()
    }

    fun saveCustomCdaM2(cdaM2: Double) {
        require(VirtualDistanceCalculator.validCdaM2(cdaM2) != null)
        preferences.edit().putString(CUSTOM_CDA_KEY, cdaM2.toString()).apply()
    }

    fun isStreetViewEnabled(): Boolean = preferences.getBoolean(STREET_VIEW_KEY, false)

    fun saveStreetViewEnabled(enabled: Boolean) {
        preferences.edit().putBoolean(STREET_VIEW_KEY, enabled).apply()
    }

    private companion object {
        const val BIKE_WEIGHT_KEY = "bike_weight_kg"
        const val TIRE_PRESSURE_KEY = "tire_pressure_psi"
        const val CDA_PRESET_KEY = "cda_preset"
        const val CUSTOM_CDA_KEY = "custom_cda_m2"
        const val STREET_VIEW_KEY = "street_view_enabled"
    }
}
