package com.isaac.ridelab.cyclingclaw

/** Typed failure kinds; presentation maps them to localized strings. */
enum class CyclingClawError {
    URL,
    LOCAL_HTTP,
    NETWORK,
    TIMEOUT,
    UNAUTHORIZED,
    FORBIDDEN,
    RATE_LIMITED,
    REJECTED,
    RESPONSE,
    TOO_LARGE,
    SERVER,
    STORAGE
}

sealed interface CyclingClawResult<out T> {
    data class Success<T>(val value: T) : CyclingClawResult<T>
    data class Failure(val error: CyclingClawError, val detail: String? = null) : CyclingClawResult<Nothing>
}

/** One cycling calendar event from GET /api/me/training-events. */
data class CyclingClawCourse(
    val id: String,
    val date: String,
    val time: String,
    val name: String,
    val description: String,
    val type: String,
    val durationMinutes: Int?,
    val tss: Int?,
    val distanceMeters: Double?,
    val completed: Boolean = false,
) {
    val isCycling: Boolean
        get() {
            val kind = type.lowercase()
            return kind.isBlank() || "ride" in kind || "bike" in kind || "cycl" in kind
        }

    /** Road rides, strength and stretching stay in CyclingClaw; RideLab only trains indoor courses. */
    val isIndoorTrainerCourse: Boolean
        get() = type.trim().lowercase() in setOf("indoorride", "virtualride")

    val importable: Boolean get() = isIndoorTrainerCourse && description.isNotBlank()
}

/** The subset of CyclingClaw's profile that RideLab can actually store. */
data class CyclingClawProfile(
    val ftp: Int?,
    val weightKg: Double?,
    val maxHeartRate: Int? = null
)

/** Result of POST /api/me/strava/upload. */
enum class CyclingClawStravaUploadStatus { COMPLETED, PROCESSING }

data class CyclingClawStravaUpload(
    val status: CyclingClawStravaUploadStatus,
    val uploadId: Long?,
    val activityId: Long?
)

/** Result of POST /api/me/intervals/upload. created=false means it was a duplicate. */
data class CyclingClawIntervalsUpload(
    val created: Boolean,
    val activityIds: List<String>
)

/** Local account state. The password is only sent to /auth/native-login and never stored. */
data class CyclingClawAccount(
    val serverUrl: String = CyclingClawEndpointPolicy.DEFAULT_SERVER,
    val username: String = "",
    val token: String = "",
    val allowLocalHttp: Boolean = false
) {
    val signedIn: Boolean get() = token.isNotBlank()

    /** Never let a data-class toString/diagnostic leak the bearer token. */
    override fun toString(): String =
        "CyclingClawAccount(serverUrl=$serverUrl, username=$username, token=***, allowLocalHttp=$allowLocalHttp)"
}

/** Result of the authenticated Street View proxy on CyclingClaw. */
sealed interface CyclingClawStreetViewResult {
    data class Success(
        val image: ByteArray,
        val panoId: String?,
        val provider: String,
        val attribution: String
    ) : CyclingClawStreetViewResult
    data object NoCoverage : CyclingClawStreetViewResult
    data object StalePano : CyclingClawStreetViewResult
    data object NotConfigured : CyclingClawStreetViewResult
    data class Failure(val error: CyclingClawError, val detail: String? = null) : CyclingClawStreetViewResult
}
