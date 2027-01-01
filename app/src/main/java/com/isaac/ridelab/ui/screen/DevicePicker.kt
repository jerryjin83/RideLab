package com.isaac.ridelab.ui.screen

import com.isaac.ridelab.ui.theme.RideAlertDialog as AlertDialog
import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsBike
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material3.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.graphics.Color
import android.view.HapticFeedbackConstants
import com.isaac.ridelab.ui.theme.RideColors
import com.isaac.ridelab.ui.theme.InkActionButton
import com.isaac.ridelab.ui.theme.LocalRideDisplayProfile
import com.isaac.ridelab.ui.theme.StatusPill
import com.isaac.ridelab.R
import com.isaac.ridelab.ble.BleScanState
import com.isaac.ridelab.ble.ScanStatus
import com.isaac.ridelab.data.model.*

internal fun ConnectionState.readyForRide() = this in setOf(ConnectionState.CONNECTED, ConnectionState.SUBSCRIBING, ConnectionState.STREAMING)
internal fun gattPermissionErrorResource(): Int =
    if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.R) R.string.gatt_permission_error_android11
    else R.string.gatt_permission_error

internal fun friendlyConnection(state: ConnectionState) = when (state) {
    ConnectionState.DISCONNECTED -> R.string.ui_disconnected
    ConnectionState.FAILED -> R.string.ui_connection_failed
    ConnectionState.CONNECTING, ConnectionState.DISCOVERING -> R.string.ui_connecting
    else -> R.string.ui_connected
}

@Composable
internal fun DeviceStatusCard(title: Int, name: String?, state: ConnectionState, select: () -> Unit, disconnect: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(name ?: stringResource(R.string.ui_no_device), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(friendlyConnection(state)))
            Row {
                TextButton(onClick = select) { Text(stringResource(R.string.ui_choose_device)) }
                if (state !in setOf(ConnectionState.DISCONNECTED, ConnectionState.FAILED))
                    TextButton(onClick = disconnect) { Text(stringResource(R.string.disconnect_device)) }
            }
        }
    }
}

