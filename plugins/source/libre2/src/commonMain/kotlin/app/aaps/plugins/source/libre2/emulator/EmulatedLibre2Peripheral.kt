package app.aaps.plugins.source.libre2.emulator

import app.aaps.core.interfaces.pump.ble.Advertisement
import app.aaps.core.interfaces.pump.ble.BleFailure
import app.aaps.core.interfaces.pump.ble.BleResult
import app.aaps.core.interfaces.pump.ble.CharacteristicId
import app.aaps.core.interfaces.pump.ble.CharacteristicProperty
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.pump.ble.EmulatedPeripheral
import app.aaps.core.interfaces.pump.ble.GattServices
import app.aaps.core.interfaces.pump.ble.PeripheralLink
import app.aaps.core.interfaces.pump.ble.WriteType
import app.aaps.plugins.source.libre2.ble.Libre2FrameParts
import app.aaps.plugins.source.libre2.ble.Libre2SensorLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.milliseconds

/**
 * The radio of one emulated sensor: what the phone's Bluetooth connects to and writes to. The sensor itself is in
 * [Libre2Emulator]. The real `Libre2SensorLink` talks to it, over an emulated central.
 *
 * It takes a link while the sensor is near, checks the unlock, and sends each minute's frame in the three parts of a
 * real one.
 */
internal class EmulatedLibre2Peripheral(
    private val emulator: Libre2Emulator,
    private val uid: ByteArray,
    address: String,
    private val scope: CoroutineScope
) : EmulatedPeripheral {

    override val device: DeviceId = DeviceId(address)

    override val services: GattServices = GattServices(
        mapOf(
            Libre2SensorLink.LOGIN to setOf(CharacteristicProperty.WRITE, CharacteristicProperty.NOTIFY),
            Libre2SensorLink.DATA to setOf(CharacteristicProperty.NOTIFY)
        )
    )

    /** The link that is unlocked. Another one gets no frames. */
    @Volatile private var unlocked: PeripheralLink? = null

    /** The last minute it sent. A new link does not get it again. */
    @Volatile private var lastMinute = -1

    /** The driver does not scan: the NFC pairing gives the address. */
    override fun advertisement(): Advertisement? = null

    /** The background connect of the phone waits here until the sensor is near. */
    override suspend fun onConnect(link: PeripheralLink): Boolean {
        while (!emulator.reachable(uid)) delay(POLL)
        return true
    }

    override suspend fun onWrite(link: PeripheralLink, characteristic: CharacteristicId, data: ByteArray, type: WriteType): BleResult<Unit> {
        val unlock = EmulatedLibre2Format.readUnlock(data)
        if (characteristic != Libre2SensorLink.LOGIN || unlock == null || !emulator.unlock(uid, unlock.first, unlock.second))
            return BleResult.Failed(BleFailure(BleFailure.Kind.REFUSED, STATUS_REFUSED, "the sensor does not take the unlock"))
        unlocked = link
        return BleResult.Ok(Unit)
    }

    override suspend fun onSubscribe(link: PeripheralLink, characteristic: CharacteristicId): BleResult<Unit> {
        if (characteristic == Libre2SensorLink.DATA && link === unlocked) scope.launch { sendFrames(link) }
        return BleResult.Ok(Unit)
    }

    private suspend fun sendFrames(link: PeripheralLink) {
        while (true) {
            // Also before the first one: the subscription must be there.
            delay(POLL)
            if (!link.isUp) return
            if (!emulator.reachable(uid) || emulator.linkBroken()) return link.drop(STATUS_LINK_TIMEOUT)
            val frame = emulator.nextFrame(uid, lastMinute) ?: continue
            lastMinute = frame.minute
            val bytes = frame.bytes ?: continue
            val second = Libre2FrameParts.FIRST_SIZE
            val last = second + Libre2FrameParts.SECOND_SIZE
            link.send(Libre2SensorLink.DATA, bytes.copyOfRange(0, second))
            link.send(Libre2SensorLink.DATA, bytes.copyOfRange(second, last))
            link.send(Libre2SensorLink.DATA, bytes.copyOfRange(last, bytes.size))
        }
    }

    private companion object {

        val POLL = 500.milliseconds

        /** GATT_CONN_TIMEOUT: what Android gives when a device goes out of range. */
        const val STATUS_LINK_TIMEOUT = 8

        /** GATT_WRITE_NOT_PERMITTED. UNVERIFIED: which code a real sensor gives is not known. The driver takes each one. */
        const val STATUS_REFUSED = 3
    }
}
