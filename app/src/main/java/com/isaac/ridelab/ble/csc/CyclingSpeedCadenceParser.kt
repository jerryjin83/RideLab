package com.isaac.ridelab.ble.csc

import java.util.UUID

/** Bluetooth SIG Cycling Speed and Cadence Measurement (0x2A5B), little-endian. */
data class CscWheelRevolutionData(
    val revolutions: Long,
    val lastEventTime1024: Int,
)

data class CscCrankRevolutionData(
    val revolutions: Int,
    val lastEventTime1024: Int,
)

data class CyclingSpeedCadenceMeasurement(
    val flags: Int,
    val wheel: CscWheelRevolutionData?,
    val crank: CscCrankRevolutionData?,
)

enum class CscPacketError { TRUNCATED, RESERVED_FLAGS, NO_DATA, TRAILING_BYTES }

sealed interface CscParseResult {
    data class Success(val measurement: CyclingSpeedCadenceMeasurement) : CscParseResult
    data class Invalid(val reason: CscPacketError, val offset: Int) : CscParseResult
}

/**
 * Bluetooth SIG GATT Specification Supplement §3.61:
 * - Flags: one octet; bit 0 wheel revolutions present, bit 1 crank revolutions present,
 *   bits 2–7 reserved (must be zero).
 * - Wheel Revolution Data: uint32 cumulative revolutions + uint16 last wheel event time,
 *   1/1024 second units (little-endian).
 * - Crank Revolution Data: uint16 cumulative crank revolutions + uint16 last crank event
 *   time, 1/1024 second units (little-endian).
 * Either one or both field pairs may be present, but at least one is required.
 */
object CyclingSpeedCadenceParser {
    val MEASUREMENT_UUID: UUID = UUID.fromString("00002a5b-0000-1000-8000-00805f9b34fb")
    val FEATURE_UUID: UUID = UUID.fromString("00002a5c-0000-1000-8000-00805f9b34fb")

    fun parse(bytes: ByteArray): CscParseResult {
        if (bytes.isEmpty()) return CscParseResult.Invalid(CscPacketError.TRUNCATED, 0)
        val flags = bytes[0].toInt() and 0xff
        if (flags and 0xfc != 0) return CscParseResult.Invalid(CscPacketError.RESERVED_FLAGS, 0)
        var offset = 1
        fun u16(): Int {
            if (offset + 2 > bytes.size) throw CscTruncated()
            val value = (bytes[offset].toInt() and 0xff) or ((bytes[offset + 1].toInt() and 0xff) shl 8)
            offset += 2
            return value
        }
        fun u32(): Long {
            if (offset + 4 > bytes.size) throw CscTruncated()
            var value = 0L
            repeat(4) { value = value or ((bytes[offset++].toLong() and 0xff) shl (it * 8)) }
            return value
        }
        return try {
            val wheel = if (flags and 1 != 0) {
                CscWheelRevolutionData(u32(), u16())
            } else null
            val crank = if (flags and 2 != 0) {
                CscCrankRevolutionData(u16(), u16())
            } else null
            when {
                wheel == null && crank == null ->
                    CscParseResult.Invalid(CscPacketError.NO_DATA, offset)
                offset != bytes.size ->
                    CscParseResult.Invalid(CscPacketError.TRAILING_BYTES, offset)
                else -> CscParseResult.Success(
                    CyclingSpeedCadenceMeasurement(flags, wheel, crank)
                )
            }
        } catch (_: CscTruncated) {
            CscParseResult.Invalid(CscPacketError.TRUNCATED, offset)
        }
    }

    private class CscTruncated : RuntimeException()
}
