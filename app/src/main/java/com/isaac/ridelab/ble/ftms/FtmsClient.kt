package com.isaac.ridelab.ble.ftms

import com.isaac.ridelab.ble.diagnostics.DeviceDiagnosticsLog
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.isaac.ridelab.analytics.VirtualDistanceCalculator
import com.isaac.ridelab.ble.BleUuids
import com.isaac.ridelab.ble.BluetoothPermissionPolicy
import com.isaac.ridelab.ble.fec.FecOverBleTrainerController
import com.isaac.ridelab.ble.fec.TrainerErgProfile
import com.isaac.ridelab.ble.fec.FecStatus
import com.isaac.ridelab.ble.control.*
import com.isaac.ridelab.data.model.ConnectionState
import kotlin.math.roundToInt
import com.isaac.ridelab.data.model.DiscoveredDevice
import com.isaac.ridelab.data.model.GattCharacteristicInfo
import com.isaac.ridelab.data.model.GattDeviceState
import com.isaac.ridelab.data.model.GattFailure
import com.isaac.ridelab.data.model.GattIssue
import com.isaac.ridelab.data.model.GattServiceInfo
import com.isaac.ridelab.data.model.TrainerMetrics
import com.isaac.ridelab.data.model.TimedMetric
import com.isaac.ridelab.data.model.SimulatedDevices
import com.isaac.ridelab.data.model.MeasurementSource
import com.isaac.ridelab.data.model.CyclingPowerLiveData
import com.isaac.ridelab.data.model.CyclingSpeedCadenceLiveData
import com.isaac.ridelab.ble.power.CyclingPowerParser
import com.isaac.ridelab.ble.power.CyclingPowerMeasurement
import com.isaac.ridelab.ble.power.CyclingPowerParseResult
import com.isaac.ridelab.ble.power.CrankCadenceCalculator
import com.isaac.ridelab.ble.power.CrankRevolutionData
import com.isaac.ridelab.ble.csc.CyclingSpeedCadenceParser
import com.isaac.ridelab.ble.csc.CscParseResult
import com.isaac.ridelab.ble.csc.WheelRpmCalculator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Synthetic T3 is a full ERG trainer for development; 1 W steps match course targets. */
internal fun simulatedT3TrainerCapabilities() = TrainerCapabilities(
    protocol = ControlProtocol.FTMS,
    powerRange = TrainerErgProfile(50, 1500),
    limitSource = LimitSource.DEVICE_REPORTED,
    automaticErg = true,
    indoorSimulation = true,
)

/** One selected device, native GATT discovery and FTMS/Cycling Power data.
 * Public calls and all state updates run on the main thread. Experimental FE-C is delegated.
 */
@SuppressLint("MissingPermission") // Checked before connection; revocations are handled by guarded operations.
class FtmsClient(context: Context, private val diagnosticRole: String = "trainer") {
    private val context = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private val mutableState = MutableStateFlow(GattDeviceState())
    val state = mutableState.asStateFlow()
    private var simulated = false
    private var gatt: BluetoothGatt? = null
    private var measurementCharacteristic: BluetoothGattCharacteristic? = null
    /** Supplemental CP/CSC characteristics when FTMS is the primary measurement source. */
    private var cyclingPowerCharacteristic: BluetoothGattCharacteristic? = null
    private var speedCadenceCharacteristic: BluetoothGattCharacteristic? = null
    private val supplementalSubscriptions = ArrayDeque<BluetoothGattCharacteristic>()
    private val crankCadence = CrankCadenceCalculator()
    private val cscCadence = CrankCadenceCalculator()
    private val cscWheelRpm = WheelRpmCalculator()
    private var pendingCccd: BluetoothGattDescriptor? = null
    private var closed = false
    private var ftmsControl: FtmsGattControl? = null
    private var requiredProtocol: ControlProtocol? = null
    private val fec = FecOverBleTrainerController(handler,
        publish = { mutableState.value = state.value.copy(fec = it) },
        onTimeout = { fail(GattFailure.TIMEOUT) }, diagnosticRole = diagnosticRole)

