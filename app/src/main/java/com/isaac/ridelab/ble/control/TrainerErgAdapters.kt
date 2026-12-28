package com.isaac.ridelab.ble.control

import com.isaac.ridelab.ble.fec.FecProtocol
import com.isaac.ridelab.ble.fec.ThinkRiderX2MaxProfile
import com.isaac.ridelab.ble.fec.TrainerErgProfile
import com.isaac.ridelab.ble.ftms.FtmsControlProtocol
import com.isaac.ridelab.data.model.GattServiceInfo

/** Information available when the connected trainer's ERG mode is being resolved. */
data class TrainerErgIdentity(
    val name: String?,
    val address: String? = null,
)

/** Raw discovery data; adapters may inspect it but should not mutate it. */
data class TrainerErgDiscovery(
    val services: List<GattServiceInfo>,
    val features: ByteArray? = null,
    val powerRange: ByteArray? = null,
) {
    val supportsFec: Boolean get() = FecProtocol.detect(services).supported
    val supportsFtmsErg: Boolean get() = FtmsControlProtocol.supportsErg(services, features)
}

data class TrainerErgContext(
    val identity: TrainerErgIdentity,
    val discovery: TrainerErgDiscovery,
    /** Result of the generic (default) capability selection for every protocol. */
    val defaultCapabilities: TrainerCapabilities,
)

/**
 * A brand/model-specific ERG adaptation.
 *
 * Adapters are consulted in registration order before the default. Return null
 * when the platform/model does not apply, so the next adapter (or the default)
 * can handle the trainer. The registry records [id] in TrainerCapabilities and
 * logs it, making it visible which adaptation was actually applied.
 */
interface TrainerErgAdapter {
    val id: String

    /**
     * Optional refinement of the generic capabilities. Never touch GATT here;
     * the owner applies the returned profile before control setup proceeds.
     */
    fun adapt(context: TrainerErgContext): TrainerCapabilities?

    companion object {
        const val DEFAULT_ID = "default"
    }
}

object DefaultTrainerErgAdapter : TrainerErgAdapter {
    override val id: String = TrainerErgAdapter.DEFAULT_ID
    override fun adapt(context: TrainerErgContext): TrainerCapabilities? =
        context.defaultCapabilities
}

/**
 * Verified ThinkRider X2 MAX (FE-C over BLE): raises the generic conservative
 * FE-C profile to the verified 50–2000 W range. ERG/automatic workouts are
 * already permitted generically once the complete FE-C layout is present.
 */
object ThinkRiderX2MaxErgAdapter : TrainerErgAdapter {
    override val id: String = "thinkrider.x2max"

    override fun adapt(context: TrainerErgContext): TrainerCapabilities? {
        if (!matchesName(context.identity.name)) return null
        val base = context.defaultCapabilities
        if (base.protocol != ControlProtocol.FEC) return null
        return base.copy(
            powerRange = ThinkRiderX2MaxProfile,
            limitSource = LimitSource.VERIFIED_PROFILE,
            automaticErg = true,
            indoorSimulation = true,
        )
    }

    fun matchesName(name: String?): Boolean = name?.let {
        it.startsWith("Think X211-", ignoreCase = true) ||
            it.equals("ThinkRider X2 MAX", ignoreCase = true) ||
            it.equals("ThinkRider X2Max", ignoreCase = true)
    } == true
}

/** Ordered registry: put newer, more specific overrides before broader ones. */
object TrainerErgAdapters {
    private val registered: List<TrainerErgAdapter> = listOf(ThinkRiderX2MaxErgAdapter)

    /** Used by tests (and future profile importers) to prove priority/fallback. */
    internal fun select(
        name: String?,
        address: String?,
        services: List<GattServiceInfo>,
        features: ByteArray?,
        powerRange: ByteArray?,
        adapters: List<TrainerErgAdapter>,
    ): TrainerCapabilities = resolve(name, address, services, features, powerRange, adapters)

    fun select(
        name: String?,
        address: String? = null,
        services: List<GattServiceInfo>,
        features: ByteArray?,
        powerRange: ByteArray?,
    ): TrainerCapabilities = resolve(name, address, services, features, powerRange, registered)

    private fun resolve(
        name: String?,
        address: String?,
        services: List<GattServiceInfo>,
        features: ByteArray?,
        powerRange: ByteArray?,
        adapters: List<TrainerErgAdapter>,
    ): TrainerCapabilities {
        val default = defaultCapabilities(services, features, powerRange)
        val context = TrainerErgContext(
            identity = TrainerErgIdentity(name, address),
            discovery = TrainerErgDiscovery(services, features, powerRange),
            defaultCapabilities = default,
        )
        for (adapter in adapters) {
            val adapted = adapter.adapt(context) ?: continue
            // Preserve the protocol/issue invariant of the default selection unless
            // an adapter deliberately returns a different, fully populated result.
            return adapted.copy(adapterId = adapter.id)
        }
        return default.copy(adapterId = TrainerErgAdapter.DEFAULT_ID)
    }

    /**
     * Generic capability behavior:
     * - FE-C with the complete FEC1/FEC2/FEC3 layout supports target power (50–200 W conservative).
     * - FTMS only reaches this point when source/sink layout, Power Target feature bit and
     *   valid device-reported range all check out, so it supports ERG by the standard.
     * Adapters may still refine the range for a verified model.
     */
    private fun defaultCapabilities(
        services: List<GattServiceInfo>,
        features: ByteArray?,
        powerRange: ByteArray?,
    ): TrainerCapabilities {
        if (FecProtocol.detect(services).supported) {
            return TrainerCapabilities(
                ControlProtocol.FEC, TrainerErgProfile(50, 200),
                LimitSource.CONSERVATIVE, automaticErg = true,
                indoorSimulation = true,
            )
        }
        if (!FtmsControlProtocol.supportsErg(services, features)) {
            return TrainerCapabilities(issue = ControlIssue.UNSUPPORTED)
        }
        val limits = FtmsControlProtocol.powerRange(powerRange)
            ?: return TrainerCapabilities(issue = ControlIssue.RANGE_UNAVAILABLE)
        return TrainerCapabilities(
            ControlProtocol.FTMS, limits, LimitSource.DEVICE_REPORTED,
            automaticErg = true,
            indoorSimulation = FtmsControlProtocol.supportsIndoorSimulation(services, features),
        )
    }
}
