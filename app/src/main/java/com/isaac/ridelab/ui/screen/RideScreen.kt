package com.isaac.ridelab.ui.screen

import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.input.KeyboardType
import com.isaac.ridelab.analytics.PowerAnalysisCalculator
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Speed
import com.isaac.ridelab.ui.theme.RideColors
import com.isaac.ridelab.ui.theme.LocalRideDisplayProfile
import com.isaac.ridelab.ui.route.SimulatedRideMapPanel
import com.isaac.ridelab.ui.route.SimulatedRouteFailure
import com.isaac.ridelab.ui.route.StreetViewUiState
import com.isaac.ridelab.ui.theme.RideLabCard
import com.isaac.ridelab.ui.theme.MetricValueText
import android.view.HapticFeedbackConstants
import com.isaac.ridelab.ui.theme.MetricTile
import com.isaac.ridelab.ui.theme.StatusPill
import com.isaac.ridelab.ui.theme.RideAlertDialog as AlertDialog
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.isaac.ridelab.R
import com.isaac.ridelab.ble.fec.*
import com.isaac.ridelab.data.model.*
import com.isaac.ridelab.service.*
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import com.isaac.ridelab.workout.*


private const val FLOATING_WINDOW_MIN_SCALE = 0.75f
private const val FLOATING_WINDOW_MAX_SCALE = 2.5f

/** Remembered position/size of a portrait-only floating panel; values are offsets in px. */
private class FloatingWindowState {
    var offset by mutableStateOf(Offset.Zero)
    var scale by mutableFloatStateOf(1f)
    var heightPx by mutableFloatStateOf(0f)
}

private data class FloatingWindowLayout(
    val scale: Float,
    val originX: Float,
    val originY: Float,
    val minOffsetX: Float,
    val minOffsetY: Float,
    val maxOffsetY: Float,
    val maxScale: Float,
)

private fun floatingWindowLayout(
    window: FloatingWindowState,
    parentWidthPx: Float,
    parentHeightPx: Float,
    baseWidthPx: Float,
    topInsetPx: Float,
    edgePx: Float,
    endInsetPx: Float,
): FloatingWindowLayout {
    val widthLimit = (parentWidthPx - edgePx - endInsetPx).coerceAtLeast(1f)
    val heightLimit = (parentHeightPx - edgePx * 2f).coerceAtLeast(1f)
    val maxScale = minOf(
        FLOATING_WINDOW_MAX_SCALE,
        widthLimit / baseWidthPx.coerceAtLeast(1f),
        if (window.heightPx > 1f) heightLimit / window.heightPx else FLOATING_WINDOW_MAX_SCALE,
    ).coerceAtLeast(FLOATING_WINDOW_MIN_SCALE)
    val scale = window.scale.coerceIn(FLOATING_WINDOW_MIN_SCALE, maxScale)
    val originX = parentWidthPx - endInsetPx - baseWidthPx * scale
    val originY = topInsetPx
    val minOffsetX = minOf(0f, edgePx - originX)
    val minOffsetY = minOf(0f, edgePx - originY)
    val maxOffsetY = (parentHeightPx - edgePx - window.heightPx * scale - originY)
        .coerceAtLeast(minOffsetY)
    return FloatingWindowLayout(scale, originX, originY, minOffsetX, minOffsetY, maxOffsetY, maxScale)
}

@Composable
private fun LiveMetric(
    title: Int,
    value: String,
    modifier: Modifier = Modifier
) {
    val isHr = title == R.string.ui_heart_rate
    val isCadence = title == R.string.cadence
    val eInk = LocalRideDisplayProfile.current.isEInk
    val accent = if (eInk) MaterialTheme.colorScheme.primary else when {
        isHr -> RideColors.heartRate
        isCadence -> RideColors.cadence
        else -> RideColors.accent
    }
    RideLabCard(modifier, contentPadding = PaddingValues(14.dp), accentGlow = accent) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(26.dp).clip(CircleShape).background(accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(if (isHr) Icons.Rounded.FavoriteBorder else if (isCadence) Icons.Rounded.Speed else Icons.Rounded.Bolt,
                    contentDescription = null, modifier = Modifier.size(15.dp), tint = accent)
            }
            Text(stringResource(title), style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(10.dp))
        MetricValueText(value, style = MaterialTheme.typography.headlineMedium)
    }
}

