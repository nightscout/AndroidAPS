package app.aaps.pump.tandem.emulator

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.emulator.EmulatedAlarm
import app.aaps.core.interfaces.pump.emulator.EmulatedCommand
import app.aaps.core.interfaces.pump.emulator.EmulatedPumpState
import app.aaps.core.interfaces.pump.emulator.EmulatorSpeed
import app.aaps.core.interfaces.pump.emulator.PumpEmulatorControl
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.response.qualifyingEvent.QualifyingEvent
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * The link to an emulated Tandem pump, in place of pumpX2 and the radio. The driver reaches it through its own adapter
 * (`EmulatorTandemLink` in `:pump:tandem`), so the driver code is the same as with a real pump.
 *
 * What pumpX2 does on a real link is copied: after a connect it calls "initial connection", then "connected", and the
 * answers to the requests it sends itself (API version, pump version, time since reset). A link that breaks is
 * reconnected when the driver allows it, as pumpX2 does. The pairing and its authentication are not emulated: the
 * emulated pump is paired already.
 */
class TandemEmulatorTransport(
    val emulator: TandemPumpEmulator = TandemPumpEmulator(),
    private val aapsLogger: AAPSLogger? = null
) : PumpEmulatorControl {

    /** What pumpX2 calls back on a link, in the words of the driver's link listener. */
    interface Listener {

        fun onInitialConnection()
        fun onConnected()
        fun onMessage(message: Message)
        fun onQualifyingEvents(events: Set<QualifyingEvent>)

        /** @return true when pumpX2 may connect again */
        fun onDisconnected(status: String?): Boolean
    }

    val pumpState: TandemPumpState get() = emulator.state

    @Volatile private var listener: Listener? = null
    @Volatile private var connected = false

    /** A connect was asked and the link is not up: it comes up when the pump is in range. */
    @Volatile private var connectWanted = false

    @Volatile private var outOfRange = false
    @Volatile private var linkGeneration = 0

    /** Held while a request is handled and its answers queued, and while an event is queued: it keeps their order. */
    private val sendLock = Any()

    /** One message after another, each not before its time. Its one thread ends when it has nothing to do. */
    private val sender = ThreadPoolExecutor(0, 1, 1, TimeUnit.SECONDS, LinkedBlockingQueue()) { runnable ->
        Thread(runnable, "TandemEmulatorSender").apply { isDaemon = true }
    }

    init {
        emulator.eventSink = { events -> sendEvents(listOf(events), System.currentTimeMillis()) }
    }

    // --- The link, for the driver's adapter ---

    /** Starts a link, as pumpX2 starts a scan and connects to the pump it finds. Out of range it comes up later. */
    fun connect(listener: Listener) {
        log("connect")
        this.listener = listener
        connectWanted = true
        if (!outOfRange) bringUp()
    }

    fun isLinkUp(): Boolean = connected

    /** The pump handles [request] at once; its answers go out after the time it takes. With no link it is lost. */
    fun send(request: Message) {
        val receivedAt = System.currentTimeMillis()
        synchronized(sendLock) {
            if (!connected) {
                log("no link, ${request.javaClass.simpleName} is lost")
                return
            }
            val generation = linkGeneration
            val answer = emulator.handle(request)
            val answeredAt = receivedAt + answer.delayMs
            answer.messages.forEach { enqueue(generation, answeredAt) { onMessage(it) } }
            sendEvents(answer.events, answeredAt + eventDelayMs())
        }
    }

    /** The driver ends the link. No callback, as in the other emulators: one after a new connect would end that one. */
    fun close() {
        log("close")
        connectWanted = false
        dropLink()
    }

    // --- PumpEmulatorControl ---

    override var speed: EmulatorSpeed
        get() = emulator.speed
        set(value) {
            emulator.speed = value
        }

    /** The radio link breaks. pumpX2 connects again when the driver allows it. */
    override fun breakLink(): Boolean {
        if (dropLink()) {
            val reconnect = listener?.onDisconnected(LINK_LOST_STATUS) ?: false
            if (reconnect && connectWanted && !outOfRange) bringUp() else if (!reconnect) connectWanted = false
        }
        return true
    }

    override fun setOutOfRange(outOfRange: Boolean): Boolean {
        this.outOfRange = outOfRange
        if (outOfRange) breakLink()
        // pumpX2 keeps on scanning: a link that was asked comes up when the pump is back.
        else if (connectWanted && !connected) bringUp()
        return true
    }

    /**
     * A Mobi is kept: the same pump, back after a reset and in range. UNVERIFIED: no temp basal and no bolus runs on
     * after a reset.
     */
    override fun replaceWithNewPump(): Boolean = emulator.reset() && setOutOfRange(false)

    override fun loseCommand(command: EmulatedCommand): Boolean = emulator.loseCommand(command)
    override fun loseAnswer(command: EmulatedCommand): Boolean = emulator.loseAnswer(command)
    override fun raise(alarm: EmulatedAlarm): Boolean = emulator.raise(alarm)
    override fun stopNextBolusAt(units: Double): Boolean = emulator.stopNextBolusAt(units)
    override fun shiftPumpClock(offsetMs: Long): Boolean = emulator.shiftClock(offsetMs)
    override fun bolusOnPump(units: Double): Boolean = emulator.bolusOnPump(units)

    /**
     * The insulin is stopped ([suspended] true) or started in the ControlX2 app. The Mobi's one button cannot do it, and
     * ControlX2 can use the pump only while AAPS does not: false while a link is up.
     */
    override fun suspendOnPump(suspended: Boolean): Boolean = !connected && emulator.suspendOnPump(suspended)
    override fun state(): EmulatedPumpState = emulator.snapshot(linkUp = connected)
    override fun saveState(): ByteArray = emulator.saveState()

    // --- Helpers ---

    /** The link comes up on another thread, a moment later, as on a real radio. */
    private fun bringUp() {
        val generation = synchronized(sendLock) {
            if (connected) return
            linkGeneration++
            connected = true
            linkGeneration
        }
        val upAt = System.currentTimeMillis() + if (speed == EmulatorSpeed.REAL) REAL_CONNECT_MS else FAST_CONNECT_MS
        synchronized(sendLock) {
            enqueue(generation, upAt) { onInitialConnection() }
            enqueue(generation, upAt) { onConnected() }
            emulator.handshake().forEach { enqueue(generation, upAt + answerDelayMs()) { onMessage(it) } }
        }
    }

    /** Events go out only on a link that is up. UNVERIFIED: a real pump keeps none for the next link. */
    private fun sendEvents(events: List<Set<QualifyingEvent>>, at: Long) {
        if (events.isEmpty()) return
        synchronized(sendLock) {
            if (!connected) {
                log("no link, events $events are not sent")
                return
            }
            val generation = linkGeneration
            events.forEach { enqueue(generation, at) { onQualifyingEvents(it) } }
        }
    }

    /** Under [sendLock]. The callback goes out after the ones queued before it, not before [notBefore]. */
    private fun enqueue(generation: Int, notBefore: Long, callback: Listener.() -> Unit) {
        sender.execute {
            val wait = notBefore - System.currentTimeMillis()
            @Suppress("SleepInsteadOfDelay")
            if (wait > 0) Thread.sleep(wait)
            if (generation != linkGeneration) {
                log("a message of an old link is dropped")
                return@execute
            }
            try {
                listener?.callback()
            } catch (e: Exception) {
                aapsLogger?.error(LTag.PUMPEMULATOR, "Tandem emulator: the driver failed on a message", e)
            }
        }
    }

    /** @return true when a link was up */
    private fun dropLink(): Boolean = synchronized(sendLock) {
        val wasConnected = connected
        linkGeneration++
        connected = false
        wasConnected
    }

    private fun answerDelayMs(): Long = if (speed == EmulatorSpeed.REAL) REAL_HANDSHAKE_ANSWER_MS else FAST_ANSWER_MS

    /** Captured: the qualifying events come about 0.25 s after the answer. */
    private fun eventDelayMs(): Long = if (speed == EmulatorSpeed.REAL) REAL_EVENT_DELAY_MS else FAST_ANSWER_MS

    /** For tests: waits until the messages queued so far are out. */
    fun awaitPendingCallbacks(timeoutMs: Long = 5000) {
        sender.submit {}.get(timeoutMs, TimeUnit.MILLISECONDS)
    }

    private fun log(message: String) = aapsLogger?.debug(LTag.PUMPEMULATOR, "Tandem emulator link: $message")

    private companion object {

        /** UNVERIFIED: the status pumpX2 gives for a lost link. */
        const val LINK_LOST_STATUS = "GATT_CONN_TIMEOUT"

        /** UNVERIFIED: how long a real connect with its authentication takes. */
        const val REAL_CONNECT_MS = 3_000L
        const val FAST_CONNECT_MS = 20L

        const val REAL_HANDSHAKE_ANSWER_MS = 300L
        const val REAL_EVENT_DELAY_MS = 250L
        const val FAST_ANSWER_MS = 10L
    }
}