    /** Sole dispatch point for both callers; never broadcast to both protocols. */
    fun setTargetPower(watts: Int, owner: ControlOwner, workoutOwnsControl: Boolean): Boolean {
        val current = state.value
        if (simulated) {
            if (!TrainerControlPolicy.permits(current.control, watts, owner, workoutOwnsControl)) {
                Log.w(TAG, "Simulated target rejected watts=$watts owner=$owner workoutOwner=$workoutOwnsControl " +
                    "autoErg=${current.capabilities.automaticErg} status=${current.ftmsControl.status} " +
                    "range=${current.capabilities.powerRange} capabilityIssue=${current.capabilities.issue}")
                return false
            }
            mutableState.value = current.copy(ftmsControl = current.ftmsControl.copy(
                status = ControlStatus.ACCEPTED, requestedWatts = watts, acceptedWatts = watts,
                acceptedGradeHundredths = null, simulationActive = false, issue = null, resultCode = 0))
            return true
        }
        if (!current.isActive || !TrainerControlPolicy.permits(current.control, watts, owner, workoutOwnsControl)) {
            Log.w(TAG, "Trainer target rejected watts=$watts owner=$owner workoutOwner=$workoutOwnsControl control=${current.control}")
            DeviceDiagnosticsLog.event("TARGET", "role=$diagnosticRole REJECTED watts=$watts owner=$owner " +
                "workoutOwner=$workoutOwnsControl control=${current.control}")
            return false
        }
        Log.i(TAG, "Trainer target dispatch watts=$watts owner=$owner protocol=${current.capabilities.protocol}")
        val accepted = TrainerControlPolicy.dispatch(current.control, watts, owner, workoutOwnsControl,
            fec = { target ->
                fec.sendTargetPower(target)
                state.value.fec.status in setOf(FecStatus.WRITING, FecStatus.SENT)
            }, ftms = { target -> ftmsControl?.setTargetPower(target) == true })
        DeviceDiagnosticsLog.event("TARGET", "role=$diagnosticRole address=${state.value.device?.address} " +
            "watts=$watts owner=$owner workoutOwner=$workoutOwnsControl protocol=${current.capabilities.protocol} " +
            "adapter=${current.capabilities.adapterId} accepted=$accepted")
        return accepted
    }
    /**
     * Send the current roadbook grade as trainer resistance (never ERG). FTMS uses
     * Set Indoor Bike Simulation Parameters (0x11); FE-C uses Track Resistance
     * page 0x33. Crr/Cw match the virtual-speed model so both agree.
     */
    fun setSimulationGrade(
        gradePct: Double,
        crr: Double = VirtualDistanceCalculator.CRR,
        cdaM2: Double = VirtualDistanceCalculator.CDA_M2
    ): Boolean {
        val current = state.value
        val capabilities = current.capabilities
        if (!current.isActive || !capabilities.indoorSimulation || !gradePct.isFinite()) return false
        val grade = gradePct.coerceIn(-100.0, 100.0)
        val effectiveCrr = crr.takeIf { it.isFinite() && it in 0.001..0.02 }
            ?: VirtualDistanceCalculator.CRR
        val effectiveCda = VirtualDistanceCalculator.validCdaM2(cdaM2)
            ?: VirtualDistanceCalculator.CDA_M2
        if (simulated) {
            val gradeHundredths = (grade * 100.0).roundToInt().coerceIn(-10_000, 10_000)
            mutableState.value = state.value.copy(ftmsControl = state.value.ftmsControl.copy(
                status = ControlStatus.ACCEPTED, requestedGradeHundredths = gradeHundredths,
                acceptedGradeHundredths = gradeHundredths, simulationActive = true,
                acceptedWatts = null, issue = null, resultCode = 0))
            Log.i(TAG, "Simulated T3 accepted grade=$grade crr=$effectiveCrr cda=$effectiveCda")
            return true
        }
        val result = when (capabilities.protocol) {
            ControlProtocol.FTMS -> ftmsControl?.setSimulation(
                (grade * 100.0).roundToInt().coerceIn(-10_000, 10_000),
                (effectiveCrr / 0.0001).roundToInt().coerceIn(0, 255),
                (effectiveCda * VirtualDistanceCalculator.AIR_DENSITY_KG_M3 / 0.01)
                    .roundToInt().coerceIn(0, 255)
            ) == true
            ControlProtocol.FEC -> {
                fec.sendTrackResistance(grade, effectiveCrr)
                state.value.fec.status in setOf(FecStatus.WRITING, FecStatus.SENT)
            }
            ControlProtocol.NONE -> false
        }
        if (!result) Log.w(TAG, "Trainer simulation grade rejected gradePct=$grade protocol=${capabilities.protocol}")
        DeviceDiagnosticsLog.event("SIMULATION", "role=$diagnosticRole address=${state.value.device?.address} " +
            "gradePct=$grade crr=$effectiveCrr cda=$effectiveCda protocol=${capabilities.protocol} accepted=$result")
        return result
    }

