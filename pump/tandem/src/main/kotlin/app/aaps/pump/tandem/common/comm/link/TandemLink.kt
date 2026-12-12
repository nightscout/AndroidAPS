package app.aaps.pump.tandem.common.comm.link

import com.jwoglom.pumpx2.pump.TandemError
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.response.qualifyingEvent.QualifyingEvent

/**
 * The link to one Tandem pump: it finds the pump, connects, sends requests and hands back what the pump sends.
 *
 * The driver logic (the connect loop, the handshake, waiting for an answer, timeouts) is in
 * `TandemPumpCommunicationManager` and does not know which link it has. The real link is pumpX2 over Bluetooth
 * ([PumpX2TandemLink]). The emulated pump of `:pump:tandem:emulator` answers in its place, so the driver cannot tell
 * a test from a real pump.
 *
 * One object is one link. After [close] it is not used again: the next connect makes a new one.
 */
interface TandemLink {

    /** Starts to look for the pump and to connect. What happens next comes through [TandemLinkListener]. */
    fun start()

    /**
     * Waits a short time until the link can take a request. False when it still cannot: the request is then not sent.
     */
    fun awaitReady(): Boolean

    /** True while the radio link to the pump is up. */
    fun isLinkUp(): Boolean

    /** Sends [request] to the pump. The answer, if one comes, comes through [TandemLinkListener.onMessage]. */
    fun send(request: Message)

    /** Ends the link and stops every try to connect again. */
    fun close()
}

/** What a [TandemLink] reports. Called on the link's own threads. */
interface TandemLinkListener {

    /** The link to the pump is up and the handshake starts. */
    fun onInitialConnection()

    /**
     * The pump accepted the app. The link now asks the pump for its API version, its version and the time since reset,
     * as pumpX2 does, and the answers come through [onMessage].
     */
    fun onConnected()

    /** The pump sent [message], an answer to a request. */
    fun onMessage(message: Message)

    /** The pump reports that something changed ([events]). */
    fun onQualifyingEvents(events: Set<QualifyingEvent>)

    /**
     * The pump asks for the pairing code. Returns the stored code, or null when there is none: the listener then
     * reports the missing code itself.
     */
    fun storedPairingCode(): String?

    /** The pump or the link reported an error. */
    fun onCriticalError(reason: TandemError?)

    /**
     * The link dropped. [status] describes why, for the log. Returns true when the link may connect again by itself,
     * false when the app ended the link on purpose.
     */
    fun onDisconnected(status: String?): Boolean
}

/** Makes the link to the pump with Bluetooth address [address]. */
fun interface TandemLinkFactory {

    fun create(address: String, listener: TandemLinkListener): TandemLink
}
