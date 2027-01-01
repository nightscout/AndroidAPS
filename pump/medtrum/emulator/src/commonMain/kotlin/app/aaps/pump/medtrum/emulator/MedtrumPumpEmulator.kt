package app.aaps.pump.medtrum.emulator

import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.concurrent.aapsIoDispatcher
import app.aaps.core.interfaces.concurrent.withLock
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.emulator.EmulatedAlarm
import app.aaps.core.interfaces.pump.emulator.EmulatedCommand
import app.aaps.core.interfaces.pump.emulator.EmulatedPumpState
import app.aaps.core.interfaces.pump.emulator.EmulatedTempBasal
import app.aaps.core.interfaces.pump.emulator.EmulatorSpeed
import app.aaps.core.interfaces.pump.emulator.PumpEmulators
import app.aaps.pump.medtrum.comm.enums.BasalEndReason
import app.aaps.pump.medtrum.comm.enums.BasalType
import app.aaps.pump.medtrum.comm.enums.CommandType
import app.aaps.pump.medtrum.comm.enums.MedtrumPumpState
import app.aaps.pump.medtrum.encryption.Crypt
import app.aaps.pump.medtrum.extension.toByteArray
import app.aaps.pump.medtrum.extension.toInt
import app.aaps.pump.medtrum.extension.toLong
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlin.concurrent.Volatile
import kotlin.math.roundToInt
import kotlin.time.Clock

/**
 * A Medtrum patch on its base: it answers the requests of the driver, gives insulin and keeps its records.
 *
 * It copies a real MD0201 base with firmware 1.74.52, recorded on 2026-12-30 and 2026-12-31. `UNVERIFIED` marks a guess.
 *
 * Time: the patch clock is the phone clock plus an offset. Nothing runs faster than the phone clock. The basal and the
 * end of a temp basal are counted up to now when something looks at the patch (`settle`). Only a running bolus and the
 * prime have a timer, for the messages that the patch sends by itself.
 */
class MedtrumPumpEmulator(val state: MedtrumPatchState = MedtrumPatchState.newBase(nowMs()), private val aapsLogger: AAPSLogger? = null) {

    /** How long a bolus and an answer take, see `PumpEmulatorControl.speed`. The clock never runs faster. */
    @Volatile var speed: EmulatorSpeed = EmulatorSpeed.REAL
        set(value) {
            field = value
            lock.withLock { armTimers() }
        }

    /** Gets the notifications the patch sends by itself. It is called under the [lock], so it only queues them. */
    @Volatile internal var notificationSink: ((ByteArray) -> Unit)? = null

    /**
     * What the patch sends for a request: an answer to it, or a notification. It goes out [delayMs] after the request. A
     * notification needs the subscribe command first, but not one with [beforeSubscribe].
     */
    internal class Message(val isAnswer: Boolean, val data: ByteArray, val delayMs: Long, val beforeSubscribe: Boolean = false)

    /** [MedtrumPumpSide] holds it too, from a request until its answer is queued: what the patch sends keeps its order. */
    internal val lock = AapsLock()

    /** The patch's own work: the steps of a bolus and of the prime. Made before the init block, which starts a restored bolus. */
    private val timers = CoroutineScope(SupervisorJob() + aapsIoDispatcher + CoroutineExceptionHandler { _, e ->
        aapsLogger?.error(LTag.PUMPEMULATOR, "Medtrum emulator: the patch's own work failed", e)
    })

    // All below under the lock.
    private val outbox = ArrayList<ByteArray>()
    private val lostCommands = ArrayList<EmulatedCommand>()
    private val lostAnswers = ArrayList<EmulatedCommand>()
    private var lostActivationAnswer = false
    private var loggedIn = false
    private var bolusTimer: Job? = null
    private var primeTimer: Job? = null

    init {
        // The bolus of a restored patch goes on.
        lock.withLock { armTimers() }
    }

    // --- Requests ---

    /**
     * The base gets a whole request: the command and its data. Returns what it sends for it, in the order it goes out.
     */
    internal fun receive(request: ByteArray): List<Message> = lock.withLock {
        val now = nowMs()
        settle(now)
        val before = drain().map { Message(isAnswer = false, it, 0) }
        val code = request[0]
        val command = commandOf(code)
        if (take(lostCommands, command)) {
            log("$command is lost before the patch")
            return before
        }
        state.commands++
        val result = answer(code, request.copyOfRange(1, request.size), now)
        val after = drain()
        val answer = byteArrayOf(code) + result.code.toByteArray(2) + result.data
        val lost = take(lostAnswers, command) || (code == CommandType.ACTIVATE.code && lostActivationAnswer).also { if (it) lostActivationAnswer = false }
        if (lost) log("the answer to ${command ?: "command $code"} is lost")
        val answerMessage = if (lost) emptyList() else listOf(Message(isAnswer = true, answer, answerDelayMs(code, now)))
        // Seen on the real patch: it says that it is active before it answers the activation, 2.6 s and 3.9 s after it. A base
        // that refuses a login says why before its answer.
        val own = after.map { Message(isAnswer = false, it, if (code == CommandType.ACTIVATE.code) activeReportMs() else 0, beforeSubscribe = code == CommandType.AUTH_REQ.code) }
        before + if (code == CommandType.ACTIVATE.code || code == CommandType.AUTH_REQ.code) own + answerMessage else answerMessage + own
    }

