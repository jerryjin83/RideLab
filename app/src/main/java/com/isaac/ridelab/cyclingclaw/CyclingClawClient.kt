package com.isaac.ridelab.cyclingclaw

import com.isaac.ridelab.data.model.SimulatedRoute
import com.isaac.ridelab.data.model.SimulatedRouteGeometry
import com.isaac.ridelab.data.model.SimulatedRoutePoint
import com.isaac.ridelab.data.model.SimulatedRouteSummary
import com.isaac.ridelab.data.model.SmartErgAction
import com.isaac.ridelab.data.model.SmartErgIntentState
import com.isaac.ridelab.data.model.StravaSegmentQueryBox
import com.isaac.ridelab.data.model.StravaSegmentCandidate
import com.isaac.ridelab.data.model.StravaSegmentLeaderboard
import org.json.JSONArray
import com.isaac.ridelab.workout.ZwoParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.UUID

/**
 * Minimal CyclingClaw API client for RideLab.
 *
 * It only talks to the configured CyclingClaw server: no redirects, bounded
 * response bodies, explicit timeouts and a Bearer token on authenticated calls.
 */
class CyclingClawClient(
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 30_000,
    private val totalTimeoutMs: Long = 60_000,
    private val maxJsonBytes: Int = 2 * 1024 * 1024
) {
    suspend fun login(
        serverUrl: String,
        username: String,
        password: String,
        allowLocalHttp: Boolean
    ): CyclingClawResult<String> {
        CyclingClawEndpointPolicy.baseProblem(serverUrl, allowLocalHttp)?.let {
            return CyclingClawResult.Failure(it)
        }
        val body = JSONObject().put("username", username).put("password", password).toString()
        val response = send(
            method = "POST",
            url = CyclingClawEndpointPolicy.apiUrl(serverUrl, "/auth/native-login"),
            token = null,
            jsonBody = body,
            allowLocalHttp = allowLocalHttp,
            maxBytes = maxJsonBytes
        )
        response.failureOrNull()?.let { return it }
        val token = runCatching {
            JSONObject(response.bodyText()).getString("access_token").trim()
        }.getOrNull()
        // Never let a server-controlled bearer token inject request headers.
        if (token.isNullOrBlank() || !TOKEN.matches(token)) {
            return CyclingClawResult.Failure(CyclingClawError.RESPONSE)
        }
        return CyclingClawResult.Success(token)
    }

    suspend fun listCourses(
        serverUrl: String,
        token: String,
        allowLocalHttp: Boolean
    ): CyclingClawResult<List<CyclingClawCourse>> {
        CyclingClawEndpointPolicy.baseProblem(serverUrl, allowLocalHttp)?.let {
            return CyclingClawResult.Failure(it)
        }
        val response = send(
            method = "GET",
            url = CyclingClawEndpointPolicy.apiUrl(serverUrl, "/me/training-events"),
            token = token,
            jsonBody = null,
            allowLocalHttp = allowLocalHttp,
            maxBytes = maxJsonBytes
        )
        response.failureOrNull()?.let { return it }
        // Parsing an up-to-2 MiB server response must not run on the main thread.
        return withContext(Dispatchers.Default) {
            try {
                val events = JSONObject(response.bodyText()).optJSONArray("events")
                    ?: return@withContext CyclingClawResult.Failure(CyclingClawError.RESPONSE)
                val courses = buildList {
                    for (index in 0 until events.length()) {
                        val item = events.optJSONObject(index) ?: continue
                        val id = item.optString("id").takeIf { it.isNotBlank() } ?: continue
                        val name = item.optString("name").takeIf { it.isNotBlank() } ?: continue
                        add(
                            CyclingClawCourse(
                                id = id,
                                date = item.optString("date"),
                                time = item.optString("time"),
                                name = name,
                                description = item.optString("description"),
                                type = item.optString("type"),
                                durationMinutes = if (item.isNull("duration_min")) null else item.optInt("duration_min"),
                                tss = if (item.isNull("tss")) null else item.optInt("tss"),
                                distanceMeters = if (item.isNull("distance_m")) null else item.optDouble("distance_m"),
                                completed = item.optBoolean("completed", false),
                            )
                        )
                    }
                }
                // LazyColumn keys must be unique; never trust server ids to be unique.
                // The server returns ascending order for the calendar; RideLab shows newest first.
                CyclingClawResult.Success(
                    courses.filter { it.isIndoorTrainerCourse }
                        .distinctBy { it.id }
                        .sortedWith(
                            compareByDescending<CyclingClawCourse> { it.date }
                                .thenByDescending { it.time }
                        )
                )
            } catch (_: Exception) {
                CyclingClawResult.Failure(CyclingClawError.RESPONSE)
            }
        }
    }

    /**
     * One-shot free-ride smart-ERG advice. This does NOT use the chat endpoint.
     * The phone supplies only the latest 60 s aggregates and revalidates any
     * step locally; no GPS, raw 1 Hz history or chat text is included.
     */
    suspend fun suggestSmartErgAdjustment(
        serverUrl: String,
        token: String,
        allowLocalHttp: Boolean,
        request: CyclingClawSmartErgRequest,
        locale: String,
    ): CyclingClawResult<CyclingClawSmartErgAdvice> {
        CyclingClawEndpointPolicy.baseProblem(serverUrl, allowLocalHttp)?.let {
            return CyclingClawResult.Failure(it)
        }
        if (request.buckets.size != 12 || request.buckets.any { it.startSeconds !in 0..60 }) {
            return CyclingClawResult.Failure(CyclingClawError.RESPONSE)
        }
        val body = buildSmartErgRequestJson(request)
        val response = send(
            method = "POST",
            url = CyclingClawEndpointPolicy.apiUrl(serverUrl, "/me/smart-erg/adjust"),
            token = token,
            jsonBody = body.toString(),
            allowLocalHttp = allowLocalHttp,
            maxBytes = 64 * 1024,
            extraHeaders = mapOf("X-Locale" to locale.take(32)),
        )
        response.failureOrNull()?.let { return it }
        return withContext(Dispatchers.Default) {
            try {
                val json = JSONObject(response.bodyText())
                val action = when (json.optString("action")) {
                    "raise" -> SmartErgAction.RAISE
                    "lower" -> SmartErgAction.LOWER
                    "hold" -> SmartErgAction.HOLD
                    else -> return@withContext CyclingClawResult.Failure(CyclingClawError.RESPONSE)
                }
                val state = SmartErgIntentState.fromNetwork(json.optString("intent_state"))
                    ?: return@withContext CyclingClawResult.Failure(CyclingClawError.RESPONSE)
                val confidence = json.optDouble("confidence", Double.NaN)
                val target = json.optInt("target_w", Int.MIN_VALUE)
                val window = json.optInt("window_index", Int.MIN_VALUE)
                val id = json.optString("decision_id").trim()
                val reason = json.optString("reason").trim()
                if (!confidence.isFinite() || confidence !in 0.0..1.0 || target == Int.MIN_VALUE ||
                    window == Int.MIN_VALUE || id.isBlank() || reason.isBlank() || reason.length > 300) {
                    return@withContext CyclingClawResult.Failure(CyclingClawError.RESPONSE)
                }
                CyclingClawResult.Success(
                    CyclingClawSmartErgAdvice(id, window, action, target, state, confidence, reason)
                )
            } catch (_: Exception) {
                CyclingClawResult.Failure(CyclingClawError.RESPONSE)
            }
        }
    }

    private fun buildSmartErgRequestJson(request: CyclingClawSmartErgRequest): JSONObject {
        fun nullable(value: Double?): Any = value ?: JSONObject.NULL
        val power = JSONObject()
            .put("trainer_avg_w", request.trainerAvgWatts)
            .put("trainer_std_w", request.trainerStdWatts)
            .put("external1_avg_w", nullable(request.external1AvgWatts))
            .put("external2_avg_w", nullable(request.external2AvgWatts))
        val cadence = JSONObject()
            .put("avg_rpm", request.cadenceAvgRpm)
            .put("min_rpm", request.cadenceMinRpm)
            .put("zero_seconds", request.cadenceZeroSeconds)
        val heart = JSONObject()
            .put("avg_bpm", request.heartRateAvgBpm)
            .put("max_bpm", request.heartRateMaxBpm)
            .put("start_bpm", request.heartRateStartBpm)
            .put("end_bpm", request.heartRateEndBpm)
        val buckets = JSONArray()
        for (bucket in request.buckets) {
            buckets.put(JSONObject()
                .put("start_s", bucket.startSeconds)
                .put("power_w", nullable(bucket.powerWatts))
                .put("cadence_rpm", nullable(bucket.cadenceRpm))
                .put("heart_rate_bpm", nullable(bucket.heartRateBpm)))
        }
        val previous = JSONArray()
        for (entry in request.previous) {
            previous.put(JSONObject()
                .put("window_index", entry.windowIndex)
                .put("action", when (entry.action) {
                    SmartErgAction.RAISE -> "raise"
                    SmartErgAction.LOWER -> "lower"
                    SmartErgAction.HOLD -> "hold"
                })
                .put("target_w", entry.targetWatts)
                .put("avg_power_w", entry.avgPowerWatts)
                .put("avg_hr_bpm", entry.avgHeartRateBpm))
        }
        return JSONObject()
            .put("version", 1)
            .put("ride_id", request.rideId)
            .put("window_index", request.windowIndex)
            .put("window_start_elapsed_s", request.windowStartElapsedSeconds)
            .put("intent", request.intent.networkValue)
            .put("ftp_w", request.ftpWatts)
            .put("max_hr_bpm", request.maxHeartRateBpm?.let { it } ?: JSONObject.NULL)
            .put("current_target_w", request.currentTargetWatts)
            .put("limits", JSONObject()
                .put("min_w", request.minTargetWatts)
                .put("max_w", request.maxTargetWatts)
                .put("max_step_w", request.maxStepWatts))
            .put("power", power)
            .put("cadence", cadence)
            .put("heart_rate", heart)
            .put("buckets", buckets)
            .put("previous", previous)
    }

    /**
     * Read-only Strava segment lookup through CyclingClaw. The route geometry is
     * reduced to boxes before leaving RideLab; no Strava token ever reaches the app.
     */
    suspend fun exploreStravaSegments(
        serverUrl: String,
        token: String,
        allowLocalHttp: Boolean,
        boxes: List<StravaSegmentQueryBox>
    ): CyclingClawResult<List<StravaSegmentCandidate>> {
        CyclingClawEndpointPolicy.baseProblem(serverUrl, allowLocalHttp)?.let {
            return CyclingClawResult.Failure(it)
        }
        val limited = boxes.take(24)
        if (limited.isEmpty()) return CyclingClawResult.Success(emptyList())
        val encodedBoxes = JSONArray()
        for (box in limited) {
            if (!box.south.isFinite() || !box.west.isFinite() || !box.north.isFinite() || !box.east.isFinite()) {
                return CyclingClawResult.Failure(CyclingClawError.RESPONSE)
            }
            encodedBoxes.put(JSONArray().put(box.south).put(box.west).put(box.north).put(box.east))
        }
        val payload = JSONObject().put("boxes", encodedBoxes).toString()
        val response = send(
            method = "POST",
            url = CyclingClawEndpointPolicy.apiUrl(serverUrl, "/me/strava/segments/explore"),
            token = token,
            jsonBody = payload,
            allowLocalHttp = allowLocalHttp,
            maxBytes = maxJsonBytes
        )
        response.failureOrNull()?.let { return it }
        return withContext(Dispatchers.Default) {
            try {
                val rows = JSONObject(response.bodyText()).optJSONArray("segments")
                    ?: return@withContext CyclingClawResult.Failure(CyclingClawError.RESPONSE)
                val segments = buildList {
                    for (index in 0 until rows.length()) {
                        val item = rows.optJSONObject(index) ?: continue
                        val id = item.optLong("id", -1L).takeIf { it > 0 } ?: continue
                        val name = item.optString("name").trim().takeIf { it.isNotBlank() } ?: continue
                        val startLat = item.optDoubleOrNull("start_lat") ?: continue
                        val startLng = item.optDoubleOrNull("start_lng") ?: continue
                        val endLat = item.optDoubleOrNull("end_lat") ?: continue
                        val endLng = item.optDoubleOrNull("end_lng") ?: continue
                        if (startLat !in -90.0..90.0 || endLat !in -90.0..90.0 ||
                            startLng !in -180.0..180.0 || endLng !in -180.0..180.0) continue
                        add(
                            StravaSegmentCandidate(
                                id = id,
                                name = name.take(200),
                                distanceMeters = item.optDoubleOrNull("distance_m") ?: 0.0,
                                averageGradePct = item.optDoubleOrNull("average_grade_pct"),
                                maximumGradePct = item.optDoubleOrNull("maximum_grade_pct"),
                                climbCategory = if (item.isNull("climb_category")) null else item.optInt("climb_category"),
                                startLat = startLat,
                                startLng = startLng,
                                endLat = endLat,
                                endLng = endLng,
                            )
                        )
                    }
                }
                CyclingClawResult.Success(segments)
            } catch (_: Exception) {
                CyclingClawResult.Failure(CyclingClawError.RESPONSE)
            }
        }
    }

    /** Read selected Strava segment leaderboards (KOM time / optional average watts). */
    suspend fun getStravaSegmentLeaderboards(
        serverUrl: String,
        token: String,
        allowLocalHttp: Boolean,
        segmentIds: List<Long>
    ): CyclingClawResult<List<StravaSegmentLeaderboard>> {
        CyclingClawEndpointPolicy.baseProblem(serverUrl, allowLocalHttp)?.let {
            return CyclingClawResult.Failure(it)
        }
        val ids = segmentIds.filter { it > 0L }.distinct().take(24)
        if (ids.isEmpty()) return CyclingClawResult.Success(emptyList())
        val encoded = JSONArray()
        ids.forEach { encoded.put(it) }
        val payload = JSONObject().put("segment_ids", encoded).toString()
        val response = send(
            method = "POST",
            url = CyclingClawEndpointPolicy.apiUrl(serverUrl, "/me/strava/segments/leaderboards"),
            token = token,
            jsonBody = payload,
            allowLocalHttp = allowLocalHttp,
            maxBytes = maxJsonBytes
        )
        response.failureOrNull()?.let { return it }
        return withContext(Dispatchers.Default) {
            try {
                val rows = JSONObject(response.bodyText()).optJSONArray("leaderboards")
                    ?: return@withContext CyclingClawResult.Failure(CyclingClawError.RESPONSE)
                val result = buildList {
                    for (index in 0 until rows.length()) {
                        val item = rows.optJSONObject(index) ?: continue
                        val id = item.optLong("segment_id", -1L).takeIf { it > 0 } ?: continue
                        val seconds = item.optInt("elapsed_time_s", 0).takeIf { it > 0 } ?: continue
                        add(
                            StravaSegmentLeaderboard(
                                segmentId = id,
                                elapsedTimeSeconds = seconds,
                                averageWatts = item.optDoubleOrNull("average_watts"),
                                athleteName = item.optString("athlete_name").trim().takeIf { it.isNotBlank() },
                            )
                        )
                    }
                }
                CyclingClawResult.Success(result)
            } catch (_: Exception) {
                CyclingClawResult.Failure(CyclingClawError.RESPONSE)
            }
        }
    }

    suspend fun getProfile(
        serverUrl: String,
        token: String,
        allowLocalHttp: Boolean
    ): CyclingClawResult<CyclingClawProfile> {
        CyclingClawEndpointPolicy.baseProblem(serverUrl, allowLocalHttp)?.let {
            return CyclingClawResult.Failure(it)
        }
        val response = send(
            method = "GET",
            url = CyclingClawEndpointPolicy.apiUrl(serverUrl, "/me/profile"),
            token = token,
            jsonBody = null,
            allowLocalHttp = allowLocalHttp,
            maxBytes = maxJsonBytes
        )
        response.failureOrNull()?.let { return it }
        return withContext(Dispatchers.Default) {
            try {
                val json = JSONObject(response.bodyText())
                CyclingClawResult.Success(
                    CyclingClawProfile(
                        ftp = if (json.isNull("ftp")) null else json.optInt("ftp"),
                        weightKg = if (json.isNull("weight_kg")) null else json.optDouble("weight_kg"),
                        maxHeartRate = json.optIntOrNull("max_heart_rate")?.takeIf { it in 80..230 }
                    )
                )
            } catch (_: Exception) {
                CyclingClawResult.Failure(CyclingClawError.RESPONSE)
            }
        }
    }

    suspend fun listRoutes(
        serverUrl: String,
        token: String,
        allowLocalHttp: Boolean
    ): CyclingClawResult<List<SimulatedRouteSummary>> {
        CyclingClawEndpointPolicy.baseProblem(serverUrl, allowLocalHttp)?.let {
            return CyclingClawResult.Failure(it)
        }
        val response = send(
            method = "GET",
            url = CyclingClawEndpointPolicy.apiUrl(serverUrl, "/routes"),
            token = token,
            jsonBody = null,
            allowLocalHttp = allowLocalHttp,
            maxBytes = maxJsonBytes
        )
        response.failureOrNull()?.let { return it }
        return withContext(Dispatchers.Default) {
            try {
                val rows = JSONObject(response.bodyText()).optJSONArray("routes")
                    ?: return@withContext CyclingClawResult.Failure(CyclingClawError.RESPONSE)
                val routes = buildList {
                    for (index in 0 until rows.length()) {
                        val item = rows.optJSONObject(index) ?: continue
                        parseRouteSummary(item)?.let(::add)
                    }
                }
                CyclingClawResult.Success(routes)
            } catch (_: Exception) {
                CyclingClawResult.Failure(CyclingClawError.RESPONSE)
            }
        }
    }

    suspend fun getRoute(
        serverUrl: String,
        token: String,
        allowLocalHttp: Boolean,
        routeId: String
    ): CyclingClawResult<SimulatedRoute> {
        CyclingClawEndpointPolicy.baseProblem(serverUrl, allowLocalHttp)?.let {
            return CyclingClawResult.Failure(it)
        }
        if (!ROUTE_ID.matches(routeId)) return CyclingClawResult.Failure(CyclingClawError.RESPONSE)
        val encodedId = URLEncoder.encode(routeId, "UTF-8").replace("+", "%20")
        val response = send(
            method = "GET",
            url = CyclingClawEndpointPolicy.apiUrl(serverUrl, "/routes/$encodedId"),
            token = token,
            jsonBody = null,
            allowLocalHttp = allowLocalHttp,
            maxBytes = MAX_ROUTE_JSON_BYTES
        )
        response.failureOrNull()?.let { return it }
        return withContext(Dispatchers.Default) {
            try {
                val json = JSONObject(response.bodyText())
                val summary = parseRouteSummary(json)
                    ?: return@withContext CyclingClawResult.Failure(CyclingClawError.RESPONSE)
                val rawPoints = json.optJSONArray("track_points")
                    ?: return@withContext CyclingClawResult.Failure(CyclingClawError.RESPONSE)
                val points = buildList {
                    for (index in 0 until rawPoints.length()) {
                        val item = rawPoints.optJSONObject(index) ?: continue
                        val lat = item.optDoubleOrNull("lat") ?: continue
                        val lng = item.optDoubleOrNull("lng") ?: continue
                        if (lat !in -90.0..90.0 || lng !in -180.0..180.0) continue
                        add(SimulatedRoutePoint(
                            lat = lat,
                            lng = lng,
                            elevationM = item.optDoubleOrNull("elevation_m"),
                            distanceMeters = (item.optDoubleOrNull("distance_km") ?: 0.0) * 1000.0,
                            gradePct = item.optDoubleOrNull("grade_pct")
                        ))
                    }
                }
                if (points.size < 2) return@withContext CyclingClawResult.Failure(CyclingClawError.RESPONSE)
                val spaced = SimulatedRouteGeometry.cumulative(points)
                val measured = spaced.last().distanceMeters
                val prepared = SimulatedRoute(
                    summary = summary.copy(
                        totalDistanceMeters = measured,
                        totalElevationGainM = summary.totalElevationGainM
                    ),
                    points = spaced,
                    totalElevationLossM = json.optDoubleOrNull("total_elevation_loss_m") ?: 0.0
                )
                CyclingClawResult.Success(prepared)
            } catch (_: Exception) {
                CyclingClawResult.Failure(CyclingClawError.RESPONSE)
            }
        }
    }

    suspend fun downloadMapTile(
        serverUrl: String,
        token: String,
        allowLocalHttp: Boolean,
        z: Int,
        x: Int,
        y: Int
    ): CyclingClawResult<ByteArray> {
        CyclingClawEndpointPolicy.baseProblem(serverUrl, allowLocalHttp)?.let {
            return CyclingClawResult.Failure(it)
        }
        if (z !in 0..MAX_MAP_ZOOM) return CyclingClawResult.Failure(CyclingClawError.URL)
        val extent = 1L shl z
        if (x !in 0 until extent.toInt() || y !in 0 until extent.toInt()) {
            return CyclingClawResult.Failure(CyclingClawError.URL)
        }
        val response = send(
            method = "GET",
            url = CyclingClawEndpointPolicy.apiUrl(serverUrl, "/me/map/tiles/$z/$x/$y.png"),
            token = token,
            jsonBody = null,
            allowLocalHttp = allowLocalHttp,
            maxBytes = MAX_MAP_TILE_BYTES
        )
        response.failureOrNull()?.let { return it }
        if (response.body.size < 8 || !response.body.copyOfRange(0, 8)
                .contentEquals(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))) {
            return CyclingClawResult.Failure(CyclingClawError.RESPONSE)
        }
        return CyclingClawResult.Success(response.body)
    }

    /** Download one Street View JPEG for the current simulated-route position. */
    suspend fun downloadStreetView(
        serverUrl: String,
        token: String,
        allowLocalHttp: Boolean,
        latitude: Double,
        longitude: Double,
        headingDegrees: Double,
        fovDegrees: Double = 80.0,
        panoId: String? = null
    ): CyclingClawStreetViewResult {
        CyclingClawEndpointPolicy.baseProblem(serverUrl, allowLocalHttp)?.let {
            return CyclingClawStreetViewResult.Failure(it)
        }
        if (!latitude.isFinite() || latitude !in -90.0..90.0 ||
            !longitude.isFinite() || longitude !in -180.0..180.0 ||
            !headingDegrees.isFinite() || headingDegrees !in 0.0..360.0 ||
            fovDegrees !in 50.0..100.0) {
            return CyclingClawStreetViewResult.Failure(CyclingClawError.URL)
        }
        val normalizedHeading = ((headingDegrees % 360.0) + 360.0) % 360.0
        val query = buildString {
            append("/me/streetview/image?lat=")
            append(String.format(Locale.ROOT, "%.6f", latitude))
            append("&lng=")
            append(String.format(Locale.ROOT, "%.6f", longitude))
            append("&heading=")
            append(String.format(Locale.ROOT, "%.1f", normalizedHeading))
            append("&fov=")
            append(String.format(Locale.ROOT, "%.0f", fovDegrees))
            panoId?.takeIf { it.isNotBlank() }?.let { pano ->
                append("&pano=")
                append(URLEncoder.encode(pano, "UTF-8").replace("+", "%20"))
            }
        }
        val response = send(
            method = "GET",
            url = CyclingClawEndpointPolicy.apiUrl(serverUrl, query),
            token = token,
            jsonBody = null,
            allowLocalHttp = allowLocalHttp,
            maxBytes = MAX_STREETVIEW_BYTES
        )
        if (response.status == 404 && response.streetViewReason == "no-coverage") {
            return CyclingClawStreetViewResult.NoCoverage
        }
        if (response.status == 404 && response.streetViewReason == "stale-pano") {
            return CyclingClawStreetViewResult.StalePano
        }
        if (response.status == 503 && response.streetViewReason == "not-configured") {
            return CyclingClawStreetViewResult.NotConfigured
        }
        response.failureOrNull()?.let { return CyclingClawStreetViewResult.Failure(it.error, it.detail) }
        val bytes = response.body
        if (bytes.size < 2 || bytes[0] != 0xFF.toByte() || bytes[1] != 0xD8.toByte()) {
            return CyclingClawStreetViewResult.Failure(CyclingClawError.RESPONSE)
        }
        return CyclingClawStreetViewResult.Success(
            image = bytes,
            panoId = response.streetViewPanoId,
            provider = response.streetViewProvider ?: "google",
            attribution = response.streetViewAttribution ?: "Google"
        )
    }

    suspend fun uploadStravaRide(
        serverUrl: String,
        token: String,
        allowLocalHttp: Boolean,
        tcx: ByteArray,
        fileName: String,
        name: String,
        externalId: String,
        virtualRide: Boolean = true,
        description: String = "",
    ): CyclingClawResult<CyclingClawStravaUpload> {
        CyclingClawEndpointPolicy.baseProblem(serverUrl, allowLocalHttp)?.let {
            return CyclingClawResult.Failure(it)
        }
        if (tcx.isEmpty() || tcx.size > MAX_STRAVA_TCX_BYTES) {
            return CyclingClawResult.Failure(CyclingClawError.TOO_LARGE)
        }
        val boundary = "----RideLab${UUID.randomUUID().toString().replace("-", "")}"
        val fields = mutableListOf(
            "name" to name,
            "external_id" to externalId,
            // TCX can only express generic Ride. The user's pre-upload choice
            // selects VirtualRide or lets the server forward a regular Ride.
            "sport_type" to if (virtualRide) "VirtualRide" else "Ride",
        )
        if (description.isNotBlank()) fields += "description" to description
        val body = buildMultipartBody(
            boundary = boundary,
            fields = fields,
            fileName = fileName,
            fileBytes = tcx
        )
        val response = send(
            method = "POST",
            url = CyclingClawEndpointPolicy.apiUrl(serverUrl, "/me/strava/upload"),
            token = token,
            jsonBody = null,
            allowLocalHttp = allowLocalHttp,
            maxBytes = maxJsonBytes,
            rawBody = body,
            contentType = "multipart/form-data; boundary=$boundary"
        )
        response.failureOrNull()?.let { return it }
        return withContext(Dispatchers.Default) {
            try {
                val json = JSONObject(response.bodyText())
                val status = when (json.optString("status")) {
                    "completed" -> CyclingClawStravaUploadStatus.COMPLETED
                    "processing" -> CyclingClawStravaUploadStatus.PROCESSING
                    else -> return@withContext CyclingClawResult.Failure(CyclingClawError.RESPONSE)
                }
                CyclingClawResult.Success(
                    CyclingClawStravaUpload(
                        status = status,
                        uploadId = if (json.isNull("upload_id")) null else json.optLong("upload_id"),
                        activityId = if (json.isNull("activity_id")) null else json.optLong("activity_id")
                    )
                )
            } catch (_: Exception) {
                CyclingClawResult.Failure(CyclingClawError.RESPONSE)
            }
        }
    }

    suspend fun uploadIntervalsRide(
        serverUrl: String,
        token: String,
        allowLocalHttp: Boolean,
        tcx: ByteArray,
        fileName: String,
        name: String,
        externalId: String
    ): CyclingClawResult<CyclingClawIntervalsUpload> {
        CyclingClawEndpointPolicy.baseProblem(serverUrl, allowLocalHttp)?.let {
            return CyclingClawResult.Failure(it)
        }
        if (tcx.isEmpty() || tcx.size > MAX_STRAVA_TCX_BYTES) {
            return CyclingClawResult.Failure(CyclingClawError.TOO_LARGE)
        }
        val boundary = "----RideLab${UUID.randomUUID().toString().replace("-", "")}"
        val body = buildMultipartBody(
            boundary = boundary,
            fields = listOf("name" to name, "external_id" to externalId),
            fileName = fileName,
            fileBytes = tcx
        )
        val response = send(
            method = "POST",
            url = CyclingClawEndpointPolicy.apiUrl(serverUrl, "/me/intervals/upload"),
            token = token,
            jsonBody = null,
            allowLocalHttp = allowLocalHttp,
            maxBytes = maxJsonBytes,
            rawBody = body,
            contentType = "multipart/form-data; boundary=$boundary"
        )
        response.failureOrNull()?.let { return it }
        return withContext(Dispatchers.Default) {
            try {
                val json = JSONObject(response.bodyText())
                val ids = json.optJSONArray("activity_ids")
                val activityIds = buildList {
                    if (ids != null) for (index in 0 until ids.length()) {
                        ids.optString(index).takeIf { it.isNotBlank() }?.let(::add)
                    }
                }
                CyclingClawResult.Success(
                    CyclingClawIntervalsUpload(
                        created = json.optBoolean("created", false),
                        activityIds = activityIds
                    )
                )
            } catch (_: Exception) {
                CyclingClawResult.Failure(CyclingClawError.RESPONSE)
            }
        }
    }

    /** Delete one calendar event after explicit user confirmation. */
    suspend fun deleteTrainingEvent(
        serverUrl: String,
        token: String,
        eventId: String,
        allowLocalHttp: Boolean
    ): CyclingClawResult<Unit> {
        if (!EVENT_ID.matches(eventId)) return CyclingClawResult.Failure(CyclingClawError.RESPONSE)
        val response = send(
            method = "DELETE",
            url = CyclingClawEndpointPolicy.apiUrl(serverUrl, "/me/training-events/$eventId"),
            token = token,
            jsonBody = null,
            allowLocalHttp = allowLocalHttp,
            maxBytes = 64 * 1024
        )
        response.failureOrNull()?.let { return it }
        return CyclingClawResult.Success(Unit)
    }

    /** Mark a scheduled course complete after its linked ride session completed. */
    suspend fun markTrainingEventCompleted(
        serverUrl: String,
        token: String,
        eventId: String,
        allowLocalHttp: Boolean
    ): CyclingClawResult<Unit> {
        if (!EVENT_ID.matches(eventId)) return CyclingClawResult.Failure(CyclingClawError.RESPONSE)
        val response = send(
            method = "PUT",
            url = CyclingClawEndpointPolicy.apiUrl(serverUrl, "/me/training-events/$eventId"),
            token = token,
            jsonBody = JSONObject().put("completed", true).toString(),
            allowLocalHttp = allowLocalHttp,
            maxBytes = 64 * 1024
        )
        response.failureOrNull()?.let { return it }
        return CyclingClawResult.Success(Unit)
    }

    suspend fun downloadWorkout(
        serverUrl: String,
        token: String,
        eventId: String,
        allowLocalHttp: Boolean
    ): CyclingClawResult<ByteArray> {
        CyclingClawEndpointPolicy.baseProblem(serverUrl, allowLocalHttp)?.let {
            return CyclingClawResult.Failure(it)
        }
        if (!EVENT_ID.matches(eventId)) return CyclingClawResult.Failure(CyclingClawError.RESPONSE)
        val encodedId = URLEncoder.encode(eventId, "UTF-8").replace("+", "%20")
        val response = send(
            method = "GET",
            url = CyclingClawEndpointPolicy.apiUrl(
                serverUrl, "/me/training-events/$encodedId/workout.zwo"
            ),
            token = token,
            jsonBody = null,
            allowLocalHttp = allowLocalHttp,
            maxBytes = ZwoParser.MAX_BYTES
        )
        response.failureOrNull()?.let { return it }
        if (response.body.isEmpty()) return CyclingClawResult.Failure(CyclingClawError.RESPONSE)
        return CyclingClawResult.Success(response.body)
    }

    private data class Response(
        val status: Int? = null,
        val body: ByteArray = ByteArray(0),
        val failure: CyclingClawResult.Failure? = null,
        val streetViewPanoId: String? = null,
        val streetViewProvider: String? = null,
        val streetViewAttribution: String? = null,
        val streetViewReason: String? = null
    ) {
        fun bodyText(): String = body.toString(Charsets.UTF_8)
    }

    private fun Response.failureOrNull(): CyclingClawResult.Failure? {
        if (failure != null) return failure
        val code = status ?: return CyclingClawResult.Failure(CyclingClawError.NETWORK)
        if (code in 200..299) return null
        val detail = parseDetail(body)
        return when {
            code == 401 -> CyclingClawResult.Failure(CyclingClawError.UNAUTHORIZED, detail)
            code == 403 -> CyclingClawResult.Failure(CyclingClawError.FORBIDDEN, detail)
            code == 429 -> CyclingClawResult.Failure(CyclingClawError.RATE_LIMITED, detail)
            code in 500..599 -> CyclingClawResult.Failure(CyclingClawError.SERVER, detail)
            else -> CyclingClawResult.Failure(CyclingClawError.REJECTED, detail)
        }
    }

    private fun parseDetail(body: ByteArray): String? = runCatching {
        JSONObject(body.toString(Charsets.UTF_8)).optString("detail").takeIf { it.isNotBlank() }
    }.getOrNull()?.take(500)

    private suspend fun send(
        method: String,
        url: String,
        token: String?,
        jsonBody: String?,
        allowLocalHttp: Boolean,
        maxBytes: Int,
        rawBody: ByteArray? = null,
        contentType: String? = null,
        extraHeaders: Map<String, String> = emptyMap()
    ): Response = withContext(Dispatchers.IO) {
        CyclingClawEndpointPolicy.requestProblem(url, allowLocalHttp)?.let {
            return@withContext Response(failure = CyclingClawResult.Failure(it))
        }
        var connection: HttpURLConnection? = null
        val deadlineNanos = System.nanoTime() + totalTimeoutMs * 1_000_000
        fun remainingMillis(): Long =
            (deadlineNanos - System.nanoTime()) / 1_000_000

        try {
            val uri = URI(url)
            if (uri.scheme == "http") {
                val host = uri.host
                if (host.equals("localhost", ignoreCase = true) ||
                    host.endsWith(".local", ignoreCase = true)) {
                    val addresses = InetAddress.getAllByName(host)
                    if (addresses.isEmpty() || !addresses.all {
                            it.isLoopbackAddress ||
                                CyclingClawEndpointPolicy.privateIpv4(it.hostAddress.orEmpty())
                        }) {
                        return@withContext Response(failure = CyclingClawResult.Failure(CyclingClawError.LOCAL_HTTP))
                    }
                }
            }

            connection = URL(url).openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = false
            connection.requestMethod = method
            connection.connectTimeout = minOf(
                connectTimeoutMs.toLong(), remainingMillis().coerceAtLeast(1)
            ).toInt()
            connection.readTimeout = minOf(
                readTimeoutMs.toLong(), remainingMillis().coerceAtLeast(1)
            ).toInt()
            connection.setRequestProperty("Accept", "application/json, application/xml")
            token?.let { connection.setRequestProperty("Authorization", "Bearer $it") }
            for ((name, value) in extraHeaders) connection.setRequestProperty(name, value)
            val bodyBytes = jsonBody?.toByteArray(Charsets.UTF_8) ?: rawBody
            if (bodyBytes != null) {
                connection.doOutput = true
                connection.setRequestProperty(
                    "Content-Type",
                    contentType ?: "application/json; charset=utf-8"
                )
                connection.setFixedLengthStreamingMode(bodyBytes.size)
                connection.outputStream.use { it.write(bodyBytes) }
            }

            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val output = ByteArrayOutputStream()
            if (stream != null) {
                stream.use { input ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        val remaining = remainingMillis()
                        if (remaining <= 0) {
                            return@withContext Response(
                                status = status,
                                failure = CyclingClawResult.Failure(CyclingClawError.TIMEOUT)
                            )
                        }
                        // The per-read timeout is not enough: a slow server could drip bytes forever.
                        connection.readTimeout = minOf(readTimeoutMs.toLong(), remaining).toInt()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        if (output.size() > maxBytes) {
                            return@withContext Response(
                                status = status,
                                failure = CyclingClawResult.Failure(CyclingClawError.TOO_LARGE)
                            )
                        }
                    }
                }
            }
            Response(
                status = status,
                body = output.toByteArray(),
                streetViewPanoId = connection.getHeaderField("X-StreetView-Pano")?.takeIf { it.isNotBlank() },
                streetViewProvider = connection.getHeaderField("X-StreetView-Provider")?.takeIf { it.isNotBlank() },
                streetViewAttribution = connection.getHeaderField("X-StreetView-Attribution")?.takeIf { it.isNotBlank() },
                streetViewReason = connection.getHeaderField("X-StreetView-Reason")?.takeIf { it.isNotBlank() }
            )
        } catch (error: CancellationException) {
            throw error
        } catch (_: SocketTimeoutException) {
            Response(failure = CyclingClawResult.Failure(CyclingClawError.TIMEOUT))
        } catch (_: IOException) {
            Response(failure = CyclingClawResult.Failure(CyclingClawError.NETWORK))
        } catch (_: IllegalArgumentException) {
            Response(failure = CyclingClawResult.Failure(CyclingClawError.URL))
        } catch (_: SecurityException) {
            Response(failure = CyclingClawResult.Failure(CyclingClawError.NETWORK))
        } finally {
            connection?.disconnect()
        }
    }


