package app.aaps.plugins.dexcomg7.driver.gatt

import app.aaps.core.interfaces.pump.ble.Advertisement
import app.aaps.core.interfaces.pump.ble.BleResult
import app.aaps.core.interfaces.pump.ble.CharacteristicId
import app.aaps.core.interfaces.pump.ble.CharacteristicProperty
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.interfaces.pump.ble.EmulatedPeripheral
import app.aaps.core.interfaces.pump.ble.GattServices
import app.aaps.core.interfaces.pump.ble.PeripheralLink
import app.aaps.core.interfaces.pump.ble.WriteType
import app.aaps.plugins.dexcomg7.driver.gatt.G7CentralGattClient.Companion.AUTHENTICATION
import app.aaps.plugins.dexcomg7.driver.oem.DeviceProfileRegistry
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/** A stopped session interrupts the driver's thread. That must not leave a link open: the sensor allows only one. */
class G7CentralGattClientInterruptTest {

    private val linked = CountDownLatch(1)
    private val ended = CountDownLatch(1)
    private val sensor = object : EmulatedPeripheral {
        val link = AtomicReference<PeripheralLink>()
        override val device = DeviceId("AA:BB:CC:DD:EE:01")
        override val services = GattServices(mapOf(AUTHENTICATION to setOf(CharacteristicProperty.WRITE, CharacteristicProperty.INDICATE)))
        override fun advertisement(): Advertisement? = null
        override suspend fun onConnect(link: PeripheralLink) = true.also { this.link.set(link) }

        /** Never ends, so the connect is interrupted with its link open. */
        override suspend fun onSubscribe(link: PeripheralLink, characteristic: CharacteristicId): BleResult<Unit>? = null.also { linked.countDown() }
        override suspend fun onWrite(link: PeripheralLink, characteristic: CharacteristicId, data: ByteArray, type: WriteType): BleResult<Unit>? = null
        override fun onDisconnect(link: PeripheralLink) = ended.countDown()
    }

    @Test
    fun `an interrupted connect leaves no link open`() {
        val client = G7CentralGattClient(EmulatedBleCentral().apply { add(sensor) }, DeviceProfileRegistry.GenericFallback, pause = {})
        val driver = thread { val _ = runCatching { client.connect(sensor.device.value, autoConnect = false) } }
        assertThat(linked.await(5, TimeUnit.SECONDS)).isTrue()

        driver.interrupt()

        assertThat(ended.await(5, TimeUnit.SECONDS)).isTrue()
        assertThat(sensor.link.get().isUp).isFalse()
        assertThat(client.isConnected()).isFalse()
        driver.join(5_000)
        assertThat(driver.isAlive).isFalse()
    }
}
