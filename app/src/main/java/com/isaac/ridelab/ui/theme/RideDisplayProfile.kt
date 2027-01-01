package com.isaac.ridelab.ui.theme

import androidx.compose.runtime.staticCompositionLocalOf
import java.util.Locale

/**
 * Presentation-only device profile. E-Ink S4 needs a monochrome, motion-free
 * surface and the narrow 4.3-inch layout. Business/BLE code must not depend on
 * this type. The profile defaults on for an identified XTEINK S4 and can be
 * explicitly overridden from Settings; screen width alone never enables it.
 */
data class RideDisplayProfile(
    val isEInk: Boolean = false,
) {
    val motionEnabled: Boolean get() = !isEInk
    val chartsEnabled: Boolean get() = !isEInk
}

object RideDisplayProfileDetector {
    /** Match the manufacturer and S4 model/device only when both identify XTEINK. */
    fun isXteinkS4(manufacturer: String, model: String, device: String): Boolean {
        val maker = manufacturer.lowercase(Locale.ROOT)
        val modelAndDevice = "${model.lowercase(Locale.ROOT)} ${device.lowercase(Locale.ROOT)}"
        return ("xteink" in maker || "阅星瞳" in manufacturer || "阅星曈" in manufacturer) &&
            ("s4" in modelAndDevice)
    }

    fun profile(
        manufacturer: String,
        model: String,
        device: String,
        inkEdition: Boolean = false,
    ): RideDisplayProfile = RideDisplayProfile(
        isEInk = inkEdition || isXteinkS4(manufacturer, model, device),
    )
}

val LocalRideDisplayProfile = staticCompositionLocalOf { RideDisplayProfile() }
