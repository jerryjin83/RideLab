package com.isaac.ridelab.ui.screen

import com.isaac.ridelab.ui.theme.RideAlertDialog as AlertDialog
import androidx.compose.foundation.layout.*
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import com.isaac.ridelab.ui.theme.MetricValueText
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsBike
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.ui.platform.LocalView
import android.view.HapticFeedbackConstants
import com.isaac.ridelab.ui.theme.RideColors
import com.isaac.ridelab.ui.theme.StatusPill
import com.isaac.ridelab.ui.theme.RideLabCard
import com.isaac.ridelab.ui.theme.RideLabTopBar
import com.isaac.ridelab.ui.theme.LocalRideDisplayProfile
import com.isaac.ridelab.ui.theme.InkActionButton
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.isaac.ridelab.R
import com.isaac.ridelab.cyclingclaw.CyclingClawCourse
import com.isaac.ridelab.data.model.*
import com.isaac.ridelab.service.*
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    trainer: GattDeviceState,
    hr: HeartRateState,
    ftp: FtpState,
    history: HistoryState,
    ride: RideState,
    ready: Boolean,
    selectTrainer: () -> Unit,
    selectHr: () -> Unit,
    disconnectTrainer: () -> Unit,
    disconnectHr: () -> Unit,
    start: () -> Unit,
    openRide: () -> Unit,
    openHistory: () -> Unit,
    modifier: Modifier = Modifier,
    openWorkouts: () -> Unit = {},
    openSettings: () -> Unit = {},
    openSimulatedRoutes: () -> Unit = {},
    resumableRide: ResumableRide? = null,
    onResumeInterruptedRide: () -> Unit = {},
    onDiscardInterruptedRide: () -> Unit = {},
    powerMeter1: GattDeviceState = GattDeviceState(),
    powerMeter2: GattDeviceState = GattDeviceState(),
    selectPowerMeter1: () -> Unit = {},
    selectPowerMeter2: () -> Unit = {},
    disconnectPowerMeter1: () -> Unit = {},
    disconnectPowerMeter2: () -> Unit = {},
    todayTraining: List<CyclingClawCourse> = emptyList(),
    calendarSignedIn: Boolean = false,
    calendarLoading: Boolean = false,
    onOpenCalendar: () -> Unit = {},
    onOpenDevices: () -> Unit = {},
) {
    val latest = history.rides.firstOrNull {
        it.session.status == StoredRideStatus.COMPLETED
    }

    val locale = LocalConfiguration.current.locales[0]
    val formatter = remember(locale) { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale) }
    val view = LocalView.current
    val eInk = LocalRideDisplayProfile.current.isEInk

    val trainerConnected = trainer.connection.readyForRide()
    val hrConnected = hr.connection.readyForRide()
    val powerMeter1Connected = powerMeter1.connection.readyForRide()
    val powerMeter2Connected = powerMeter2.connection.readyForRide()
    val connectedDevices = listOfNotNull(
        if (trainerConnected) HomeConnectedDevice(Icons.AutoMirrored.Rounded.DirectionsBike,
            MaterialTheme.colorScheme.primary, trainer.device?.name ?: stringResource(R.string.unnamed_device)) else null,
        if (hrConnected) HomeConnectedDevice(Icons.Rounded.FavoriteBorder,
            RideColors.heartRate, hr.device?.name ?: stringResource(R.string.unnamed_device)) else null,
        if (powerMeter1Connected) HomeConnectedDevice(Icons.Rounded.Bolt,
            RideColors.accent, powerMeter1.device?.name ?: stringResource(R.string.unnamed_device)) else null,
        if (powerMeter2Connected) HomeConnectedDevice(Icons.Rounded.Bolt,
            RideColors.accent, powerMeter2.device?.name ?: stringResource(R.string.unnamed_device)) else null,
    )

    val startEnabled =
        ready &&
                (ride.ongoing || trainerConnected) &&
                ride.phase !in setOf(
            RidePhase.STARTING,
            RidePhase.STOPPING
        )


    Scaffold(modifier = modifier.fillMaxSize(), containerColor = MaterialTheme.colorScheme.background,
        topBar = { RideLabTopBar(title = { Column {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            if (!eInk) Text(stringResource(R.string.home_prepare_hint), style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        } }) }
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(
            start = if (eInk) 10.dp else 16.dp, end = if (eInk) 10.dp else 16.dp,
            top = padding.calculateTopPadding() + 4.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(if (eInk) 8.dp else 12.dp)) {
            resumableRide?.let { pending ->
                item {
                    ResumableRideCard(
                        ride = pending,
                        trainerConnected = trainerConnected,
                        onResume = onResumeInterruptedRide,
                        onDiscard = onDiscardInterruptedRide,
                    )
                }
            }
            item {
                HomeConnectedDevicesCard(connectedDevices, onOpenDevices)
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val startOrResume = {
                        view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                        if (ride.ongoing) openRide() else start()
                    }
                    val startLabel = stringResource(when (ride.phase) {
                        RidePhase.ACTIVE, RidePhase.PAUSED -> R.string.ui_return_ride
                        RidePhase.STARTING -> R.string.ride_starting
                        RidePhase.STOPPING -> R.string.ride_stopping
                        else -> R.string.ride_start
                    })
                    if (eInk) InkActionButton(
                        onClick = startOrResume,
                        enabled = startEnabled,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(startLabel, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
                    } else Button(onClick = startOrResume, enabled = startEnabled,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                        shape = RoundedCornerShape(16.dp)) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(startLabel, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
                    }
                    if (!trainerConnected) Text(stringResource(R.string.ui_trainer_needed),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp))
                    if (!ready) Text(stringResource(R.string.ride_service_waiting),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp))
                }
            }
            item {
                CalendarHomeCard(todayTraining, calendarSignedIn, calendarLoading, onOpenCalendar)
            }
            item {
                RideLabCard(Modifier.fillMaxWidth(), onClick = openWorkouts) {
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Rounded.Event, contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                            }
                        }
                        Text(stringResource(R.string.workout_library), Modifier.weight(1f),
                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f))
                    }
                }
            }
            item {
                RideLabCard(Modifier.fillMaxWidth(), onClick = openSimulatedRoutes) {
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Rounded.Map, contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                            }
                        }
                        Text(stringResource(R.string.simulated_route_title), Modifier.weight(1f),
                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f))
                    }
                }
            }
            if (!eInk) {
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        MetricCard(
                            label = stringResource(R.string.ftp_label),
                            value = ftp.ftp?.let { stringResource(R.string.power_value, it) } ?: stringResource(R.string.history_no_data),
                            icon = Icons.Rounded.Bolt,
                            modifier = Modifier.weight(1f),
                            onClick = openSettings
                        )
                        MetricCard(
                            label = stringResource(R.string.body_weight),
                            value = ftp.weightKg?.let { stringResource(R.string.weight_value, it) } ?: stringResource(R.string.history_no_data),
                            icon = Icons.Rounded.FitnessCenter,
                            modifier = Modifier.weight(1f),
                            onClick = openSettings
                        )
                    }
                }
                item {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.ui_recent_ride), Modifier.weight(1f),
                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        TextButton(onClick = openHistory) { Text(stringResource(R.string.history_title)) }
                    }
                }
                item {
                    when {
                        history.loading -> Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                            Text(stringResource(R.string.history_loading), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        history.failed -> Text(stringResource(R.string.history_failed),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        latest != null -> RideLabCard(Modifier.fillMaxWidth(), onClick = openHistory) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(formatter.format(Date(latest.session.startTimeEpochMillis)),
                                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                    Text(stringResource(R.string.ui_recent_summary, latest.session.durationMillis / 60000,
                                        latest.averagePower?.let { stringResource(R.string.history_watts, it) }
                                            ?: stringResource(R.string.history_no_data)),
                                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null)
                            }
                        }
                        else -> RideLabCard(Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.ui_history_empty_hint), style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

private fun formatResumeElapsed(millis: Long): String {
    val seconds = millis.coerceAtLeast(0L) / 1000
    return String.format(java.util.Locale.ROOT, "%02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
}

@Composable
private fun CalendarHomeCard(
    todayTraining: List<CyclingClawCourse>,
    signedIn: Boolean,
    loading: Boolean,
    onOpenCalendar: () -> Unit,
) {
    RideLabCard(Modifier.fillMaxWidth(), onClick = onOpenCalendar) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Event, contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                    }
                }
                Text(stringResource(R.string.cyclingclaw_calendar_title), Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f))
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
            when {
                !signedIn -> Text(stringResource(R.string.cyclingclaw_calendar_home_login),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                todayTraining.isEmpty() -> Text(
                    stringResource(if (loading) R.string.cyclingclaw_loading else R.string.cyclingclaw_calendar_today_empty),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> {
                    Text(stringResource(R.string.cyclingclaw_calendar_today_count, todayTraining.size),
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold)
                    todayTraining.forEach { course ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(course.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            course.durationMinutes?.let {
                                Text(stringResource(R.string.workout_duration, it),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ResumableRideCard(
    ride: ResumableRide,
    trainerConnected: Boolean,
    onResume: () -> Unit,
    onDiscard: () -> Unit,
) {
    var confirmDiscard by remember { mutableStateOf(false) }
    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text(stringResource(R.string.resume_interrupted_ride_confirm_title)) },
            text = { Text(stringResource(R.string.resume_interrupted_ride_confirm_text)) },
            confirmButton = {
                TextButton(onClick = { confirmDiscard = false; onDiscard() }) {
                    Text(stringResource(R.string.resume_interrupted_ride_discard),
                        color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiscard = false }) {
                    Text(stringResource(R.string.resume_interrupted_ride_cancel))
                }
            },
        )
    }
    RideLabCard(Modifier.fillMaxWidth(), accentGlow = MaterialTheme.colorScheme.primary) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    stringResource(R.string.resume_interrupted_ride_title),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    formatResumeElapsed(ride.elapsedMillis),
                    style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                )
            }
            ride.simulatedRouteName?.takeIf { it.isNotBlank() }?.let { name ->
                Text(
                    stringResource(R.string.history_simulated_route, name),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!trainerConnected) {
                Text(
                    stringResource(R.string.resume_interrupted_ride_need_trainer),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onResume,
                    enabled = trainerConnected,
                    modifier = Modifier.weight(1f),
                ) { Text(stringResource(R.string.ride_resume)) }
                TextButton(onClick = { confirmDiscard = true }) {
                    Text(stringResource(R.string.resume_interrupted_ride_discard))
                }
            }
        }
    }
}

private data class HomeConnectedDevice(
    val icon: ImageVector,
    val accent: Color,
    val name: String,
)

@Composable
private fun HomeConnectedDevicesCard(devices: List<HomeConnectedDevice>, onOpenDevices: () -> Unit) {
    RideLabCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenDevices),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.home_connected_devices), Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.device_list_manage), style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary)
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
            }
            if (devices.isEmpty()) {
                Text(
                    stringResource(R.string.home_connected_devices_empty),
                    modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenDevices).padding(vertical = 2.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    devices.chunked(2).forEach { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            pair.forEach { device ->
                                ConnectedDeviceChip(device, Modifier.weight(1f), onOpenDevices)
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectedDeviceChip(device: HomeConnectedDevice, modifier: Modifier, onOpenDevices: () -> Unit) {
    Row(
        modifier = modifier
            .height(20.dp)
            .clip(RoundedCornerShape(5.dp))
            .background(device.accent.copy(alpha = 0.12f))
            .clickable(onClick = onOpenDevices)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(device.icon, contentDescription = null, tint = device.accent, modifier = Modifier.size(13.dp))
        Text(device.name, style = MaterialTheme.typography.labelSmall, maxLines = 1,
            overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun MetricCard(
    label: String,
    value: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    Surface(
        modifier = if (onClick == null) modifier else modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = .08f))
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.primary)
                Text(label, style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                if (onClick != null) {
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null,
                        modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f))
                }
            }
            MetricValueText(value, style = MaterialTheme.typography.titleLarge)
        }
    }
}
