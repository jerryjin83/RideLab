package com.isaac.ridelab.data.model

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** Free-ride-only assistance. The two modes are mutually exclusive. */
enum class ErgAssistMode { OFF, SMART_ADJUST, HEART_RATE_LOCK }

/** Declared intent; the model may adjust only inside this FTP band. */
enum class SmartErgIntent(
    val networkValue: String,
    private val lowFraction: Double,
    private val highFraction: Double,
) {
    RECOVERY("recovery", 0.45, 0.55),
    ENDURANCE("endurance", 0.56, 0.75),
    TEMPO("tempo", 0.76, 0.87),
    THRESHOLD("threshold", 0.88, 1.02);

    fun range(ftp: Int): IntRange {
        val low = maxOf(30, ceil(ftp * lowFraction).toInt())
        val high = minOf(1500, floor(ftp * highFraction).toInt())
        return low..high
    }

    fun midpoint(ftp: Int): Int {
        val range = range(ftp)
        return ((range.first + range.last) / 2.0).roundToInt().coerceIn(range.first, range.last)
    }

    companion object {
        fun fromNetwork(value: String): SmartErgIntent? =
            entries.firstOrNull { it.networkValue == value.trim().lowercase() }
    }
}

enum class SmartErgAction { RAISE, LOWER, HOLD }

enum class SmartErgIntentState {
    STEADY, UNDER_TARGET, OVER_TARGET, FATIGUING, ERRATIC, INSUFFICIENT_DATA;

    companion object {
        fun fromNetwork(value: String): SmartErgIntentState? = when (value.trim().lowercase()) {
            "steady" -> STEADY
            "under_target" -> UNDER_TARGET
            "over_target" -> OVER_TARGET
            "fatiguing" -> FATIGUING
            "erratic" -> ERRATIC
            "insufficient_data" -> INSUFFICIENT_DATA
            else -> null
        }
    }
}

enum class ErgAssistPhase { OFF, ARMED, COLLECTING, ACTIVE, PAUSED, SUSPENDED }

/** UI maps these stable codes to localized strings; no translated text belongs here. */
enum class ErgAssistIssue {
    LOGIN_REQUIRED,
    FTP_REQUIRED,
    HEART_RATE_REQUIRED,
    CADENCE_UNAVAILABLE,
    TRAINER_UNAVAILABLE,
    TARGET_REJECTED,
    INVALID_DATA,
    SENSOR_LOST,
    HIGH_HEART_RATE,
    NETWORK,
    TIMEOUT,
    AUTH_REQUIRED,
    RATE_LIMITED,
    SERVER,
    INVALID_ADVICE,
    FAILED_TOO_MANY,
    MANUAL_OVERRIDE,
    UNSUPPORTED,
}

/** Projection of the service-owned assist. No timer or BLE state lives in Compose. */
data class ErgAssistState(
    val mode: ErgAssistMode = ErgAssistMode.OFF,
    val phase: ErgAssistPhase = ErgAssistPhase.OFF,
    val intent: SmartErgIntent? = null,
    val targetHrBpm: Int? = null,
    val startingTargetW: Int? = null,
    val currentTargetW: Int? = null,
    val secondsToNextEvaluation: Int? = null,
    val waitingForAdvice: Boolean = false,
    val lastAction: SmartErgAction? = null,
    val lastTargetW: Int? = null,
    val lastIntentState: SmartErgIntentState? = null,
    val lastConfidence: Double? = null,
    val lastReason: String? = null,
    val consecutiveFailures: Int = 0,
    val issue: ErgAssistIssue? = null,
) {
    val active: Boolean
        get() = phase == ErgAssistPhase.ACTIVE || phase == ErgAssistPhase.COLLECTING
}
