package app.aaps.pump.danars.emulator

import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.concurrent.withLock
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.emulator.EmulatedAlarm
import app.aaps.core.interfaces.pump.emulator.EmulatedCommand
import app.aaps.core.interfaces.pump.emulator.EmulatedExtendedBolus
import app.aaps.core.interfaces.pump.emulator.EmulatedPumpState
import app.aaps.core.interfaces.pump.emulator.EmulatedTempBasal
import app.aaps.core.interfaces.pump.emulator.EmulatorSpeed
import app.aaps.core.interfaces.pump.emulator.PumpEmulatorControl
import app.aaps.pump.danars.encryption.BleEncryption
import app.aaps.pump.danars.encryption.EncryptionType
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch
import kotlin.time.Instant

/**
 * What an emulated Dana RS pump does with the bytes that reach it over Bluetooth: the encryption handshake, the
 * commands, the faults a test sets, and what the pump sends by itself. Its Bluetooth front is
 * [DanaRsEmulatorPeripheral].
 *
 * The front calls [linkUp] when a phone connects, with how the pump sends to that phone and how it drops the link,
 * then [received] with every write, and [linkDown] when the link ends.
 *
 * The flow of one write:
 * 1. The app's encrypted bytes come in [received].
 * 2. The pump side decrypts them and takes out the opcode and the parameters.
 * 3. [PumpEmulator] runs the command and builds the answer.
 * 4. The pump side encrypts the answer and sends it on the link.
 *
 * @param encryptionType the encryption the emulated pump uses:
 *   - [EncryptionType.ENCRYPTION_DEFAULT]: v1 handshake (PUMP_CHECK -> CHECK_PASSKEY -> TIME_INFO)
 *   - [EncryptionType.ENCRYPTION_RSv3]: v3 handshake (PUMP_CHECK 9-byte -> TIME_INFO with pairing keys)
 *   - [EncryptionType.ENCRYPTION_BLE5]: BLE5 handshake (PUMP_CHECK 14-byte -> TIME_INFO)
 */
