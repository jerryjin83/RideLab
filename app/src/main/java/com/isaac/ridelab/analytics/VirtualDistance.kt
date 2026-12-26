package com.isaac.ridelab.analytics

import com.isaac.ridelab.data.model.RideSample
import com.isaac.ridelab.data.model.RideSession
import kotlin.math.atan
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Virtual speed/distance estimate for an aero road bike.
 *
 * Assumptions: sea-level air density, no wind, and the Specialized Tarmac SL9
 * (S-Works size 56) values 6.5 kg complete bike and 0.2227 m² weighted CdA.
 * Rolling resistance (0.0045) is a typical asphalt road-tyre assumption. Power
 * is measured trainer power (wheel-side), so no drivetrain loss is subtracted.
 * The optional grade is a smoothed road grade in percent (positive uphill).
 *
 * Speed is not reset to a steady value after every sample: kinetic energy is
 * advanced through the interval, so power changes accelerate gradually and
 * 0 W freewheels/coasts down under rolling, gravity and aerodynamic drag.
 * Rotational inertia and controller/flywheel dynamics are not modelled.
 */
object VirtualDistanceCalculator {
    const val BIKE_MASS_KG = 6.5
    /** Default for new rides: a typical road rider rather than a TT tuck. */
    const val CDA_M2 = 0.32
    /** Pre-configurable rides were modelled with the old manufacturer weighted CdA. */
    const val LEGACY_CDA_M2 = 0.2227
    const val MIN_CDA_M2 = 0.18
    const val MAX_CDA_M2 = 0.60
    const val CRR = 0.0045
    const val AIR_DENSITY_KG_M3 = 1.225

    const val DEFAULT_TIRE_PRESSURE_PSI = 90.0
    const val MIN_TIRE_PRESSURE_PSI = 40.0
    const val MAX_TIRE_PRESSURE_PSI = 140.0
    const val MIN_BIKE_WEIGHT_KG = 4.0
    const val MAX_BIKE_WEIGHT_KG = 25.0
    const val GRAVITY_M_S2 = 9.80665
    const val MAX_DESCENT_SPEED_MPS = 22.22 // ~80 km/h: rider braking ceiling on descents

    private const val MAX_SUBSTEP_SECONDS = 0.05
    private const val MAX_SLOPE_GRADE_PCT = 25.0

    internal fun validRiderWeight(kg: Double?): Double? =
        kg?.takeIf { it.isFinite() && it in 20.0..300.0 }

    internal fun validBikeWeightKg(kg: Double?): Double? =
        kg?.takeIf { it.isFinite() && it in MIN_BIKE_WEIGHT_KG..MAX_BIKE_WEIGHT_KG }

    internal fun validTirePressurePsi(psi: Double?): Double? =
        psi?.takeIf { it.isFinite() && it in MIN_TIRE_PRESSURE_PSI..MAX_TIRE_PRESSURE_PSI }

    internal fun validCdaM2(cdaM2: Double?): Double? =
        cdaM2?.takeIf { it.isFinite() && it in MIN_CDA_M2..MAX_CDA_M2 }

    /**
     * Simple programmable model: rolling resistance is inversely proportional to
     * tyre pressure, calibrated so the default 90 psi gives the old 0.0045 Crr.
     * It is an approximation, not a tyre-specific rolling-resistance table.
     */
    internal fun crrForTirePressurePsi(psi: Double): Double {
        val pressure = validTirePressurePsi(psi) ?: DEFAULT_TIRE_PRESSURE_PSI
        return CRR * (DEFAULT_TIRE_PRESSURE_PSI / pressure)
    }

    /** Power needed to hold a steady speed at [gradePct] (also the drag power F(v)·v). */
    internal fun requiredPowerWatts(
        speedMps: Double,
        riderWeightKg: Double,
        gradePct: Double = 0.0,
        bikeWeightKg: Double = BIKE_MASS_KG,
        crr: Double = CRR,
        cdaM2: Double = CDA_M2
    ): Double {
        val totalMass = riderWeightKg + (validBikeWeightKg(bikeWeightKg) ?: BIKE_MASS_KG)
        val cda = validCdaM2(cdaM2) ?: CDA_M2
        val grade = gradePct.coerceIn(-MAX_SLOPE_GRADE_PCT, MAX_SLOPE_GRADE_PCT)
        val theta = atan(grade / 100.0)
        val rolling = crr * totalMass * GRAVITY_M_S2 * cos(theta)
        val gravity = totalMass * GRAVITY_M_S2 * sin(theta)
        val aero = 0.5 * AIR_DENSITY_KG_M3 * cda * speedMps * speedMps
        return (rolling + gravity + aero) * speedMps
    }

