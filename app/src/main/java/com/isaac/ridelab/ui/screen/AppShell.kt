package com.isaac.ridelab.ui.screen

import com.isaac.ridelab.ui.theme.RideAlertDialog as AlertDialog
import androidx.activity.compose.BackHandler
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.automirrored.rounded.DirectionsBike
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Alignment
import com.isaac.ridelab.ui.theme.RideLabCard
import com.isaac.ridelab.ui.theme.SettingRow
import com.isaac.ridelab.ui.theme.LocalRideDisplayProfile
import com.isaac.ridelab.R
import com.isaac.ridelab.data.model.DiscoveredDevice
import com.isaac.ridelab.locale.AppLocale

import com.isaac.ridelab.ui.settings.*
import com.isaac.ridelab.ui.cyclingclaw.CyclingClawViewModel
import com.isaac.ridelab.ui.cyclingclaw.CyclingClawCalendarScreen
import com.isaac.ridelab.cyclingclaw.todayPendingCourses
import java.time.LocalDate
import com.isaac.ridelab.ui.route.*
import com.isaac.ridelab.ui.shared.BackgroundRecordingProtection
import com.isaac.ridelab.ui.shared.OverlayControl
import com.isaac.ridelab.ui.shared.rememberBatteryOptimizationExemption
import com.isaac.ridelab.ui.ride.*

internal enum class Destination(val title: Int) { HOME(R.string.ui_home), RIDE(R.string.ui_ride), HISTORY(R.string.history_title), CYCLINGCLAW(R.string.cyclingclaw_title), SETTINGS(R.string.ftp_settings) }

