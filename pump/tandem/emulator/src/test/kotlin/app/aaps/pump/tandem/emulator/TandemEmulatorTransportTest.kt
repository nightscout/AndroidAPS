package app.aaps.pump.tandem.emulator

import app.aaps.core.interfaces.pump.emulator.EmulatorSpeed
import com.google.common.truth.Truth.assertThat
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.request.control.SetTempRateRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.TempRateRequest
import com.jwoglom.pumpx2.pump.messages.response.control.SetTempRateResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ApiVersionResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.PumpVersionResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.TimeSinceResetResponse
import com.jwoglom.pumpx2.pump.messages.response.qualifyingEvent.QualifyingEvent
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.concurrent.CopyOnWriteArrayList

class TandemEmulatorTransportTest {

    private lateinit var transport: TandemEmulatorTransport

    /** What the driver got, in order: a name, or the message. */
    private val received = CopyOnWriteArrayList<Any>()
    private var allowReconnect = true

    private val listener = object : TandemEmulatorTransport.Listener {
        override fun onInitialConnection() {
            received.add("initial")
        }

        override fun onConnected() {
            received.add("connected")
        }

        override fun onMessage(message: Message) {
            received.add(message)
        }

        override fun onQualifyingEvents(events: Set<QualifyingEvent>) {
            received.add(events)
        }

        override fun onDisconnected(status: String?): Boolean {
            received.add("disconnected")
            return allowReconnect
        }
    }

    @BeforeEach
    fun setUp() {
        transport = TandemEmulatorTransport().also { it.speed = EmulatorSpeed.FAST }
    }

    @Test
    fun `a connect calls back as pumpX2 does, with the answers of its own requests`() {
        transport.connect(listener)
        transport.awaitPendingCallbacks()

        assertThat(transport.isLinkUp()).isTrue()
        assertThat(received[0]).isEqualTo("initial")
        assertThat(received[1]).isEqualTo("connected")
        // pumpX2 test: 3.5 is a Mobi.
        val api = received[2] as ApiVersionResponse
        assertThat(api.majorVersion).isEqualTo(3)
        assertThat(api.minorVersion).isEqualTo(5)
        assertThat(received[3]).isInstanceOf(PumpVersionResponse::class.java)
        assertThat(received[4]).isInstanceOf(TimeSinceResetResponse::class.java)
    }

    @Test
    fun `the answer goes out before the events of the pump`() {
        transport.connect(listener)
        transport.awaitPendingCallbacks()
        received.clear()

        transport.send(SetTempRateRequest(30, 150))
        transport.awaitPendingCallbacks()

        assertThat(received.first()).isInstanceOf(SetTempRateResponse::class.java)
        assertThat(received.drop(1)).isNotEmpty()
        received.drop(1).forEach { assertThat(it).isInstanceOf(Set::class.java) }
    }

    @Test
    fun `a request with no link is lost`() {
        transport.send(SetTempRateRequest(30, 150))
        transport.awaitPendingCallbacks()
        assertThat(received).isEmpty()
        assertThat(transport.state().tempBasal).isNull()
    }

    @Test
    fun `a close calls nothing back, and what was queued for the old link is dropped`() {
        transport.connect(listener)
        transport.awaitPendingCallbacks()
        received.clear()

        transport.close()
        transport.send(TempRateRequest())
        transport.awaitPendingCallbacks()
        assertThat(received).isEmpty()
        assertThat(transport.isLinkUp()).isFalse()
    }

    @Test
    fun `a broken link comes back when the driver allows it`() {
        transport.connect(listener)
        transport.awaitPendingCallbacks()
        received.clear()

        transport.breakLink()
        transport.awaitPendingCallbacks()
        assertThat(received.take(2)).containsExactly("disconnected", "initial").inOrder()
        assertThat(transport.isLinkUp()).isTrue()
    }

    @Test
    fun `a broken link stays down when the driver does not allow it`() {
        allowReconnect = false
        transport.connect(listener)
        transport.awaitPendingCallbacks()
        received.clear()

        transport.breakLink()
        transport.awaitPendingCallbacks()
        assertThat(received).containsExactly("disconnected")
        assertThat(transport.isLinkUp()).isFalse()
    }

    @Test
    fun `out of range the link comes up only when the pump is back`() {
        transport.setOutOfRange(true)
        transport.connect(listener)
        transport.awaitPendingCallbacks()
        assertThat(transport.isLinkUp()).isFalse()

        transport.setOutOfRange(false)
        transport.awaitPendingCallbacks()
        assertThat(transport.isLinkUp()).isTrue()
        assertThat(received.first()).isEqualTo("initial")
    }
}