/** Role-specific chooser reuses scanner results and exact device objects, without diagnostics. */
@Composable
internal fun DevicePicker(role: Int, scan: BleScanState, selected: String?, active: Boolean,
    connect: (DiscoveredDevice) -> Unit, start: () -> Unit, stop: () -> Unit,
    appSettings: () -> Unit, bluetoothSettings: () -> Unit, locationSettings: () -> Unit, close: () -> Unit) {
    var showUnknown by rememberSaveable(role) { mutableStateOf(false) }
    val view = LocalView.current
    val deviceRole = when (role) {
        R.string.ui_heart_rate -> DeviceType.HEART_RATE_SENSOR
        R.string.role_power_meter_1, R.string.role_power_meter_2 -> DeviceType.POWER_METER
        else -> DeviceType.TRAINER
    }
    val scanned = remember(scan.devices, deviceRole, showUnknown) {
        pickerDevices(scan.devices, deviceRole, showUnknown)
    }
    val devices = scanned
    val eInk = LocalRideDisplayProfile.current.isEInk
    AlertDialog(onDismissRequest = close, title = { Text(stringResource(role), fontWeight = FontWeight.SemiBold) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (scan.status == ScanStatus.SCANNING) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                }
                Text(stringResource(when (scan.status) {
                    ScanStatus.PERMISSION_REQUIRED -> if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.R)
                        R.string.scan_location_permission_required else R.string.scan_permission_required
                    ScanStatus.LOCATION_REQUIRED -> R.string.scan_location_required
                    ScanStatus.BLUETOOTH_OFF -> R.string.scan_bluetooth_off
                    ScanStatus.UNSUPPORTED -> R.string.scan_unsupported
                    ScanStatus.FAILED -> R.string.ui_scan_failed
                    ScanStatus.SCANNING -> R.string.ui_searching
                    else -> R.string.ui_choose_hint
                }), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (scan.status == ScanStatus.PERMISSION_REQUIRED) PickerDialogAction(R.string.open_app_settings, appSettings)
            if (scan.status == ScanStatus.BLUETOOTH_OFF) PickerDialogAction(R.string.open_bluetooth_settings, bluetoothSettings)
            if (scan.status == ScanStatus.LOCATION_REQUIRED) PickerDialogAction(R.string.open_location_settings, locationSettings)
            Row(Modifier.fillMaxWidth().toggleable(
                    value = showUnknown, role = Role.Switch,
                    onValueChange = { showUnknown = it },
                ), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.ui_show_unknown), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                // The whole row is the toggle target; leaving the switch callback null avoids a double toggle.
                Switch(checked = showUnknown, onCheckedChange = null)
            }
            if (devices.isEmpty()) Text(stringResource(R.string.ui_no_matching_devices),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            LazyColumn(Modifier.heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(devices, key = { it.address }) { device ->
                    val isCurrent = active && selected == device.address
                    val deviceIcon = when {
                        DeviceType.TRAINER in device.possibleTypes -> Icons.AutoMirrored.Rounded.DirectionsBike
                        DeviceType.HEART_RATE_SENSOR in device.possibleTypes -> Icons.Rounded.FavoriteBorder
                        DeviceType.POWER_METER in device.possibleTypes -> Icons.Rounded.Bolt
                        else -> Icons.Rounded.Bluetooth
                    }
                    val iconTint = when {
                        DeviceType.HEART_RATE_SENSOR in device.possibleTypes -> RideColors.heartRate
                        DeviceType.TRAINER in device.possibleTypes || DeviceType.POWER_METER in device.possibleTypes -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Surface(
                        onClick = { view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); connect(device); close() },
                        enabled = !isCurrent,
                        shape = RoundedCornerShape(14.dp),
                        color = if (eInk) Color.White else if (isCurrent) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                            else MaterialTheme.colorScheme.surfaceContainerLow,
                        border = if (eInk) BorderStroke(2.dp, Color.Black)
                            else BorderStroke(1.dp, if (isCurrent) MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
                                else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = iconTint.copy(alpha = 0.12f),
                                modifier = Modifier.size(36.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(deviceIcon, contentDescription = null, tint = iconTint, modifier = Modifier.size(18.dp))
                                }
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    device.name ?: stringResource(R.string.unnamed_device),
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(stringResource(when {
                                    DeviceType.TRAINER in device.possibleTypes -> R.string.role_trainer
                                    DeviceType.HEART_RATE_SENSOR in device.possibleTypes -> R.string.ui_heart_rate
                                    DeviceType.POWER_METER in device.possibleTypes -> R.string.possible_power_meter
                                    else -> R.string.device_type_unknown
                                }), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (isCurrent) {
                                StatusPill(stringResource(R.string.ui_connected), active = true)
                            }
                        }
                    }
                }
            }
        }
    }, confirmButton = {
        val onClick = if (scan.status == ScanStatus.SCANNING) stop else start
        val enabled = scan.status !in setOf(ScanStatus.UNSUPPORTED, ScanStatus.BLUETOOTH_OFF)
        if (eInk) {
            TextButton(onClick = onClick, enabled = enabled) {
                Text(stringResource(if (scan.status == ScanStatus.SCANNING) R.string.stop_scan else R.string.ui_search_devices))
            }
        } else {
            FilledTonalButton(onClick = onClick, enabled = enabled) {
                Text(stringResource(if (scan.status == ScanStatus.SCANNING) R.string.stop_scan else R.string.ui_search_devices))
            }
        }
    }, dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.history_back)) } })
}

@Composable
private fun PickerDialogAction(label: Int, onClick: () -> Unit) {
    if (LocalRideDisplayProfile.current.isEInk) {
        InkActionButton(onClick = onClick, filled = false, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(label))
        }
    } else {
        TextButton(onClick = onClick) { Text(stringResource(label)) }
    }
}
