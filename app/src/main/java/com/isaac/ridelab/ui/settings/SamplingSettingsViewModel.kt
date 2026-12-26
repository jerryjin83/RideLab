package com.isaac.ridelab.ui.settings

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.isaac.ridelab.RideLabApplication
import com.isaac.ridelab.data.model.SamplingRate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Persisted recording preference; the service reads the same store for every next slot. */
class SamplingSettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val settings = (application as RideLabApplication).samplingSettings
    private val mutableHz = MutableStateFlow(settings.readHz())
    val samplingHz = mutableHz.asStateFlow()

    fun select(hz: Int) {
        if (!SamplingRate.valid(hz)) return
        settings.saveHz(hz)
        mutableHz.value = settings.readHz()
    }
}
