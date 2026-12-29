package com.isaac.ridelab.service

import org.junit.Assert.assertEquals
import org.junit.Test

class RideNotificationCadenceTest {
    @Test
    fun liveNotificationUsesOneSecondCadenceWhileScreenIsOn() {
        assertEquals(1_000L, liveNotificationIntervalMs(isInteractive = true))
    }

    @Test
    fun liveNotificationBacksOffWhileScreenIsOff() {
        assertEquals(10_000L, liveNotificationIntervalMs(isInteractive = false))
    }
}
