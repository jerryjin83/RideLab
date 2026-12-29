package com.isaac.ridelab.ble

import android.Manifest
import org.junit.Assert.assertArrayEquals
import org.junit.Test

class BluetoothPermissionPolicyTest {
    @Test
    fun android11RequestsFineLocationForBleScanning() {
        assertArrayEquals(
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION),
            BluetoothPermissionPolicy.runtimePermissions(30),
        )
    }

    @Test
    fun android12AndLaterRequestNearbyBluetoothPermissions() {
        val expected = arrayOf(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT,
        )
        assertArrayEquals(expected, BluetoothPermissionPolicy.runtimePermissions(31))
        assertArrayEquals(expected, BluetoothPermissionPolicy.runtimePermissions(36))
    }

    @Test
    fun android11GattConnectionUsesLegacyBluetoothPermission() {
        assertArrayEquals(
            arrayOf(Manifest.permission.BLUETOOTH),
            BluetoothPermissionPolicy.connectionPermissions(30),
        )
    }

    @Test
    fun android12AndLaterGattConnectionUsesBluetoothConnect() {
        val expected = arrayOf(Manifest.permission.BLUETOOTH_CONNECT)
        assertArrayEquals(expected, BluetoothPermissionPolicy.connectionPermissions(31))
        assertArrayEquals(expected, BluetoothPermissionPolicy.connectionPermissions(36))
    }
}
