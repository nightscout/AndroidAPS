package app.aaps.pump.medtrum.emulator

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
import kotlin.concurrent.Volatile

/**
 * The radio of the emulated Medtrum base: an [EmulatedPeripheral] that `EmulatedBleCentral` finds and connects to. The
 * base and its patch are [pumpSide].
 *
 * The base answers on the characteristic it is written on ([WRITE]), and sends its notifications on [READ].
 */
class MedtrumEmulatorPeripheral(val pumpSide: MedtrumPumpSide) : EmulatedPeripheral, PumpEmulatorControl by pumpSide {

    override val device: DeviceId = DeviceId(MedtrumPumpSide.ADDRESS)

    override val services: GattServices = GattServices(
        mapOf(
            READ to setOf(CharacteristicProperty.NOTIFY),
            WRITE to setOf(CharacteristicProperty.WRITE, CharacteristicProperty.INDICATE)
        )
    )

    /** The link that is up now and its number at the pump side. */
    @Volatile private var current: Pair<PeripheralLink, Int>? = null

    /**
     * The base advertises the name "MT" and its serial number. Nothing while it is out of range. UNVERIFIED: that it does
     * not advertise while a link is up, and that it advertises no service. Nobody looked at the services of a real one.
     */
    override fun advertisement(): Advertisement? {
        if (pumpSide.outOfRange || pumpSide.linkIsUp) return null
        return Advertisement(
            device,
            name = NAME,
            rssi = RSSI,
            serviceUuids = emptyList(),
            manufacturerData = mapOf(COMPANY_ID to pumpSide.manufacturerData()),
            serviceData = emptyMap()
        )
    }

    override suspend fun onConnect(link: PeripheralLink): Boolean {
        val number = pumpSide.linkUp(send = { isAnswer, data -> link.send(if (isAnswer) WRITE else READ, data) }, drop = { link.drop() }) ?: return false
        current = link to number
        return true
    }

    override suspend fun onSubscribe(link: PeripheralLink, characteristic: CharacteristicId): BleResult<Unit> =
        if (characteristic == READ || characteristic == WRITE) BleResult.Ok(Unit)
        else BleResult.Failed(BleFailure(BleFailure.Kind.NOT_SUPPORTED, message = "the base does not send on $characteristic"))

    override suspend fun onWrite(link: PeripheralLink, characteristic: CharacteristicId, data: ByteArray, type: WriteType): BleResult<Unit> {
        if (characteristic != WRITE) return BleResult.Failed(BleFailure(BleFailure.Kind.NOT_SUPPORTED, message = "the base is written on $WRITE only"))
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

        const val NAME = "MT"

        /** The company id under which the base advertises its serial number. */
        const val COMPANY_ID = 18305

        val SERVICE: BleUuid = BleUuid.of("669a9001-0008-968f-e311-6050405558b3")
        val READ = CharacteristicId(SERVICE, BleUuid.of("669a9120-0008-968f-e311-6050405558b3"))
        val WRITE = CharacteristicId(SERVICE, BleUuid.of("669a9101-0008-968f-e311-6050405558b3"))

        private const val RSSI = -50
    }
}
