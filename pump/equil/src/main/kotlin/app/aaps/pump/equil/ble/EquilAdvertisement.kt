package app.aaps.pump.equil.ble

import app.aaps.core.interfaces.pump.ble.Advertisement
import app.aaps.core.interfaces.pump.ble.BleUuid
import app.aaps.pump.equil.manager.Utils

/**
 * What an Equil advertises, read from an [Advertisement] of the central (Bluetooth version 2).
 *
 * A real Equil 5.4 sends two manufacturer data blocks of company [COMPANY_ID]: its state ([STATUS_SIZE] bytes) in the
 * advertisement, and its device info (6 bytes) in the scan response. The platforms give them in two ways:
 * - Android: two blocks, the state first (a Pixel, 2026-12-11).
 * - iOS: one block, the state followed by the device info, 26 bytes. The first report of a scan comes before the scan
 *   response and holds the state only, 20 bytes (an iPhone, 2026-12-12).
 *
 * So the state is the first [STATUS_SIZE] bytes of the first block that is long enough.
 *
 * The state block holds what the version 1 driver reads at the raw record offsets 11 to 27 (`EquilManager.decodeData`):
 * the index in the block is the raw offset - 11. Byte 0 is the year - 2000, bytes 1 to 5 the pump clock (month, day,
 * hour, minute, second), so the block changes every second.
 */
object EquilAdvertisement {

    /** The service every Equil advertises. */
    val SERVICE: BleUuid = BleUuid.of(GattAttributes.SERVICE_RADIO)

    const val COMPANY_ID = 0x000D

    const val STATUS_SIZE = 20

    /** The state block, or null when the advertisement has none. */
    fun statusOf(advertisement: Advertisement): ByteArray? =
        advertisement.manufacturerBlocks.firstOrNull { it.companyId == COMPANY_ID && it.data.size >= STATUS_SIZE }?.data?.copyOf(STATUS_SIZE)

    /** The index of the newest record in the pump log, from a state block: raw offsets 23 and 24, low byte first. */
    fun historyIndex(status: ByteArray): Int = Utils.bytesToInt(status[13], status[12])
}
