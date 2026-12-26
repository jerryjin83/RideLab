package com.isaac.ridelab.data.repository

import android.content.Context
import android.util.AtomicFile
import com.isaac.ridelab.data.model.SimulatedRoute
import com.isaac.ridelab.data.model.SimulatedRoutePoint
import com.isaac.ridelab.data.model.SimulatedRouteSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** JSON codec for an imported CyclingClaw roadbook (versioned, no UI text). */
internal object SimulatedRouteCodec {
    const val VERSION = 1
    const val MAX_POINTS = 100_000

    fun encode(route: SimulatedRoute): String {
        require(route.points.size <= MAX_POINTS)
        val summary = JSONObject()
            .put("id", route.summary.id)
            .put("name", route.summary.name)
            .put("totalDistanceMeters", route.summary.totalDistanceMeters)
            .put("totalElevationGainM", route.summary.totalElevationGainM)
            .put("difficultyLabel", route.summary.difficultyLabel)
            .put("climbsCount", route.summary.climbsCount)
            .put("maxGradePct", route.summary.maxGradePct)
            .put("createdAt", route.summary.createdAt)
        val points = JSONArray()
        for (point in route.points) {
            val row = JSONArray()
            row.put(point.lat).put(point.lng)
            row.put(point.elevationM ?: JSONObject.NULL)
            row.put(point.distanceMeters)
            row.put(point.gradePct ?: JSONObject.NULL)
            points.put(row)
        }
        return JSONObject()
            .put("version", VERSION)
            .put("summary", summary)
            .put("totalElevationLossM", route.totalElevationLossM)
            .put("points", points)
            .toString()
    }

    fun decode(text: String): SimulatedRoute? = runCatching {
        val json = JSONObject(text)
        if (json.optInt("version") != VERSION) return null
        val summaryJson = json.optJSONObject("summary") ?: return null
        val id = summaryJson.optString("id").takeIf { it.isNotBlank() } ?: return null
        val name = summaryJson.optString("name").takeIf { it.isNotBlank() } ?: return null
        val rows = json.optJSONArray("points") ?: return null
        if (rows.length() !in 2..MAX_POINTS) return null
        val points = ArrayList<SimulatedRoutePoint>(rows.length())
        for (index in 0 until rows.length()) {
            val row = rows.optJSONArray(index) ?: continue
            val lat = row.optDouble(0, Double.NaN)
            val lng = row.optDouble(1, Double.NaN)
            val distance = row.optDouble(3, Double.NaN)
            if (!lat.isFinite() || !lng.isFinite() || !distance.isFinite()) continue
            if (lat !in -90.0..90.0 || lng !in -180.0..180.0) continue
            points.add(SimulatedRoutePoint(
                lat = lat,
                lng = lng,
                elevationM = if (row.isNull(2)) null else row.optDouble(2).takeIf { it.isFinite() },
                distanceMeters = distance.coerceAtLeast(0.0),
                gradePct = if (row.isNull(4)) null else row.optDouble(4).takeIf { it.isFinite() }
            ))
        }
        if (points.size < 2) return null
        SimulatedRoute(
            summary = SimulatedRouteSummary(
                id = id,
                name = name,
                totalDistanceMeters = summaryJson.optDouble("totalDistanceMeters", points.last().distanceMeters),
                totalElevationGainM = summaryJson.optDouble("totalElevationGainM", 0.0),
                difficultyLabel = summaryJson.optString("difficultyLabel"),
                climbsCount = summaryJson.optInt("climbsCount", 0),
                maxGradePct = summaryJson.optDouble("maxGradePct", 0.0),
                createdAt = summaryJson.optString("createdAt")
            ),
            points = points,
            totalElevationLossM = json.optDouble("totalElevationLossM", 0.0)
        )
    }.getOrNull()
}

/** Local imported roadbooks in app-private files (no DB migration). */
class SimulatedRouteStore(context: Context) {
    private val directory = File(context.applicationContext.filesDir, "simulated_routes")

    suspend fun save(route: SimulatedRoute) = withContext(Dispatchers.IO) {
        check(directory.exists() || directory.mkdirs())
        val file = File(directory, fileName(route.summary.id))
        val atomic = AtomicFile(file)
        val out = atomic.startWrite()
        try {
            out.write(SimulatedRouteCodec.encode(route).toByteArray(Charsets.UTF_8))
            atomic.finishWrite(out)
        } catch (error: Exception) {
            atomic.failWrite(out)
            throw error
        }
    }

    suspend fun list(): List<SimulatedRouteSummary> = withContext(Dispatchers.IO) {
        directory.listFiles { file -> file.isFile && file.name.endsWith(".json") }
            .orEmpty().mapNotNull { file ->
                if (file.length() > MAX_ROUTE_FILE_BYTES) null
                else runCatching { SimulatedRouteCodec.decode(file.readText())?.summary }.getOrNull()
            }
    }

    suspend fun load(id: String): SimulatedRoute? = withContext(Dispatchers.IO) {
        val file = File(directory, fileName(id))
        if (!file.isFile || file.length() > MAX_ROUTE_FILE_BYTES) null
        else runCatching { SimulatedRouteCodec.decode(file.readText()) }.getOrNull()
    }

    /** Delete one imported roadbook. Built-in roadbooks do not live here. */
    suspend fun delete(id: String): Boolean = withContext(Dispatchers.IO) {
        val file = File(directory, fileName(id))
        if (!file.isFile) false else file.delete()
    }

    private fun fileName(id: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(id.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) } + ".json"
    }

    private companion object { const val MAX_ROUTE_FILE_BYTES = 16L * 1024 * 1024 }
}
