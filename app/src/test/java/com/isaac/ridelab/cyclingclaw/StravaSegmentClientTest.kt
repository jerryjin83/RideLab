package com.isaac.ridelab.cyclingclaw

import com.isaac.ridelab.data.model.StravaSegmentQueryBox
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress

class StravaSegmentClientTest {
    private fun server(block: (HttpExchange) -> Unit) =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange -> exchange.use { block(it) } }
            start()
        }

    @Test fun postsRouteBoxesAndParsesStravaSegments() = runBlocking {
        var path = ""
        var auth: String? = null
        var body: JSONObject? = null
        val peer = server { exchange ->
            path = exchange.requestURI.path
            auth = exchange.requestHeaders.getFirst("Authorization")
            body = JSONObject(exchange.requestBody.readBytes().toString(Charsets.UTF_8))
            val bytes = """{"source":"explore","segments":[{
                "id":559,"name":"Old Mountain Road","distance_m":4321.5,
                "average_grade_pct":5.2,"maximum_grade_pct":11.1,"climb_category":1,
                "start_lat":30.1,"start_lng":120.1,"end_lat":30.2,"end_lng":120.2
            },{"id":0,"name":"bad","start_lat":0,"start_lng":0,"end_lat":0,"end_lng":0}]}"""
                .toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        try {
            val base = "http://127.0.0.1:${peer.address.port}"
            val result = CyclingClawClient().exploreStravaSegments(
                base, "token-123", allowLocalHttp = true,
                boxes = listOf(StravaSegmentQueryBox(30.0, 120.0, 30.3, 120.3)),
            )
            assertTrue(result is CyclingClawResult.Success)
            val segments = (result as CyclingClawResult.Success).value
            assertEquals(1, segments.size)
            assertEquals(559L, segments[0].id)
            assertEquals("Old Mountain Road", segments[0].name)
            assertEquals(4321.5, segments[0].distanceMeters, 0.0)
            assertEquals(30.2, segments[0].endLat, 0.0)
            assertEquals("/api/me/strava/segments/explore", path)
            assertEquals("Bearer token-123", auth)
            assertEquals(1, body!!.getJSONArray("boxes").length())
            val box = body!!.getJSONArray("boxes").getJSONArray(0)
            assertEquals(30.0, box.getDouble(0), 0.0)
            assertEquals(120.0, box.getDouble(1), 0.0)
            assertEquals(30.3, box.getDouble(2), 0.0)
            assertEquals(120.3, box.getDouble(3), 0.0)
        } finally {
            peer.stop(0)
        }
    }

    @Test fun emptyBoxesDoNotMakeANetworkRequest() = runBlocking {
        val result = CyclingClawClient().exploreStravaSegments(
            "http://127.0.0.1:9", "token-123", true, emptyList()
        )
        assertEquals(CyclingClawResult.Success(emptyList<Any>()), result)
    }

    @Test fun stravaForbiddenPreservesReadableDetailForReconnectGuidance() = runBlocking {
        val peer = server { exchange ->
            val bytes = """{"detail":"Strava 赛段读取未授权，请重新连接。"}""".toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(403, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        try {
            val result = CyclingClawClient().exploreStravaSegments(
                "http://127.0.0.1:${peer.address.port}", "token-123", true,
                listOf(StravaSegmentQueryBox(0.0, 0.0, 1.0, 1.0)),
            )
            assertTrue(result is CyclingClawResult.Failure)
            assertEquals(CyclingClawError.FORBIDDEN, (result as CyclingClawResult.Failure).error)
            assertEquals("Strava 赛段读取未授权，请重新连接。", result.detail)
        } finally {
            peer.stop(0)
        }
    }
}
