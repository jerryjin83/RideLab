package com.isaac.ridelab.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

enum class StoredRideStatus { ACTIVE, COMPLETED, ABORTED }

@Entity(tableName = "ride_sessions", indices = [Index(value = ["activeSlot"], unique = true)])
data class RideSession(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startTimeEpochMillis: Long,
    val endTimeEpochMillis: Long? = null,
    val durationMillis: Long = 0,
    val status: StoredRideStatus = StoredRideStatus.ACTIVE,
    val trainerName: String? = null,
    val trainerAddress: String? = null,
    val heartRateSensorName: String? = null,
    val heartRateSensorAddress: String? = null,
    val lastTargetPowerWatts: Int? = null,
    // SQLite permits multiple NULLs in a unique index, but only one ACTIVE slot.
    val activeSlot: Int? = 1,
    val analyticsFtpWatts: Int? = null,
    val bodyWeightKg: Double? = null,
    val simulatedRouteId: String? = null,
    /** Snapshot of the simulated-route setup; null for ordinary rides and old rows. */
    val simulationBikeWeightKg: Double? = null,
    val simulationTirePressurePsi: Double? = null,
    /** Name shown in history even if the imported roadbook is later deleted. */
    val simulatedRouteName: String? = null,
    /** CdA used for virtual speed, snapshotted at ride start. Null = legacy/default. */
    val simulationCdaM2: Double? = null,
    /** Course name/steps/targets snapshot; uploaded as the Strava activity description. */
    val workoutDescription: String? = null,
    /** CyclingClaw calendar event that was started for this ride, if any. */
    val calendarEventId: String? = null,
    /** Versioned structured-step snapshot for the history course chart. */
    val workoutStructureJson: String? = null,
)

