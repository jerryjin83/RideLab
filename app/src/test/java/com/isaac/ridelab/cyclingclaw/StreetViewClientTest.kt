package com.isaac.ridelab.cyclingclaw

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.URLDecoder

class StreetViewClientTest {
    private fun server(block: (HttpExchange) -> Unit) =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange -> exchange.use { block(it) } }
            start()
        }

    private fun base(server: HttpServer) = "http://127.0.0.1:${server.address.port}"

    private fun HttpExchange.empty(status: Int, reason: String? = null) {
        reason?.let { responseHeaders.add("X-StreetView-Reason", it) }
        sendResponseHeaders(status, -1)
        responseBody.close()
    }

    @Test fun streetViewUsesAuthenticatedCyclingClawAndReturnsJpegAndPanoId() = runBlocking {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3)
        var path = ""
        var query = ""
        var auth: String? = null
        val peer = server { exchange ->
            path = exchange.requestURI.path
            query = exchange.requestURI.rawQuery
            auth = exchange.requestHeaders.getFirst("Authorization")
            exchange.responseHeaders.add("Content-Type", "image/jpeg")
            exchange.responseHeaders.add("X-StreetView-Pano", "pano_abc")
            exchange.responseHeaders.add("X-StreetView-Provider", "google")
            exchange.responseHeaders.add("X-StreetView-Attribution", "Google")
            exchange.sendResponseHeaders(200, jpeg.size.toLong())
            exchange.responseBody.use { it.write(jpeg) }
        }
        try {
            val result = CyclingClawClient().downloadStreetView(
                base(peer), "token-sv", true, 24.137285, 121.275226, 12.3, 80.0, "cached_pano")
            assertTrue(result is CyclingClawStreetViewResult.Success)
            val success = result as CyclingClawStreetViewResult.Success
            assertArrayEquals(jpeg, success.image)
            assertEquals("pano_abc", success.panoId)
            assertEquals("google", success.provider)
            assertEquals("Google", success.attribution)
            assertEquals("/api/me/streetview/image", path)
            assertEquals("Bearer token-sv", auth)
            val params = query.split("&").associate {
                it.substringBefore("=") to URLDecoder.decode(it.substringAfter("="), "UTF-8")
            }
            assertEquals("24.137285", params["lat"])
            assertEquals("121.275226", params["lng"])
            assertEquals("12.3", params["heading"])
            assertEquals("80", params["fov"])
            assertEquals("cached_pano", params["pano"])
        } finally { peer.stop(0) }
    }

    @Test fun streetViewWithoutPanoOmitsTheParameter() = runBlocking {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1)
        var query = ""
        val peer = server { exchange ->
            query = exchange.requestURI.rawQuery
            exchange.responseHeaders.add("Content-Type", "image/jpeg")
            exchange.sendResponseHeaders(200, jpeg.size.toLong())
            exchange.responseBody.use { it.write(jpeg) }
        }
        try {
            val result = CyclingClawClient().downloadStreetView(
                base(peer), "t", true, 1.0, 2.0, 360.0)
            assertTrue(result is CyclingClawStreetViewResult.Success)
            assertFalse(query.contains("pano="))
            assertTrue(query.contains("heading=0.0"))
        } finally { peer.stop(0) }
    }

    @Test fun streetViewMapsNoCoverageStaleAndNotConfigured() = runBlocking {
        var mode = "none"
        val peer = server { exchange ->
            when (mode) {
                "none" -> exchange.empty(404, "no-coverage")
                "stale" -> exchange.empty(404, "stale-pano")
                else -> exchange.empty(503, "not-configured")
            }
        }
        try {
            val client = CyclingClawClient()
            assertTrue(client.downloadStreetView(base(peer), "t", true, 1.0, 2.0, 0.0) is
                CyclingClawStreetViewResult.NoCoverage)
            mode = "stale"
            assertTrue(client.downloadStreetView(base(peer), "t", true, 1.0, 2.0, 0.0) is
                CyclingClawStreetViewResult.StalePano)
            mode = "not-configured"
            assertTrue(client.downloadStreetView(base(peer), "t", true, 1.0, 2.0, 0.0) is
                CyclingClawStreetViewResult.NotConfigured)
        } finally { peer.stop(0) }
    }

    @Test fun streetViewRejectsInvalidCoordinatesAndNonJpeg() = runBlocking {
        val client = CyclingClawClient()
        assertTrue(client.downloadStreetView("https://cyclingclaw.icu", "t", false,
            91.0, 0.0, 0.0) is CyclingClawStreetViewResult.Failure)
        val peer = server { exchange ->
            exchange.responseHeaders.add("Content-Type", "image/jpeg")
            exchange.sendResponseHeaders(200, 4)
            exchange.responseBody.use { it.write("text".toByteArray()) }
        }
        try {
            val result = client.downloadStreetView(base(peer), "t", true, 1.0, 2.0, 0.0)
            assertTrue(result is CyclingClawStreetViewResult.Failure)
            assertEquals(CyclingClawError.RESPONSE, (result as CyclingClawStreetViewResult.Failure).error)
        } finally { peer.stop(0) }
    }
}
