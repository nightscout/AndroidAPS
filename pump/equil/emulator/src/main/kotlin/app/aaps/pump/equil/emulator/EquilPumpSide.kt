package app.aaps.pump.equil.emulator

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.emulator.EmulatedAlarm
import app.aaps.core.interfaces.pump.emulator.EmulatedCommand
import app.aaps.core.interfaces.pump.emulator.EmulatedPumpState
import app.aaps.core.interfaces.pump.emulator.EmulatorSpeed
import app.aaps.core.interfaces.pump.emulator.PumpEmulatorControl
import app.aaps.pump.equil.manager.EquilCmdModel
import app.aaps.pump.equil.manager.EquilPacketCodec
import app.aaps.pump.equil.manager.EquilResponse
import app.aaps.pump.equil.manager.Utils
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * The emulated Equil as its radio sees it: it takes the 16-byte packets the phone writes, puts each message together,
 * lets [emulator] answer it and sends the answer back in packets, with the pump's own timing. It closes a link that is
 * idle, and it says what the pump advertises.
 *
 * Two radios drive it: the Bluetooth version 1 transport ([EquilEmulatorBleTransport]) and the version 2 peripheral
 * ([EquilEmulatorPeripheral]). The radio calls [linkUp] when a link comes up, [received] for each packet written, and
 * [linkDown] when the link ends. The pump side sends with the `send` it got in [linkUp], and ends the link with `drop`.
 *
 * Each link has a number. What the pump sends belongs to the link it was meant for: an answer for a link that is gone
 * is not sent on a newer one.
 */
