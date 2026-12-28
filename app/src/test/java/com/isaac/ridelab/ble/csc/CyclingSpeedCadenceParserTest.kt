package com.isaac.ridelab.ble.csc

import org.junit.Assert.*
import org.junit.Test

class CyclingSpeedCadenceParserTest {
    private fun bytes(vararg values: Int) = values.map { it.toByte() }.toByteArray()
    private fun parse(bytes: ByteArray) =
        (CyclingSpeedCadenceParser.parse(bytes) as CscParseResult.Success).measurement

    @Test fun wheelAndCrankUseLittleEndianAndOfficialScaling() {
        val data = parse(bytes(3, 4, 3, 2, 1, 6, 5, 8, 7, 10, 9))
        assertEquals(3, data.flags)
        assertEquals(CscWheelRevolutionData(0x01020304L, 0x0506), data.wheel)
        assertEquals(CscCrankRevolutionData(0x0708, 0x090A), data.crank)
    }

    @Test fun eitherPairMayBePresentIndependently() {
        val wheel = parse(bytes(1, 1, 0, 0, 0, 0, 4))
        assertNotNull(wheel.wheel)
        assertNull(wheel.crank)
        val crank = parse(bytes(2, 1, 0, 0, 4))
        assertNull(crank.wheel)
        assertNotNull(crank.crank)
    }

    @Test fun validatesReservedFlagsEmptyAndTrailingData() {
        assertEquals(CscPacketError.RESERVED_FLAGS,
            (CyclingSpeedCadenceParser.parse(bytes(4)) as CscParseResult.Invalid).reason)
        assertEquals(CscPacketError.NO_DATA,
            (CyclingSpeedCadenceParser.parse(bytes(0)) as CscParseResult.Invalid).reason)
        assertEquals(CscPacketError.TRAILING_BYTES,
            (CyclingSpeedCadenceParser.parse(bytes(2, 1, 0, 0, 4, 9)) as CscParseResult.Invalid).reason)
    }

    @Test fun everyTruncatedPrefixIsRejected() {
        val valid = bytes(3, 4, 3, 2, 1, 6, 5, 8, 7, 10, 9)
        for (length in 0 until valid.size) {
            assertEquals(CscPacketError.TRUNCATED,
                (CyclingSpeedCadenceParser.parse(valid.copyOf(length)) as CscParseResult.Invalid).reason)
        }
    }

    @Test fun wheelRpmUsesCounterDeltasAndHandles64SecondTimeRollover() {
        val calc = WheelRpmCalculator()
        assertNull(calc.update(CscWheelRevolutionData(100, 65000), 1000))
        // (500 - 65000) & 0xffff = 1036 ticks; 2 turns = 118.61 rpm.
        assertEquals(118.61003861003861, calc.update(CscWheelRevolutionData(102, 500), 2000)!!.value, 0.0001)
        assertEquals(118.61003861003861, calc.update(CscWheelRevolutionData(102, 500), 2500)!!.value, 0.0001)
        assertNull(calc.update(CscWheelRevolutionData(1, 500), 3000))
    }
}