    /** A new link: the driver must log in again. */
    internal fun newLink() = lock.withLock { loggedIn = false }

    private class Result(val code: Int, val data: ByteArray = ByteArray(0))

    private fun ok(vararg parts: ByteArray) = Result(OK, parts.fold(ByteArray(0)) { all, part -> all + part })

    private fun answer(code: Byte, data: ByteArray, now: Long): Result {
        if (code == CommandType.AUTH_REQ.code) return logIn(data)
        // UNVERIFIED: how a real base answers a command before the login.
        if (!loggedIn) return Result(NOT_ALLOWED)
        return when (code) {
            CommandType.GET_DEVICE_TYPE.code   -> ok(state.deviceType.toByteArray(1), state.serial.toByteArray(4))
            CommandType.GET_TIME.code          -> ok(clockSeconds(now).toByteArray(4), state.zoneMinutes.toByteArray(2))
            CommandType.SET_TIME.code          -> setTime(data.copyOfRange(1, 5).toLong(), now)
            CommandType.SET_TIME_ZONE.code     -> setTimeZone(data)
            CommandType.SYNCHRONIZE.code       -> ok(status(now))
            CommandType.SUBSCRIBE.code         -> subscribe()
            CommandType.PRIME.code             -> prime()
            CommandType.ACTIVATE.code          -> activate(data, now)
            CommandType.SET_PATCH.code         -> setPatch(data)
            CommandType.SET_BOLUS.code         -> startBolus(data.copyOfRange(1, 3).toInt(), now)
            CommandType.CANCEL_BOLUS.code      -> cancelBolus()
            CommandType.SET_TEMP_BASAL.code    -> startTempBasal(data.copyOfRange(1, 3).toInt(), data.copyOfRange(3, 5).toInt(), now)
            CommandType.CANCEL_TEMP_BASAL.code -> cancelTempBasal(now)
            CommandType.SET_BASAL_PROFILE.code -> setProfile(data.copyOfRange(1, data.size), now)
            CommandType.RESUME_PUMP.code       -> resume(now)
            CommandType.CLEAR_ALARM.code       -> clearAlarm()
            CommandType.STOP_PATCH.code        -> stopPatch(now)
            CommandType.GET_RECORD.code        -> record(data.copyOfRange(0, 2).toInt(), data.copyOfRange(2, 4).toInt())
            // UNVERIFIED: the answer to a command it does not know.
            else                               -> Result(NOT_ALLOWED)
        }
    }

    /** The command a test can name for this code, or null. */
    private fun commandOf(code: Byte): EmulatedCommand? = when (code) {
        CommandType.SET_BOLUS.code         -> EmulatedCommand.BOLUS_START
        CommandType.CANCEL_BOLUS.code      -> EmulatedCommand.BOLUS_STOP
        CommandType.SET_TEMP_BASAL.code    -> EmulatedCommand.TEMP_BASAL_START
        CommandType.CANCEL_TEMP_BASAL.code -> EmulatedCommand.TEMP_BASAL_STOP
        CommandType.SET_BASAL_PROFILE.code -> EmulatedCommand.BASAL_PROFILE
        // The only read of what the patch runs now. The driver sends it once on each link.
        CommandType.SYNCHRONIZE.code       -> EmulatedCommand.STATUS
        else                               -> null
    }

    // --- Login, clock and status ---

    /**
     * The login: 2, the session token of the phone and a key made from the serial number. UNVERIFIED: that a wrong key gets
     * code 7.
     *
     * Seen on 2026-12-31: a base with a faulted patch took the login with the token that it knew. When AAPS had removed the
     * patch and made a new token, the base sent its state and refused each login with code 7, until its power was cut.
     */
    private fun logIn(data: ByteArray): Result {
        val token = data.copyOfRange(1, 5).toLong()
        val key = data.copyOfRange(5, 9).toLong()
        if (key != Crypt().keyGen(state.serial)) return Result(LOGIN_REFUSED)
        if (state.pumpState in FAULTS && state.sessionToken != 0L && token != state.sessionToken) {
            outbox += message(F_ALARM or F_CGM or F_AUTO, nowMs())
            return Result(LOGIN_REFUSED)
        }
        state.sessionToken = token
        loggedIn = true
        return ok(byteArrayOf(2, state.deviceType.toByte()), FIRMWARE, byteArrayOf(0, 0))
    }

    /**
     * Seen on a real patch (2026-12-30): a running temp basal ends when the clock is set, and the start of its record moves
     * with the clock. Here the start stays.
     */
    private fun setTime(seconds: Long, now: Long): Result {
        val tempBasal = state.basal?.takeIf { it.type != BasalType.STANDARD }
        if (tempBasal != null) changeBasal(BasalEndReason.SUCCESS, now) { sequence -> standardBasal(sequence, now) }
        state.clockSet = true
        state.clockOffsetMs = seconds * 1000 + PUMP_EPOCH_MS - now
        return ok()
    }

