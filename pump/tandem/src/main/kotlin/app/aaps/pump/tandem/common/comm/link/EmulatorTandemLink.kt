package app.aaps.pump.tandem.common.comm.link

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

    override fun start() {
        transport.connect(object : TandemEmulatorTransport.Listener {
            override fun onInitialConnection() = listener.onInitialConnection()
            override fun onConnected() = listener.onConnected()
            override fun onMessage(message: Message) = listener.onMessage(message)
            override fun onQualifyingEvents(events: Set<QualifyingEvent>) = listener.onQualifyingEvents(events)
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
