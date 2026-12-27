package com.isaac.ridelab.ui.shared

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.Locale

/**
 * ColorOS freezes third-party UIDs through OplusHansManager a few seconds after
 * they leave the foreground, even while a connectedDevice foreground service
 * holds a partial wake lock. Battery-optimization exemption ("allow background
 * activity" / "unrestricted") prevents that freeze. These helpers only guide
 * the user to the OS-owned switch; an app cannot grant it silently.
 */
object BackgroundRecordingProtection {
    fun isOplusDevice(): Boolean {
        val maker = Build.MANUFACTURER.orEmpty().lowercase(Locale.ROOT)
        val brand = Build.BRAND.orEmpty().lowercase(Locale.ROOT)
        return listOf(maker, brand).any {
            it.contains("oppo") || it.contains("oneplus") || it.contains("realme")
        }
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java)
            .isIgnoringBatteryOptimizations(context.packageName)

    @SuppressLint("BatteryLife")
    fun requestExemption(context: Context): Boolean {
        val appContext = context.applicationContext
        val packageUri = Uri.parse("package:${appContext.packageName}")
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val candidates = listOf(
            direct,
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        for (intent in candidates) {
            try {
                appContext.startActivity(intent)
                return true
            } catch (_: ActivityNotFoundException) {
                // Try the next OS screen; vendor builds sometimes omit one.
            } catch (_: SecurityException) {
                // The direct request screen can be blocked; the app-details fallback works.
            }
        }
        return false
    }
}

@Composable
fun rememberBatteryOptimizationExemption(): Boolean {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var exempt by remember(context) {
        mutableStateOf(BackgroundRecordingProtection.isIgnoringBatteryOptimizations(context))
    }
    DisposableEffect(owner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                exempt = BackgroundRecordingProtection.isIgnoringBatteryOptimizations(context)
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return exempt
}
