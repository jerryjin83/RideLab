package com.isaac.ridelab.cyclingclaw

import java.net.URI
import java.util.Locale

/**
 * The single network destination allowed by RideLab: a user-configured CyclingClaw
 * server. HTTPS is the default; plain HTTP is restricted to loopback/private LAN
 * addresses and only after the user explicitly enables it.
 */
internal object CyclingClawEndpointPolicy {
    const val DEFAULT_SERVER = "https://cyclingclaw.icu"

    fun normalizeBaseUrl(input: String): String = input.trim().trimEnd('/')

    /** Append a CyclingClaw API path, accepting a base URL that already ends with /api. */
    fun apiUrl(serverUrl: String, path: String): String {
        val base = normalizeBaseUrl(serverUrl)
        val apiRoot = if (base.endsWith("/api", ignoreCase = true)) base else "$base/api"
        return apiRoot + path
    }

    fun baseProblem(serverUrl: String, allowLocalHttp: Boolean): CyclingClawError? =
        problem(normalizeBaseUrl(serverUrl), allowLocalHttp, base = true)

    fun requestProblem(url: String, allowLocalHttp: Boolean): CyclingClawError? =
        problem(url, allowLocalHttp, base = false)

    private fun problem(url: String, allowLocalHttp: Boolean, base: Boolean): CyclingClawError? {
        val uri = try { URI(url) } catch (_: Exception) { return CyclingClawError.URL }
        if (uri.scheme !in listOf("http", "https") || uri.host.isNullOrBlank() ||
            uri.rawUserInfo != null || uri.rawFragment != null || uri.port !in -1..65535 || uri.port == 0) {
            return CyclingClawError.URL
        }
        if (base && (uri.rawQuery != null || uri.rawPath.orEmpty().contains('%'))) return CyclingClawError.URL
        if (uri.rawPath.orEmpty().split('/').any { it == "." || it == ".." }) return CyclingClawError.URL
        if (uri.scheme == "http" && (!allowLocalHttp || !isLocalHost(uri.host))) return CyclingClawError.LOCAL_HTTP
        return null
    }

    fun isLocalHost(host: String): Boolean {
        val name = host.lowercase(Locale.ROOT)
        if (name == "localhost" || name == "127.0.0.1" ||
            (name.endsWith(".local") && name.length > 6)) return true
        return privateIpv4(name)
    }

    fun privateIpv4(host: String): Boolean {
        val parts = host.split('.')
        if (parts.size != 4 || parts.any { part ->
                part.isEmpty() || part.length > 3 || part.any { it !in '0'..'9' } ||
                    (part.length > 1 && part[0] == '0') || part.toInt() !in 0..255
            }) return false
        val octets = parts.map(String::toInt)
        return octets[0] == 10 || (octets[0] == 172 && octets[1] in 16..31) ||
            (octets[0] == 192 && octets[1] == 168)
    }
}
