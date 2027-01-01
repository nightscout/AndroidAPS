package info.nightscout.comboctl.base

import info.nightscout.comboctl.base.testUtils.TestBluetoothDevice
import info.nightscout.comboctl.base.testUtils.TestComboIO
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** The simulated device must end a receive after a disconnect, as the real one does. */
class TestBluetoothDeviceTest {

    private val comboIO = TestComboIO()
    private val device = TestBluetoothDevice(comboIO)

    /**
     * The packet receiver can start one more receive just after the device was disconnected. When that receive
     * waited for ever, `TransportLayer.IO.stop()` never ended, and the test ran into its time limit.
     */
    @Test
    fun aReceiveAfterTheDisconnectEnds() {
        device.connect(listOf(ConnectionMode.INSECURE))
        device.disconnect()

        assertTimeoutPreemptively(Duration.ofSeconds(10)) {
            assertFailsWith<CancellationException> { device.blockingReceive() }
        }
    }

    @Test
    fun theDeviceReceivesAgainAfterANewConnect() {
        device.connect(listOf(ConnectionMode.INSECURE))
        device.disconnect()
        device.connect(listOf(ConnectionMode.INSECURE))
        val packet = byteArrayListOfInts(1, 2, 3)
        runBlocking { comboIO.feedIncomingData(packet) }

        assertTimeoutPreemptively(Duration.ofSeconds(10)) {
            assertEquals(packet.toComboFrame(), device.blockingReceive())
        }
    }
}
