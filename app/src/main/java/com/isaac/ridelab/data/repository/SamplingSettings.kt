package com.isaac.ridelab.data.repository

import android.content.Context
import com.isaac.ridelab.data.model.SamplingRate

/** User preference for how often the recording loop writes samples (1–4 Hz). */
class SamplingSettings(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("recording_settings", Context.MODE_PRIVATE)

    fun readHz(): Int = preferences.getInt(KEY, SamplingRate.DEFAULT_HZ)
        .takeIf(SamplingRate::valid) ?: SamplingRate.DEFAULT_HZ

    fun saveHz(hz: Int) {
        require(SamplingRate.valid(hz)) { "Sampling rate must be ${SamplingRate.MIN_HZ}..${SamplingRate.MAX_HZ} Hz" }
        preferences.edit().putInt(KEY, hz).apply()
    }

    private companion object { const val KEY = "sampling_hz" }
}
