package com.isaac.ridelab.export

import com.isaac.ridelab.analytics.VirtualDistanceTracker
import com.isaac.ridelab.data.model.RideSample
import com.isaac.ridelab.data.model.RideSession
import com.isaac.ridelab.data.model.SimulatedRoute
import com.isaac.ridelab.data.model.SimulatedRoutePoint
import com.isaac.ridelab.data.model.SimulatedRouteSummary
import com.isaac.ridelab.data.model.StoredRideStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document
import java.io.ByteArrayInputStream
import java.time.Instant
import javax.xml.parsers.DocumentBuilderFactory

class RideTcxExporterTest {
    private companion object { const val ACTIVITY_EXTENSION_NS = "http://www.garmin.com/xmlschemas/ActivityExtension/v2" }
    private val start = 1_700_000_000_000L
    private val session = RideSession(
        id = 7,
        startTimeEpochMillis = start,
        endTimeEpochMillis = start + 3000,
        durationMillis = 3000,
        status = StoredRideStatus.COMPLETED
    )

    private fun sample(elapsed: Long, watts: Int?, hr: Int?, cadence: Double?, speed: Double?) =
        RideSample(
            sessionId = 7,
            timestampEpochMillis = start + elapsed,
            elapsedMillis = elapsed,
            trainerPowerWatts = watts,
            cadenceRpm = cadence,
            heartRateBpm = hr,
            targetPowerWatts = null,
            externalPowerWatts = null,
            speedKph = speed
        )

    private val samples = listOf(
        sample(0, 100, 120, 80.0, 30.0),
        sample(1000, 200, 130, 90.0, 36.0),
        sample(2000, null, null, null, null),
        sample(3000, 150, 140, 100.0, 36.0)
    )

    private fun parsed(): Document = DocumentBuilderFactory.newInstance()
        .apply { isNamespaceAware = true }
        .newDocumentBuilder()
        .parse(ByteArrayInputStream(RideTcxExporter.export(session, samples).toByteArray()))

    @Test
    fun emitsValidTcxWithTimePowerHeartRateCadenceAndSpeed() {
        val doc = parsed()
        assertEquals("TrainingCenterDatabase", doc.documentElement.localName)
        val activity = doc.getElementsByTagName("Activity").item(0) as org.w3c.dom.Element
        assertEquals("Biking", activity.getAttribute("Sport"))
        assertEquals("3.0", doc.getElementsByTagName("TotalTimeSeconds").item(0).textContent)

        assertEquals(4, doc.getElementsByTagName("Trackpoint").length)
        val times = doc.getElementsByTagName("Time")
        assertEquals(4, times.length)
        assertEquals(Instant.ofEpochMilli(start).toString().take(19), times.item(0).textContent.take(19))
        assertEquals(Instant.ofEpochMilli(start + 3000).toString().take(19), times.item(3).textContent.take(19))

        val watts = doc.getElementsByTagNameNS(ACTIVITY_EXTENSION_NS, "Watts")
        assertEquals(3, watts.length)
        assertEquals(listOf("100", "200", "150"), (0 until watts.length).map { watts.item(it).textContent })
        val cadence = doc.getElementsByTagName("Cadence")
        assertEquals(listOf("80", "90", "100"), (0 until cadence.length).map { cadence.item(it).textContent })
        val values = doc.getElementsByTagName("Value")
        assertEquals(listOf("120", "130", "140"), (0 until values.length).map { values.item(it).textContent })
        val speed = doc.getElementsByTagNameNS(ACTIVITY_EXTENSION_NS, "Speed")
        assertEquals(3, speed.length)
        assertEquals("8.33", speed.item(0).textContent)
        assertEquals("10.00", speed.item(1).textContent)

        // Garmin's ActivityExtension TPX schema is ordered Speed, RunCadence, Watts.
        // Strava rejected the Watts extension when Watts came first.
        val tpx = doc.getElementsByTagNameNS(ACTIVITY_EXTENSION_NS, "TPX").item(0) as org.w3c.dom.Element
        val childNames = buildList {
            for (i in 0 until tpx.childNodes.length) {
                val node = tpx.childNodes.item(i)
                if (node.nodeType == org.w3c.dom.Node.ELEMENT_NODE) add(node.localName)
            }
        }
        assertEquals(listOf("Speed", "Watts"), childNames)
    }

