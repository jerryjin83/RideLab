package com.isaac.ridelab.data.repository

import com.isaac.ridelab.data.model.SimulatedRoute
import com.isaac.ridelab.data.model.SimulatedRoutePoint
import com.isaac.ridelab.data.model.SimulatedRouteSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SimulatedRouteCodecTest {
    private val route = SimulatedRoute(
        summary = SimulatedRouteSummary("r1", "Morning", 1500.0, 55.0, "中等", 1, 8.5, "2026-12-25"),
        points = listOf(
            SimulatedRoutePoint(31.2, 121.6, 5.0, 0.0, null),
            SimulatedRoutePoint(31.21, 121.61, 12.0, 1500.0, 3.2)
        ),
        totalElevationLossM = 40.0
    )

    @Test fun roundTripKeepsSummaryAndPoints() {
        assertEquals(route, SimulatedRouteCodec.decode(SimulatedRouteCodec.encode(route)))
    }

    @Test fun builtInRoadbooksAreReadableAndCoverDomesticAndInternationalClimbs() {
        val root = listOf(File("src/main/assets"), File("app/src/main/assets")).first { it.isDirectory }
        val files = File(root, "routes").listFiles { file -> file.name.endsWith(".json") }!!.sortedBy { it.name }
        val decoded = files.mapNotNull { SimulatedRouteCodec.decode(it.readText()) }
        assertEquals(11, decoded.size)
        assertEquals(11, BuiltInSimulatedRoutes.ids.size)
        assertEquals(BuiltInSimulatedRoutes.ids, decoded.map { it.summary.id }.toSet())
        val wuling = decoded.first { it.summary.id == BuiltInSimulatedRoutes.WULING_WEST_ID }
        assertEquals("台湾西进武岭", wuling.summary.name)
        assertEquals(600, wuling.points.size)
        assertEquals(50778.9, wuling.totalDistanceMeters, 0.2)
        assertEquals(2666.1, wuling.summary.totalElevationGainM, 0.2)
        assertEquals(474.2, wuling.points.first().elevationM!!, 0.2)
        assertEquals(3079.9, wuling.points.last().elevationM!!, 0.2)
        assertTrue(wuling.elevationProfile()!!.size > 100)
        assertTrue(BuiltInSimulatedRoutes.isBuiltIn(wuling.summary.id))
        assertTrue(!BuiltInSimulatedRoutes.isBuiltIn("server-route-id"))
        assertTrue(decoded.any { it.summary.name.startsWith("北京妙峰山") })
        assertTrue(decoded.any { it.summary.name.startsWith("阿尔普迪埃") })
        assertTrue(decoded.any { it.summary.name.startsWith("安格利鲁") })
    }

    @Test fun malformedOrIncompletePayloadIsRejected() {
        assertNull(SimulatedRouteCodec.decode("not json"))
        assertNull(SimulatedRouteCodec.decode("""{"version":99}"""))
        assertNull(SimulatedRouteCodec.decode("""{"version":1,"summary":{"id":"r","name":"n"},"points":[]}"""))
    }
}