    private fun setTimeZone(data: ByteArray): Result {
        val minutes = data.copyOfRange(0, 2).toInt()
        state.zoneMinutes = if (minutes > 0x7FFF) minutes - 0x10000 else minutes
        return ok()
    }

    /** The seconds of the patch clock since 2014, or since the base was attached when nobody has set it. */
    private fun clockSeconds(now: Long): Long = clockMs(now) / 1000

    private fun clockMs(now: Long): Long = if (state.clockSet) now + state.clockOffsetMs - PUMP_EPOCH_MS else now - state.attachedAtMs

    /** The whole status: the state, which fields follow, and the fields. The driver gets it once on each link. */
    private fun status(now: Long): ByteArray {
        val fields = when {
            state.basal != null                  -> F_BOLUS or F_EXTENDED or F_BASAL or F_RESERVOIR or F_START or F_BATTERY or F_STORAGE or F_AGE or F_MAGNETO
            state.pumpState in BEFORE_ACTIVATION -> F_RESERVOIR or F_BATTERY or F_STORAGE or F_AGE
            // UNVERIFIED: the status of a patch that stopped by its hourly or daily maximum.
            state.pumpState.isSuspendedByPump()  -> F_SUSPEND or F_BOLUS or F_RESERVOIR or F_START or F_BATTERY or F_STORAGE or F_AGE or F_MAGNETO
            else                                 -> F_RESERVOIR or F_START or F_BATTERY or F_STORAGE or F_ALARM or F_AGE or F_MAGNETO
        }
        return message(fields, now)
    }

    private fun message(fields: Int, now: Long): ByteArray {
        var all = byteArrayOf(state.pumpState.state) + fields.toByteArray(2)
        fun add(field: Int, data: () -> ByteArray) {
            if (fields and field != 0) all += data()
        }
        add(F_SUSPEND) { state.suspendedAtSeconds.toByteArray(4) }
        add(F_BOLUS) {
            val bolus = state.bolus
            if (bolus != null) byteArrayOf(0) + bolus.given.toByteArray(2) else state.lastBolusFlags.toByteArray(1) + state.lastBolusGiven.toByteArray(2)
        }
        add(F_EXTENDED) { byteArrayOf(-128, 0, 0) }
        add(F_BASAL) { basalField() }
        add(F_SETUP) { state.primeProgress.toByteArray(1) }
        add(F_RESERVOIR) { state.reservoir.toByteArray(2) }
        add(F_START) { state.startTimeSeconds.toByteArray(4) }
        add(F_BATTERY) { BATTERY }
        add(F_STORAGE) { state.sequence.toByteArray(2) + state.patchId.toByteArray(2) }
        add(F_ALARM) { state.alarmFlags.toByteArray(2) + byteArrayOf(0, 0) }
        add(F_AGE) { ((now - state.attachedAtMs) / 1000).toByteArray(4) }
        add(F_MAGNETO) { state.reservoir.toByteArray(2) }
        add(F_CGM) { ByteArray(5) }
        add(F_AUTO) { byteArrayOf(0, 16) }
        return all
    }

    private fun basalField(): ByteArray {
        val basal = state.basal ?: return ByteArray(12)
        return basal.type.ordinal.toByteArray(1) + basal.sequence.toByteArray(2) + state.patchId.toByteArray(2) + basal.startSeconds.toByteArray(4) +
            ((basal.delivered shl 12) or basal.rate).toByteArray(3)
    }

    /** The patch sends its first notification right after this answer. */
    private fun subscribe(): Result {
        val now = nowMs()
        outbox += when {
            state.basal != null                         -> message(F_BASAL or F_RESERVOIR or F_AUTO, now)
            state.pumpState == MedtrumPumpState.FILLED  -> message(F_RESERVOIR or F_BATTERY or F_CGM, now)
            state.alarmFlags != 0                       -> message(F_ALARM or F_CGM or F_AUTO, now)
            else                                        -> message(F_CGM or F_AUTO, now)
        }
        return ok()
    }

    // --- Prime, activation, stop ---

    private fun prime(): Result {
        if (state.pumpState != MedtrumPumpState.FILLED) return Result(NOT_ALLOWED)
        state.pumpState = MedtrumPumpState.PRIMING
        state.primeProgress = 0
        outbox += message(F_SETUP or F_CGM, nowMs())
        armPrimeTimer()
        return ok()
    }

    /** Seen: the patch goes from "priming" with progress 131 right to "ejected" with progress 0. */
    private fun primeStep() {
        if (state.pumpState != MedtrumPumpState.PRIMING) return
        if (state.primeProgress < PRIME_STEPS) {
            state.primeProgress++
            outbox += message(F_SETUP or F_CGM, nowMs())
        } else {
            state.pumpState = MedtrumPumpState.EJECTED
            state.primeProgress = 0
            state.reservoir -= PRIME_VOLUME
            outbox += message(F_SETUP or F_RESERVOIR or F_CGM, nowMs())
        }
    }

