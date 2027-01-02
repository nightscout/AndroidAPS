package app.aaps.pump.tandem.emulator

import java.nio.ByteOrder
import java.nio.ByteBuffer
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ActiveAamBitsResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.TempRateStatusResponse
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.ActiveAamBitsRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.TempRateStatusRequest
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.emulator.EmulatedAlarm
import app.aaps.core.interfaces.pump.emulator.EmulatedCommand
import app.aaps.core.interfaces.pump.emulator.EmulatedPumpState
import app.aaps.core.interfaces.pump.emulator.EmulatedTempBasal
import app.aaps.core.interfaces.pump.emulator.EmulatorSpeed
import app.aaps.core.interfaces.pump.emulator.PumpEmulators
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.helpers.Dates
import com.jwoglom.pumpx2.pump.messages.request.control.BolusPermissionRequest
import com.jwoglom.pumpx2.pump.messages.request.control.CancelBolusRequest
import com.jwoglom.pumpx2.pump.messages.request.control.ChangeControlIQSettingsRequest
import com.jwoglom.pumpx2.pump.messages.request.control.ChangeTimeDateRequest
import com.jwoglom.pumpx2.pump.messages.request.control.CreateIDPRequest
import com.jwoglom.pumpx2.pump.messages.request.control.DeleteIDPRequest
import com.jwoglom.pumpx2.pump.messages.request.control.DismissNotificationRequest
import com.jwoglom.pumpx2.pump.messages.request.control.InitiateBolusRequest
import com.jwoglom.pumpx2.pump.messages.request.control.RenameIDPRequest
import com.jwoglom.pumpx2.pump.messages.request.control.ResumePumpingRequest
import com.jwoglom.pumpx2.pump.messages.request.control.SetActiveIDPRequest
import com.jwoglom.pumpx2.pump.messages.request.control.SetIDPSegmentRequest
import com.jwoglom.pumpx2.pump.messages.request.control.SetIDPSettingsRequest
import com.jwoglom.pumpx2.pump.messages.request.control.SetMaxBasalLimitRequest
import com.jwoglom.pumpx2.pump.messages.request.control.SetMaxBolusLimitRequest
import com.jwoglom.pumpx2.pump.messages.request.control.SetPumpSoundsRequest
import com.jwoglom.pumpx2.pump.messages.request.control.SetQuickBolusSettingsRequest
import com.jwoglom.pumpx2.pump.messages.request.control.SetTempRateRequest
import com.jwoglom.pumpx2.pump.messages.request.control.StopTempRateRequest
import com.jwoglom.pumpx2.pump.messages.request.control.SuspendPumpingRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.AlarmStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.AlertStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.BasalLimitSettingsRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.ControlIQInfoV2Request
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.CurrentBatteryV2Request
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.CurrentBolusStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.GlobalMaxBolusSettingsRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.HighestAamRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.HistoryLogRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.HistoryLogStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.HomeScreenMirrorRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.IDPSegmentRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.IDPSettingsRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.InsulinStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.LastBolusStatusV2Request
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.MalfunctionStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.ProfileStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.PumpFeaturesV2Request
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.PumpGlobalsRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.PumpVersionRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.TempRateRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.TimeSinceResetRequest
import com.jwoglom.pumpx2.pump.messages.response.ErrorResponse
import com.jwoglom.pumpx2.pump.messages.response.control.BolusPermissionResponse
import com.jwoglom.pumpx2.pump.messages.response.control.CancelBolusResponse
import com.jwoglom.pumpx2.pump.messages.response.control.ChangeControlIQSettingsResponse
import com.jwoglom.pumpx2.pump.messages.response.control.ChangeTimeDateResponse
import com.jwoglom.pumpx2.pump.messages.response.control.CreateIDPResponse
import com.jwoglom.pumpx2.pump.messages.response.control.DeleteIDPResponse
import com.jwoglom.pumpx2.pump.messages.response.control.DismissNotificationResponse
import com.jwoglom.pumpx2.pump.messages.response.control.InitiateBolusResponse
import com.jwoglom.pumpx2.pump.messages.response.control.RenameIDPResponse
import com.jwoglom.pumpx2.pump.messages.response.control.ResumePumpingResponse
import com.jwoglom.pumpx2.pump.messages.response.control.SetActiveIDPResponse
import com.jwoglom.pumpx2.pump.messages.response.control.SetIDPSegmentResponse
import com.jwoglom.pumpx2.pump.messages.response.control.SetIDPSettingsResponse
import com.jwoglom.pumpx2.pump.messages.response.control.SetMaxBasalLimitResponse
import com.jwoglom.pumpx2.pump.messages.response.control.SetMaxBolusLimitResponse
import com.jwoglom.pumpx2.pump.messages.response.control.SetPumpSoundsResponse
import com.jwoglom.pumpx2.pump.messages.response.control.SetQuickBolusSettingsResponse
import com.jwoglom.pumpx2.pump.messages.response.control.SetTempRateResponse
import com.jwoglom.pumpx2.pump.messages.response.control.StopTempRateResponse
import com.jwoglom.pumpx2.pump.messages.response.control.SuspendPumpingResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ActiveAamBitsResponse.AamType
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.AlarmStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.AlertStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ApiVersionResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.BasalLimitSettingsResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ControlIQInfoV2Response
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentBatteryV2Response
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.CurrentBolusStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.GlobalMaxBolusSettingsResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HighestAamResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HistoryLogResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HistoryLogStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HomeScreenMirrorResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.IDPSegmentResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.IDPSettingsResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.InsulinStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.LastBolusStatusV2Response
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.MalfunctionBitmaskStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ProfileStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.PumpFeaturesV2Response
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.PumpGlobalsResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.PumpVersionResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.TempRateResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.TimeSinceResetResponse
import com.jwoglom.pumpx2.pump.messages.response.historyLog.AlarmActivatedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.AlertActivatedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusCompletedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.HistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.HistoryLogStreamResponse
import com.jwoglom.pumpx2.pump.messages.response.historyLog.PumpingResumedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.PumpingSuspendedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.TempRateActivatedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.TempRateCompletedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.qualifyingEvent.QualifyingEvent
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.math.BigInteger
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * An emulated Tandem Mobi at the level of pumpX2 messages: a request in, the answers out, as a real pump's bytes are
 * parsed into them. [TandemEmulatorTransport] is the link that carries them, with the times and the faults.
 *
 * Source of what is copied: a capture of a real Mobi with the AAPS driver, 2026-12-09 (a temp basal read and set, an
 * SMB of 0.13 U with its status reads, qualifying events, a history read). Everything else is marked UNVERIFIED.
 *
 * The pump is brought up to the time of each call ([settle]): a bolus gives what its time allows, a temp basal ends
 * when its time is over. What the pump then reports by itself (qualifying events) goes to [eventSink].
 */
