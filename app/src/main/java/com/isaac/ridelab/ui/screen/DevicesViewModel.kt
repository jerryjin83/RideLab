package com.isaac.ridelab.ui.screen

import android.app.Application
import android.content.*
import android.os.IBinder
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import com.isaac.ridelab.ble.BleScanner
import com.isaac.ridelab.data.model.*
import com.isaac.ridelab.service.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** UI/scanner owner only. The binder is a command/state bridge, not a GATT owner. */
class DevicesViewModel(application: Application) : AndroidViewModel(application) {
    val scanner = BleScanner(application)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observations: Job? = null
    private var service: RideRecordingService? = null
    private var bound = false
    private var visible = false
    private val mutableTrainer = MutableStateFlow(GattDeviceState())
    private val mutableHeartRate = MutableStateFlow(HeartRateState())
    private val mutablePowerMeter1 = MutableStateFlow(GattDeviceState())
    private val mutablePowerMeter2 = MutableStateFlow(GattDeviceState())
    private val mutableRide = MutableStateFlow(RideState())
    private val mutableResumableRide = MutableStateFlow<ResumableRide?>(null)
    private val mutableReady = MutableStateFlow(false)
    private val mutableOverlay = MutableStateFlow(com.isaac.ridelab.ui.overlay.RideOverlayState.OFF)
    val overlayState = mutableOverlay.asStateFlow()
    fun setOverlay(enabled: Boolean) { service?.setOverlay(enabled) }
    val trainerState = mutableTrainer.asStateFlow()
    val heartRateState = mutableHeartRate.asStateFlow()
    val powerMeter1State = mutablePowerMeter1.asStateFlow()
    val powerMeter2State = mutablePowerMeter2.asStateFlow()
    val rideState = mutableRide.asStateFlow()
    val resumableRideState = mutableResumableRide.asStateFlow()
    val serviceReady = mutableReady.asStateFlow()
    private val trend = com.isaac.ridelab.ui.ride.LiveRideTrend()
    private val mutableTrend = MutableStateFlow(com.isaac.ridelab.ui.ride.LiveTrendState())
    val liveTrend = mutableTrend.asStateFlow()
    private val mutableWorkout = MutableStateFlow(com.isaac.ridelab.workout.WorkoutState())
    val workoutState = mutableWorkout.asStateFlow()
    private val mutableErgAssist = MutableStateFlow(ErgAssistState())
    val ergAssistState = mutableErgAssist.asStateFlow()
    private val rampReview = (application as com.isaac.ridelab.RideLabApplication).rampReview
    private val lastConnectedDevices = (application as com.isaac.ridelab.RideLabApplication).lastConnectedDevices
    val rampResult = rampReview.state
    fun startWorkout(id: com.isaac.ridelab.workout.WorkoutId) { scanner.stop(); service?.requestWorkout(id) }
    fun startWorkoutByKey(key: String) { scanner.stop(); service?.requestWorkoutByKey(key) }
    fun pauseWorkout() { service?.pauseWorkout() }
    fun resumeWorkout() { service?.resumeWorkout() }
    fun skipWorkout() { service?.skipWorkout() }
    fun endWorkout() { service?.endWorkout() }
    fun setWorkoutTargetDispatchEnabled(enabled: Boolean) { service?.setWorkoutTargetDispatchEnabled(enabled) }
    fun keepRampResult() { rampReview.keep() }
    fun acceptRampResult() { scope.launch {
        try { rampReview.accept() }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { Log.e("RideLabWorkout", "FTP acceptance save failed", e) }
    } }
    var pendingConnection: DiscoveredDevice? = null
    var pendingHeartRateConnection: DiscoveredDevice? = null
    var pendingPowerMeter1Connection: DiscoveredDevice? = null
    var pendingPowerMeter2Connection: DiscoveredDevice? = null

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            val owner = (binder as RideRecordingService.LocalBinder).service
            service = owner
            observations?.cancel()
            observations = scope.launch {
                launch { owner.trainerState.collect { mutableTrainer.value = it } }
                launch { owner.heartRateState.collect { mutableHeartRate.value = it } }
                launch { owner.powerMeter1State.collect { mutablePowerMeter1.value = it } }
                launch { owner.powerMeter2State.collect { mutablePowerMeter2.value = it } }
                launch { owner.overlayState.collect { mutableOverlay.value = it } }
                launch { owner.rideState.collect { mutableRide.value = it } }
                launch { owner.resumableRide.collect { mutableResumableRide.value = it } }
                launch { owner.workoutState.collect { mutableWorkout.value = it } }
                launch { owner.ergAssistState.collect { mutableErgAssist.value = it } }
            }
            mutableReady.value = true
            if (!visible) owner.uiHidden() else tryAutoReconnect()
        }
        override fun onServiceDisconnected(name: ComponentName) {
            mutableOverlay.value = com.isaac.ridelab.ui.overlay.RideOverlayState.OFF
            observations?.cancel(); service = null; mutableReady.value = false
            mutableTrainer.value = GattDeviceState(connection = ConnectionState.FAILED, issue = GattIssue(GattFailure.CONNECTION_LOST))
            mutableHeartRate.value = HeartRateState(connection = ConnectionState.FAILED, issue = GattIssue(GattFailure.CONNECTION_LOST))
            mutablePowerMeter1.value = GattDeviceState(connection = ConnectionState.FAILED, issue = GattIssue(GattFailure.CONNECTION_LOST))
            mutablePowerMeter2.value = GattDeviceState(connection = ConnectionState.FAILED, issue = GattIssue(GattFailure.CONNECTION_LOST))
            mutableRide.value = RideState(RidePhase.ERROR, error = RideError.SERVICE_LOST)
            if (mutableWorkout.value.controlsTrainer) mutableWorkout.value = mutableWorkout.value.copy(
                phase = com.isaac.ridelab.workout.WorkoutPhase.ERROR, issue = com.isaac.ridelab.workout.WorkoutIssue.RIDE_FAILED)
            mutableErgAssist.value = ErgAssistState()
        }
    }

    init {
        scope.launch {
            while (isActive) {
                if (visible) {
                    val now = android.os.SystemClock.elapsedRealtime()
                    mutableTrend.value = trend.update(mutableRide.value, now,
                        LiveRideData.snapshot(
                            mutableTrainer.value, mutableHeartRate.value, now,
                            mutablePowerMeter1.value, mutablePowerMeter2.value,
                        ))
                }
                delay(1000)
            }
        }
        try {
            bound = application.bindService(Intent(application, RideRecordingService::class.java), connection, Context.BIND_AUTO_CREATE)
            if (!bound) mutableRide.value = RideState(RidePhase.ERROR, error = RideError.SERVICE_LOST)
        } catch (error: RuntimeException) {
            Log.e("RideLabRide", "Service binding failed", error)
            mutableRide.value = RideState(RidePhase.ERROR, error = RideError.SERVICE_LOST)
        }
    }

    fun connect(device: DiscoveredDevice) {
        Log.i("RideLabGatt", "ViewModel connect address=${device.address}")
        scanner.stop(); service?.connectTrainer(device)
    }
    fun connectHeartRate(device: DiscoveredDevice) { scanner.stop(); service?.connectHeartRate(device) }
    fun connectPowerMeter1(device: DiscoveredDevice) { scanner.stop(); service?.connectPowerMeter1(device) }
    fun connectPowerMeter2(device: DiscoveredDevice) { scanner.stop(); service?.connectPowerMeter2(device) }
    fun disconnectTrainer() {
        lastConnectedDevices.clear(com.isaac.ridelab.data.repository.LastConnectedDeviceStore.TRAINER)
        service?.disconnectTrainer()
    }
    fun disconnectHeartRate() {
        lastConnectedDevices.clear(com.isaac.ridelab.data.repository.LastConnectedDeviceStore.HEART_RATE)
        service?.disconnectHeartRate()
    }
    fun disconnectPowerMeter1() {
        lastConnectedDevices.clear(com.isaac.ridelab.data.repository.LastConnectedDeviceStore.POWER_METER_1)
        service?.disconnectPowerMeter1()
    }
    fun disconnectPowerMeter2() {
        lastConnectedDevices.clear(com.isaac.ridelab.data.repository.LastConnectedDeviceStore.POWER_METER_2)
        service?.disconnectPowerMeter2()
    }
    fun setTargetPower(watts: Int) { service?.setTargetPower(watts) }
    fun armSmartErg(intent: SmartErgIntent, startingTargetW: Int) { service?.armSmartErg(intent, startingTargetW) }
    fun armHeartRateLock(targetHrBpm: Int, startingTargetW: Int) { service?.armHeartRateLock(targetHrBpm, startingTargetW) }
    fun disarmErgAssist() {
        Log.i("RideLabErgAssist", "disarmErgAssist from UI service=${service != null}")
        service?.disarmErgAssist()
    }
    fun stopErgAssist() { service?.stopErgAssist() }
    fun startRide() { scanner.stop(); service?.requestStart() }
    fun startSimulatedRoute(route: SimulatedRouteRef) { scanner.stop(); service?.requestSimulatedRoute(route) }
    fun resumeInterruptedRide() { scanner.stop(); service?.requestResumeInterruptedRide() }
    fun resumeHistoryRide(sessionId: Long) { scanner.stop(); service?.requestResumeHistoryRide(sessionId) }
    fun discardInterruptedRide() { service?.discardInterruptedRide() }
    fun endRide() { service?.endRide() }
    fun pauseRide() { service?.pauseRide() }
    fun resumeRide() { service?.resumeRide() }
    fun enterForeground() {
        visible = true
        tryAutoReconnect()
    }

    private fun tryAutoReconnect() {
        val owner = service ?: return
        if (visible && scanner.refreshAvailability()) owner.reconnectRecentDevices()
    }

    fun leaveForeground() {
        visible = false
        scanner.stop()
        service?.uiHidden() // Service policy preserves STARTING/ACTIVE sessions.
    }

    override fun onCleared() {
        scanner.close()
        service?.uiHidden()
        observations?.cancel(); scope.cancel()
        if (bound) getApplication<Application>().unbindService(connection)
        service = null
        // No client disconnect/close here. An ACTIVE service outlives this ViewModel.
    }
}