    private fun activate(data: ByteArray, now: Long): Result {
        if (state.pumpState != MedtrumPumpState.EJECTED && state.pumpState != MedtrumPumpState.PRIMED) return Result(NOT_ALLOWED)
        state.expiration = data[2].toInt() != 0
        state.alarmSetting = data[3].toInt()
        state.hourlyMax = data.copyOfRange(7, 9).toInt()
        state.dailyMax = data.copyOfRange(9, 11).toInt()
        state.profile = data.copyOfRange(14, data.size)
        state.pumpState = MedtrumPumpState.ACTIVE
        state.activatedAtMs = now
        state.settledAtMs = now
        state.startTimeSeconds = clockSeconds(now)
        state.sequence = 1
        val basal = standardBasal(sequence = 1, now)
        state.basal = basal
        outbox += message(F_START or F_CGM, now)
        return ok(state.patchId.toByteArray(4), state.startTimeSeconds.toByteArray(4), basalAnswer(basal))
    }

    private fun setPatch(data: ByteArray): Result {
        state.alarmSetting = data[0].toInt()
        state.hourlyMax = data.copyOfRange(1, 3).toInt()
        state.dailyMax = data.copyOfRange(3, 5).toInt()
        state.expiration = data[5].toInt() != 0
        return ok()
    }

    /**
     * The answer and the message are copied from a real patch (2026-12-30). UNVERIFIED: the records. The real one counted
     * three more at its stop, and AAPS reads none of them.
     */
    private fun stopPatch(now: Long): Result {
        endBasal(BasalEndReason.STOP_DISCARD, now)
        state.bolus?.let { endBolus(it, BolusFinish.STOPPED) }
        state.pumpState = MedtrumPumpState.STOPPED
        // Seen on a patch with a low battery: the warning is still there, with a flag that came only then. UNVERIFIED: that a
        // patch with no warning sends its flags too.
        state.alarmFlags = state.alarmFlags or STOPPED_FLAG
        outbox += message(F_STORAGE or F_ALARM or F_CGM, now)
        return ok(state.sequence.toByteArray(2), state.patchId.toByteArray(2))
    }

    // --- Bolus ---

    private fun startBolus(amount: Int, now: Long): Result {
        // Seen: code 8 for each bolus after the low battery warning. UNVERIFIED: the code in the other cases.
        if (state.pumpState != MedtrumPumpState.ACTIVE || state.bolus != null || amount <= 0 || state.alarmFlags and LOW_BATTERY_FLAG != 0) return Result(NOT_ALLOWED)
        // The bolus gets the number of its record now; the status gives that number only when the bolus has ended.
        val bolus = RunningBolus(amount, state.sequence + 1, clockSeconds(now), lastStepAtMs = now)
        state.bolus = bolus
        armBolusTimer()
        return ok(bolus.sequence.toByteArray(2), state.patchId.toByteArray(2), bolus.startSeconds.toByteArray(4))
    }

    /** One step of 0.05 U, with a notification. The last one also says that the bolus is done and has a record. */
    private fun bolusStep(bolus: RunningBolus, now: Long) {
        bolus.given++
        state.reservoir--
        if (bolus.given >= bolus.amount) endBolus(bolus, BolusFinish.WHOLE)
        else if (state.lowBatteryAt?.let { bolus.given >= it } == true) lowBattery(now)
        else outbox += message(F_BOLUS or F_RESERVOIR or F_CGM, now)
    }

    /**
     * How a bolus ends. The patch gives the cause in the record of the bolus, and adds it to the flags of the bolus. All four
     * were seen, the last one on 2026-12-31.
     */
    private enum class BolusFinish(val cause: Int) {

        WHOLE(0),
        LOW_BATTERY(16),
        STOPPED(32),
        PATCH_FAULT(10)
    }

    private fun endBolus(bolus: RunningBolus, finish: BolusFinish) {
        bolusTimer?.cancel()
        bolusTimer = null
        state.bolus = null
        // UNVERIFIED, from a comment in the driver: a bolus that is stopped before its first step gives no end message.
        // Its number is used again, or the driver would ask for a record that does not exist.
        if (bolus.given == 0) return
        // A temp basal that started during the bolus has taken the number of the bolus. UNVERIFIED: what a real patch does.
        state.sequence = maxOf(state.sequence + 1, bolus.sequence)
        state.boluses += bolus.given
        state.lastBolusFlags = MedtrumPatchState.BOLUS_DONE or finish.cause
        state.lastBolusGiven = bolus.given
        state.records += PatchRecord(
            state.sequence, RECORD_BOLUS,
            byteArrayOf(1, finish.cause.toByte(), 0, 0) + bolus.startSeconds.toByteArray(4) + bolus.amount.toByteArray(2) + bolus.given.toByteArray(2) + ByteArray(16)
        )
        val fields = when (finish) {
            BolusFinish.WHOLE       -> F_BOLUS or F_RESERVOIR or F_STORAGE or F_CGM
            BolusFinish.LOW_BATTERY -> F_BOLUS or F_RESERVOIR or F_STORAGE or F_ALARM
            BolusFinish.STOPPED     -> F_BOLUS or F_STORAGE or F_CGM
            // The message of the fault holds the end of the bolus, see stopFor
            BolusFinish.PATCH_FAULT -> return
        }
        outbox += message(fields, nowMs())
    }