    /** Debug-only synthetic T3 connection. It never opens a GATT connection. */
    fun startSimulatedT3() {
        if (closed) return
        disconnect()
        simulated = true
        mutableState.value = GattDeviceState(
            device = SimulatedDevices.t3,
            connection = ConnectionState.STREAMING,
            services = listOf(GattServiceInfo(BleUuids.FITNESS_MACHINE, 0,
                listOf(GattCharacteristicInfo(FtmsConstants.INDOOR_BIKE_DATA, 0x10, emptyList())))),
            discoveryComplete = true,
            measurementSource = MeasurementSource.FTMS,
            capabilities = simulatedT3TrainerCapabilities(),
            ftmsControl = FtmsControlState(status = ControlStatus.READY, simulationSupported = true)
        )
        Log.i(TAG, "Simulated T3 connected address=${SimulatedDevices.T3_ADDRESS}")
    }

    /** Debug-only synthetic standalone power meter. Never opens a GATT connection. */
    fun startSimulatedPowerMeter(meterNumber: Int) {
        if (closed) return
        disconnect()
        simulated = true
        val device = if (meterNumber == 2) SimulatedDevices.powerMeter2 else SimulatedDevices.powerMeter1
        mutableState.value = GattDeviceState(
            device = device,
            connection = ConnectionState.STREAMING,
            services = listOf(GattServiceInfo(BleUuids.CYCLING_POWER, 0,
                listOf(GattCharacteristicInfo(CyclingPowerParser.MEASUREMENT_UUID, 0x10, emptyList())))),
            discoveryComplete = true,
            measurementSource = MeasurementSource.CYCLING_POWER,
            cyclingPower = CyclingPowerLiveData(CyclingPowerMeasurement(0, 0, null, null),
                SystemClock.elapsedRealtime(), null),
        )
        Log.i(TAG, "Simulated power meter connected address=${device.address}")
    }

    /** Debug-only synthetic watt reading for an external power meter (main thread). */
    fun updateSimulatedPowerMeter(nowMs: Long, powerWatts: Int) {
        if (!simulated) return
        val current = state.value
        val live = current.cyclingPower ?: return
        mutableState.value = current.copy(
            cyclingPower = live.copy(
                measurement = live.measurement.copy(instantaneousPowerWatts = powerWatts),
                receivedAtMs = nowMs,
            ),
            notificationCount = current.notificationCount + 1,
        )
    }

    /** Debug-only metrics from the simulator loop (main thread). */
    fun updateSimulatedMetrics(nowMs: Long, powerWatts: Int, cadenceRpm: Double, speedKph: Double) {
        if (!simulated) return
        val current = state.value
        mutableState.value = current.copy(
            metrics = TrainerMetrics(
                speedKph = TimedMetric(speedKph, nowMs),
                cadenceRpm = TimedMetric(cadenceRpm, nowMs),
                trainerPowerWatts = TimedMetric(powerWatts, nowMs)
            ),
            notificationCount = current.notificationCount + 1
        )
    }

