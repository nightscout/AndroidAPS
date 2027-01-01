package app.aaps.pump.omnipod.emulator

import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.concurrent.withLock
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.emulator.EmulatedAlarm
import app.aaps.core.interfaces.pump.emulator.EmulatedCommand
import app.aaps.core.interfaces.pump.emulator.EmulatedPumpState
import app.aaps.core.interfaces.pump.emulator.EmulatedTempBasal
import app.aaps.core.interfaces.pump.emulator.PumpEmulators
import app.aaps.core.utils.toHex
import app.aaps.pump.omnipod.common.bledriver.pod.util.MessageUtil
import app.aaps.pump.omnipod.common.bledriver.util.BigEndianByteBuffer
import app.aaps.pump.omnipod.common.util.localDateTimeAt
import app.aaps.pump.omnipod.emulator.EmulatedPodState.Companion.PULSE_UNITS
import kotlinx.datetime.number
import kotlinx.serialization.json.Json
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.random.Random
import kotlin.time.Clock

/**
 * An Omnipod Dash pod, as far as the driver can see it: it takes the pod commands and answers them, and gives its
 * insulin pulse by pulse in its own time.
 *
 * It knows nothing of Bluetooth or of the encryption. [PodEmulatorPeripheral] and `PodSide` do that part and hand each
 * command to [handleCommand] as the bytes the driver built.
 *
 * Where the answers come from: the answer layouts are the ones the driver parses, and the fixed values of a new pod
 * (firmware 4.10.0, 52 and 10 priming pulses, 80 h) are the bytes of a real pod in `VersionResponseTest`,
 * `SetUniqueIdResponseTest` and `AlarmStatusResponseTest` of `:pump:omnipod:dash`. Nothing here was captured for this
 * emulator on a real pod yet, except where a comment says otherwise. What a real pod does in a case those bytes do not
 * show is marked UNVERIFIED.
 *
 * The pod has no clock and no history. It counts minutes since its activation and pulses, and that is all it reports.
 */