@Composable
fun RideScreen(
    trainer: GattDeviceState,
    hr: HeartRateState,
    ride: RideState,
    ready: Boolean,
    start: () -> Unit,
    end: () -> Unit,
    send: (Int) -> Unit,
    appSettings: () -> Unit,
    modifier: Modifier = Modifier,
    ergTarget: ErgTargetUi = ErgTargetUi(loaded = true),
    editTarget: (Int) -> Unit = {},
    rememberApplied: (Int) -> Unit = {},
    workout: WorkoutState = WorkoutState(),
    pauseWorkout: () -> Unit = {}, resumeWorkout: () -> Unit = {},
    skipWorkout: () -> Unit = {}, endWorkout: () -> Unit = {},
    targetDispatchChanged: (Boolean) -> Unit = {},
    screenFlipped: Boolean = false,
    screenFlipChanged: (Boolean) -> Unit = {},
    rideChromeVisible: Boolean = false,
    onRideChromeVisibilityChanged: (Boolean) -> Unit = {},
    rideControlsVisible: Boolean = false,
    onRideControlsVisibilityChanged: (Boolean) -> Unit = {},
    rampResult: RampTestResult? = null, ftp: FtpState = FtpState(),
    acceptRamp: () -> Unit = {}, keepRamp: () -> Unit = {}, ftpSettings: () -> Unit = {},
    pauseRide: () -> Unit = {}, resumeRide: () -> Unit = {},
    liveTrend: com.isaac.ridelab.ui.ride.LiveTrendState = com.isaac.ridelab.ui.ride.LiveTrendState(),
    simulatedRoute: SimulatedRoute? = null,
    streetViewState: StreetViewUiState = StreetViewUiState(),
    routeTileLoader: (Int, Int, Int) -> ByteArray? = { _, _, _ -> null },
    powerMeter1: GattDeviceState = GattDeviceState(),
    powerMeter2: GattDeviceState = GattDeviceState(),
    stravaSegments: List<StravaRouteSegment> = emptyList(),
    stravaSegmentsError: SimulatedRouteFailure? = null,
    onRetryStravaSegments: () -> Unit = {},
    ergAssist: ErgAssistState = ErgAssistState(),
    armSmartErg: (SmartErgIntent, Int) -> Unit = { _, _ -> },
    armHeartRateLock: (Int, Int) -> Unit = { _, _ -> },
    disarmErgAssist: () -> Unit = {},
    stopErgAssist: () -> Unit = {},
) {
    val now = rememberLifecycleNow()

    val live = LiveRideData.snapshot(
        trainer,
        hr,
        now,
        powerMeter1,
        powerMeter2,
    )

    val noData = stringResource(R.string.value_placeholder)

    val activeStravaSegment = if (simulatedRoute != null) {
        StravaRouteSegments.active(stravaSegments, ride.virtualDistanceMeters)
    } else null

    // Remember when this segment was entered (in riding-clock time) so the
    // live gap to the KOM is measured from the actual segment start.
    var trackedSegmentId by rememberSaveable { mutableLongStateOf(-1L) }
    var trackedSegmentStartAt by rememberSaveable { mutableLongStateOf(0L) }
    LaunchedEffect(activeStravaSegment?.id) {
        val segment = activeStravaSegment
        if (segment == null) {
            trackedSegmentId = -1L
            trackedSegmentStartAt = 0L
        } else if (trackedSegmentId != segment.id) {
            trackedSegmentId = segment.id
            trackedSegmentStartAt = now
        }
    }
    val activeSegmentElapsedSeconds = activeStravaSegment
        ?.takeIf { trackedSegmentId == it.id && trackedSegmentStartAt > 0L }
        ?.let { (ride.elapsedMs(now) - ride.elapsedMs(trackedSegmentStartAt)).coerceAtLeast(0L) / 1000.0 }
    val segmentStats = activeStravaSegment?.takeIf { trackedSegmentId == it.id }?.let { segment ->
        StravaRouteSegments.liveStats(
            segment = segment,
            currentDistanceMeters = ride.virtualDistanceMeters ?: 0.0,
            elapsedInSegmentSeconds = activeSegmentElapsedSeconds,
            currentSpeedKph = ride.virtualSpeedKph,
            currentPowerWatts = (live.externalPowerWatts ?: live.externalPowerWatts2 ?: live.trainerPowerWatts)?.toDouble(),
            bodyWeightKg = ftp.weightKg,
        )
    }

    val seconds = ride.elapsedMs(now) / 1000

    val elapsed = stringResource(
        R.string.ride_elapsed,
        seconds / 3600,
        seconds / 60 % 60,
        seconds % 60
    )

    val trainerReady = trainer.connection.readyForRide()

    val controlsReady =
        ready &&
                (ride.ongoing || trainerReady)

    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val eInk = LocalRideDisplayProfile.current.isEInk
    val eInkRideActive = eInk && ride.ongoing
    val hasWorkout = workout.definition != null
    val splitLayout = !eInk && (simulatedRoute != null || hasWorkout) &&
        (configuration.screenWidthDp >= 600 || configuration.screenWidthDp > configuration.screenHeightDp)
    val dataScroll = rememberScrollState()
    val sideScroll = rememberScrollState()
    val mapWindow = remember { FloatingWindowState() }
    val courseWindow = remember { FloatingWindowState() }

    val dataContent: @Composable ColumnScope.() -> Unit = {
            Spacer(Modifier.height(4.dp))

            RideHeader(ride, elapsed, trainer.connection.readyForRide())
            Spacer(Modifier.height(8.dp))
            if (!splitLayout) {
                if (!eInk && activeStravaSegment != null && segmentStats != null) {
                    StravaSegmentBanner(activeStravaSegment, ride.virtualDistanceMeters ?: 0.0, segmentStats)
                    Spacer(Modifier.height(10.dp))
                }
                if (!eInk && simulatedRoute != null && stravaSegmentsError != null) {
                    StravaSegmentsErrorRow(
                        stravaSegmentsError.detail ?: stringResource(R.string.strava_segments_unavailable),
                        onRetryStravaSegments,
                    )
                    Spacer(Modifier.height(8.dp))
                }
            }
            RidePowerCard(live.trainerPowerWatts, noData, ftp.ftp)
            val powerMeter1Ready = powerMeter1.connection.readyForRide()
            val powerMeter2Ready = powerMeter2.connection.readyForRide()
            if (powerMeter1Ready || powerMeter2Ready) {
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (powerMeter1Ready) {
                        LiveMetric(
                            title = R.string.role_power_meter_1,
                            value = live.externalPowerWatts?.let { stringResource(R.string.power_value, it) } ?: noData,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (powerMeter2Ready) {
                        LiveMetric(
                            title = R.string.role_power_meter_2,
                            value = live.externalPowerWatts2?.let { stringResource(R.string.power_value, it) } ?: noData,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))

            /* ---------- Heart rate + cadence ---------- */
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                LiveMetric(
                    title = R.string.ui_heart_rate,
                    value = live.heartRateBpm?.let {
                        stringResource(R.string.hr_value, it)
                    } ?: noData,
                    modifier = Modifier.weight(1f)
                )

                LiveMetric(
                    title = R.string.cadence,
                    value = live.cadenceRpm?.let {
                        stringResource(R.string.cadence_value, it)
                    } ?: noData,
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(Modifier.height(8.dp))

            RideLabCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(14.dp), accentGlow = MaterialTheme.colorScheme.primary) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.virtual_distance_label),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(
                            ride.virtualDistanceMeters?.let { stringResource(R.string.detail_km, it / 1000.0) } ?: noData,
                            style = MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    HorizontalDivider(
                        Modifier.padding(vertical = 8.dp),
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
                    )
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(stringResource(R.string.speed),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f))
                        Text(
                            ride.virtualSpeedKph?.let { stringResource(R.string.speed_value, it) } ?: noData,
                            style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    if (ride.virtualDistanceMeters == null) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            stringResource(
                                if (ride.ongoing) R.string.virtual_distance_need_weight
                                else R.string.virtual_distance_start_hint
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (ride.ongoing) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
            }
            Spacer(Modifier.height(8.dp))

            if (!eInk) {
                com.isaac.ridelab.ui.ride.LiveRideCharts(liveTrend)
                Spacer(Modifier.height(12.dp))
            }

            /* ---------- Smart assist / HR lock: free rides only ---------- */
            val freeRide = simulatedRoute == null && ride.simulatedRoute == null && workout.definition == null
            if (freeRide && ride.phase != RidePhase.STOPPING) {
                ErgAssistControls(
                    state = ergAssist,
                    trainer = trainer,
                    heartRate = hr,
                    ftpWatts = ftp.ftp,
                    manualTargetWatts = ergTarget.target,
                    prestart = ride.phase == RidePhase.IDLE,
                    onArmSmart = armSmartErg,
                    onArmHeartRateLock = armHeartRateLock,
                    onDisarm = disarmErgAssist,
                    onStop = stopErgAssist,
                )
                Spacer(Modifier.height(10.dp))
            }

            /* ---------- ERG (absent entirely in simulated-route mode) ---------- */
            if (simulatedRoute == null) {
                if (workout.definition != null && !splitLayout) {
                    WorkoutProgress(workout, ftpSettings)
                    Spacer(Modifier.height(12.dp))
                }
                if (rampResult != null) {
                    RampResultPanel(rampResult, ftp, acceptRamp, keepRamp)
                    Spacer(Modifier.height(12.dp))
                }
                if (workout.controlsTrainer || ride.phase == RidePhase.STOPPING) Text(stringResource(
                    if (ride.phase == RidePhase.STOPPING) R.string.ride_stopping else R.string.workout_controls_target),
                    style = MaterialTheme.typography.bodyMedium)
                else ErgControls(
                    trainer = trainer,
                    preference = ergTarget,
                    edit = editTarget,
                    rememberApplied = rememberApplied,
                    send = send,
                    locked = ergAssist.mode != ErgAssistMode.OFF
                )
            }

            Spacer(Modifier.height(16.dp))
    }

    val segmentAndMapContent: @Composable ColumnScope.() -> Unit = {
        Spacer(Modifier.height(4.dp))
        if (activeStravaSegment != null && segmentStats != null) {
            StravaSegmentBanner(activeStravaSegment, ride.virtualDistanceMeters ?: 0.0, segmentStats)
            Spacer(Modifier.height(10.dp))
        }
        if (simulatedRoute != null && stravaSegmentsError != null) {
            StravaSegmentsErrorRow(
                stravaSegmentsError.detail ?: stringResource(R.string.strava_segments_unavailable),
                onRetryStravaSegments,
            )
            Spacer(Modifier.height(8.dp))
        }
        if (simulatedRoute != null) {
            SimulatedRideMapPanel(
                simulatedRoute, ride.virtualDistanceMeters, routeTileLoader,
                modifier = Modifier.fillMaxWidth(),
                mapHeight = 280.dp,
                interactive = true,
                autoResistance = trainer.capabilities.indoorSimulation,
                streetViewState = streetViewState,
                komPosition = activeStravaSegment?.let { simulatedRoute.positionAt(it.endDistanceMeters) })
        } else if (workout.definition != null) {
            WorkoutProgress(workout, ftpSettings)
        }
        Spacer(Modifier.height(12.dp))
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        // AppShell already applies the status/navigation bar padding to this screen.
        // Without consuming it here, Scaffold adds the top inset a second time and
        // leaves a large empty band below the Ride toolbar.
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            if (!eInkRideActive) Surface(color = MaterialTheme.colorScheme.background) {
                Column {
                    HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                    Column(Modifier.padding(horizontal = 20.dp, vertical = 10.dp)) {
                        if (ride.ongoing && workout.phase in setOf(WorkoutPhase.ACTIVE, WorkoutPhase.PAUSED))
                            WorkoutActions(workout, trainer.control.canWorkout, pauseWorkout, resumeWorkout, skipWorkout, endWorkout)
                        else RideControls(ride, controlsReady && workout.phase != WorkoutPhase.PREPARING, start, end, appSettings,
                            showElapsed = false, pause = pauseRide, resume = resumeRide)
                    }
                }
            }
        }
    ) { innerPadding ->
        if (eInkRideActive) {
            EInkRideScreen(
                ride = ride,
                rideElapsed = elapsed,
                trainerConnected = trainer.connection.readyForRide(),
                rideControlsReady = controlsReady && workout.phase != WorkoutPhase.PREPARING,
                workout = workout,
                live = live,
                liveTrend = liveTrend,
                noData = noData,
                flipped = screenFlipped,
                onFlipChanged = screenFlipChanged,
                onTargetDispatchChanged = targetDispatchChanged,
                controlsVisible = rideControlsVisible,
                onControlsVisibleChanged = onRideControlsVisibilityChanged,
                rideChromeVisible = rideChromeVisible,
                onRideChromeVisibilityChanged = onRideChromeVisibilityChanged,
                pauseWorkout = pauseWorkout,
                resumeWorkout = resumeWorkout,
                endWorkout = endWorkout,
                pauseRide = pauseRide,
                resumeRide = resumeRide,
                endRide = end,
                powerMeter1Connected = powerMeter1.connection.readyForRide(),
                powerMeter2Connected = powerMeter2.connection.readyForRide(),
                modifier = Modifier.fillMaxSize().padding(innerPadding),
            )
        } else if (splitLayout) {
            Row(Modifier.fillMaxSize().padding(innerPadding)) {
                Column(
                    modifier = Modifier.weight(0.5f).fillMaxHeight()
                        .padding(start = 20.dp, end = 14.dp).verticalScroll(dataScroll),
                    verticalArrangement = Arrangement.Top,
                    horizontalAlignment = Alignment.CenterHorizontally,
                    content = dataContent,
                )
                Box(Modifier.width(1.dp).fillMaxHeight()
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)))
                Column(
                    modifier = Modifier.weight(0.5f).fillMaxHeight()
                        .padding(start = 14.dp, end = 20.dp).verticalScroll(sideScroll),
                    content = segmentAndMapContent,
                )
            }
        } else {
            BoxWithConstraints(Modifier.fillMaxSize().padding(innerPadding)) {
                val density = LocalDensity.current
                val edgePx = with(density) { 8.dp.toPx() }
                val endPx = with(density) { 20.dp.toPx() }
                val overlayWidthPx = with(density) { 250.dp.toPx() }
                val topInsetPx = with(density) { 116.dp.toPx() }
                val parentWidthPx = with(density) { maxWidth.toPx() }
                val parentHeightPx = with(density) { maxHeight.toPx() }
                val mapLayout = floatingWindowLayout(mapWindow, parentWidthPx, parentHeightPx,
                    overlayWidthPx, topInsetPx, edgePx, endPx)
                val courseLayout = floatingWindowLayout(courseWindow, parentWidthPx, parentHeightPx,
                    overlayWidthPx, topInsetPx, edgePx, endPx)
                val mapX = mapWindow.offset.x.coerceIn(mapLayout.minOffsetX, 0f)
                val mapY = mapWindow.offset.y.coerceIn(mapLayout.minOffsetY, mapLayout.maxOffsetY)
                val courseX = courseWindow.offset.x.coerceIn(courseLayout.minOffsetX, 0f)
                val courseY = courseWindow.offset.y.coerceIn(courseLayout.minOffsetY, courseLayout.maxOffsetY)
                LaunchedEffect(mapLayout.scale, mapLayout.maxOffsetY, mapLayout.minOffsetX) {
                    mapWindow.offset = Offset(mapX, mapY)
                }
                LaunchedEffect(courseLayout.scale, courseLayout.maxOffsetY, courseLayout.minOffsetX) {
                    courseWindow.offset = Offset(courseX, courseY)
                }
                val courseTransformHandler = rememberUpdatedState<(Offset, Float) -> Unit>(
                    { pan, zoom ->
                        val nextScale = (courseLayout.scale * zoom)
                            .coerceIn(FLOATING_WINDOW_MIN_SCALE, courseLayout.maxScale)
                        val panDelta = pan / courseLayout.scale
                        courseWindow.scale = nextScale
                        courseWindow.offset = Offset(
                            (courseWindow.offset.x + panDelta.x).coerceIn(courseLayout.minOffsetX, 0f),
                            (courseWindow.offset.y + panDelta.y)
                                .coerceIn(courseLayout.minOffsetY, courseLayout.maxOffsetY),
                        )
                    }
                )
                Column(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp)
                        .verticalScroll(dataScroll),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    content = dataContent,
                )
                if (!eInk && simulatedRoute != null && ride.ongoing) {
                    SimulatedRideMapPanel(
                        simulatedRoute, ride.virtualDistanceMeters, routeTileLoader,
                        modifier = Modifier
                            .offset { androidx.compose.ui.unit.IntOffset(
                                (mapLayout.originX + mapX).roundToInt(),
                                (mapLayout.originY + mapY).roundToInt()) }
                            .graphicsLayer {
                                scaleX = mapLayout.scale
                                scaleY = mapLayout.scale
                                transformOrigin = TransformOrigin(0f, 0f)
                            }
                            .width(250.dp)
                            .onSizeChanged { mapWindow.heightPx = it.height.toFloat() },
                        interactive = true,
                        autoResistance = trainer.capabilities.indoorSimulation,
                        streetViewState = streetViewState,
                        komPosition = activeStravaSegment?.let { simulatedRoute.positionAt(it.endDistanceMeters) },
                        onTransform = { pan, zoom ->
                            val nextScale = (mapLayout.scale * zoom)
                                .coerceIn(FLOATING_WINDOW_MIN_SCALE, mapLayout.maxScale)
                            val panDelta = pan / mapLayout.scale
                            mapWindow.scale = nextScale
                            mapWindow.offset = Offset(
                                (mapWindow.offset.x + panDelta.x).coerceIn(mapLayout.minOffsetX, 0f),
                                (mapWindow.offset.y + panDelta.y)
                                    .coerceIn(mapLayout.minOffsetY, mapLayout.maxOffsetY),
                            )
                        })
                } else if (!eInk && workout.definition != null && ride.ongoing) {
                    WorkoutCourseHud(
                        workout,
                        modifier = Modifier
                            .offset { androidx.compose.ui.unit.IntOffset(
                                (courseLayout.originX + courseX).roundToInt(),
                                (courseLayout.originY + courseY).roundToInt()) }
                            .graphicsLayer {
                                scaleX = courseLayout.scale
                                scaleY = courseLayout.scale
                                transformOrigin = TransformOrigin(0f, 0f)
                            }
                            .width(250.dp)
                            .onSizeChanged { courseWindow.heightPx = it.height.toFloat() }
                            .pointerInput(Unit) {
                                detectTransformGestures { _, pan, zoom, _ ->
                                    courseTransformHandler.value(pan, zoom)
                                }
                            },
                        onScale = { factor -> courseTransformHandler.value(Offset.Zero, factor) },
                    )
                }
            }
        }
    }
}

