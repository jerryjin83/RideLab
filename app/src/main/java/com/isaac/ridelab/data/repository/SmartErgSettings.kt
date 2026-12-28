package com.isaac.ridelab.data.repository

import android.content.Context
import com.isaac.ridelab.data.model.SmartErgIntent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Last-used free-ride assistance choices. Runtime enablement is never persisted. */
class SmartErgSettings(context: Context) {
    private val preferences = context.getSharedPreferences("smart_erg_settings", Context.MODE_PRIVATE)

    suspend fun lastIntent(): SmartErgIntent? = withContext(Dispatchers.IO) {
        preferences.getString("intent", null)?.let { name ->
            SmartErgIntent.entries.firstOrNull { it.name == name }
        }
    }

    suspend fun saveIntent(intent: SmartErgIntent?) = withContext(Dispatchers.IO) {
        val editor = preferences.edit()
        if (intent == null) editor.remove("intent") else editor.putString("intent", intent.name)
        check(editor.commit())
    }

    suspend fun lastTargetHeartRate(): Int? = withContext(Dispatchers.IO) {
        preferences.getInt("target_hr", 0).takeIf { it in 60..220 }
    }

    suspend fun saveTargetHeartRate(bpm: Int?) = withContext(Dispatchers.IO) {
        val editor = preferences.edit()
        if (bpm == null) editor.remove("target_hr") else editor.putInt("target_hr", bpm)
        check(editor.commit())
    }

    /** Read-only copy of CyclingClaw profile.max_heart_rate; used for local safety guards. */
    suspend fun maxHeartRate(): Int? = withContext(Dispatchers.IO) {
        preferences.getInt("max_hr", 0).takeIf { it in 80..230 }
    }

    suspend fun saveMaxHeartRate(bpm: Int?) = withContext(Dispatchers.IO) {
        val editor = preferences.edit()
        if (bpm == null) editor.remove("max_hr") else editor.putInt("max_hr", bpm)
        check(editor.commit())
    }
}
