package com.isaac.ridelab

import android.Manifest
import com.isaac.ridelab.ble.BluetoothPermissionPolicy
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.content.pm.PackageManager
import android.content.pm.ActivityInfo
import androidx.core.content.ContextCompat
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.activity.result.contract.ActivityResultContracts
import com.isaac.ridelab.ui.screen.HistoryViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import com.isaac.ridelab.ui.screen.CsvExportState
import com.isaac.ridelab.export.RideCsvExporter
import com.isaac.ridelab.data.model.DiscoveredDevice
import com.isaac.ridelab.locale.AppLocale
import com.isaac.ridelab.ui.screen.DevicesViewModel
import com.isaac.ridelab.ui.theme.RideLabTheme
import com.isaac.ridelab.widget.RideWidgetUpdater

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.activityContext(newBase))
    }

    private lateinit var history: HistoryViewModel
    private lateinit var workoutLibrary: com.isaac.ridelab.ui.workout.WorkoutLibraryViewModel
    private var handledWorkoutImportUri: String? = null
    private var pendingCsvRide: Long? = null
    private val csvDocument = registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        val id = pendingCsvRide
        pendingCsvRide = null
        if (uri != null && id != null) {
            history.exportCsv(id, uri, resources.getStringArray(R.array.ride_csv_headers).toList())
        }
    }
    private lateinit var devices: DevicesViewModel
    private var notificationStartPending = false
    private var notificationWorkoutKey: String? = null
    private var notificationSimulatedRoute: com.isaac.ridelab.data.model.SimulatedRouteRef? = null
    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        val requested = notificationStartPending
        val workoutKey = notificationWorkoutKey
        val simulatedRoute = notificationSimulatedRoute
        notificationStartPending = false; notificationWorkoutKey = null; notificationSimulatedRoute = null
        if (requested && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
            if (simulatedRoute != null) devices.startSimulatedRoute(simulatedRoute)
            else if (workoutKey == null) devices.startRide() else devices.startWorkoutByKey(workoutKey)
        }
    }
    private val permissions = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        val selected = devices.pendingConnection
        val heartRateSelected = devices.pendingHeartRateConnection
        val powerMeter1Selected = devices.pendingPowerMeter1Connection
        val powerMeter2Selected = devices.pendingPowerMeter2Connection
        devices.pendingConnection = null
        devices.pendingHeartRateConnection = null
        devices.pendingPowerMeter1Connection = null
        devices.pendingPowerMeter2Connection = null
        val canScan = devices.scanner.refreshAvailability()
        Log.i("RideLabGatt", "Permission result address=${selected?.address} permissions=$it")
        if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
            // Retry the exact selection even on denial, so the client publishes a visible failure.
            when {
                heartRateSelected != null -> devices.connectHeartRate(heartRateSelected)
                powerMeter1Selected != null -> devices.connectPowerMeter1(powerMeter1Selected)
                powerMeter2Selected != null -> devices.connectPowerMeter2(powerMeter2Selected)
                selected != null -> devices.connect(selected)
                canScan -> devices.scanner.start()
            }
        } else {
            Log.i("RideLabGatt", "Permission result received outside foreground; connection not started")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        RideWidgetUpdater.updateAll(applicationContext)
        handledWorkoutImportUri = savedInstanceState?.getString("handled_workout_import_uri")
        devices = ViewModelProvider(this)[DevicesViewModel::class.java]
        notificationStartPending = savedInstanceState?.getBoolean("notification_start_pending") ?: false
        notificationWorkoutKey = savedInstanceState?.getString("notification_workout_key")
            ?: com.isaac.ridelab.workout.WorkoutId.entries.firstOrNull {
                it.name == savedInstanceState?.getString("notification_workout")
            }?.let(com.isaac.ridelab.workout.BuiltInWorkouts::keyOf)
        notificationSimulatedRoute = savedInstanceState?.getString("notification_route_id")?.let { id ->
            com.isaac.ridelab.data.model.SimulatedRouteRef(id,
                savedInstanceState.getString("notification_route_name") ?: id,
                savedInstanceState.getDouble("notification_route_distance", 0.0))
        }
        val ftp = ViewModelProvider(this)[com.isaac.ridelab.ui.screen.FtpViewModel::class.java]
        val erg = ViewModelProvider(this)[com.isaac.ridelab.ui.screen.ErgTargetViewModel::class.java]
        history = ViewModelProvider(this)[HistoryViewModel::class.java]
        pendingCsvRide = savedInstanceState?.takeIf { it.containsKey("csv_ride_id") }?.getLong("csv_ride_id")
        lifecycleScope.launch {
            repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                history.csvExport.collect { status ->
                    val message = when (status) {
                        CsvExportState.SUCCESS -> R.string.csv_export_success
                        CsvExportState.FAILED -> R.string.csv_export_failed
                        else -> null
                    }
                    if (message != null) {
                        android.widget.Toast.makeText(this@MainActivity, message, android.widget.Toast.LENGTH_SHORT).show()
                        history.acknowledgeExport()
                    }
                }
            }
        }
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.rgb(9, 13, 18)))
        val appearanceModel = ViewModelProvider(this)[com.isaac.ridelab.ui.settings.AppearanceViewModel::class.java]
        val samplingModel = ViewModelProvider(this)[com.isaac.ridelab.ui.settings.SamplingSettingsViewModel::class.java]
        val routeModel = ViewModelProvider(this)[com.isaac.ridelab.ui.route.SimulatedRouteViewModel::class.java]
        val cyclingClaw = ViewModelProvider(this)[com.isaac.ridelab.ui.cyclingclaw.CyclingClawViewModel::class.java]
        workoutLibrary = ViewModelProvider(this)[com.isaac.ridelab.ui.workout.WorkoutLibraryViewModel::class.java]
        setContent {
            RideLabTheme {
                com.isaac.ridelab.ui.screen.AppShell(devices, history, ftp, erg,
                    ::onDeviceSelected, ::onHeartRateSelected, ::onStartRide,
                    scan = {
                        devices.pendingConnection = null
                        devices.pendingHeartRateConnection = null
                        devices.pendingPowerMeter1Connection = null
                        devices.pendingPowerMeter2Connection = null
                        if (devices.scanner.hasPermissions()) devices.scanner.start() else requestBluetoothPermissions()
                    },
                    appSettings = { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))) },
                    bluetoothSettings = { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) },
                    locationSettings = { startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) },
                    language = ::selectLanguage, enableOverlay = ::enableOverlay, exportCsv = ::exportCsv,
                    startWorkout = ::onStartWorkout, appearanceModel = appearanceModel,
                    samplingModel = samplingModel, routeModel = routeModel,
                    startSimulatedRoute = ::onStartSimulatedRoute,
                    startWorkoutByKey = ::onStartWorkoutKey,
                    workoutLibrary = workoutLibrary,
                    cyclingClawModel = cyclingClaw,
                    cyclingClawContent = {
                        com.isaac.ridelab.ui.cyclingclaw.CyclingClawRoute(
                            cyclingClaw, routeModel, onProfileSynced = ftp::refresh
                        )
                    },
                    connectPowerMeter1 = ::onPowerMeter1Selected,
                    connectPowerMeter2 = ::onPowerMeter2Selected,
                    setWorkoutOrientation = ::setWorkoutOrientation)
            }
        }
        handleWorkoutImportIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // An explicit new share/open is allowed to re-import the same URI.
        handledWorkoutImportUri = null
        handleWorkoutImportIntent(intent)
    }

    /** .zwo opened from Downloads or shared from CyclingClaw: import it and show the library. */
    private fun handleWorkoutImportIntent(intent: Intent?) {
        if (intent == null) return
        val uri = when (intent.action) {
            Intent.ACTION_SEND -> if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            Intent.ACTION_VIEW -> intent.data
            else -> null
        } ?: return
        val key = uri.toString()
        if (key == handledWorkoutImportUri) return
        handledWorkoutImportUri = key
        workoutLibrary.importZwoFromIntent(uri)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        pendingCsvRide?.let { outState.putLong("csv_ride_id", it) }
        outState.putBoolean("notification_start_pending", notificationStartPending)
        outState.putString("notification_workout_key", notificationWorkoutKey)
        notificationSimulatedRoute?.let { route ->
            outState.putString("notification_route_id", route.id)
            outState.putString("notification_route_name", route.name)
            outState.putDouble("notification_route_distance", route.totalDistanceMeters)
        }
        outState.putString("handled_workout_import_uri", handledWorkoutImportUri)
        super.onSaveInstanceState(outState)
    }

    private fun exportCsv(id: Long, startEpochMillis: Long) {
        if (pendingCsvRide != null || history.csvExport.value == CsvExportState.WRITING) return
        pendingCsvRide = id
        try {
            csvDocument.launch(RideCsvExporter.filename(startEpochMillis))
        } catch (error: Exception) {
            pendingCsvRide = null
            history.exportFailed(error)
        }
    }

    override fun onResume() {
        super.onResume()
        devices.scanner.refreshAvailability()
    }

    override fun onStart() {
        super.onStart()
        devices.enterForeground()
    }

    override fun onStop() {
        if (!isChangingConfigurations) devices.leaveForeground()
        super.onStop()
    }

    private fun requestBluetoothPermissions() {
        permissions.launch(BluetoothPermissionPolicy.runtimePermissions())
    }

    private fun setWorkoutOrientation(reversePortrait: Boolean?) {
        requestedOrientation = when (reversePortrait) {
            true -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
            false -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            null -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    internal fun onDeviceSelected(selected: DiscoveredDevice) {
        Log.i("RideLabGatt", "Device tapped address=${selected.address} name=${selected.name}")
        devices.pendingConnection = null
        devices.pendingHeartRateConnection = null
        devices.pendingPowerMeter1Connection = null
        devices.pendingPowerMeter2Connection = null
        // The client immediately publishes selection + CONNECTING (or a typed permission failure).
        devices.connect(selected)
        if (!devices.scanner.hasPermissions()) {
            devices.pendingConnection = selected
            Log.i("RideLabGatt", "Requesting Bluetooth permission address=${selected.address}")
            requestBluetoothPermissions()
        }
    }

    internal fun onHeartRateSelected(selected: DiscoveredDevice) {
        Log.i("RideLabHeartRate", "Device tapped address=${selected.address} name=${selected.name}")
        devices.pendingConnection = null
        devices.pendingHeartRateConnection = null
        devices.pendingPowerMeter1Connection = null
        devices.pendingPowerMeter2Connection = null
        devices.connectHeartRate(selected)
        if (!devices.scanner.hasPermissions()) {
            devices.pendingHeartRateConnection = selected
            requestBluetoothPermissions()
        }
    }

    internal fun onPowerMeter1Selected(selected: DiscoveredDevice) {
        Log.i("RideLabPowerMeter", "Device 1 tapped address=${selected.address} name=${selected.name}")
        devices.pendingConnection = null
        devices.pendingHeartRateConnection = null
        devices.pendingPowerMeter1Connection = null
        devices.pendingPowerMeter2Connection = null
        devices.connectPowerMeter1(selected)
        if (!devices.scanner.hasPermissions()) {
            devices.pendingPowerMeter1Connection = selected
            requestBluetoothPermissions()
        }
    }

    internal fun onPowerMeter2Selected(selected: DiscoveredDevice) {
        Log.i("RideLabPowerMeter", "Device 2 tapped address=${selected.address} name=${selected.name}")
        devices.pendingConnection = null
        devices.pendingHeartRateConnection = null
        devices.pendingPowerMeter1Connection = null
        devices.pendingPowerMeter2Connection = null
        devices.connectPowerMeter2(selected)
        if (!devices.scanner.hasPermissions()) {
            devices.pendingPowerMeter2Connection = selected
            requestBluetoothPermissions()
        }
    }

    private fun onStartRide() {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this,
                Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationStartPending = true; notificationWorkoutKey = null; notificationSimulatedRoute = null
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else devices.startRide()
    }

    private fun onStartWorkout(id: com.isaac.ridelab.workout.WorkoutId) =
        onStartWorkoutKey(com.isaac.ridelab.workout.BuiltInWorkouts.keyOf(id))

    private fun onStartWorkoutKey(key: String) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this,
                Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationStartPending = true; notificationWorkoutKey = key; notificationSimulatedRoute = null
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else devices.startWorkoutByKey(key)
    }

    private fun onStartSimulatedRoute(route: com.isaac.ridelab.data.model.SimulatedRouteRef) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this,
                Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationStartPending = true; notificationWorkoutKey = null; notificationSimulatedRoute = route
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else devices.startSimulatedRoute(route)
    }

    private fun enableOverlay() {
        if (Settings.canDrawOverlays(this)) {
            devices.setOverlay(true)
        } else {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            } catch (e: android.content.ActivityNotFoundException) {
                Log.e("RideLabOverlay", "Overlay permission settings unavailable", e)
                android.widget.Toast.makeText(this, R.string.overlay_failure, android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun selectLanguage(language: String) {
        val model = ViewModelProvider(this)[com.isaac.ridelab.ui.settings.AppearanceViewModel::class.java]
        if (model.selectLanguage(com.isaac.ridelab.locale.AppLanguage.fromTag(language))) recreate()
    }
}