class TandemPumpEmulator(
    val state: TandemPumpState = TandemPumpState(),
    private val aapsLogger: AAPSLogger? = null
) {

    @Volatile var speed: EmulatorSpeed = EmulatorSpeed.FAST

    /** Where the pump's qualifying events go. Set by the transport. */
    @Volatile internal var eventSink: ((Set<QualifyingEvent>) -> Unit)? = null

    private val lostCommands = ArrayList<EmulatedCommand>()
    private val lostAnswers = ArrayList<EmulatedCommand>()

    /** Until when (phone time) every answer to a request of this class is lost, see [loseAnswersTo]. */
    private val lostAnswersUntil = HashMap<Class<out Message>, Long>()

    /** How long after its end the next bolus shows as the last bolus, see [reportNextLastBolusLate]. */
    private var nextLastBolusLateMs = 0L
    /** The last bolus shown until [lastBolusShownFrom]; null: the last bolus is shown at once. */
    private var olderLastBolus: TandemPumpState.EndedBolus? = null
    private var lastBolusShownFrom = 0L

    /** Events made under the lock, sent after it. */
    private val outbox = ArrayList<Set<QualifyingEvent>>()

    private var streamId = 0

    init {
        synchronized(state) {
            if (state.history.isEmpty()) {
                // UNVERIFIED: a new emulated pump has one record, so its history starts at sequence 0 as the driver
                // asks it from there. A real pump's log is long; the first record of a new one is not known.
                record { pts, seq -> PumpingResumedHistoryLog(pts, seq, PRE_RESUME_STATE, (state.reservoirMilliunits / 1000).toInt()) }
            }
            if (state.profiles.isEmpty()) addDefaultProfile()
        }
    }

    /**
     * What a request brings back: the [messages] in order, the first after [delayMs], or none when the request or its
     * answer is lost. Then the [events] the pump reports, which go out after the answer, as on the real pump.
     */
    class Answer(val messages: List<Message>, val delayMs: Long, val events: List<Set<QualifyingEvent>>)

    // --- The link ---

    /** The answers the pump sends after a connect, as pumpX2 asks for them after the authentication. */
    internal fun handshake(): List<Message> = atNow { now ->
        listOf(
            ApiVersionResponse(state.apiMajor, state.apiMinor),
            pumpVersion(),
            TimeSinceResetResponse(pumpSeconds(now), (now - state.resetTimeMs) / 1000)
        )
    }

    /** Handles [request]. The events of the pump come back in the answer, not through [eventSink]. */
    internal fun handle(request: Message): Answer = synchronized(state) {
        val now = System.currentTimeMillis()
        settle(now)
        state.commands++
        val command = commandOf(request)
        val messages = when {
            take(lostCommands, command) -> {
                log("lost command ${request.javaClass.simpleName}")
                emptyList()
            }

            else                        -> answer(request, now).let { answer ->
                if (now < (lostAnswersUntil[request.javaClass] ?: 0L)) {
                    log("lost answer to ${request.javaClass.simpleName} (for a while)")
                    emptyList()
                } else if (take(lostAnswers, command)) {
                    log("lost answer to ${request.javaClass.simpleName}")
                    emptyList()
                } else answer
            }
        }
        Answer(messages, answerDelay(request), outbox.toList().also { outbox.clear() })
    }

    private fun answer(request: Message, now: Long): List<Message> = when (request) {
        // Status reads
        is HomeScreenMirrorRequest       -> listOf(homeScreenMirror())
        is AlertStatusRequest            -> listOf(AlertStatusResponse(bits(state.alerts)))
        is AlarmStatusRequest            -> listOf(AlarmStatusResponse(bits(state.alarms)))
        is MalfunctionStatusRequest      -> listOf(MalfunctionBitmaskStatusResponse(bits(setOfNotNull(state.malfunctionId))))
        is ActiveAamBitsRequest          -> listOf(activeAamBits(request.cargo[0].toInt()))
        is HighestAamRequest             -> listOf(highestAam())
        is InsulinStatusRequest          -> listOf(InsulinStatusResponse((state.reservoirMilliunits / 1000).toInt(), 0, LOW_INSULIN_UNITS))
        is CurrentBatteryV2Request       -> listOf(CurrentBatteryV2Response(state.batteryPercent, state.batteryPercent, 0, 0, 0, 0, 0))
        is TempRateRequest               -> listOf(tempRate(now))
        is TempRateStatusRequest         -> listOf(tempRateStatus(now))
        is CurrentBolusStatusRequest     -> listOf(currentBolus(now))
        is LastBolusStatusV2Request      -> listOf(lastBolus(now))
        is TimeSinceResetRequest         -> listOf(TimeSinceResetResponse(pumpSeconds(now), (now - state.resetTimeMs) / 1000))
        is PumpVersionRequest            -> listOf(pumpVersion())

        // Settings reads
        // pumpX2 test, "standard" case: weight 150 lb, TDI 75 U, control state 3. Only the closed loop flag is ours.
        is ControlIQInfoV2Request        -> listOf(ControlIQInfoV2Response(state.closedLoopEnabled, 150, 1, 75, 0, 1, 2, 0, 3, 0, 0, 0))
        is BasalLimitSettingsRequest     -> listOf(BasalLimitSettingsResponse(state.maxBasalMilliunits, DEFAULT_MAX_BASAL))
        is GlobalMaxBolusSettingsRequest -> listOf(GlobalMaxBolusSettingsResponse(state.maxBolusMilliunits, DEFAULT_MAX_BOLUS))
        is PumpGlobalsRequest            -> listOf(pumpGlobals())
        // pumpX2 test: the bitmask of index 2. UNVERIFIED: that it is a Mobi's.
        is PumpFeaturesV2Request         -> listOf(PumpFeaturesV2Response(0, 2, 249_425_407L))

        // Settings writes. UNVERIFIED: each is taken at once and answered with status 0.
        is SetMaxBolusLimitRequest       -> {
            state.maxBolusMilliunits = request.maxBolusMilliunits
            listOf(SetMaxBolusLimitResponse(0))
        }

        is SetMaxBasalLimitRequest       -> {
            state.maxBasalMilliunits = request.maxHourlyBasalMilliunits
            listOf(SetMaxBasalLimitResponse(0))
        }

        is ChangeControlIQSettingsRequest -> {
            state.closedLoopEnabled = request.isEnabled
            listOf(ChangeControlIQSettingsResponse(byteArrayOf(0, 0, 0)))
        }

        is SetQuickBolusSettingsRequest  -> {
            state.quickBolusEnabled = request.isEnabled
            state.quickBolusIncrementUnits = request.incrementUnits
            state.quickBolusIncrementCarbs = request.incrementCarbs
            listOf(SetQuickBolusSettingsResponse(byteArrayOf(0)))
        }

        // Only the sounds in the change bitmask change, as the pumpX2 request names them. UNVERIFIED: the CGM sound is
        // not kept, the emulator has no CGM.
        is SetPumpSoundsRequest          -> {
            val changed = SetPumpSoundsRequest.ChangeBitmask.fromBitmask(request.changeBitmaskRaw)
            if (SetPumpSoundsRequest.ChangeBitmask.GENERAL in changed) state.soundGeneral = request.generalAnnunRaw
            if (SetPumpSoundsRequest.ChangeBitmask.QUICK_BOLUS in changed) state.soundQuickBolus = request.quickBolusAnnunRaw
            if (SetPumpSoundsRequest.ChangeBitmask.REMINDER in changed) state.soundReminder = request.reminderAnnunRaw
            if (SetPumpSoundsRequest.ChangeBitmask.ALERT in changed) state.soundAlert = request.alertAnnunRaw
            if (SetPumpSoundsRequest.ChangeBitmask.ALARM in changed) state.soundAlarm = request.alarmAnnunRaw
            listOf(SetPumpSoundsResponse(0))
        }

        is ChangeTimeDateRequest         -> {
            state.clockOffsetMs = request.instant.toEpochMilli() - now
            events(QualifyingEvent.TIME_CHANGE)
            listOf(ChangeTimeDateResponse(0))
        }

        is DismissNotificationRequest    -> {
            state.alerts.remove(request.notificationId.toInt())
            listOf(DismissNotificationResponse(0))
        }

        // Temp basal
        is SetTempRateRequest            -> setTempRate(request, now)
        is StopTempRateRequest           -> stopTempRate(now)

        // Bolus
        is BolusPermissionRequest        -> bolusPermission()
        is InitiateBolusRequest          -> initiateBolus(request, now)
        is CancelBolusRequest            -> cancelBolus(request, now)

        // Insulin stop and start (the driver's screens use them, not the queue)
        is SuspendPumpingRequest         -> {
            setSuspended(true, now)
            listOf(SuspendPumpingResponse(0))
        }

        is ResumePumpingRequest          -> {
            setSuspended(false, now)
            listOf(ResumePumpingResponse(0))
        }

        // Profiles
        is ProfileStatusRequest          -> listOf(profileStatus(now))
        is IDPSettingsRequest            -> listOf(idpSettings(request.idpId))
        is IDPSegmentRequest             -> listOf(idpSegment(request.idpId, request.segmentIndex))
        is CreateIDPRequest              -> createProfile(request)
        is SetIDPSegmentRequest          -> setSegment(request)
        is SetIDPSettingsRequest         -> setProfileSettings(request)
        is RenameIDPRequest              -> renameProfile(request)
        is DeleteIDPRequest              -> deleteProfile(request)
        is SetActiveIDPRequest           -> setActiveProfile(request)

        // History
        is HistoryLogStatusRequest       -> listOf(
            HistoryLogStatusResponse(state.history.size.toLong(), state.history.first().sequenceNum, state.history.last().sequenceNum)
        )

        is HistoryLogRequest             -> historyLog(request)

        // pumpX2 test: BAD_OPCODE for a request the pump does not know. UNVERIFIED: that a Mobi gives it for each of these.
        else                             -> {
            log("no answer known for ${request.javaClass.simpleName}")
            listOf(ErrorResponse(request.opCode().toInt(), BAD_OPCODE))
        }
    }

    // --- Temp basal ---

    private fun setTempRate(request: SetTempRateRequest, now: Long): List<Message> {
        // UNVERIFIED: the pump refuses a temp basal while the insulin is stopped, with status 1.
        if (state.suspended) return listOf(SetTempRateResponse(1, 0))
        state.tempRate?.let { endTempRate(it, now) }
        val rate = TandemPumpState.TempRate(
            id = state.takeTempRateId(),
            percent = request.percent,
            startMs = now,
            durationMs = request.minutes * MS_PER_MINUTE
        )
        state.tempRate = rate
        // pumpX2 tests: the duration is in ms (7200000 for 2 h).
        recordBytes { pts, seq -> TempRateActivatedHistoryLog(pts, seq, rate.percent.toFloat(), rate.durationMs.toFloat(), rate.id).cargo }
        // Seen on the real pump after a temp basal: HOME_SCREEN_CHANGE and BASAL_CHANGE.
        events(QualifyingEvent.HOME_SCREEN_CHANGE, QualifyingEvent.BASAL_CHANGE)
        scheduleSettle(rate.endMs())
        return listOf(SetTempRateResponse(0, rate.id))
    }

    private fun stopTempRate(now: Long): List<Message> {
        // UNVERIFIED: a stop with no temp basal running is answered with status 1 and id 0.
        val rate = state.tempRate ?: return listOf(StopTempRateResponse(1, 0))
        endTempRate(rate, now)
        // UNVERIFIED: the same events as for a start.
        events(QualifyingEvent.HOME_SCREEN_CHANGE, QualifyingEvent.BASAL_CHANGE)
        return listOf(StopTempRateResponse(0, rate.id))
    }

    private fun endTempRate(rate: TandemPumpState.TempRate, now: Long) {
        state.tempRate = null
        // pumpX2 tests: the time left is in ms (0 when it ran to its end, 900000 for 15 min stopped at once).
        val left = (rate.endMs() - now).coerceAtLeast(0)
        recordBytes { pts, seq -> TempRateCompletedHistoryLog(pts, seq, rate.id, left).cargo }
    }

    /** As captured: inactive is percentage 100, start 0, duration 0. UNVERIFIED: the duration of an active one is its whole length, in seconds. */
    private fun tempRate(now: Long): TempRateResponse {
        val rate = state.tempRate ?: return TempRateResponse(false, 100, 0, 0)
        return TempRateResponse(true, rate.percent, pumpSeconds(rate.startMs), rate.durationMs / 1000)
    }

    /**
     * The running TBR with its id. Layout as a real Mobi sent it (2026-12-15, while a 125 % TBR of 30 min ran):
     * {1, 92,52, 125, -27,-23,-89,35, -109,-53,7,0, 8,7,0,0}: active, id 13404, percent, start (pump time), seconds
     * since the pump reset, duration in seconds; the id is the one of `SetTempRateResponse`. pumpX2 has no field
     * constructor, so the bytes are built here. UNVERIFIED: the answer with no TBR (all 0, percent 100).
     */
    private fun tempRateStatus(now: Long): TempRateStatusResponse {
        val rate = state.tempRate
        val cargo = ByteBuffer.allocate(TEMP_RATE_STATUS_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        if (rate == null) {
            cargo.put(0).putShort(0).put(100.toByte()).putInt(0).putInt(0).putInt(0)
        } else {
            cargo.put(1).putShort(rate.id.toShort()).put(rate.percent.toByte())
                .putInt(pumpSeconds(rate.startMs).toInt())
                .putInt(((now - state.resetTimeMs) / 1000).toInt())
                .putInt((rate.durationMs / 1000).toInt())
        }
        return TempRateStatusResponse(cargo.array())
    }

    // --- Bolus ---

    private fun bolusPermission(): List<Message> {
        // pumpX2 test (t:slim): status 1, id 0, nack 1 (INVALID_PUMPING_STATE) while the insulin is stopped.
        // UNVERIFIED: the same answer while a bolus runs or the cartridge is empty.
        if (state.bolus != null || state.suspended || state.reservoirMilliunits <= 0) return listOf(BolusPermissionResponse(1, 0, 1))
        state.permittedBolusId = state.takeBolusId()
        return listOf(BolusPermissionResponse(0, state.permittedBolusId, 0))
    }

    private fun initiateBolus(request: InitiateBolusRequest, now: Long): List<Message> {
        val id = request.bolusID
        val volume = request.totalVolume
        // UNVERIFIED: the refusal (status 1, statusType 1) of a start that names no permitted id, or asks more than the
        // cartridge holds or the max bolus allows.
        if (id == 0 || id != state.permittedBolusId || state.bolus != null || state.suspended ||
            volume <= 0 || volume > state.reservoirMilliunits || volume > state.maxBolusMilliunits
        ) return listOf(InitiateBolusResponse(1, id, 1))
        state.permittedBolusId = 0
        startBolus(id, volume, BOLUS_SOURCE_APP, now)
        // Seen on the real pump after a bolus start.
        events(QualifyingEvent.HOME_SCREEN_CHANGE, QualifyingEvent.BOLUS_CHANGE, QualifyingEvent.PUMPING_STATUS)
        return listOf(InitiateBolusResponse(0, id, 0))
    }

    private fun startBolus(id: Int, volume: Long, sourceId: Int, now: Long) {
        val real = speed == EmulatorSpeed.REAL
        val bolus = TandemPumpState.RunningBolus(
            id = id,
            requestedMilliunits = volume,
            sourceId = sourceId,
            requestedAtMs = now,
            deliveryStartMs = now + if (real) REAL_REQUESTING_MS else FAST_REQUESTING_MS,
            msPerUnit = if (real) REAL_MS_PER_UNIT else maxOf(FAST_MS_PER_UNIT, FAST_MIN_DELIVERY_MS * 1000 / volume),
            stopAtMilliunits = state.stopNextBolusAtMilliunits
        )
        state.stopNextBolusAtMilliunits = null
        state.bolus = bolus
        scheduleSettle(bolus.endMs())
    }

    private fun cancelBolus(request: CancelBolusRequest, now: Long): List<Message> {
        val bolus = state.bolus
        // pumpX2: FAILED(1) with INVALID_OR_ALREADY_DELIVERED(2) when there is no such bolus.
        if (bolus == null || bolus.id != request.bolusId) return listOf(CancelBolusResponse(1, request.bolusId, 2))
        endBolus(bolus, now, STOPPED_BY_USER)
        events(QualifyingEvent.HOME_SCREEN_CHANGE, QualifyingEvent.BOLUS_CHANGE)
        return listOf(CancelBolusResponse(0, bolus.id, 0))
    }

    /**
     * As captured: "requesting" (2) with the request time, then "delivering" (1) with the delivery start, then all 0.
     */
    private fun currentBolus(now: Long): CurrentBolusStatusResponse {
        val bolus = state.bolus ?: return CurrentBolusStatusResponse(0, 0, 0, 0, 0, 0)
        return if (now < bolus.deliveryStartMs)
            CurrentBolusStatusResponse(REQUESTING, bolus.id, pumpSeconds(bolus.requestedAtMs), bolus.requestedMilliunits, bolus.sourceId, 0)
        else
            CurrentBolusStatusResponse(DELIVERING, bolus.id, pumpSeconds(bolus.deliveryStartMs), bolus.requestedMilliunits, bolus.sourceId, 0)
    }

    /** As captured: status 1, the time of the end, what it gave. UNVERIFIED: all 0 before the first bolus. */
    private fun lastBolus(now: Long): LastBolusStatusV2Response {
        val shown = if (now < lastBolusShownFrom) olderLastBolus else state.lastBolus
        val last = shown ?: return LastBolusStatusV2Response(0, 0, 0, 0, 0, 0, 0, 0, 0)
        return LastBolusStatusV2Response(
            1, last.id, pumpSeconds(last.endMs), last.deliveredMilliunits, last.statusId, last.sourceId, 0, 0, last.requestedMilliunits
        )
    }

    private fun endBolus(bolus: TandemPumpState.RunningBolus, at: Long, statusId: Int) {
        val delivered = bolus.deliveredAt(at)
        state.bolus = null
        state.reservoirMilliunits = (state.reservoirMilliunits - delivered).coerceAtLeast(0)
        state.deliveredBoluses.add(delivered / 1000.0)
        if (nextLastBolusLateMs > 0) {
            olderLastBolus = state.lastBolus
            lastBolusShownFrom = at + nextLastBolusLateMs
            nextLastBolusLateMs = 0
        }
        state.lastBolus = TandemPumpState.EndedBolus(bolus.id, bolus.requestedMilliunits, delivered, bolus.sourceId, at, statusId)
        // UNVERIFIED: the completion status id in the log is the bolus status of LastBolusStatusV2.
        record(at) { pts, seq ->
            BolusCompletedHistoryLog(pts, seq, statusId, bolus.id, 0f, delivered / 1000f, bolus.requestedMilliunits / 1000f, MOBI_HEADER_HIGH_NIBBLE)
        }
    }

    // --- Insulin stop ---

    private fun setSuspended(suspended: Boolean, now: Long) {
        if (state.suspended == suspended) return
        state.suspended = suspended
        val units = (state.reservoirMilliunits / 1000).toInt()
        if (suspended) {
            // UNVERIFIED: a stop ends a running bolus and temp basal.
            state.bolus?.let { endBolus(it, now, STOPPED_BY_USER) }
            state.tempRate?.let { endTempRate(it, now) }
            // pumpX2 tests: state 106, reason 0 (the user), timeout 15 on a Mobi.
            record { pts, seq -> PumpingSuspendedHistoryLog(pts, seq, PRE_SUSPEND_STATE, units, 0, MOBI_RPA_TIMEOUT) }
            events(QualifyingEvent.PUMP_SUSPEND, QualifyingEvent.HOME_SCREEN_CHANGE, QualifyingEvent.PUMPING_STATUS)
        } else {
            record { pts, seq -> PumpingResumedHistoryLog(pts, seq, PRE_RESUME_STATE, units) }
            events(QualifyingEvent.PUMP_RESUME, QualifyingEvent.HOME_SCREEN_CHANGE, QualifyingEvent.PUMPING_STATUS)
        }
    }

    // --- Profiles ---

    /** UNVERIFIED: an emulated pump comes with one profile of one segment, 1.0 U/h, active. */
    private fun addDefaultProfile() {
        val id = state.nextProfileId++
        state.profiles[id] = TandemPumpState.Profile(
            id, "Default", 300, true, arrayListOf(TandemPumpState.Segment(0, 1000, 10_000, 110, 50))
        )
        state.activeProfileId = id
    }

    /** UNVERIFIED: the active profile is in slot 0, a free slot is -1. */
    private fun profileStatus(now: Long): ProfileStatusResponse {
        val ids = profileSlots()
        val slot = { i: Int -> ids.getOrElse(i) { -1 } }
        return ProfileStatusResponse(ids.size, slot(0), slot(1), slot(2), slot(3), slot(4), slot(5), activeSegment(now))
    }

    private fun activeSegment(now: Long): Int {
        val profile = state.profiles[state.activeProfileId] ?: return 0
        val minutes = Instant.ofEpochMilli(now + state.clockOffsetMs).atZone(ZoneId.systemDefault()).let { it.hour * 60 + it.minute }
        return profile.segments.indexOfLast { it.startMinutes <= minutes }.coerceAtLeast(0)
    }

    private fun idpSettings(id: Int): Message {
        val profile = state.profiles[id] ?: return ErrorResponse(IDPSettingsRequest().opCode().toInt(), UNDEFINED_ERROR)
        return IDPSettingsResponse(profile.id, profile.name, profile.segments.size, profile.insulinDuration, state.maxBolusMilliunits, profile.carbEntry)
    }

    private fun idpSegment(id: Int, index: Int): Message {
        val segment = state.profiles[id]?.segments?.getOrNull(index)
            ?: return ErrorResponse(IDPSegmentRequest().opCode().toInt(), UNDEFINED_ERROR)
        return IDPSegmentResponse(id, index, segment.startMinutes, segment.basalMilliunits, segment.carbRatio, segment.targetBg, segment.isf, ALL_SEGMENT_FIELDS)
    }

    /** The profile ids by slot: the active profile in slot 0, then the others. */
    private fun profileSlots(): List<Int> =
        listOf(state.activeProfileId).filter { it >= 0 } + state.profiles.keys.filter { it != state.activeProfileId }

    /**
     * UNVERIFIED: a new profile becomes the active one when there is none. A pump holds at most [MAX_PROFILES]
     * profiles; a create after that is refused with status 1.
     */
    private fun createProfile(request: CreateIDPRequest): List<Message> {
        if (state.profiles.size >= MAX_PROFILES) return listOf(CreateIDPResponse(1, 0))
        val id = state.nextProfileId++
        state.profiles[id] = TandemPumpState.Profile(
            id, request.profileName, request.profileInsulinDuration, request.profileCarbEntry != 0,
            arrayListOf(
                TandemPumpState.Segment(
                    request.firstSegmentProfileStartTime, request.firstSegmentProfileBasalRate,
                    request.firstSegmentProfileCarbRatio.toLong(), request.firstSegmentProfileTargetBG, request.firstSegmentProfileISF
                )
            )
        )
        if (state.activeProfileId < 0) state.activeProfileId = id
        events(QualifyingEvent.PROFILE_CHANGE)
        return listOf(CreateIDPResponse(0, id))
    }

    /**
     * pumpX2 test: the answer is {status, 2} with status 0 for OK. UNVERIFIED: that the second byte is the profile id,
     * the status of a refusal, and that a create puts the segment at its index.
     */
    private fun setSegment(request: SetIDPSegmentRequest): List<Message> {

        val expectedProfileId = profileSlots().getOrNull(request.profileIndex)

        if (expectedProfileId != request.idpId) {
            log(
                "Profile slot mismatch: id=${request.idpId}, " +
                    "slot=${request.profileIndex}, expected=$expectedProfileId"
            )

            return listOf(
                SetIDPSegmentResponse(
                    byteArrayOf(1, request.idpId.toByte())
                )
            )
        }

        val segments = state.profiles[request.idpId]?.segments ?: return listOf(SetIDPSegmentResponse(byteArrayOf(1, request.idpId.toByte())))
        val segment = TandemPumpState.Segment(
            request.profileStartTime, request.profileBasalRate, request.profileCarbRatio, request.profileTargetBG, request.profileISF
        )
        val index = request.segmentIndex
        val done = when (request.operation) {
            SetIDPSegmentRequest.IDPSegmentOperation.MODIFY_SEGMENT_ID -> index in segments.indices && segments.set(index, segment) != null
            SetIDPSegmentRequest.IDPSegmentOperation.CREATE_SEGMENT -> {
                if (segments.size >= 16 ||
                    segments.any { it.startMinutes == segment.startMinutes }
                ) {
                    false
                } else if (index == 0) {
                    segments.add(segment)
                    true
                } else if (index in 1..segments.size) {
                    segments.add(index, segment)
                    true
                } else {
                    false
                }
            }

            SetIDPSegmentRequest.IDPSegmentOperation.DELETE_SEGMENT_ID -> index in segments.indices && segments.size > 1 && segments.removeAt(index) != null
            else                                                       -> false
        }
        if (done) events(QualifyingEvent.PROFILE_CHANGE)
        return listOf(SetIDPSegmentResponse(byteArrayOf(if (done) 0 else 1, request.idpId.toByte())))
    }

    /**
     * UNVERIFIED: the insulin duration or the carb entry of one profile. As for a segment, the profile id must be the
     * one in the slot of the request; else the answer is status 1.
     */
    private fun setProfileSettings(request: SetIDPSettingsRequest): List<Message> {
        val profile = state.profiles[request.idpId]
        if (profile == null || profileSlots().getOrNull(request.profileIndex) != request.idpId) {
            log("Profile settings refused: id=${request.idpId}, slot=${request.profileIndex}")
            return listOf(SetIDPSettingsResponse(1))
        }
        when (request.changeType) {
            SetIDPSettingsRequest.ChangeType.CHANGE_INSULIN_DURATION -> profile.insulinDuration = request.profileInsulinDuration
            SetIDPSettingsRequest.ChangeType.CHANGE_CARB_ENTRY       -> profile.carbEntry = request.profileCarbEntry != 0
            else                                                     -> return listOf(SetIDPSettingsResponse(1))
        }
        events(QualifyingEvent.PROFILE_CHANGE)
        return listOf(SetIDPSettingsResponse(0))
    }

    /** UNVERIFIED: the answer has the number of profiles; an unknown id is refused with status 1. */
    private fun renameProfile(request: RenameIDPRequest): List<Message> {
        val profile = state.profiles[request.idpId] ?: return listOf(RenameIDPResponse(1, state.profiles.size))
        profile.name = request.profileName
        events(QualifyingEvent.PROFILE_CHANGE)
        return listOf(RenameIDPResponse(0, state.profiles.size))
    }

    /** UNVERIFIED: the active profile cannot be deleted; that and an unknown id are refused with status 1. */
    private fun deleteProfile(request: DeleteIDPRequest): List<Message> {
        if (request.idpId == state.activeProfileId || state.profiles.remove(request.idpId) == null) {
            return listOf(DeleteIDPResponse(1, request.idpId))
        }
        events(QualifyingEvent.PROFILE_CHANGE)
        return listOf(DeleteIDPResponse(0, request.idpId))
    }

    /** UNVERIFIED: the profile becomes the active one (slot 0); an unknown id is refused with status 1. */
    private fun setActiveProfile(request: SetActiveIDPRequest): List<Message> {
        if (!state.profiles.containsKey(request.idpId)) return listOf(SetActiveIDPResponse(1))
        state.activeProfileId = request.idpId
        events(QualifyingEvent.PROFILE_CHANGE)
        return listOf(SetActiveIDPResponse(0))
    }

    // --- History ---

    /**
     * The answer to a log request, then the records in stream messages. Captured and in the pumpX2 tests: up to 3
     * records in a stream message, the newest first.
     *
     * The number in the request is the NEWEST record asked for: the pump sends the [HistoryLogRequest.numberOfLogs]
     * records that end at it, not the ones that start at it (seen on a real Mobi, 2026-12-21). A record is in the
     * history as soon as the action is done. UNVERIFIED: the order of the messages (oldest first here), and what a
     * real pump sends for numbers it does not hold (here: nothing for them).
     */
    private fun historyLog(request: HistoryLogRequest): List<Message> {
        val last = request.startLog
        val first = last - request.numberOfLogs + 1
        val records = state.history.filter { it.sequenceNum in first..last }.map { it.bytes }
        val id = (streamId++) and 0x7F
        return listOf(HistoryLogResponse(0, id)) +
            records.chunked(RECORDS_PER_STREAM_MESSAGE).map { HistoryLogStreamResponse(it.size, id, it.reversed()) }
    }

    /** Adds a record to the history log at [at], with the next sequence number. */
    private fun record(at: Long = System.currentTimeMillis(), build: (pumpTimeSec: Long, sequenceNum: Long) -> HistoryLog) =
        recordBytes(at) { pts, seq -> build(pts, seq).cargo }

    private fun recordBytes(at: Long = System.currentTimeMillis(), build: (pumpTimeSec: Long, sequenceNum: Long) -> ByteArray) {
        val seq = state.nextSequenceNum++
        state.history.add(TandemPumpState.HistoryRecord(seq, build(pumpSeconds(at), seq)))
    }

    // --- Hooks for tests, see TandemEmulatorTransport ---

    fun loseCommand(command: EmulatedCommand): Boolean = synchronized(state) {
        if (command == EmulatedCommand.EXTENDED_BOLUS_START || command == EmulatedCommand.EXTENDED_BOLUS_STOP) return false
        lostCommands.add(command)
    }

    fun loseAnswer(command: EmulatedCommand): Boolean = synchronized(state) {
        if (command == EmulatedCommand.EXTENDED_BOLUS_START || command == EmulatedCommand.EXTENDED_BOLUS_STOP) return false
        lostAnswers.add(command)
    }

    /**
     * Every answer to a request of [requestClass] is lost for the next [forMs] (0 ends it). Unlike [loseAnswer], which
     * loses one answer, this is for a pump that does not answer for a while, for example during a bolus. Tandem only,
     * not in `PumpEmulatorControl`. UNVERIFIED: not seen on a real Mobi; it stands for a bad link.
     */
    fun loseAnswersTo(requestClass: Class<out Message>, forMs: Long): Boolean = synchronized(state) {
        lostAnswersUntil[requestClass] = System.currentTimeMillis() + forMs
        true
    }

    /**
     * The next bolus shows as the last bolus (`LastBolusStatusV2`) only [lateMs] after its end; until then the pump
     * gives the bolus before it. Tandem only. UNVERIFIED: not seen on a real Mobi; it is the case the driver checks the
     * bolus id for.
     */
    fun reportNextLastBolusLate(lateMs: Long): Boolean = synchronized(state) {
        nextLastBolusLateMs = lateMs
        true
    }

    /** Only the first fault can fire, so faults fire in the order the test set them. */
    private fun take(faults: MutableList<EmulatedCommand>, command: EmulatedCommand?): Boolean =
        command != null && faults.firstOrNull() == command && faults.removeAt(0) == command

    /** The next bolus stops after [units], as at an occlusion: the occlusion alarm is raised then. */
    fun stopNextBolusAt(units: Double): Boolean = atNow {
        state.stopNextBolusAtMilliunits = (units * 1000 + 0.5).toLong()
        true
    }

    fun shiftClock(offsetMs: Long): Boolean = atNow {
        state.clockOffsetMs += offsetMs
        true
    }

    /**
     * A bolus with the button of the pump (quick bolus), without the app. UNVERIFIED: it starts at once, at the speed
     * of a bolus from the app, and the pump refuses it while a bolus runs or the insulin is stopped.
     */
    fun bolusOnPump(units: Double): Boolean = atNow { now ->
        val volume = (units * 1000 + 0.5).toLong()
        if (state.bolus != null || state.suspended || volume <= 0 || volume > state.reservoirMilliunits) return@atNow false
        startBolus(state.takeBolusId(), volume, BOLUS_SOURCE_BUTTON, now)
        events(QualifyingEvent.HOME_SCREEN_CHANGE, QualifyingEvent.BOLUS_CHANGE, QualifyingEvent.PUMPING_STATUS)
        true
    }

    /**
     * The user stops ([suspended] true) or starts the insulin in the ControlX2 app, while AAPS does not run: the Mobi's
     * button cannot do it. The transport refuses it while AAPS holds the link.
     */
    fun suspendOnPump(suspended: Boolean): Boolean = atNow { now ->
        setSuspended(suspended, now)
        true
    }

    /**
     * A Mobi is kept: the same pump, back after a reset (as after a flat battery). UNVERIFIED: no temp basal and no
     * bolus runs on after it.
     */
    fun reset(): Boolean = atNow { now ->
        state.bolus?.let { endBolus(it, now, STOPPED_BY_USER) }
        state.tempRate?.let { endTempRate(it, now) }
        state.resetTimeMs = now
        true
    }

    /**
     * Raises [alarm]: it is active in the alert or alarm status, logged, and reported with a qualifying event. Null for
     * an alarm this pump does not raise. UNVERIFIED: the ids and that the pump logs each when it raises it.
     */
    internal fun raise(alarm: EmulatedAlarm): Boolean = atNow { now ->
        when (alarm) {
            EmulatedAlarm.LOW_RESERVOIR   -> alert(AlertStatusResponse.AlertResponseType.LOW_INSULIN_ALERT.id)
            EmulatedAlarm.LOW_BATTERY     -> alert(AlertStatusResponse.AlertResponseType.LOW_POWER_ALERT.id)
            EmulatedAlarm.OCCLUSION       -> alarm(AlarmStatusResponse.AlarmResponseType.OCCLUSION_ALARM.id, now)
            EmulatedAlarm.EMPTY_RESERVOIR -> alarm(AlarmStatusResponse.AlarmResponseType.EMPTY_CARTRIDGE_ALARM.id, now)
            // Not known how a Mobi reports this.
            EmulatedAlarm.STOPPED_TOO_LONG -> return@atNow false
        }
        true
    }

    /**
     * The pump has a malfunction with the code `id-fault` and gives no insulin any more. Tandem only. UNVERIFIED: a real one was
     * not seen. The answers are those of the pumpX2 test, the reported event is the one pumpX2 names for it.
     */
    fun raiseMalfunction(id: Int, fault: Long) = atNow { now ->
        state.malfunctionId = id
        state.malfunctionFault = fault
        state.bolus?.let { endBolus(it, now, STOPPED_BY_ALARM) }
        events(QualifyingEvent.MALFUNCTION)
    }

    private fun alert(id: Int) {
        state.alerts.add(id)
        record { pts, seq -> AlertActivatedHistoryLog(pts, seq, id.toLong()) }
        events(QualifyingEvent.ALERT)
    }

    /** UNVERIFIED: an alarm stops a running bolus, as an occlusion does. */
    private fun alarm(id: Int, now: Long) {
        state.alarms.add(id)
        state.bolus?.let { endBolus(it, now, STOPPED_BY_ALARM) }
        record { pts, seq -> AlarmActivatedHistoryLog(pts, seq, id.toLong()) }
        events(QualifyingEvent.ALARM, QualifyingEvent.HOME_SCREEN_CHANGE)
    }

    /** What the pump holds now. @param linkUp a phone is connected, which only the transport knows */
    fun snapshot(linkUp: Boolean): EmulatedPumpState = atNow { now ->
        // The reservoir counts what the running bolus gave so far: the pump takes the insulin while it gives it, not
        // at the end. The pump's own InsulinStatusResponse still gives the reservoir without it. UNVERIFIED: how often
        // a real Mobi updates its reservoir during a bolus was not captured.
        val given = state.bolus?.deliveredAt(now) ?: 0L
        EmulatedPumpState(
            boluses = state.deliveredBoluses.toList(),
            bolusRunning = state.bolus != null,
            tempBasal = state.tempRate?.let { EmulatedTempBasal(absolute = null, percent = it.percent) },
            suspended = state.suspended,
            reservoir = (state.reservoirMilliunits - given).coerceAtLeast(0) / 1000.0,
            linkUp = linkUp,
            commands = state.commands,
            battery = state.batteryPercent,
            basal = basalByHour()
        )
    }

    /** The basal of the active profile, for each hour of the day, in U/h. */
    private fun basalByHour(): List<Double>? {
        val segments = state.profiles[state.activeProfileId]?.segments ?: return null
        return (0 until 24).map { hour -> (segments.lastOrNull { it.startMinutes <= hour * 60 } ?: segments.first()).basalMilliunits / 1000.0 }
    }

    /** All the pump holds, with the bolus it gives, for a test that kills the app. Read back with [restore]. */
    fun saveState(): ByteArray = atNow {
        ByteArrayOutputStream().also { bytes -> ObjectOutputStream(bytes).use { it.writeObject(state) } }.toByteArray()
    }

    // --- Helpers ---

    /** Brings the pump up to now, runs [block] under the lock, then sends what the pump reported meanwhile. */
    private fun <T> atNow(block: (now: Long) -> T): T {
        val (result, reports) = synchronized(state) {
            val now = System.currentTimeMillis()
            settle(now)
            block(now) to outbox.toList().also { outbox.clear() }
        }
        reports.forEach { eventSink?.invoke(it) }
        return result
    }

    /** What happened by itself up to [now]: a bolus that ended, a temp basal whose time is over. */
    private fun settle(now: Long) {
        state.bolus?.let { bolus ->
            if (now >= bolus.endMs()) {
                val stopped = bolus.stopAtMilliunits != null && bolus.stopAtMilliunits < bolus.requestedMilliunits
                endBolus(bolus, bolus.endMs(), if (stopped) STOPPED_BY_ALARM else COMPLETE)
                if (stopped) alarm(AlarmStatusResponse.AlarmResponseType.OCCLUSION_ALARM.id, bolus.endMs())
                // UNVERIFIED: the events at the end of a bolus.
                events(QualifyingEvent.HOME_SCREEN_CHANGE, QualifyingEvent.BOLUS_CHANGE, QualifyingEvent.PUMPING_STATUS)
            }
        }
        state.tempRate?.let { rate ->
            if (now >= rate.endMs()) {
                endTempRate(rate, rate.endMs())
                events(QualifyingEvent.HOME_SCREEN_CHANGE, QualifyingEvent.BASAL_CHANGE)
            }
        }
    }

    /** Settles the pump at [at], so its reports go out then even when nobody asks. */
    private fun scheduleSettle(at: Long) {
        timer.schedule({ atNow { } }, (at - System.currentTimeMillis()).coerceAtLeast(0) + 1, TimeUnit.MILLISECONDS)
    }

    private fun events(vararg events: QualifyingEvent) {
        outbox.add(events.toSet())
    }

    /** Captured on a real pump with a temp basal and no CGM, except the bolus and basal icons that change. */
    private fun homeScreenMirror(): HomeScreenMirrorResponse {
        val basalIcon = when {
            state.suspended                -> BASAL_ICON_SUSPEND
            state.tempRate?.percent == 0   -> BASAL_ICON_ZERO_TEMP_RATE
            state.tempRate != null         -> BASAL_ICON_TEMP_RATE
            else                           -> BASAL_ICON_BASAL
        }
        // UNVERIFIED: the bolus icon while a bolus runs.
        val bolusIcon = if (state.bolus != null) BOLUS_ICON_BOLUS else HIDE_ICON
        return HomeScreenMirrorResponse(0, CGM_ALERT_NO_ERROR, HIDE_ICON, HIDE_ICON, bolusIcon, basalIcon, HIDE_ICON, false, false)
    }

    /** pumpX2 test of a Mobi (the msp version and pcba revision are 0 there). The serial is a random one. */
    private fun pumpVersion(): PumpVersionResponse =
        PumpVersionResponse(3_628_697_757L, 0, 0, 0, state.serialNumber, 1_013_045L, "0", 0, "0", MOBI_MODEL_NUMBER)

    /**
     * A Mobi reports its General sound in the bolus field (`bolusAnnun`), not in `buttonAnnun` (seen on a real Mobi by
     * the user, 2026-12-15). UNVERIFIED: the quick bolus fields, and the button and fill tubing sounds as 0.
     */
    private fun pumpGlobals(): PumpGlobalsResponse =
        PumpGlobalsResponse(
            if (state.quickBolusEnabled) 1 else 0, state.quickBolusIncrementUnits, state.quickBolusIncrementCarbs, 0, 0,
            0, state.soundQuickBolus, state.soundGeneral, state.soundReminder, state.soundAlert, state.soundAlarm, 0
        )

    /** UNVERIFIED: that nothing waits for the user to confirm it (the first bitmask). */
    private fun activeAamBits(typeId: Int): ActiveAamBitsResponse {
        val active = when (val type = AamType.fromId(typeId)) {
            AamType.ALERT       -> state.alerts
            AamType.ALARM       -> state.alarms
            AamType.MALFUNCTION -> setOfNotNull(state.malfunctionId)
            else                -> emptySet<Int>().also { log("no active bits for $type") }
        }
        return ActiveAamBitsResponse(BigInteger.ZERO, bits(active), AamType.fromId(typeId))
    }

    /**
     * The most important of what is active: a malfunction, then an alarm, then an alert. All zero when nothing is. UNVERIFIED: the
     * fault of an alarm and an alert, and the last three bytes.
     */
    private fun highestAam(): HighestAamResponse {
        val malfunction = state.malfunctionId
        val other = state.alarms.firstOrNull() ?: state.alerts.firstOrNull()
        return when {
            malfunction != null -> HighestAamResponse(malfunction.toLong(), state.malfunctionFault, ByteArray(3))
            other != null       -> HighestAamResponse(other.toLong(), FAULT_OF_ALARM, ByteArray(3))
            else                -> HighestAamResponse(0, 0, ByteArray(3))
        }
    }

    private fun bits(ids: Set<Int>): BigInteger = ids.fold(BigInteger.ZERO) { acc, id -> acc.setBit(id) }

    /** The pump time, in seconds since 2008-01-01 (UTC), as the pump counts. */
    private fun pumpSeconds(phoneMs: Long): Long = Dates.fromInstantToJan12008EpochSeconds(Instant.ofEpochMilli(phoneMs + state.clockOffsetMs))

    /** Captured: a control request is answered after about 0.9 s, a status read after 60 to 720 ms. */
    private fun answerDelay(request: Message): Long {
        val control = commandOf(request).let { it != null && it != EmulatedCommand.STATUS } ||
            request.javaClass.name.contains(".control.")
        return when (speed) {
            EmulatorSpeed.REAL -> if (control) REAL_CONTROL_ANSWER_MS else REAL_STATUS_ANSWER_MS
            EmulatorSpeed.FAST -> FAST_ANSWER_MS
        }
    }

    /** Requests by what they do, for the faults of a test. */
    private fun commandOf(request: Message): EmulatedCommand? = when (request) {
        is InitiateBolusRequest     -> EmulatedCommand.BOLUS_START
        is CancelBolusRequest       -> EmulatedCommand.BOLUS_STOP
        is SetTempRateRequest       -> EmulatedCommand.TEMP_BASAL_START
        is StopTempRateRequest      -> EmulatedCommand.TEMP_BASAL_STOP
        is CreateIDPRequest,
        is RenameIDPRequest,
        is DeleteIDPRequest,
        is SetActiveIDPRequest,
        is SetIDPSettingsRequest,
        is SetIDPSegmentRequest     -> EmulatedCommand.BASAL_PROFILE

        is HomeScreenMirrorRequest,
        is TempRateRequest,
        is TempRateStatusRequest,
        is CurrentBolusStatusRequest,
        is LastBolusStatusV2Request,
        is InsulinStatusRequest,
        is CurrentBatteryV2Request,
        is AlertStatusRequest,
        is AlarmStatusRequest,
        is MalfunctionStatusRequest,
        is ActiveAamBitsRequest,
        is HighestAamRequest        -> EmulatedCommand.STATUS

        else                        -> null
    }

    private fun log(message: String) = aapsLogger?.debug(LTag.PUMPEMULATOR, "Tandem emulator: $message")

    companion object {

        /** The emulated pump of a test run, kept outside the graph, see [PumpEmulators]. */
        val KEY = PumpEmulators.Key<TandemPumpEmulator>("tandem")

        /** The pump of [saveState], in a new process. Its bolus goes on. */
        fun restore(saved: ByteArray, aapsLogger: AAPSLogger? = null): TandemPumpEmulator =
            TandemPumpEmulator(ObjectInputStream(ByteArrayInputStream(saved)).use { it.readObject() } as TandemPumpState, aapsLogger)

        /** The times of the pump: bolus ends, temp basal ends, delayed answers. One daemon thread for all. */
        internal val timer: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "TandemEmulatorPumpTimer").apply { isDaemon = true }
        }

        private const val MS_PER_MINUTE = 60_000L

        /** UNVERIFIED: the most profiles a Mobi holds, as on a t:slim X2. */
        private const val MAX_PROFILES = 6
        /** Bytes of a `TempRateStatusResponse`. */
        private const val TEMP_RATE_STATUS_SIZE = 16

        // Captured: the bolus status of pumpX2 CurrentBolusStatusResponse.
        private const val REQUESTING = 2
        private const val DELIVERING = 1

        // pumpX2 LastBolusStatus bolus status ids.
        private const val COMPLETE = 3
        private const val STOPPED_BY_USER = 0
        private const val STOPPED_BY_ALARM = 1

        // pumpX2 bolus sources: captured 8 (BLUETOOTH_REMOTE_BOLUS) for a bolus from AAPS; 0 is QUICK_BOLUS.
        private const val BOLUS_SOURCE_APP = 8
        private const val BOLUS_SOURCE_BUTTON = 0

        // Captured: the pump says "requesting" for about 15 s, then gives 0.13 U in about 3 s.
        // UNVERIFIED: the speed for other amounts (one small bolus seen).
        private const val REAL_REQUESTING_MS = 15_000L
        private const val REAL_MS_PER_UNIT = 23_000L
        private const val FAST_REQUESTING_MS = 600L
        private const val FAST_MS_PER_UNIT = 1_000L

        /** The driver polls the bolus every 500 ms and needs to see "delivering" once. */
        private const val FAST_MIN_DELIVERY_MS = 1_200L

        private const val REAL_CONTROL_ANSWER_MS = 900L
        private const val REAL_STATUS_ANSWER_MS = 300L
        private const val FAST_ANSWER_MS = 20L

        /** Captured and in the pumpX2 tests: up to 3 records in one stream message. */
        private const val RECORDS_PER_STREAM_MESSAGE = 3

        // Captured home screen icon ids (pumpX2 HomeScreenMirrorResponse).
        private const val HIDE_ICON = 200
        private const val CGM_ALERT_NO_ERROR = 255

        /** Any fault but zero: the driver must see that the id is the one of an alarm or alert. */
        private const val FAULT_OF_ALARM = 0x2001L
        private const val BASAL_ICON_BASAL = 0
        private const val BASAL_ICON_TEMP_RATE = 2
        private const val BASAL_ICON_ZERO_TEMP_RATE = 3
        private const val BASAL_ICON_SUSPEND = 4
        private const val BOLUS_ICON_BOLUS = 0

        /** pumpX2 test: basal, carb ratio, target and ISF set (1 + 2 + 4 + 8). */
        private const val ALL_SEGMENT_FIELDS = 15

        /** pumpX2 test of InsulinStatusResponse. */
        private const val LOW_INSULIN_UNITS = 35
        private const val DEFAULT_MAX_BASAL = 3_000L
        /** pumpX2 tests: 5000/3000 mU/h basal limit, 25000/10000 mU max bolus. */
        private const val DEFAULT_MAX_BOLUS = 10_000
        // pumpX2 ErrorResponse codes. A segment that does not exist is answered with UNDEFINED_ERROR (pumpX2 test).
        private const val UNDEFINED_ERROR = 0
        private const val BAD_OPCODE = 6

        // pumpX2 history tests.
        private const val PRE_SUSPEND_STATE = 106L
        private const val PRE_RESUME_STATE = 100L
        private const val MOBI_RPA_TIMEOUT = 15
        private const val MOBI_HEADER_HIGH_NIBBLE = 1

        /** pumpX2 test of a Mobi's PumpVersionResponse. */
        private const val MOBI_MODEL_NUMBER = 1_004_000L
    }
}