@Composable
fun AppShell(devices: DevicesViewModel, history: HistoryViewModel, ftp: FtpViewModel, erg: ErgTargetViewModel,
    connectTrainer: (DiscoveredDevice) -> Unit, connectHr: (DiscoveredDevice) -> Unit,
    startRide: () -> Unit, scan: () -> Unit, appSettings: () -> Unit, bluetoothSettings: () -> Unit, locationSettings: () -> Unit,
    language: (String) -> Unit, enableOverlay: () -> Unit = {}, exportCsv: (Long, Long) -> Unit = { _, _ -> },
    startWorkout: (com.isaac.ridelab.workout.WorkoutId) -> Unit = devices::startWorkout,
    appearanceModel: AppearanceViewModel,
    samplingModel: SamplingSettingsViewModel,
    routeModel: SimulatedRouteViewModel,
    startSimulatedRoute: (com.isaac.ridelab.data.model.SimulatedRouteRef) -> Unit = {},
    startWorkoutByKey: (String) -> Unit = devices::startWorkoutByKey,
    workoutLibrary: com.isaac.ridelab.ui.workout.WorkoutLibraryViewModel? = null,
    cyclingClawModel: CyclingClawViewModel,
    cyclingClawContent: @Composable () -> Unit = {},
    connectPowerMeter1: (DiscoveredDevice) -> Unit = {},
    connectPowerMeter2: (DiscoveredDevice) -> Unit = {},
    setWorkoutOrientation: (Boolean?) -> Unit = {}) {
    val eInk = LocalRideDisplayProfile.current.isEInk
    val overlayPreferences by appearanceModel.overlayPreferences.collectAsState()
    val appearance by appearanceModel.state.collectAsState()
    val selectedLanguage by appearanceModel.language.collectAsState()
    val samplingHz by samplingModel.samplingHz.collectAsState()
    val routeState by routeModel.state.collectAsState()
    val cyclingClawState by cyclingClawModel.state.collectAsState()
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    LaunchedEffect(configuration) { appearanceModel.refreshLanguage() }
    var destination by rememberSaveable { mutableStateOf(Destination.HOME) }
    var library by rememberSaveable { mutableStateOf(false) }
    var routeLibrary by rememberSaveable { mutableStateOf(false) }
    var calendar by rememberSaveable { mutableStateOf(false) }
    var deviceList by rememberSaveable { mutableStateOf(false) }
    var picker by rememberSaveable { mutableStateOf<Int?>(null) }
    var calendarRideSessionId by rememberSaveable { mutableStateOf<Long?>(null) }
    var screenFlipped by rememberSaveable { mutableStateOf(false) }
    val holder = rememberSaveableStateHolder()
    val trainer by devices.trainerState.collectAsStateWithLifecycle()
    val hr by devices.heartRateState.collectAsStateWithLifecycle()
    val powerMeter1 by devices.powerMeter1State.collectAsStateWithLifecycle()
    val powerMeter2 by devices.powerMeter2State.collectAsStateWithLifecycle()
    val resumableRide by devices.resumableRideState.collectAsState()
    val ride by devices.rideState.collectAsStateWithLifecycle()
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    LaunchedEffect(ride.simulatedRoute?.id) {
        ride.simulatedRoute?.let { routeModel.ensureActiveRoute(it.id) }
    }
    val streetViewBucket = ride.virtualDistanceMeters?.let { (it / 25.0).toInt() }
    LaunchedEffect(destination, ride.simulatedRoute?.id, ride.phase, streetViewBucket,
        lifecycleState, routeState.streetViewEnabled, routeState.activeRoute?.summary?.id) {
        val onRideScreen = destination == Destination.RIDE
        val activeRoute = routeState.activeRoute?.takeIf { it.summary.id == ride.simulatedRoute?.id }
        if (!eInk && onRideScreen && ride.phase == com.isaac.ridelab.service.RidePhase.ACTIVE &&
            lifecycleState.isAtLeast(Lifecycle.State.STARTED) &&
            routeState.streetViewEnabled && activeRoute != null) {
            ride.virtualDistanceMeters?.let { routeModel.requestStreetViewAt(it) }
        } else if (eInk || !onRideScreen || ride.phase != com.isaac.ridelab.service.RidePhase.ACTIVE &&
            ride.phase != com.isaac.ridelab.service.RidePhase.PAUSED) {
            routeModel.clearStreetView()
        }
    }
    // A calendar download finishes asynchronously; only then navigate to the ride.
    LaunchedEffect(cyclingClawState.calendarStartKey) {
        val key = cyclingClawState.calendarStartKey ?: return@LaunchedEffect
        calendar = false
        destination = Destination.RIDE
        startWorkoutByKey(key)
        cyclingClawModel.consumeCalendarStart()
    }
    // Only a COMPLETED linked session marks a calendar event complete.
    LaunchedEffect(ride.phase, ride.sessionId) {
        val activeSessionId = ride.sessionId
        if (activeSessionId != null) calendarRideSessionId = activeSessionId
        if (ride.phase == com.isaac.ridelab.service.RidePhase.IDLE && calendarRideSessionId != null) {
            val endedSessionId = calendarRideSessionId
            calendarRideSessionId = null
            cyclingClawModel.onCalendarRideFinished(endedSessionId!!)
        }
    }
    // Keep today's unfinished courses fresh when the user returns Home (quiet on errors).
    LaunchedEffect(destination, calendar, cyclingClawState.initialized, cyclingClawState.signedIn) {
        if (destination == Destination.HOME && !calendar && cyclingClawState.initialized &&
            cyclingClawState.signedIn) {
            cyclingClawModel.refreshCourses(reportFailure = false)
        }
    }
    val backgroundContext = LocalContext.current
    val batteryOptimizationExempt = rememberBatteryOptimizationExemption()
    var showBackgroundPrompt by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(ride.phase, batteryOptimizationExempt) {
        if (ride.phase == com.isaac.ridelab.service.RidePhase.ACTIVE &&
            BackgroundRecordingProtection.isOplusDevice() && !batteryOptimizationExempt) {
            showBackgroundPrompt = true
        }
    }
    if (showBackgroundPrompt) {
        AlertDialog(
            onDismissRequest = { showBackgroundPrompt = false },
            title = { Text(stringResource(R.string.background_recording_prompt_title)) },
            text = { Text(stringResource(R.string.background_recording_prompt_text)) },
            confirmButton = {
                TextButton(onClick = {
                    showBackgroundPrompt = false
                    BackgroundRecordingProtection.requestExemption(backgroundContext)
                }) { Text(stringResource(R.string.background_recording_action)) }
            },
            dismissButton = {
                TextButton(onClick = { showBackgroundPrompt = false }) {
                    Text(stringResource(R.string.background_recording_later))
                }
            },
        )
    }
    val view = LocalView.current
    DisposableEffect(view, ride.phase, eInk) {
        val previous = view.keepScreenOn
        // E-Ink keeps its last image without backlight; let the system timeout put the
        // display and UI to sleep while the foreground service continues recording.
        view.keepScreenOn = ride.phase == com.isaac.ridelab.service.RidePhase.ACTIVE && !eInk
        onDispose { view.keepScreenOn = previous }
    }
    // A Strava reconnect happens on the website (or another app), so a segment
    // read that failed before can otherwise leave a stale error on a live ride.
    LaunchedEffect(lifecycleState, destination) {
        if (lifecycleState.isAtLeast(Lifecycle.State.RESUMED) && destination == Destination.RIDE &&
            routeState.stravaSegmentsError != null) {
            routeModel.retryStravaSegments()
        }
    }
    val workout by devices.workoutState.collectAsStateWithLifecycle()
    val eInkWorkoutActive = eInk && destination == Destination.RIDE && ride.ongoing &&
        workout.phase in setOf(com.isaac.ridelab.workout.WorkoutPhase.ACTIVE,
            com.isaac.ridelab.workout.WorkoutPhase.PAUSED) && workout.definition != null
    val eInkRideActive = eInk && destination == Destination.RIDE && ride.ongoing
    var rideChromeVisible by rememberSaveable { mutableStateOf(false) }
    var rideControlsVisible by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(eInkRideActive) {
        rideChromeVisible = false
        rideControlsVisible = false
    }
    LaunchedEffect(eInkWorkoutActive, screenFlipped) {
        setWorkoutOrientation(if (eInkWorkoutActive) screenFlipped else null)
        if (!eInkWorkoutActive && screenFlipped) screenFlipped = false
    }
    val libraryRequested by (workoutLibrary?.libraryRequested ?: remember { MutableStateFlow(false) }).collectAsState()
    LaunchedEffect(libraryRequested) {
        if (libraryRequested) {
            library = true
            workoutLibrary?.consumeLibraryRequest()
        }
    }
    val rampResult by devices.rampResult.collectAsState()
    LaunchedEffect(rampResult?.phase) {
        if (rampResult?.phase == com.isaac.ridelab.workout.RampReviewPhase.ACCEPTED) ftp.refresh()
    }
    val ready by devices.serviceReady.collectAsState()
    val overlay by devices.overlayState.collectAsState()
    val scanState by devices.scanner.state.collectAsState()
    val historyState by history.state.collectAsState()
    val csvExport by history.csvExport.collectAsState()
    val stravaUpload by history.stravaUpload.collectAsState()
    val intervalsUpload by history.intervalsUpload.collectAsState()
    val deleting by history.deleting.collectAsState()
    val chartState by history.charts.collectAsState()
    val ergState by erg.state.collectAsState()
    val ergAssistState by devices.ergAssistState.collectAsState()
    LaunchedEffect(trainer.device?.address, trainer.capabilities.powerRange) {
        erg.select(trainer.device?.address, trainer.lastRequestedTarget, trainer.capabilities.powerRange)
    }
    LaunchedEffect(ergAssistState.lastTargetW) {
        ergAssistState.lastTargetW?.let { watts ->
            erg.edit(watts)
            erg.rememberApplied(watts)
        }
    }
    val ftpState by ftp.state.collectAsState()
    BackHandler(destination != Destination.HOME || routeLibrary) {
        routeLibrary = false
        destination = Destination.HOME
    }
    picker?.let { role ->
        val selectedAddress = when (role) {
            R.string.ui_heart_rate -> hr.device?.address
            R.string.role_power_meter_1 -> powerMeter1.device?.address
            R.string.role_power_meter_2 -> powerMeter2.device?.address
            else -> trainer.device?.address
        }
        val active = when (role) {
            R.string.ui_heart_rate -> hr.isActive
            R.string.role_power_meter_1 -> powerMeter1.isActive
            R.string.role_power_meter_2 -> powerMeter2.isActive
            else -> trainer.isActive
        }
        val connect = when (role) {
            R.string.ui_heart_rate -> connectHr
            R.string.role_power_meter_1 -> connectPowerMeter1
            R.string.role_power_meter_2 -> connectPowerMeter2
            else -> connectTrainer
        }
        DevicePicker(role, scanState, selectedAddress, active, connect,
            scan, devices.scanner::stop, appSettings, bluetoothSettings, locationSettings, { picker = null })
    }
    Scaffold(topBar = {
        if (destination == Destination.RIDE && (!eInkRideActive || rideChromeVisible)) {
            Column(Modifier.statusBarsPadding().padding(horizontal = 16.dp)) {
                RideToolbar(overlay, ready && ride.ongoing, overlayPreferences,
                    enableOverlay, { devices.setOverlay(false) }, appearanceModel::saveOverlay)
            }
        }
    }, bottomBar = {
        if (!eInkRideActive || rideChromeVisible) {
            AppNavigationBar(destination) { library = false; routeLibrary = false; calendar = false; deviceList = false; destination = it }
        }
    }) { padding ->
        holder.SaveableStateProvider(destination.name) {
            val modifier = Modifier.padding(padding)
            if (deviceList) {
                DeviceListScreen(
                    trainer = trainer, hr = hr, powerMeter1 = powerMeter1, powerMeter2 = powerMeter2,
                    onBack = { deviceList = false },
                    onChooseTrainer = { picker = R.string.role_trainer },
                    onChooseHr = { picker = R.string.ui_heart_rate },
                    onChoosePowerMeter1 = { picker = R.string.role_power_meter_1 },
                    onChoosePowerMeter2 = { picker = R.string.role_power_meter_2 },
                    onDisconnectTrainer = devices::disconnectTrainer,
                    onDisconnectHr = devices::disconnectHeartRate,
                    onDisconnectPowerMeter1 = devices::disconnectPowerMeter1,
                    onDisconnectPowerMeter2 = devices::disconnectPowerMeter2,
                    modifier = modifier,
                )
            } else if (routeLibrary) {
                val blocked = when {
                    ready && ride.phase in setOf(com.isaac.ridelab.service.RidePhase.IDLE,
                        com.isaac.ridelab.service.RidePhase.ERROR) && workout.controlsTrainer -> R.string.simulated_route_busy_ride
                    !ready -> R.string.ride_service_waiting
                    ride.phase !in setOf(com.isaac.ridelab.service.RidePhase.IDLE,
                        com.isaac.ridelab.service.RidePhase.ERROR) -> R.string.simulated_route_busy_ride
                    !trainer.connection.readyForRide() -> R.string.simulated_route_need_trainer
                    !trainer.capabilities.indoorSimulation -> R.string.simulated_route_no_simulation_support
                    else -> null
                }
                SimulatedRouteRoute(
                    model = routeModel,
                    startBlockedReason = blocked,
                    onBack = { routeLibrary = false },
                    onOpenCyclingClaw = { routeLibrary = false; destination = Destination.CYCLINGCLAW },
                    onStart = { ref ->
                        routeLibrary = false
                        destination = Destination.RIDE
                        startSimulatedRoute(ref)
                    },
                    modifier = modifier
                )
            } else if (library) {
                val canRunWorkout = ready && trainer.control.canWorkout &&
                    ride.phase in setOf(com.isaac.ridelab.service.RidePhase.IDLE, com.isaac.ridelab.service.RidePhase.ERROR) && !workout.controlsTrainer
                if (workoutLibrary != null) {
                    com.isaac.ridelab.ui.workout.WorkoutLibraryRoute(
                        model = workoutLibrary,
                        ftp = ftpState,
                        trainerReady = canRunWorkout,
                        control = trainer.control,
                        close = { library = false },
                        settings = { library = false; destination = Destination.SETTINGS },
                        startByKey = { key -> library = false; destination = Destination.RIDE; startWorkoutByKey(key) },
                        modifier = modifier
                    )
                } else {
                    WorkoutLibraryScreen(ftpState, canRunWorkout,
                        { library = false }, { library = false; destination = Destination.SETTINGS },
                        { id -> library = false; destination = Destination.RIDE; startWorkout(id) }, modifier, control = trainer.control)
                }
            } else if (calendar) {
                val calendarStartBlocked = !(ready && trainer.control.canWorkout &&
                    ride.phase in setOf(com.isaac.ridelab.service.RidePhase.IDLE,
                        com.isaac.ridelab.service.RidePhase.ERROR) && !workout.controlsTrainer)
                CyclingClawCalendarScreen(
                    state = cyclingClawState,
                    today = LocalDate.now(),
                    startBlocked = calendarStartBlocked,
                    onBack = { calendar = false },
                    onOpenCyclingClaw = { calendar = false; destination = Destination.CYCLINGCLAW },
                    onSync = { cyclingClawModel.refreshCourses() },
                    onStartCourse = { cyclingClawModel.startCalendarCourse(it) },
                    onDeleteCourse = { cyclingClawModel.deleteCourse(it) },
                    onLoadStructure = cyclingClawModel::ensureCourseStructure,
                    onDismissNotice = cyclingClawModel::dismissNotice,
                    modifier = modifier,
                )
            } else
            when (destination) {
                Destination.HOME -> HomeScreen(trainer, hr, ftpState, historyState, ride, ready,
                    { picker = R.string.role_trainer }, { picker = R.string.ui_heart_rate },
                    devices::disconnectTrainer, devices::disconnectHeartRate,
                    { destination = Destination.RIDE; startRide() }, { destination = Destination.RIDE },
                    { destination = Destination.HISTORY }, modifier, { library = true },
                    openSettings = { destination = Destination.SETTINGS },
                    openSimulatedRoutes = { routeLibrary = true },
                    todayTraining = todayPendingCourses(cyclingClawState.courses, LocalDate.now()),
                    calendarSignedIn = cyclingClawState.signedIn,
                    calendarLoading = cyclingClawState.busy,
                    onOpenCalendar = { calendar = true },
                    onOpenDevices = { deviceList = true },
                    resumableRide = resumableRide,
                    onResumeInterruptedRide = { devices.resumeInterruptedRide(); destination = Destination.RIDE },
                    onDiscardInterruptedRide = devices::discardInterruptedRide,
                    powerMeter1 = powerMeter1, powerMeter2 = powerMeter2,
                    selectPowerMeter1 = { picker = R.string.role_power_meter_1 },
                    selectPowerMeter2 = { picker = R.string.role_power_meter_2 },
                    disconnectPowerMeter1 = devices::disconnectPowerMeter1,
                    disconnectPowerMeter2 = devices::disconnectPowerMeter2)
                Destination.RIDE -> RideRoute(
                    RideUiState(trainer, hr, ride, ready, ergState, workout, rampResult, ftpState,
                        powerMeter1 = powerMeter1, powerMeter2 = powerMeter2,
                        ergAssist = ergAssistState), devices, erg,
                    RideNavigationActions(startRide, appSettings, { destination = Destination.SETTINGS },
                        screenFlipped, { screenFlipped = it },
                        rideChromeVisible, { rideChromeVisible = it },
                        rideControlsVisible, { rideControlsVisible = it }), modifier,
                    simulatedRoute = routeState.activeRoute?.takeIf { it.summary.id == ride.simulatedRoute?.id },
                    streetView = routeState.streetView,
                    loadRouteTile = routeModel::loadTile,
                    stravaSegments = routeState.stravaSegments,
                    stravaSegmentsError = routeState.stravaSegmentsError,
                    retryStravaSegments = routeModel::retryStravaSegments)
                Destination.HISTORY -> HistoryScreen(historyState, { destination = Destination.HOME }, history::retry, chartState, history::loadCharts, modifier, deleting, history::deleteRide, csvExport == CsvExportState.WRITING, exportCsv,
                    backupControls = { HistoryBackupControls(history) },
                    stravaUpload = stravaUpload,
                    onUploadStrava = history::uploadStrava,
                    onDismissStravaUploadNotice = history::dismissStravaUploadNotice,
                    intervalsUpload = intervalsUpload,
                    onUploadIntervals = history::uploadIntervals,
                    onDismissIntervalsUploadNotice = history::dismissIntervalsUploadNotice,
                    loadRouteTile = routeModel::loadTile,
                    resumableRide = resumableRide,
                    onResumeInterruptedRide = { id ->
                        if (resumableRide?.sessionId == id) devices.resumeInterruptedRide()
                        else devices.resumeHistoryRide(id)
                        destination = Destination.RIDE
                    },
                    canResumeRide = trainer.connection.readyForRide())
                Destination.CYCLINGCLAW -> Box(modifier.consumeWindowInsets(padding).fillMaxSize()) {
                    cyclingClawContent()
                }
                Destination.SETTINGS -> SettingsDestination(
                    SettingsUiState(ftpState, overlay, ready && ride.ongoing, appearance, selectedLanguage,
                        overlayPreferences, samplingHz = samplingHz),
                    SettingsActions(ftp::save, ftp::saveWeight, language, enableOverlay,
                        { devices.setOverlay(false) }, appearanceModel::onAction, appearanceModel::saveOverlay,
                        samplingModel::select), modifier,
                    extras = { HistoryBackupControls(history, direct = true) })
            }
        }
    }
}