    /** UNVERIFIED: that a real patch answers "done" when no bolus runs. */
    private fun cancelBolus(): Result {
        state.bolus?.let { endBolus(it, BolusFinish.STOPPED) }
        return ok()
    }

    // --- Basal ---

    private fun startTempBasal(rate: Int, minutes: Int, now: Long): Result {
        if (state.basal == null) return Result(NOT_ALLOWED)
        state.lastTempRate = rate
        val basal = changeBasal(BasalEndReason.SUCCESS, now) { sequence ->
            RunningBasal(BasalType.ABSOLUTE_TEMP, rate, sequence, clockSeconds(now), endsAtMs = now + minutes * MS_PER_MINUTE)
        }
        return ok(basalAnswer(basal))
    }

    /** UNVERIFIED: that a cancel with no temp basal running starts the basal again. */
    private fun cancelTempBasal(now: Long): Result {
        if (state.basal == null) return Result(NOT_ALLOWED)
        return ok(basalAnswer(changeBasal(BasalEndReason.SUCCESS, now) { sequence -> standardBasal(sequence, now) }))
    }

    /** Seen: code 8 for a patch that is not active. An active patch writes a record of the basal before, and gives the new rate at once. */
    private fun setProfile(profile: ByteArray, now: Long): Result {
        if (state.basal == null) return Result(NOT_ALLOWED)
        state.profile = profile
        return ok(basalAnswer(changeBasal(BasalEndReason.SUCCESS, now) { sequence -> standardBasal(sequence, now) }))
    }

    /**
     * What ran gets its record and the next number, and what runs from now on has that same number. The patch sends the new
     * number at once.
     */
    private fun changeBasal(reason: BasalEndReason, now: Long, next: (Int) -> RunningBasal): RunningBasal {
        endBasal(reason, now)
        val basal = next(state.sequence)
        state.basal = basal
        outbox += message(F_STORAGE or F_CGM, now)
        return basal
    }

    private fun endBasal(reason: BasalEndReason, now: Long) {
        val basal = state.basal ?: return
        state.basal = null
        state.basalRest = 0.0
        state.sequence++
        state.records += PatchRecord(
            state.sequence, RECORD_BASAL,
            basal.startSeconds.toByteArray(4) + clockSeconds(now).toByteArray(4) + byteArrayOf(basal.type.ordinal.toByte(), reason.ordinal.toByte()) +
                basal.rate.toByteArray(2) + basal.delivered.toByteArray(2) + state.lastTempRate.toByteArray(2)
        )
    }

    private fun standardBasal(sequence: Int, now: Long) = RunningBasal(BasalType.STANDARD, profileRate(now), sequence, clockSeconds(now))

    private fun basalAnswer(basal: RunningBasal): ByteArray =
        basal.type.ordinal.toByteArray(1) + basal.rate.toByteArray(2) + basal.sequence.toByteArray(2) + state.patchId.toByteArray(2) + basal.startSeconds.toByteArray(4)

    /** The start minute and the rate of each block of the profile. */
    private fun profileBlocks(): List<Pair<Int, Int>> = (0 until (state.profile.size - 1) / 3).map { index ->
        val value = state.profile.copyOfRange(1 + index * 3, 4 + index * 3).toInt()
        (value and 0xFFF) to (value shr 12)
    }

    private fun minuteOfDay(atMs: Long): Int = ((clockSeconds(atMs) / 60 + state.zoneMinutes).mod(MINUTES_PER_DAY.toLong())).toInt()

    private fun profileRate(atMs: Long): Int {
        val minute = minuteOfDay(atMs)
        return profileBlocks().lastOrNull { it.first <= minute }?.second ?: 0
    }

    /**
     * Counts the basal up to [now], ends a temp basal at its end, and starts a new record at midnight, as a real patch does
     * (the driver's `continuedAfterMidnight` is made for that).
     */
    private fun settle(now: Long) {
        while (true) {
            val basal = state.basal ?: break
            val from = state.settledAtMs
            if (from >= now) break
            val minute = minuteOfDay(from)
            val msIntoMinute = (from + state.clockOffsetMs).mod(MS_PER_MINUTE)
            val nextBlock = profileBlocks().map { it.first }.filter { it > minute }.minOrNull() ?: MINUTES_PER_DAY
            val blockEnd = from + (nextBlock - minute) * MS_PER_MINUTE - msIntoMinute
            val until = minOf(now, blockEnd, basal.endsAtMs ?: Long.MAX_VALUE)
            val rate = if (basal.type == BasalType.STANDARD) profileRate(from) else basal.rate
            state.basalRest += rate * (until - from) / MS_PER_HOUR.toDouble()
            val steps = state.basalRest.toInt()
            state.basalRest -= steps
            basal.delivered += steps
            state.reservoir -= steps
            state.settledAtMs = until
            if (state.reservoir <= 0) {
                state.reservoir = 0
                stopFor(MedtrumPumpState.RESERVOIR_EMPTY, BasalEndReason.STOP_EMPTY, until)
                break
            }
            when {
                basal.endsAtMs != null && until >= basal.endsAtMs             -> changeBasal(BasalEndReason.SUCCESS, until) { standardBasal(it, until) }

                until == blockEnd && nextBlock == MINUTES_PER_DAY             -> changeBasal(BasalEndReason.SUCCESS, until) { sequence ->
                    if (basal.type == BasalType.STANDARD) standardBasal(sequence, until)
                    else RunningBasal(basal.type, basal.rate, sequence, clockSeconds(until), basal.endsAtMs)
                }
            }
        }
        if (state.basal == null) state.settledAtMs = now
    }

