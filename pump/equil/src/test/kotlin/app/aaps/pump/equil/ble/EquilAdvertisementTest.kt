package app.aaps.pump.equil.ble

import app.aaps.core.interfaces.pump.ble.Advertisement
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.pump.ble.ManufacturerBlock
import app.aaps.pump.equil.manager.Utils
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** The pump's state from an Equil advertisement, in each form a real phone gave it. */
class EquilAdvertisementTest {

    private fun advertisement(vararg blocks: String) = Advertisement(
        device = DeviceId("AA:BB:CC:DD:EE:FF"), name = "Equil - A12345", rssi = -50, serviceUuids = listOf(EquilAdvertisement.SERVICE),
        manufacturerData = blocks.associate { EquilAdvertisement.COMPANY_ID to Utils.hexStringToBytes(it) }, serviceData = emptyMap(),
        manufacturerBlocks = blocks.map { ManufacturerBlock(EquilAdvertisement.COMPANY_ID, Utils.hexStringToBytes(it)) }
    )

    /** A Pixel, 2026-12-11: two blocks of company 0x000D, the state and then the device info. */
    @Test
    fun androidGivesTheStateAsABlockOfItsOwn() {
        val status = EquilAdvertisement.statusOf(advertisement("1A0C0B17200050C3000000005F86040000000020", DEVICE_INFO))!!

        assertThat(Utils.bytesToHex(status)).isEqualTo("1A0C0B17200050C3000000005F86040000000020")
        assertThat(EquilAdvertisement.historyIndex(status)).isEqualTo(1631)
    }

    /** An iPhone, 2026-12-12: one block of 0x000D, the state followed by the device info. */
    @Test
    fun iosGivesTheStateAndTheDeviceInfoAsOneBlock() {
        val status = EquilAdvertisement.statusOf(advertisement("1A0C0C091E004AB600000000598704000000000C$DEVICE_INFO"))!!

        assertThat(Utils.bytesToHex(status)).isEqualTo("1A0C0C091E004AB600000000598704000000000C")
        assertThat(EquilAdvertisement.historyIndex(status)).isEqualTo(1881)
    }

    /** The first report of an iPhone scan, before the scan response: the state only. */
    @Test
    fun iosGivesTheStateOnlyBeforeTheScanResponse() {
        val status = EquilAdvertisement.statusOf(advertisement("1A0C0C091D324AB60000000059870400000000C2"))!!

        assertThat(Utils.bytesToHex(status)).isEqualTo("1A0C0C091D324AB60000000059870400000000C2")
    }

    /** The scan response alone, as Android's map of blocks holds it: no state. */
    @Test
    fun theDeviceInfoAloneHasNoState() {
        assertThat(EquilAdvertisement.statusOf(advertisement(DEVICE_INFO))).isNull()
    }

    private companion object {

        const val DEVICE_INFO = "0A000B010B0D"
    }
}