class EquilPumpSide(
    val emulator: EquilPumpEmulator = EquilPumpEmulator(),
    private val aapsLogger: AAPSLogger? = null,
    /** Gives a new pump its serial number, see [advertisedName]. If null, the serial stays. */
    private val serialNumberProvider: (() -> String)? = null,
    /** Called when a link comes up to restore the device password from the stored settings. A hex string, or null. */
    private val storedPasswordProvider: (() -> String?)? = null
) : PumpEmulatorControl {

    val pumpState: EquilPumpState get() = emulator.state

    /**
     * Not used by this emulator: a bolus takes the time its command asks for, as on the pump. A test makes boluses
     * shorter with the bolus speed setting of the driver, as a user does. The answers come faster at [EmulatorSpeed.FAST].
     */
    @Volatile override var speed: EmulatorSpeed = EmulatorSpeed.REAL

    /** While true, a link never comes up. */
    @Volatile var outOfRange = false
        private set

    private class Link(val number: Int, val send: (ByteArray) -> Unit, val drop: () -> Unit)

    /** The link that is up now, only under [lock]. */
    private var link: Link? = null
    private var linkNumber = 0

    /** The number of the link that is up now, or null. */
    val currentLink: Int? get() = synchronized(lock) { link?.number }

    private val lock = Any()

    // Only under [lock]: the message being put together, and the pump's numbers of its answers on this link.
    private var receiveBuffer = EquilResponse(System.currentTimeMillis())
    private var pumpReqIndex = 0
    private var lastResponseIndex = 0

    /**
     * A link comes up. Returns its number, or null when the pump is out of range: then the link never comes up, as with
     * a real pump.
     */
    fun linkUp(send: (ByteArray) -> Unit, drop: () -> Unit): Int? {
        if (outOfRange) return null
        val number = synchronized(lock) {
            linkNumber++
            link = Link(linkNumber, send, drop)
            receiveBuffer = EquilResponse(System.currentTimeMillis())
            pumpReqIndex = 0
            linkNumber
        }
        emulator.reset()
        // The device password stored after the pairing, so that it survives an app restart.
        storedPasswordProvider?.invoke()?.let { password ->
            if (password.isNotEmpty()) {
                emulator.state.devicePassword = Utils.hexStringToBytes(password)
                aapsLogger?.debug(LTag.PUMPEMULATOR, "EquilPumpSide: restored device password from preferences")
            }
        }
        armIdleClose(number)
        return number
    }

    /**
     * The link ended, from either side: nothing sent for it arrives any more. With [number], only that link ends: a late
     * end of an older link does not end a newer one. False when that link was not up.
     */
    fun linkDown(number: Int? = null): Boolean = synchronized(lock) {
        val up = link ?: return false
        if (number != null && up.number != number) return false
        link = null
        idleClose?.cancel(false)
        true
    }

    /** The pump ends the link that is up, as a broken link or its idle close does. */
    private fun dropLink(number: Int? = null) {
        val up = synchronized(lock) {
            val up = link ?: return
            if (number != null && up.number != number) return
            link = null
            up
        }
        up.drop()
    }

    // --- PumpEmulatorControl ---

    override fun breakLink(): Boolean {
        dropLink()
        return true
    }

    override fun setOutOfRange(outOfRange: Boolean): Boolean {
        this.outOfRange = outOfRange
        if (outOfRange) dropLink()
        return true
    }

    override fun loseCommand(command: EmulatedCommand): Boolean = emulator.loseCommand(command)
    override fun loseAnswer(command: EmulatedCommand): Boolean = emulator.loseAnswer(command)

    /** A new pod, in range. Only between connections: the old pod is out of range or its link is closed. */
    override fun replaceWithNewPump(): Boolean {
        dropLink()
        emulator.replaceWithNewPod()
        outOfRange = false
        return true
    }

    /** The pump logs the alarm: the driver reads it from the pump log at its next connection. */
    override fun raise(alarm: EmulatedAlarm): Boolean = emulator.raise(alarm)

    /**
     * Not copied. How a real Equil goes on after a blockage during a bolus was never seen: whether the bolus stops there,
     * and which log entries follow. A blockage cannot be made on a real pump to look. A guess here would make a test
     * report a driver bug that may not exist.
     */
    override fun stopNextBolusAt(units: Double): Boolean = false

    override fun state(): EmulatedPumpState = emulator.snapshot(linkUp = currentLink != null)
    override fun saveState(): ByteArray = emulator.saveState()
    override fun shiftPumpClock(offsetMs: Long): Boolean = emulator.shiftClock(offsetMs)

    // --- Idle close ---

    @Volatile private var idleClose: ScheduledFuture<*>? = null

    /**
     * Seen on a real pump (#3467, 2026-11-08): it closes the link about 9.5 s after the last message in either direction.
     * During a bolus the driver sends nothing, so after a bolus at 1.5 U/min the link is gone. After a 5 s bolus the
     * driver read the pump log at once, and the link stayed. A time of the pump, so the same at both speeds.
     * Called on every message; the newest call wins.
     */
    @Synchronized
    private fun armIdleClose(number: Int) {
        idleClose?.cancel(false)
        idleClose = timer.schedule({
            if (currentLink == number) {
                aapsLogger?.debug(LTag.PUMPEMULATOR, "EquilPumpSide: the pump closes the idle link")
                dropLink(number)
            }
        }, LINK_IDLE_CLOSE_MS, TimeUnit.MILLISECONDS)
    }

    // --- Messages ---

    // Background threads, so tests can wait for them to finish.
    private val pendingThreads = mutableListOf<Thread>()

    /**
     * Wait for all pending async callbacks to complete.
     * Call this in tests before teardown to avoid Mockito mock-cleared races.
     */
    fun awaitPendingCallbacks(timeoutMs: Long = 2000) {
        val threads = synchronized(pendingThreads) { pendingThreads.toList() }
        for (t in threads) t.join(timeoutMs)
        synchronized(pendingThreads) { pendingThreads.removeAll { !it.isAlive } }
    }

    /** Runs [block] on a thread of its own, which [awaitPendingCallbacks] waits for. */
    fun launchAsync(block: () -> Unit) {
        val t = Thread(block)
        synchronized(pendingThreads) {
            pendingThreads.removeAll { !it.isAlive }
            pendingThreads.add(t)
        }
        t.start()
    }

    /**
     * One 16-byte packet the phone wrote. A message is complete with the packet that has the end bit; the pump answers
     * it from another thread, a moment later, on the link it came on. With no link up, the packet is lost.
     */
    fun received(data: ByteArray) {
        val number = currentLink
        if (number == null) {
            aapsLogger?.debug(LTag.PUMPEMULATOR, "EquilPumpSide: no link, the packet is lost")
            return
        }
        armIdleClose(number)

        // Captured atomically inside the synchronized block when end-bit is set.
        var capturedMessage: EquilResponse? = null
        var isEndPacket = false
        var isShortMessage = false
        var isRawCommand = false

        synchronized(lock) {
            aapsLogger?.debug(LTag.PUMPEMULATOR, "EquilPumpSide: received ${data.size} bytes (link $number)")

            // Reset buffer when a new message starts (offset 0 with stale data from previous command).
            // Must happen BEFORE validatePacket, otherwise offset=0 from a new message
            // is rejected as a "duplicate" of the previous message's offset=0 packet.
            val packetOffset = data[3].toInt() and 0xFF
            if (packetOffset == 0 && receiveBuffer.send.isNotEmpty()) {
                aapsLogger?.debug(LTag.PUMPEMULATOR, "EquilPumpSide: new message detected, resetting buffer")
                receiveBuffer = EquilResponse(System.currentTimeMillis())
            }

            // Validate CRC8 and duplicate offset
            if (!EquilPacketCodec.validatePacket(data, receiveBuffer)) {
                aapsLogger?.debug(LTag.PUMPEMULATOR, "EquilPumpSide: invalid packet (CRC or duplicate)")
                return
            }

            receiveBuffer.add(ByteBuffer.wrap(data.copyOf()))

            // Check end bit and atomically capture the buffer if message is complete
            if (EquilPacketCodec.isEnd(data[4])) {
                isEndPacket = true
                if (receiveBuffer.send.isNotEmpty()) {
                    var totalPayloadBytes = 0
                    for ((idx, buf) in receiveBuffer.send.withIndex()) {
                        val bs = buf.array()
                        totalPayloadBytes += if (idx == 0) maxOf(0, bs.size - 10) else maxOf(0, bs.size - 6)
                    }
                    if (totalPayloadBytes < 28) {
                        isShortMessage = true
                        isRawCommand = receiveBuffer.send.size == 1 && receiveBuffer.send.first().array().size == 14
                    } else {
                        capturedMessage = receiveBuffer
                    }
                }
                receiveBuffer = EquilResponse(System.currentTimeMillis())
            }
        }

        if (!isEndPacket) return

        if (isShortMessage) {
            if (isRawCommand) handleRawPacket(number)
            else aapsLogger?.debug(LTag.PUMPEMULATOR, "EquilPumpSide: discarding short message")
            return
        }

        val messageBuffer = capturedMessage ?: return
        try {
            val firstPacket = messageBuffer.send.first().array()
            if (firstPacket.size < 10) {
                aapsLogger?.debug(LTag.PUMPEMULATOR, "EquilPumpSide: discarding short first packet (${firstPacket.size} bytes)")
                return
            }
            val incomingPort = Utils.bytesToHex(byteArrayOf(firstPacket[6], firstPacket[7], firstPacket[8], firstPacket[9]))

            val incomingModel = EquilPacketCodec.parseModel(messageBuffer)

            val isPairing = incomingPort.startsWith("0D0D")
            val isInitialRequest = incomingPort.startsWith("0F0F")

            // When a new initial request arrives (port 0F0F) but the emulator
            // is mid-session (AWAITING_COMMAND/CONFIRM), reset to AWAITING_INITIAL.
            // This happens when the app starts a new command via ready() while
            // the emulator still has an active session from the previous command.
            if (isInitialRequest) {
                emulator.resetToInitial()
            }

            val responseModel: EquilCmdModel?
            val responsePort: String

            if (isPairing) {
                val convertedSn = pumpState.serialNumber.toCharArray().joinToString("") { "0$it" }
                responseModel = emulator.processPairInitial(incomingModel, convertedSn)
                responsePort = emulator.getPairResponsePort()
            } else {
                val password = emulator.getCurrentPassword()
                responseModel = emulator.processMessage(incomingModel, password, incomingPort)
                responsePort = emulator.getResponsePort()
            }

            if (responseModel == null) return

            responseModel.code = responsePort.substring(4)
            val index = synchronized(lock) {
                // The ack of a confirmation repeats the index of the answer it confirms, see lastResponseWasConfirmationAck.
                val index = if (!isPairing && emulator.lastResponseWasConfirmationAck) lastResponseIndex else pumpReqIndex++
                lastResponseIndex = index
                index
            }
            val responsePackets = EquilPacketCodec.buildPackets(responseModel, responsePort, index, System.currentTimeMillis())

            deliverResponse(number, responsePackets)
        } catch (e: Exception) {
            aapsLogger?.error(LTag.PUMPEMULATOR, "EquilPumpSide: error processing message", e)
        }
    }

    /**
     * Sends the answer on the link [number], from a thread of its own. Nothing of it goes out once that link is gone.
     */
    @Suppress("SleepInsteadOfDelay")
    private fun deliverResponse(number: Int, responsePackets: EquilResponse) {
        launchAsync {
            // Seen on a real pump (2026-11-08): the first packet of an answer comes 60 to 100 ms after the last packet of
            // the command, the next ones 10 to 65 ms apart. The real-speed run copies that, to find races that only show
            // when an answer does not come at once.
            val real = speed == EmulatorSpeed.REAL
            Thread.sleep(if (real) REAL_ANSWER_MS else FAST_ANSWER_MS)
            for ((i, buf) in responsePackets.send.withIndex()) {
                if (i > 0 && real) Thread.sleep(REAL_PACKET_GAP_MS)
                // A link that broke during the answer gets no more of it.
                val up = synchronized(lock) { link?.takeIf { it.number == number } }
                if (up == null) {
                    aapsLogger?.debug(LTag.PUMPEMULATOR, "EquilPumpSide: discarding the answer of link $number, its link is gone")
                    return@launchAsync
                }
                up.send(buf.array())
            }
            armIdleClose(number)
        }
    }

    /**
     * Handle raw (unencrypted) messages from CmdDevicesOldGet.
     * Responds with firmware version data in the raw format (tag="", iv="").
     *
     * CmdDevicesOldGet overrides decodeModel() to use a raw format (tag="", iv="",
     * ciphertext = raw bytes). The emulator responds in the same raw format.
     */
    private fun handleRawPacket(number: Int) {
        aapsLogger?.debug(LTag.PUMPEMULATOR, "EquilPumpSide: handling raw packet")

        val fwMajor = pumpState.firmwareVersion.toInt()
        val fwMinor = ((pumpState.firmwareVersion - fwMajor) * 10).toInt()

        // CmdDevicesOldGet.decodeModel() extracts ciphertext with 2-byte offset
        // decode() reads ciphertext[12],[13] → responseData[14],[15]
        // decodeConfirmData() reads data[18],[19] → responseData[20],[21]
        val responseData = ByteArray(22)
        responseData[14] = fwMajor.toByte()
        responseData[15] = fwMinor.toByte()
        responseData[20] = fwMajor.toByte()
        responseData[21] = fwMinor.toByte()

        val model = EquilCmdModel()
        model.tag = ""
        model.iv = ""
        model.ciphertext = Utils.bytesToHex(responseData)
        model.code = "0E0E"

        val index = synchronized(lock) { pumpReqIndex++ }
        val responsePackets = EquilPacketCodec.buildPackets(model, "0000" + model.code, index, System.currentTimeMillis())
        deliverResponse(number, responsePackets)
    }

    // --- Advertisement ---

    /**
     * The name the pump advertises. The real one has two spaces after the serial, which the driver trims.
     *
     * A new pump (a new emulator, or [replaceWithNewPump]) gets its serial from [serialNumberProvider] the first time it
     * advertises, and keeps it, as a real pump keeps its serial. So each pairing in the tests is with a pump of its own,
     * and the driver finds no records of an earlier one under its serial. Until 2026-12 the version 1 scanner gave the
     * pump a new serial at every scan of the pairing wizard.
     */
    fun advertisedName(): String {
        synchronized(lock) {
            if (!pumpState.serialGiven) {
                serialNumberProvider?.invoke()?.let { pumpState.serialNumber = it }
                pumpState.serialGiven = true
            }
        }
        return "$NAME_PREFIX${pumpState.serialNumber}"
    }

    /** The second manufacturer data block of company [COMPANY_ID], see [DEVICE_INFO]. */
    fun deviceInfoBlock(): ByteArray = DEVICE_INFO.copyOf()

    /**
     * The first manufacturer data block of company [COMPANY_ID], 20 bytes: the pump's state, read by
     * `EquilManager.decodeData` at the raw offsets 11 to 27 (block index = raw offset - 11). [0-5] the pump clock (the
     * driver does not read it; 0 here), [6] battery, [7] insulin, [8-9] basal rate, [12-13] newest log index (low byte
     * first), [14-16] port, type and level of the newest log entry. The newest log index is how the driver learns that
     * there is something to read: with 0 here it never read the pump log of the emulator.
     */
    fun statusBlock(): ByteArray {
        val (newest, basalSpeed) = emulator.advertised()
        val data = ByteArray(STATUS_BLOCK_SIZE)
        data[6] = pumpState.battery.toByte()
        data[7] = pumpState.currentInsulin.toByte()
        data[8] = (basalSpeed and 0xFF).toByte()
        data[9] = ((basalSpeed shr 8) and 0xFF).toByte()
        val index = newest?.index ?: 0
        data[12] = (index and 0xFF).toByte()
        data[13] = ((index shr 8) and 0xFF).toByte()
        if (newest != null) {
            data[14] = newest.port.toByte()
            data[15] = newest.type.toByte()
            data[16] = newest.level.toByte()
        }
        return data
    }

    /**
     * The whole advertisement as Android gives it (`ScanRecord.getBytes`), in the order a real Equil 5.4 sent it
     * (2026-12-11): flags, the service 0xF000, the status block ([statusBlock]), the name (padded with spaces, as seen),
     * the transmit power, and a second block of company [COMPANY_ID] with the device info ([DEVICE_INFO]).
     */
    fun scanRecord(): ByteArray {
        val name = advertisedName().padEnd(NAME_LENGTH).toByteArray(Charsets.US_ASCII)
        val status = statusBlock()
        val deviceInfo = deviceInfoBlock()
        return byteArrayOf(0x02, 0x01, 0x06) +
            byteArrayOf(0x03, 0x02, 0x00, 0xF0.toByte()) +
            byteArrayOf((status.size + 3).toByte(), 0xFF.toByte(), COMPANY_ID.toByte(), (COMPANY_ID shr 8).toByte()) + status +
            byteArrayOf((name.size + 1).toByte(), 0x09) + name +
            byteArrayOf(0x02, 0x0A, 0x00) +
            byteArrayOf((deviceInfo.size + 3).toByte(), 0xFF.toByte(), COMPANY_ID.toByte(), (COMPANY_ID shr 8).toByte()) + deviceInfo
    }

    companion object {

        /** The address the emulated pump has. */
        const val ADDRESS = "00:00:00:00:00:00"

        const val NAME_PREFIX = "Equil - "

        /** The company id of both manufacturer data blocks of a real Equil. */
        const val COMPANY_ID = 0x000D

        /** See [statusBlock]. */
        const val STATUS_BLOCK_SIZE = 20

        /** Seen on a real Equil 5.4 with a 6-character serial: the name with two spaces after it, 16 characters. */
        private const val NAME_LENGTH = 16

        /**
         * The second manufacturer data block of a real Equil 5.4 (2026-12-11). Its meaning is not known; the same bytes
         * start the answer to `CmdDevicesGet`.
         */
        private val DEVICE_INFO = byteArrayOf(0x0A, 0x00, 0x0B, 0x01, 0x0B, 0x0D)

        /** See armIdleClose: 9.5 to 9.9 s on a real pump. */
        private const val LINK_IDLE_CLOSE_MS = 9_500L

        /** See deliverResponse. */
        private const val REAL_ANSWER_MS = 100L
        private const val REAL_PACKET_GAP_MS = 40L
        private const val FAST_ANSWER_MS = 5L

        /** The pump's own times: the idle close and the advertisements. One daemon thread for all, so a test never waits for it. */
        val timer: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "EquilEmulatorPumpTimer").apply { isDaemon = true }
        }
    }
}
