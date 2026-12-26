package com.isaac.ridelab.ui.route

import com.isaac.ridelab.data.model.SimulatedRoutePoint
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutePolylineJsonTest {
    @Test fun polylinePayloadIsBoundedAndKeepsEndpoints() {
        val points = (0..5000).map { SimulatedRoutePoint(it.toDouble() / 1000, it.toDouble(), distanceMeters = it.toDouble()) }
        val json = JSONArray(routePolylineJson(points, maxPoints = 2000))
        assertTrue(json.length() in 1000..2000)
        assertEquals(points.first().lat, json.getJSONArray(0).getDouble(0), 0.0)
        assertEquals(points.last().lng, json.getJSONArray(json.length() - 1).getDouble(1), 0.0)
    }
}
