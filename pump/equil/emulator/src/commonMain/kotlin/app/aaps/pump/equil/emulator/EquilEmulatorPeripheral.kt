package app.aaps.pump.equil.emulator

import app.aaps.core.interfaces.pump.ble.Advertisement
import app.aaps.core.interfaces.pump.ble.BleFailure
import app.aaps.core.interfaces.pump.ble.BleResult
import app.aaps.core.interfaces.pump.ble.BleUuid
import app.aaps.core.interfaces.pump.ble.CharacteristicId
import app.aaps.core.interfaces.pump.ble.CharacteristicProperty
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.pump.ble.EmulatedPeripheral
import app.aaps.core.interfaces.pump.ble.GattServices
import app.aaps.core.interfaces.pump.ble.ManufacturerBlock
import app.aaps.core.interfaces.pump.ble.PeripheralLink
import app.aaps.core.interfaces.pump.ble.WriteType
import app.aaps.core.interfaces.pump.emulator.PumpEmulatorControl
import kotlin.concurrent.Volatile

/**
 * The Bluetooth version 2 front of the emulated Equil: an [EmulatedPeripheral] that `EmulatedBleCentral` finds and
 * connects to. The pump itself is [pumpSide].
 *
 * The pump has one characteristic, f001: the driver is told on it with notifications and writes on it.
 */
class EquilEmulatorPeripheral(
    val pumpSide: EquilPumpSide
) : EmulatedPeripheral, PumpEmulatorControl by pumpSide {

    /** What the emulated pump holds, for a test. */
    val pumpState: EquilPumpState get() = pumpSide.pumpState

    override val device: DeviceId = DeviceId(EquilPumpSide.ADDRESS)

    override val services: GattServices = GattServices(
        mapOf(
            // The properties of f001 on a real Equil 5.4 (2026-12-12). The driver writes without response, as the
            // version 1 driver did.
            UART to setOf(
                CharacteristicProperty.READ, CharacteristicProperty.WRITE, CharacteristicProperty.WRITE_WITHOUT_RESPONSE, CharacteristicProperty.NOTIFY
            )
        )
    )

    /** The link that is up now and its number at the pump side. A late end of an older link must not end it. */
    @Volatile private var current: Pair<PeripheralLink, Int>? = null

    /**
     * The pump advertises its name, its service and two manufacturer data blocks of company [EquilPumpSide.COMPANY_ID]:
     * its state ([EquilPumpSide.statusBlock]) and its device info ([EquilPumpSide.deviceInfoBlock]), as a real Equil 5.4
     * (2026-12-11). [Advertisement.manufacturerData] holds one block per company and gets the device info, as Android's
     * central gives it, so a driver that reads the state there gets the wrong block, as on a real phone. Nothing while
     * it is out of range. UNVERIFIED: whether a real Equil advertises while a link is up; the version 1 emulator did.
     */
    override fun advertisement(): Advertisement? {
        if (pumpSide.outOfRange) return null
        val deviceInfo = pumpSide.deviceInfoBlock()
        return Advertisement(
            device,
            name = pumpSide.advertisedName(),
            rssi = RSSI,
            serviceUuids = listOf(SERVICE),
            manufacturerData = mapOf(EquilPumpSide.COMPANY_ID to deviceInfo),
            serviceData = emptyMap(),
            manufacturerBlocks = listOf(
                ManufacturerBlock(EquilPumpSide.COMPANY_ID, pumpSide.statusBlock()),
                ManufacturerBlock(EquilPumpSide.COMPANY_ID, deviceInfo)
            )
        )
    }

    override suspend fun onConnect(link: PeripheralLink): Boolean {
        val number = pumpSide.linkUp(send = { link.send(UART, it) }, drop = { link.drop() }) ?: return false
        current = link to number
        return true
    }

    override suspend fun onSubscribe(link: PeripheralLink, characteristic: CharacteristicId): BleResult<Unit> =
        if (characteristic != UART) BleResult.Failed(BleFailure(BleFailure.Kind.NOT_SUPPORTED, message = "the pump sends on $UART only"))
        else BleResult.Ok(Unit)

    override suspend fun onWrite(link: PeripheralLink, characteristic: CharacteristicId, data: ByteArray, type: WriteType): BleResult<Unit> {
        if (characteristic != UART) return BleResult.Failed(BleFailure(BleFailure.Kind.NOT_SUPPORTED, message = "the pump is written on $UART only"))
        if (current?.first === link) pumpSide.received(data)
        return BleResult.Ok(Unit)
    }

    override fun onDisconnect(link: PeripheralLink) {
        val up = current ?: return
        if (up.first !== link) return
        current = null
        pumpSide.linkDown(up.second)
    }

    companion object {

        /** The pump's service, as the driver's `GattAttributes.SERVICE` (`GattAttributesTest` checks both are the same). */
        val SERVICE: BleUuid = BleUuid.of("0000f000-0000-1000-8000-00805f9b34fb")

        /** The pump sends and is written on it, as the driver's `GattAttributes.UART`. */
        val UART = CharacteristicId(SERVICE, BleUuid.of("0000f001-0000-1000-8000-00805f9b34fb"))

        private const val RSSI = -50
    }
}
