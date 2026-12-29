package com.isaac.ridelab.ble

import android.Manifest
import android.os.Build

/** Runtime + manifest permission choices shared by scanning and the Activity. */
object BluetoothPermissionPolicy {
    fun runtimePermissions(sdkInt: Int = Build.VERSION.SDK_INT): Array<String> =
        if (sdkInt >= Build.VERSION_CODES.S) arrayOf(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT,
        ) else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    /**
     * Permissions required to talk to an already discovered GATT device.
     * Scanning additionally needs fine location on Android 11, but an active
     * connection only needs the legacy Bluetooth permission.
     */
    fun connectionPermissions(sdkInt: Int = Build.VERSION.SDK_INT): Array<String> =
        if (sdkInt >= Build.VERSION_CODES.S) arrayOf(Manifest.permission.BLUETOOTH_CONNECT)
        else arrayOf(Manifest.permission.BLUETOOTH)
}
