package com.isaac.ridelab.service

import com.isaac.ridelab.ui.overlay.RideOverlayState
import com.isaac.ridelab.ui.overlay.RideOverlayWindow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import android.provider.Settings
import android.app.*
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.*
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.content.ContextCompat
import com.isaac.ridelab.MainActivity
import com.isaac.ridelab.RideLabApplication
import com.isaac.ridelab.analytics.SimulationRideSettings
import com.isaac.ridelab.analytics.VirtualDistanceCalculator
import com.isaac.ridelab.analytics.VirtualDistanceTracker
import com.isaac.ridelab.analytics.simulationSettingsFor
import com.isaac.ridelab.data.model.SamplingRate
import com.isaac.ridelab.R
import com.isaac.ridelab.ble.ftms.FtmsClient
import com.isaac.ridelab.ble.BluetoothPermissionPolicy
import com.isaac.ridelab.ble.diagnostics.DeviceDiagnosticsLog
import com.isaac.ridelab.ble.heartrate.HeartRateClient
import com.isaac.ridelab.data.model.*
import com.isaac.ridelab.data.repository.BuiltInSimulatedRoutes
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import com.isaac.ridelab.locale.AppLocale
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import com.isaac.ridelab.workout.*
import com.isaac.ridelab.widget.RideWidgetUpdater
import com.isaac.ridelab.export.StravaWorkoutDescription
import com.isaac.ridelab.ble.fec.ThinkRiderX2MaxProfile
import com.isaac.ridelab.ble.control.ControlOwner
import com.isaac.ridelab.ble.control.ControlStatus
import com.isaac.ridelab.data.repository.LastConnectedDeviceStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first

/** Owns the only trainer, HR and two optional external power-meter clients, including the
 * pre-ride preview connection. Starting a ride promotes this same instance; no GATT
 * objects are migrated/recreated.
 */
class RideRecordingService : Service() {
    private lateinit var trainer: FtmsClient
    private lateinit var heartRate: HeartRateClient
    private lateinit var powerMeter1: FtmsClient
    private lateinit var powerMeter2: FtmsClient
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val session = RideSession { disconnectAll() }
    private val ergAssist: ErgAssistController by lazy {
        ErgAssistController(application, scope) { watts -> applyErgAssistTarget(watts) }
    }
    val rideState get() = session.state
    val ergAssistState get() = ergAssist.state
    val trainerState get() = trainer.state
    val heartRateState get() = heartRate.state
    val powerMeter1State get() = powerMeter1.state
    val powerMeter2State get() = powerMeter2.state
    private val trainerBackoff = ReconnectBackoff()
    private val hrBackoff = ReconnectBackoff()
    private val powerMeter1Backoff = ReconnectBackoff()
    private val powerMeter2Backoff = ReconnectBackoff()
    private var trainerRetry: Job? = null
    private var hrRetry: Job? = null
    private var powerMeter1Retry: Job? = null
    private var powerMeter2Retry: Job? = null
    private var trainerWanted: DiscoveredDevice? = null
    private var hrWanted: DiscoveredDevice? = null
    private var powerMeter1Wanted: DiscoveredDevice? = null
    private var powerMeter2Wanted: DiscoveredDevice? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private val binder = LocalBinder()
    private val repository get() = (application as RideLabApplication).rideRepository
    private val recorder by lazy {
        RideRecorder(repository) { sessionId, epoch, elapsed, data ->
            DeviceDiagnosticsLog.rideSample(sessionId, epoch, elapsed, data)
        }
    }
    private val workout: WorkoutController = WorkoutController(ThinkRiderX2MaxProfile) { watts ->
        if (!trainerControlReady) false else {
            Log.i("RideLabWorkout", "Target request watts=$watts step=${workoutState.value.stepIndex}")
            trainer.setTargetPower(watts, ControlOwner.WORKOUT, workoutState.value.controlsTrainer)
        }
    }
    val workoutState get() = workout.state
    private val trainerControlReady: Boolean get() = trainer.state.value.connection in
        setOf(ConnectionState.CONNECTED, ConnectionState.SUBSCRIBING, ConnectionState.STREAMING) && trainer.state.value.control.canWorkout
    private val rampReview get() = (application as RideLabApplication).rampReview
    private var workoutPreparing: Job? = null
    private var workoutJob: Job? = null
    private var pendingWorkout: WorkoutDefinition? = null
    private var pendingSimulatedRoute: SimulatedRouteRef? = null
    private var startup: Job? = null
    private var recording: Job? = null
    private var finalizing: Job? = null
    private var pauseCommit: Job? = null
    private var retainingConnections = false
    private fun rideClock(now: Long = SystemClock.elapsedRealtime()) = rideState.value.recordingClock(now)
    private lateinit var recovery: Deferred<Unit>
    private val mutableOverlay = MutableStateFlow(RideOverlayState.OFF)
    val overlayState = mutableOverlay.asStateFlow()
    private val mutableResumableRide = MutableStateFlow<ResumableRide?>(null)
    val resumableRide = mutableResumableRide.asStateFlow()
    private var pendingResumeRide: ResumableRide? = null
    private var overlayJob: Job? = null
    private var overlayWindow: RideOverlayWindow? = null
    private var simulatedDeviceJob: Job? = null
    private var virtualTracker: VirtualDistanceTracker? = null
    private var activeSimulatedRoute: SimulatedRoute? = null
    private var lastSimulationGradePct: Double? = null
    private var lastSimulationSendAt: Long? = null
    private var simulationCrr: Double = VirtualDistanceCalculator.CRR
    private var simulationCdaM2: Double = VirtualDistanceCalculator.CDA_M2
    private val samplingSettings by lazy { (application as RideLabApplication).samplingSettings }
    private var livePromotionWarned = false
    private var lastLiveNotificationAtMs = 0L

