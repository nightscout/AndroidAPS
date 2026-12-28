package app.aaps.pump.equil.ble

import app.aaps.core.interfaces.pump.ble.Advertisement
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.pump.ble.ManufacturerBlock
import app.aaps.pump.equil.manager.Utils
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.TransitionHandler
import kotlinx.datetime.toInstant

/** The pump's state from an Equil advertisement, in each form a real phone gave it. */
class EquilAdvertisementTest {

    private fun advertisement(vararg blocks: String) = Advertisement(
        device = DeviceId("AA:BB:CC:DD:EE:FF"), name = "Equil - A12345", rssi = -50, serviceUuids = listOf(GattAttributes.SERVICE),
        manufacturerData = blocks.associate { EquilAdvertisement.COMPANY_ID to Utils.hexStringToBytes(it) }, serviceData = emptyMap(),
        manufacturerBlocks = blocks.map { ManufacturerBlock(EquilAdvertisement.COMPANY_ID, Utils.hexStringToBytes(it)) }
    )

    /** A Pixel, 2026-12-11: two blocks of company 0x000D, the state and then the device info. */
    @Test
    fun androidGivesTheStateAsABlockOfItsOwn() {
        val status = EquilAdvertisement.statusOf(advertisement("1A0C0B17200050C3000000005F86040000000020", DEVICE_INFO))!!

        assertEquals("1A0C0B17200050C3000000005F86040000000020", Utils.bytesToHex(status))
        assertEquals(1631, EquilAdvertisement.historyIndex(status))
    }

    /** An iPhone, 2026-12-12: one block of 0x000D, the state followed by the device info. */
    @Test
    fun iosGivesTheStateAndTheDeviceInfoAsOneBlock() {
        val status = EquilAdvertisement.statusOf(advertisement("1A0C0C091E004AB600000000598704000000000C$DEVICE_INFO"))!!

        assertEquals("1A0C0C091E004AB600000000598704000000000C", Utils.bytesToHex(status))
        assertEquals(1881, EquilAdvertisement.historyIndex(status))
    }

    /** The first report of an iPhone scan, before the scan response: the state only. */
    @Test
    fun iosGivesTheStateOnlyBeforeTheScanResponse() {
        val status = EquilAdvertisement.statusOf(advertisement("1A0C0C091D324AB60000000059870400000000C2"))!!

        assertEquals("1A0C0C091D324AB60000000059870400000000C2", Utils.bytesToHex(status))
    }

    /** The scan response alone, as Android's map of blocks holds it: no state. */
    @Test
    fun theDeviceInfoAloneHasNoState() {
        assertNull(EquilAdvertisement.statusOf(advertisement(DEVICE_INFO)))
    }

    /** A Pixel, 2026-12-12 14:45:10 by the phone: the pump clock says 14:45:00. */
    @Test
    fun theStateHasThePumpClock() {
        val zone = TimeZoneContext.System.get("Europe/Prague")
        val status = Utils.hexStringToBytes("1A0C0C0E2D0045A8F8000000108004000000000A")

        assertEquals(LocalDateTime(2026, 12, 12, 14, 45, 0).toInstant(zone, TransitionHandler.USE_OFFSET_BEFORE).toEpochMilliseconds(), EquilAdvertisement.clockOf(status, zone))
    }

    /** No date, as an emulator that sends zeros: no clock. */
    @Test
    fun aStateWithoutADateHasNoClock() {
        assertNull(EquilAdvertisement.clockOf(ByteArray(EquilAdvertisement.STATUS_SIZE), TimeZone.UTC))
    }

    private companion object {

        const val DEVICE_INFO = "0A000B010B0D"
    }
}