    @Test
    fun cumulativeDistanceUsesRecordedSpeedIntervalsOnly() {
        val doc = parsed()
        // 30 km/h for 1 s + 36 km/h for 1 s then a gap without speed data.
        // The first element is the lap total, followed by one value per trackpoint.
        val distances = doc.getElementsByTagName("DistanceMeters")
        assertEquals(5, distances.length)
        assertEquals("18.3", distances.item(0).textContent)
        assertEquals(
            listOf("0.0", "8.3", "18.3", "18.3"),
            (1 until distances.length).map { distances.item(it).textContent }
        )
    }

    @Test
    fun subSecondSamplesRetainUniqueTcxTimestamps() {
        val fourHz = listOf(
            sample(0, 100, 120, 80.0, 30.0),
            sample(250, 110, 121, 81.0, 31.0),
            sample(500, 120, 122, 82.0, 32.0),
            sample(750, 130, 123, 83.0, 33.0)
        )
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(ByteArrayInputStream(RideTcxExporter.export(session.copy(durationMillis = 750), fourHz).toByteArray()))
        val times = (0 until 4).map { doc.getElementsByTagName("Time").item(it).textContent }
        assertEquals(4, times.distinct().size)
        assertTrue(times[1].endsWith(".250Z"))
    }

    @Test
    fun simulatedRouteMergesRecordedMetricsWithRoadbookPositionsAndVirtualDistance() {
        val route = SimulatedRoute(
            summary = SimulatedRouteSummary("r1", "Test roadbook", 500.0, 5.0),
            points = listOf(
                SimulatedRoutePoint(0.0, 0.0, 0.0, 0.0),
                SimulatedRoutePoint(0.001, 0.0, 5.0, 500.0)
            )
        )
        val weighted = session.copy(bodyWeightKg = 70.0)
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(
                ByteArrayInputStream(RideTcxExporter.export(weighted, samples, route).toByteArray())
            )

        assertEquals(4, doc.getElementsByTagName("Trackpoint").length)
        assertEquals(4, doc.getElementsByTagName("Position").length)
        assertEquals(4, doc.getElementsByTagName("LatitudeDegrees").length)
        assertEquals(4, doc.getElementsByTagName("LongitudeDegrees").length)
        assertEquals(4, doc.getElementsByTagName("AltitudeMeters").length)
        assertEquals("0.0000000", doc.getElementsByTagName("LatitudeDegrees").item(0).textContent)
        assertTrue(doc.getElementsByTagName("LatitudeDegrees").item(3).textContent.toDouble() > 0.0)
        assertEquals(3, doc.getElementsByTagNameNS(ACTIVITY_EXTENSION_NS, "Watts").length)
        assertEquals(4, doc.getElementsByTagNameNS(ACTIVITY_EXTENSION_NS, "Speed").length)
        assertEquals("0.00", doc.getElementsByTagNameNS(ACTIVITY_EXTENSION_NS, "Speed").item(0).textContent)

        val tracker = VirtualDistanceTracker(70.0, route::gradePctAt)
        samples.forEach { tracker.addSample(it.elapsedMillis, it.trainerPowerWatts) }
        val distances = doc.getElementsByTagName("DistanceMeters")
        assertEquals(5, distances.length)
        assertEquals(String.format(java.util.Locale.ROOT, "%.1f", tracker.distanceMeters),
            distances.item(0).textContent)
        assertEquals(distances.item(0).textContent, distances.item(4).textContent)
    }

