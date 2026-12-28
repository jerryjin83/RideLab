package com.isaac.ridelab.ble.control

import com.isaac.ridelab.ble.fec.*
import com.isaac.ridelab.ble.ftms.FtmsControlProtocol
import com.isaac.ridelab.ble.ftms.FtmsControlState
import com.isaac.ridelab.data.model.GattServiceInfo

enum class ControlProtocol { NONE, FEC, FTMS }
enum class ControlStatus { UNAVAILABLE, PREPARING, READY, REQUESTING, WRITING, TRANSPORT_SENT, ACCEPTED, FAILED, DISCONNECTED }
enum class ControlIssue { UNSUPPORTED, RANGE_UNAVAILABLE, INVALID_TARGET, REQUEST_REJECTED, TARGET_REJECTED, TRANSPORT, TIMEOUT, PERMISSION_LOST, MALFORMED_RESPONSE }
enum class ControlOwner { MANUAL, WORKOUT }
enum class LimitSource { VERIFIED_PROFILE, DEVICE_REPORTED, CONSERVATIVE }

data class TrainerCapabilities(
    val protocol: ControlProtocol = ControlProtocol.NONE,
    val powerRange: TrainerErgProfile? = null,
    val limitSource: LimitSource? = null,
    val automaticErg: Boolean = false,
    val issue: ControlIssue? = null,
    val indoorSimulation: Boolean = false,
    /** Which ERG adaptation resolved this capability set; "default" for untuned trainers. */
    val adapterId: String = TrainerErgAdapter.DEFAULT_ID,
) {
    val supportsTargetPower get() = protocol != ControlProtocol.NONE && powerRange != null
}

data class TrainerControlState(
    val capabilities: TrainerCapabilities = TrainerCapabilities(),
    val status: ControlStatus = ControlStatus.UNAVAILABLE,
    val authorized: Boolean = false,
    val requestedWatts: Int? = null,
    val acceptedWatts: Int? = null,
    val issue: ControlIssue? = null,
    val resultCode: Int? = null,
) {
    val canSend get() = capabilities.supportsTargetPower && status in setOf(
        ControlStatus.READY, ControlStatus.TRANSPORT_SENT, ControlStatus.ACCEPTED)
    val canWorkout get() = canSend && capabilities.automaticErg
}

/** Both manual and workout requests must pass this gate before the single selected adapter. */
object TrainerControlPolicy {
    /** Exactly one adapter receives an authorized request. No fallback/broadcast/queued replay. */
    fun dispatch(state: TrainerControlState, watts: Int, owner: ControlOwner, workoutOwnsControl: Boolean,
        fec: (Int) -> Boolean, ftms: (Int) -> Boolean): Boolean {
        if (!permits(state, watts, owner, workoutOwnsControl)) return false
        return when (state.capabilities.protocol) {
            ControlProtocol.FEC -> fec(watts)
            ControlProtocol.FTMS -> ftms(watts)
            ControlProtocol.NONE -> false
        }
    }

    fun preserveProtocol(candidate: TrainerCapabilities, required: ControlProtocol?): TrainerCapabilities =
        if (required != null && required != ControlProtocol.NONE && required != candidate.protocol)
            TrainerCapabilities(issue = ControlIssue.UNSUPPORTED) else candidate

    fun permits(state: TrainerControlState, watts: Int, owner: ControlOwner, workoutOwnsControl: Boolean): Boolean =
        state.canSend && state.capabilities.powerRange?.accepts(watts) == true && when (owner) {
            ControlOwner.MANUAL -> !workoutOwnsControl
            ControlOwner.WORKOUT -> workoutOwnsControl && state.capabilities.automaticErg
        }

    // Name only chooses the known operating profile AFTER the actual FEC layout is confirmed.
    // No other device gets the X2 MAX limit or permission for automatic workouts.
    /** Compatibility helper; the actual model-specific rule lives in ThinkRiderX2MaxErgAdapter. */
    fun verifiedX2(name: String?): Boolean = ThinkRiderX2MaxErgAdapter.matchesName(name)

    /**
     * Resolve ERG capabilities for the connected trainer. Brand/model adapters
     * run first in registry order; unknown devices fall back to the default.
     */
    fun select(
        name: String?,
        services: List<GattServiceInfo>,
        features: ByteArray?,
        range: ByteArray?,
        address: String? = null,
    ): TrainerCapabilities = TrainerErgAdapters.select(
        name = name, address = address, services = services, features = features, powerRange = range
    )

    fun project(capabilities: TrainerCapabilities, fec: FecState, ftms: FtmsControlState): TrainerControlState =
        when (capabilities.protocol) {
            ControlProtocol.NONE -> TrainerControlState(capabilities, issue = capabilities.issue)
            ControlProtocol.FTMS -> TrainerControlState(capabilities, ftms.status, ftms.authorized,
                ftms.requestedWatts, ftms.acceptedWatts, ftms.issue, ftms.resultCode)
            ControlProtocol.FEC -> TrainerControlState(capabilities, when (fec.status) {
                FecStatus.UNAVAILABLE -> ControlStatus.UNAVAILABLE
                FecStatus.WAITING, FecStatus.SUBSCRIBING -> ControlStatus.PREPARING
                FecStatus.READY -> ControlStatus.READY
                FecStatus.WRITING -> ControlStatus.WRITING
                FecStatus.SENT -> ControlStatus.TRANSPORT_SENT
                FecStatus.FAILED -> ControlStatus.FAILED
                FecStatus.DISCONNECTED -> ControlStatus.DISCONNECTED
            }, requestedWatts = fec.lastTargetWatts, resultCode = fec.statusCode,
                issue = if (fec.status == FecStatus.FAILED) ControlIssue.TRANSPORT else null)
        }
}
