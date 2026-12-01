package app.aaps.pump.danars.emulator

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

/**
 * The version 2 Bluetooth front of the emulated Dana RS: an [EmulatedPeripheral] that `EmulatedBleCentral` finds and
 * connects to. The pump itself is [pumpSide], which [EmulatorBleTransport] (version 1) shares.
 *
 * The pump has one notify characteristic, on which it sends, and one it is written on, without response.
 */
class DanaRsEmulatorPeripheral(
    val pumpSide: DanaRsPumpSide
) : EmulatedPeripheral, PumpEmulatorControl by pumpSide {

    override val device: DeviceId = DeviceId(ADDRESS)

    override val services: GattServices = GattServices(
        mapOf(
            NOTIFY to setOf(CharacteristicProperty.NOTIFY),
            WRITE to setOf(CharacteristicProperty.WRITE_WITHOUT_RESPONSE)
        )
    )

    /** The link that is up now. A late end of an older link must not end it. */
    @Volatile private var current: PeripheralLink? = null

    /** The pump advertises its name, as a real Dana does. Nothing while it is out of range. */
    override fun advertisement(): Advertisement? =
        if (pumpSide.outOfRange) null
        else Advertisement(device, name = pumpSide.nameForScan(), rssi = RSSI, serviceUuids = emptyList(), manufacturerData = emptyMap(), serviceData = emptyMap())

    override suspend fun onConnect(link: PeripheralLink): Boolean {
        if (!pumpSide.linkUp(send = { link.send(NOTIFY, it) }, drop = { link.drop() })) return false
        current = link
        return true
    }

    override suspend fun onWrite(link: PeripheralLink, characteristic: CharacteristicId, data: ByteArray, type: WriteType): BleResult<Unit> {
        if (characteristic != WRITE) return BleResult.Failed(BleFailure(BleFailure.Kind.NOT_SUPPORTED, message = "the pump is written on $WRITE only"))
        pumpSide.received(data)
        return BleResult.Ok(Unit)
    }

    override fun onDisconnect(link: PeripheralLink) {
        if (link !== current) return
        current = null
        pumpSide.linkDown()
    }

    companion object {

        /** The address the emulated pump has, the same on both fronts. */
        const val ADDRESS = "00:00:00:00:00:00"

        /** UNVERIFIED: the service of a real Dana RS was not looked up; its two characteristics are fff1 and fff2. */
        val SERVICE: BleUuid = BleUuid.of("fff0")

        /** The pump sends on it (the driver's `UART_READ`). */
        val NOTIFY = CharacteristicId(SERVICE, BleUuid.of("fff1"))

        /** The pump is written on it (the driver's `UART_WRITE`). */
        val WRITE = CharacteristicId(SERVICE, BleUuid.of("fff2"))

        private const val RSSI = -50
    }
}
