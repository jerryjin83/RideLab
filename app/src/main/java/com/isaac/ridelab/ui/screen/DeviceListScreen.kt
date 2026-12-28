package com.isaac.ridelab.ui.screen

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.DirectionsBike
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.isaac.ridelab.R
import com.isaac.ridelab.data.model.ConnectionState
import com.isaac.ridelab.data.model.GattDeviceState
import com.isaac.ridelab.data.model.HeartRateState
import com.isaac.ridelab.ui.theme.RideColors
import com.isaac.ridelab.ui.theme.RideLabCard
import com.isaac.ridelab.ui.theme.RideLabTopBar
import com.isaac.ridelab.ui.theme.StatusPill

/** Full-page device list: all four roles remain manageable here, while Home only shows connected chips. */
@Composable
internal fun DeviceListScreen(
    trainer: GattDeviceState,
    hr: HeartRateState,
    powerMeter1: GattDeviceState,
    powerMeter2: GattDeviceState,
    onBack: () -> Unit,
    onChooseTrainer: () -> Unit,
    onChooseHr: () -> Unit,
    onChoosePowerMeter1: () -> Unit,
    onChoosePowerMeter2: () -> Unit,
    onDisconnectTrainer: () -> Unit,
    onDisconnectHr: () -> Unit,
    onDisconnectPowerMeter1: () -> Unit,
    onDisconnectPowerMeter2: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)
    val roles = listOf(
        DeviceRoleUi(R.string.role_trainer, trainer.device?.name, trainer.connection,
            Icons.AutoMirrored.Rounded.DirectionsBike, MaterialTheme.colorScheme.primary,
            onChooseTrainer, onDisconnectTrainer),
        DeviceRoleUi(R.string.ui_heart_rate, hr.device?.name, hr.connection,
            Icons.Rounded.FavoriteBorder, RideColors.heartRate, onChooseHr, onDisconnectHr),
        DeviceRoleUi(R.string.role_power_meter_1, powerMeter1.device?.name, powerMeter1.connection,
            Icons.Rounded.Bolt, RideColors.accent, onChoosePowerMeter1, onDisconnectPowerMeter1),
        DeviceRoleUi(R.string.role_power_meter_2, powerMeter2.device?.name, powerMeter2.connection,
            Icons.Rounded.Bolt, RideColors.accent, onChoosePowerMeter2, onDisconnectPowerMeter2),
    )
    Column(modifier.fillMaxSize()) {
        RideLabTopBar(
            title = { Text(stringResource(R.string.devices_title), fontWeight = FontWeight.Bold) },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.back))
                }
            },
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "devices-hint") {
                Text(
                    stringResource(R.string.device_list_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(roles, key = { it.title }) { role -> DeviceRoleCard(role) }
        }
    }
}

private data class DeviceRoleUi(
    val title: Int,
    val name: String?,
    val connection: ConnectionState,
    val icon: ImageVector,
    val accent: Color,
    val onChoose: () -> Unit,
    val onDisconnect: () -> Unit,
)

@Composable
private fun DeviceRoleCard(role: DeviceRoleUi) {
    val connected = role.connection.readyForRide()
    RideLabCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(shape = CircleShape, color = role.accent.copy(alpha = 0.12f), modifier = Modifier.size(40.dp)) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(role.icon, contentDescription = null, tint = role.accent, modifier = Modifier.size(20.dp))
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(role.title), style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        StatusPill(stringResource(friendlyConnection(role.connection)), active = connected,
                            activeColor = role.accent)
                    }
                    Text(
                        role.name ?: stringResource(R.string.ui_no_device),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                FilledTonalButton(onClick = role.onChoose, modifier = Modifier.weight(1f)) {
                    Text(stringResource(if (connected) R.string.device_list_change else R.string.ui_choose_device))
                }
                if (connected) {
                    OutlinedButton(onClick = role.onDisconnect) {
                        Text(stringResource(R.string.disconnect_device))
                    }
                }
            }
        }
    }
}