private val rideZoneLabels = listOf(
    R.string.zone_1, R.string.zone_2, R.string.zone_3, R.string.zone_4,
    R.string.zone_5, R.string.zone_6, R.string.zone_7
)

@Composable
private fun StravaSegmentsErrorRow(message: String, retry: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(message, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = retry) { Text(stringResource(R.string.history_retry)) }
    }
}

@Composable
private fun RideHeader(ride: RideState, elapsed: String, trainerConnected: Boolean) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            StatusPill(stringResource(when (ride.phase) {
                RidePhase.ACTIVE -> R.string.ride_active
                RidePhase.PAUSED -> R.string.ride_paused
                RidePhase.STARTING -> R.string.ride_starting
                RidePhase.STOPPING -> R.string.ride_stopping
                RidePhase.ERROR -> R.string.ride_error
                else -> R.string.ride_idle
            }), ride.phase == RidePhase.ACTIVE, pulse = ride.phase == RidePhase.ACTIVE)
            Row(verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Surface(
                    Modifier.size(6.dp), CircleShape,
                    color = if (trainerConnected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                ) {}
                // Keep the status row about state, not duplicate live metrics: speed
                // already has its own card lower on the page. Naming the trainer
                // makes "未连接" unambiguous instead of looking like ride state.
                Text(
                    stringResource(R.string.role_trainer) + " · " +
                        stringResource(if (trainerConnected) R.string.ui_connected else R.string.ui_disconnected),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
        Text(elapsed, style = MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun RidePowerCard(watts: Int?, noData: String, ftpWatts: Int? = null) {
    val zoneIndex = if (watts != null && watts >= 0 && ftpWatts != null && ftpWatts > 0) {
        PowerAnalysisCalculator.zone(watts.toDouble(), ftpWatts)
    } else null
    val targetAccent = if (zoneIndex != null) {
        RideColors.powerZones.getOrElse(zoneIndex) { MaterialTheme.colorScheme.primary }
    } else MaterialTheme.colorScheme.primary
    val eInk = LocalRideDisplayProfile.current.isEInk
    val accent by animateColorAsState(
        if (eInk) MaterialTheme.colorScheme.primary else targetAccent,
        animationSpec = if (eInk) snap() else tween(260), label = "PowerZoneAccent")

    RideLabCard(Modifier.fillMaxWidth(), accentGlow = if (watts != null) accent else null) {
        Column(Modifier.fillMaxWidth().heightIn(min = 122.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(
                        Modifier.size(24.dp).clip(CircleShape).background(accent.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(15.dp),
                            tint = accent)
                    }
                    Text(stringResource(R.string.ui_power), style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (zoneIndex != null) {
                    Surface(
                        shape = CircleShape,
                        color = accent.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f))
                    ) {
                        Text(
                            stringResource(rideZoneLabels[zoneIndex]),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = accent,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                        )
                    }
                }
            }
            if (watts != null) {
                BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    val fontScale = LocalDensity.current.fontScale
                    val fontSize = minOf(80f, maxWidth.value / fontScale / (watts.toString().length * .64f + 1f)).sp
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(watts.toString(), Modifier.alignByBaseline(), fontSize = fontSize,
                            lineHeight = fontSize * 1.06f, fontWeight = FontWeight.ExtraBold,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.displayLarge.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurface)
                        Text(stringResource(R.string.ui_watts), Modifier.alignByBaseline(),
                            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                            color = accent)
                    }
                }
            } else Text(noData, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant)

            if (ftpWatts != null && ftpWatts > 0) {
                Spacer(Modifier.height(2.dp))
                Row(
                    Modifier.fillMaxWidth().height(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RideColors.powerZones.forEachIndexed { idx, zColor ->
                        val active = zoneIndex == idx
                        val barColor = if (eInk) {
                            MaterialTheme.colorScheme.onSurface.copy(alpha = if (active) 1f else 0.28f)
                        } else zColor.copy(alpha = if (active) 1f else 0.22f)
                        val barHeight by animateDpAsState(
                            if (active) 7.dp else 4.dp,
                            animationSpec = if (eInk) snap() else tween(220), label = "ZoneBarH")
                        Box(
                            Modifier.weight(1f).height(barHeight).clip(CircleShape)
                                .background(barColor)
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ErgControls(
    trainer: GattDeviceState,
    preference: ErgTargetUi = ErgTargetUi(target = trainer.lastRequestedTarget ?: 100, loaded = true, profile = trainer.capabilities.powerRange),
    edit: (Int) -> Unit = {},
    rememberApplied: (Int) -> Unit = {},
    locked: Boolean = false,
    send: (Int) -> Unit,
) {
    val state = trainer.control
    val profile = state.capabilities.powerRange
    val view = LocalView.current
    val target = preference.target
    var dialog by rememberSaveable(trainer.device?.address) { mutableStateOf(false) }
    var input by rememberSaveable(trainer.device?.address) { mutableStateOf("") }
    val ready = preference.loaded && preference.address == trainer.device?.address &&
        profile != null && preference.profile == profile
    val enabled = !locked && ready && trainer.connection.readyForRide() && state.canSend && profile?.accepts(target) == true
    if (dialog) {
        val valid = profile?.let { parseErgTarget(input, it) }
        AlertDialog(onDismissRequest = { dialog = false },
            title = { Text(stringResource(R.string.erg_set_target)) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                profile?.let { Text(stringResource(R.string.erg_available_range, it.minErgWatts, it.maxErgWatts))
                    Text(stringResource(R.string.control_increment, it.incrementWatts)) }
                OutlinedTextField(value = input,
                    onValueChange = { text -> if (text.all { it in '0'..'9' }) input = text },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    label = { Text(stringResource(R.string.ui_watts)) }, isError = valid == null)
            } },
            confirmButton = { TextButton(enabled = valid != null && ready, onClick = { valid?.let(edit); dialog = false }) { Text(stringResource(R.string.erg_confirm)) } },
            dismissButton = { TextButton(onClick = { dialog = false }) { Text(stringResource(R.string.erg_cancel)) } })
    }
    RideLabCard(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                Text(stringResource(R.string.ui_erg), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.ui_requested_target,
                    state.requestedWatts?.let { stringResource(R.string.power_value, it) } ?: stringResource(R.string.value_placeholder)),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val inline = maxWidth >= 264.dp && LocalDensity.current.fontScale <= 1.25f
                val applyButton: @Composable (Modifier) -> Unit = { applyModifier ->
                    Button(
                        onClick = { view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK); rememberApplied(target); send(target) },
                        enabled = enabled, modifier = applyModifier.heightIn(min = 48.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp), shape = RoundedCornerShape(14.dp)
                    ) {
                        Text(stringResource(R.string.ui_apply_target), fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalIconButton(
                            onClick = { view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); profile?.let { edit(adjustedErgTarget(target, -5, it)) } },
                            enabled = !locked && ready && target > (profile?.minErgWatts ?: 0), modifier = Modifier.size(48.dp)
                        ) { Icon(Icons.Rounded.Remove, contentDescription = stringResource(R.string.fec_minus)) }
                        Surface(
                            onClick = { input = target.toString(); dialog = true },
                            enabled = !locked && ready,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.6f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f))
                        ) {
                            Row(
                                Modifier.padding(horizontal = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(stringResource(R.string.power_value, target), style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, maxLines = 1,
                                    color = if (ready) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                                if (ready) {
                                    Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(14.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        FilledTonalIconButton(
                            onClick = { view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); profile?.let { edit(adjustedErgTarget(target, 5, it)) } },
                            enabled = !locked && ready && target < (profile?.maxErgWatts ?: 0), modifier = Modifier.size(48.dp)
                        ) { Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.fec_plus)) }
                        if (inline) applyButton(Modifier.widthIn(min = 84.dp))
                    }
                    if (!inline) applyButton(Modifier.fillMaxWidth())
                }
            }
            if (preference.failed) Text(stringResource(R.string.erg_preference_error), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) { TrainerControlSummary(state) }
            if (profile != null && !profile.accepts(target)) Text(stringResource(R.string.control_invalid_target), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
    }
}