private fun JSONObject.optIntOrNull(name: String): Int? {
    if (!has(name) || isNull(name)) return null
    val value = optInt(name, Int.MIN_VALUE)
    return value.takeIf { it != Int.MIN_VALUE }
}

private fun JSONObject.optDoubleOrNull(name: String): Double? {
    if (!has(name) || isNull(name)) return null
    val value = optDouble(name, Double.NaN)
    return value.takeIf { it.isFinite() }
}

private fun parseRouteSummary(json: JSONObject): SimulatedRouteSummary? {
    val id = json.optString("id").takeIf { it.isNotBlank() } ?: return null
    val name = json.optString("name").takeIf { it.isNotBlank() } ?: return null
    return SimulatedRouteSummary(
        id = id,
        name = name,
        totalDistanceMeters = (json.optDoubleOrNull("total_distance_km") ?: 0.0) * 1000.0,
        totalElevationGainM = json.optDoubleOrNull("total_elevation_gain_m") ?: 0.0,
        difficultyLabel = json.optString("difficulty_label"),
        climbsCount = json.optInt("climbs_count", 0).coerceAtLeast(0),
        maxGradePct = json.optDoubleOrNull("max_grade_pct") ?: 0.0,
        createdAt = json.optString("created_at")
    )
}
    private companion object {
        const val MAX_STRAVA_TCX_BYTES = 20 * 1024 * 1024
        const val MAX_ROUTE_JSON_BYTES = 16 * 1024 * 1024
        const val MAX_MAP_TILE_BYTES = 1024 * 1024
        const val MAX_STREETVIEW_BYTES = 1_500_000
        const val MAX_MAP_ZOOM = 19
        val EVENT_ID = Regex("^[A-Za-z0-9_-]{1,128}$")
        val ROUTE_ID = Regex("^[A-Za-z0-9_-]{1,128}$")
        val TOKEN = Regex("^[A-Za-z0-9._~+/=-]{1,4096}$")
    }
}

private fun multipartFieldSafe(value: String): String =
    value.replace("\r", " ").replace("\n", " ").replace("\"", "'")

private fun buildMultipartBody(
    boundary: String,
    fields: List<Pair<String, String>>,
    fileName: String,
    fileBytes: ByteArray
): ByteArray {
    val output = ByteArrayOutputStream()
    fun writeText(text: String) = output.write(text.toByteArray(Charsets.UTF_8))
    for ((name, value) in fields) {
        writeText("--$boundary\r\n")
        writeText("Content-Disposition: form-data; name=\"${multipartFieldSafe(name)}\"\r\n\r\n")
        writeText(value)
        writeText("\r\n")
    }
    writeText("--$boundary\r\n")
    writeText("Content-Disposition: form-data; name=\"file\"; filename=\"${multipartFieldSafe(fileName)}\"\r\n")
    writeText("Content-Type: application/xml\r\n\r\n")
    output.write(fileBytes)
    writeText("\r\n--$boundary--\r\n")
    return output.toByteArray()
}