    /**
     * Advance speed over [dtSeconds] using the kinetic-energy balance
     *   d(½ m v²)/dt = P − [Crr·m·g·cosθ + m·g·sinθ + ½·ρ·CdA·v²]·v,
     * where tanθ = grade/100. Uphill gravity opposes the rider; downhill gravity
     * accelerates the bike. At rest on a descent the gravity term seeds motion.
     * Kinetically stepping (rather than dividing by v) stays stable at low speed.
     * Small substeps bound Euler error; a rider-braking ceiling (80 km/h) stops
     * otherwise runaway descents.
     */
    internal fun advanceSpeedMps(
        speedMps: Double,
        powerWatts: Int,
        dtSeconds: Double,
        riderWeightKg: Double,
        gradePct: Double = 0.0,
        bikeWeightKg: Double = BIKE_MASS_KG,
        crr: Double = CRR,
        cdaM2: Double = CDA_M2
    ): Double {
        if (dtSeconds <= 0.0) return speedMps.coerceAtLeast(0.0)
        val cda = validCdaM2(cdaM2) ?: CDA_M2
        val mass = riderWeightKg + (validBikeWeightKg(bikeWeightKg) ?: BIKE_MASS_KG)
        val grade = gradePct.coerceIn(-MAX_SLOPE_GRADE_PCT, MAX_SLOPE_GRADE_PCT)
        val theta = atan(grade / 100.0)
        // Combined rolling + gravity force along the road (positive uphill).
        val roadForce = mass * GRAVITY_M_S2 * (crr * cos(theta) + sin(theta))
        val steps = ceil(dtSeconds / MAX_SUBSTEP_SECONDS).toInt().coerceAtLeast(1)
        val h = dtSeconds / steps
        var speed = speedMps.coerceAtLeast(0.0)
        repeat(steps) {
            // The kinetic-energy form has zero gravity power at v=0. Give a rest
            // start on a real descent its physical acceleration for this substep.
            if (speed <= 1e-9 && powerWatts <= 0 && roadForce < 0.0) {
                speed = (-roadForce / mass * h).coerceAtLeast(0.0)
            }
            val kinetic = 0.5 * mass * speed * speed
            val resistancePower = (roadForce + 0.5 * AIR_DENSITY_KG_M3 * cda * speed * speed) * speed
            val nextKinetic = (kinetic + (powerWatts.coerceAtLeast(0) - resistancePower) * h)
                .coerceAtLeast(0.0)
            speed = sqrt(2.0 * nextKinetic / mass)
            if (grade < 0.0) speed = speed.coerceAtMost(MAX_DESCENT_SPEED_MPS)
        }
        return speed
    }

    /**
     * Replay the same interval rule and inertia model as the live tracker:
     * 1–1500 ms gaps only, duplicate elapsed rows collapse to the last row, and
     * a missing power reading never gets interpolated.
     */
    fun distanceKm(
        samples: List<RideSample>,
        session: RideSession,
        gradePctAtDistance: ((Double) -> Double)? = null
    ): Double? {
        validRiderWeight(session.bodyWeightKg) ?: return null
        val duration = session.durationMillis.coerceAtLeast(0)
        val points = samples.filter { it.elapsedMillis in 0..duration }
            .groupBy { it.elapsedMillis }.toSortedMap().values.map { it.last() }
        if (points.isEmpty()) return null
        val setup = simulationSettingsFor(session)
        val tracker = VirtualDistanceTracker(session.bodyWeightKg!!, gradePctAtDistance,
            setup.bikeWeightKg, setup.crr, setup.cdaM2)
        for (point in points) tracker.addSample(point.elapsedMillis, point.trainerPowerWatts)
        return tracker.distanceMeters / 1000.0
    }
}