    // --- Stops and alarms ---

    /** The patch stops giving insulin for good, or until [resume]. */
    private fun stopFor(pumpState: MedtrumPumpState, reason: BasalEndReason, now: Long) {
        endBasal(reason, now)
        val bolus = state.bolus?.takeIf { it.given > 0 }
        state.bolus?.let { endBolus(it, if (pumpState.isSuspendedByPump()) BolusFinish.STOPPED else BolusFinish.PATCH_FAULT) }
        state.pumpState = pumpState
        if (pumpState.isSuspendedByPump()) {
            state.suspendedAtSeconds = clockSeconds(now)
            outbox += message(F_SUSPEND or F_STORAGE or F_CGM, now)
        } else {
            // Seen for a patch fault, with and without a bolus: flag 0x200 and state 99. UNVERIFIED: that the other faults have
            // the same flag and end a bolus the same way.
            state.alarmFlags = FAULT_FLAG
            outbox += message(if (bolus != null) F_BOLUS or F_RESERVOIR or F_STORAGE or F_ALARM else F_STORAGE or F_ALARM or F_CGM, now)
        }
    }

    /** UNVERIFIED: that the patch gives its profile again with a new record number, and sends its basal at once. */
    private fun resume(now: Long): Result {
        if (!state.pumpState.isSuspendedByPump()) return Result(NOT_ALLOWED)
        state.pumpState = MedtrumPumpState.ACTIVE
        state.settledAtMs = now
        state.sequence++
        state.basal = standardBasal(state.sequence, now)
        // The number needs a record, or the driver asks for one that does not exist.
        state.records += PatchRecord(state.sequence, RECORD_AUTO, ByteArray(4))
        outbox += message(F_BASAL or F_STORAGE, now)
        return ok()
    }

    private fun clearAlarm(): Result {
        state.alarmFlags = 0
        return ok()
    }

    // --- Records ---

    /** Seen: code 18 for a record that the patch does not have. */
    private fun record(sequence: Int, patchId: Int): Result {
        val record = state.records.firstOrNull { it.sequence == sequence }.takeIf { patchId == state.patchId } ?: return Result(NO_RECORD)
        return ok(
            byteArrayOf(RECORD_HEADER, if (record.type == RECORD_BOLUS) 40 else 28, record.type.toByte(), -1),
            state.serial.toByteArray(4), state.patchId.toByteArray(2), record.sequence.toByteArray(2), record.data
        )
    }

    // --- Timers ---

    private fun armTimers() {
        armBolusTimer()
        armPrimeTimer()
    }

    private fun armBolusTimer() {
        bolusTimer?.cancel()
        bolusTimer = null
        if (state.bolus == null) return
        bolusTimer = timers.launch {
            while (true) {
                val wait = lock.withLock { state.bolus?.let { it.lastStepAtMs + stepMs(it) - nowMs() } } ?: break
                if (wait > 0) delay(wait)
                atNow { now ->
                    val bolus = state.bolus
                    if (bolus != null && now >= bolus.lastStepAtMs + stepMs(bolus)) {
                        bolus.lastStepAtMs += stepMs(bolus)
                        bolusStep(bolus, now)
                    }
                }
            }
        }
    }

    /** Seen: the steps of 0.05 U come in pairs, 2 s apart, and 8 s from pair to pair. */
    private fun stepMs(bolus: RunningBolus): Long = when {
        speed == EmulatorSpeed.FAST -> FAST_STEP_MS
        bolus.given % 2 == 0        -> if (bolus.given == 0) FIRST_STEP_MS else LONG_STEP_MS
        else                        -> SHORT_STEP_MS
    }

    private fun armPrimeTimer() {
        primeTimer?.cancel()
        primeTimer = null
        if (state.pumpState != MedtrumPumpState.PRIMING) return
        primeTimer = timers.launch {
            while (lock.withLock { state.pumpState == MedtrumPumpState.PRIMING }) {
                delay(if (speed == EmulatorSpeed.FAST) FAST_PRIME_STEP_MS else PRIME_STEP_MS)
                atNow { primeStep() }
            }
        }
    }

    /**
     * Runs [block] on the patch as it is now, and then sends the notifications that this gave. All under one lock: with the
     * lock free in between, a stop of the bolus was reported before the step that came before it (CI, 2027-01-01).
     */
    private fun <T> atNow(block: (Long) -> T): T = lock.withLock {
        val now = nowMs()
        settle(now)
        val result = block(now)
        drain().forEach { notificationSink?.invoke(it) }
        result
    }

    private fun drain(): List<ByteArray> = outbox.toList().also { outbox.clear() }

    // --- For the tests ---

