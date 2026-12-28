package com.isaac.ridelab.ble.ftms

import com.isaac.ridelab.ble.BleUuids
import com.isaac.ridelab.ble.control.*
import com.isaac.ridelab.ble.fec.FecProtocol
import com.isaac.ridelab.ble.fec.ThinkRiderX2MaxProfile
import com.isaac.ridelab.ble.fec.TrainerErgProfile
import com.isaac.ridelab.data.model.GattCharacteristicInfo
import com.isaac.ridelab.data.model.GattServiceInfo
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class TrainerErgAdapterTest {
    private fun ch(uuid: UUID, props: Int, cccd: Boolean = false) = GattCharacteristicInfo(
        uuid, props, if (cccd) listOf(FecProtocol.CCCD) else emptyList()
    )
    private val fec = GattServiceInfo(FecProtocol.SERVICE, 0, listOf(
        ch(FecProtocol.NOTIFY, 0x10, true), ch(FecProtocol.WRITE, 0x0c)
    ))
    private val ftms = GattServiceInfo(BleUuids.FITNESS_MACHINE, 0, listOf(
        ch(FtmsControlProtocol.FEATURE, 0x02), ch(FtmsControlProtocol.POWER_RANGE, 0x02),
        ch(FtmsConstants.INDOOR_BIKE_DATA, 0x10, true),
        ch(FtmsControlProtocol.CONTROL_POINT, 0x28, true), ch(FtmsControlProtocol.STATUS, 0x10, true)
    ))
    private val feature = byteArrayOf(0, 0x40, 0, 0, 8, 0, 0, 0)
    private val range = byteArrayOf(25, 0, 0xdc.toByte(), 5, 5, 0)

    @Test fun unknownTrainerFallsBackToDefaultAdapter() {
        val result = TrainerErgAdapters.select(
            "Some trainer", "AA:BB", listOf(fec), null, null
        )
        assertEquals(TrainerErgAdapter.DEFAULT_ID, result.adapterId)
        assertEquals(TrainerErgProfile(50, 200), result.powerRange)
        assertEquals(LimitSource.CONSERVATIVE, result.limitSource)
        // A complete FE-C layout is sufficient for ERG without knowing the brand.
        assertTrue(result.automaticErg)
    }

    @Test fun verifiedX2NameSelectsModelAdapter() {
        val result = TrainerErgAdapters.select(
            "Think X211-0013186", "AA:BB", listOf(fec), null, null
        )
        assertEquals("thinkrider.x2max", result.adapterId)
        assertEquals(ThinkRiderX2MaxProfile, result.powerRange)
        assertEquals(LimitSource.VERIFIED_PROFILE, result.limitSource)
        assertTrue(result.automaticErg)
    }

    @Test fun modelOverrideDoesNotBorrowVerifiedProfileForFtms() {
        val result = TrainerErgAdapters.select(
            "ThinkRider X2 MAX", "AA:BB", listOf(ftms), feature, range
        )
        assertEquals(ControlProtocol.FTMS, result.protocol)
        assertEquals(TrainerErgAdapter.DEFAULT_ID, result.adapterId)
        assertEquals(TrainerErgProfile(25, 1500, 5), result.powerRange)
        // The FTMS contract itself is valid here, so automatic workouts are allowed generically.
        assertTrue(result.automaticErg)
    }

    @Test fun firstApplicableAdapterWinsAndNullFallsThrough() {
        val decline = object : TrainerErgAdapter {
            override val id = "test.decline"
            override fun adapt(context: TrainerErgContext): TrainerCapabilities? = null
        }
        val garminLike = object : TrainerErgAdapter {
            override val id = "test.brand.model"
            override fun adapt(context: TrainerErgContext): TrainerCapabilities? {
                if (!context.identity.name.orEmpty().contains("TEST-MODEL")) return null
                if (context.defaultCapabilities.protocol != ControlProtocol.FTMS) return null
                return context.defaultCapabilities.copy(
                    powerRange = TrainerErgProfile(20, 1200, 1),
                    limitSource = LimitSource.VERIFIED_PROFILE,
                    automaticErg = true,
                )
            }
        }
        val result = TrainerErgAdapters.select(
            "Garmin TEST-MODEL", "AA:BB", listOf(ftms), feature, range,
            adapters = listOf(decline, garminLike),
        )
        assertEquals("test.brand.model", result.adapterId)
        assertEquals(TrainerErgProfile(20, 1200, 1), result.powerRange)
        assertTrue(result.automaticErg)
    }
}

