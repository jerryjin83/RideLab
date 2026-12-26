package com.isaac.ridelab.ui.screen

import com.isaac.ridelab.data.model.RideSession
import com.isaac.ridelab.data.model.SimulatedRoute
import com.isaac.ridelab.data.model.SimulatedRouteSummary
import com.isaac.ridelab.data.model.StoredRideStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HistoryRouteLabelTest {
    private fun session(routeId: String? = null, routeName: String? = null) = RideSession(
        startTimeEpochMillis = 1000,
        status = StoredRideStatus.COMPLETED,
        activeSlot = null,
        simulatedRouteId = routeId,
        simulatedRouteName = routeName,
    )

    @Test fun snapshotWinsEvenAfterRouteDeletion() {
        assertEquals("武岭", simulatedRouteLabel(session("r1", "武岭"), emptyMap()))
    }

    @Test fun legacyRideFallsBackToResolvedRouteName() {
        assertEquals("妙峰山", simulatedRouteLabel(session("r1"), mapOf("r1" to "妙峰山")))
    }

    @Test fun ordinaryRideHasNoMatchedRoute() {
        assertNull(simulatedRouteLabel(session(), mapOf("r1" to "妙峰山")))
    }

    @Test fun missingLegacyRouteIsNotShownAsABlankLabel() {
        assertNull(simulatedRouteLabel(session("missing"), mapOf("r1" to "妙峰山")))
    }
}

class UploadRouteNameTest {
    private fun route(name: String) = SimulatedRoute(
        SimulatedRouteSummary("r1", name, 1000.0, 10.0),
        emptyList(),
    )

    @Test fun uploadUsesSnapshotWhenPresent() {
        val session = RideSession(startTimeEpochMillis = 1, simulatedRouteId = "r1",
            simulatedRouteName = "当时的名字")
        assertEquals("当时的名字", simulatedRouteNameForUpload(session, route("新名字")))
    }

    @Test fun legacyUploadUsesLoadedRoadbookName() {
        val session = RideSession(startTimeEpochMillis = 1, simulatedRouteId = "r1")
        assertEquals("妙峰山", simulatedRouteNameForUpload(session, route("妙峰山")))
    }

    @Test fun ordinaryRideHasNoUploadRouteName() {
        assertNull(simulatedRouteNameForUpload(RideSession(startTimeEpochMillis = 1), route("妙峰山")))
    }
}
