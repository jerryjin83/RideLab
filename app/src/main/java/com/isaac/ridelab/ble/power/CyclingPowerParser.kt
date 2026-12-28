package com.isaac.ridelab.ble.power

import com.isaac.ridelab.ble.ftms.PacketError
import java.util.UUID

data class CrankRevolutionData(val revolutions: Int, val lastEventTime1024: Int)
data class WheelRevolutionData(val revolutions: Long, val lastEventTime2048: Int)
data class CyclingPowerMeasurement(
    val flags: Int,
    val instantaneousPowerWatts: Int,
    val crank: CrankRevolutionData?,
    val wheel: WheelRevolutionData?,
    /** Pedal power balance in percent (wire unit is 1/2 percent). */
    val pedalPowerBalancePercent: Double? = null,
    val pedalPowerBalanceReferenceLeft: Boolean? = null,
    /** Accumulated torque in N·m (wire unit is 1/32 N·m). */
    val accumulatedTorqueNm: Double? = null,
    val accumulatedTorqueCrankBased: Boolean? = null,
    val extremeForceMaxNewtons: Int? = null,
    val extremeForceMinNewtons: Int? = null,
    val extremeTorqueMaxNm: Double? = null,
    val extremeTorqueMinNm: Double? = null,
    val extremeMinAngleDegrees: Int? = null,
    val extremeMaxAngleDegrees: Int? = null,
    val topDeadSpotAngleDegrees: Int? = null,
    val bottomDeadSpotAngleDegrees: Int? = null,
    val accumulatedEnergyKj: Int? = null,
    val offsetCompensationIndicator: Boolean = false,
)

sealed interface CyclingPowerParseResult {
    data class Success(val measurement: CyclingPowerMeasurement) : CyclingPowerParseResult
    data class Invalid(val reason: PacketError, val offset: Int) : CyclingPowerParseResult
}

/** Bluetooth SIG Cycling Power Measurement (0x2A63), little-endian fields. */
object CyclingPowerParser {
    val MEASUREMENT_UUID: UUID = UUID.fromString("00002a63-0000-1000-8000-00805f9b34fb")

    fun parse(bytes: ByteArray): CyclingPowerParseResult {
        var offset = 0
        fun unsigned(size: Int): Long {
            if (offset + size > bytes.size) throw TruncatedPacket()
            var value = 0L
            repeat(size) { value = value or ((bytes[offset++].toLong() and 255) shl (it * 8)) }
            return value
        }
        fun skip(size: Int) { unsigned(size) }
        return try {
            val flags = unsigned(2).toInt()
            if (flags and 0xe000 != 0) return CyclingPowerParseResult.Invalid(PacketError.RESERVED_FLAGS, 0)
            fun present(bit: Int) = flags and (1 shl bit) != 0
            fun s16(): Int = unsigned(2).toShort().toInt()
            val power = s16()
            val balance = if (present(0)) unsigned(1).toInt() else null
            val torqueRaw = if (present(2)) unsigned(2).toInt() else null
            val wheel = if (present(4)) WheelRevolutionData(unsigned(4), unsigned(2).toInt()) else null
            val crank = if (present(5)) CrankRevolutionData(unsigned(2).toInt(), unsigned(2).toInt()) else null
            val forceMax = if (present(6)) s16() else null
            val forceMin = if (present(6)) s16() else null
            val torqueMax = if (present(7)) s16() else null
            val torqueMin = if (present(7)) s16() else null
            val packedAngles = if (present(8)) unsigned(3).toInt() else null
            val topDeadSpot = if (present(9)) unsigned(2).toInt() else null
            val bottomDeadSpot = if (present(10)) unsigned(2).toInt() else null
            val accumulatedEnergy = if (present(11)) unsigned(2).toInt() else null
            // Bits 1, 3 and 12 are metadata, not extra payload fields.
            if (offset != bytes.size) CyclingPowerParseResult.Invalid(PacketError.TRAILING_BYTES, offset)
            else CyclingPowerParseResult.Success(CyclingPowerMeasurement(
                flags = flags,
                instantaneousPowerWatts = power,
                crank = crank,
                wheel = wheel,
                pedalPowerBalancePercent = balance?.let { it / 2.0 },
                pedalPowerBalanceReferenceLeft = balance?.let { present(1) },
                accumulatedTorqueNm = torqueRaw?.let { it / 32.0 },
                accumulatedTorqueCrankBased = torqueRaw?.let { present(3) },
                extremeForceMaxNewtons = forceMax,
                extremeForceMinNewtons = forceMin,
                extremeTorqueMaxNm = torqueMax?.let { it / 32.0 },
                extremeTorqueMinNm = torqueMin?.let { it / 32.0 },
                extremeMinAngleDegrees = packedAngles?.let { it and 0xfff },
                extremeMaxAngleDegrees = packedAngles?.let { (it shr 12) and 0xfff },
                topDeadSpotAngleDegrees = topDeadSpot,
                bottomDeadSpotAngleDegrees = bottomDeadSpot,
                accumulatedEnergyKj = accumulatedEnergy,
                offsetCompensationIndicator = present(12),
            ))
        } catch (_: TruncatedPacket) {
            CyclingPowerParseResult.Invalid(PacketError.TRUNCATED, offset)
        }
    }

    private class TruncatedPacket : RuntimeException()
}