    @Test
    fun simulatedExporterUsesTheRideSpecificBikeWeightAndTirePressure() {
        val route = SimulatedRoute(
            summary = SimulatedRouteSummary("r", "r", 500.0, 5.0),
            points = listOf(SimulatedRoutePoint(0.0, 0.0, 0.0, 0.0),
                SimulatedRoutePoint(0.001, 0.0, 5.0, 500.0))
        )
        val longSamples = (0..120).map { sample(it * 1000L, 200, null, null, null) }
        fun lastDistance(session: RideSession): Double {
            val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
                .newDocumentBuilder().parse(ByteArrayInputStream(
                    RideTcxExporter.export(session, longSamples, route).toByteArray()))
            val distances = doc.getElementsByTagName("DistanceMeters")
            return distances.item(distances.length - 1).textContent.toDouble()
        }
        val base = session.copy(bodyWeightKg = 70.0)
        val light = lastDistance(base)
        val heavy = lastDistance(base.copy(simulationBikeWeightKg = 20.0))
        val highPressure = lastDistance(base.copy(simulationTirePressurePsi = 140.0))
        val lowPressure = lastDistance(base.copy(simulationTirePressurePsi = 40.0))
        assertTrue("heavy=$heavy light=$light", heavy < light)
        assertTrue("high=$highPressure light=$light", highPressure >= light)
        assertTrue("low=$lowPressure light=$light", lowPressure < light)
    }

    @Test
    fun missingSpeedOmitsAllDistanceElements() {
        val noSpeed = samples.map { it.copy(speedKph = null) }
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(ByteArrayInputStream(RideTcxExporter.export(session, noSpeed).toByteArray()))
        assertEquals(0, doc.getElementsByTagName("DistanceMeters").length)
        assertEquals(4, doc.getElementsByTagName("Trackpoint").length)
    }

    @Test
    fun exporterRejectsIncompleteOrEmptyRides() {
        try {
            RideTcxExporter.export(session.copy(status = StoredRideStatus.ACTIVE), samples)
            org.junit.Assert.fail("active rides must not be uploadable")
        } catch (_: IllegalArgumentException) {
        }
        try {
            RideTcxExporter.export(session, emptyList())
            org.junit.Assert.fail("empty rides must not be uploadable")
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test
    fun uploadTitleShowsMatchedSimulatedRouteWithoutChangingDefaultName() {
        val base = RideTcxExporter.rideName(start)
        assertEquals("$base · 武岭", RideTcxExporter.rideName(start, " 武岭 "))
        assertEquals(base, RideTcxExporter.rideName(start, null))
    }

    @Test
    fun filenameAndRideNameUseUtcAndAreStable() {
        val filename = RideTcxExporter.filename(start)
        assertTrue(filename.startsWith("RideLab_"))
        assertTrue(filename.endsWith("Z.tcx"))
        assertTrue(filename.matches(Regex("RideLab_\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2}Z\\.tcx")))
        assertEquals(filename.removeSuffix(".tcx").replace('_', ' '), RideTcxExporter.rideName(start))
    }
    @Test
    fun uploadPrefersExternalPowerAndFallsBackPerSample() {
        val mixed = listOf(
            sample(0, 100, 120, 80.0, 30.0).copy(externalPowerWatts = 120, externalPowerWatts2 = 130),
            sample(1000, 200, 130, 90.0, 36.0).copy(externalPowerWatts = null, externalPowerWatts2 = 220),
            sample(2000, null, null, null, null),
            sample(3000, 150, 140, 100.0, 36.0).copy(externalPowerWatts = 140),
        )
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(ByteArrayInputStream(RideTcxExporter.export(session, mixed).toByteArray()))
        val watts = doc.getElementsByTagNameNS(ACTIVITY_EXTENSION_NS, "Watts")
        assertEquals(listOf("120", "220", "140"), (0 until watts.length).map { watts.item(it).textContent })
    }

}