class PodEmulator(
    private val aapsLogger: AAPSLogger? = null,
    state: EmulatedPodState = newPod(),
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    /** What the pod says it is: 4 for a Dash, 5 for an Omnipod 5. See `PodType` in the driver. */
    private val productId: Int = PRODUCT_ID_DASH,
    /**
     * Gets the pod as text after each change that the driver or a test makes: a pairing, a new session number, a command, a
     * fault and a new pod. What changes with the time alone is not saved: the pod counts it again from the saved text. A
     * failure that a test prepared and that did not happen yet, as [loseAnswer], is not saved either: each app start has none.
     * Null: the pod is not saved. See [savedOrNew].
     */
    private val save: ((String) -> Unit)? = null
) {

    var state: EmulatedPodState = state
        private set

    /** All that a test or a link changes, one at a time, as `@Synchronized` did. */
    private val lock = AapsLock()

    private val lostCommands = ArrayDeque<EmulatedCommand>()
    private val lostAnswers = ArrayDeque<EmulatedCommand>()

    /** The next bolus for the user stops with a fault after this many pulses. */
    private var nextBolusFaultAtPulses: Int? = null

    /** The pod keeps no key from the next pairing. */
    private var nextPairingKeyLost = false

    /** The pod takes the next session request, but its answer does not arrive. */
    private var nextSessionAnswerLost = false

    // ---- Test hooks ----------------------------------------------------------------------------------------------

    fun loseCommand(command: EmulatedCommand): Boolean = lock.withLock {
        if (command !in KNOWN_COMMANDS) return@withLock false
        lostCommands.add(command)
        true
    }

    fun loseAnswer(command: EmulatedCommand): Boolean = lock.withLock {
        if (command !in KNOWN_COMMANDS) return@withLock false
        lostAnswers.add(command)
        true
    }

    /**
     * A blockage or an empty reservoir is a fault of the pod: it stops all insulin, and answers every command with its
     * fault from then on. A low reservoir is only an alert bit in the status. A pod reports no battery, and it cannot be
     * "stopped too long" without the controller.
     *
     * See [alarmStatus] for the bytes of the fault answer. The pod also raises the low reservoir and the empty reservoir by
     * itself: see [fireLowReservoirAt] and [give].
     */
    fun raise(alarm: EmulatedAlarm): Boolean = lock.withLock {
        settle()
        if (!state.running) return@withLock false
        when (alarm) {
            EmulatedAlarm.OCCLUSION       -> fault(ALARM_OCCLUDED, now())
            EmulatedAlarm.EMPTY_RESERVOIR -> {
                state.reservoirPulses = 0
                state.pulsesAfterZero = 0
                fault(ALARM_EMPTY_RESERVOIR, now())
            }

            EmulatedAlarm.LOW_RESERVOIR   -> {
                state.activeAlerts = state.activeAlerts or ALERT_LOW_RESERVOIR
                state.alertMinutes[ALERT_LOW_RESERVOIR_SLOT] = minutesSince(now())
                // The same alert does not come a second time from the reservoir.
                state.lowReservoirPulses = null
            }
            else                          -> return@withLock false
        }
        changed()
        true
    }

    /**
     * A blockage during a bolus: the fault "occluded", with the pulses that were not given. As in a public fault report of a
     * real Dash pod (firmware 4.10.0, LoopKit/Loop#1932): fault 0x14, 7 bolus pulses left. A real Omnipod 5 pod (firmware
     * 9.0.2, 2026-12-31) did the same with 319 pulses left. For its bytes see [alarmStatus].
     */
    fun stopNextBolusAt(units: Double): Boolean = lock.withLock {
        nextBolusFaultAtPulses = (units / PULSE_UNITS).roundToInt()
        true
    }

    /**
     * The pod stops with a fault and starts its counters again: it reports 0 pulses given, 0 minutes, and 0 as the number
     * of the last programming command. [EmulatedPodState.deliveredBoluses] keeps what the pod really gave.
     *
     * As in a public fault report of a real Dash pod (nightscout/Trio#1259): fault 0x10 with fault minute 0. 13 seconds
     * before, that pod reported 61.95 U and minute 1334. It gave no bolus at that time. LoopKit/pod#32 describes more of
     * these faults, with minutes from 0 to 6.
     *
     * UNVERIFIED: a reset during a bolus, and that the minutes count on from 0 after the reset. For an Omnipod 5 pod all of
     * it is UNVERIFIED: LoopKit/pod#32 describes fault 0x34 with fault minute 0xffff, and fault 0x22 with fault minute 0 and
     * 0x7ff bolus pulses left, but has no bytes of them.
     *
     * Returns false for a pod that does not run.
     */
    fun resetWithFault(alarmType: Int = ALARM_RESET, faultMinute: Int = 0, bolusPulsesLeft: Int = 0): Boolean = lock.withLock {
        settle()
        val s = state
        if (!s.running) return@withLock false
        fault(alarmType, now())
        s.podStatusAtAlarm = s.podStatusAtAlarm or RESET_AT_ALARM
        s.alarmMinutes = faultMinute
        s.activatedAt = now()
        s.totalPulses = 0
        s.lastProgrammingSequence = 0
        s.bolusPulsesNotDelivered = bolusPulsesLeft
        s.activeAlerts = 0
        s.alertMinutes.fill(0)
        s.alertFiresAt.fill(0)
        s.alertEndsAt.fill(0)
        s.lowReservoirPulses = null
        changed()
        true
    }

    /**
     * The next pairing ends as done for the controller, but its key never gives a session. Seen on 2026-11-16 on a real
     * Omnipod 5 pod (firmware 9.0.4): the pairing ended as done, no session came up in that try or in a later one, and
     * the same pod then took a new pairing and worked.
     *
     * As on that pod: no session request is answered, and a scan still finds the pod as a new one. The real pod also
     * closed the link at each session request, at once the first time and after 4 s later on; here the link stays up
     * and the driver's wait runs out, which ends the same for the driver.
     *
     * UNVERIFIED: why, and what the real pod held. Here the pod keeps no key from that pairing.
     */
    fun loseNextPairingKey(): Boolean = lock.withLock {
        nextPairingKeyLost = true
        true
    }

    /**
     * The pod takes the next session request, but its answer does not arrive. The controller then does not know that the
     * pod has a new session number.
     */
    fun loseNextSessionAnswer(): Boolean = lock.withLock {
        nextSessionAnswerLost = true
        true
    }

    /**
     * Makes the activation of this pod too late, as if it woke up [minutes] minutes ago and was not used. See
     * [exceedActivationTime]. Returns false for a pod that runs, has a fault or is deactivated.
     */
    fun waitTooLongWithActivation(minutes: Int = ACTIVATION_LIMIT_MINUTES): Boolean = lock.withLock {
        settle()
        if (!activating()) return@withLock false
        state.activatedAt = now() - minutes * MINUTE_MS
        exceedActivationTime()
        changed()
        true
    }

    /** A new pod out of its box: a new address and serial, not paired, nothing running. */
    fun replaceWithNewPod() = lock.withLock {
        state = newPod()
        lostCommands.clear()
        lostAnswers.clear()
        nextBolusFaultAtPulses = null
        nextPairingKeyLost = false
        nextSessionAnswerLost = false
        changed()
    }

    /** As [replaceWithNewPod], but only when this pod is deactivated. Returns false, and changes nothing, for any other pod. */
    fun replaceDeactivatedPod(): Boolean = lock.withLock {
        if (state.podStatus != EmulatedPodState.STATUS_DEACTIVATED) return@withLock false
        replaceWithNewPod()
        true
    }

    fun snapshot(linkUp: Boolean): EmulatedPumpState = lock.withLock {
        settle()
        val s = state
        EmulatedPumpState(
            boluses = s.deliveredBoluses.toList(),
            bolusRunning = s.bolus?.priming == false,
            tempBasal = s.tempBasal?.let { EmulatedTempBasal(absolute = it.pulsesPerHour * PULSE_UNITS, percent = null) },
            suspended = s.suspended,
            reservoir = s.reservoirPulses * PULSE_UNITS,
            linkUp = linkUp,
            commands = s.commands,
            basal = s.basalPulsesPerSlot?.let { slots -> (0 until HOURS_PER_DAY).map { (slots[2 * it] + slots[2 * it + 1]) * PULSE_UNITS } }
        )
    }

    /**
     * The pod stopped with a fault. An Omnipod 5 pod then advertises another status, see
     * `BluetoothServiceUuids.O5_ADVERTISEMENT_STATUS_ATTENTION`. A real paired pod did it after a blockage (firmware 9.0.2,
     * 2026-12-31).
     *
     * An alert alone does not count:
     * - Three real new pods with the alert of slot 7 advertised the normal status. One of them had waited too long for its
     *   activation. Another new pod with this alert advertised the other status, and it is not known why (all in pull
     *   request 204 of loopandlearn OmnipodKit).
     * - A real paired pod had its expiration alert for more than 4 hours. A phone that listened for the other status all that
     *   time heard it only later, when the pod stopped at 80 hours (public report in pull request 2545 of LoopKit Loop).
     *
     * UNVERIFIED: a pod whose activation took too long after the pairing.
     */
    fun hasFault(): Boolean = lock.withLock {
        settle()
        state.faulted
    }

    fun saveState(): ByteArray = lock.withLock {
        settle()
        asText().encodeToByteArray()
    }

    private fun asText(): String = Json.encodeToString(EmulatedPodState.serializer(), state)

    private fun changed() {
        save?.invoke(asText())
    }

    // ---- Pairing, called by the transport ------------------------------------------------------------------------

    /**
     * The pairing ended: the pod keeps the long term key, the id the controller gave it ([podId]) and the id of the
     * controller ([controllerId]). An Omnipod 5 pod also keeps the key of the signatures ([controllerPublicKey]). Not after
     * [loseNextPairingKey], once.
     */
    fun paired(ltk: ByteArray, podId: Long? = null, controllerId: Long? = null, controllerPublicKey: ByteArray? = null) = lock.withLock {
        if (nextPairingKeyLost) {
            nextPairingKeyLost = false
            aapsLogger?.debug(LTag.PUMPEMULATOR, "Pod: the key of this pairing is lost")
            return@withLock
        }
        state.ltk = ltk
        state.sessionNumber = 0
        state.pairedPodId = podId?.toInt()
        state.pairedControllerId = controllerId?.toInt()
        state.controllerPublicKey = controllerPublicKey
        changed()
    }

    /**
     * A session request with the session number [number]. The pod takes it only when the number is higher than the last one
     * it took. Returns false when the pod refuses it: [PodSide] then answers with the last number the pod took.
     *
     * As real pods that a phone and a watch used in turn (public reports in pull request 2545 of LoopKit Loop, November
     * 2026): Dash pods (firmware 4.10.0 and 11.7.0) and an Omnipod 5 pod (firmware 12.0.2). The Omnipod 5 pod got 167,
     * answered with 169, and took the commands after that on the same link. A Dash pod also refused a number that was equal
     * to its last one.
     *
     * A pod also keeps the number of a session that did not start. A test build threw away the answer to number 8 of a real
     * Omnipod 5 pod (firmware 9.0.2, 2026-12-31). The pod refused a second 8 with 8 as its last number, and took 9.
     * UNVERIFIED for a Dash pod. See [loseNextSessionAnswer].
     */
    internal fun takeSessionNumber(number: Long): Boolean = lock.withLock {
        if (number <= state.sessionNumber) return@withLock false
        state.sessionNumber = number
        changed()
        true
    }

    /** True once after [loseNextSessionAnswer]. */
    internal fun sessionAnswerLost(): Boolean = lock.withLock { nextSessionAnswerLost.also { nextSessionAnswerLost = false } }

    // ---- Commands ------------------------------------------------------------------------------------------------

    /**
     * One command of the driver, as `Command.encoded` builds it: the pod id, the sequence number and length, the command
     * blocks and a CRC. Returns the answer in the same envelope, or null when the pod sends none.
     *
     * A lost command and a lost answer both give no answer. They differ in what the pod did: after a lost answer the pod
     * ran the command, and its "last programming command" number says so in the next status. That number is how the Dash
     * driver finds out.
     */
    fun handleCommand(encoded: ByteArray): ByteArray? = lock.withLock {
        settle()
        val s = state
        if (encoded.size < ENVELOPE_SIZE) return@withLock null
        val header = BigEndianByteBuffer.wrap(encoded)
        val podId = header.getInt()
        val lengthAndSequence = header.getShort().toInt() and 0xffff
        val sequence = (lengthAndSequence shr 10) and 0x0f
        val length = lengthAndSequence and 0x3ff
        val blocks = parseBlocks(encoded, HEADER_SIZE, min(HEADER_SIZE + length, encoded.size - CRC_SIZE))
        if (blocks.isEmpty()) return@withLock null
        // UNVERIFIED: no answer to other commands after Omnipod 5 deactivation, and to all commands after Dash deactivation.
        if (s.podStatus == EmulatedPodState.STATUS_DEACTIVATED &&
            (productId != PRODUCT_ID_OMNIPOD_5 || blocks[0].type != CMD_GET_STATUS ||
                blocks[0].body.firstOrNull()?.toInt() != STATUS_PAGE_ALARM)
        ) return@withLock null
        s.commands++

        val kind = kindOf(blocks)
        if (kind != null && lostCommands.firstOrNull() == kind) {
            lostCommands.removeFirst()
            aapsLogger?.debug(LTag.PUMPEMULATOR, "Pod: the command $kind is lost: ${encoded.toHex()}")
            return@withLock null
        }
        val answer = run(blocks, sequence)
        // Before the answer goes out: the driver must never know more of the pod than the saved text.
        changed()
        if (kind != null && lostAnswers.firstOrNull() == kind) {
            lostAnswers.removeFirst()
            aapsLogger?.debug(LTag.PUMPEMULATOR, "Pod: the answer to $kind is lost")
            return@withLock null
        }
        envelope(podId, sequence, answer)
    }

    /** True for a command that an Omnipod 5 pod takes only with a signature of its controller, see [SIGNED_COMMANDS]. */
    internal fun needsSignature(encoded: ByteArray): Boolean =
        encoded.size >= ENVELOPE_SIZE && parseBlocks(encoded, HEADER_SIZE, encoded.size - CRC_SIZE).any { it.type in SIGNED_COMMANDS }

    private fun run(blocks: List<Block>, sequence: Int): ByteArray {
        val s = state
        val first = blocks[0]
        // An Omnipod 5 (firmware 12.0.2) returned this NAK on an alarm status read after deactivation on 2026-11-27.
        if (s.podStatus == EmulatedPodState.STATUS_DEACTIVATED) return nak(NAK_ILLEGAL_COMMAND_STATE)
        if (s.faulted && first.type != CMD_DEACTIVATE) return alarmStatus()
        if (s.podStatus == EmulatedPodState.STATUS_ACTIVATION_TIME_EXCEEDED && first.type !in TAKEN_AFTER_ACTIVATION_TIME) return alarmStatus()
        when (first.type) {
            CMD_GET_VERSION    -> return versionAnswer(first.body)
            CMD_SET_UNIQUE_ID  -> {
                // The next status of a real Dash pod had the number of this command (2026-12-26).
                s.lastProgrammingSequence = sequence
                return setUniqueId(first.body)
            }
            CMD_GET_STATUS     -> return when (first.body.firstOrNull()?.toInt()) {
                STATUS_PAGE_DEFAULT -> defaultStatus()
                STATUS_PAGE_ALARM   -> alarmStatus()
                STATUS_PAGE_ALERTS  -> triggeredAlerts()
                STATUS_PAGE_TIME    -> activationTime()
                // A real Omnipod 5 pod (firmware 7.5.1, 2026-12-16) and a real Dash pod (firmware 4.10.0, 2026-12-17)
                // answered a status read for page 0xff with this NAK and went on as before. The drivers ask for no
                // other page.
                else                -> nak(NAK_ILLEGAL_PARAM)
            }

            CMD_PROGRAM_INSULIN -> {
                val program = blocks.getOrNull(1) ?: return nak(NAK_ILLEGAL_PARAM)
                when (program.type) {
                    CMD_PROGRAM_BOLUS      -> {
                        if (s.bolus != null) {
                            // See startBolus: the pod stops for good, and does not take the number of this command.
                            fault(ALARM_ILLEGAL_PUMP_STATE, now())
                            return alarmStatus()
                        }
                        if (!startBolus(program.body)) return nak(NAK_ILLEGAL_COMMAND_STATE)
                    }
                    CMD_PROGRAM_TEMP_BASAL -> {
                        if (s.tempBasal != null && productId == PRODUCT_ID_OMNIPOD_5) {
                            // See startTempBasal: the pod stops for good. The number of the last programming command
                            // stays that of the command before.
                            fault(ALARM_ILLEGAL_PUMP_STATE, now())
                            return alarmStatus()
                        }
                        if (!startTempBasal(first.body, program.body)) return nak(NAK_ILLEGAL_COMMAND_STATE)
                    }
                    CMD_PROGRAM_BASAL      -> setBasal(first.body, program.body)
                    else                   -> return nak(NAK_ILLEGAL_PARAM)
                }
            }

            CMD_STOP_DELIVERY  -> {
                stopDelivery(first.body.getOrNull(NONCE_SIZE)?.toInt() ?: 0)
                // A suspend is a stop of everything with the "suspend ended" alert programmed in the same message.
            }

            CMD_SILENCE_ALERTS -> {
                // Only the slots of the mask: with two alerts active, a real Dash pod silenced the one it was asked
                // for and kept the other (firmware 4.10.0, 2026-12-11, RealDashPodResponseTest).
                val mask = first.body.getOrNull(NONCE_SIZE)?.toInt() ?: 0
                s.activeAlerts = s.activeAlerts and mask.inv() and 0xff
                // A real Omnipod 5 pod set the minute of a silenced slot back to 0 (2026-12-27, seen two times). An alert that
                // ended by itself kept its minute (2026-12-28). UNVERIFIED for a Dash pod: its driver does not ask for them.
                for (slot in s.alertMinutes.indices) if (mask and (1 shl slot) != 0) s.alertMinutes[slot] = 0
            }

            CMD_PROGRAM_ALERTS -> programAlerts(first.body)
            CMD_PROGRAM_BEEPS  -> s.beepCommands++
            CMD_DEACTIVATE     -> {
                // UNVERIFIED: the answer of a pod whose activation took too long.
                val withAlarmStatus = s.faulted || s.podStatus == EmulatedPodState.STATUS_ACTIVATION_TIME_EXCEEDED
                deactivate()
                if (withAlarmStatus) {
                    s.lastProgrammingSequence = sequence
                    return alarmStatus()
                }
            }
            else               -> return nak(NAK_ILLEGAL_PARAM)
        }
        // A real Dash pod moved its last programming sequence for an alert setting and a test beep (firmware 4.10.0,
        // 2026-12-09) and for a silence of alerts (2026-12-11, all in RealDashPodResponseTest), as the insulin
        // commands, the stop and the deactivation do. A real Omnipod 5 pod did so for an alert setting and a test beep
        // (firmware 9.0.3, 2026-12-11) and for a silence of alerts (the same pod, 2026-12-13, seen by nl-ruud).
        // The drivers do not depend on the answer: both send none of these commands while a dose command waits for
        // its confirmation.
        s.lastProgrammingSequence = sequence
        return defaultStatus()
    }

    /**
     * Keeps what the controller programs for each alert slot. After the nonce come 6 bytes for each alert, as
     * `AlertConfiguration` in the driver writes them: the slot in the high 4 bits of the first byte, bit 3 for "on",
     * bit 2 for a trigger on the reservoir, bit 0 and the second byte for the duration in minutes, and the trigger in
     * bytes 2 and 3. The timers of [TIMER_SLOTS] and the low reservoir alert fire by themselves: see [settleAlerts] and
     * [fireLowReservoirAt].
     */
    private fun programAlerts(body: ByteArray) {
        var at = NONCE_SIZE
        while (at + ALERT_SIZE <= body.size) {
            val first = body[at].toInt() and 0xff
            val slot = first shr 4
            if (slot < state.alertEnabled.size) {
                state.alertEnabled[slot] = first and 0x08 != 0
                state.alertTrigger[slot] = ((body[at + 2].toInt() and 0xff) shl 8) or (body[at + 3].toInt() and 0xff)
                if (slot in TIMER_SLOTS) {
                    state.activeAlerts = state.activeAlerts and (1 shl slot).inv()
                    val duration = ((first and 0x01) shl 8) or (body[at + 1].toInt() and 0xff)
                    val fires = if (state.alertEnabled[slot] && first and 0x04 == 0) now() + state.alertTrigger[slot] * MINUTE_MS else 0
                    state.alertFiresAt[slot] = fires
                    state.alertEndsAt[slot] = if (fires != 0L && duration != 0) fires + duration * MINUTE_MS else 0
                } else if (slot == ALERT_LOW_RESERVOIR_SLOT) {
                    state.activeAlerts = state.activeAlerts and ALERT_LOW_RESERVOIR.inv()
                    state.alertFiresAt[slot] = 0
                    state.lowReservoirPulses =
                        if (state.alertEnabled[slot] && first and 0x04 != 0) state.alertTrigger[slot] * PULSES_PER_TENTH_UNIT else null
                    fireLowReservoirAt(now())
                }
            }
            at += ALERT_SIZE
        }
    }

    /** The command by what it does, for the lost command and lost answer hooks. Only of a pod in use: not the priming. */
    private fun kindOf(blocks: List<Block>): EmulatedCommand? {
        val first = blocks[0]
        return when (first.type) {
            CMD_GET_STATUS      -> EmulatedCommand.STATUS
            CMD_PROGRAM_INSULIN -> when (blocks.getOrNull(1)?.type) {
                CMD_PROGRAM_BOLUS      -> EmulatedCommand.BOLUS_START.takeIf { state.running }
                CMD_PROGRAM_TEMP_BASAL -> EmulatedCommand.TEMP_BASAL_START
                CMD_PROGRAM_BASAL      -> EmulatedCommand.BASAL_PROFILE.takeIf { state.running }
                else                   -> null
            }

            CMD_STOP_DELIVERY   -> when ((first.body.getOrNull(NONCE_SIZE)?.toInt() ?: 0) and STOP_ALL) {
                STOP_BOLUS      -> EmulatedCommand.BOLUS_STOP
                STOP_TEMP_BASAL -> EmulatedCommand.TEMP_BASAL_STOP
                else            -> null
            }

            else                -> null
        }
    }

    private fun setUniqueId(body: ByteArray): ByteArray {
        val s = state
        if (body.size >= 4) s.uniqueId = BigEndianByteBuffer.wrap(body, 0, 4).getInt()
        // A pod that waited too long takes its id, but keeps its status and its minutes: see [exceedActivationTime].
        if (s.podStatus != EmulatedPodState.STATUS_ACTIVATION_TIME_EXCEEDED) {
            s.activatedAt = now()
            s.podStatus = EmulatedPodState.STATUS_UID_SET
        }
        // 011B 1388 10 08 34 0A 50 040A00 010300 04 03 <lot> <sequence> <id>, as in SetUniqueIdResponseTest.
        return BigEndianByteBuffer.allocate(SET_UNIQUE_ID_ANSWER_SIZE)
            .put(0x01.toByte()).put(0x1b.toByte())
            .putShort(PULSE_VOLUME)
            .put(PULSE_RATE).put(PRIME_PULSE_RATE)
            .put(EmulatedPodState.PRIME_PULSES.toByte()).put(EmulatedPodState.CANNULA_PULSES.toByte())
            .put(POD_LIFE_HOURS)
            .put(FIRMWARE).put(BLE_FIRMWARE).put(productId.toByte())
            .put(s.podStatus.toByte())
            .putInt(s.lotNumber).putInt(s.podSequenceNumber)
            .putInt(s.uniqueId ?: NO_ID)
            .array()
    }

    private fun versionAnswer(body: ByteArray): ByteArray {
        val s = state
        // 0115 040A00 010300 04 02 <lot> <sequence> 00 <id of the command>, as in VersionResponseTest.
        return BigEndianByteBuffer.allocate(VERSION_ANSWER_SIZE)
            .put(0x01.toByte()).put(0x15.toByte())
            .put(FIRMWARE).put(BLE_FIRMWARE).put(productId.toByte())
            .put(s.podStatus.toByte())
            .putInt(s.lotNumber).putInt(s.podSequenceNumber)
            .put(0.toByte()) // rssi and gain
            .putInt(if (body.size >= 4) BigEndianByteBuffer.wrap(body, 0, 4).getInt() else NO_ID)
            .array()
    }

    /**
     * A bolus: tenth pulses and the time between two tenth pulses. Before the pod runs, this is one of the two priming
     * steps.
     *
     * A pod that gives a bolus does not refuse another one: it stops for good with fault 0x31. A field report of a real Dash
     * pod says so (LoopKit/pod#38). The other bolus came 15 s into the bolus of the cannula step. The alarm status kept the
     * number of the command before, and said that 37 pulses of the running bolus were not given. The caller does that.
     * UNVERIFIED for an Omnipod 5 pod, but one did the same for a second temp basal: see [startTempBasal]. The drivers never
     * send a bolus then.
     */
    private fun startBolus(body: ByteArray): Boolean {
        val s = state
        if (s.bolus != null || body.size < BOLUS_BODY_MIN) return false
        val buffer = BigEndianByteBuffer.wrap(body, 1, 6)
        val pulses = (buffer.getShort().toInt() and 0xffff) / TENTHS
        val pulseMs = buffer.getInt() / USEC_OF_TENTH_PULSE_TO_MS_OF_PULSE
        val priming = !s.running
        s.bolus = RunningPodBolus(now(), pulses, pulseMs.toLong(), priming).also {
            if (!priming) {
                it.faultAtPulses = nextBolusFaultAtPulses
                nextBolusFaultAtPulses = null
                s.bolusPulsesNotDelivered = 0
            }
        }
        if (priming) {
            s.podStatus = if (s.podStatus < EmulatedPodState.STATUS_BASAL_PROGRAM_SET) EmulatedPodState.STATUS_ENGAGING_CLUTCH_DRIVE
            else EmulatedPodState.STATUS_PRIMING
        }
        return true
    }

    /**
     * A temp basal. The duration is the slot count of the 0x1a block, the rate comes from the time between two tenth
     * pulses of the 0x16 block. The driver always cancels a running temp basal first.
     *
     * A real Omnipod 5 pod (firmware 7.5.1) that ran a temp basal did not refuse a new one, sent by a test build with
     * no cancel first on 2026-12-16: it stopped for good with fault 0x31, and its answer was the alarm status. The
     * caller does that for an Omnipod 5 pod. UNVERIFIED for a Dash pod: here it refuses the command with a NAK.
     */
    private fun startTempBasal(insulin: ByteArray, program: ByteArray): Boolean {
        val s = state
        if (s.tempBasal != null || insulin.size <= SLOT_COUNT_OFFSET || program.size < PROGRAM_BODY_MIN) return false
        val slots = insulin[SLOT_COUNT_OFFSET].toInt() and 0xff
        val timer = tenthTimer(program, pulsesPerSlot = null) ?: return false
        // The top bit marks a rate of zero: then the delay is only the length of a slot.
        val pulsesPerHour = if (!timer.insulin[0]) 0.0 else (USEC_PER_HOUR / TENTHS / timer.tickUs[0] * 1000.0).roundToLong() / 1000.0
        s.tempBasal = RunningPodTempBasal(pulsesPerHour, now() + slots * SLOT_MS, timer)
        return true
    }

    /**
     * The basal program. The table of the 0x1a block gives the pulses per half hour, for runs of half hours: that is
     * what the screens show. The pod gives its pulses by the timer of the 0x13 block: see [settleBasal].
     */
    private fun setBasal(insulin: ByteArray, program: ByteArray) {
        val s = state
        if (insulin.size < BASAL_TABLE_OFFSET) return
        val slots = IntArray(SLOTS_PER_DAY)
        var slot = 0
        var at = BASAL_TABLE_OFFSET
        while (at + 1 < insulin.size && slot < SLOTS_PER_DAY) {
            val b0 = insulin[at].toInt() and 0xff
            val count = (b0 shr 4) + 1
            val extraAlternatePulse = b0 and 0x08 != 0
            val pulses = ((b0 and 0x03) shl 8) or (insulin[at + 1].toInt() and 0xff)
            for (n in 0 until count) {
                if (slot >= SLOTS_PER_DAY) break
                // Every second half hour of the run gets one pulse more, for a rate with an odd number of pulses per hour.
                slots[slot++] = pulses + if (extraAlternatePulse && n % 2 == 1) 1 else 0
            }
            at += 2
        }
        s.basalPulsesPerSlot = slots
        s.basalTimer = tenthTimer(program, slots)
        s.suspended = false
        if (s.podStatus == EmulatedPodState.STATUS_CLUTCH_DRIVE_ENGAGED) s.podStatus = EmulatedPodState.STATUS_BASAL_PROGRAM_SET
    }

    /**
     * The timer of a 0x13 (basal) or 0x16 (temp basal) block: the reminder (1 byte), the element that runs now (1), its
     * tenth pulses left (2) and the microseconds until the next tenth pulse (4). Then 6 bytes for each element: its
     * tenth pulses (2) and the microseconds between two of them (4). The top bit of that delay marks an element of
     * 0 U/h. For a temp basal its first 2 bytes are then the number of half hours, one tick each. A basal element of
     * 0 U/h says no length: it is as long as the run of half hours with no pulse in [pulsesPerSlot] where it starts.
     * UNVERIFIED: a basal element of 0 U/h. The Dash driver sends none, as its lowest basal rate is 0.05 U/h.
     */
    private fun tenthTimer(program: ByteArray, pulsesPerSlot: IntArray?): PodTenthTimer? {
        val count = (program.size - PROGRAM_FIRST_ELEMENT) / ELEMENT_SIZE
        if (count <= 0) return null
        val head = BigEndianByteBuffer.wrap(program, 1, PROGRAM_FIRST_ELEMENT - 1)
        val element = head.get().toInt() and 0xff
        val left = head.getShort().toInt() and 0xffff
        val delayUs = (head.getInt() and Int.MAX_VALUE).toLong()
        if (element >= count) return null
        val ticks = IntArray(count)
        val tickUs = LongArray(count)
        val insulin = BooleanArray(count)
        var startUs = 0L
        for (i in 0 until count) {
            val buffer = BigEndianByteBuffer.wrap(program, PROGRAM_FIRST_ELEMENT + i * ELEMENT_SIZE, ELEMENT_SIZE)
            val tenths = buffer.getShort().toInt() and 0xffff
            val delay = buffer.getInt()
            tickUs[i] = (delay and Int.MAX_VALUE).toLong()
            if (tickUs[i] <= 0) return null
            insulin[i] = delay >= 0
            ticks[i] = if (insulin[i] || pulsesPerSlot == null) tenths else slotsWithoutPulses(pulsesPerSlot, (startUs / SLOT_US).toInt())
            startUs += ticks[i] * tickUs[i]
        }
        return PodTenthTimer(ticks, tickUs, insulin, element, left.coerceAtLeast(1), now() * US_PER_MS + delayUs)
    }

    private fun slotsWithoutPulses(pulsesPerSlot: IntArray, from: Int): Int {
        var slot = from
        while (slot < pulsesPerSlot.size && pulsesPerSlot[slot] == 0) slot++
        return (slot - from).coerceAtLeast(1)
    }

    private fun stopDelivery(flags: Int) {
        val s = state
        if (flags and STOP_BOLUS != 0) s.bolus?.let { endBolus(it) }
        if (flags and STOP_TEMP_BASAL != 0) s.tempBasal = null
        if (flags and STOP_BASAL != 0) {
            s.suspended = true
            // The basal program stops: only a new one starts the basal again, with a new timer.
            s.basalTimer = null
        }
    }

    /**
     * A deactivated pod answers the deactivate command with a default status that says "deactivated" and
     * "suspended": seen on 2026-11-15 on a Dash pod (firmware 11.7.0) and an Omnipod 5 pod (firmware 9.0.4).
     *
     * A pod with a fault answers with its alarm status, which says "deactivated" and keeps the fault: seen on
     * 2026-12-16 on an Omnipod 5 pod (firmware 7.5.1, fault 0x31) and on 2026-12-24 on a Dash pod (firmware 4.10.0, fault
     * 0x18). The caller does that.
     */
    private fun deactivate() {
        val s = state
        s.bolus?.let { endBolus(it) }
        s.tempBasal = null
        s.suspended = true
        s.podStatus = EmulatedPodState.STATUS_DEACTIVATED
        s.alertFiresAt.fill(0)
        s.alertEndsAt.fill(0)
        s.lowReservoirPulses = null
    }

    // ---- Time ----------------------------------------------------------------------------------------------------

    /**
     * Brings the pod up to the present: the pulses of the bolus, of the basal and of the temp basal, and their ends.
     *
     * A running pod stops at 80 hours, in minute 4800, with the fault "pump expired": as two real Dash pods did (firmware
     * 4.10.0, 2026-12-12, and 11.7.0, 2026-11-22), and a real Omnipod 5 pod (firmware 12.0.2, 2026-11-05). The last two
     * are from public reports in pull request 2545 of LoopKit Loop. Another real Omnipod 5 pod had a fault before its 80
     * hours. It kept its first fault, and its minutes went on.
     */
    private fun settle() {
        val s = state
        val endOfLife = if (s.running && s.activatedAt != 0L) s.activatedAt + POD_LIFE_HOURS * MINUTES_PER_HOUR * MINUTE_MS else Long.MAX_VALUE
        val nowMs = min(now(), endOfLife)
        s.bolus?.let { bolus ->
            val due = min(bolus.pulses.toLong(), (nowMs - bolus.startedAt) / bolus.pulseMs.coerceAtLeast(1)).toInt()
            val faultAt = bolus.faultAtPulses
            if (faultAt != null && due >= faultAt) {
                give(faultAt - bolus.givenPulses)
                bolus.givenPulses = faultAt
                val at = bolus.startedAt + faultAt * bolus.pulseMs
                settleBasal(at)
                fault(ALARM_OCCLUDED, at)
            } else {
                // NOT AS A REAL POD: real pods counted 44 to 46 pulses after the first priming step and 10 more after
                // the cannula step, not 52 and 62 as here. See `endBolus`.
                val before = s.reservoirPulses
                val given = give(due - bolus.givenPulses)
                s.lowReservoirPulses?.let { limit ->
                    fireLowReservoirAt(bolus.startedAt + (bolus.givenPulses + (before - limit).coerceAtLeast(0)) * bolus.pulseMs)
                }
                if (isEmpty()) {
                    bolus.givenPulses += given
                    fault(ALARM_EMPTY_RESERVOIR, bolus.startedAt + bolus.givenPulses * bolus.pulseMs)
                } else bolus.givenPulses = due
                if (due >= bolus.pulses && !s.faulted) endBolus(bolus)
            }
        }
        settleBasal(nowMs)
        settleRunningStatus()
        if (nowMs == endOfLife) fault(ALARM_PUMP_EXPIRED, endOfLife)
        settleAlerts()
    }

    /** The pod is on its way from its box to its first basal: it does not run yet, and nothing stopped it. */
    private fun activating(): Boolean =
        !state.running && !state.faulted &&
            state.podStatus != EmulatedPodState.STATUS_DEACTIVATED && state.podStatus != EmulatedPodState.STATUS_ACTIVATION_TIME_EXCEEDED

    /**
     * The activation took too long, and the pod cannot be used any more.
     *
     * As a real Dash pod that woke up 9 hours before its activation (firmware 11.7.0, Bluetooth firmware 1.6.0, 2026-12-26,
     * log from olorinmaia): it answers the version command, the unique id command and a status read as before, with this pod
     * status. It takes no alert setting and no bolus. It answers them
     * with the alarm status, which has no fault code. The alert of slot 7 is active, also when the driver did not program it.
     *
     * A real new Omnipod 5 pod that was filled about 12 hours before (firmware 6.0.0, public log in pull request 204 of
     * loopandlearn OmnipodKit, November 2026) could still be paired. It answered the version command with this pod status, and
     * its alert of slot 7 was active. That app then stopped, so the other answers of an Omnipod 5 pod are UNVERIFIED.
     *
     * UNVERIFIED: when it starts. Here it starts when the timer of slot 7 ends before the pod runs (the driver sets it to
     * 5 minutes and then 55), and with [waitTooLongWithActivation]. A real pod also has a limit before it is paired.
     * UNVERIFIED too: the deactivation of such a pod.
     */
    private fun exceedActivationTime() {
        val s = state
        s.podStatus = EmulatedPodState.STATUS_ACTIVATION_TIME_EXCEEDED
        s.activeAlerts = s.activeAlerts or (1 shl EXPIRATION_SLOT)
        s.bolus = null
        s.basalTimer = null
        s.alertFiresAt.fill(0)
        s.alertEndsAt.fill(0)
        s.lowReservoirPulses = null
    }

    /**
     * Lets the low reservoir alert fire when the reservoir is at its limit. [at] is the phone time of the pulse or of the
     * alert command.
     *
     * As real pods did: a Dash pod (2026-12-20 and 2026-12-21) and an Omnipod 5 pod (2026-12-26) raised it by themselves.
     * The Omnipod 5 pod got the alert again when less was left than its limit (2026-12-27). The answer to that command did
     * not have the alert, the next status had it, and its minute was that of the command. After a silence it did not come
     * back until a new alert command. "At its limit" is exact: with a limit of 920 pulses, the Omnipod 5 pod had no alert at
     * 921 pulses and had it at 920. So here it goes through [EmulatedPodState.alertFiresAt], as the timers do.
     */
    private fun fireLowReservoirAt(at: Long) {
        val s = state
        val limit = s.lowReservoirPulses ?: return
        if (s.reservoirPulses > limit) return
        s.lowReservoirPulses = null
        s.alertFiresAt[ALERT_LOW_RESERVOIR_SLOT] = at
    }

    private fun settleRunningStatus() {
        val s = state
        if (!s.running) return
        s.podStatus = if (s.reservoirPulses < EmulatedPodState.REPORTED_RESERVOIR_PULSES) EmulatedPodState.STATUS_RUNNING_BELOW_MIN_VOLUME
        else EmulatedPodState.STATUS_RUNNING_ABOVE_MIN_VOLUME
    }

    /**
     * The alerts with a timer: they fire at their time, and end by themselves after their duration if they have one.
     *
     * As a real Dash pod did (firmware 4.10.0, 2026-12-23 and 2026-12-24, status read each 45 s around each alert):
     * - The timer counts from the command, not from the activation. The pod got the three expiry alerts in pod minute 3,
     *   with the triggers 4076, 4316 and 4736. They were not active in the minutes 4078, 4318 and 4738, and active in the
     *   minutes 4079, 4319 and 4739.
     * - The activation reminder has a trigger of 5 minutes. Another Dash pod reported it after almost six (2026-12-01).
     * - The expiration alert had a duration of 420 minutes. It was active in minute 4738 and not in minute 4739. The
     *   alerts with duration 0 stay until they are silenced.
     *
     * An Omnipod 5 pod did the same (2026-12-27 and 2026-12-28). It got the triggers 1420 (duration 420) and 1840 in pod
     * minute 2900. The first alert came in minute 4320. In minute 4740 it ended and the second one came.
     *
     * A pod with a fault fires no new alert here.
     */
    private fun settleAlerts() {
        val s = state
        val until = if (s.faulted) s.activatedAt + s.alarmMinutes * MINUTE_MS else now()
        for (slot in s.alertFiresAt.indices) {
            val fires = s.alertFiresAt[slot]
            if (fires != 0L && until >= fires) {
                s.activeAlerts = s.activeAlerts or (1 shl slot)
                s.alertMinutes[slot] = minutesSince(fires)
                s.alertFiresAt[slot] = 0
            }
            val ends = s.alertEndsAt[slot]
            if (ends != 0L && until >= ends) {
                s.activeAlerts = s.activeAlerts and (1 shl slot).inv()
                s.alertEndsAt[slot] = 0
                if (slot == EXPIRATION_SLOT && activating()) {
                    exceedActivationTime()
                    return
                }
            }
        }
    }

    /**
     * The pulses of the basal and of the temp basal until [until], and the end of the temp basal.
     *
     * As a real Dash pod did (firmware 4.10.0, 2026-12-20, status read each minute and each 3 to 15 s around a pulse):
     * - The pod counts tenth pulses and gives a whole pulse at each tenth tenth pulse.
     * - The basal program has its own timer, set by the basal program command: [tenthTimer]. The driver puts its tenth
     *   pulses on the phone's half hours: at 0.20 U/h one each 90 s from :00 and :30. The count of tenth pulses goes on
     *   from one basal rate to the next. The first whole pulse after a basal program came at its tenth tenth pulse.
     * - A temp basal has a timer of its own that starts at its command, with no tenth pulses yet. Its first whole pulse
     *   came one whole pulse interval after the command (0.40 U/h: 7.5 minutes, then 15) and about 2 s later in the
     *   status. When the temp basal ends, its tenth pulses that were not yet a whole pulse are lost.
     * - The basal timer goes on while a temp basal runs, but its pulses in that time are not given. After a cancel the
     *   basal pulse came at the time the basal timer gave it, also at the first tenth pulse after the cancel.
     *
     * Also seen on 163 temp basals on real Dash and Omnipod 5 pods (2026-12-08 to 2026-12-13): each status answer during
     * a temp basal had floor(time since its start / time between two pulses) pulses of it.
     *
     * So the basal that AAPS counts and the basal the pod gives can differ by up to one pulse after a temp basal change.
     *
     * NOT AS A REAL POD: the clock of the real Dash pod ran about 6.5 s per hour slow against the phone (0.18 %): its
     * minute count and its basal pulses moved later by that much. A real Omnipod 5 pod was about 1.1 s per hour slow
     * (2026-12-25 to 2026-12-28). Here the pod keeps the phone's time.
     *
     * The basal timer of a real Omnipod 5 pod works the same (firmware 9.0.2, 2026-12-25, 0.20 U/h). The first basal pulse
     * came at the tenth tenth pulse after the basal program. After a temp basal was cancelled between two pulses, the next basal pulse came at
     * the time of the basal timer.
     */
    private fun settleBasal(until: Long) {
        val s = state
        if (s.faulted || s.podStatus == EmulatedPodState.STATUS_DEACTIVATED) {
            s.tempBasal?.let { if (until >= it.endsAt) s.tempBasal = null }
            return
        }
        val untilUs = until * US_PER_MS
        while (true) {
            val basal = s.basalTimer
            val temp = s.tempBasal
            val basalAt = basal?.nextTickUs ?: Long.MAX_VALUE
            val tempAt = temp?.timer?.nextTickUs ?: Long.MAX_VALUE
            val tempEndAt = temp?.let { it.endsAt * US_PER_MS } ?: Long.MAX_VALUE
            val at = minOf(basalAt, tempAt, tempEndAt)
            if (at > untilUs) break
            when {
                // The last tick of a temp basal comes at its end, and still counts.
                temp != null && tempAt == at  -> if (temp.timer.tick()) give(1)
                temp != null && tempEndAt == at -> s.tempBasal = null
                basal != null                 -> if (basal.tick() && temp == null && !s.suspended) give(1)
            }
            fireLowReservoirAt(at / US_PER_MS)
            if (isEmpty()) {
                fault(ALARM_EMPTY_RESERVOIR, at / US_PER_MS)
                return
            }
        }
    }

    /**
     * Gives [pulses], or what the pod still has. Returns the pulses given.
     *
     * The pod goes on after it reports an empty reservoir, until [EmulatedPodState.pulsesAfterZero] are given too. Then
     * it stops with the fault "empty reservoir": see [isEmpty]. That the fault comes with the last pulse, and not with
     * the first pulse it cannot give, is a choice: the pod reports only the minute of the fault.
     * Seen on a real Dash pod (2026-12-24) and on a real Omnipod 5 pod (2026-12-28).
     */
    private fun give(pulses: Int): Int {
        if (pulses <= 0) return 0
        val s = state
        val reported = min(pulses, s.reservoirPulses)
        val afterZero = min(pulses - reported, s.pulsesAfterZero)
        s.reservoirPulses -= reported
        s.pulsesAfterZero -= afterZero
        s.totalPulses += reported + afterZero
        return reported + afterZero
    }

    /** The pod runs and has no pulse left, also not after the 0 it reports. */
    private fun isEmpty(): Boolean =
        state.running && state.reservoirPulses == 0 && state.pulsesAfterZero == 0

    private fun endBolus(bolus: RunningPodBolus) {
        val s = state
        s.bolus = null
        if (bolus.priming) {
            // Not as a real pod: here all 52 pulses of the first priming step are counted in the total. A real pod
            // counted fewer, and the number does not follow the kind of pod: 46 on a Dash pod (firmware 4.10.0,
            // 2026-12-08, see `RealDashPodResponseTest`) and on an Omnipod 5 pod (9.0.4, 2026-12-12); 45 on a Dash
            // pod (11.7.0, 2026-12-12) and on three Omnipod 5 pods (12.0.2, 2026-11-27, 7.5.1, 2026-12-13, and 9.0.2,
            // 2026-12-25), and 44 on another Dash pod (11.7.0, 2026-11-22). The pulses of the cannula step were all counted on
            // each of them. UNVERIFIED: why.
            if (bolus.givenPulses >= bolus.pulses) {
                s.podStatus = if (s.podStatus == EmulatedPodState.STATUS_ENGAGING_CLUTCH_DRIVE) EmulatedPodState.STATUS_CLUTCH_DRIVE_ENGAGED
                else EmulatedPodState.STATUS_RUNNING_ABOVE_MIN_VOLUME
            }
            return
        }
        s.bolusPulsesNotDelivered = bolus.pulses - bolus.givenPulses
        if (bolus.givenPulses > 0) s.deliveredBoluses += bolus.givenPulses * PULSE_UNITS
    }

    private fun fault(alarmType: Int, at: Long) {
        val s = state
        if (s.faulted) return
        s.bolusAtAlarm = s.bolus?.priming == false
        s.bolus?.let {
            endBolus(it)
            // Also for a priming step: see [startBolus].
            s.bolusPulsesNotDelivered = it.pulses - it.givenPulses
        }
        s.tempBasal = null
        settleRunningStatus()
        s.podStatusAtAlarm = s.podStatus
        s.alarmType = alarmType
        s.alarmMinutes = minutesSince(at)
        s.podStatus = EmulatedPodState.STATUS_ALARM
        aapsLogger?.debug(LTag.PUMPEMULATOR, "Pod: fault $alarmType")
    }

    private fun minutesSince(at: Long): Int =
        if (state.activatedAt == 0L) 0 else ((at - state.activatedAt) / MINUTE_MS).toInt().coerceIn(0, MAX_MINUTES)

    // ---- Answers -------------------------------------------------------------------------------------------------

    // A Dash (11.7.0) on 2026-03-28 and an Omnipod 5 (12.0.2) on 2026-11-27 reported a bolus and basal during insertion.
    private fun deliveryStatus(): Int {
        val s = state
        val bolus = s.bolus
        return when {
            s.faulted || s.podStatus == EmulatedPodState.STATUS_DEACTIVATED ||
                s.podStatus == EmulatedPodState.STATUS_ACTIVATION_TIME_EXCEEDED -> DELIVERY_SUSPENDED
            bolus != null && bolus.priming && s.podStatus != EmulatedPodState.STATUS_PRIMING -> DELIVERY_PRIMING
            bolus != null && s.tempBasal != null                             -> DELIVERY_BOLUS_AND_TEMP_BASAL
            bolus != null                                                    -> DELIVERY_BOLUS_AND_BASAL
            s.tempBasal != null                                              -> DELIVERY_TEMP_BASAL
            s.basalPulsesPerSlot == null || s.suspended                      -> DELIVERY_SUSPENDED
            else                                                             -> DELIVERY_BASAL
        }
    }

    // Both pods reported remaining pulses at the start of each priming step.
    private fun bolusPulsesLeft(): Int =
        state.bolus?.let { it.pulses - it.givenPulses } ?: state.bolusPulsesNotDelivered

    /** Above 50 U the pod only says "more than 50 U": all bits set. */
    private fun reportedReservoir(): Int =
        if (state.reservoirPulses > EmulatedPodState.REPORTED_RESERVOIR_PULSES) RESERVOIR_ABOVE_50 else state.reservoirPulses

    /** The 10 byte status, as `DefaultStatusResponse` reads it. */
    private fun defaultStatus(): ByteArray {
        val s = state
        val first = ((s.totalPulses and 0x1fff) shl 15) or ((s.lastProgrammingSequence and 0x0f) shl 11) or (bolusPulsesLeft() and 0x7ff)
        val last = ((s.activeAlerts and 0xff) shl 23) or ((minutesSince(now()) and 0x1fff) shl 10) or (reportedReservoir() and 0x3ff)
        return BigEndianByteBuffer.allocate(DEFAULT_STATUS_SIZE)
            .put(0x1d.toByte())
            .put(((deliveryStatus() shl 4) or (s.podStatus and 0x0f)).toByte())
            .putInt(first)
            .putInt(last)
            .array()
    }

    /**
     * The 24 byte status with the fault, as `AlarmStatusResponse` reads it.
     *
     * Compared with the answers of real pods: Dash pods that stopped at 80 hours and empty (firmware 4.10.0, 2026-12-12
     * and 2026-12-24, `RealDashPodResponseTest`), another Dash pod at 80 hours (11.7.0, 2026-11-22), an empty Omnipod 5
     * pod (2026-12-28), and an Omnipod 5 pod that stopped at 80 hours (firmware 12.0.2, 2026-11-05). For the same state
     * the bytes are the same, but not these three:
     * - Byte 21 is 0 here, as on those Dash pods and on the Omnipod 5 pods with fault 0x31 (firmware 7.5.1) and at 80 hours.
     *   The empty Omnipod 5 pod had 1. In the answer to the deactivation, a Dash pod (firmware 11.7.0) had 0x55 and an
     *   Omnipod 5 pod (firmware 12.0.2) had 0x0d, and both had 0 in their answers before it.
     * - The last two bytes have a value that differs for each pod. The drivers do not use it. Here it is that of the empty
     *   Dash pod. The two bytes change places at each answer, as on all pods that answered more than once.
     *
     * Byte 18 is 0 also for a blockage, and bit 0x10 of byte 19 says that a bolus ran when the fault came. Both come from
     * public fault reports of Dash pods, and a real Omnipod 5 pod with a blockage during a bolus (firmware 9.0.2,
     * 2026-12-31) had the same. That pod also had bit 0x40 in byte 19, which those Dash pods did not have: see
     * [BLOCKAGE_ON_OMNIPOD_5].
     */
    private fun alarmStatus(): ByteArray {
        val s = state
        val last = if (s.alarmStatusSwapped) ALARM_STATUS_END_SWAPPED else ALARM_STATUS_END
        s.alarmStatusSwapped = !s.alarmStatusSwapped
        return BigEndianByteBuffer.allocate(ALARM_STATUS_SIZE)
            .put(0x02.toByte()).put((ALARM_STATUS_SIZE - 2).toByte()).put(STATUS_PAGE_ALARM.toByte())
            .put(s.podStatus.toByte())
            .put(deliveryStatus().toByte())
            .putShort(bolusPulsesLeft().toShort())
            .put(s.lastProgrammingSequence.toByte())
            .putShort(s.totalPulses.toShort())
            .put(s.alarmType.toByte())
            .putShort(s.alarmMinutes.toShort())
            .putShort(reportedReservoir().toShort())
            .putShort(minutesSince(now()).toShort())
            .put(s.activeAlerts.toByte())
            .put(0.toByte())
            .put((s.podStatusAtAlarm or (if (s.bolusAtAlarm) BOLUS_AT_ALARM else 0) or blockageBits()).toByte())
            .put(0.toByte()) // rssi and gain
            .put(0.toByte())
            .putShort(last.toShort())
            .array()
    }

    private fun blockageBits(): Int =
        if (productId == PRODUCT_ID_OMNIPOD_5 && state.alarmType == ALARM_OCCLUDED) BLOCKAGE_ON_OMNIPOD_5 else 0

    /**
     * Status page 1, as `PodInfoTriggeredAlertsResponse` reads it: for each of the 8 alert slots the pod minute at which
     * it fired, or 0. The word before the slots was 0 on a real Omnipod 5 pod (2026-12-27). Only the Omnipod 5 driver asks
     * for this page.
     */
    private fun triggeredAlerts(): ByteArray {
        val buffer = BigEndianByteBuffer.allocate(TRIGGERED_ALERTS_SIZE)
            .put(0x02.toByte()).put((TRIGGERED_ALERTS_SIZE - 2).toByte()).put(STATUS_PAGE_ALERTS.toByte())
            .putShort(0.toShort())
        state.alertMinutes.forEach { buffer.putShort(it.toShort()) }
        return buffer.array()
    }

    /**
     * Status page 5, as `PodInfoActivationTimeResponse` reads it: the fault and its minute, and the date and time of
     * the activation. UNVERIFIED: the 8 bytes between them. Only the Omnipod 5 driver asks for this page.
     */
    private fun activationTime(): ByteArray {
        val s = state
        val time = localDateTimeAt(s.activatedAt)
        return BigEndianByteBuffer.allocate(ACTIVATION_TIME_SIZE)
            .put(0x02.toByte()).put((ACTIVATION_TIME_SIZE - 2).toByte()).put(STATUS_PAGE_TIME.toByte())
            .put(s.alarmType.toByte())
            .putShort(s.alarmMinutes.toShort())
            .put(ByteArray(8))
            .put(time.month.number.toByte()).put(time.day.toByte()).put((time.year % 100).toByte())
            .put(time.hour.toByte()).put(time.minute.toByte())
            .array()
    }

    /** A real pod puts its alarm type and status in the two bytes after the error code. */
    private fun nak(error: Int): ByteArray =
        byteArrayOf(0x06, 0x03, error.toByte(), state.alarmType.toByte(), state.podStatus.toByte())

    /**
     * The answer with the pod id, the sequence number and length, and a CRC. The number is that of the command plus one,
     * as seen on real pods (see `Session.validateSequenceNumber`). The CRC is the one the driver uses, as on real Omnipod 5
     * pods (see `Session.validateCrc`). NOT AS A REAL POD for Dash: the CRC of a real Dash pod is another one, which is not
     * known, and the Dash driver does not check it.
     */
    private fun envelope(podId: Int, sequence: Int, answer: ByteArray): ByteArray {
        val body = BigEndianByteBuffer.allocate(HEADER_SIZE + answer.size)
            .putInt(podId)
            .putShort(((((sequence + 1) and 0x0f) shl 10) or answer.size).toShort())
            .put(answer)
            .array()
        return BigEndianByteBuffer.allocate(body.size + CRC_SIZE).put(body).putShort(MessageUtil.createCrc(body)).array()
    }

    private class Block(val type: Int, val body: ByteArray)

    private fun parseBlocks(encoded: ByteArray, from: Int, to: Int): List<Block> {
        val blocks = ArrayList<Block>()
        var at = from
        while (at + 2 <= to) {
            val length = encoded[at + 1].toInt() and 0xff
            if (at + 2 + length > to) break
            blocks += Block(encoded[at].toInt() and 0xff, encoded.copyOfRange(at + 2, at + 2 + length))
            at += 2 + length
        }
        return blocks
    }

    companion object {

        val KEY = PumpEmulators.Key<PodEmulator>("omnipod-dash")
        val KEY_OMNIPOD_5 = PumpEmulators.Key<PodEmulator>("omnipod-5")

        /** The emulator a test saved with [saveState], for the app start after a kill. */
        fun restore(saved: ByteArray, aapsLogger: AAPSLogger? = null, productId: Int = PRODUCT_ID_DASH): PodEmulator =
            PodEmulator(aapsLogger, Json.decodeFromString(EmulatedPodState.serializer(), saved.decodeToString()), productId = productId)

        /**
         * The emulator for an app start. It is the pod of [saved], a text that [save] got, when the driver knows a pod with
         * the same address ([driverAddress]). Else it is a new pod: the driver has no pod, it has another one, or the text
         * cannot be read. A new pod is saved at once: the driver stores the address before the pairing ends.
         */
        fun savedOrNew(
            saved: String?,
            driverAddress: String?,
            aapsLogger: AAPSLogger? = null,
            productId: Int = PRODUCT_ID_DASH,
            now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
            save: (String) -> Unit
        ): PodEmulator {
            val state = if (saved.isNullOrEmpty() || driverAddress == null) null else try {
                savedPodJson.decodeFromString(EmulatedPodState.serializer(), saved).takeIf { it.address == driverAddress }
            } catch (e: IllegalArgumentException) {
                // SerializationException is one too.
                aapsLogger?.error(LTag.PUMPEMULATOR, "Pod: the saved pod cannot be read", e)
                null
            }
            aapsLogger?.debug(LTag.PUMPEMULATOR, if (state == null) "Pod: a new pod" else "Pod: the pod from before the app start")
            return PodEmulator(aapsLogger, state ?: newPod(), now, productId, save).also { if (state == null) it.changed() }
        }

        /** A pod with a random address and serial, so it is never taken for a real pod or for the pod before it. */
        fun newPod(): EmulatedPodState = EmulatedPodState().apply {
            address = "EE:" + (1..5).joinToString(":") { Random.nextInt(256).toString(16).uppercase().padStart(2, '0') }
            lotNumber = Random.nextInt(1, Int.MAX_VALUE)
            podSequenceNumber = Random.nextInt(1, Int.MAX_VALUE)
        }

        private val KNOWN_COMMANDS = setOf(
            EmulatedCommand.BOLUS_START, EmulatedCommand.BOLUS_STOP, EmulatedCommand.TEMP_BASAL_START,
            EmulatedCommand.TEMP_BASAL_STOP, EmulatedCommand.BASAL_PROFILE, EmulatedCommand.STATUS
        )

        /** Skips a field that it does not know. So an older build keeps the pod that a newer build with one more field saved. */
        private val savedPodJson = Json { ignoreUnknownKeys = true }

        // Command blocks, see `CommandType` in the driver.
        private const val CMD_SET_UNIQUE_ID = 0x03
        private const val CMD_GET_VERSION = 0x07
        private const val CMD_GET_STATUS = 0x0e
        private const val CMD_SILENCE_ALERTS = 0x11
        private const val CMD_PROGRAM_BASAL = 0x13
        private const val CMD_PROGRAM_TEMP_BASAL = 0x16
        private const val CMD_PROGRAM_BOLUS = 0x17
        private const val CMD_PROGRAM_ALERTS = 0x19
        private const val CMD_PROGRAM_INSULIN = 0x1a
        private const val CMD_DEACTIVATE = 0x1c
        private const val CMD_PROGRAM_BEEPS = 0x1e
        private const val CMD_STOP_DELIVERY = 0x1f

        private const val STATUS_PAGE_DEFAULT = 0x00
        private const val STATUS_PAGE_ALERTS = 0x01
        private const val STATUS_PAGE_ALARM = 0x02
        private const val STATUS_PAGE_TIME = 0x05

        private const val STOP_BASAL = 0x01
        private const val STOP_TEMP_BASAL = 0x02
        private const val STOP_BOLUS = 0x04
        private const val STOP_ALL = 0x07

        // `DeliveryStatus` in the driver.
        private const val DELIVERY_SUSPENDED = 0x00
        private const val DELIVERY_BASAL = 0x01
        private const val DELIVERY_TEMP_BASAL = 0x02
        private const val DELIVERY_PRIMING = 0x04
        private const val DELIVERY_BOLUS_AND_BASAL = 0x05
        private const val DELIVERY_BOLUS_AND_TEMP_BASAL = 0x06

        // `AlarmType`, `AlertType` and `NakErrorType` in the driver.
        private const val ALARM_RESET = 0x10
        private const val ALARM_OCCLUDED = 0x14
        private const val ALARM_EMPTY_RESERVOIR = 0x18
        private const val ALARM_PUMP_EXPIRED = 0x1c
        private const val ALARM_ILLEGAL_PUMP_STATE = 0x31
        private const val ALERT_LOW_RESERVOIR = 0x10
        private const val ALERT_LOW_RESERVOIR_SLOT = 4
        private const val EXPIRATION_SLOT = 7

        /** The slots of the expiry alerts: EXPIRATION_IMMINENT, USER_SET_EXPIRATION and EXPIRATION. */
        private val TIMER_SLOTS = intArrayOf(2, 3, EXPIRATION_SLOT)

        /** The commands a pod still takes when its activation took too long. */
        private val TAKEN_AFTER_ACTIVATION_TIME = setOf(CMD_GET_VERSION, CMD_SET_UNIQUE_ID, CMD_GET_STATUS, CMD_DEACTIVATE)
        private const val ACTIVATION_LIMIT_MINUTES = 120

        /**
         * The commands an Omnipod 5 pod takes only with a signature of its controller: each insulin program, the stop and the
         * deactivation. The driver signs the same ones.
         *
         * A real pod (firmware 9.0.2, 2026-12-31) got a temp basal stop and a bolus with no signature and with a wrong one,
         * and a deactivation with no signature. Each time it closed the link, and did not confirm that it got the message. It
         * did not do the command, had no fault, and took the next connection. loopandlearn OmnipodKit names the error 0x2a for a bolus with no
         * signature, but this pod did not send it.
         *
         * UNVERIFIED: the same for a basal program, a temp basal, the stop of a bolus, the stop of all insulin, and a
         * deactivation with a wrong signature.
         */
        private val SIGNED_COMMANDS = setOf(CMD_PROGRAM_INSULIN, CMD_STOP_DELIVERY, CMD_DEACTIVATE)
        private const val NAK_ILLEGAL_PARAM = 0x07
        private const val NAK_ILLEGAL_COMMAND_STATE = 0x13

        // What a new pod says of itself, from the real answers in the driver's tests.
        private val FIRMWARE = byteArrayOf(0x04, 0x0a, 0x00)
        private val BLE_FIRMWARE = byteArrayOf(0x01, 0x03, 0x00)
        const val PRODUCT_ID_DASH = 0x04
        const val PRODUCT_ID_OMNIPOD_5 = 0x05
        private const val PULSE_VOLUME: Short = 0x1388
        /** Eighths of a second between two pulses: 2 s for a bolus, 1 s for the priming. */
        private const val PULSE_RATE: Byte = 0x10
        private const val PRIME_PULSE_RATE: Byte = 0x08
        private const val POD_LIFE_HOURS: Byte = 0x50
        private const val MINUTES_PER_HOUR = 60

        /** A trigger of the low reservoir alert is in tenths of a unit. */
        private const val PULSES_PER_TENTH_UNIT = 2
        private const val NO_ID = -1

        private const val HEADER_SIZE = 6
        private const val CRC_SIZE = 2
        private const val ENVELOPE_SIZE = HEADER_SIZE + CRC_SIZE
        private const val NONCE_SIZE = 4
        private const val ALERT_SIZE = 6
        private const val VERSION_ANSWER_SIZE = 23
        private const val SET_UNIQUE_ID_ANSWER_SIZE = 29
        private const val DEFAULT_STATUS_SIZE = 10
        private const val ALARM_STATUS_SIZE = 24
        private const val TRIGGERED_ALERTS_SIZE = 21
        private const val ACTIVATION_TIME_SIZE = 19
        private const val RESERVOIR_ABOVE_50 = 0x3ff
        private const val MAX_MINUTES = 0x1fff

        // See [alarmStatus].
        private const val BOLUS_AT_ALARM = 0x10

        /**
         * `AlarmStatusResponse` reads this bit as occlusion type 2. Seen on one real Omnipod 5 pod, with a blockage during a
         * bolus (firmware 9.0.2, 2026-12-31). UNVERIFIED: that it is also set for a blockage with no bolus.
         */
        private const val BLOCKAGE_ON_OMNIPOD_5 = 0x40

        /** This bit was set in the answer of the real Dash pod of [resetWithFault]. */
        private const val RESET_AT_ALARM = 0x80
        private const val ALARM_STATUS_END = 0xcb07
        private const val ALARM_STATUS_END_SWAPPED = 0x07cb

        /** In the body of a 0x1a block: after the nonce (4), the delivery type (1) and the checksum (2). */
        private const val SLOT_COUNT_OFFSET = 7
        private const val BASAL_TABLE_OFFSET = 12
        private const val BOLUS_BODY_MIN = 7
        /** In the body of a 0x13 or 0x16 block: after the reminder (1), the element (1), the tenth pulses (2) and the delay (4). */
        private const val PROGRAM_FIRST_ELEMENT = 8
        private const val ELEMENT_SIZE = 6
        private const val PROGRAM_BODY_MIN = PROGRAM_FIRST_ELEMENT + ELEMENT_SIZE

        private const val TENTHS = 10
        /** Microseconds between two tenth pulses, to milliseconds between two pulses. */
        private const val USEC_OF_TENTH_PULSE_TO_MS_OF_PULSE = 100
        private const val USEC_PER_HOUR = 3_600_000_000.0
        private const val MINUTE_MS = 60_000L
        private const val SLOT_MS = 30 * MINUTE_MS
        private const val US_PER_MS = 1000L
        private const val SLOT_US = SLOT_MS * US_PER_MS
        private const val SLOTS_PER_DAY = 48
        private const val HOURS_PER_DAY = 24
    }
}