    fun loseCommand(command: EmulatedCommand): Boolean = canLose(command) { lostCommands += command }
    fun loseAnswer(command: EmulatedCommand): Boolean = canLose(command) { lostAnswers += command }

    /** The patch runs the next activation, and its answer is lost (#5829). */
    fun loseActivationAnswer() = lock.withLock { lostActivationAnswer = true }

    private fun canLose(command: EmulatedCommand, set: () -> Unit): Boolean {
        if (command == EmulatedCommand.EXTENDED_BOLUS_START || command == EmulatedCommand.EXTENDED_BOLUS_STOP) return false
        lock.withLock { set() }
        return true
    }

    /** Only the first fault set can fire. */
    private fun take(faults: MutableList<EmulatedCommand>, command: EmulatedCommand?): Boolean {
        if (command == null || faults.firstOrNull() != command) return false
        faults.removeAt(0)
        return true
    }

    /**
     * Low battery and low reservoir are flags of a patch that goes on. UNVERIFIED: the flag of the low reservoir, it is the
     * one the driver reads. An empty reservoir and a blockage stop the patch for good.
     */
    fun raise(alarm: EmulatedAlarm): Boolean = atNow { now ->
        when (alarm) {
            EmulatedAlarm.LOW_BATTERY      -> lowBattery(now)
            EmulatedAlarm.LOW_RESERVOIR    -> warn(LOW_RESERVOIR_FLAG, now)
            EmulatedAlarm.EMPTY_RESERVOIR  -> stopFor(MedtrumPumpState.RESERVOIR_EMPTY, BasalEndReason.STOP_EMPTY, now)
            EmulatedAlarm.OCCLUSION        -> stopFor(MedtrumPumpState.OCCLUSION, BasalEndReason.STOP_OCCLUSION, now)
            EmulatedAlarm.STOPPED_TOO_LONG -> return@atNow false
        }
        true
    }

    private fun warn(flag: Int, now: Long) {
        state.alarmFlags = state.alarmFlags or flag
        outbox += message(F_ALARM or F_CGM, now)
    }

    /**
     * Seen on 2026-12-30: the warning came during a bolus and ended it. The patch refused each bolus after it, and took a
     * temp basal as before.
     */
    private fun lowBattery(now: Long) {
        state.lowBatteryAt = null
        state.alarmFlags = state.alarmFlags or LOW_BATTERY_FLAG
        state.bolus?.let { endBolus(it, BolusFinish.LOW_BATTERY) }
        outbox += message(F_ALARM or F_CGM, now)
    }

    /** The battery gets low when the next bolus has given [units]. */
    fun stopNextBolusAt(units: Double) = lock.withLock { state.lowBatteryAt = (units * 20).roundToInt() }

    /** The patch has a fault of its own, as the recorded one had when it was used again. */
    fun faultPatch() = atNow { now -> stopFor(MedtrumPumpState.PATCH_FAULT, BasalEndReason.STOP_PATCH_FAULT, now) }

    /** The patch reached the hourly or the daily maximum that AAPS set, and stops until the user resumes it. */
    fun reachMaximum(daily: Boolean) = atNow { now ->
        if (daily) stopFor(MedtrumPumpState.DAILY_MAX_SUSPENDED, BasalEndReason.SUSPEND_MORE_THAN_MAX_PER_DAY, now)
        else stopFor(MedtrumPumpState.HOURLY_MAX_SUSPENDED, BasalEndReason.SUSPEND_MORE_THAN_MAX_PER_HOUR, now)
    }

    fun shiftClock(offsetMs: Long): Boolean = lock.withLock {
        if (!state.clockSet) return false
        state.clockOffsetMs += offsetMs
        true
    }

    /** The user puts the base on a new patch, filled and not primed. The base keeps its serial number; its clock starts again. */
    fun attachNewPatch(): Boolean = lock.withLock {
        val now = nowMs()
        bolusTimer?.cancel()
        primeTimer?.cancel()
        state.apply {
            patchId = if (patchId >= 60000) 100 else patchId + 1
            pumpState = MedtrumPumpState.FILLED
            sessionToken = 0
            primeProgress = 0
            reservoir = MedtrumPatchState.FULL_RESERVOIR
            startTimeSeconds = 0
            clockSet = false
            clockOffsetMs = 0
            zoneMinutes = 0
            attachedAtMs = now
            settledAtMs = now
            sequence = 0
            records.clear()
            profile = ByteArray(0)
            basal = null
            bolus = null
            lastBolusFlags = MedtrumPatchState.BOLUS_DONE
            lastBolusGiven = 0
            alarmFlags = 0
            lowBatteryAt = null
            lastTempRate = 0
        }
        true
    }

    internal fun snapshot(linkUp: Boolean): EmulatedPumpState = atNow {
        val basal = state.basal
        EmulatedPumpState(
            boluses = state.boluses.map { units(it) },
            bolusRunning = state.bolus != null,
            tempBasal = basal?.takeIf { it.type == BasalType.ABSOLUTE_TEMP }?.let { EmulatedTempBasal(absolute = units(it.rate), percent = null) },
            suspended = basal == null,
            reservoir = units(state.reservoir),
            linkUp = linkUp,
            commands = state.commands,
            // The patch gives the voltage of its battery, no percent.
            battery = null,
            basal = hourlyBasal()
        )
    }

