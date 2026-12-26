package com.isaac.ridelab.export

import com.isaac.ridelab.analytics.VirtualDistanceTracker
import com.isaac.ridelab.analytics.simulationSettingsFor
import com.isaac.ridelab.data.model.RideSample
import com.isaac.ridelab.data.model.RideSession
import com.isaac.ridelab.data.model.SimulatedRoute
import com.isaac.ridelab.data.model.SimulatedRoutePosition
import com.isaac.ridelab.data.model.StoredRideStatus
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Pure TCX 2.0 writer used for the explicit Strava/intervals.icu upload action.
 * Uses trainer power (the same canonical power as RideLab analytics) and never
 * bridges missing sensor readings. For simulated-route rides the optional roadbook
 * adds interpolated GPS + altitude and replaces speed/distance with the grade-aware
 * virtual tracker values, keeping the recorded power/HR/cadence.
 */
object RideTcxExporter {
    const val MAX_BYTES = 20 * 1024 * 1024

    private val fileNameTime = DateTimeFormatter.ofPattern("uuuu-MM-dd_HH-mm-ss", Locale.ROOT)
        .withZone(ZoneOffset.UTC)
    // Sub-second precision is required for the 2–4 Hz recording rates; without it
    // several trackpoints would share one second and upload consumers could drop them.
    private val tcxTime = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.ROOT)
        .withZone(ZoneOffset.UTC)

    fun filename(startEpochMillis: Long): String =
        "RideLab_${fileNameTime.format(Instant.ofEpochMilli(startEpochMillis))}Z.tcx"

    fun rideName(startEpochMillis: Long, matchedRouteName: String? = null): String {
        val base = "RideLab ${fileNameTime.format(Instant.ofEpochMilli(startEpochMillis)).replace('_', ' ')}Z"
        val route = matchedRouteName?.trim()?.takeIf { it.isNotEmpty() } ?: return base
        return "$base · ${route.take(60)}"
    }

    fun export(session: RideSession, samples: List<RideSample>, route: SimulatedRoute? = null): String {
        require(session.status == StoredRideStatus.COMPLETED) { "Only completed rides can be uploaded" }
        val duration = session.durationMillis.coerceAtLeast(0)
        val points = samples.filter { it.elapsedMillis in 0..duration }.sortedBy { it.elapsedMillis }
        require(points.isNotEmpty()) { "Ride has no samples to upload" }

        // Simulated routes merge recorded samples with the roadbook: the same grade-aware
        // virtual tracker supplies both cumulative distance and the GPS/elevation point.
        val routeWithWeight = route?.takeIf {
            session.bodyWeightKg?.let { kg -> kg.isFinite() && kg in 20.0..300.0 } == true
        }
        val distances = ArrayList<Double>(points.size)
        var positions: List<SimulatedRoutePosition>? = null
        var virtualSpeedsKph: List<Double?>? = null
        var distance = 0.0
        var hasDistance = routeWithWeight != null
        if (routeWithWeight != null) {
            val setup = simulationSettingsFor(session)
            val tracker = VirtualDistanceTracker(session.bodyWeightKg!!, routeWithWeight::gradePctAt,
                setup.bikeWeightKg, setup.crr, setup.cdaM2)
            val mergedPositions = ArrayList<SimulatedRoutePosition>(points.size)
            val mergedSpeeds = ArrayList<Double?>(points.size)
            for (point in points) {
                tracker.addSample(point.elapsedMillis, point.trainerPowerWatts)
                distances.add(tracker.distanceMeters)
                mergedPositions.add(routeWithWeight.positionAt(tracker.distanceMeters)
                    ?: routeWithWeight.positionAt(0.0)!!)
                mergedSpeeds.add(tracker.lastSpeedKph)
            }
            positions = mergedPositions
            virtualSpeedsKph = mergedSpeeds
        } else {
            // Same conservative interval rule as RideInsightsCalculator: recorded speed
            // only, no interpolation, and only gaps up to 1.5 seconds contribute.
            for (index in points.indices) {
                if (index > 0) {
                    val previous = points[index - 1]
                    val dt = points[index].elapsedMillis - previous.elapsedMillis
                    val speed = previous.speedKph?.takeIf { it.isFinite() && it >= 0.0 }
                    if (dt in 1..1500 && speed != null) {
                        distance += speed * 1000.0 / 3_600_000.0 * dt
                        hasDistance = true
                    }
                }
                distances.add(distance)
            }
        }

        val startIso = tcxTime.format(Instant.ofEpochMilli(session.startTimeEpochMillis))
        val text = StringBuilder(16_384)
        text.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        text.append("<TrainingCenterDatabase xmlns=\"http://www.garmin.com/xmlschemas/TrainingCenterDatabase/v2\"")
        text.append(" xmlns:ns3=\"http://www.garmin.com/xmlschemas/ActivityExtension/v2\"")
        text.append(" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\"")
        text.append(" xsi:schemaLocation=\"http://www.garmin.com/xmlschemas/TrainingCenterDatabase/v2")
        text.append(" http://www.garmin.com/xmlschemas/TrainingCenterDatabasev2.xsd\">\n")
        text.append("  <Activities>\n    <Activity Sport=\"Biking\">\n")
        text.append("      <Id>").append(startIso).append("</Id>\n")
        text.append("      <Lap StartTime=\"").append(startIso).append("\">\n")
        text.append("        <TotalTimeSeconds>")
            .append(String.format(Locale.ROOT, "%.1f", duration / 1000.0)).append("</TotalTimeSeconds>\n")
        if (hasDistance) {
            text.append("        <DistanceMeters>")
                .append(String.format(Locale.ROOT, "%.1f", distances.last())).append("</DistanceMeters>\n")
        }
        text.append("        <Intensity>Active</Intensity>\n")
        text.append("        <TriggerMethod>Manual</TriggerMethod>\n")
        text.append("        <Track>\n")
        for (index in points.indices) {
            val sample = points[index]
            text.append("          <Trackpoint>\n")
            text.append("            <Time>")
                .append(tcxTime.format(Instant.ofEpochMilli(session.startTimeEpochMillis + sample.elapsedMillis)))
                .append("</Time>\n")
            positions?.get(index)?.let { position ->
                text.append("            <Position>\n")
                text.append("              <LatitudeDegrees>")
                    .append(String.format(Locale.ROOT, "%.7f", position.lat)).append("</LatitudeDegrees>\n")
                text.append("              <LongitudeDegrees>")
                    .append(String.format(Locale.ROOT, "%.7f", position.lng)).append("</LongitudeDegrees>\n")
                text.append("            </Position>\n")
                position.elevationM?.let { elevation ->
                    text.append("            <AltitudeMeters>")
                        .append(String.format(Locale.ROOT, "%.1f", elevation)).append("</AltitudeMeters>\n")
                }
            }
            if (hasDistance) {
                text.append("            <DistanceMeters>")
                    .append(String.format(Locale.ROOT, "%.1f", distances[index])).append("</DistanceMeters>\n")
            }
            sample.heartRateBpm?.takeIf { it > 0 }?.let { bpm ->
                text.append("            <HeartRateBpm xsi:type=\"HeartRateInBeatsPerMinute_t\">")
                text.append("<Value>").append(bpm).append("</Value></HeartRateBpm>\n")
            }
            sample.cadenceRpm?.takeIf { it.isFinite() && it >= 0.0 }?.let { cadence ->
                text.append("            <Cadence>")
                    .append(cadence.roundToInt().coerceIn(0, 255)).append("</Cadence>\n")
            }
            // Prefer a dedicated power meter: first external meter, then the second,
            // then the trainer's own power. This only chooses the Watts channel;
            // the simulation model continues to use the trainer's power separately.
            val watts = sample.externalPowerWatts?.takeIf { it >= 0 }
                ?: sample.externalPowerWatts2?.takeIf { it >= 0 }
                ?: sample.trainerPowerWatts?.takeIf { it >= 0 }
            val speed = if (virtualSpeedsKph != null) virtualSpeedsKph[index]?.div(3.6)
                else sample.speedKph?.takeIf { it.isFinite() && it >= 0.0 }?.div(3.6)
            if (watts != null || speed != null) {
                // Strava's TCX importer recognizes the Garmin ActivityExtension
                // when its standard ns3 prefix is explicit. A default TPX
                // namespace can be ignored by that parser, which makes Strava
                // replace recorded watts with its own speed/elevation estimate.
                text.append("            <Extensions>\n")
                text.append("              <ns3:TPX>\n")
                // The Garmin ActivityExtension XSD is a sequence: Speed,
                // RunCadence, Watts. Speed must precede Watts or a schema-aware
                // importer (Strava) drops the recorded power extension.
                if (speed != null) {
                    text.append("                <ns3:Speed>")
                        .append(String.format(Locale.ROOT, "%.2f", speed)).append("</ns3:Speed>\n")
                }
                if (watts != null) {
                    text.append("                <ns3:Watts>").append(watts).append("</ns3:Watts>\n")
                }
                text.append("              </ns3:TPX>\n")
                text.append("            </Extensions>\n")
            }
            text.append("          </Trackpoint>\n")
        }
        text.append("        </Track>\n")
        text.append("      </Lap>\n")
        text.append("    </Activity>\n  </Activities>\n")
        text.append("</TrainingCenterDatabase>\n")
        return text.toString()
    }
}
