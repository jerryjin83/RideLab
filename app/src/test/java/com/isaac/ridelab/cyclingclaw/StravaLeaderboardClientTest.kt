package com.isaac.ridelab.cyclingclaw

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress

class StravaLeaderboardClientTest {
    @Test fun postsIdsAndParsesKomLeaderboardData() = runBlocking {
        var path = ""
        var auth: String? = null
        var body: JSONObject? = null
        val peer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                exchange.use {
                    path = it.requestURI.path
                    auth = it.requestHeaders.getFirst("Authorization")
                    body = JSONObject(it.requestBody.readBytes().toString(Charsets.UTF_8))
                    val bytes = """{"leaderboards":[
                        {"segment_id":77,"elapsed_time_s":1234,"average_watts":321.5,"athlete_name":"Fast Rider"},
                        {"segment_id":78,"elapsed_time_s":600,"average_watts":null,"athlete_name":null},
                        {"segment_id":0,"elapsed_time_s":10}
                    ]}""".toByteArray()
                    it.responseHeaders.add("Content-Type", "application/json")
                    it.sendResponseHeaders(200, bytes.size.toLong())
                    it.responseBody.use { out -> out.write(bytes) }
                }
            }
            start()
        }
        try {
            val result = CyclingClawClient().getStravaSegmentLeaderboards(
                "http://127.0.0.1:${peer.address.port}", "token-123", true, listOf(77, 78, 0)
            )
            assertTrue(result is CyclingClawResult.Success)
            val rows = (result as CyclingClawResult.Success).value
            assertEquals(2, rows.size)
            assertEquals(77L, rows[0].segmentId)
            assertEquals(1234, rows[0].elapsedTimeSeconds)
            assertEquals(321.5, rows[0].averageWatts!!, 0.0)
            assertEquals("Fast Rider", rows[0].athleteName)
            assertEquals(null, rows[1].averageWatts)
            assertEquals("/api/me/strava/segments/leaderboards", path)
            assertEquals("Bearer token-123", auth)
            assertEquals(listOf(77L, 78L), (0 until body!!.getJSONArray("segment_ids").length())
                .map { body!!.getJSONArray("segment_ids").getLong(it) })
        } finally {
            peer.stop(0)
        }
    }
}
