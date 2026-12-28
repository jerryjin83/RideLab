package com.isaac.ridelab.cyclingclaw

import com.isaac.ridelab.data.model.SmartErgAction
import com.isaac.ridelab.data.model.SmartErgIntent
import com.isaac.ridelab.data.model.SmartErgIntentState
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress

class SmartErgClientTest {
    private fun server(block: (HttpExchange) -> Unit) =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                exchange.use {
                    try { block(it) } catch (_: Exception) { }
                }
            }
            start()
        }

    private fun base(server: HttpServer) = "http://127.0.0.1:${server.address.port}"

    private fun request() = CyclingClawSmartErgRequest(
        rideId = 42,
        windowIndex = 2,
        windowStartElapsedSeconds = 60,
        intent = SmartErgIntent.ENDURANCE,
        ftpWatts = 245,
        maxHeartRateBpm = 190,
        currentTargetWatts = 160,
        minTargetWatts = 140,
        maxTargetWatts = 185,
        maxStepWatts = 12,
        trainerAvgWatts = 158.0,
        trainerStdWatts = 6.2,
        external1AvgWatts = null,
        external2AvgWatts = null,
        cadenceAvgRpm = 86.0,
        cadenceMinRpm = 78.0,
        cadenceZeroSeconds = 0.0,
        heartRateAvgBpm = 138.0,
        heartRateMaxBpm = 146.0,
        heartRateStartBpm = 132.0,
        heartRateEndBpm = 143.0,
        buckets = (0 until 12).map {
            CyclingClawSmartErgBucket(it * 5, 150.0 + it, 85.0, 132.0 + it)
        },
        previous = emptyList(),
    )

    @Test fun sendsCompactPayloadWithAuthAndLocale() = runBlocking {
        var path = ""
        var auth: String? = null
        var locale: String? = null
        var body: JSONObject? = null
        val peer = server { exchange ->
            path = exchange.requestURI.path
            auth = exchange.requestHeaders.getFirst("Authorization")
            locale = exchange.requestHeaders.getFirst("X-Locale")
            body = JSONObject(exchange.requestBody.readBytes().toString(Charsets.UTF_8))
            val reply = """{"decision_id":"d1","window_index":2,"action":"raise","target_w":172,
                "intent_state":"under_target","confidence":0.71,"reason":"稳定"}""".toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, reply.size.toLong())
            exchange.responseBody.use { it.write(reply) }
        }
        try {
            val result = CyclingClawClient().suggestSmartErgAdjustment(
                base(peer), "token", true, request(), "zh-CN"
            )
            assertTrue(result is CyclingClawResult.Success)
            val value = (result as CyclingClawResult.Success).value
            assertEquals(SmartErgAction.RAISE, value.action)
            assertEquals(SmartErgIntentState.UNDER_TARGET, value.intentState)
            assertEquals(172, value.targetWatts)
            assertEquals("/api/me/smart-erg/adjust", path)
            assertEquals("Bearer token", auth)
            assertEquals("zh-CN", locale)
            assertEquals(12, body!!.getJSONArray("buckets").length())
            assertEquals(1, body!!.getInt("version"))
            assertEquals("endurance", body!!.getString("intent"))
            assertEquals(140, body!!.getJSONObject("limits").getInt("min_w"))
            assertEquals(12, body!!.getJSONObject("limits").getInt("max_step_w"))
            assertEquals(190, body!!.getInt("max_hr_bpm"))
            assertEquals("150.0", body!!.getJSONArray("buckets").getJSONObject(0).getDouble("power_w").toString())
        } finally { peer.stop(0) }
    }

    @Test fun rejectsMalformedAdviceWithoutThrowing() = runBlocking {
        val peer = server { exchange ->
            val reply = """{"decision_id":"d1","window_index":2,"action":"raise","target_w":"bad"}""".toByteArray()
            exchange.sendResponseHeaders(200, reply.size.toLong())
            exchange.responseBody.use { it.write(reply) }
        }
        try {
            val result = CyclingClawClient().suggestSmartErgAdjustment(
                base(peer), "token", true, request(), "en"
            )
            assertTrue(result is CyclingClawResult.Failure)
            assertEquals(CyclingClawError.RESPONSE, (result as CyclingClawResult.Failure).error)
        } finally { peer.stop(0) }
    }
}
