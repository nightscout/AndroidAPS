package app.aaps.pump.diaconn.emulator

import app.aaps.core.interfaces.pump.ble.Advertisement
import app.aaps.core.interfaces.pump.ble.BleFailure
import app.aaps.core.interfaces.pump.ble.BleResult
import app.aaps.core.interfaces.pump.ble.BleUuid
import app.aaps.core.interfaces.pump.ble.CharacteristicId
import app.aaps.core.interfaces.pump.ble.CharacteristicProperty
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.pump.ble.EmulatedPeripheral
import app.aaps.core.interfaces.pump.ble.GattServices
import app.aaps.core.interfaces.pump.ble.PeripheralLink
import app.aaps.core.interfaces.pump.ble.WriteType
import app.aaps.core.interfaces.pump.emulator.PumpEmulatorControl
import kotlinx.coroutines.delay
import kotlin.concurrent.Volatile

/**
 * The Bluetooth front of the emulated Diaconn G8: an [EmulatedPeripheral] that `EmulatedBleCentral` finds and connects
 * to. The pump itself is [pumpSide].
 *
 * The pump sends on one characteristic, with notifications, and is written on another, one 20-byte request each.
 */
class DiaconnEmulatorPeripheral(
    val pumpSide: DiaconnPumpSide
) : EmulatedPeripheral, PumpEmulatorControl by pumpSide {

    /** What the emulated pump holds, for a test. */
    val pumpState: DiaconnPumpState get() = pumpSide.pumpState

    override val device: DeviceId = DeviceId(DiaconnPumpSide.ADDRESS)

    override val services: GattServices = GattServices(
        mapOf(
            // UNVERIFIED: whether a real G8 offers indications on it too. The driver turns on notifications.
            NOTIFY to setOf(CharacteristicProperty.NOTIFY),
            // As the version 1 driver set up its own write characteristic: with and without response.
            WRITE to setOf(CharacteristicProperty.WRITE, CharacteristicProperty.WRITE_WITHOUT_RESPONSE)
        )
    )

    /** The link that is up now and its number at the pump side. A late end of an older link must not end it. */
    @Volatile private var current: Pair<PeripheralLink, Int>? = null

    /**
     * The pump advertises its name and its service: the version 1 driver found a real G8 by a scan for that service.
     * Nothing while it is out of range, and nothing while a link is up: a real G8 (firmware 2.50) left connected after
     * its unpair was not found by the pairing wizard's scan until the phone's Bluetooth went off (2026-12-11).
     */
    override fun advertisement(): Advertisement? =
        if (pumpSide.outOfRange || current != null) null
        else Advertisement(device, name = pumpSide.deviceName, rssi = RSSI, serviceUuids = listOf(SERVICE), manufacturerData = emptyMap(), serviceData = emptyMap())

    /** The link comes up a moment after the connect, as on the version 1 front. Out of range: it never does. */
    override suspend fun onConnect(link: PeripheralLink): Boolean {
        delay(DiaconnPumpSide.connectMs(pumpSide.speed))
        val number = pumpSide.linkUp(send = { link.send(NOTIFY, it) }, drop = { link.drop() }) ?: return false
        current = link to number
        return true
    }

    override suspend fun onSubscribe(link: PeripheralLink, characteristic: CharacteristicId): BleResult<Unit> {
        if (characteristic != NOTIFY) return BleResult.Failed(BleFailure(BleFailure.Kind.NOT_SUPPORTED, message = "the pump sends on $NOTIFY only"))
        if (current?.first === link) pumpSide.notificationsOn()
        return BleResult.Ok(Unit)
    }

    override suspend fun onWrite(link: PeripheralLink, characteristic: CharacteristicId, data: ByteArray, type: WriteType): BleResult<Unit> {
        if (characteristic != WRITE) return BleResult.Failed(BleFailure(BleFailure.Kind.NOT_SUPPORTED, message = "the pump is written on $WRITE only"))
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

        /** The pump's service, as the driver scans for it. */
        val SERVICE: BleUuid = BleUuid.of("6e400001-b5a3-f393-e0a9-e50e24dcca9e")

        /** The pump sends on it. */
        val NOTIFY = CharacteristicId(SERVICE, BleUuid.of("6e400003-b5a3-f393-e0a9-e50e24dcca9e"))

        /** The pump is written on it. */
        val WRITE = CharacteristicId(SERVICE, BleUuid.of("6e400002-b5a3-f393-e0a9-e50e24dcca9e"))

        private const val RSSI = -50
    }
}
