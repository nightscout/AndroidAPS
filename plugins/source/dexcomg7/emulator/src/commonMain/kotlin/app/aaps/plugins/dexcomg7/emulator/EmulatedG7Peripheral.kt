package app.aaps.plugins.dexcomg7.emulator

import app.aaps.core.interfaces.concurrent.withLock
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
import app.aaps.plugins.dexcomg7.driver.gatt.G7CentralGattClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

/**
 * The radio of one emulated [sensor]: what the phone's Bluetooth finds, connects to and writes to. What the sensor
 * answers is in [G7SensorLink].
 *
 * The phone asks its user nothing for an emulated sensor: the bond is there at once.
 */
internal class EmulatedG7Peripheral(private val sensor: G7EmulatedSensor, private val sensors: G7EmulatedSensors) : EmulatedPeripheral {

    /** Both ends of one connection. */
    private class Connection(val radio: PeripheralLink, val sensorSide: G7SensorLink)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** The connection that is up, or the last one. Guarded by the lock of the sensors, as the sensor is. */
    private var connection: Connection? = null

    override val device: DeviceId = DeviceId(sensor.address)

    override val services: GattServices = GattServices(
        mapOf(
            G7CentralGattClient.AUTHENTICATION to setOf(CharacteristicProperty.READ, CharacteristicProperty.WRITE, CharacteristicProperty.INDICATE),
            G7CentralGattClient.EXTRA_DATA to setOf(CharacteristicProperty.WRITE_WITHOUT_RESPONSE, CharacteristicProperty.NOTIFY),
            G7CentralGattClient.CONTROL to setOf(CharacteristicProperty.WRITE, CharacteristicProperty.NOTIFY, CharacteristicProperty.INDICATE),
            G7CentralGattClient.BACKFILL to setOf(CharacteristicProperty.NOTIFY),
        )
    )

    override fun advertisement(): Advertisement? = sensors.lock.withLock { sensor.advertisement() }

    /** A sensor in use sleeps most of the time, so the phone waits here for its next reading. */
    override suspend fun onConnect(link: PeripheralLink): Boolean {
        while (true) {
            val connected = sensors.lock.withLock {
                sensor.connect(PhoneEnd(link))?.let { Connection(link, it) }?.also { connection = it }
            }
            if (connected != null) {
                scope.launch { endWhenDone(connected.sensorSide) }
                return true
            }
            delay(POLL)
        }
    }

    /** The sensor ends its link by its own time, or when it goes out of range. Nobody asks it then, so this does. */
    private suspend fun endWhenDone(sensorSide: G7SensorLink) {
        while (sensors.lock.withLock { sensorSide.isUp() }) delay(POLL)
    }

    /** What the sensor does on its end of [link], unless that has ended. */
    private fun onSensor(link: PeripheralLink, action: G7SensorLink.() -> Unit): BleResult<Unit> = sensors.lock.withLock {
        val sensorSide = connection?.takeIf { it.radio === link }?.sensorSide
        if (sensorSide?.isUp() != true) return BleResult.Failed(BleFailure(BleFailure.Kind.NO_LINK, message = "the sensor has closed the link"))
        sensorSide.action()
        BleResult.Ok(Unit)
    }

    override suspend fun onSubscribe(link: PeripheralLink, characteristic: CharacteristicId): BleResult<Unit> = onSensor(link) { traffic() }

    override suspend fun onUnsubscribe(link: PeripheralLink, characteristic: CharacteristicId): BleResult<Unit> = onSensor(link) { traffic() }

    override suspend fun onWrite(link: PeripheralLink, characteristic: CharacteristicId, data: ByteArray, type: WriteType): BleResult<Unit> = onSensor(link) {
        when (characteristic) {
            G7CentralGattClient.AUTHENTICATION -> writeAuthentication(data)
            G7CentralGattClient.EXTRA_DATA     -> writeExtraData(data)
            G7CentralGattClient.CONTROL        -> writeControl(data)
        }
    }

    /** Null without a link: a sensor bonds only on one. */
    override suspend fun onBond(): BleResult<Unit>? = sensors.lock.withLock {
        connection?.sensorSide?.takeIf { it.isUp() }?.let {
            it.bonded()
            BleResult.Ok(Unit)
        }
    }

    /** Android closes the link of a device whose bond is removed. */
    override fun onBondRemoved() = sensors.lock.withLock {
        sensor.removePhoneBond()
        connection?.sensorSide?.end(G7SensorLink.STATUS_CLOSED_BY_PHONE)
        Unit
    }

    override fun onDisconnect(link: PeripheralLink) = sensors.lock.withLock {
        connection?.takeIf { it.radio === link }?.sensorSide?.end(G7SensorLink.STATUS_CLOSED_BY_PHONE)
        Unit
    }

    /** The phone's end of [link], as the sensor sees it. */
    private inner class PhoneEnd(private val link: PeripheralLink) : G7LinkPhone {

        override fun onAuthentication(payload: ByteArray) = send(G7CentralGattClient.AUTHENTICATION, payload)
        override fun onExtraData(payload: ByteArray) = send(G7CentralGattClient.EXTRA_DATA, payload)
        override fun onControl(payload: ByteArray) = send(G7CentralGattClient.CONTROL, payload)
        override fun onBackfill(payload: ByteArray) = send(G7CentralGattClient.BACKFILL, payload)

        /** Lost when the phone has not turned the notifications of the characteristic on, as from a real sensor. */
        private fun send(characteristic: CharacteristicId, payload: ByteArray) {
            link.send(characteristic, payload)
        }

        /**
         * A real sensor confirms the request that makes it close the link, and closes it about 0.1 s later (seen when a
         * sensor refused a slot, see [G7EmulatedSensor.refusesSlot]).
         */
        override fun onEnd(status: Int) {
            scope.launch {
                delay(CLOSES_AFTER)
                link.drop(status)
            }
        }
    }

    private companion object {

        val POLL = 20.milliseconds
        val CLOSES_AFTER = 100.milliseconds
    }
}