@Composable
internal fun AppNavigationBar(destination: Destination, select: (Destination) -> Unit) {
    // Only ink devices use the icon-only bar; regular phones keep their labels.
    val iconOnly = LocalRideDisplayProfile.current.isEInk
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLowest) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
            Row(
                modifier = Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 8.dp)
                    .selectableGroup(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Destination.entries.forEach { item ->
                    val selected = destination == item
                    val title = stringResource(item.title)
                    val tint = if (selected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                    Column(
                        modifier = Modifier.weight(1f).fillMaxHeight()
                            .selectable(selected = selected, role = Role.Tab,
                                onClick = { select(item) })
                            .semantics { if (iconOnly) contentDescription = title }
                            .padding(top = 2.dp, bottom = 2.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 46.dp, height = 26.dp)
                                .clip(RoundedCornerShape(13.dp))
                                .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                    else androidx.compose.ui.graphics.Color.Transparent),
                            contentAlignment = Alignment.Center,
                        ) {
                            NavigationGlyph(item, tint)
                        }
                        if (!iconOnly) {
                            Text(
                                title,
                                style = MaterialTheme.typography.labelSmall,
                                color = tint,
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NavigationGlyph(
    destination: Destination,
    tint: androidx.compose.ui.graphics.Color = LocalContentColor.current,
) {
    Icon(when (destination) {
        Destination.HOME -> Icons.Rounded.Home
        Destination.RIDE -> Icons.AutoMirrored.Rounded.DirectionsBike
        Destination.HISTORY -> Icons.Rounded.History
        Destination.CYCLINGCLAW -> Icons.Rounded.CloudDownload
        Destination.SETTINGS -> Icons.Rounded.Settings
    }, contentDescription = null, modifier = Modifier.size(22.dp), tint = tint)
}
