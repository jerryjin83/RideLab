package com.isaac.ridelab.cyclingclaw

import com.isaac.ridelab.data.repository.CyclingClawAccountCodec
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger

class CyclingClawClientTest {
    private fun server(block: (HttpExchange) -> Unit) =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                exchange.use {
                    try {
                        block(it)
                    } catch (_: Exception) {
                        // The client may cancel or intentionally stop reading.
                    }
                }
            }
            start()
        }

    private fun HttpExchange.reply(status: Int, body: String, contentType: String = "application/json") {
        val bytes = body.toByteArray()
        responseHeaders.add("Content-Type", contentType)
        sendResponseHeaders(status, bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }

    private fun base(server: HttpServer) = "http://127.0.0.1:${server.address.port}"

    @Test fun loginPostsJsonAndReturnsAccessToken() = runBlocking {
        var path = ""
        var authorization: String? = null
        var payload: JSONObject? = null
        val peer = server { exchange ->
            path = exchange.requestURI.path
            authorization = exchange.requestHeaders.getFirst("Authorization")
            payload = JSONObject(exchange.requestBody.readBytes().toString(Charsets.UTF_8))
            exchange.reply(200, """{"access_token":"token-123","token_type":"bearer"}""")
        }
        try {
            val result = CyclingClawClient().login(
                base(peer), "rider", "secret", allowLocalHttp = true
            )
            assertEquals(CyclingClawResult.Success("token-123"), result)
            assertEquals("/api/auth/native-login", path)
            assertEquals(null, authorization)
            assertEquals("rider", payload!!.getString("username"))
            assertEquals("secret", payload!!.getString("password"))
        } finally {
            peer.stop(0)
        }
    }

    @Test fun failedLoginIsUnauthorized() = runBlocking {
        val peer = server { it.reply(401, """{"detail":"Invalid username or password"}""") }
        try {
            val result = CyclingClawClient().login(base(peer), "rider", "bad", allowLocalHttp = true)
            assertTrue(result is CyclingClawResult.Failure)
            assertEquals(CyclingClawError.UNAUTHORIZED, (result as CyclingClawResult.Failure).error)
        } finally {
            peer.stop(0)
        }
    }

    @Test fun listCoursesKeepsOnlyIndoorTrainerTypes() = runBlocking {
        var path = ""
        var auth: String? = null
        val peer = server { exchange ->
            path = exchange.requestURI.path
            auth = exchange.requestHeaders.getFirst("Authorization")
            exchange.reply(200, """{"events":[
                {"id":"evt-1","date":"2026-12-27","time":"08:00","name":"SST","description":"- 10m 55%","type":"IndoorRide","duration_min":60,"tss":72,"distance_m":null,"completed":true},
                {"id":"evt-2","date":"2026-12-28","time":"","name":"Long Run","description":"","type":"Run","duration_min":40,"tss":null,"distance_m":10000},
                {"id":"evt-road","date":"2026-12-28","time":"","name":"Road","description":"- 2h Z2","type":"Ride","duration_min":120,"tss":90},
                {"id":"evt-strength","date":"2026-12-28","time":"","name":"Gym","description":"squats","type":"Strength","duration_min":45},
                {"id":"evt-stretch","date":"2026-12-28","time":"","name":"Mobility","description":"stretch","type":"Stretch","duration_min":15},
                {"id":"evt-3","date":"2026-12-29","time":"","name":"Recovery","description":"","type":"IndoorRide","duration_min":30,"tss":null,"distance_m":null}
            ]}""")
        }
        try {
            val result = CyclingClawClient().listCourses(base(peer), "token-123", allowLocalHttp = true)
            assertTrue(result is CyclingClawResult.Success)
            val courses = (result as CyclingClawResult.Success).value
            assertEquals(2, courses.size)
            // Newest date first, even though the API lists events ascending.
            assertEquals("evt-3", courses[0].id)
            assertFalse(courses[0].importable)
            assertEquals("evt-1", courses[1].id)
            assertEquals("SST", courses[1].name)
            assertEquals(60, courses[1].durationMinutes)
            assertEquals(72, courses[1].tss)
            assertTrue(courses[1].completed)
            assertFalse(courses[0].completed)
            assertTrue(courses[1].importable)
            assertEquals("/api/me/training-events", path)
            assertEquals("Bearer token-123", auth)
        } finally {
            peer.stop(0)
        }
    }

    @Test fun serverControlledTokenCannotInjectHeaders() = runBlocking {
        val peer = server {
            it.reply(200, """{"access_token":"token\\r\\nX-Evil: 1"}""")
        }
        try {
            val result = CyclingClawClient().login(base(peer), "rider", "pw", allowLocalHttp = true)
            assertEquals(CyclingClawResult.Failure(CyclingClawError.RESPONSE), result)
        } finally {
            peer.stop(0)
        }
    }

    @Test fun accountToStringRedactsTheToken() {
        val account = CyclingClawAccount(
            serverUrl = "https://cyclingclaw.icu", username = "rider", token = "very-secret-token"
        )
        assertFalse(account.toString().contains("very-secret-token"))
    }

    @Test fun duplicateCourseIdsAreRemovedBeforeTheUiSeesThem() = runBlocking {
        val peer = server { exchange ->
            exchange.reply(200, """{"events":[
                {"id":"evt-1","name":"First","description":"- 1m 50%","type":"IndoorRide"},
                {"id":"evt-1","name":"Duplicate","description":"- 2m 60%","type":"IndoorRide"}
            ]}""")
        }
        try {
            val result = CyclingClawClient().listCourses(base(peer), "token", allowLocalHttp = true)
            val courses = (result as CyclingClawResult.Success).value
            assertEquals(1, courses.size)
            assertEquals("First", courses[0].name)
        } finally {
            peer.stop(0)
        }
    }

    @Test fun getProfileReadsFtpAndWeightWithBearerToken() = runBlocking {
        var path = ""
        var auth: String? = null
        val peer = server { exchange ->
            path = exchange.requestURI.path
            auth = exchange.requestHeaders.getFirst("Authorization")
            exchange.reply(200, """{"name":"Rider","ftp":245,"weight_kg":68.4,"max_heart_rate":190}""")
        }
        try {
            val result = CyclingClawClient().getProfile(base(peer), "token-123", allowLocalHttp = true)
            assertEquals(CyclingClawResult.Success(CyclingClawProfile(245, 68.4, 190)), result)
            assertEquals("/api/me/profile", path)
            assertEquals("Bearer token-123", auth)
        } finally {
            peer.stop(0)
        }
    }

    @Test fun getProfileKeepsMissingFieldsNull() = runBlocking {
        val peer = server { it.reply(200, """{"name":"Rider","ftp":null,"weight_kg":null}""") }
        try {
            val result = CyclingClawClient().getProfile(base(peer), "token", allowLocalHttp = true)
            assertEquals(CyclingClawResult.Success(CyclingClawProfile(null, null)), result)
        } finally {
            peer.stop(0)
        }
    }

    @Test fun coursesAreSortedByDateAndThenTimeNewestFirst() = runBlocking {
        val peer = server { exchange ->
            exchange.reply(200, """{"events":[
                {"id":"a","date":"2026-05-01","time":"08:00","name":"A","description":"- 1m 50%","type":"IndoorRide"},
                {"id":"b","date":"2026-06-01","time":"07:00","name":"B","description":"- 1m 50%","type":"IndoorRide"},
                {"id":"c","date":"2026-06-01","time":"18:00","name":"C","description":"- 1m 50%","type":"IndoorRide"},
                {"id":"d","date":"2026-05-01","time":"19:00","name":"D","description":"- 1m 50%","type":"IndoorRide"}
            ]}""")
        }
        try {
            val result = CyclingClawClient().listCourses(base(peer), "token", allowLocalHttp = true)
            val courses = (result as CyclingClawResult.Success).value
            assertEquals(listOf("c", "b", "d", "a"), courses.map { it.id })
        } finally {
            peer.stop(0)
        }
    }

    @Test fun downloadWorkoutReturnsBytesWithBearerToken() = runBlocking {
        var path = ""
        var auth: String? = null
        val zwo = "<workout_file />"
        val peer = server { exchange ->
            path = exchange.requestURI.path
            auth = exchange.requestHeaders.getFirst("Authorization")
            exchange.reply(200, zwo, "application/xml")
        }
        try {
            val result = CyclingClawClient().downloadWorkout(
                base(peer), "token-123", "evt-1", allowLocalHttp = true
            )
            assertTrue(result is CyclingClawResult.Success)
            assertTrue((result as CyclingClawResult.Success).value.contentEquals(zwo.toByteArray()))
            assertEquals("/api/me/training-events/evt-1/workout.zwo", path)
            assertEquals("Bearer token-123", auth)
        } finally {
            peer.stop(0)
        }
    }

    @Test fun uploadStravaRideSendsMultipartAndParsesCompletedUpload() = runBlocking {
        var path = ""
        var auth: String? = null
        var contentType: String? = null
        var body = ""
        val peer = server { exchange ->
            path = exchange.requestURI.path
            auth = exchange.requestHeaders.getFirst("Authorization")
            contentType = exchange.requestHeaders.getFirst("Content-Type")
            body = exchange.requestBody.readBytes().toString(Charsets.UTF_8)
            exchange.reply(200, """{"status":"completed","upload_id":12,"activity_id":34}""")
        }
        try {
            val tcx = "<TrainingCenterDatabase/>".toByteArray()
            val result = CyclingClawClient().uploadStravaRide(
                serverUrl = base(peer), token = "token-123", allowLocalHttp = true,
                tcx = tcx, fileName = "RideLab_2026-12-25_12-00-00Z.tcx",
                name = "RideLab ride", externalId = "ridelab-7-1700000000000",
                description = "课程：甜点区间 3×10\n总时长：55:00",
            )
            assertEquals(
                CyclingClawResult.Success(
                    CyclingClawStravaUpload(CyclingClawStravaUploadStatus.COMPLETED, 12, 34)
                ),
                result
            )
            assertEquals("/api/me/strava/upload", path)
            assertEquals("Bearer token-123", auth)
            assertTrue(contentType!!.startsWith("multipart/form-data; boundary="))
            assertTrue(body.contains("name=\"file\"; filename=\"RideLab_2026-12-25_12-00-00Z.tcx\""))
            assertTrue(body.contains("name=\"name\"\r\n\r\nRideLab ride"))
            assertTrue(body.contains("name=\"external_id\"\r\n\r\nridelab-7-1700000000000"))
            assertTrue(body.contains("name=\"sport_type\"\r\n\r\nVirtualRide"))
            assertTrue(body.contains("name=\"description\"\r\n\r\n课程：甜点区间 3×10\n总时长：55:00"))
            assertTrue(body.contains("<TrainingCenterDatabase/>"))
        } finally {
            peer.stop(0)
        }
    }

    @Test fun uploadStravaRideCanSendARegularRideWhenVirtualSwitchIsOff() = runBlocking {
        var body = ""
        val peer = server { exchange ->
            body = exchange.requestBody.readBytes().toString(Charsets.UTF_8)
            exchange.reply(200, """{"status":"completed","upload_id":13,"activity_id":35}""")
        }
        try {
            val result = CyclingClawClient().uploadStravaRide(
                serverUrl = base(peer), token = "token-123", allowLocalHttp = true,
                tcx = "<TrainingCenterDatabase/>".toByteArray(), fileName = "r.tcx",
                name = "RideLab ride", externalId = "ridelab-8-1", virtualRide = false,
            )
            assertTrue(result is CyclingClawResult.Success)
            assertTrue(body.contains("name=\"sport_type\"\r\n\r\nRide"))
            assertFalse(body.contains("name=\"sport_type\"\r\n\r\nVirtualRide"))
        } finally {
            peer.stop(0)
        }
    }

    @Test fun uploadStravaRideReadsProcessingStatusAndServerErrors() = runBlocking {
        val processing = server { it.reply(200, """{"status":"processing","upload_id":56}""") }
        try {
            val result = CyclingClawClient().uploadStravaRide(
                base(processing), "token", true, "<tcx/>".toByteArray(), "r.tcx", "r", "e"
            )
            assertEquals(
                CyclingClawResult.Success(
                    CyclingClawStravaUpload(CyclingClawStravaUploadStatus.PROCESSING, 56, null)
                ),
                result
            )
        } finally {
            processing.stop(0)
        }

        val notConnected = server { it.reply(409, """{"detail":"尚未连接 Strava"}""") }
        try {
            val result = CyclingClawClient().uploadStravaRide(
                base(notConnected), "token", true, "<tcx/>".toByteArray(), "r.tcx", "r", "e"
            )
            assertEquals(
                CyclingClawResult.Failure(CyclingClawError.REJECTED, "尚未连接 Strava"),
                result
            )
        } finally {
            notConnected.stop(0)
        }
    }

    @Test fun uploadIntervalsRideSendsMultipartAndParsesCreated() = runBlocking {
        var path = ""
        var body = ""
        val peer = server { exchange ->
            path = exchange.requestURI.path
            body = exchange.requestBody.readBytes().toString(Charsets.UTF_8)
            exchange.reply(200, """{"status":"completed","created":true,"activity_ids":["i123","i456"]}""")
        }
        try {
            val result = CyclingClawClient().uploadIntervalsRide(
                serverUrl = base(peer), token = "token-123", allowLocalHttp = true,
                tcx = "<TrainingCenterDatabase/>".toByteArray(),
                fileName = "RideLab_2026-12-25_12-00-00Z.tcx",
                name = "RideLab ride", externalId = "ridelab-7-1700000000000"
            )
            assertEquals(
                CyclingClawResult.Success(
                    CyclingClawIntervalsUpload(true, listOf("i123", "i456"))
                ),
                result
            )
            assertEquals("/api/me/intervals/upload", path)
            assertTrue(body.contains("name=\"file\"; filename=\"RideLab_2026-12-25_12-00-00Z.tcx\""))
            assertTrue(body.contains("name=\"external_id\"\r\n\r\nridelab-7-1700000000000"))
        } finally {
            peer.stop(0)
        }
    }

    @Test fun uploadIntervalsRideReportsDuplicatesAndServerDetail() = runBlocking {
        val duplicate = server { it.reply(200, """{"status":"completed","created":false,"activity_ids":["i123"]}""") }
        try {
            val result = CyclingClawClient().uploadIntervalsRide(
                base(duplicate), "token", true, "<tcx/>".toByteArray(), "r.tcx", "r", "e"
            )
            assertEquals(
                CyclingClawResult.Success(CyclingClawIntervalsUpload(false, listOf("i123"))),
                result
            )
        } finally {
            duplicate.stop(0)
        }
        val unbound = server { it.reply(409, """{"detail":"尚未绑定 intervals.icu 账号"}""") }
        try {
            val result = CyclingClawClient().uploadIntervalsRide(
                base(unbound), "token", true, "<tcx/>".toByteArray(), "r.tcx", "r", "e"
            )
            assertEquals(
                CyclingClawResult.Failure(CyclingClawError.REJECTED, "尚未绑定 intervals.icu 账号"),
                result
            )
        } finally {
            unbound.stop(0)
        }
    }

    @Test fun rejectedWorkoutKeepsServerMessage() = runBlocking {
        val peer = server {
            it.reply(422, """{"detail":"未找到可导出的结构化训练步骤。"}""")
        }
        try {
            val result = CyclingClawClient().downloadWorkout(
                base(peer), "token-123", "evt-1", allowLocalHttp = true
            )
            assertEquals(
                CyclingClawResult.Failure(CyclingClawError.REJECTED, "未找到可导出的结构化训练步骤。"),
                result
            )
        } finally {
            peer.stop(0)
        }
    }

    @Test fun redirectsAreNeverFollowed() = runBlocking {
        val hits = AtomicInteger(0)
        val peer = server { exchange ->
            if (exchange.requestURI.path == "/api/me/training-events") {
                exchange.responseHeaders.add("Location", "/elsewhere")
                exchange.sendResponseHeaders(302, -1)
                exchange.close()
            } else {
                hits.incrementAndGet()
                exchange.reply(200, """{"events":[]}""")
            }
        }
        try {
            val result = CyclingClawClient().listCourses(base(peer), "token", allowLocalHttp = true)
            assertTrue(result is CyclingClawResult.Failure)
            assertEquals(0, hits.get())
        } finally {
            peer.stop(0)
        }
    }

    @Test fun slowServerCannotExtendTheTotalDeadline() = runBlocking {
        val peer = server { exchange ->
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, 1000)
            repeat(100) {
                exchange.responseBody.write(' '.code)
                exchange.responseBody.flush()
                Thread.sleep(30)
            }
        }
        try {
            val started = System.nanoTime()
            val result = CyclingClawClient(readTimeoutMs = 5_000, totalTimeoutMs = 300)
                .listCourses(base(peer), "token", allowLocalHttp = true)
            val elapsedMs = (System.nanoTime() - started) / 1_000_000
            assertTrue(result is CyclingClawResult.Failure)
            assertEquals(CyclingClawError.TIMEOUT, (result as CyclingClawResult.Failure).error)
            assertTrue("elapsed=$elapsedMs", elapsedMs < 3_000)
        } finally {
            peer.stop(0)
        }
    }

    @Test fun plainHttpNeedsExplicitConsentBeforeConnecting() = runBlocking {
        var calls = 0
        val peer = server { calls++; it.reply(200, "{}") }
        try {
            val result = CyclingClawClient().listCourses(base(peer), "token", allowLocalHttp = false)
            assertEquals(CyclingClawResult.Failure(CyclingClawError.LOCAL_HTTP), result)
            assertEquals(0, calls)
        } finally {
            peer.stop(0)
        }
    }

    @Test fun deleteTrainingEventSendsDeleteWithBearer() = runBlocking {
        var method = ""
        var path = ""
        var auth: String? = null
        val peer = server { exchange ->
            method = exchange.requestMethod; path = exchange.requestURI.path
            auth = exchange.requestHeaders.getFirst("Authorization")
            exchange.reply(200, """{"message":"Event deleted","event_id":"evt-1"}""")
        }
        try {
            val result = CyclingClawClient().deleteTrainingEvent(base(peer), "token-123", "evt-1", true)
            assertEquals(CyclingClawResult.Success(Unit), result)
            assertEquals("DELETE", method)
            assertEquals("/api/me/training-events/evt-1", path)
            assertEquals("Bearer token-123", auth)
        } finally { peer.stop(0) }
    }

    @Test fun markTrainingEventCompletedSendsCompletedTrue() = runBlocking {
        var method = ""
        var path = ""
        var body: JSONObject? = null
        val peer = server { exchange ->
            method = exchange.requestMethod; path = exchange.requestURI.path
            body = JSONObject(exchange.requestBody.readBytes().toString(Charsets.UTF_8))
            exchange.reply(200, """{"id":"evt-1","completed":true}""")
        }
        try {
            val result = CyclingClawClient().markTrainingEventCompleted(base(peer), "token-123", "evt-1", true)
            assertEquals(CyclingClawResult.Success(Unit), result)
            assertEquals("PUT", method)
            assertEquals("/api/me/training-events/evt-1", path)
            assertTrue(body!!.getBoolean("completed"))
        } finally { peer.stop(0) }
    }

    @Test fun accountCodecRoundTripsWithoutLosingFields() {
        val account = CyclingClawAccount(
            serverUrl = "https://cyclingclaw.icu", username = "rider", token = "jwt",
            allowLocalHttp = true
        )
        val restored = CyclingClawAccountCodec.decode(CyclingClawAccountCodec.encode(account))
        assertEquals(account, restored)
        assertEquals(
            CyclingClawEndpointPolicy.DEFAULT_SERVER,
            CyclingClawAccountCodec.decode("""{"version":1}""").serverUrl
        )
    }
}
