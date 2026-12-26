package com.isaac.ridelab.data.repository

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

data class StreetViewPanoEntry(
    val panoId: String?,
    val hasCoverage: Boolean,
    val savedAtEpochMillis: Long
)

/**
 * Small metadata-only cache for Street View. Google's policy allows retaining
 * panorama IDs (and lets us remember whether there was no coverage), but does
 * not allow persisting the images themselves. No image bytes go through here.
 */
class StreetViewCacheStore(context: Context) {
    private val directory = File(context.applicationContext.filesDir, "streetview_metadata")
    private val memory = HashMap<String, HashMap<Int, StreetViewPanoEntry>>()
    private val lock = Any()

    fun get(routeId: String, bucket: Int): StreetViewPanoEntry? = synchronized(lock) {
        val entries = entriesLocked(routeId)
        val entry = entries[bucket] ?: return null
        if (System.currentTimeMillis() - entry.savedAtEpochMillis > MAX_AGE_MS) {
            entries.remove(bucket)
            null
        } else entry
    }

    fun putPano(routeId: String, bucket: Int, panoId: String) = synchronized(lock) {
        val entries = entriesLocked(routeId)
        entries[bucket] = StreetViewPanoEntry(panoId, true, System.currentTimeMillis())
        writeLocked(routeId, entries)
    }

    fun putNoCoverage(routeId: String, bucket: Int) = synchronized(lock) {
        val entries = entriesLocked(routeId)
        entries[bucket] = StreetViewPanoEntry(null, false, System.currentTimeMillis())
        writeLocked(routeId, entries)
    }

    fun remove(routeId: String, bucket: Int) = synchronized(lock) {
        val entries = entriesLocked(routeId)
        if (entries.remove(bucket) != null) writeLocked(routeId, entries)
    }

    private fun entriesLocked(routeId: String): HashMap<Int, StreetViewPanoEntry> =
        memory[routeId] ?: readLocked(routeId).also { memory[routeId] = it }

    private fun readLocked(routeId: String): HashMap<Int, StreetViewPanoEntry> {
        val out = HashMap<Int, StreetViewPanoEntry>()
        val file = fileFor(routeId)
        if (!file.isFile) return out
        try {
            val json = JSONObject(file.readText())
            if (json.optInt("version") != 1) return out
            val rows = json.optJSONArray("entries") ?: return out
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                val bucket = row.optInt("bucket", -1)
                if (bucket < 0 || row.isNull("hasCoverage")) continue
                val pano = row.optString("panoId").takeIf { it.isNotBlank() && !row.isNull("panoId") }
                val savedAt = row.optLong("savedAtEpochMillis", 0L)
                if (savedAt <= 0L) continue
                out[bucket] = StreetViewPanoEntry(
                    panoId = pano,
                    hasCoverage = row.optBoolean("hasCoverage"),
                    savedAtEpochMillis = savedAt
                )
            }
        } catch (error: Exception) {
            Log.w(TAG, "Street View metadata cache unreadable; ignoring it", error)
        }
        return out
    }

    private fun writeLocked(routeId: String, entries: Map<Int, StreetViewPanoEntry>) {
        try {
            if (!directory.exists() && !directory.mkdirs()) return
            val rows = JSONArray()
            for ((bucket, entry) in entries) {
                rows.put(JSONObject()
                    .put("bucket", bucket)
                    .put("panoId", entry.panoId ?: JSONObject.NULL)
                    .put("hasCoverage", entry.hasCoverage)
                    .put("savedAtEpochMillis", entry.savedAtEpochMillis))
            }
            val json = JSONObject().put("version", 1).put("entries", rows).toString()
            val file = AtomicFile(fileFor(routeId))
            val out = file.startWrite()
            try {
                out.write(json.toByteArray(Charsets.UTF_8))
                file.finishWrite(out)
            } catch (error: Exception) {
                file.failWrite(out)
                Log.w(TAG, "Could not write Street View metadata cache", error)
            }
        } catch (error: Exception) {
            Log.w(TAG, "Could not encode Street View metadata cache", error)
        }
    }

    private fun fileFor(routeId: String): File {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(routeId.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) } + ".json"
        return File(directory, digest)
    }

    private companion object {
        const val TAG = "RideLabStreetView"
        const val MAX_AGE_MS = 30L * 24 * 60 * 60 * 1000
    }
}