    private val timeout = Runnable {
        Log.e(TAG, "Operation timeout phase=${state.value.connection} address=${state.value.device?.address}")
        fail(GattFailure.TIMEOUT)
    }
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == BluetoothAdapter.ACTION_STATE_CHANGED && gatt != null) {
                guarded {
                    if (adapter()?.isEnabled != true) fail(GattFailure.BLUETOOTH_UNAVAILABLE)
                }
            }
        }
    }

    init {
        ContextCompat.registerReceiver(this.context, receiver,
            IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), ContextCompat.RECEIVER_EXPORTED)
    }

    private fun adapter() = context.getSystemService(BluetoothManager::class.java)?.adapter

    fun connect(device: DiscoveredDevice, requiredProtocol: ControlProtocol? = null) {
        if (closed) {
            Log.e(TAG, "Connect rejected: client is closed address=${device.address}")
            mutableState.value = GattDeviceState(device = device, connection = ConnectionState.FAILED,
                issue = GattIssue(GattFailure.CONNECT_FAILED))
            return
        }
        disconnect()
        this.requiredProtocol = requiredProtocol
        mutableState.value = GattDeviceState(device = device, connection = ConnectionState.CONNECTING)
        Log.i(TAG, "Connect address=${device.address} name=${device.name} advertised=${device.advertisedServices}")
        DeviceDiagnosticsLog.recordDevice(diagnosticRole, device)
        DeviceDiagnosticsLog.event("GATT", "role=$diagnosticRole connect address=${device.address} name=${device.name}")
        guarded {
            if (BluetoothPermissionPolicy.connectionPermissions().any {
                    ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
                }) {
                fail(GattFailure.PERMISSION_REQUIRED)
                return@guarded
            }
            val adapter = adapter()
            if (adapter == null || !adapter.isEnabled) {
                fail(GattFailure.BLUETOOTH_UNAVAILABLE)
                return@guarded
            }
            armTimeout()
            val bluetoothDevice = adapter.getRemoteDevice(device.address)
            Log.i(TAG, "connectGatt invoked address=${bluetoothDevice.address} autoConnect=false transport=LE")
            gatt = bluetoothDevice.connectGatt(
                context, false, callbacks, BluetoothDevice.TRANSPORT_LE,
            )
            Log.i(TAG, "connectGatt returned address=${bluetoothDevice.address} hasGatt=${gatt != null}")
            if (gatt == null) fail(GattFailure.CONNECT_FAILED)
        }
    }

    private val callbacks = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) = dispatch(gatt) {
            Log.i(TAG, "Connection status=$status newState=$newState address=${state.value.device?.address}")
            DeviceDiagnosticsLog.event("GATT", "role=$diagnosticRole connection status=$status newState=$newState phase=${state.value.connection} address=${state.value.device?.address}")
            if (status != BluetoothGatt.GATT_SUCCESS) {
                fail(if (state.value.connection == ConnectionState.CONNECTING) GattFailure.CONNECT_FAILED else GattFailure.CONNECTION_LOST, status)
            } else if (newState == BluetoothProfile.STATE_CONNECTED && state.value.connection == ConnectionState.CONNECTING) {
                mutableState.value = state.value.copy(connection = ConnectionState.DISCOVERING)
                armTimeout()
                Log.i(TAG, "discoverServices invoked address=${state.value.device?.address}")
                val started = gatt.discoverServices()
                Log.i(TAG, "discoverServices returned address=${state.value.device?.address} started=$started")
                if (!started) fail(GattFailure.DISCOVERY_FAILED)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                fail(GattFailure.CONNECTION_LOST, status)
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) = dispatch(gatt) {
            if (state.value.connection != ConnectionState.DISCOVERING) return@dispatch
            Log.i(TAG, "Services discovered address=${state.value.device?.address} status=$status count=${gatt.services.size}")
            DeviceDiagnosticsLog.event("GATT", "role=$diagnosticRole servicesDiscovered address=${state.value.device?.address} status=$status count=${gatt.services.size}")
            if (status != BluetoothGatt.GATT_SUCCESS) {
                fail(GattFailure.DISCOVERY_FAILED, status)
                return@dispatch
            }
            DeviceDiagnosticsLog.recordGatt(diagnosticRole, state.value.device?.address, state.value.device?.name, gatt)
            handler.removeCallbacks(timeout)
            val services = gatt.services.map { service ->
                Log.i(TAG, "Service uuid=${service.uuid} instance=${service.instanceId} type=${service.type}")
                GattServiceInfo(service.uuid, service.instanceId, service.characteristics.map { characteristic ->
                    Log.i(TAG, "Characteristic service=${service.uuid} uuid=${characteristic.uuid} instance=${characteristic.instanceId} properties=0x${characteristic.properties.toString(16)}")
                    characteristic.descriptors.forEach { Log.i(TAG, "Descriptor characteristic=${characteristic.uuid} uuid=${it.uuid}") }
                    GattCharacteristicInfo(characteristic.uuid, characteristic.properties, characteristic.descriptors.map { it.uuid })
                })
            }
            mutableState.value = state.value.copy(services = services, discoveryComplete = true, connection = ConnectionState.CONNECTED)
            Log.i(TAG, "Capabilities FTMS=${state.value.hasFtms} CyclingPower=${state.value.hasCyclingPower} IndoorBikeData=${state.value.hasIndoorBikeData}")
            // Advertising is never used to gate connection or FTMS detection.
            val indoorBike = gatt.services.filter { it.uuid == BleUuids.FITNESS_MACHINE }
                .flatMap { it.characteristics }.firstOrNull { it.uuid == FtmsConstants.INDOOR_BIKE_DATA }
            val cyclingPower = gatt.services.filter { it.uuid == BleUuids.CYCLING_POWER }
                .flatMap { it.characteristics }.firstOrNull { it.uuid == CyclingPowerParser.MEASUREMENT_UUID }
            val speedCadence = gatt.services.filter { it.uuid == BleUuids.CYCLING_SPEED_CADENCE }
                .flatMap { it.characteristics }.firstOrNull { it.uuid == CyclingSpeedCadenceParser.MEASUREMENT_UUID }
            measurementCharacteristic = indoorBike ?: cyclingPower
            val source = when {
                indoorBike != null -> MeasurementSource.FTMS
                cyclingPower != null -> MeasurementSource.CYCLING_POWER
                else -> null
            }
            // T3 and similar dual-exposing trainers can stream FTMS, CP and CSC at the same
            // time. Keep FTMS as the primary source; subscribe to the other standard
            // measurement characteristics separately so they never merge into live power.
            cyclingPowerCharacteristic = cyclingPower?.takeIf { it !== measurementCharacteristic }
            speedCadenceCharacteristic = speedCadence
            supplementalSubscriptions.clear()
            listOfNotNull(cyclingPowerCharacteristic, speedCadenceCharacteristic).forEach { extra ->
                if (canSubscribe(extra)) supplementalSubscriptions.add(extra)
                else Log.i(TAG, "Supplemental measurement $extra skipped: notify/CCCD unavailable")
            }
            mutableState.value = state.value.copy(measurementSource = source)
            Log.i(TAG, "Measurement source=$source characteristic=${measurementCharacteristic?.uuid} " +
                "supplementalCP=${cyclingPowerCharacteristic?.uuid} csc=${speedCadenceCharacteristic?.uuid} " +
                "supplementalQueue=${supplementalSubscriptions.map { it.uuid }}")
            val initial = TrainerControlPolicy.select(
                state.value.device?.name, services, null, null, state.value.device?.address
            )
            Log.i(TAG, "Initial trainer ERG adapter=${initial.adapterId} protocol=${initial.protocol}")
            DeviceDiagnosticsLog.recordCapabilities(diagnosticRole, state.value.device?.address, initial)
            fec.detect(gatt, services, initial.powerRange ?: TrainerErgProfile(50, 200))
            // Primary measurement CCCD first, then supplemental CP/CSC CCCDs, then FTMS setup.
            if (measurementCharacteristic != null) subscribe(gatt, measurementCharacteristic!!)
            else if (supplementalSubscriptions.isNotEmpty()) subscribe(gatt, supplementalSubscriptions.removeFirst())
            else startControlSetup(gatt)
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) = dispatch(gatt) {
            if (ftmsControl?.onDescriptor(descriptor, status) == true) return@dispatch
            if (fec.onDescriptorWrite(descriptor, status)) return@dispatch
            if (descriptor !== pendingCccd || state.value.connection != ConnectionState.SUBSCRIBING) return@dispatch
            val subscribedCharacteristic = descriptor.characteristic
            Log.i(TAG, "CCCD write completed characteristic=${subscribedCharacteristic.uuid} status=$status")
            pendingCccd = null
            if (status != BluetoothGatt.GATT_SUCCESS) {
                fail(GattFailure.SUBSCRIPTION_FAILED, status)
            } else {
                handler.removeCallbacks(timeout)
                if (supplementalSubscriptions.isNotEmpty()) {
                    val next = supplementalSubscriptions.removeFirst()
                    Log.i(TAG, "Notifications enabled characteristic=${subscribedCharacteristic.uuid}; subscribing supplemental ${next.uuid}")
                    subscribe(gatt, next)
                } else {
                    mutableState.value = state.value.copy(connection = ConnectionState.STREAMING)
                    Log.i(TAG, "Notifications enabled characteristic=${subscribedCharacteristic.uuid}; waiting for packets")
                    startControlSetup(gatt)
                }
            }
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) = dispatch(gatt) {
            ftmsControl?.onWrite(characteristic, status)
            fec.onCharacteristicWrite(characteristic, status)
        }

        override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
            val snapshot = value.copyOf()
            dispatch(gatt) { ftmsControl?.onRead(characteristic, status, snapshot) }
        }

        @Deprecated("Legacy callback for Android 12 and 12L")
        @Suppress("DEPRECATION")
        override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            if (Build.VERSION.SDK_INT < 33) {
                val snapshot = characteristic.value?.copyOf() ?: byteArrayOf()
                dispatch(gatt) { ftmsControl?.onRead(characteristic, status, snapshot) }
            }
        }

        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            val snapshot = value.copyOf()
            dispatch(gatt) { receive(characteristic, snapshot) }
        }

        @Deprecated("Legacy callback for Android 12 and 12L")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            // Android 13+ dispatches the value-bearing callback; do not read its mutable cache.
            if (Build.VERSION.SDK_INT < 33) {
                val snapshot = characteristic.value?.copyOf() ?: byteArrayOf()
                dispatch(gatt) { receive(characteristic, snapshot) }
            }
        }

        override fun onServiceChanged(gatt: BluetoothGatt) = dispatch(gatt) {
            Log.w(TAG, "GATT database changed; reconnect to rediscover services")
            fail(GattFailure.DISCOVERY_FAILED)
        }
    }

    private fun startControlSetup(session: BluetoothGatt) {
        ftmsControl = FtmsGattControl(session, handler,
            publish = { mutableState.value = state.value.copy(ftmsControl = it) },
            capabilities = {
                mutableState.value = state.value.copy(capabilities = it)
                DeviceDiagnosticsLog.recordCapabilities(diagnosticRole, state.value.device?.address, it)
            }, finished = {
                if (state.value.capabilities.protocol == ControlProtocol.FEC) fec.subscribe()
            }, transportTimeout = { fail(GattFailure.TIMEOUT) }, diagnosticRole = diagnosticRole)
        ftmsControl!!.start(state.value.device?.name, state.value.device?.address, state.value.services, requiredProtocol)
    }

    private fun canSubscribe(characteristic: BluetoothGattCharacteristic): Boolean =
        characteristic.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0 &&
            characteristic.getDescriptor(FtmsConstants.CLIENT_CHARACTERISTIC_CONFIGURATION) != null

    @Suppress("DEPRECATION")
    private fun subscribe(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
        if (characteristic.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY == 0) {
            fail(GattFailure.NOTIFY_UNSUPPORTED)
            return
        }
        val cccd = characteristic.getDescriptor(FtmsConstants.CLIENT_CHARACTERISTIC_CONFIGURATION)
        if (cccd == null) {
            fail(GattFailure.CCCD_MISSING)
            return
        }
        if (!gatt.setCharacteristicNotification(characteristic, true)) {
            fail(GattFailure.SUBSCRIPTION_FAILED)
            return
        }
        mutableState.value = state.value.copy(connection = ConnectionState.SUBSCRIBING)
        pendingCccd = cccd
        armTimeout()
        Log.i(TAG, "CCCD write started characteristic=${characteristic.uuid} value=0100")
        if (Build.VERSION.SDK_INT >= 33) {
            val result = gatt.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
            if (result != BluetoothStatusCodes.SUCCESS) fail(GattFailure.SUBSCRIPTION_FAILED, result)
        } else {
            cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            if (!gatt.writeDescriptor(cccd)) fail(GattFailure.SUBSCRIPTION_FAILED)
        }
    }

    private fun receive(characteristic: BluetoothGattCharacteristic, value: ByteArray) {
        DeviceDiagnosticsLog.packet(diagnosticRole, "IN", state.value.device?.address, characteristic.uuid.toString(), value)
        if (ftmsControl?.receive(characteristic, value) == true) return
        if (fec.receive(characteristic, value)) return
        if (state.value.connection !in setOf(ConnectionState.SUBSCRIBING, ConnectionState.STREAMING)) return
        if (characteristic === speedCadenceCharacteristic) {
            receiveSpeedCadence(value)
            return
        }
        if (characteristic === cyclingPowerCharacteristic) {
            receiveCyclingPower(value, primary = false)
            return
        }
        if (characteristic !== measurementCharacteristic) return
        if (state.value.measurementSource == MeasurementSource.CYCLING_POWER) {
            receiveCyclingPower(value, primary = true)
            return
        }
        receiveIndoorBike(value)
    }

    private fun receiveIndoorBike(value: ByteArray) {
        val hex = value.joinToString("") { "%02x".format(it.toInt() and 0xff) }
        val count = state.value.notificationCount + 1
        when (val result = FtmsParser.parseIndoorBikeData(value)) {
            is IndoorBikeParseResult.Success -> {
                val data = result.data
                Log.d(TAG, "IndoorBikeData packet=$count raw=$hex flags=0x${data.flags.toString(16)} speedKph=${data.speedKph} cadenceRpm=${data.cadenceRpm} trainerPowerWatts=${data.instantaneousPowerWatts}")
                mutableState.value = state.value.copy(
                    metrics = state.value.metrics.update(data, SystemClock.elapsedRealtime()),
                    notificationCount = count, lastPacketError = null,
                )
            }
            is IndoorBikeParseResult.Invalid -> {
                Log.w(TAG, "Malformed IndoorBikeData packet=$count raw=$hex reason=${result.reason} offset=${result.offset}")
                mutableState.value = state.value.copy(notificationCount = count,
                    malformedPacketCount = state.value.malformedPacketCount + 1, lastPacketError = result.reason)
            }
        }
    }

    private fun receiveCyclingPower(value: ByteArray, primary: Boolean) {
        val hex = value.joinToString("") { "%02x".format(it.toInt() and 0xff) }
        val now = SystemClock.elapsedRealtime()
        val count = state.value.notificationCount + 1
        val kind = if (primary) "primary" else "supplemental"
        when (val result = CyclingPowerParser.parse(value)) {
            is CyclingPowerParseResult.Success -> {
                val data = result.measurement
                val cadence = crankCadence.update(data.crank, now)
                Log.d(TAG, "CyclingPowerMeasurement source=$kind packet=$count raw=$hex flags=0x${data.flags.toString(16)} instantaneousPowerWatts=${data.instantaneousPowerWatts} crank=${data.crank} wheel=${data.wheel} cadenceRpm=${cadence?.value}")
                DeviceDiagnosticsLog.event("CP", "role=$diagnosticRole address=${state.value.device?.address} source=$kind payload=$hex " +
                    "flags=0x${data.flags.toString(16)} powerW=${data.instantaneousPowerWatts} cadenceRpm=${cadence?.value} " +
                    "crank=${data.crank} wheel=${data.wheel} balancePct=${data.pedalPowerBalancePercent} " +
                    "balanceLeft=${data.pedalPowerBalanceReferenceLeft} torqueNm=${data.accumulatedTorqueNm} " +
                    "torqueCrankBased=${data.accumulatedTorqueCrankBased} forceMaxN=${data.extremeForceMaxNewtons} " +
                    "forceMinN=${data.extremeForceMinNewtons} torqueMaxNm=${data.extremeTorqueMaxNm} " +
                    "torqueMinNm=${data.extremeTorqueMinNm} minAngleDeg=${data.extremeMinAngleDegrees} " +
                    "maxAngleDeg=${data.extremeMaxAngleDegrees} topDeadSpotDeg=${data.topDeadSpotAngleDegrees} " +
                    "bottomDeadSpotDeg=${data.bottomDeadSpotAngleDegrees} accumulatedEnergyKj=${data.accumulatedEnergyKj} " +
                    "offsetCompensation=${data.offsetCompensationIndicator}")
                var next = state.value.copy(cyclingPower = CyclingPowerLiveData(data, now, cadence))
                if (primary) next = next.copy(notificationCount = count, lastPacketError = null)
                mutableState.value = next
            }
            is CyclingPowerParseResult.Invalid -> {
                Log.w(TAG, "Malformed CyclingPowerMeasurement source=$kind packet=$count raw=$hex flags=${value.take(2)} reason=${result.reason} offset=${result.offset}")
                DeviceDiagnosticsLog.event("CP", "role=$diagnosticRole address=${state.value.device?.address} source=$kind MALFORMED " +
                    "reason=${result.reason} offset=${result.offset} payload=$hex")
                if (primary) mutableState.value = state.value.copy(notificationCount = count,
                    malformedPacketCount = state.value.malformedPacketCount + 1, lastPacketError = result.reason)
            }
        }
    }

    private fun receiveSpeedCadence(value: ByteArray) {
        val now = SystemClock.elapsedRealtime()
        val hex = value.joinToString("") { "%02x".format(it.toInt() and 0xff) }
        when (val result = CyclingSpeedCadenceParser.parse(value)) {
            is CscParseResult.Success -> {
                val data = result.measurement
                val previous = state.value.cyclingSpeedCadence
                val cadence = data.crank?.let {
                    cscCadence.update(CrankRevolutionData(it.revolutions, it.lastEventTime1024), now)
                } ?: previous?.cadenceRpm
                val wheelRpm = data.wheel?.let { cscWheelRpm.update(it, now) } ?: previous?.wheelRpm
                Log.d(TAG, "CscMeasurement payload=$hex flags=0x${data.flags.toString(16)} wheel=${data.wheel} crank=${data.crank} cadenceRpm=${cadence?.value} wheelRpm=${wheelRpm?.value}")
                DeviceDiagnosticsLog.event("CSC", "role=$diagnosticRole address=${state.value.device?.address} payload=$hex " +
                    "flags=0x${data.flags.toString(16)} wheel=${data.wheel} crank=${data.crank} " +
                    "cadenceRpm=${cadence?.value} wheelRpm=${wheelRpm?.value}")
                mutableState.value = state.value.copy(cyclingSpeedCadence = CyclingSpeedCadenceLiveData(
                    data, now, cadence, wheelRpm,
                ))
            }
            is CscParseResult.Invalid -> {
                Log.w(TAG, "Malformed CscMeasurement payload=$hex reason=${result.reason} offset=${result.offset}")
                DeviceDiagnosticsLog.event("CSC", "role=$diagnosticRole address=${state.value.device?.address} MALFORMED " +
                    "reason=${result.reason} offset=${result.offset} payload=$hex")
            }
        }
    }

    private fun dispatch(source: BluetoothGatt, action: () -> Unit) {
        handler.post {
            if (!closed && source === gatt) guarded(action)
            else Log.d(TAG, "Ignoring callback from closed/replaced GATT session")
        }
    }

    private fun guarded(action: () -> Unit) {
        try {
            action()
        } catch (error: SecurityException) {
            Log.e(TAG, "Bluetooth permission failure phase=${state.value.connection}", error)
            fail(GattFailure.PERMISSION_REQUIRED)
        } catch (error: RuntimeException) {
            Log.e(TAG, "GATT exception phase=${state.value.connection}", error)
            fail(GattFailure.PLATFORM_EXCEPTION)
        }
    }

    private fun armTimeout() {
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout, 20_000)
    }

    private fun fail(reason: GattFailure, code: Int? = null) {
        Log.e(TAG, "GATT failure reason=$reason code=$code phase=${state.value.connection} address=${state.value.device?.address}")
        DeviceDiagnosticsLog.event("GATT", "role=$diagnosticRole FAILURE reason=$reason code=$code phase=${state.value.connection} address=${state.value.device?.address}")
        releaseGatt()
        mutableState.value = state.value.copy(connection = ConnectionState.FAILED,
            issue = GattIssue(reason, code), metrics = TrainerMetrics(), cyclingPower = null,
            cyclingSpeedCadence = null)
    }

    private fun releaseGatt(): Boolean {
        handler.removeCallbacks(timeout)
        ftmsControl?.close(); ftmsControl = null
        fec.reset()
        val previous = gatt
        gatt = null // Invalidate queued callbacks before disconnect/close.
        measurementCharacteristic = null
        cyclingPowerCharacteristic = null
        speedCadenceCharacteristic = null
        supplementalSubscriptions.clear()
        crankCadence.reset(); cscCadence.reset(); cscWheelRpm.reset()
        pendingCccd = null
        var clean = true
        if (previous != null) {
            try { previous.disconnect() } catch (error: RuntimeException) {
                clean = false
                Log.e(TAG, "GATT disconnect failed", error)
            }
            try { previous.close() } catch (error: RuntimeException) {
                clean = false
                Log.e(TAG, "GATT close failed", error)
            }
        }
        return clean
    }

    fun disconnect() {
        if (simulated) {
            simulated = false
            mutableState.value = state.value.copy(connection = ConnectionState.DISCONNECTED,
                metrics = TrainerMetrics(), cyclingPower = null, cyclingSpeedCadence = null, issue = null)
            return
        }
        if (gatt != null) {
            Log.i(TAG, "Disconnect requested address=${state.value.device?.address}")
            DeviceDiagnosticsLog.event("GATT", "role=$diagnosticRole disconnect address=${state.value.device?.address}")
        }
        val clean = releaseGatt()
        // Retain the discovered UUIDs for diagnosis, but never show old measurements as live.
        mutableState.value = state.value.copy(connection = ConnectionState.DISCONNECTED,
            metrics = TrainerMetrics(), cyclingPower = null, cyclingSpeedCadence = null,
            issue = if (clean) state.value.issue else GattIssue(GattFailure.CLEANUP_FAILED))
    }

    fun close() {
        if (closed) return
        closed = true
        disconnect()
        context.unregisterReceiver(receiver)
    }

    private companion object { const val TAG = "RideLabGatt" }
}
