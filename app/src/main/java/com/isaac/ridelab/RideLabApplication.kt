package com.isaac.ridelab

import android.app.Application
import com.isaac.ridelab.ble.diagnostics.DeviceDiagnosticsLog
import com.isaac.ridelab.locale.AppLocale

class RideLabApplication : Application() {
    val rideDatabase by lazy {
        androidx.room.Room.databaseBuilder(this, com.isaac.ridelab.data.local.RideDatabase::class.java, "ridelab.db").addMigrations(com.isaac.ridelab.data.local.RideDatabase.MIGRATION_1_2, com.isaac.ridelab.data.local.RideDatabase.MIGRATION_2_3, com.isaac.ridelab.data.local.RideDatabase.MIGRATION_3_4, com.isaac.ridelab.data.local.RideDatabase.MIGRATION_4_5, com.isaac.ridelab.data.local.RideDatabase.MIGRATION_5_6, com.isaac.ridelab.data.local.RideDatabase.MIGRATION_6_7, com.isaac.ridelab.data.local.RideDatabase.MIGRATION_7_8, com.isaac.ridelab.data.local.RideDatabase.MIGRATION_8_9, com.isaac.ridelab.data.local.RideDatabase.MIGRATION_9_10, com.isaac.ridelab.data.local.RideDatabase.MIGRATION_10_11).build()
    }
    val weightSettings by lazy { com.isaac.ridelab.data.repository.WeightSettings(this) }
    val samplingSettings by lazy { com.isaac.ridelab.data.repository.SamplingSettings(this) }
    val simulatedRouteStore by lazy { com.isaac.ridelab.data.repository.SimulatedRouteStore(this) }
    val simulationSetupSettings by lazy { com.isaac.ridelab.data.repository.SimulationSetupSettings(this) }
    val ftpSettings by lazy { com.isaac.ridelab.data.repository.FtpSettings(this) }
    val smartErgSettings by lazy { com.isaac.ridelab.data.repository.SmartErgSettings(this) }
    val lastConnectedDevices by lazy { com.isaac.ridelab.data.repository.LastConnectedDeviceStore(this) }
    val cyclingClawAccountStore by lazy { com.isaac.ridelab.data.repository.CyclingClawAccountStore(this) }
    val rampReview by lazy { com.isaac.ridelab.workout.RampResultReview(ftpSettings::save) }
    val workoutRepository by lazy { com.isaac.ridelab.data.repository.WorkoutRepository(this) }
    val rideRepository by lazy { com.isaac.ridelab.data.repository.RoomRideRepository(rideDatabase.rides(), ftpSettings::read, weightSettings::read) }
    override fun onCreate() {
        super.onCreate()
        // Seed the platform locale before the first Activity and its resources are created.
        AppLocale.initialize(this)
        // File-backed, local-only diagnostics for real trainer adaptation work.
        DeviceDiagnosticsLog.initialize(this)
    }
}
