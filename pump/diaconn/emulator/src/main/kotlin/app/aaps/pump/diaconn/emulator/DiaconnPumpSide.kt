package app.aaps.pump.diaconn.emulator

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.emulator.EmulatedAlarm
import app.aaps.core.interfaces.pump.emulator.EmulatedCommand
import app.aaps.core.interfaces.pump.emulator.EmulatedPumpState
import app.aaps.core.interfaces.pump.emulator.EmulatorSpeed
import app.aaps.core.interfaces.pump.emulator.PumpEmulatorControl
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * The emulated Diaconn G8 as each radio sees it: the version 1 transport ([DiaconnEmulatorBleTransport]) and the
 * version 2 peripheral ([DiaconnEmulatorPeripheral]) both drive this one pump side. The pump itself is [emulator]; this
 * class keeps its link: the one link that is up, the order and the times of what the pump sends on it, and the alarms
 * it holds for the next link.
 *
 * Threads, as on a real radio: each answer and report goes out on one sender thread, in the order the pump made them,
 * each after its delay. So an answer goes out before any report the same request caused, as on the real pump. A link
 * has a number: what was meant for an older link is dropped.
 */
class DiaconnPumpSide(
    val emulator: DiaconnPumpEmulator = DiaconnPumpEmulator(),
    private val aapsLogger: AAPSLogger? = null
) : PumpEmulatorControl {

    val pumpState: DiaconnPumpState get() = emulator.state

    /** The name the pump advertises: "DIACONN-" and its serial number. */
    val deviceName: String get() = "$NAME_PREFIX${pumpState.serialNumber}"

    /** What a radio does on the link that is up: send a packet to the phone (false: it did not arrive), and drop the link. */
    private class Link(val number: Int, val send: (ByteArray) -> Boolean, val drop: () -> Unit)

    /** The link that is up, or null. Changed under [sendLock]. */
    @Volatile private var link: Link? = null

    /** The phone switched the notifications on for this link. A real pump sends nothing before. */
    @Volatile private var notifying = false

    /** While true, a connect never comes up. */
    @Volatile var outOfRange = false
        private set

    private var linkNumber = 0

    /** Held while a request is handled and its answer queued, and while a report is queued: it keeps their order. */
    private val sendLock = Any()

    /** Alarms raised while no link was up, sent when the next one is. Under [sendLock]. */
    private val heldAlarms = ArrayList<ByteArray>()

    /** One packet after another, each not before its time. Its one thread ends when it has nothing to do. */
    private val sender = ThreadPoolExecutor(0, 1, 1, TimeUnit.SECONDS, LinkedBlockingQueue()) { runnable ->
        Thread(runnable, "DiaconnEmulatorSender").apply { isDaemon = true }
    }

    init {
        emulator.reportSink = { report -> sendReport(report) }
    }

    // --- For the radios ---

    /** A link is up. */
    val linkIsUp: Boolean get() = link != null

    /**
     * A phone connects: from now on the link with [send] and [drop] is the one link, and an older one is over. Null while
     * the pump is out of range: the connect never comes up. Else the number of the new link, for [isLink] and [linkDown].
     */
    fun linkUp(send: (ByteArray) -> Boolean, drop: () -> Unit): Int? {
        if (outOfRange) return null
        val number = synchronized(sendLock) {
            linkNumber++
            link = Link(linkNumber, send, drop)
            notifying = false
            linkNumber
        }
        emulator.newLink()
        return number
    }

    /** The link [number] is still the one that is up. */
    fun isLink(number: Int): Boolean = link?.number == number

    /** The phone switched the notifications on: from now on the pump sends, first the alarms it held. */
    fun notificationsOn() {
        synchronized(sendLock) {
            val up = link ?: return
            notifying = true
            heldAlarms.forEach { enqueue(it, up.number, System.currentTimeMillis()) }
            heldAlarms.clear()
        }
    }

    /**
     * A request from the phone. The pump handles it at once; its answer goes out after the time the pump takes. With no
     * link the request is lost. [written] runs on the sender before the answer, for a radio that reports each write.
     */
    fun received(data: ByteArray, written: (() -> Unit)? = null) {
        val receivedAt = System.currentTimeMillis()
        synchronized(sendLock) {
            val up = link
            if (up == null) {
                log("no link, the request is lost")
                return
            }
            written?.let { report -> sender.execute { if (isLink(up.number)) report() } }
            val exchange = emulator.receive(data)
            // A request that waited for the pump to carry out a temp basal goes out from then on.
            val handledAt = maxOf(receivedAt, exchange.heldUntil)
            exchange.reportsBefore.forEach { enqueue(it, up.number, handledAt) }
            exchange.answer?.let { enqueue(it, up.number, handledAt + answerDelayMs()) }
            exchange.reportsAfter.forEach { enqueue(it, up.number, handledAt) }
        }
    }

    /**
     * The link ended, from either side: the link [number], or with null whatever link is up. A late end of an older link
     * does not end a newer one. @return true when a link ended
     */
    fun linkDown(number: Int? = null): Boolean = synchronized(sendLock) {
        val up = link ?: return false
        if (number != null && up.number != number) return false
        link = null
        notifying = false
        true
    }

    // --- PumpEmulatorControl ---

    /** How long a bolus and an answer take. */
    override var speed: EmulatorSpeed
        get() = emulator.speed
        set(value) {
            emulator.speed = value
        }

    /** The link breaks: the radio reports it to the phone. */
    override fun breakLink(): Boolean {
        val up = link
        if (up != null && linkDown(up.number)) up.drop()
        return true
    }

    /**
     * A Diaconn is kept: the same pump, back after a new battery and in range. UNVERIFIED: that a temp basal and an
     * extended bolus do not run on after a battery change, and that the pump logs no more than its reset then.
     */
    override fun replaceWithNewPump(): Boolean {
        synchronized(emulator.state) {
            emulator.state.tempBasalRunning = false
            emulator.state.extendedBolus = null
        }
        return setOutOfRange(false)
    }

    override fun setOutOfRange(outOfRange: Boolean): Boolean {
        this.outOfRange = outOfRange
        if (outOfRange) breakLink()
        return true
    }

    override fun loseCommand(command: EmulatedCommand): Boolean = emulator.loseCommand(command)
    override fun loseAnswer(command: EmulatedCommand): Boolean = emulator.loseAnswer(command)

    /** The pump sends the alarm report now, or when the next link is up. False for an alarm it does not send. */
    override fun raise(alarm: EmulatedAlarm): Boolean {
        val report = emulator.alarm(alarm) ?: return false
        synchronized(sendLock) {
            val up = link
            if (up != null && notifying) enqueue(report, up.number, System.currentTimeMillis())
            else heldAlarms += report
        }
        return true
    }

    override fun stopNextBolusAt(units: Double): Boolean = emulator.stopNextBolusAt(units)
    override fun shiftPumpClock(offsetMs: Long): Boolean = emulator.shiftClock(offsetMs)
    override fun bolusOnPump(units: Double): Boolean = emulator.bolusOnPump(units)
    override fun suspendOnPump(suspended: Boolean): Boolean = emulator.suspendOnPump(suspended)
    override fun state(): EmulatedPumpState = emulator.snapshot(linkUp = linkIsUp)
    override fun saveState(): ByteArray = emulator.saveState()

    // --- The sender ---

    /** Real G8: answers in 0.1 to 0.4 s. */
    private fun answerDelayMs(): Long =
        if (speed == EmulatorSpeed.REAL) REAL_ANSWER_MIN_MS + (Math.random() * (REAL_ANSWER_MAX_MS - REAL_ANSWER_MIN_MS)).toLong() else FAST_ANSWER_MS

    /** A report the pump sends by itself goes out only on a link that is up. UNVERIFIED: a real pump keeps none for later. */
    private fun sendReport(report: ByteArray) {
        synchronized(sendLock) {
            val up = link
            if (up != null && notifying) enqueue(report, up.number, System.currentTimeMillis())
            else log("no link, a report is not sent")
        }
    }

    /** Under [sendLock]. The packet goes out after the ones queued before it, not before [notBefore], on link [number] only. */
    private fun enqueue(packet: ByteArray, number: Int, notBefore: Long) {
        sender.execute {
            val wait = notBefore - System.currentTimeMillis()
            @Suppress("SleepInsteadOfDelay")
            if (wait > 0) Thread.sleep(wait)
            val up = link
            if (up != null && up.number == number && notifying) {
                try {
                    // A version 2 radio takes a packet only once the central has the subscription, a moment after the
                    // pump turned its notifications on: an alarm it held goes out right then.
                    var sent = up.send(packet)
                    var tries = 0
                    while (!sent && tries++ < SEND_TRIES && isLink(number)) {
                        @Suppress("SleepInsteadOfDelay")
                        Thread.sleep(SEND_RETRY_MS)
                        sent = up.send(packet)
                    }
                    if (!sent) log("a packet did not arrive")
                } catch (e: Exception) {
                    aapsLogger?.error(LTag.PUMPEMULATOR, "Diaconn emulator: the driver failed on a packet", e)
                }
            } else log("a packet of an old link is dropped")
        }
    }

    /** For tests: waits until the packets queued so far are out. */
    fun awaitPendingPackets(timeoutMs: Long = 5000) {
        sender.submit {}.get(timeoutMs, TimeUnit.MILLISECONDS)
    }

    internal fun log(message: String) = aapsLogger?.debug(LTag.PUMPEMULATOR, "Diaconn emulator link: $message")

    companion object {

        const val NAME_PREFIX = "DIACONN-"

        /** The address of the emulated pump, on both radios. */
        const val ADDRESS = "00:00:00:00:00:00"

        private const val REAL_ANSWER_MIN_MS = 100L
        private const val REAL_ANSWER_MAX_MS = 400L

        /**
         * Short, but longer than nothing: the driver puts a request in its queue of sent requests only after the write
         * returned, and an answer before that is dropped.
         */
        private const val FAST_ANSWER_MS = 10L

        /** A packet that did not arrive is sent again this often, this long apart, while its link is up. */
        private const val SEND_TRIES = 50
        private const val SEND_RETRY_MS = 10L

        /** UNVERIFIED: how long a real G8 takes to come up. */
        private const val REAL_CONNECT_MS = 300L
        private const val FAST_CONNECT_MS = 10L

        /** How long a connect takes until the link is up. */
        fun connectMs(speed: EmulatorSpeed): Long = if (speed == EmulatorSpeed.REAL) REAL_CONNECT_MS else FAST_CONNECT_MS
    }
}