class DefaultErgCapabilityTest {
    private fun ch(uuid: UUID, props: Int, cccd: Boolean = false) = GattCharacteristicInfo(
        uuid, props, if (cccd) listOf(FecProtocol.CCCD) else emptyList()
    )
    private val fec = GattServiceInfo(FecProtocol.SERVICE, 0, listOf(
        ch(FecProtocol.NOTIFY, 0x10, true), ch(FecProtocol.WRITE, 0x0c)
    ))
    private val ftms = GattServiceInfo(BleUuids.FITNESS_MACHINE, 0, listOf(
        ch(FtmsControlProtocol.FEATURE, 0x02), ch(FtmsControlProtocol.POWER_RANGE, 0x02),
        ch(FtmsConstants.INDOOR_BIKE_DATA, 0x10, true),
        ch(FtmsControlProtocol.CONTROL_POINT, 0x28, true), ch(FtmsControlProtocol.STATUS, 0x10, true)
    ))
    private val feature = byteArrayOf(0, 0x40, 0, 0, 8, 0, 0, 0)
    private val range = byteArrayOf(25, 0, 0xdc.toByte(), 5, 5, 0)

    @Test fun standardFtmsErgCapabilityAllowsAutomaticForAnyModel() {
        for (name in listOf("Some trainer", "T2 40205", "ThinkRider X2 MAX", null)) {
            val result = TrainerErgAdapters.select(name, "AA:BB", listOf(ftms), feature, range)
            assertEquals(ControlProtocol.FTMS, result.protocol)
            assertEquals(TrainerErgAdapter.DEFAULT_ID, result.adapterId)
            assertEquals(TrainerErgProfile(25, 1500, 5), result.powerRange)
            assertEquals(LimitSource.DEVICE_REPORTED, result.limitSource)
            assertTrue(result.automaticErg)
            assertNull(result.issue)
        }
    }

    @Test fun ftmsWithoutPowerTargetFeatureIsNotForcedSupported() {
        val noTarget = feature.copyOf().also { it[4] = 0 }
        val result = TrainerErgAdapters.select("Any trainer", "AA:BB", listOf(ftms), noTarget, range)
        assertEquals(ControlProtocol.NONE, result.protocol)
        assertEquals(ControlIssue.UNSUPPORTED, result.issue)
        assertFalse(result.automaticErg)
        assertEquals(TrainerErgAdapter.DEFAULT_ID, result.adapterId)
    }

    @Test fun completeFecLayoutAllowsAutomaticWithinConservativeRange() {
        val result = TrainerErgAdapters.select("Unknown FE-C trainer", "AA:BB", listOf(fec), null, null)
        assertEquals(ControlProtocol.FEC, result.protocol)
        assertEquals(TrainerErgProfile(50, 200), result.powerRange)
        assertEquals(LimitSource.CONSERVATIVE, result.limitSource)
        assertEquals(TrainerErgAdapter.DEFAULT_ID, result.adapterId)
        assertTrue(result.automaticErg)
    }

    @Test fun incompleteFecLayoutNeverEnablesControl() {
        val missingCccd = GattServiceInfo(FecProtocol.SERVICE, 0, listOf(
            ch(FecProtocol.NOTIFY, 0x10, false), ch(FecProtocol.WRITE, 0x0c)
        ))
        val result = TrainerErgAdapters.select("Unknown trainer", "AA:BB", listOf(missingCccd), null, null)
        assertEquals(ControlProtocol.NONE, result.protocol)
        assertFalse(result.automaticErg)
    }
}
