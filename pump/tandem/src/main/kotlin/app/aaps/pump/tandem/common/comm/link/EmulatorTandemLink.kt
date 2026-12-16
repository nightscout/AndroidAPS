package app.aaps.pump.tandem.common.comm.link

import android.os.Handler
import android.os.Looper
import app.aaps.pump.tandem.emulator.TandemEmulatorTransport
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.response.qualifyingEvent.QualifyingEvent

/**
 * The link to the emulated pump of `:pump:tandem:emulator`, in place of [PumpX2TandemLink]. It only passes calls on:
 * the driver is the same with both.
 */
class EmulatorTandemLink(
    private val transport: TandemEmulatorTransport,
    private val listener: TandemLinkListener
) : TandemLink {

    /**
     * The real link gets the pump's messages from pumpX2's Bluetooth handler on the main thread, and the driver relies on
     * it (`TandemUICommunication.onReceiveMessage` sets LiveData values). The emulator sends from its own thread, so its
     * messages and events are handed over on the main thread too, in the same order. Before, every history read lost
     * its first answer ("Cannot invoke setValue on a background thread") and ended after 30 s (emulator fault E2).
     */
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun start() {
        transport.connect(object : TandemEmulatorTransport.Listener {
            override fun onInitialConnection() = listener.onInitialConnection()
            override fun onConnected() = listener.onConnected()
            override fun onMessage(message: Message) {
                mainHandler.post { listener.onMessage(message) }
            }

            override fun onQualifyingEvents(events: Set<QualifyingEvent>) {
                mainHandler.post { listener.onQualifyingEvents(events) }
            }

            override fun onDisconnected(status: String?): Boolean = listener.onDisconnected(status)
        })
    }

    /** As [PumpX2TandemLink.awaitReady]: waits up to 10 s for the link. */
    override fun awaitReady(): Boolean {
        repeat(READY_CHECKS) {
            if (transport.isLinkUp()) return true
            Thread.sleep(READY_CHECK_MS)
        }
        return transport.isLinkUp()
    }

    override fun isLinkUp(): Boolean = transport.isLinkUp()

    override fun send(request: Message) = transport.send(request)

    override fun close() = transport.close()

    private companion object {

        const val READY_CHECKS = 10
        const val READY_CHECK_MS = 1000L
    }
}

/** Makes the links to the emulated pump. [transport] is where a test reaches the pump's test hooks. */
class EmulatorTandemLinkFactory(val transport: TandemEmulatorTransport) : TandemLinkFactory {

    override fun create(address: String, listener: TandemLinkListener): TandemLink = EmulatorTandemLink(transport, listener)
}
