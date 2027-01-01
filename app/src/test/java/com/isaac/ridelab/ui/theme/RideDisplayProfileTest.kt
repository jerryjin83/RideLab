package com.isaac.ridelab.ui.theme

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RideDisplayProfileTest {
    @Test
    fun xteinkS4UsesInkAndCompactPresentation() {
        val profile = RideDisplayProfileDetector.profile(
            manufacturer = "XTEINK",
            model = "S4",
            device = "Xteink_S4",
        )

        assertTrue(profile.isEInk)
        assertFalse(profile.motionEnabled)
        assertFalse(profile.chartsEnabled)
    }

    @Test
    fun regularWidePhoneKeepsStandardPresentation() {
        val profile = RideDisplayProfileDetector.profile(
            manufacturer = "OPPO",
            model = "PLP120",
            device = "OP5D3D",
        )

        assertFalse(profile.isEInk)
        assertTrue(profile.motionEnabled)
        assertTrue(profile.chartsEnabled)
    }

    @Test
    fun regularPhoneNeverUsesInkOptimisations() {
        val profile = RideDisplayProfileDetector.profile("Google", "Pixel", "pixel")

        assertFalse(profile.isEInk)
        assertTrue(profile.motionEnabled)
        assertTrue(profile.chartsEnabled)
    }

    @Test
    fun inkEditionUsesInkPresentationEvenWithoutRecognizedHardwareName() {
        val profile = RideDisplayProfileDetector.profile(
            manufacturer = "Unknown",
            model = "Reader",
            device = "reader",
            inkEdition = true,
        )

        assertTrue(profile.isEInk)
        assertFalse(profile.motionEnabled)
    }

    @Test
    fun similarNamesFromOtherDevicesDoNotEnableInkMode() {
        assertFalse(RideDisplayProfileDetector.isXteinkS4("OtherBrand", "S4", "s4"))
        assertFalse(RideDisplayProfileDetector.isXteinkS4("XTEINK", "X4", "x4"))
        assertFalse(RideDisplayProfileDetector.isXteinkS4("", "", ""))
    }

    @Test
    fun xteinkBrandAndS4ModelMatchingIsCaseInsensitiveAndLocaleSafe() {
        assertTrue(RideDisplayProfileDetector.isXteinkS4("xteink", "s4", "s4"))
        assertTrue(RideDisplayProfileDetector.isXteinkS4("阅星瞳", "S4", "s4"))
    }
}