    private fun hourlyBasal(): List<Double>? {
        val blocks = profileBlocks().ifEmpty { return null }
        return (0 until 24).map { hour ->
            (0 until 60).sumOf { minute -> units(blocks.last { it.first <= hour * 60 + minute }.second) } / 60
        }
    }

    fun saveState(): ByteArray = lock.withLock {
        settle(nowMs())
        json.encodeToString(state).encodeToByteArray()
    }

    /**
     * At the FAST speed, a temp basal gets its answer when the second in which it started is over. The driver knows a temp basal
     * by that second, and the test sends the next one sooner than the loop does.
     */
    private fun answerDelayMs(code: Byte, now: Long): Long = when {
        speed == EmulatorSpeed.FAST && code == CommandType.SET_TEMP_BASAL.code -> 1000 - clockMs(now) % 1000
        speed == EmulatorSpeed.FAST            -> FAST_ANSWER_MS
        code == CommandType.ACTIVATE.code      -> ACTIVATE_ANSWER_MS
        code == CommandType.CANCEL_BOLUS.code  -> CANCEL_BOLUS_ANSWER_MS
        code == CommandType.GET_RECORD.code    -> RECORD_ANSWER_MS
        else                                   -> ANSWER_MS
    }

    private fun activeReportMs(): Long = if (speed == EmulatorSpeed.FAST) 0 else ACTIVE_REPORT_MS

    private fun log(message: String) = aapsLogger?.debug(LTag.PUMPEMULATOR, "Medtrum emulator: $message")

    companion object {

        val KEY = PumpEmulators.Key<MedtrumPumpEmulator>("Medtrum")

        private val json = Json { ignoreUnknownKeys = true }

        /** The emulator as [saveState] saved it. */
        fun restore(saved: ByteArray, aapsLogger: AAPSLogger? = null) =
            MedtrumPumpEmulator(json.decodeFromString<MedtrumPatchState>(saved.decodeToString()), aapsLogger)

        internal fun nowMs(): Long = Clock.System.now().toEpochMilliseconds()

        private fun units(steps: Int): Double = steps / 20.0

        /** 2014-01-01T00:00:00Z, where the patch counts its seconds from. */
        const val PUMP_EPOCH_MS = 1_388_534_400_000L

        private const val MS_PER_MINUTE = 60_000L
        private const val MS_PER_HOUR = 3_600_000L
        private const val MINUTES_PER_DAY = 1440

        // Result codes.
        private const val OK = 0
        private const val LOGIN_REFUSED = 7
        private const val NOT_ALLOWED = 8
        private const val NO_RECORD = 18

        // Fields of the status and of a notification, in the order they are sent.
        private const val F_SUSPEND = 0x01
        private const val F_BOLUS = 0x02
        private const val F_EXTENDED = 0x04
        private const val F_BASAL = 0x08
        private const val F_SETUP = 0x10
        private const val F_RESERVOIR = 0x20
        private const val F_START = 0x40
        private const val F_BATTERY = 0x80
        private const val F_STORAGE = 0x100
        private const val F_ALARM = 0x200
        private const val F_AGE = 0x400
        private const val F_MAGNETO = 0x800
        private const val F_CGM = 0x1000
        private const val F_AUTO = 0x4000

        private val BEFORE_ACTIVATION = MedtrumPumpState.NONE..MedtrumPumpState.EJECTED
        private val FAULTS = MedtrumPumpState.OCCLUSION..MedtrumPumpState.NO_CALIBRATION

        private const val LOW_BATTERY_FLAG = 0x02
        private const val LOW_RESERVOIR_FLAG = 0x04
        private const val FAULT_FLAG = 0x200
        private const val STOPPED_FLAG = 0x4000

        // Record types.
        private const val RECORD_HEADER: Byte = -86
        private const val RECORD_BOLUS = 1
        private const val RECORD_BASAL = 2
        private const val RECORD_AUTO = 4

        private val FIRMWARE = byteArrayOf(1, 74, 52)

        /** 5.8 V and 2.8 V, as recorded. */
        private val BATTERY = byteArrayOf(-92, 91, 89)

        private const val PRIME_STEPS = 131

        /** UNVERIFIED: what the prime uses, 3 U. */
        private const val PRIME_VOLUME = 60

        // Times of the recorded patch, and the short ones.
        private const val ANSWER_MS = 140L
        private const val CANCEL_BOLUS_ANSWER_MS = 800L
        private const val RECORD_ANSWER_MS = 500L
        private const val ACTIVE_REPORT_MS = 2_600L
        private const val ACTIVATE_ANSWER_MS = 3_900L
        private const val FAST_ANSWER_MS = 10L
        private const val FIRST_STEP_MS = 1_500L
        private const val SHORT_STEP_MS = 2_000L
        private const val LONG_STEP_MS = 8_000L
        private const val FAST_STEP_MS = 25L

        /** A real patch takes 7.5 s for each step, 16 minutes in all. That is too long for a test, also at real speed. */
        private const val PRIME_STEP_MS = 100L
        private const val FAST_PRIME_STEP_MS = 5L
    }
}