@OptIn(ExperimentalAtomicApi::class)
class DanaRsPumpSide(
    val emulator: PumpEmulator = PumpEmulator(),
    deviceName: String = DEFAULT_NAME,
    private val encryptionType: EncryptionType = EncryptionType.ENCRYPTION_DEFAULT,
    private val pumpDisplay: PumpDisplay = NoOpPumpDisplay,
    private val aapsLogger: AAPSLogger? = null,
    /** Called when the pump is looked for (a scan) to give its name now. If null, the name stays. */
    private val deviceNameProvider: (() -> String)? = null,
    /** Called when the pump is replaced with a new one, so that [deviceNameProvider] gives a new name at the next scan. */
    private val forgetDeviceName: (() -> Unit)? = null
) : PumpEmulatorControl {

    /** The name the emulated pump has now. Changes when [deviceNameProvider] gives a new one at a scan. */
    var currentDeviceName: String = deviceName
        private set

    /** Delay before sending the deferred PASSKEY_RETURN during v1 pairing. Tests can set it to 0. */
    var pairingDelayMs: Long = 100L

    /** Pump-side encryption instance (mirrors the app-side BleEncryption) */
    val pumpEncryption = BleEncryption()

    private fun syncDeviceName(name: String) {
        currentDeviceName = name
        for (i in name.indices) {
            if (i < 10) pumpEncryption.deviceName[i] = name[i].code.toUByte()
        }
        pumpState.serialNumber = name
    }

    init {
        syncDeviceName(deviceName)
    }

    /** The name the pump advertises now: the provider's, when there is one. */
    fun nameForScan(): String {
        deviceNameProvider?.invoke()?.let { syncDeviceName(it) }
        return currentDeviceName
    }

    // --- The link ---

    /** True while a phone is connected. */
    @Volatile var connected = false
        private set

    /**
     * How the pump sends to the phone, and how it drops the link. Set by [linkUp], and kept after the link ends: what
     * belongs to an old link is dropped by its generation (see [sendResponse]), not by a missing sender.
     */
    @Volatile private var send: ((ByteArray) -> Unit)? = null
    @Volatile private var drop: (() -> Unit)? = null

    // Read buffer for reassembling chunked packets, only under [bufferLock]
    private val readBuffer = ByteArray(1024)
    private var bufferLength = 0
    private val bufferLock = AapsLock()
    @Volatile private var connectionGeneration = 0

    /**
     * Held while the generation is read-and-acted-on, and while it is bumped.
     *
     * The generation alone is not enough. A deferred sender that checks it and then delivers can be
     * interrupted between the two, and the app disconnects in that gap - so the packet still arrives
     * at a `BLEComm` that has torn down, which is the crash the check was added to prevent.
     */
    private val connectionLock = AapsLock()
    private var v3PairingRequested = false // true after TIME_INFO with requestNewPairing=1

    /**
     * A phone connects: the pump starts a new link that sends with [send] and drops with [drop]. False while the pump is
     * out of range: the radio takes the connect, and the pump never answers it.
     */
    fun linkUp(send: (ByteArray) -> Unit, drop: () -> Unit): Boolean {
        aapsLogger?.debug(LTag.PUMPEMULATOR, "linkUp encryptionType=$encryptionType")
        // Reset encryption state for new connection (connectionState=2 from previous session
        // would cause handshake packets to be treated as second-level encrypted)
        pumpEncryption.connectionState = 0
        pumpEncryption.setEnhancedEncryption(EncryptionType.ENCRYPTION_DEFAULT)
        bufferLock.withLock { bufferLength = 0 }
        connectionLock.withLock { connectionGeneration++ }
        v3PairingRequested = false
        if (outOfRange) return false
        this.send = send
        this.drop = drop
        connected = true
        return true
    }

    /** The link ended, from either side: nothing sent for it arrives any more. */
    fun linkDown() {
        connected = false
        connectionLock.withLock { connectionGeneration++ }
    }

    /** What the pump side sends by itself (the v1 pairing key, an alarm). Tests wait for it, see [awaitPendingCallbacks]. */
    private val work = SupervisorJob()

    /**
     * A failure there is logged and the run goes on: the test that cares fails on its own assertion. Uncaught, it would
     * end the app (and report the crash to the production dashboard on the way out), or in a unit test fail the next
     * `runTest` instead.
     */
    private val scope = CoroutineScope(work + Dispatchers.Default + CoroutineExceptionHandler { _, e ->
        aapsLogger?.error(LTag.PUMPEMULATOR, "emulator async callback failed: ${e.message}", e)
    })

    /**
     * Wait for all pending async callbacks to complete, at most [timeoutMs] each for this side and the emulator.
     * Call this in tests before teardown to avoid Mockito mock-cleared races.
     */
    fun awaitPendingCallbacks(timeoutMs: Long = 2000) {
        val jobs = work.children.toList()
        runBlocking { withTimeoutOrNull(timeoutMs) { jobs.joinAll() } }
        // Also drain the emulator's own work (bolus delivery, history events).
        emulator.awaitPendingCallbacks(timeoutMs)
    }

    internal fun launchAsync(block: suspend () -> Unit) {
        scope.launch { block() }
    }

    val pumpState: PumpState get() = emulator.state

    /**
     * Commands being answered now. A real pump sends its answer to a command before anything it sends after it. The
     * emulator sends a history read's first event as the answer, and the rest and the "done" from its own work, so
     * under load the "done" could come first: the driver ended the read with nothing, and a bolus got no record
     * (CircleCI 42448, RSv1). What the pump sends by itself therefore waits until the answers are out.
     *
     * Made before the `init` below gives the emulator its sender: a pump read back with a bolus sends from the start.
     */
    private val answersPending = MutableStateFlow(0)

    init {
        // Set hwModel to match encryption type so BLEComm's handshake takes the right path
        when (encryptionType) {
            EncryptionType.ENCRYPTION_DEFAULT -> pumpState.hwModel = 0x05 // Dana RS
            EncryptionType.ENCRYPTION_RSv3    -> pumpState.hwModel = 0x05 // Dana RS (RSv3)
            EncryptionType.ENCRYPTION_BLE5    -> {
                pumpState.hwModel = 0x09 // Dana-i (BLE5)
                // Seen on a real Dana-i (2026-11-09): its history comes in the UTC format from the start. The driver
                // reads it so for every model from 7. Before, only a time set in UTC switched the emulator over.
                pumpState.usingUTC = true
            }
        }
        // productCode >= 2 required to avoid UNSUPPORTED_FIRMWARE notification
        pumpState.productCode = 2
        // Serial number should match device name (in real Dana RS they're the same)
        pumpState.serialNumber = currentDeviceName

        // Wire up spontaneous message callback for notifications and multi-response history
        emulator.onSpontaneousMessage = { link, type, opCode, data ->
            awaitAnswersSent()
            val generation = link ?: connectionGeneration
            // Dropped before it is built: building advances the RSv3 encryption of the link that is up now.
            if (generation == connectionGeneration) {
                val packet = buildRawPacket(type, opCode, data, applyFullEncoding = pumpEncryption.connectionState == 2)
                sendResponse(packet, generation)
            }
        }
    }

    // --- PumpEmulatorControl ---

    override var speed: EmulatorSpeed
        get() = emulator.speed
        set(value) {
            emulator.speed = value
        }

    /** While true, a connect never comes up, as with a pump out of range. */
    @Volatile var outOfRange = false
        private set
    /** The faults a test set, only under [faultLock]. */
    private val lostCommands = mutableListOf<EmulatedCommand>()
    private val lostAnswers = mutableListOf<EmulatedCommand>()
    private val faultLock = AapsLock()
    private val commands = AtomicInt(0)

    override fun breakLink(): Boolean {
        dropLink()
        return true
    }

    private fun dropLink() {
        if (!connected) return
        val dropIt = drop
        linkDown()
        dropIt?.invoke()
    }

    /**
     * A replacement pump, in range: the next scan names it anew (see `deviceNameProvider`), so AAPS sees another pump, and
     * it has no history and runs nothing. Keeping the old history under a new name gave a pump no real user has. An unpair
     * alone keeps the name, as a real pump keeps its serial.
     */
    override fun replaceWithNewPump(): Boolean {
        forgetDeviceName?.invoke()
        emulator.lock.withLock {
            pumpState.isTempBasalRunning = false
            pumpState.isExtendedBolusRunning = false
            pumpState.historyStore.clear()
            pumpState.reviewHistoryStore.clear()
        }
        return setOutOfRange(false)
    }

    override fun setOutOfRange(outOfRange: Boolean): Boolean {
        this.outOfRange = outOfRange
        if (outOfRange) dropLink()
        return true
    }

    override fun loseCommand(command: EmulatedCommand): Boolean = faultLock.withLock { lostCommands.add(command) }

    override fun loseAnswer(command: EmulatedCommand): Boolean = faultLock.withLock { lostAnswers.add(command) }

    /** Alarm codes raised while no phone was connected: the pump sends them when the next link is up. Under [alarmLock]. */
    private val heldAlarms = mutableListOf<Int>()
    private val alarmLock = AapsLock()

    /**
     * The pump reports [alarm] with its alarm code of Notify 0x03 (Dana-i protocol spec, as `DanaRSAlarmCodes`): at once
     * while a phone is connected, else when the next link is up. A Dana has no alarm for a stop that lasts too long.
     *
     * UNVERIFIED (no alarm of a real Dana-i was seen with AAPS yet): when the pump sends it, and that it lets the next
     * link come up at all. Its pump check knows a "PUMP" answer with error flags (occlusion, low battery, shutdown), which
     * may be how a real one reports such an alarm instead. The codes and the format are the spec's.
     */
    override fun raise(alarm: EmulatedAlarm): Boolean {
        val code = alarmCode(alarm) ?: return false
        alarmLock.withLock {
            if (connected && pumpEncryption.connectionState == 2) sendAlarm(code, connectionGeneration)
            else heldAlarms += code
        }
        return true
    }

    /** The alarm code of Notify 0x03 for [alarm], or null for an alarm a Dana does not have. */
    private fun alarmCode(alarm: EmulatedAlarm): Int? = when (alarm) {
        EmulatedAlarm.OCCLUSION        -> 0x03
        EmulatedAlarm.EMPTY_RESERVOIR  -> 0x09
        EmulatedAlarm.LOW_RESERVOIR    -> 0x08 // "Remaining insulin level"
        EmulatedAlarm.LOW_BATTERY      -> 0x04
        EmulatedAlarm.STOPPED_TOO_LONG -> null
    }

    /** Sends the alarm notify on the link [generation], after the answers that are going out. */
    private fun sendAlarm(code: Int, generation: Int) = launchAsync {
        emulator.onSpontaneousMessage?.invoke(generation, BleEncryption.DANAR_PACKET__TYPE_NOTIFY, BleEncryption.DANAR_PACKET__OPCODE_NOTIFY__ALARM, byteArrayOf(code.toByte()))
    }

    /** The link is up and the pump answers: the alarms it held go out now, after that answer. */
    private fun releaseHeldAlarms() = alarmLock.withLock {
        heldAlarms.forEach { sendAlarm(it, connectionGeneration) }
        heldAlarms.clear()
    }

    /** How a real Dana goes on when it stops a bolus by itself, as at an occlusion, has not been seen. */
    override fun stopNextBolusAt(units: Double): Boolean = false

    override fun shiftPumpClock(offsetMs: Long): Boolean {
        pumpState.clockOffsetMs += offsetMs
        return true
    }

    override fun bolusOnPump(units: Double): Boolean = emulator.bolusOnPump(units)

    override fun suspendOnPump(suspended: Boolean): Boolean = emulator.suspendOnPump(suspended)

    override fun state(): EmulatedPumpState = emulator.lock.withLock {
        EmulatedPumpState(
            boluses = pumpState.givenBoluses.toList(),
            bolusRunning = pumpState.runningBolus != null,
            // A Dana sets a temp basal as a percent of the basal.
            tempBasal = if (pumpState.isTempBasalRunning) EmulatedTempBasal(absolute = null, percent = pumpState.tempBasalPercent) else null,
            suspended = pumpState.isSuspended,
            reservoir = pumpState.reservoirRemainingUnits,
            linkUp = connected,
            commands = commands.load(),
            extendedBolus = if (pumpState.isExtendedBolusRunning)
                EmulatedExtendedBolus(units = pumpState.extendedBolusAmount, minutes = pumpState.extendedBolusDurationHalfHours * 30) else null,
            battery = pumpState.batteryRemaining,
            // The pump gives the profile it has as active, one rate an hour.
            basal = pumpState.basalProfiles.getOrNull(pumpState.activeProfileNumber)?.toList()
        )
    }

    override fun saveState(): ByteArray = emulator.saveState()

    /** The command a test can name for [opCode], or null. */
    private fun commandOf(opCode: Int): EmulatedCommand? = when (opCode) {
        BleEncryption.DANAR_PACKET__OPCODE_BOLUS__SET_STEP_BOLUS_START      -> EmulatedCommand.BOLUS_START
        BleEncryption.DANAR_PACKET__OPCODE_BOLUS__SET_STEP_BOLUS_STOP       -> EmulatedCommand.BOLUS_STOP
        BleEncryption.DANAR_PACKET__OPCODE_BASAL__SET_TEMPORARY_BASAL,
        BleEncryption.DANAR_PACKET__OPCODE_BASAL__APS_SET_TEMPORARY_BASAL   -> EmulatedCommand.TEMP_BASAL_START
        BleEncryption.DANAR_PACKET__OPCODE_BASAL__CANCEL_TEMPORARY_BASAL    -> EmulatedCommand.TEMP_BASAL_STOP
        BleEncryption.DANAR_PACKET__OPCODE_BOLUS__SET_EXTENDED_BOLUS        -> EmulatedCommand.EXTENDED_BOLUS_START
        BleEncryption.DANAR_PACKET__OPCODE_BOLUS__SET_EXTENDED_BOLUS_CANCEL -> EmulatedCommand.EXTENDED_BOLUS_STOP
        BleEncryption.DANAR_PACKET__OPCODE_BASAL__SET_PROFILE_BASAL_RATE    -> EmulatedCommand.BASAL_PROFILE
        BleEncryption.DANAR_PACKET__OPCODE_REVIEW__INITIAL_SCREEN_INFORMATION -> EmulatedCommand.STATUS
        else                                                                -> null
    }

    /** Only the first fault can fire, so faults fire in the order the test set them. */
    private fun takeFault(faults: MutableList<EmulatedCommand>, command: EmulatedCommand?): Boolean =
        command != null && faultLock.withLock { faults.firstOrNull() == command && faults.removeAt(0) == command }

    // --- What the phone writes ---

    /**
     * The phone wrote [data]: one chunk of a packet, or a whole one. A whole packet is run, and its answer sent.
     *
     * [buffered] runs once the chunk is in the buffer, before it is processed. The version 1 front ends the write
     * there: an end before the chunk is buffered lets the driver send the next chunk first, and the chunks mix.
     */
    fun received(data: ByteArray, buffered: (() -> Unit)? = null) {
        // Capture current generation to detect stale writes from previous connections
        val gen = connectionGeneration
        aapsLogger?.debug(LTag.PUMPEMULATOR, "write ${data.size} bytes (gen=$gen): ${data.joinToString(" ") { it.hex() }}")
        if (gen != connectionGeneration) {
            aapsLogger?.debug(LTag.PUMPEMULATOR, "ignoring stale write (gen=$gen, current=$connectionGeneration)")
            return
        }
        addToBuffer(data)
        buffered?.invoke()

        // Try to parse a complete packet
        val packet = extractPacket()
        if (packet == null) {
            aapsLogger?.debug(LTag.PUMPEMULATOR, "extractPacket: incomplete, bufferLength=$bufferLength")
            return
        }

        // Process the packet through pump-side encryption and emulator
        answersPending.update { it + 1 }
        try {
            val response = processPumpSide(packet)
            if (response != null) {
                aapsLogger?.debug(LTag.PUMPEMULATOR, "sending response ${response.size} bytes")
                sendResponse(response)
            } else {
                aapsLogger?.debug(LTag.PUMPEMULATOR, "no response (CRC mismatch or a lost frame)")
            }
        } catch (e: Exception) {
            aapsLogger?.error(LTag.PUMPEMULATOR, "exception in processPumpSide", e)
        } finally {
            answersPending.update { it - 1 }
        }
    }

    // --- Packet processing ---

    private fun addToBuffer(data: ByteArray) {
        bufferLock.withLock {
            data.copyInto(readBuffer, destinationOffset = bufferLength)
            bufferLength += data.size
        }
    }

    /**
     * Extract a complete packet from the buffer.
     *
     * For RSv3/BLE5 at connectionState=2, the entire packet is second-level encrypted,
     * including markers. We decrypt a TEMPORARY COPY to find packet boundaries,
     * leaving the original buffer untouched until a complete packet is found.
     * This prevents double-decryption when packets arrive in multiple chunks.
     */
    private fun extractPacket(): ByteArray? {
        bufferLock.withLock {
            if (bufferLength < 6) return null

            val isSecondLevelEncrypted = pumpEncryption.connectionState == 2 && encryptionType != EncryptionType.ENCRYPTION_DEFAULT

            // Work on a temporary copy — never modify readBuffer during probing.
            // Save randomSyncKey before trial decryption (RSv3 is stateful per-byte).
            val savedRandomSyncKey = pumpEncryption.randomSyncKey
            val probe: ByteArray = if (isSecondLevelEncrypted) {
                pumpEncryption.decryptSecondLevelPacket(readBuffer.copyOf(bufferLength))
            } else {
                readBuffer.copyOf(bufferLength)
            }

            // Find start markers: [A5 A5] for DEFAULT/RSv3, [AA AA] for BLE5
            val isStandardStart = probe[0] == 0xA5.toByte() && probe[1] == 0xA5.toByte()
            val isBle5Start = probe[0] == 0xAA.toByte() && probe[1] == 0xAA.toByte()

            if (!isStandardStart && !isBle5Start) {
                pumpEncryption.randomSyncKey = savedRandomSyncKey
                bufferLength = 0
                return null
            }

            val endByte = if (isBle5Start) 0xEE.toByte() else 0x5A.toByte()
            val length = probe[2].toInt() and 0xFF
            val totalLength = length + 7

            if (bufferLength < totalLength) {
                // Incomplete — restore randomSyncKey so next attempt re-decrypts from scratch
                pumpEncryption.randomSyncKey = savedRandomSyncKey
                return null // need more chunks
            }

            if (probe[totalLength - 2] != endByte || probe[totalLength - 1] != endByte) {
                pumpEncryption.randomSyncKey = savedRandomSyncKey
                bufferLength = 0
                return null
            }

            // Complete packet found. For RSv3 (stateful randomSyncKey), re-decrypt
            // only the exact packet bytes so the key advances correctly.
            val packet: ByteArray
            if (isSecondLevelEncrypted && encryptionType == EncryptionType.ENCRYPTION_RSv3) {
                pumpEncryption.randomSyncKey = savedRandomSyncKey
                packet = pumpEncryption.decryptSecondLevelPacket(readBuffer.copyOf(totalLength))
            } else {
                packet = probe.copyOf(totalLength)
            }

            // Remove consumed bytes from the original (encrypted) buffer
            val remaining = bufferLength - totalLength
            if (remaining > 0) {
                // The ranges overlap, which copyInto allows.
                readBuffer.copyInto(readBuffer, destinationOffset = 0, startIndex = totalLength, endIndex = totalLength + remaining)
            }
            bufferLength = remaining

            return packet
        }
    }

    /**
     * Process a complete packet from the app side.
     * For RSv3/BLE5 commands, the second-level encryption is already stripped by extractPacket.
     * Decrypt first-level (SN encoding), extract the command, run through emulator.
     */
    private fun processPumpSide(packet: ByteArray): ByteArray? {
        val decrypted = pumpEncryption.getDecryptedPacket(packet)
        if (decrypted == null) {
            aapsLogger?.warn(LTag.PUMPEMULATOR, "getDecryptedPacket failed (CRC mismatch), packet=${packet.joinToString(" ") { it.hex() }}")
            return null
        }

        val type = decrypted[0].toInt() and 0xFF
        val opCode = decrypted[1].toInt() and 0xFF
        aapsLogger?.debug(LTag.PUMPEMULATOR, "decrypted type=0x${decrypted[0].hex()} opCode=0x${decrypted[1].hex()}")

        return when (type) {
            BleEncryption.DANAR_PACKET__TYPE_ENCRYPTION_REQUEST.toInt() -> handleEncryptionRequest(opCode, decrypted)
            BleEncryption.DANAR_PACKET__TYPE_COMMAND.toInt()            -> handleCommand(opCode, decrypted)

            else                                                        -> {
                aapsLogger?.warn(LTag.PUMPEMULATOR, "unknown packet type: 0x${decrypted[0].hex()}")
                null
            }
        }
    }

    // --- Encryption handshake ---

    private fun handleEncryptionRequest(opCode: Int, decrypted: ByteArray): ByteArray {
        return when (opCode) {
            BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__PUMP_CHECK       -> handlePumpCheck()

            BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__CHECK_PASSKEY    -> {
                if (decrypted.size > 3) {
                    pumpEncryption.passKey[0] = decrypted[2].toUByte()
                    pumpEncryption.passKey[1] = decrypted[3].toUByte()
                    pumpEncryption.cfPassKey[0] = decrypted[2].toUByte()
                    pumpEncryption.cfPassKey[1] = decrypted[3].toUByte()
                }
                buildEncryptionResponse(opCode, byteArrayOf(0x00))
            }

            BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__TIME_INFORMATION -> handleTimeInformation(opCode, decrypted)

            BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__PASSKEY_REQUEST  -> {
                // v1: Pump shows pairing confirmation on its display. Emulator auto-confirms.
                pumpDisplay.showPairingConfirmation()
                // After confirming, the pump spontaneously sends PASSKEY_RETURN with the pairing key.
                // This must be deferred so the OK response is delivered first.
                val generation = connectionGeneration
                launchAsync {
                    if (pairingDelayMs > 0) delay(pairingDelayMs)
                    val returnPacket = buildEncryptionResponse(
                        BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__PASSKEY_RETURN,
                        pumpState.pairingKey
                    )
                    // Captured above, not read here: by now the app may have disconnected, and this
                    // key belongs to the connection that asked for it.
                    sendResponse(returnPacket, generation)
                }
                buildEncryptionResponse(BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__PASSKEY_REQUEST, byteArrayOf(0x00))
            }

            BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__PASSKEY_RETURN   -> {
                buildEncryptionResponse(BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__PASSKEY_RETURN, pumpState.pairingKey)
            }

            else                                                            -> buildEncryptionResponse(opCode, byteArrayOf(0x00))
        }
    }

    private fun handlePumpCheck(): ByteArray {
        val opCode = BleEncryption.DANAR_PACKET__OPCODE_ENCRYPTION__PUMP_CHECK
        return when (encryptionType) {
            EncryptionType.ENCRYPTION_DEFAULT -> {
                buildEncryptionResponse(opCode, byteArrayOf('O'.code.toByte(), 'K'.code.toByte()))
            }

            EncryptionType.ENCRYPTION_RSv3    -> {
                val data = byteArrayOf(
                    'O'.code.toByte(), 'K'.code.toByte(),
                    0x00, pumpState.hwModel.toByte(),
                    0x00, pumpState.protocol.toByte(),
                    pumpState.v3RandomSyncKey
                )
                pumpEncryption.setEnhancedEncryption(EncryptionType.ENCRYPTION_RSv3)
                buildEncryptionResponse(opCode, data)
            }

            EncryptionType.ENCRYPTION_BLE5    -> {
                val ble5Key = pumpState.ble5PairingKey.encodeToByteArray()
                val data = byteArrayOf(
                    'O'.code.toByte(), 'K'.code.toByte(),
                    0x00, pumpState.hwModel.toByte(),
                    0x00, pumpState.protocol.toByte(),
                ) + ble5Key
                pumpEncryption.setEnhancedEncryption(EncryptionType.ENCRYPTION_BLE5)
                pumpEncryption.setBle5Key(ble5Key)
                buildEncryptionResponse(opCode, data)
            }
        }
    }

    private fun handleTimeInformation(opCode: Int, decrypted: ByteArray): ByteArray {
        return when (encryptionType) {
            EncryptionType.ENCRYPTION_DEFAULT -> {
                val pass = pumpState.pumpPassword.toInt(16) xor 3463
                val passLow = (pass and 0xFF).toByte()
                val passHigh = ((pass shr 8) and 0xFF).toByte()
                val timeBytes = getTimeBytes()
                val responseData = timeBytes + byteArrayOf(passLow, passHigh)

                pumpEncryption.connectionState = 2
                for (i in 0..5) pumpEncryption.timeInfo[i] = timeBytes[i].toUByte()
                pumpEncryption.password[0] = (passLow.toUByte() xor 0x87u)
                pumpEncryption.password[1] = (passHigh.toUByte() xor 0x0Du)

                buildEncryptionResponse(opCode, responseData)
            }

            EncryptionType.ENCRYPTION_RSv3    -> {
                // Check if app is requesting new pairing (payload byte = 0x01)
                val requestNewPairing = decrypted.size > 2 && decrypted[2] == 0x01.toByte()
                if (requestNewPairing) {
                    // Show PIN codes on "pump display" for user to copy to EnterPinActivity
                    v3PairingRequested = true
                    pumpDisplay.showPairingPinCodes(
                        pin1 = computeV3Pin1(),
                        pin2 = computeV3Pin2()
                    )
                }

                val response = buildEncryptionResponse(opCode, byteArrayOf(0x00))
                if (!requestNewPairing) {
                    // Set up encryption for commands.
                    // After fresh pairing (finishV3Pairing), the app uses randomSyncKey=0
                    // → initialRandomSyncKey(). On reconnection with stored keys, the app
                    // uses the stored randomSyncKey → decryptionRandomSyncKey().
                    val syncKey: Byte = if (v3PairingRequested) 0 else pumpState.v3RandomSyncKey
                    v3PairingRequested = false
                    pumpEncryption.setPairingKeys(pumpState.v3PairingKey, pumpState.v3RandomPairingKey, syncKey)
                    pumpEncryption.connectionState = 2
                }
                // If new pairing, connectionState stays at 0/1 — will advance after finishV3Pairing()
                response
            }

            EncryptionType.ENCRYPTION_BLE5    -> {
                val response = buildEncryptionResponse(opCode, byteArrayOf(0x00))
                pumpEncryption.connectionState = 2
                response
            }
        }
    }

    /**
     * Compute PIN 1 for RSv3 pairing: 12 hex digits = pairingKey (6 bytes).
     * This is what the real pump displays on its screen.
     */
    private fun computeV3Pin1(): String =
        pumpState.v3PairingKey.joinToString("") { it.hex() }

    /**
     * Compute PIN 2 for RSv3 pairing: 6 hex digits (randomPairingKey) + 2 hex digits (checksum).
     * Checksum = XOR of all pairingKey bytes XOR all randomPairingKey bytes.
     */
    private fun computeV3Pin2(): String {
        var checksum: Byte = 0
        for (b in pumpState.v3PairingKey) checksum = (checksum.toInt() xor b.toInt()).toByte()
        for (b in pumpState.v3RandomPairingKey) checksum = (checksum.toInt() xor b.toInt()).toByte()
        val randomHex = pumpState.v3RandomPairingKey.joinToString("") { it.hex() }
        return randomHex + checksum.hex()
    }

    // --- Command handling ---

    /** @return the answer, or null when the command or its answer is lost */
    private fun handleCommand(opCode: Int, decrypted: ByteArray): ByteArray? {
        val command = commandOf(opCode)
        if (takeFault(lostCommands, command)) {
            aapsLogger?.debug(LTag.PUMPEMULATOR, "fault: $command never reaches the pump")
            return null
        }
        val params = if (decrypted.size > 2) decrypted.copyOfRange(2, decrypted.size) else ByteArray(0)
        val _ = commands.incrementAndFetch()
        emulator.currentLink = connectionGeneration
        val responseData = emulator.processCommand(opCode, params)
        if (takeFault(lostAnswers, command)) {
            aapsLogger?.debug(LTag.PUMPEMULATOR, "fault: the pump did $command, its answer is lost")
            return null
        }
        val response = buildCommandResponse(opCode, responseData)
        releaseHeldAlarms()
        return response
    }

    // --- Packet building ---

    private fun buildEncryptionResponse(opCode: Int, data: ByteArray): ByteArray {
        return buildRawPacket(BleEncryption.DANAR_PACKET__TYPE_ENCRYPTION_RESPONSE.toInt(), opCode, data, applyFullEncoding = false)
    }

    private fun buildCommandResponse(opCode: Int, data: ByteArray): ByteArray {
        return buildRawPacket(BleEncryption.DANAR_PACKET__TYPE_RESPONSE, opCode, data, applyFullEncoding = pumpEncryption.connectionState == 2)
    }

    private fun buildRawPacket(type: Int, opCode: Int, data: ByteArray, applyFullEncoding: Boolean): ByteArray {
        val len = 2 + data.size
        val totalSize = 2 + 1 + len + 2 + 2
        val packet = ByteArray(totalSize)

        packet[0] = 0xA5.toByte()
        packet[1] = 0xA5.toByte()
        packet[2] = len.toByte()
        packet[3] = type.toByte()
        packet[4] = opCode.toByte()
        data.copyInto(packet, destinationOffset = 5)

        val crcData = UByteArray(len)
        for (i in 0 until len) crcData[i] = packet[3 + i].toUByte()
        val crc = pumpEncryption.generateCrc(crcData)
        packet[totalSize - 4] = (crc.toInt() shr 8).toByte()
        packet[totalSize - 3] = crc.toByte()
        packet[totalSize - 2] = 0x5A.toByte()
        packet[totalSize - 1] = 0x5A.toByte()

        val uPacket = UByteArray(totalSize) { packet[it].toUByte() }
        pumpEncryption.encodeArrayBySn(uPacket)

        if (applyFullEncoding) {
            when (encryptionType) {
                EncryptionType.ENCRYPTION_DEFAULT -> {
                    pumpEncryption.encodeArrayByTime(uPacket, pumpEncryption.timeInfo)
                    pumpEncryption.encodeArrayByPassword(uPacket, pumpEncryption.password)
                    pumpEncryption.encodeArrayByCfPassKey(uPacket)
                }

                EncryptionType.ENCRYPTION_RSv3,
                EncryptionType.ENCRYPTION_BLE5    -> {
                    val snEncoded = ByteArray(totalSize) { uPacket[it].toByte() }
                    return pumpEncryption.encryptSecondLevelPacket(snEncoded)
                }
            }
        }

        return ByteArray(totalSize) { uPacket[it].toByte() }
    }

    private fun getTimeBytes(): ByteArray {
        val now = Instant.fromEpochMilliseconds(pumpState.pumpTimeMillis)
        val ldt = now.toLocalDateTime(TimeZoneContext.System.currentTimeZone())
        return byteArrayOf(
            (ldt.year - 2000).toByte(), ldt.month.number.toByte(), ldt.day.toByte(),
            ldt.hour.toByte(), ldt.minute.toByte(), ldt.second.toByte()
        )
    }

    /** Waits, holding no lock of the link, until no command is being answered ([answersPending]); at most [ANSWER_WAIT_MS]. */
    private suspend fun awaitAnswersSent() {
        withTimeoutOrNull(ANSWER_WAIT_MS) { answersPending.first { it == 0 } }
    }

    /**
     * Deliver a pump-to-app packet, unless the connection it belongs to is gone.
     *
     * [generation] is the connection the response is *for*. It defaults to the current one, which is
     * right for a synchronous reply, but a deferred sender must capture it when it is scheduled —
     * see the v1 pairing return. A real pump cannot answer after the link drops; the emulator did,
     * and `BLEComm` then parsed the packet against a torn-down connection and threw "Null
     * decryptedInputBuffer" from a thread nobody owns, failing whichever test happened to be running
     * (CI build 40261: v1's pairing key arrived during the *next* test).
     *
     * The mirror of the stale-write guard in [received]. Deliberately keyed on the generation rather
     * than on [connected], so a test that writes directly without connecting still gets its responses.
     */
    private fun sendResponse(responseBytes: ByteArray, generation: Int = connectionGeneration) {
        // Checked and delivered under the lock: a disconnect landing between the two would put the
        // packet into a BLEComm that has already torn down, and it would throw
        // "Null decryptedInputBuffer" on a thread nobody owns.
        connectionLock.withLock {
            if (generation != connectionGeneration) {
                aapsLogger?.debug(LTag.PUMPEMULATOR, "ignoring stale response (gen=$generation, current=$connectionGeneration)")
                return
            }
            send?.invoke(responseBytes)
        }
    }

    companion object {

        /** The name of an emulated pump that has none yet: no scan has named it. */
        const val DEFAULT_NAME = "UHH00002TI"

        /** An answer is out in milliseconds. Longer means it was lost, and the message goes anyway. */
        private const val ANSWER_WAIT_MS = 2_000L
    }
}

/** Two upper-case hex digits, as the logs show a byte and the pump shows its PINs. */
private fun Byte.hex(): String = (toInt() and 0xFF).toString(16).uppercase().padStart(2, '0')
