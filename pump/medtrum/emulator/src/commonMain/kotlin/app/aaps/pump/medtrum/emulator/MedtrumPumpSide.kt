package app.aaps.pump.medtrum.emulator

import app.aaps.core.interfaces.concurrent.aapsIoDispatcher
import app.aaps.core.interfaces.concurrent.withLock
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.emulator.EmulatedAlarm
import app.aaps.core.interfaces.pump.emulator.EmulatedCommand
import app.aaps.core.interfaces.pump.emulator.EmulatedPumpState
import app.aaps.core.interfaces.pump.emulator.EmulatorSpeed
import app.aaps.core.interfaces.pump.emulator.PumpEmulatorControl
import app.aaps.pump.medtrum.comm.ReadDataPacket
import app.aaps.pump.medtrum.comm.WriteCommandPackets
import app.aaps.pump.medtrum.extension.toByteArray
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.concurrent.Volatile

/**
 * The emulated base as its radio sees it: it puts the parts of a request together, lets [emulator] answer it, cuts the
 * answer into parts and sends them, with the notifications in between.
 *
 * What the base sends goes out one packet after another, in the order it made them. A link has a number: what was meant
 * for an older link is dropped.
 */
class MedtrumPumpSide(
    val emulator: MedtrumPumpEmulator = MedtrumPumpEmulator(),
    private val aapsLogger: AAPSLogger? = null
) : PumpEmulatorControl {

    val patch: MedtrumPatchState get() = emulator.state

    /** What a radio does on the link that is up: send an answer or a notification (false: it did not arrive), and drop the link. */
    private class Link(val number: Int, val send: (Boolean, ByteArray) -> Boolean, val drop: () -> Unit)

    private sealed interface Outgoing {

        class Packet(val isAnswer: Boolean, val data: ByteArray, val number: Int, val notBefore: Long) : Outgoing
        class Marker(val done: CompletableDeferred<Unit>) : Outgoing
    }

    /** The link that is up, or null. Changed under [sendLock]. */
    @Volatile private var link: Link? = null

    /** The phone sent the subscribe command on this link. Before it the base sends answers only. */
    @Volatile private var notifying = false

    /** While true, a connect never comes up. */
    @Volatile var outOfRange = false
        private set

    // Under [sendLock].
    private var linkNumber = 0
    private var request: ReadDataPacket? = null

    /**
     * Held while a request is handled and its answer queued, and while a notification is queued: it keeps their order. It is
     * the lock of the [emulator], which queues a notification while it holds that lock.
     */
    private val sendLock get() = emulator.lock
    private val outgoing = Channel<Outgoing>(Channel.UNLIMITED)

    init {
        emulator.notificationSink = { sendNotification(it) }
        senders.launch {
            for (out in outgoing) when (out) {
                is Outgoing.Packet -> send(out)
                is Outgoing.Marker -> out.done.complete(Unit)
            }
        }
    }

    // --- For the radio ---

    val linkIsUp: Boolean get() = link != null

    /**
     * A phone connects. Null while the base is out of range: the connect never comes up. Else the number of the new link,
     * for [linkDown].
     */
    fun linkUp(send: (isAnswer: Boolean, data: ByteArray) -> Boolean, drop: () -> Unit): Int? {
        if (outOfRange) return null
        return sendLock.withLock {
            linkNumber++
            link = Link(linkNumber, send, drop)
            notifying = false
            request = null
            emulator.newLink()
            linkNumber
        }
    }

    /** One part of a request from the phone. A part with a wrong checksum, or with no link, is lost. */
    fun received(data: ByteArray) {
        val receivedAt = MedtrumPumpEmulator.nowMs()
        sendLock.withLock {
            val up = link ?: return
            // Part 0 is a whole request, part 1 the first of some.
            val open = request
            if (open == null || data[PART] <= 1) request = ReadDataPacket(data) else open.addData(data)
            val whole = request?.takeIf { it.allDataReceived() } ?: return
            request = null
            if (whole.failed()) {
                // UNVERIFIED: what a real base does with a wrong checksum.
                log("a request with a wrong checksum")
                return
            }
            val all = whole.getData()
            val number = all[SEQUENCE].toInt() and 0xFF
            // Size, command, number and part, then the data and a checksum. The size counts all of them.
            val messages = emulator.receive(byteArrayOf(all[COMMAND]) + all.copyOfRange(DATA, all[SIZE].toInt() - 1))
            messages.forEach { message ->
                val at = receivedAt + message.delayMs
                if (message.isAnswer) {
                    val parts = WriteCommandPackets(message.data, number)
                    generateSequence { parts.getNextPacket() }.forEach { enqueue(isAnswer = true, it, up.number, at) }
                    // From now on the base sends its notifications, the first one right after this answer.
                    if (message.data[0] == SUBSCRIBE) notifying = true
                } else if (notifying || message.beforeSubscribe) enqueue(isAnswer = false, message.data, up.number, at)
            }
        }
    }

    /** The link [number] ended, or with null whatever link is up. A late end of an older link does not end a newer one. */
    fun linkDown(number: Int? = null): Boolean = sendLock.withLock {
        val up = link ?: return false
        if (number != null && up.number != number) return false
        link = null
        notifying = false
        true
    }

    /** The serial number, the model and a version, as the base puts them in its advertisement. */
    fun manufacturerData(): ByteArray = patch.serial.toByteArray(4) + byteArrayOf(patch.deviceType.toByte(), 1)

    // --- PumpEmulatorControl ---

    override var speed: EmulatorSpeed
        get() = emulator.speed
        set(value) {
            emulator.speed = value
        }

    override fun breakLink(): Boolean {
        val up = link
        if (up != null && linkDown(up.number)) up.drop()
        return true
    }

    override fun setOutOfRange(outOfRange: Boolean): Boolean {
        this.outOfRange = outOfRange
        if (outOfRange) breakLink()
        return true
    }

    override fun loseCommand(command: EmulatedCommand): Boolean = emulator.loseCommand(command)
    override fun loseAnswer(command: EmulatedCommand): Boolean = emulator.loseAnswer(command)

    /** The base sends the alarm now, or the driver reads it from the status of the next link. */
    override fun raise(alarm: EmulatedAlarm): Boolean = emulator.raise(alarm)


    /** The low battery warning ends the bolus, as on the recorded patch. How a blockage ends one was never seen. */
    override fun stopNextBolusAt(units: Double): Boolean {
        emulator.stopNextBolusAt(units)
        return true
    }

    override fun shiftPumpClock(offsetMs: Long): Boolean = emulator.shiftClock(offsetMs)

    /** The base is kept, so its serial stays. The patch under it is new. */
    override fun replaceWithNewPump(): Boolean {
        breakLink()
        outOfRange = false
        return emulator.attachNewPatch()
    }

    override fun state(): EmulatedPumpState = emulator.snapshot(linkUp = linkIsUp)
    override fun saveState(): ByteArray = emulator.saveState()

    // --- The sender ---

    private fun sendNotification(data: ByteArray) = sendLock.withLock {
        val up = link
        if (up != null && notifying) enqueue(isAnswer = false, data, up.number, MedtrumPumpEmulator.nowMs())
    }

    private fun enqueue(isAnswer: Boolean, data: ByteArray, number: Int, notBefore: Long) {
        outgoing.trySend(Outgoing.Packet(isAnswer, data, number, notBefore))
    }

    private suspend fun send(out: Outgoing.Packet) {
        val wait = out.notBefore - MedtrumPumpEmulator.nowMs()
        if (wait > 0) delay(wait)
        val up = link
        if (up == null || up.number != out.number) {
            log("a packet of an old link is dropped")
            return
        }
        try {
            if (!up.send(out.isAnswer, out.data)) log("a packet did not arrive")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            aapsLogger?.error(LTag.PUMPEMULATOR, "Medtrum emulator: the driver failed on a packet", e)
        }
    }

    /** For tests: waits until the packets queued so far are out. */
    fun awaitPendingPackets(timeoutMs: Long = 5000) {
        val marker = CompletableDeferred<Unit>()
        outgoing.trySend(Outgoing.Marker(marker))
        runBlocking { withTimeout(timeoutMs) { marker.await() } }
    }

    private fun log(message: String) = aapsLogger?.debug(LTag.PUMPEMULATOR, "Medtrum emulator link: $message")

    companion object {

        /** The address of the emulated base. */
        const val ADDRESS = "00:00:00:00:00:00"

        /** Runs the sender of each pump side, on the IO threads: the app blocks default threads while it waits for the patch. */
        private val senders = CoroutineScope(SupervisorJob() + aapsIoDispatcher)

        // The bytes of a packet.
        private const val SIZE = 0
        private const val COMMAND = 1
        private const val SEQUENCE = 2
        private const val PART = 3
        private const val DATA = 4
        private const val SUBSCRIBE: Byte = 4
    }
}