/** User-selected, simulated-ride-only bicycle setup. Rider mass stays in RideSession. */
data class SimulationRideSettings(
    val bikeWeightKg: Double = VirtualDistanceCalculator.BIKE_MASS_KG,
    val tirePressurePsi: Double = VirtualDistanceCalculator.DEFAULT_TIRE_PRESSURE_PSI,
    val cdaM2: Double = VirtualDistanceCalculator.CDA_M2,
) {
    val crr: Double get() = VirtualDistanceCalculator.crrForTirePressurePsi(tirePressurePsi)
}

/** Coarse rider-position presets; CUSTOM uses the separately stored numeric value. */
enum class CdaPreset(val fixedCdaM2: Double?) {
    NEWBIE(0.40),
    EXPERIENCED(0.32),
    PRO(0.25),
    CUSTOM(null);

    companion object {
        val DEFAULT = EXPERIENCED
    }
}

internal fun simulationSettingsFor(session: RideSession): SimulationRideSettings =
    SimulationRideSettings(
        bikeWeightKg = VirtualDistanceCalculator.validBikeWeightKg(session.simulationBikeWeightKg)
            ?: VirtualDistanceCalculator.BIKE_MASS_KG,
        tirePressurePsi = VirtualDistanceCalculator.validTirePressurePsi(session.simulationTirePressurePsi)
            ?: VirtualDistanceCalculator.DEFAULT_TIRE_PRESSURE_PSI,
        cdaM2 = VirtualDistanceCalculator.validCdaM2(session.simulationCdaM2)
            ?: VirtualDistanceCalculator.CDA_M2,
    )

/**
 * Stateful live companion of [VirtualDistanceCalculator]. It integrates the
 * previous recorded sample's power over the actual elapsed interval using the
 * kinetic-energy model. A pause is represented by the recorder's null-power
 * boundary sample; there is no artificial jump to zero speed and no crossing
 * of the paused time.
 */
class VirtualDistanceTracker(
    riderWeightKg: Double,
    private val gradePctAtDistance: ((Double) -> Double)? = null,
    bikeWeightKg: Double = VirtualDistanceCalculator.BIKE_MASS_KG,
    crr: Double = VirtualDistanceCalculator.CRR,
    cdaM2: Double = VirtualDistanceCalculator.CDA_M2
) {
    private val weight: Double = requireNotNull(
        VirtualDistanceCalculator.validRiderWeight(riderWeightKg)
    ) { "Rider weight must be within 20..300 kg" }

    private val bikeWeight: Double =
        VirtualDistanceCalculator.validBikeWeightKg(bikeWeightKg) ?: VirtualDistanceCalculator.BIKE_MASS_KG
    private val rollingResistance: Double = crr
    private val cda: Double = VirtualDistanceCalculator.validCdaM2(cdaM2)
        ?: VirtualDistanceCalculator.CDA_M2

    var distanceMeters: Double = 0.0
        private set
    /** Current modelled speed after the last advance, in km/h. */
    var lastSpeedKph: Double? = null
        private set

    private var speedMps: Double = 0.0
    private var lastElapsedMillis: Long? = null
    private var lastPowerWatts: Int? = null

    fun addSample(elapsedMillis: Long, powerWatts: Int?): Double {
        val previousElapsed = lastElapsedMillis
        if (previousElapsed != null) {
            val dt = elapsedMillis - previousElapsed
            if (dt in 1..1_500L) {
                val power = lastPowerWatts
                if (power != null) {
                    val before = speedMps
                    val grade = gradePctAtDistance?.invoke(distanceMeters) ?: 0.0
                    val after = VirtualDistanceCalculator.advanceSpeedMps(
                        before, power, dt / 1000.0, weight, grade, bikeWeight, rollingResistance, cda
                    )
                    distanceMeters += (before + after) / 2.0 * dt / 1000.0
                    speedMps = after
                }
            }
        }
        lastElapsedMillis = elapsedMillis
        lastPowerWatts = powerWatts
        lastSpeedKph = speedMps * 3.6
        return distanceMeters
    }
}
