package com.isaac.ridelab.ui.route

import android.util.Log
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Bounded last-resort OSM tile fetch when the user's CyclingClaw server has not been
 * updated with the map proxy yet. This is the same OpenStreetMap tile server that
 * CyclingClaw's Leaflet map uses; the primary path stays the authenticated proxy.
 */
internal object OpenStreetMapTileFetcher {
    private const val TAG = "RideLabRoute"
    private const val HOST = "tile.openstreetmap.org"
    private const val MAX_TILE_BYTES = 1024 * 1024
    private const val CONNECT_TIMEOUT_MS = 5_000
    private const val READ_TIMEOUT_MS = 12_000

    fun fetch(z: Int, x: Int, y: Int): ByteArray? {
        if (z !in 0..19) return null
        val extent = 1 shl z
        if (x !in 0 until extent || y !in 0 until extent) return null
        var connection: HttpURLConnection? = null
        try {
            connection = (URL("https://$HOST/$z/$x/$y.png").openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("User-Agent", "RideLab/1.0 (Android; OpenStreetMap tile fallback; https://cyclingclaw.icu)")
                setRequestProperty("Accept", "image/png,image/*")
                setRequestProperty("Accept-Encoding", "identity")
            }
            val status = connection.responseCode
            if (status != 200) {
                Log.w(TAG, "OSM fallback tile returned HTTP $status z=$z x=$x y=$y")
                return null
            }
            val out = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                    if (out.size() > MAX_TILE_BYTES) return null
                }
            }
            val bytes = out.toByteArray()
            return bytes.takeIf { it.size >= 8 && it[0] == 0x89.toByte() && it[1] == 0x50.toByte() &&
                it[2] == 0x4E.toByte() && it[3] == 0x47.toByte() }
        } catch (error: Exception) {
            Log.w(TAG, "OSM fallback tile failed z=$z x=$x y=$y", error)
            return null
        } finally {
            connection?.disconnect()
        }
    }
}
