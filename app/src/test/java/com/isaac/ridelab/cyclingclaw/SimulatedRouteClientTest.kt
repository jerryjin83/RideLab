package com.isaac.ridelab.cyclingclaw

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress

class SimulatedRouteClientTest {
    private fun server(block: (HttpExchange) -> Unit) =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange -> exchange.use { block(it) } }
            start()
        }
    private fun base(server: HttpServer) = "http://127.0.0.1:${server.address.port}"
    private fun HttpExchange.reply(status: Int, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        responseHeaders.add("Content-Type", "application/json")
        sendResponseHeaders(status, bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }

    @Test fun listRoutesParsesSummariesAndUsesCyclingClawAuth() = runBlocking {
        var path = ""
        var auth: String? = null
        val peer = server { exchange ->
            path = exchange.requestURI.path
            auth = exchange.requestHeaders.getFirst("Authorization")
            exchange.reply(200, """{"routes":[
                {"id":"r1","name":"Morning","total_distance_km":31.8,"total_elevation_gain_m":172.0,
                 "difficulty_label":"较难","climbs_count":2,"max_grade_pct":23.8,"created_at":"2026-06-17"},
                {"id":"r2","name":"Lunch","total_distance_km":12.5,"total_elevation_gain_m":80.0}
            ]}""")
        }
        try {
            val result = CyclingClawClient().listRoutes(base(peer), "token-1", allowLocalHttp = true)
            assertTrue(result is CyclingClawResult.Success)
            val routes = (result as CyclingClawResult.Success).value
            assertEquals("/api/routes", path)
            assertEquals("Bearer token-1", auth)
            assertEquals(2, routes.size)
            assertEquals("r1", routes[0].id)
            assertEquals(31_800.0, routes[0].totalDistanceMeters, 0.0001)
            assertEquals(172.0, routes[0].totalElevationGainM, 0.0001)
            assertEquals(2, routes[0].climbsCount)
            assertEquals("较难", routes[0].difficultyLabel)
            assertEquals(12_500.0, routes[1].totalDistanceMeters, 0.0001)
        } finally { peer.stop(0) }
    }

    @Test fun getRouteParsesPointsAndBuildsCumulativeGeometry() = runBlocking {
        val points = JSONArray()
            .put(JSONObject().put("lat", 0.0).put("lng", 0.0).put("distance_km", 0.0))
            .put(JSONObject().put("lat", 0.001).put("lng", 0.0).put("elevation_m", 10.0).put("grade_pct", 3.0))
            .put(JSONObject().put("lat", 0.001).put("lng", 0.001).put("elevation_m", 15.0))
        val body = JSONObject().put("id", "r1").put("name", "Test route")
            .put("total_distance_km", 0.2).put("total_elevation_gain_m", 15.0)
            .put("track_points", points).toString()
        val peer = server { it.reply(200, body) }
        try {
            val result = CyclingClawClient().getRoute(base(peer), "t", allowLocalHttp = true, routeId = "r1")
            assertTrue(result is CyclingClawResult.Success)
            val route = (result as CyclingClawResult.Success).value
            assertEquals(3, route.points.size)
            assertTrue(route.points[1].distanceMeters in 110.0..113.0)
            assertTrue(route.points[2].distanceMeters in 220.0..226.0)
            assertEquals(route.points.last().distanceMeters, route.totalDistanceMeters, 0.0001)
            assertNotNull(route.positionAt(route.totalDistanceMeters / 2))
            assertNotNull(route.positionAt(route.points[1].distanceMeters / 2)!!.gradePct)
        } finally { peer.stop(0) }
    }

    @Test fun mapTileDownloadsPngThroughAuthenticatedCyclingClaw() = runBlocking {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3)
        var path = ""
        var auth: String? = null
        val peer = server { exchange ->
            path = exchange.requestURI.path
            auth = exchange.requestHeaders.getFirst("Authorization")
            exchange.responseHeaders.add("Content-Type", "image/png")
            exchange.sendResponseHeaders(200, png.size.toLong())
            exchange.responseBody.use { it.write(png) }
        }
        try {
            val result = CyclingClawClient().downloadMapTile(base(peer), "token-2", true, 10, 512, 512)
            assertTrue(result is CyclingClawResult.Success)
            assertEquals(png.toList(), (result as CyclingClawResult.Success).value.toList())
            assertEquals("/api/me/map/tiles/10/512/512.png", path)
            assertEquals("Bearer token-2", auth)
            assertTrue(CyclingClawClient().downloadMapTile(base(peer), "token-2", true, 20, 0, 0) is CyclingClawResult.Failure)
        } finally { peer.stop(0) }
    }
}
