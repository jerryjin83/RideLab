package com.isaac.ridelab.service

/**
 * Live power/widgets are useful while the user is looking at the phone. With the
 * screen off the foreground chronometer still ticks, so thundering the notification
 * and home-screen widgets at 1 Hz only burns CPU. Recording cadence is unaffected.
 */
internal fun liveNotificationIntervalMs(isInteractive: Boolean): Long =
    if (isInteractive) 1_000L else 10_000L