    fun setOverlay(enabled: Boolean) {
        overlayJob?.cancel(); overlayJob = null
        if (!enabled || !rideState.value.ongoing) {
            overlayWindow?.hide(); mutableOverlay.value = RideOverlayState.OFF; return
        }
        overlayJob = scope.launch {
            try {
                var displaySession: Long? = null
                var displayFtp: Int? = null
                while (isActive && rideState.value.ongoing) {
                    val id = rideState.value.sessionId
                    if (id != displaySession) {
                        displayFtp = id?.let { repository.analyticsSession(it)?.analyticsFtpWatts }
                        displaySession = id
                    }
                    if (!Settings.canDrawOverlays(this@RideRecordingService)) {
                        overlayWindow?.hide(); mutableOverlay.value = RideOverlayState.PERMISSION_REQUIRED; break
                    }
                    if (overlayWindow == null) overlayWindow = RideOverlayWindow(this@RideRecordingService) { setOverlay(false) }
                    val locked = getSystemService(KeyguardManager::class.java).isKeyguardLocked
                    val interactive = getSystemService(PowerManager::class.java).isInteractive
                    if (locked || !interactive) overlayWindow?.hide()
                    else if (overlayWindow?.show(liveSnapshot(SystemClock.elapsedRealtime()), rideState.value,
                            keepScreenOn = rideState.value.phase == RidePhase.ACTIVE, ftpWatts = displayFtp) != true) {
                        mutableOverlay.value = RideOverlayState.FAILED
                        break
                    }
                    ensureActive()
                    mutableOverlay.value = RideOverlayState.VISIBLE
                    delay(1000)
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                Log.e("RideLabOverlay", "Overlay failed", e)
                overlayWindow?.hide(); mutableOverlay.value = RideOverlayState.FAILED
            }
        }
    }

    private var destroyed = false
    private var recordingError: Exception? = null
    private val lastConnectedDevices get() = (application as RideLabApplication).lastConnectedDevices

    inner class LocalBinder : Binder() { val service get() = this@RideRecordingService }

    override fun onCreate() {
        super.onCreate()
        trainer = FtmsClient(this, diagnosticRole = "trainer")
        heartRate = HeartRateClient(this)
        powerMeter1 = FtmsClient(this, diagnosticRole = "powerMeter1")
        powerMeter2 = FtmsClient(this, diagnosticRole = "powerMeter2")
        Log.i(TAG, "Service created; sole BLE owner")
        trackRecentDevice(LastConnectedDeviceStore.TRAINER, trainer.state.map { it.device to it.connection })
        trackRecentDevice(LastConnectedDeviceStore.HEART_RATE, heartRate.state.map { it.device to it.connection })
        trackRecentDevice(LastConnectedDeviceStore.POWER_METER_1, powerMeter1.state.map { it.device to it.connection })
        trackRecentDevice(LastConnectedDeviceStore.POWER_METER_2, powerMeter2.state.map { it.device to it.connection })
        scope.launch { rideState.map { it.phase }.distinctUntilChanged().collect { if (!rideState.value.ongoing) setOverlay(false) } }
        recovery = scope.async {
            try {
                val active = repository.activeSession()
                if (active != null) {
                    val last = repository.historySamples(active.id).lastOrNull()
                    val elapsed = maxOf(active.durationMillis, last?.elapsedMillis ?: 0L)
                    mutableResumableRide.value = ResumableRide(
                        sessionId = active.id,
                        startTimeEpochMillis = active.startTimeEpochMillis,
                        elapsedMillis = elapsed,
                        simulatedRouteId = active.simulatedRouteId,
                        simulatedRouteName = active.simulatedRouteName,
                    )
                    Log.i(TAG, "Resumable interrupted sessionId=${active.id} elapsedMs=$elapsed")
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                Log.e(TAG, "Interrupted ride recovery failed", error)
            }
        }
        scope.launch {
            trainer.state.collect { value ->
                val before = workoutState.value.phase
                val now = rideClock()
                if (value.connection in setOf(ConnectionState.DISCONNECTED, ConnectionState.FAILED)) workout.unavailable(now)
                else if (value.control.status == ControlStatus.FAILED) workout.controlFailed(now)
                if (before == WorkoutPhase.ACTIVE && workoutState.value.phase == WorkoutPhase.PAUSED)
                    Log.w("RideLabWorkout", "Auto-pause issue=${workoutState.value.issue}; explicit resume required")
            }
        }
        scope.launch {
            trainer.state.map { it.connection to it.issue?.reason }.distinctUntilChanged().collect { (connection, failure) ->
                if (connection == ConnectionState.FAILED) reconnectTrainer(failure)
                stopRetainedPreviewIfDisconnected()
            }
        }
        scope.launch {
            heartRate.state.map { it.connection to it.issue?.reason }.distinctUntilChanged().collect { (connection, failure) ->
                if (connection == ConnectionState.FAILED) reconnectHeartRate(failure)
                stopRetainedPreviewIfDisconnected()
            }
        }
        scope.launch {
            powerMeter1.state.map { it.connection to it.issue?.reason }.distinctUntilChanged().collect { (connection, failure) ->
                if (connection == ConnectionState.FAILED) reconnectPowerMeter1(failure)
                stopRetainedPreviewIfDisconnected()
            }
        }
        scope.launch {
            powerMeter2.state.map { it.connection to it.issue?.reason }.distinctUntilChanged().collect { (connection, failure) ->
                if (connection == ConnectionState.FAILED) reconnectPowerMeter2(failure)
                stopRetainedPreviewIfDisconnected()
            }
        }
    }

    override fun onBind(intent: Intent) = binder

    /**
     * Called only when the UI returns to the foreground. Explicit user disconnects clear
     * the corresponding stored role, while minimizing preserves it. Never interrupts an
     * active ride or an in-progress connection.
     */
    fun reconnectRecentDevices() {
        if (rideState.value.phase !in setOf(RidePhase.IDLE, RidePhase.ACTIVE, RidePhase.PAUSED)) return
        val recent = lastConnectedDevices
        if (!trainer.state.value.isActive) {
            (trainerWanted ?: recent.read(LastConnectedDeviceStore.TRAINER))?.let { connectTrainer(it) }
        }
        if (!heartRate.state.value.isActive) {
            (hrWanted ?: recent.read(LastConnectedDeviceStore.HEART_RATE))?.let { connectHeartRate(it) }
        }
        if (!powerMeter1.state.value.isActive) {
            (powerMeter1Wanted ?: recent.read(LastConnectedDeviceStore.POWER_METER_1))?.let { connectPowerMeter1(it) }
        }
        if (!powerMeter2.state.value.isActive) {
            (powerMeter2Wanted ?: recent.read(LastConnectedDeviceStore.POWER_METER_2))?.let { connectPowerMeter2(it) }
        }
    }

    private fun trackRecentDevice(role: String, states: Flow<Pair<DiscoveredDevice?, ConnectionState>>) {
        scope.launch {
            states.distinctUntilChanged().collect { (device, connection) ->
                if (device != null && !SimulatedDevices.isSimulated(device.address) &&
                    connection in setOf(ConnectionState.CONNECTED, ConnectionState.SUBSCRIBING, ConnectionState.STREAMING)) {
                    lastConnectedDevices.save(role, device)
                }
            }
        }
    }

    fun connectTrainer(device: DiscoveredDevice) {
        if (trainer.state.value.isActive && trainer.state.value.device?.address == device.address) return
        workout.unavailable(rideClock())
        trainerRetry?.cancel(); trainerBackoff.reset(); trainerWanted = device
        if (device.address == SimulatedDevices.T3_ADDRESS) {
            trainer.startSimulatedT3()
            ensureSimulatedDeviceLoop()
        } else trainer.connect(device)
    }

    fun connectHeartRate(device: DiscoveredDevice) {
        if (heartRate.state.value.isActive && heartRate.state.value.device?.address == device.address) return
        hrRetry?.cancel(); hrBackoff.reset(); hrWanted = device
        if (device.address == SimulatedDevices.HEART_RATE_ADDRESS) {
            heartRate.startSimulatedHeartRate()
            ensureSimulatedDeviceLoop()
        } else heartRate.connect(device)
    }

    fun connectPowerMeter1(device: DiscoveredDevice) {
        if (powerMeter1.state.value.isActive && powerMeter1.state.value.device?.address == device.address) return
        powerMeter1Retry?.cancel(); powerMeter1Backoff.reset(); powerMeter1Wanted = device
        if (device.address == SimulatedDevices.POWER_METER_1_ADDRESS) {
            powerMeter1.startSimulatedPowerMeter(1)
            ensureSimulatedDeviceLoop()
        } else powerMeter1.connect(device)
    }

    fun connectPowerMeter2(device: DiscoveredDevice) {
        if (powerMeter2.state.value.isActive && powerMeter2.state.value.device?.address == device.address) return
        powerMeter2Retry?.cancel(); powerMeter2Backoff.reset(); powerMeter2Wanted = device
        if (device.address == SimulatedDevices.POWER_METER_2_ADDRESS) {
            powerMeter2.startSimulatedPowerMeter(2)
            ensureSimulatedDeviceLoop()
        } else powerMeter2.connect(device)
    }

    /** Debug-only synthetic T3/HR stream (250 ms) used to exercise simulated-route rides. */
    private fun ensureSimulatedDeviceLoop() {
        if (simulatedDeviceJob?.isActive == true) return
        simulatedDeviceJob = scope.launch {
            val origin = SystemClock.elapsedRealtime()
            while (isActive) {
                val now = SystemClock.elapsedRealtime()
                val second = (now - origin) / 1000.0
                val trainerSimulated = trainer.state.value.isActive &&
                    trainer.state.value.device?.address == SimulatedDevices.T3_ADDRESS
                val heartRateSimulated = heartRate.state.value.isActive &&
                    heartRate.state.value.device?.address == SimulatedDevices.HEART_RATE_ADDRESS
                val powerMeter1Simulated = powerMeter1.state.value.isActive &&
                    powerMeter1.state.value.device?.address == SimulatedDevices.POWER_METER_1_ADDRESS
                val powerMeter2Simulated = powerMeter2.state.value.isActive &&
                    powerMeter2.state.value.device?.address == SimulatedDevices.POWER_METER_2_ADDRESS
                if (!trainerSimulated && !heartRateSimulated && !powerMeter1Simulated && !powerMeter2Simulated) break
                if (trainerSimulated) {
                    val power = (190.0 + 28.0 * sin(second / 7.0) + 6.0 * sin(second / 1.3))
                        .roundToInt().coerceAtLeast(30)
                    val cadence = 84.0 + 6.0 * sin(second / 9.0)
                    val speed = 31.0 + 2.0 * sin(second / 8.0)
                    trainer.updateSimulatedMetrics(now, power, cadence, speed)
                }
                if (heartRateSimulated) {
                    val bpm = (134.0 + 12.0 * (1.0 - exp(-second / 70.0)) + 5.0 * sin(second / 5.0))
                        .roundToInt().coerceIn(80, 190)
                    heartRate.updateSimulatedHeartRate(now, bpm)
                }
                val simulatedBase = 190.0 + 28.0 * sin(second / 7.0) + 6.0 * sin(second / 1.3)
                if (powerMeter1Simulated) {
                    powerMeter1.updateSimulatedPowerMeter(now, (simulatedBase + 4.0).roundToInt())
                }
                if (powerMeter2Simulated) {
                    powerMeter2.updateSimulatedPowerMeter(now, (simulatedBase + 1.0).roundToInt())
                }
                delay(250)
            }
        }
    }

    fun disconnectTrainer() {
        workout.unavailable(rideClock())
        trainerWanted = null; trainerRetry?.cancel(); trainerRetry = null
        trainer.disconnect()
        stopRetainedPreviewIfDisconnected()
    }

    fun disconnectHeartRate() {
        hrWanted = null; hrRetry?.cancel(); hrRetry = null
        heartRate.disconnect()
        stopRetainedPreviewIfDisconnected()
    }

    fun disconnectPowerMeter1() {
        powerMeter1Wanted = null; powerMeter1Retry?.cancel(); powerMeter1Retry = null
        powerMeter1.disconnect()
        stopRetainedPreviewIfDisconnected()
    }

    fun disconnectPowerMeter2() {
        powerMeter2Wanted = null; powerMeter2Retry?.cancel(); powerMeter2Retry = null
        powerMeter2.disconnect()
        stopRetainedPreviewIfDisconnected()
    }

    fun setTargetPower(watts: Int) {
        if (rideState.value.simulatedRoute != null) {
            Log.w("RideLabWorkout", "ERG target blocked in simulated-route mode"); return
        }
        if (workoutState.value.controlsTrainer || rideState.value.phase == RidePhase.STOPPING) {
            Log.w("RideLabWorkout", "Manual target blocked while workout owns trainer"); return
        }
        if (ergAssistState.value.mode != ErgAssistMode.OFF) {
            Log.i("RideLabErgAssist", "Manual ERG target wins; ending assist")
            ergAssist.stop(ErgAssistIssue.MANUAL_OVERRIDE)
        }
        trainer.setTargetPower(watts, ControlOwner.MANUAL, workoutState.value.controlsTrainer)
    }

    /** The service-owned dispatch used only by the assist controller. */
    private fun applyErgAssistTarget(watts: Int): Boolean {
        if (rideState.value.simulatedRoute != null || workoutState.value.controlsTrainer) return false
        if (rideState.value.phase != RidePhase.ACTIVE) return false
        if (!trainer.state.value.control.canSend) return false
        val accepted = trainer.setTargetPower(watts, ControlOwner.MANUAL, false)
        if (accepted) Log.i("RideLabErgAssist", "Assist target dispatched watts=$watts")
        return accepted
    }

    fun armSmartErg(intent: SmartErgIntent, startingTargetW: Int) {
        if (rideState.value.phase != RidePhase.IDLE || workoutPreparing?.isActive == true ||
            workoutState.value.controlsTrainer || pendingSimulatedRoute != null) return
        ergAssist.stop()
        ergAssist.armSmart(intent, startingTargetW)
    }

    fun armHeartRateLock(targetHrBpm: Int, startingTargetW: Int) {
        if (rideState.value.phase != RidePhase.IDLE || workoutPreparing?.isActive == true ||
            workoutState.value.controlsTrainer || pendingSimulatedRoute != null) return
        ergAssist.stop()
        ergAssist.armHeartRateLock(targetHrBpm, startingTargetW)
    }

    fun disarmErgAssist() {
        Log.i("RideLabErgAssist", "service disarm requested ride=${rideState.value.phase} assist=${ergAssistState.value.mode}/${ergAssistState.value.phase}")
        if (rideState.value.phase == RidePhase.IDLE) ergAssist.disarm()
    }

    fun stopErgAssist() {
        if (rideState.value.phase in setOf(RidePhase.ACTIVE, RidePhase.PAUSED)) ergAssist.stop()
        else if (rideState.value.phase == RidePhase.IDLE) ergAssist.disarm()
    }

    fun requestWorkout(id: WorkoutId) = requestWorkoutByKey(BuiltInWorkouts.keyOf(id))

    fun requestWorkoutByKey(key: String) {
        if (rideState.value.phase !in setOf(RidePhase.IDLE, RidePhase.ERROR) || workoutPreparing?.isActive == true ||
            rampReview.state.value?.phase == RampReviewPhase.APPLYING) return
        ergAssist.stop()
        val definition = (application as RideLabApplication).workoutRepository.find(key) ?: return
        pendingResumeRide = null
        if (!workout.prepare(definition)) return
        workoutPreparing = scope.launch {
            try {
                val ftp = (application as RideLabApplication).ftpSettings.read()
                if (definition.requiresFtp && ftp == null) { workout.fail(WorkoutIssue.FTP_REQUIRED); return@launch }
                if (!trainerControlReady) { workout.fail(WorkoutIssue.TRAINER_UNAVAILABLE); return@launch }
                rampReview.clear()
                pendingWorkout = definition
                pendingSimulatedRoute = null
                beginRide()
                if (rideState.value.phase == RidePhase.ERROR) {
                    pendingWorkout = null; workout.fail(WorkoutIssue.RIDE_FAILED)
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                Log.e("RideLabWorkout", "Preparation failed", e)
                pendingWorkout = null; workout.fail(WorkoutIssue.RIDE_FAILED)
            }
        }
    }
    fun pauseRide() {
        val now = SystemClock.elapsedRealtime()
        if (!session.pause(now)) return
        ergAssist.onPause(rideClock(now))
        val epoch = System.currentTimeMillis()
        val clock = rideClock(now)
        // Mirror the recorder's null-power pause boundary: the boundary sample
        // still closes the ride up to the pause, then the next interval is skipped.
        virtualTracker?.let { tracker ->
            tracker.addSample(clock, null)
            session.updateVirtualDistance(tracker.distanceMeters, tracker.lastSpeedKph)
        }
        workout.pause(clock)
        pauseCommit = scope.launch {
            try { recorder.pause(epoch, clock) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { recordingFailure(e) }
        }
        updateNotification()
        Log.i(TAG, "Ride PAUSED elapsedMs=${rideState.value.elapsedMs(now)}; GATT retained, sampling suspended; ERG target unchanged")
        DeviceDiagnosticsLog.rideEvent("PAUSED elapsedMs=${rideState.value.elapsedMs(now)} phase=${rideState.value.phase}")
    }

    fun resumeRide() {
        val now = SystemClock.elapsedRealtime()
        if (!session.resume(now)) return
        ergAssist.onResume(rideClock(now))
        if (workoutState.value.phase == WorkoutPhase.PAUSED) workout.resume(rideClock(), trainerControlReady)
        updateNotification()
        Log.i(TAG, "Ride ACTIVE resumed; same session and GATT connections")
        DeviceDiagnosticsLog.rideEvent("RESUMED elapsedMs=${rideState.value.elapsedMs(now)}")
    }

    fun pauseWorkout() { pauseRide() }
    fun resumeWorkout() {
        if (rideState.value.phase == RidePhase.PAUSED) resumeRide()
        else if (rideState.value.phase == RidePhase.ACTIVE) workout.resume(rideClock(), trainerControlReady)
        Log.i("RideLabWorkout", "Resume phase=${workoutState.value.phase} step=${workoutState.value.stepIndex}")
    }
    fun skipWorkout() {
        if (rideState.value.phase == RidePhase.ACTIVE) {
            workout.skip(rideClock(), trainerControlReady)
            if (workoutState.value.phase == WorkoutPhase.COMPLETED) endRide()
        }
    }
    fun setWorkoutTargetDispatchEnabled(enabled: Boolean) {
        workout.setTargetDispatchEnabled(enabled, rideClock())
        Log.i("RideLabWorkout", "Target dispatch enabled=$enabled phase=${workoutState.value.phase}")
    }
    fun endWorkout() { endRide() }

    fun uiHidden() {
        Log.i(TAG, "UI hidden phase=${rideState.value.phase} preserve=${session.keepsConnections}")
        session.uiHidden()
    }

    fun requestStart() {
        if (workoutState.value.controlsTrainer) return
        pendingResumeRide = null
        workout.reset(); pendingWorkout = null; pendingSimulatedRoute = null
        beginRide()
    }

    /** Start a map-guided ride: same recording service, but no ERG/workout ownership. */
    fun requestSimulatedRoute(route: SimulatedRouteRef) {
        if (rideState.value.phase !in setOf(RidePhase.IDLE, RidePhase.ERROR)) return
        if (workoutState.value.controlsTrainer || workoutPreparing?.isActive == true) return
        if (rampReview.state.value?.phase == RampReviewPhase.APPLYING) return
        ergAssist.stop()
        pendingResumeRide = null
        workout.reset(); pendingWorkout = null
        pendingSimulatedRoute = route
        beginRide()
    }

    /** Explicit user action: rehydrate the interrupted ACTIVE session as a live ride. */
    fun requestResumeInterruptedRide() {
        val pending = mutableResumableRide.value ?: return
        if (rideState.value.phase !in setOf(RidePhase.IDLE, RidePhase.ERROR)) return
        if (workoutState.value.controlsTrainer || workoutPreparing?.isActive == true) return
        if (rampReview.state.value?.phase == RampReviewPhase.APPLYING) return
        ergAssist.stop()
        workout.reset(); pendingWorkout = null; pendingSimulatedRoute = null
        pendingResumeRide = pending
        beginRide()
    }

    /** Explicit user action: resume an interrupted ride the history page exposes as ABORTED. */
    fun requestResumeHistoryRide(sessionId: Long) {
        if (rideState.value.phase !in setOf(RidePhase.IDLE, RidePhase.ERROR)) return
        ergAssist.stop()
        if (workoutState.value.controlsTrainer || workoutPreparing?.isActive == true) return
        if (rampReview.state.value?.phase == RampReviewPhase.APPLYING) return
        // A live interrupted ACTIVE session must be resumed or discarded first;
        // reactivating another row would collide with the single active slot.
        if (mutableResumableRide.value != null) return
        scope.launch {
            try {
                val stored = repository.analyticsSession(sessionId) ?: return@launch
                if (stored.status != com.isaac.ridelab.data.model.StoredRideStatus.ABORTED) return@launch
                if (!repository.reactivateAbortedSession(sessionId)) {
                    Log.w(TAG, "Could not reactivate aborted sessionId=$sessionId")
                    return@launch
                }
                val samples = repository.historySamples(sessionId)
                val elapsed = maxOf(stored.durationMillis, samples.lastOrNull()?.elapsedMillis ?: 0L)
                pendingResumeRide = ResumableRide(
                    sessionId = sessionId,
                    startTimeEpochMillis = stored.startTimeEpochMillis,
                    elapsedMillis = elapsed,
                    simulatedRouteId = stored.simulatedRouteId,
                    simulatedRouteName = stored.simulatedRouteName,
                )
                workout.reset(); pendingWorkout = null; pendingSimulatedRoute = null
                beginRide()
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) { Log.e(TAG, "Could not resume aborted sessionId=$sessionId", error) }
        }
    }

    /** Explicit user action: abandon the interrupted ACTIVE session. */
    fun discardInterruptedRide() {
        if (rideState.value.phase !in setOf(RidePhase.IDLE, RidePhase.ERROR)) return
        scope.launch {
            try {
                repository.recoverInterrupted()
                pendingResumeRide = null
                mutableResumableRide.value = null
                Log.i(TAG, "Discarded interrupted ride")
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                Log.e(TAG, "Could not discard interrupted ride", error)
            }
        }
    }

    private fun beginRide() {
        if (!session.begin()) return
        recordingError = null
        Log.i(TAG, "Ride STARTING; retaining existing GATT sessions")
        if (BluetoothPermissionPolicy.connectionPermissions().any {
                ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
            }) {
            session.fail(RideError.BLUETOOTH_PERMISSION); return
        }
        val manager = getSystemService(NotificationManager::class.java)
        createChannel()
        if (!manager.areNotificationsEnabled() || manager.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) {
            session.fail(RideError.NOTIFICATIONS_DISABLED); return
        }
        try {
            val action = if (pendingResumeRide != null) RESUME else START
            ContextCompat.startForegroundService(this, Intent(this, RideRecordingService::class.java).setAction(action))
        } catch (error: RuntimeException) {
            Log.e(TAG, "Foreground service start failed", error)
            session.fail(RideError.START_FAILED)
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == END) { endRide(); return START_NOT_STICKY }
        if ((action != START && action != RESUME) || rideState.value.phase != RidePhase.STARTING) {
            if (!session.keepsConnections) stopSelf()
            return START_NOT_STICKY
        }
        val resuming = if (action == RESUME) pendingResumeRide else null
        if (action == RESUME && resuming == null) {
            Log.e(TAG, "Resume requested without a saved interrupted ride")
            session.fail(RideError.START_FAILED)
            return START_NOT_STICKY
        }
        try {
            val startedAt = SystemClock.elapsedRealtime()
            val startEpoch = System.currentTimeMillis()
            startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            // BLE callbacks/reconnect timers must be processed with the display off.
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RideLab:ActiveRide").apply { acquire() }
            retainingConnections = false
            startup = scope.launch {
                try {
                    recovery.await()
                    if (resuming != null) resumeInterruptedRide(resuming, startedAt)
                    else startNewRide(startedAt, startEpoch)
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    recordingFailure(error)
                }
            }
        } catch (error: RuntimeException) {
            Log.e(TAG, "Foreground promotion failed", error)
            session.fail(RideError.START_FAILED)
            if (workoutState.value.controlsTrainer) workout.fail(WorkoutIssue.RIDE_FAILED)
            stopForeground(STOP_FOREGROUND_REMOVE)
            releaseWakeLock()
            stopSelf()
        }
        // An interrupted ACTIVE session is preserved in Room as resumable, never replayed automatically.
        return START_NOT_STICKY
    }

    private suspend fun startNewRide(start: Long, startEpoch: Long) {
        val trainerDevice = trainer.state.value.device
        val hrDevice = heartRate.state.value.device
        val routeForThisRide = pendingSimulatedRoute
        val simulationSetup = routeForThisRide?.let {
            (application as RideLabApplication).simulationSetupSettings.read()
        }
        val calendarEventId = pendingWorkout?.key?.let {
            (application as RideLabApplication).workoutRepository.calendarEventIdFor(it)
        }
        val id = recorder.start(com.isaac.ridelab.data.model.RideSession(
            startTimeEpochMillis = startEpoch, trainerName = trainerDevice?.name,
            trainerAddress = trainerDevice?.address, heartRateSensorName = hrDevice?.name,
            heartRateSensorAddress = hrDevice?.address,
            simulatedRouteId = routeForThisRide?.id,
            simulatedRouteName = routeForThisRide?.name,
            simulationBikeWeightKg = simulationSetup?.bikeWeightKg,
            simulationTirePressurePsi = simulationSetup?.tirePressurePsi,
            simulationCdaM2 = simulationSetup?.cdaM2,
            calendarEventId = calendarEventId), start)
        currentCoroutineContext().ensureActive()
        if (rideState.value.phase == RidePhase.STOPPING) return
        trainerBackoff.reset(); hrBackoff.reset()
        pendingResumeRide = null
        mutableResumableRide.value = null
        pendingSimulatedRoute = null
        session.activate(start, id)
        if (routeForThisRide != null) session.setSimulatedRoute(routeForThisRide)
        val simulatedRoute = routeForThisRide?.let { ref ->
            try { BuiltInSimulatedRoutes.loadById(application, ref.id) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { Log.e(TAG, "Could not load route grade id=${ref.id}", error); null }
        }
        val startedSession = repository.analyticsSession(id)
        val setup = startedSession?.let(::simulationSettingsFor) ?: SimulationRideSettings()
        simulationCrr = setup.crr
        simulationCdaM2 = setup.cdaM2
        virtualTracker = startedSession?.bodyWeightKg
            ?.takeIf { it.isFinite() && it in 20.0..300.0 }
            ?.let { weight -> VirtualDistanceTracker(weight,
                simulatedRoute?.let { route -> route::gradePctAt },
                setup.bikeWeightKg, setup.crr, setup.cdaM2) }
        activeSimulatedRoute = simulatedRoute
        lastSimulationGradePct = null
        lastSimulationSendAt = null
        session.updateVirtualDistance(virtualTracker?.distanceMeters)
        updateNotification()
        Log.i(TAG, "Ride ACTIVE sessionId=$id startedAtElapsedMs=$start trainer=${trainerDevice?.address} hr=${hrDevice?.address}")
        DeviceDiagnosticsLog.rideEvent("ACTIVE sessionId=$id startedAtElapsedMs=$start trainer=${trainerDevice?.address} " +
            "hr=${hrDevice?.address} route=${routeForThisRide?.id} workout=${pendingWorkout?.let { workoutState.value.definition?.id }}")
        if (routeForThisRide == null && pendingWorkout == null) {
            try {
                ergAssist.onRideStarted(id, 0L, trainer.state.value)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                Log.e("RideLabErgAssist", "Could not initialise free-ride assist", error)
                ergAssist.stop(ErgAssistIssue.SERVER)
            }
        } else {
            ergAssist.stop()
        }
        pendingWorkout?.let { definition ->
            pendingWorkout = null
            val snapshot = repository.analyticsSession(id)?.analyticsFtpWatts
            if (!workout.start(snapshot, SystemClock.elapsedRealtime(), start)) {
                Log.e("RideLabWorkout", "Workout refused phase=${workoutState.value.phase} issue=${workoutState.value.issue}")
                endRide(); return
            }
            try {
                // The workout definition is not persisted on its own. Snapshot both
                // the human-readable Strava summary and the structured steps needed
                // to draw the course profile in history.
                val localeContext = AppLocale.activityContext(applicationContext)
                val courseDescription = StravaWorkoutDescription.fromContext(
                    localeContext, definition, snapshot, ThinkRiderX2MaxProfile
                )
                repository.updateWorkoutDescription(id, courseDescription)
                repository.updateWorkoutStructure(
                    id, WorkoutStructureCodec.encode(definition,
                        StravaWorkoutDescription.courseName(localeContext, definition))
                )
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                Log.e("RideLabWorkout", "Could not save course description for session=$id", error)
            }
            Log.i("RideLabWorkout", "Started id=${definition.id} session=$id ftpSnapshot=$snapshot")
            startWorkoutLoop()
        }
        startRecordingLoop(start, id)
        reconnectFailedRoles()
    }

    /**
     * Continue the same Room session. The recorded duration becomes the new
     * timer base (outage time is not counted), and the existing sample history
     * is replayed into the virtual-distance tracker so simulated progress and
     * gradient resume where the rider left off.
     */
    private suspend fun resumeInterruptedRide(pending: ResumableRide, start: Long) {
        val stored = repository.analyticsSession(pending.sessionId)
        if (stored == null || stored.status != com.isaac.ridelab.data.model.StoredRideStatus.ACTIVE) {
            mutableResumableRide.value = null
            pendingResumeRide = null
            throw IllegalStateException("Interrupted session ${pending.sessionId} is no longer resumable")
        }
        val samples = repository.historySamples(stored.id)
        val lastElapsed = maxOf(stored.durationMillis, samples.lastOrNull()?.elapsedMillis ?: 0L)
        val lastEpoch = samples.lastOrNull()?.timestampEpochMillis ?: stored.startTimeEpochMillis
        if (!recorder.resume(stored, lastEpoch, start)) {
            throw IllegalStateException("Could not resume recorder session ${stored.id}")
        }
        currentCoroutineContext().ensureActive()
        if (rideState.value.phase == RidePhase.STOPPING) return

        val routeRef = stored.simulatedRouteId?.let { id ->
            SimulatedRouteRef(id, stored.simulatedRouteName ?: id, 0.0)
        }
        val simulatedRoute = routeRef?.let { ref ->
            try { BuiltInSimulatedRoutes.loadById(application, ref.id) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { Log.e(TAG, "Could not load route grade id=${ref.id}", error); null }
        }
        val setup = simulationSettingsFor(stored)
        simulationCrr = setup.crr
        simulationCdaM2 = setup.cdaM2
        val restoredTracker = stored.bodyWeightKg
            ?.takeIf { it.isFinite() && it in 20.0..300.0 }
            ?.let { weight ->
                VirtualDistanceTracker(weight,
                    simulatedRoute?.let { route -> route::gradePctAt },
                    setup.bikeWeightKg, setup.crr, setup.cdaM2).also { tracker ->
                    for (sample in samples) tracker.addSample(sample.elapsedMillis, sample.trainerPowerWatts)
                }
            }
        virtualTracker = restoredTracker
        activeSimulatedRoute = simulatedRoute
        lastSimulationGradePct = null
        lastSimulationSendAt = null
        trainerBackoff.reset(); hrBackoff.reset()
        pendingResumeRide = null
        pendingWorkout = null
        pendingSimulatedRoute = null
        session.restoreInterrupted(
            nowMs = start,
            sessionId = stored.id,
            elapsedMillis = lastElapsed,
            simulatedRoute = simulatedRoute?.ref() ?: routeRef,
            virtualDistanceMeters = restoredTracker?.distanceMeters,
            virtualSpeedKph = restoredTracker?.lastSpeedKph,
        )
        mutableResumableRide.value = null
        updateNotification()
        Log.i(TAG, "Ride RESUMED sessionId=${stored.id} elapsedMs=$lastElapsed trainer=${trainer.state.value.device?.address}")
        startRecordingLoop(start - lastElapsed, stored.id)
        reconnectFailedRoles()
    }

    private fun reconnectFailedRoles() {
        if (trainer.state.value.connection == ConnectionState.FAILED) reconnectTrainer(trainer.state.value.issue?.reason)
        if (heartRate.state.value.connection == ConnectionState.FAILED) reconnectHeartRate(heartRate.state.value.issue?.reason)
        if (powerMeter1.state.value.connection == ConnectionState.FAILED) reconnectPowerMeter1(powerMeter1.state.value.issue?.reason)
        if (powerMeter2.state.value.connection == ConnectionState.FAILED) reconnectPowerMeter2(powerMeter2.state.value.issue?.reason)
    }

    fun endRide() {
        val endedAt = SystemClock.elapsedRealtime()
        val recordingEnd = rideClock(endedAt)
        val wasPaused = rideState.value.phase == RidePhase.PAUSED
        if (!session.beginStop()) return
        ergAssist.stop()
        Log.i(TAG, "Ride STOPPING: explicit end")
        DeviceDiagnosticsLog.rideEvent("STOPPING session elapsedMs=$recordingEnd wasPaused=$wasPaused")
        workout.finish(recordingEnd, testEnded = true)
        val isRamp = workoutState.value.definition?.rampTest == true
        val ranges = workout.effortRanges()
        val endEpoch = System.currentTimeMillis()
        val last = if (wasPaused) LiveRideData(targetPowerWatts = trainer.state.value.lastRequestedTarget) else liveSnapshot(endedAt)
        finalizing = scope.launch {
            try {
                startup?.join()
                workoutJob?.cancelAndJoin()
                recording?.cancelAndJoin()
                pauseCommit?.join()
                recordingError?.let { throw it }
                val id = checkNotNull(recorder.complete(last, endEpoch, recordingEnd))
                Log.i(TAG, "Recording COMPLETED sessionId=$id endEpoch=$endEpoch")
                DeviceDiagnosticsLog.rideEvent("COMPLETED sessionId=$id endEpoch=$endEpoch endElapsedMs=$recordingEnd")
                resetSimulationResistance()
                if (isRamp) {
                    try {
                        val rows = repository.historySamples(id)
                        val result = withContext(Dispatchers.Default) { RampTestCalculator.calculate(id, rows, ranges) }
                        rampReview.publish(result)
                        Log.i("RideLabWorkout", "Ramp result session=$id best60=${result.best60Watts} estimatedFtp=${result.estimatedFtp}; awaiting explicit acceptance")
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) {
                        Log.e("RideLabWorkout", "Ramp analysis failed; completed ride preserved", e)
                        workout.fail(WorkoutIssue.RESULT_FAILED)
                    }
                }
                session.end() // End recording only; retain the same BLE sessions for the next ride.
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                Log.e(TAG, "Recording completion failed", error)
                resetSimulationResistance()
                session.fail(RideError.RECORDING_FAILED)
            } finally { if (!destroyed) stopRideWork() }
        }
    }

    private fun stopRideWork() {
        ergAssist.stop()
        releaseWakeLock()
        RideWidgetUpdater.publish(applicationContext, rideState.value,
            liveSnapshot(SystemClock.elapsedRealtime()), workoutState.value,
            activeSimulatedRoute, force = true)
        trainerRetry?.cancel(); hrRetry?.cancel(); powerMeter1Retry?.cancel(); powerMeter2Retry?.cancel()
        if (rideState.value.phase == RidePhase.IDLE && (trainer.state.value.isActive || heartRate.state.value.isActive ||
                powerMeter1.state.value.isActive || powerMeter2.state.value.isActive)) {
            retainingConnections = true
            updateNotification()
            Log.i(TAG, "Recording stopped; existing GATT retained in connectedDevice foreground service")
        } else {
            retainingConnections = false
            session.releasePreview()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun stopRetainedPreviewIfDisconnected() {
        if (!retainingConnections || trainer.state.value.isActive || heartRate.state.value.isActive ||
            powerMeter1.state.value.isActive || powerMeter2.state.value.isActive) return
        retainingConnections = false
        session.releasePreview()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        Log.i(TAG, "No retained devices; foreground service stopped")
    }

    private fun updateNotification() {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID,
            notification())
        RideWidgetUpdater.publish(applicationContext, rideState.value,
            liveSnapshot(SystemClock.elapsedRealtime()), workoutState.value,
            activeSimulatedRoute, force = true)
        lastLiveNotificationAtMs = SystemClock.elapsedRealtime()
    }

    private fun liveSnapshot(nowMs: Long) = LiveRideData.snapshot(
        trainer.state.value, heartRate.state.value, nowMs,
        powerMeter1.state.value, powerMeter2.state.value,
    )

    /** Send grade-driven resistance while simulating; throttle to avoid a BLE command per sample. */
    private fun maybeUpdateSimulationGrade(distanceMeters: Double) {
        val route = activeSimulatedRoute ?: return
        if (rideState.value.phase != RidePhase.ACTIVE) return
        if (!trainer.state.value.capabilities.indoorSimulation) return
        val now = SystemClock.elapsedRealtime()
        val grade = route.gradePctAt(distanceMeters)
        val lastGrade = lastSimulationGradePct
        val lastAt = lastSimulationSendAt
        val due = lastGrade == null || kotlin.math.abs(grade - lastGrade) >= 0.1 ||
            lastAt == null || now - lastAt >= 10_000L
        if (!due || (lastAt != null && now - lastAt < 1_000L)) return
        lastSimulationSendAt = now
        if (trainer.setSimulationGrade(grade, simulationCrr, simulationCdaM2)) {
            lastSimulationGradePct = grade
            Log.i(TAG, "Simulation grade sent gradePct=$grade distanceMeters=$distanceMeters")
        } else {
            Log.w(TAG, "Simulation grade rejected gradePct=$grade control=${trainer.state.value.control.status}")
        }
    }

    /** Leave the trainer on flat simulation resistance when a simulated ride stops. */
    private fun resetSimulationResistance() {
        if (activeSimulatedRoute == null) return
        activeSimulatedRoute = null
        lastSimulationGradePct = null
        lastSimulationSendAt = null
        if (trainer.state.value.capabilities.indoorSimulation) {
            if (!trainer.setSimulationGrade(0.0, simulationCrr, simulationCdaM2)) {
                Log.w(TAG, "Simulation reset grade rejected control=${trainer.state.value.control.status}")
            }
        }
        simulationCrr = VirtualDistanceCalculator.CRR
        simulationCdaM2 = VirtualDistanceCalculator.CDA_M2
    }

    private fun startRecordingLoop(start: Long, id: Long) {
        recording = scope.launch {
            try {
                while (isActive && rideState.value.ongoing) {
                    val now = SystemClock.elapsedRealtime()
                    if (rideState.value.phase == RidePhase.ACTIVE) {
                        pauseCommit?.join()
                        if (rideState.value.phase == RidePhase.ACTIVE) {
                            val snapshot = liveSnapshot(now)
                            val elapsed = rideClock(now)
                            val epoch = System.currentTimeMillis()
                            val saved = recorder.sample(snapshot, epoch, elapsed)
                            if (saved) ergAssist.onSample(elapsed, snapshot)
                            val tracker = virtualTracker
                            if (saved && tracker != null) {
                                tracker.addSample(elapsed, snapshot.trainerPowerWatts)
                                session.updateVirtualDistance(tracker.distanceMeters, tracker.lastSpeedKph)
                                maybeUpdateSimulationGrade(tracker.distanceMeters)
                            }
                            val notificationIntervalMs = liveNotificationIntervalMs(
                                getSystemService(PowerManager::class.java).isInteractive,
                            )
                            if (saved && now - lastLiveNotificationAtMs >= notificationIntervalMs) {
                                // The chronometer ticks on its own, but live power,
                                // speed and route progress need a quiet update while visible.
                                updateNotification()
                            }
                        }
                    }
                    // Schedule the next slot for the current 1–4 Hz setting, skipping
                    // missed slots rather than fabricating catch-up samples.
                    val after = SystemClock.elapsedRealtime()
                    val next = SamplingRate.nextSampleAt(start, after, samplingSettings.readHz())
                    delay((next - after).coerceAtLeast(1))
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                Log.e(TAG, "Recording insert failed sessionId=$id", error)
                recordingFailure(error)
            }
        }
    }

    private fun startWorkoutLoop() {
        workoutJob?.cancel()
        workoutJob = scope.launch {
            try { while (isActive && rideState.value.ongoing) {
                val oldIndex = workoutState.value.stepIndex
                if (rideState.value.phase == RidePhase.ACTIVE) workout.tick(rideClock())
                if (oldIndex != workoutState.value.stepIndex)
                    Log.i("RideLabWorkout", "Step index=${workoutState.value.stepIndex} target=${workoutState.value.targetWatts}")
                if (workoutState.value.phase == WorkoutPhase.COMPLETED) { endRide(); break }
                delay(250)
            } } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                Log.e("RideLabWorkout", "Scheduler failed; stopping and preserving ride", e)
                workout.finish(rideClock())
                workout.fail(WorkoutIssue.CONTROL_FAILED)
                endRide()
            }
        }
    }

    private suspend fun recordingFailure(error: Exception) {
        workout.finish(rideClock())
        if (workoutState.value.definition != null) workout.fail(WorkoutIssue.RIDE_FAILED)
        recordingError = error
        Log.e(TAG, "Recording failed; aborting ride", error)
        session.beginStop()
        try { recorder.abort() } catch (abortError: Exception) { Log.e(TAG, "Recording abort failed; recover on next start", abortError) }
        resetSimulationResistance()
        session.fail(RideError.RECORDING_FAILED)
        stopRideWork()
    }

    private fun disconnectAll() {
        disconnectTrainer(); disconnectHeartRate(); disconnectPowerMeter1(); disconnectPowerMeter2()
    }

    /**
     * Recover a lost role while the same ride remains ACTIVE/PAUSED. It keeps retrying
     * with backoff (3, 5, 10, 20, 30 s, then 30 s) until success, explicit disconnect,
     * ride end, or a non-transient failure. Recording keeps producing samples with null
     * sensor values during the outage; the session/elapsed clock is never restarted.
     */
    private fun <S> launchReconnectLoop(
        role: String,
        wanted: () -> DiscoveredDevice?,
        state: StateFlow<S>,
        connection: (S) -> ConnectionState,
        failure: (S) -> GattFailure?,
        backoff: ReconnectBackoff,
        initialFailure: GattFailure?,
        connect: (DiscoveredDevice) -> Unit,
    ): Job? {
        if (!rideState.value.ongoing) return null
        val initialDelay = backoff.nextDelayMs(true, initialFailure ?: failure(state.value)) ?: return null
        return scope.launch {
            var waitMs = initialDelay
            while (isActive && rideState.value.ongoing) {
                Log.w(TAG, "Reconnect in ${waitMs}ms role=$role address=${wanted()?.address}")
                delay(waitMs)
                if (!isActive || !rideState.value.ongoing) return@launch
                val device = wanted() ?: return@launch
                val before = state.value
                if (connection(before) in RECONNECT_SUCCESS) { backoff.reset(); return@launch }
                if (connection(before) in RECONNECT_TRANSIENT) { waitMs = 250; continue }
                Log.i(TAG, "Reconnect invoked role=$role address=${device.address}")
                connect(device)
                // Wait until this attempt either reaches a usable connection or fails.
                val after = state.first { connection(it) !in RECONNECT_TRANSIENT }
                if (!isActive || !rideState.value.ongoing) return@launch
                if (connection(after) in RECONNECT_SUCCESS) {
                    backoff.reset()
                    Log.i(TAG, "Reconnect succeeded role=$role address=${device.address} state=${connection(after)}")
                    return@launch
                }
                waitMs = backoff.nextDelayMs(true, failure(after)) ?: return@launch
            }
        }
    }

    private fun reconnectTrainer(failure: GattFailure?) {
        if (trainerRetry?.isActive == true || trainerWanted == null) return
        trainerRetry = launchReconnectLoop(
            role = "trainer", wanted = { trainerWanted }, state = trainer.state,
            connection = { it.connection }, failure = { it.issue?.reason },
            backoff = trainerBackoff, initialFailure = failure,
            connect = { device ->
                trainer.connect(device, trainer.state.value.capabilities.protocol) // Keep protocol pinned across recovery.
            },
        )
    }

    private fun reconnectHeartRate(failure: GattFailure?) {
        if (hrRetry?.isActive == true || hrWanted == null) return
        hrRetry = launchReconnectLoop(
            role = "heartRate", wanted = { hrWanted }, state = heartRate.state,
            connection = { it.connection }, failure = { it.issue?.reason },
            backoff = hrBackoff, initialFailure = failure,
            connect = { device -> heartRate.connect(device) },
        )
    }

    private fun reconnectPowerMeter1(failure: GattFailure?) {
        if (powerMeter1Retry?.isActive == true || powerMeter1Wanted == null) return
        powerMeter1Retry = launchReconnectLoop(
            role = "powerMeter1", wanted = { powerMeter1Wanted }, state = powerMeter1.state,
            connection = { it.connection }, failure = { it.issue?.reason },
            backoff = powerMeter1Backoff, initialFailure = failure,
            connect = { device -> powerMeter1.connect(device) },
        )
    }

    private fun reconnectPowerMeter2(failure: GattFailure?) {
        if (powerMeter2Retry?.isActive == true || powerMeter2Wanted == null) return
        powerMeter2Retry = launchReconnectLoop(
            role = "powerMeter2", wanted = { powerMeter2Wanted }, state = powerMeter2.state,
            connection = { it.connection }, failure = { it.issue?.reason },
            backoff = powerMeter2Backoff, initialFailure = failure,
            connect = { device -> powerMeter2.connect(device) },
        )
    }

    private fun createChannel() {
        val localized = AppLocale.activityContext(this)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, localized.getString(R.string.ride_channel), NotificationManager.IMPORTANCE_LOW))
    }

    private fun notification(): Notification {
        val localized = AppLocale.activityContext(this)
        val state = rideState.value
        val now = SystemClock.elapsedRealtime()
        val snapshot = liveSnapshot(now)
        val active = state.phase == RidePhase.ACTIVE
        val ongoing = state.ongoing
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val end = PendingIntent.getService(this, 1, Intent(this, RideRecordingService::class.java).setAction(END),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val title = localized.getString(when (state.phase) {
            RidePhase.PAUSED -> R.string.ride_paused
            RidePhase.IDLE -> R.string.ride_devices_retained
            else -> R.string.ride_active
        })
        val contentText = if (ongoing) liveNotificationText(localized, state, snapshot)
        else localized.getString(if (state.phase == RidePhase.IDLE)
            R.string.ride_devices_retained_hint else R.string.ride_notification_text)
        val builder = NotificationCompat.Builder(localized, CHANNEL)
            .setSmallIcon(R.drawable.ic_ride_notification)
            .setColor(0xFF35D0BA.toInt())
            .setContentTitle(title)
            .setContentText(contentText)
            .setWhen(System.currentTimeMillis() - state.elapsedMs(now))
            .setUsesChronometer(state.phase in setOf(RidePhase.STARTING, RidePhase.ACTIVE))
            .setShowWhen(state.phase == RidePhase.ACTIVE)
            .setOngoing(true).setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(open)
            // Workout cancellation must pass through the UI confirmation, not a notification tap.
            .addAction(0, localized.getString(if (workoutState.value.controlsTrainer || retainingConnections) R.string.workout_open else R.string.ride_end),
                if (workoutState.value.controlsTrainer || retainingConnections) open else end)
        if (Build.VERSION.SDK_INT >= 36 && ongoing) {
            val chip = when (state.phase) {
                RidePhase.PAUSED -> localized.getString(R.string.ride_paused_chip)
                else -> snapshot.trainerPowerWatts?.takeIf { it >= 0 }?.let {
                    localized.getString(R.string.ride_live_chip_power, it)
                } ?: localized.getString(R.string.ride_active)
            }
            val style = NotificationCompat.ProgressStyle()
                .addProgressSegment(NotificationCompat.ProgressStyle.Segment(100).setColor(0xFF35D0BA.toInt()))
                .setStyledByProgress(true)
                .setProgressTrackerIcon(IconCompat.createWithResource(localized, R.drawable.ic_ride_notification))
            val total = state.simulatedRoute?.totalDistanceMeters?.takeIf { it > 0.0 }
            val distance = state.virtualDistanceMeters
            if (total != null && distance != null) {
                style.setProgress(((distance / total) * 100.0).roundToInt().coerceIn(0, 100))
            } else {
                style.setProgressIndeterminate(active)
            }
            builder.setStyle(style)
                .setRequestPromotedOngoing(true)
                .setShortCriticalText(chip)
            val manager = getSystemService(NotificationManager::class.java)
            if (!manager.canPostPromotedNotifications() && !livePromotionWarned) {
                livePromotionWarned = true
                Log.w(TAG, "Live Updates / Fluid Cloud promotion not allowed in system settings")
            }
        }
        return builder.build()
    }

    /** Compact live metrics for the notification shade and OPPO Fluid Cloud. */
    private fun liveNotificationText(localized: android.content.Context, state: RideState,
                                     snapshot: LiveRideData): String {
        val parts = ArrayList<String>(3)
        snapshot.trainerPowerWatts?.takeIf { it >= 0 }?.let {
            parts.add(localized.getString(R.string.ride_live_power, it))
        }
        state.virtualSpeedKph?.let { parts.add(localized.getString(R.string.ride_live_speed, it)) }
        state.virtualDistanceMeters?.let { parts.add(localized.getString(R.string.ride_live_distance, it / 1000.0)) }
        return if (parts.isEmpty()) localized.getString(R.string.ride_live_waiting) else parts.joinToString(" · ")
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (overlayState.value == RideOverlayState.VISIBLE) { overlayWindow?.hide(); overlayWindow = null }
        if (rideState.value.ongoing || retainingConnections) {
            createChannel()
            updateNotification()
        }
    }

    override fun onUnbind(intent: Intent): Boolean { uiHidden(); return true }
    override fun onTaskRemoved(rootIntent: Intent?) { uiHidden(); super.onTaskRemoved(rootIntent) }

    private fun releaseWakeLock() { wakeLock?.let { if (it.isHeld) it.release() }; wakeLock = null }

    override fun onDestroy() {
        setOverlay(false); overlayWindow = null
        destroyed = true
        Log.i(TAG, "Service destroyed phase=${rideState.value.phase}")
        scope.cancel()
        // Preserve any ACTIVE session so it can be explicitly resumed on the next
        // service creation. Explicit End/failed completion has already finalized it.
        session.end()
        RideWidgetUpdater.publish(applicationContext, rideState.value,
            liveSnapshot(SystemClock.elapsedRealtime()), workoutState.value,
            activeSimulatedRoute, force = true)
        trainer.close(); heartRate.close(); powerMeter1.close(); powerMeter2.close()
        releaseWakeLock()
        super.onDestroy()
    }

    private companion object {
        const val TAG = "RideLabRide"
        val RECONNECT_SUCCESS = setOf(
            ConnectionState.CONNECTED, ConnectionState.SUBSCRIBING, ConnectionState.STREAMING,
        )
        val RECONNECT_TRANSIENT = setOf(
            ConnectionState.CONNECTING, ConnectionState.DISCOVERING,
        )
        const val CHANNEL = "active_ride"
        const val NOTIFICATION_ID = 601
        const val START = "com.isaac.ridelab.START_RIDE"
        const val RESUME = "com.isaac.ridelab.RESUME_RIDE"
        const val END = "com.isaac.ridelab.END_RIDE"
    }
}
