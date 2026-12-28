package com.isaac.ridelab.ble.power

import com.isaac.ridelab.ble.ftms.PacketError
import org.junit.Assert.*
import org.junit.Test

class CyclingPowerParserTest {
    private fun bytes(vararg values: Int) = values.map { it.toByte() }.toByteArray()
    private fun parse(bytes: ByteArray) = (CyclingPowerParser.parse(bytes) as CyclingPowerParseResult.Success).measurement

    @Test fun powerOnlyIncludesSignedAndZeroValuesWithoutInventedRevolutions() {
        val data = parse(bytes(0, 0, 6, 255))
        assertEquals(-250, data.instantaneousPowerWatts)
        assertNull(data.crank)
        assertNull(data.wheel)
        assertEquals(0, parse(bytes(0, 0, 0, 0)).instantaneousPowerWatts)
        assertEquals(-32768, parse(bytes(0, 0, 0, 128)).instantaneousPowerWatts)
        assertEquals(32767, parse(bytes(0, 0, 255, 127)).instantaneousPowerWatts)
    }

    @Test fun metadataFlagsHaveNoExtraBytes() {
        val data = parse(bytes(0x0a, 0x10, 200, 0))
        assertEquals(0x100a, data.flags)
        assertEquals(200, data.instantaneousPowerWatts)
    }

    @Test fun optionalBalanceAndTorqueDoNotShiftWheelAndCrankFields() {
        val data = parse(bytes(0x35, 0, 200, 0, 50, 0x34, 0x12,
            0xff, 0xff, 0xff, 0xff, 0x00, 0x08, 0xfe, 0xff, 0x00, 0x04))
        assertEquals(WheelRevolutionData(4294967295L, 2048), data.wheel)
        assertEquals(CrankRevolutionData(65534, 1024), data.crank)
    }

    @Test fun wheelAndCrankAreIndependentOptionalFields() {
        val wheel = parse(bytes(0x10, 0, 1, 0, 1, 0, 0, 0, 0, 8))
        assertNull(wheel.crank)
        assertEquals(WheelRevolutionData(1, 2048), wheel.wheel)
        val crank = parse(bytes(0x20, 0, 1, 0, 1, 0, 0, 4))
        assertNull(crank.wheel)
        assertEquals(CrankRevolutionData(1, 1024), crank.crank)
    }

    @Test fun validatesWidthsOfEveryOptionalFieldCombination() {
        val widths = mapOf(0 to 1, 2 to 2, 4 to 6, 5 to 4, 6 to 4, 7 to 4, 8 to 3, 9 to 2, 10 to 2, 11 to 2)
        for (flags in 0..0x1fff) {
            val count = widths.filterKeys { flags and (1 shl it) != 0 }.values.sum()
            val packet = bytes(flags and 255, flags shr 8, 200, 0) + ByteArray(count)
            assertEquals(200, parse(packet).instantaneousPowerWatts)
            assertEquals(flags, parse(packet).flags)
            for (length in 0 until packet.size) {
                assertEquals(PacketError.TRUNCATED,
                    (CyclingPowerParser.parse(packet.copyOf(length)) as CyclingPowerParseResult.Invalid).reason)
            }
        }
    }

    @Test fun rejectsTrailingBytesAndReservedFlags() {
        assertEquals(PacketError.TRAILING_BYTES,
            (CyclingPowerParser.parse(bytes(0, 0, 1, 0, 9)) as CyclingPowerParseResult.Invalid).reason)
        assertEquals(PacketError.RESERVED_FLAGS,
            (CyclingPowerParser.parse(bytes(0, 0x20, 1, 0)) as CyclingPowerParseResult.Invalid).reason)
    }
}

class CyclingPowerOptionalFieldsTest {
    private fun u16(v: Int) = byteArrayOf(v.toByte(), (v ushr 8).toByte())
    private fun u32(v: Long) = byteArrayOf(v.toByte(), (v ushr 8).toByte(), (v ushr 16).toByte(), (v ushr 24).toByte())

    @Test fun exposesAllOfficialOptionalFields() {
        val packet = byteArrayOf(0xff.toByte(), 0x1f, 0x06, 0xff.toByte()) +
            byteArrayOf(100) + u16(64) + u32(0x01020304L) + u16(0x0800) +
            u16(0x0708) + u16(0x090a) +
            u16(0xfffb) + u16(0xfff6) + // max -5 N, min -10 N
            u16(0x0020) + u16(0xffe0) + // max +1 N m, min -1 N m
            byteArrayOf(0xbc.toByte(), 0x3a, 0x12) + // packed: min 0xABC, max 0x123
            u16(30) + u16(150) + u16(123)
        val data = (CyclingPowerParser.parse(packet) as CyclingPowerParseResult.Success).measurement
        assertEquals(-250, data.instantaneousPowerWatts)
        assertEquals(50.0, data.pedalPowerBalancePercent!!, 0.0001)
        assertTrue(data.pedalPowerBalanceReferenceLeft!!)
        assertEquals(2.0, data.accumulatedTorqueNm!!, 0.0001)
        assertTrue(data.accumulatedTorqueCrankBased!!)
        assertEquals(-5, data.extremeForceMaxNewtons)
        assertEquals(-10, data.extremeForceMinNewtons)
        assertEquals(1.0, data.extremeTorqueMaxNm!!, 0.0001)
        assertEquals(-1.0, data.extremeTorqueMinNm!!, 0.0001)
        assertEquals(0xABC, data.extremeMinAngleDegrees)
        assertEquals(0x123, data.extremeMaxAngleDegrees)
        assertEquals(30, data.topDeadSpotAngleDegrees)
        assertEquals(150, data.bottomDeadSpotAngleDegrees)
        assertEquals(123, data.accumulatedEnergyKj)
        assertTrue(data.offsetCompensationIndicator)
        assertEquals(CrankRevolutionData(0x0708, 0x090a), data.crank)
        assertEquals(WheelRevolutionData(0x01020304L, 0x0800), data.wheel)
    }
}
