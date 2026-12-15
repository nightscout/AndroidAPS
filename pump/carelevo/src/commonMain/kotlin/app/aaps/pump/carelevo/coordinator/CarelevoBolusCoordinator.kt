package app.aaps.pump.carelevo.coordinator

import app.aaps.core.data.model.BS
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.concurrent.aapsIoDispatcher
import app.aaps.core.interfaces.concurrent.sleepBlocking
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.DecimalFormatter
import app.aaps.core.interfaces.utils.Round
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.keys.interfaces.TextRef.Companion.withArgs
import app.aaps.core.ui.CoreUiStrings
import app.aaps.pump.carelevo.CarelevoStrings
import app.aaps.pump.carelevo.ble.CarelevoBleSession
import app.aaps.pump.carelevo.ble.commands.BolusCancelCommand
import app.aaps.pump.carelevo.ble.commands.ExtendBolusCancelCommand
import app.aaps.pump.carelevo.ble.commands.ExtendBolusCommand
import app.aaps.pump.carelevo.ble.commands.ImmediateBolusCommand
import app.aaps.pump.carelevo.ble.commands.InfusionInfoResponse
import app.aaps.pump.carelevo.common.CarelevoPatch
import app.aaps.pump.carelevo.common.latest
import app.aaps.pump.carelevo.coordinator.CarelevoBolusCoordinator.Companion.CANCEL_WAIT_TIMEOUT_MS
import app.aaps.pump.carelevo.coordinator.CarelevoBolusCoordinator.Companion.NEW_STACK_CANCEL_MAX_RETRY
import app.aaps.pump.carelevo.domain.model.ResponseResult
import app.aaps.pump.carelevo.domain.model.bt.InfusionModeResult
import app.aaps.pump.carelevo.domain.model.bt.InfusionModeResult.Companion.codeToInfusionModeCommand
import app.aaps.pump.carelevo.domain.model.bt.SetBolusProgramResult
import app.aaps.pump.carelevo.domain.model.bt.SetBolusProgramResult.Companion.codeToSetBolusProgramCommand
import app.aaps.pump.carelevo.domain.usecase.bolus.CarelevoCancelExtendBolusInfusionUseCase
import app.aaps.pump.carelevo.domain.usecase.bolus.CarelevoCancelImmeBolusInfusionUseCase
import app.aaps.pump.carelevo.domain.usecase.bolus.CarelevoFinishImmeBolusInfusionUseCase
import app.aaps.pump.carelevo.domain.usecase.bolus.CarelevoStartExtendBolusInfusionUseCase
import app.aaps.pump.carelevo.domain.usecase.bolus.CarelevoStartImmeBolusInfusionUseCase
import app.aaps.pump.carelevo.domain.usecase.bolus.model.StartImmeBolusInfusionResponseModel
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Provider
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

@SingleIn(AppScope::class)
class CarelevoBolusCoordinator @Inject constructor(
    private val aapsLogger: AAPSLogger,
    private val rh: TextResolver,
    private val dateUtil: DateUtil,
    private val bolusProgressData: BolusProgressData,
    private val pumpSync: PumpSync,
    private val pumpEnactResultProvider: Provider<PumpEnactResult>,
    private val carelevoPatch: CarelevoPatch,
    private val bleSession: CarelevoBleSession,
    private val startImmeBolusInfusionUseCase: CarelevoStartImmeBolusInfusionUseCase,
    private val finishImmeBolusInfusionUseCase: CarelevoFinishImmeBolusInfusionUseCase,
    private val cancelImmeBolusInfusionUseCase: CarelevoCancelImmeBolusInfusionUseCase,
    private val startExtendBolusInfusionUseCase: CarelevoStartExtendBolusInfusionUseCase,
    private val cancelExtendBolusInfusionUseCase: CarelevoCancelExtendBolusInfusionUseCase,
    private val decimalFormatter: DecimalFormatter
) {

    companion object {

        private const val STOP_BOLUS_TIME_OUT = 15_000L

        /** How long the record of a bolus end may take. */
        private val FINISH_RECORD_TIMEOUT = 3.seconds
        private const val PROGRESS_POLL_MS = 100L
        private const val RESULT_SUCCESS = 0

        // The out-of-band cancel opens a fresh GATT per attempt, so cap retries low — a single bounded
        // connect+write settles a reachable patch; more attempts only lengthen the two-GATT-collision
        // window against an unreachable one (which can't be stopped anyway).
        private const val NEW_STACK_CANCEL_MAX_RETRY = 1

        // Backstop only: the guard normally releases the moment the cancel session finishes (via
        // immeBolusCancelDone), not on this timer. Sized to comfortably exceed a bounded cancel span so the
        // deadline never fires mid-attempt; it just prevents an unexpected hang from blocking the worker forever.
        private const val CANCEL_WAIT_TIMEOUT_MS = 60_000L

        // After a stop the patch did not confirm, the patch is read this long after the expected bolus end. On a
        // real patch a bolus was still running 1-2 s after its expected end.
        private const val BOLUS_END_MARGIN_MS = 3_000L

        // If the patch still reports the bolus running (or does not answer), read it again this many times.
        private const val BOLUS_END_MAX_READS = 6
        private const val BOLUS_END_READ_INTERVAL_MS = 5_000L

        // The patch reports its bolus total in 0.01 U.
        private const val BOLUS_TOTAL_STEP = 0.01
    }

    @Volatile private var isImmeBolusStop = false

    // Pump-reported partial amount of a user-stopped immediate bolus, set together with [isImmeBolusStop].
    @Volatile private var immeBolusStopInfused = 0.0

    // True for the WHOLE out-of-band cancel span (across retries) — the delivery worker's guard blocks
    // while this is set so it can't re-dial the primary link while the cancel's GATT is open (two-GATT status-133).
    @Volatile private var immeBolusCancelInFlight = false

    // Set when the out-of-band cancel has finished, confirmed or not. The delivery worker waits for it, also when
    // the cancel finished before the worker started to wait.
    @Volatile private var immeBolusCancelDone = false

    // Pump id and type of the running immediate bolus, also read by the out-of-band cancel. Every record of the bolus
    // uses this pump id, so a later record of it (recoverLeftoverBolus) updates the first one instead of adding one.
    @Volatile private var immeBolusPumpId: Long = 0
    @Volatile private var immeBolusType: BS.Type = BS.Type.NORMAL

    // Written on the queue worker (handleBolusSuccess), read from the out-of-band cancel thread
    // (calculateMaxRetry in cancelImmediateBolusInternal) — needs the same visibility guarantee
    // as its two sibling flags above.
    @Volatile private var bolusExpectMs: Long = 0

    /** Where the record of a finished bolus is written, after the bolus result went back. A test sets an unconfined dispatcher. */
    internal var dispatcher: CoroutineDispatcher = aapsIoDispatcher
    private val scope: CoroutineScope by lazy { CoroutineScope(dispatcher + SupervisorJob()) }
    private val _lastBolusTime = MutableStateFlow<Long?>(null)
    val lastBolusTime: StateFlow<Long?> = _lastBolusTime

    private val _lastBolusAmount = MutableStateFlow<PumpInsulin?>(null)
    val lastBolusAmount: StateFlow<PumpInsulin?> = _lastBolusAmount

    fun deliverTreatment(
        detailedBolusInfo: DetailedBolusInfo,
        serialNumber: String,
        onLastDataUpdated: () -> Unit,
        onStatusRefreshRequested: () -> Unit = {},
        onAlarmsRefreshRequested: suspend () -> Unit = {}
    ): PumpEnactResult {
        aapsLogger.debug(LTag.PUMPCOMM, "deliverTreatment.start bolusType=${detailedBolusInfo.bolusType}")
        require(detailedBolusInfo.carbs == 0.0) { detailedBolusInfo.toString() }
        require(detailedBolusInfo.insulin > 0) { detailedBolusInfo.toString() }

        val result = pumpEnactResultProvider()
        if (!carelevoPatch.isBluetoothEnabled()) {
            return result
        }

        val infusionInfo = carelevoPatch.infusionInfo.latest
        aapsLogger.warn(
            LTag.PUMPCOMM,
            "deliverTreatment.gate type=${detailedBolusInfo.bolusType}, " +
                "immeInfo=${infusionInfo?.immeBolusInfusionInfo}"
        )
        if (infusionInfo?.immeBolusInfusionInfo != null) {
            // A record of an earlier bolus is left. Record or correct that bolus from the patch first. If it had not
            // been recorded, this bolus was calculated without it, so it is refused once.
            val leftover = recoverLeftoverBolus(carelevoPatch.getPatchInfoAddress()?.let { readInfusionInfoOrNull(it) }, serialNumber)
            if (leftover != LeftoverBolus.CORRECTED) {
                aapsLogger.warn(LTag.PUMPCOMM, "deliverTreatment.reject reason=immeBolusInProgress leftover=$leftover")
                result.success = false
                result.enacted = false
                result.bolusDelivered = 0.0
                result.comment(if (leftover == LeftoverBolus.ADDED) rh.gs(CarelevoStrings.carelevo_bolus_rejected_missed_bolus_recorded) else "Another bolus is in progress")
                return result
            }
        }

        isImmeBolusStop = false
        immeBolusCancelDone = false
        immeBolusStopInfused = 0.0
        val actionId = (carelevoPatch.patchInfo.latest?.bolusActionSeq ?: 0) + 1
        val normalizedActionId = if (actionId <= 0) 1 else ((actionId - 1) % 255) + 1

        return deliverTreatmentInternal(
            detailedBolusInfo = detailedBolusInfo,
            actionId = normalizedActionId,
            result = result,
            serialNumber = serialNumber,
            onLastDataUpdated = onLastDataUpdated,
            onStatusRefreshRequested = onStatusRefreshRequested,
            onAlarmsRefreshRequested = onAlarmsRefreshRequested
        )
    }

    fun cancelImmediateBolus(
        serialNumber: String,
        onLastDataUpdated: () -> Unit,
        onStatusRefreshRequested: () -> Unit = {}
    ) = cancelImmediateBolusInternal(
        serialNumber = serialNumber,
        onLastDataUpdated = onLastDataUpdated,
        onStatusRefreshRequested = onStatusRefreshRequested
    )

    fun setExtendedBolus(
        insulin: Double,
        durationInMinutes: Int,
        serialNumber: String
    ): PumpEnactResult {
        // Same fail-fast guard style as deliverTreatment: durationInMinutes==0 would otherwise
        // produce speed=Infinity, silently mangled into wire bytes.
        require(insulin > 0.0) { "extended bolus insulin must be > 0, got $insulin" }
        require(durationInMinutes > 0) { "extended bolus duration must be > 0 min, got $durationInMinutes" }
        val result = pumpEnactResultProvider()
        if (!carelevoPatch.isBluetoothEnabled()) return result
        return setExtendedBolusInternal(insulin, durationInMinutes, serialNumber)
    }

    fun cancelExtendedBolus(
        serialNumber: String,
        onLastDataUpdated: () -> Unit
    ): PumpEnactResult {
        val result = pumpEnactResultProvider()
        if (!carelevoPatch.isBluetoothEnabled()) return result
        return cancelExtendedBolusInternal(serialNumber, onLastDataUpdated)
    }

    /**
     * Set-extended-bolus core (**delivery-critical**). Discrete `ExtendBolusCommand` (0x25→0x85) on the
     * session — **`immediateDose` is always 0.0** (pure extended; a non-zero value injects an unintended
     * upfront dose). On `resultCode==0` reuse the use case's `mode=5` persist → then
     * `pumpSync.syncExtendedBolusWithPumpId`.
     */
    private fun setExtendedBolusInternal(
        insulin: Double,
        durationInMinutes: Int,
        serialNumber: String
    ): PumpEnactResult {
        val result = pumpEnactResultProvider()
        val address = carelevoPatch.getPatchInfoAddress()
            ?: return result.success(false).enacted(false).comment("no patch address")
        val hour = durationInMinutes / 60
        val min = durationInMinutes % 60
        val speed = insulin / (durationInMinutes.toDouble() / 60)
        return try {
            val success = extendedSentOrAsked(address, "setExtendedBolus", doneWhenExtendedRuns = true) {
                val response = bleSession.runSingle(address, ExtendBolusCommand(immediateDose = 0.0, extendedSpeed = speed, hour = hour, min = min))
                aapsLogger.info(LTag.PUMPCOMM, "newBle.setExtendedBolus insulin=$insulin result=${response.resultCode}")
                response.resultCode == RESULT_SUCCESS
            }
            // One time for the record's start and its pump id: a cancel finds the record by the pump id it keeps.
            val now = dateUtil.now()
            // Once the pump ACKs, the extended bolus IS running — pumpSync must record it even if the
            // local persist fails (otherwise IOB silently diverges from what the patch delivers).
            val persisted = success && startExtendBolusInfusionUseCase.persistExtendBolusStarted(volume = insulin, speed = speed, minutes = durationInMinutes, pumpId = now)
            aapsLogger.info(LTag.PUMPCOMM, "newBle.setExtendedBolus insulin=$insulin success=$success persisted=$persisted")
            if (success && !persisted) aapsLogger.error(LTag.PUMPCOMM, "newBle.setExtendedBolus persist failed — pump enacted, recording in pumpSync anyway")
            if (success) {
                runBlocking {
                    pumpSync.syncExtendedBolusWithPumpId(
                        timestamp = now,
                        rate = PumpRate(insulin),
                        duration = T.mins(durationInMinutes.toLong()).msecs(),
                        isEmulatingTB = false,
                        pumpId = now,
                        pumpType = PumpType.CAREMEDI_CARELEVO,
                        pumpSerial = serialNumber
                    )
                }
                result.success = true
                result.enacted = true
                result
            } else {
                result.success = false
                result.enacted = false
                result
            }
        } catch (e: Exception) {
            aapsLogger.error(LTag.PUMPCOMM, "newBle.setExtendedBolus FAILED", e)
            result.success = false
            result.enacted = false
            result
        }
    }

    /**
     * Sends an extended bolus command and tells whether it took effect, as `CarelevoTempBasalCoordinator` does for a
     * temp basal. A patch that answers "no" did nothing. Without an answer the patch may still have done it, so then
     * what it runs now decides. Found by the pump scenario tests: the patch ran an extended bolus that AAPS did not know
     * of, or AAPS kept one the patch had ended.
     * @param doneWhenExtendedRuns a start is done when an extended bolus runs, a cancel when none runs
     * @throws Exception the one of the command, when the patch does not show that it was done
     */
    private fun extendedSentOrAsked(address: String, what: String, doneWhenExtendedRuns: Boolean, send: suspend () -> Boolean): Boolean =
        try {
            runBlocking { send() }
        } catch (e: Exception) {
            val runs = extendedBolusRunsOnPatch(address)
            aapsLogger.warn(LTag.PUMPCOMM, "newBle.$what got no answer ($e). The patch runs an extended bolus: $runs")
            if (runs == doneWhenExtendedRuns) true else throw e
        }

    /**
     * Whether the patch runs an extended bolus now, or null when it does not answer or its mode does not tell (during an
     * immediate bolus the mode shows the bolus).
     */
    private fun extendedBolusRunsOnPatch(address: String): Boolean? =
        try {
            when (runBlocking { bleSession.readInfusionInfo(address) }.modeRaw.codeToInfusionModeCommand()) {
                InfusionModeResult.EXTEND_BOLUS, InfusionModeResult.EXTEND_IMME_BOLUS -> true
                InfusionModeResult.BASAL, InfusionModeResult.TEMP_BASAL               -> false
                InfusionModeResult.IMME_BOLUS, InfusionModeResult.ERROR               -> null
            }
        } catch (e: Exception) {
            aapsLogger.error(LTag.PUMPCOMM, "newBle.readInfusionInfo after an extended bolus command failed error=$e")
            null
        }

    /**
     * Ends the extended bolus that AAPS keeps when the patch runs none, as `CarelevoTempBasalCoordinator` does for a temp
     * basal: a cancel whose answer is lost, and then a lost read of what the patch runs, leave AAPS with an extended bolus
     * the patch has ended. Only plain basal mode surely means none. The patch gives no end time, so it ends at this read.
     * @param info a status read of the patch
     */
    suspend fun endExtendedBolusThePatchDoesNotRun(info: InfusionInfoResponse, serialNumber: String) {
        if (info.modeRaw.codeToInfusionModeCommand() != InfusionModeResult.BASAL) return
        val extendedBolus = pumpSync.expectedPumpState().extendedBolus ?: return
        val now = dateUtil.now()
        val ended = pumpSync.syncStopExtendedBolusWithPumpId(
            timestamp = now,
            endPumpId = now,
            pumpType = PumpType.CAREMEDI_CARELEVO,
            pumpSerial = serialNumber
        )
        if (!ended) return
        val persisted = cancelExtendBolusInfusionUseCase.persistExtendBolusCancelled()
        aapsLogger.warn(
            LTag.PUMPCOMM,
            "newBle.status: the patch runs no extended bolus, but AAPS had one since ${dateUtil.dateAndTimeString(extendedBolus.timestamp)}. " +
                "Ended it now. persisted=$persisted"
        )
    }

    /**
     * Cancel-extended-bolus core. Discrete `ExtendBolusCancelCommand` (0x29→0x89, response carries
     * `infusedAmount`) on the session → delete + recompute-mode persist → the AAPS record ends now.
     *
     * The record gets the amount the patch reports when its pump id is known: an end by time counts the planned rate,
     * and the patch does not give an extended bolus at that rate. On a real patch 1 U over 30 min, cancelled after
     * 2.7 min, had given 0.20 U (its reservoir and bolus total agreed), and the end by time counted 0.09 U. Without the
     * pump id (an extended bolus started by an older build) or without the amount (a lost answer, then a status read),
     * it ends by time as before: an update by a wrong pump id would write a second record next to the running one.
     */
    private fun cancelExtendedBolusInternal(
        serialNumber: String,
        onLastDataUpdated: () -> Unit
    ): PumpEnactResult {
        val result = pumpEnactResultProvider()
        val address = carelevoPatch.getPatchInfoAddress()
            ?: return result.success(false).enacted(false).comment("no patch address")
        return try {
            // Read before the persist below, which deletes it.
            val startPumpId = cancelExtendBolusInfusionUseCase.runningExtendBolusPumpId()
            var infused: Double? = null
            val success = extendedSentOrAsked(address, "cancelExtendedBolus", doneWhenExtendedRuns = false) {
                val response = bleSession.runSingle(address, ExtendBolusCancelCommand())
                aapsLogger.info(LTag.PUMPCOMM, "newBle.cancelExtendedBolus result=${response.resultCode} infused=${response.infusedAmount}")
                if (response.resultCode == RESULT_SUCCESS) infused = response.infusedAmount
                response.resultCode == RESULT_SUCCESS
            }
            // Same pump-is-authoritative rule as the start path: on ACK the extended bolus IS stopped
            // on the patch, so the stop must reach pumpSync even if the local persist fails.
            val persisted = success && cancelExtendBolusInfusionUseCase.persistExtendBolusCancelled()
            aapsLogger.info(LTag.PUMPCOMM, "newBle.cancelExtendedBolus success=$success persisted=$persisted")
            if (success && !persisted) aapsLogger.error(LTag.PUMPCOMM, "newBle.cancelExtendedBolus persist failed — pump stopped, recording stop in pumpSync anyway")
            if (success) {
                onLastDataUpdated()
                val now = dateUtil.now()
                val given = infused?.takeIf { it.isFinite() && it >= 0.0 }
                runBlocking<Unit> {
                    if (startPumpId != null && given != null && now > startPumpId) {
                        // The record ends now with what the patch gave, so there is nothing left to end by time.
                        pumpSync.syncExtendedBolusWithPumpId(
                            timestamp = startPumpId,
                            rate = PumpRate(given),
                            duration = now - startPumpId,
                            isEmulatingTB = false,
                            pumpId = startPumpId,
                            pumpType = PumpType.CAREMEDI_CARELEVO,
                            pumpSerial = serialNumber
                        )
                    } else {
                        pumpSync.syncStopExtendedBolusWithPumpId(
                            timestamp = now,
                            endPumpId = now,
                            pumpType = PumpType.CAREMEDI_CARELEVO,
                            pumpSerial = serialNumber
                        )
                    }
                }
                result.success = true
                result.enacted = true
                result.isTempCancel = true
                result
            } else {
                result.success = false
                result.enacted = false
                result
            }
        } catch (e: Exception) {
            aapsLogger.error(LTag.PUMPCOMM, "newBle.cancelExtendedBolus FAILED", e)
            result.success = false
            result.enacted = false
            result
        }
    }

    /**
     * Immediate-bolus core (**delivery-critical**, Option A). Discrete `ImmediateBolusCommand` (0x24→0x84,
     * `actionId` echoed as a stricter correlation guard) on the session; on `resultCode==0` persist
     * the start (`mode=3`) then run the synthetic progress loop ([handleBolusSuccess]) with a synthesized
     * success response — the pump sends no progress/completion frames, so the loop needs no BLE and runs
     * after the start session has already closed.
     */
    private fun deliverTreatmentInternal(
        detailedBolusInfo: DetailedBolusInfo,
        actionId: Int,
        result: PumpEnactResult,
        serialNumber: String,
        onLastDataUpdated: () -> Unit,
        onStatusRefreshRequested: () -> Unit,
        onAlarmsRefreshRequested: suspend () -> Unit
    ): PumpEnactResult {
        val address = carelevoPatch.getPatchInfoAddress()
        if (address == null) {
            result.success = false
            result.enacted = false
            result.bolusDelivered = 0.0
            return result.comment("no patch address")
        }
        return try {
            // The patch's bolus total before this bolus. It is needed only when the patch does not confirm a stop:
            // the total after the bolus minus this one is what the bolus really gave. A failed read does not stop
            // the bolus.
            val bolusTotalBefore = readInfusionInfoOrNull(address)?.infusedTotalBolusAmount
            if (bolusProgressData.isStopPressed) {
                // Stop was pressed before the patch got the bolus (for example while the queue was connecting). The
                // cancel found no bolus to stop, so the bolus must not be sent now.
                aapsLogger.info(LTag.PUMPCOMM, "newBle.deliverTreatment stopped before start, bolus not sent")
                awaitCancelSessionClosed()
                result.success = false
                result.enacted = false
                result.bolusDelivered = 0.0
                return result.comment(rh.gs(CoreUiStrings.stop))
            }
            immeBolusPumpId = dateUtil.now()
            immeBolusType = detailedBolusInfo.bolusType
            val response = try {
                runBlocking { bleSession.runSingle(address, ImmediateBolusCommand(actionId, detailedBolusInfo.insulin)) }
            } catch (e: Exception) {
                return startNotAnswered(e, detailedBolusInfo, actionId, bolusTotalBefore, address, result, serialNumber, onStatusRefreshRequested)
            }
            val bolusStartMs = Clock.System.now().toEpochMilliseconds()
            if (response.resultCode != RESULT_SUCCESS) {
                aapsLogger.error(LTag.PUMPCOMM, "newBle.deliverTreatment start failed result=${response.resultCode}")
                result.success = false
                result.enacted = false
                result.bolusDelivered = 0.0
                return result.comment(startRejectedMessage(response.resultCode, response.remainingReservoirUnits))
            }
            // The pump ACKed (resultCode==0) — insulin IS being delivered from this point on. The
            // local persist is bookkeeping only: if it fails we MUST still run the delivery loop and
            // record the bolus in pumpSync, otherwise a delivered dose would vanish from IOB and the
            // loop could stack insulin on top of it. Persist failure is logged as a secondary fault.
            if (!startImmeBolusInfusionUseCase.persistImmeBolusStarted(
                    actionId, detailedBolusInfo.insulin, response.expectedCompletionSeconds, immeBolusPumpId, immeBolusType, bolusTotalBefore
                )
            ) {
                aapsLogger.error(LTag.PUMPCOMM, "newBle.deliverTreatment persist failed — continuing, pump is delivering (bookkeeping will recover on next status read)")
            }
            aapsLogger.info(LTag.PUMPCOMM, "ble.deliverTreatment start insulin=${detailedBolusInfo.insulin} expectSec=${response.expectedCompletionSeconds}")
            // Start session has closed; run the synthetic progress loop with NO link (Option A) via
            // handleBolusSuccess with a synthesized success response.
            val completed = handleBolusSuccess(
                ResponseResult.Success(StartImmeBolusInfusionResponseModel(expectSec = response.expectedCompletionSeconds)),
                detailedBolusInfo,
                result,
                serialNumber,
                onLastDataUpdated,
                onStatusRefreshRequested
            )
            awaitImmeBolusCancelIfStopped()
            if (isImmeBolusStop) {
                // A pump-confirmed user stop is a partial success, not a delivery failure: success=false
                // makes the core raise the urgent BOLUS_DELIVERY_FAILED alarm. The cancel path already
                // recorded the partial amount in pumpSync, so it is only reported here.
                result.success = true
                result.enacted = immeBolusStopInfused > 0.0
                result.bolusDelivered = immeBolusStopInfused
            } else if (!completed && bolusProgressData.isStopPressed) {
                recordUnconfirmedStop(detailedBolusInfo, bolusTotalBefore, bolusStartMs, address, result, serialNumber, onStatusRefreshRequested)
            } else if (completed) {
                checkPatchGaveAll(detailedBolusInfo, bolusTotalBefore, address, result, serialNumber, onAlarmsRefreshRequested)
            }
            result
        } catch (e: Exception) {
            handleBolusError(e, result)
            result
        }
    }

    /**
     * The start got no answer, or the link failed while it was sent. From the app's side a start the patch never got
     * and an answer that was lost look the same, but the patch can tell: a running bolus, or a bolus total higher than
     * before, means it started. Seen with the emulator: the patch gave the bolus, nothing was recorded, and IOB missed
     * the insulin.
     *
     * When it started, or when the patch cannot be asked, the whole dose counts until the patch tells the real amount.
     * Counting too much is the safer error, because the loop then gives less insulin, not more. The saved start lets
     * [recoverLeftoverBolus] correct it from the totals at the next status read, and refuses a new bolus while it runs.
     */
    private fun startNotAnswered(
        e: Exception,
        detailedInfo: DetailedBolusInfo,
        actionId: Int,
        bolusTotalBefore: Double?,
        address: String,
        result: PumpEnactResult,
        serialNumber: String,
        onStatusRefreshRequested: () -> Unit
    ): PumpEnactResult {
        aapsLogger.warn(LTag.PUMPCOMM, "newBle.deliverTreatment start not answered error=$e, asking the patch")
        val info = readInfusionInfoOrNull(address)
        val started = when {
            info == null              -> null
            info.isImmeBolusRunning() -> true
            bolusTotalBefore == null  -> null
            else                      -> info.infusedTotalBolusAmount > bolusTotalBefore + BOLUS_TOTAL_STEP / 2
        }
        aapsLogger.warn(LTag.PUMPCOMM, "newBle.deliverTreatment start not answered started=$started")
        if (started == false) {
            handleBolusError(e, result)
            return result
        }
        val insulin = detailedInfo.insulin
        // The answer carried the expected time, so it is not known here. Nothing reads it back.
        if (!startImmeBolusInfusionUseCase.persistImmeBolusStarted(actionId, insulin, 0, immeBolusPumpId, immeBolusType, bolusTotalBefore))
            aapsLogger.error(LTag.PUMPCOMM, "newBle.deliverTreatment persist of the unanswered start failed")
        runBlocking {
            pumpSync.syncBolusWithPumpId(immeBolusPumpId, PumpInsulin(insulin), immeBolusType, immeBolusPumpId, PumpType.CAREMEDI_CARELEVO, serialNumber)
        }
        _lastBolusTime.value = immeBolusPumpId
        _lastBolusAmount.value = PumpInsulin(insulin)
        onStatusRefreshRequested()
        result.enacted = true
        result.bolusDelivered = insulin
        // A start the patch confirmed is a bolus as any other. One that cannot be confirmed raises the alarm.
        result.success = started == true
        if (started == null) result.comment(rh.gs(CarelevoStrings.carelevo_bolus_outcome_unknown))
        return result
    }

    /**
     * Option A concurrency guard: if the user stopped the bolus, keep the queue worker blocked here until the
     * OUT-OF-BAND cancel session has confirmed ([isImmeBolusStop]) — otherwise the freed worker could re-dial
     * the primary link while the cancel's session is still open (two GATTs → status-133). Bounded
     * by [CANCEL_WAIT_TIMEOUT_MS] so an unreachable-pump cancel can't hang the worker; a reachable patch
     * settles in ~1-2 s.
     */
    private fun awaitImmeBolusCancelIfStopped() {
        if (!bolusProgressData.isStopPressed || isImmeBolusStop) return
        val deadline = Clock.System.now().toEpochMilliseconds() + CANCEL_WAIT_TIMEOUT_MS
        // Block until the out-of-band cancel session has fully finished (its GATT closed) before freeing the
        // worker. Exit on: confirmed cancel (isImmeBolusStop); OR the cancel finished without confirming
        // (immeBolusCancelDone, so no GATT is open → safe); OR the backstop deadline.
        while (Clock.System.now().toEpochMilliseconds() < deadline) {
            if (isImmeBolusStop || immeBolusCancelDone) break
            sleepBlocking(PROGRESS_POLL_MS)
        }
        aapsLogger.info(LTag.PUMPCOMM, "newBle.deliverTreatment stop settled isImmeBolusStop=$isImmeBolusStop inFlight=$immeBolusCancelInFlight")
    }

    /** Waits (bounded) until a running cancel session has closed, so the freed worker cannot open a second GATT. */
    private fun awaitCancelSessionClosed() {
        val deadline = Clock.System.now().toEpochMilliseconds() + CANCEL_WAIT_TIMEOUT_MS
        while (immeBolusCancelInFlight && Clock.System.now().toEpochMilliseconds() < deadline) sleepBlocking(PROGRESS_POLL_MS)
    }

    /**
     * The user pressed stop, but the patch did not confirm the cancel: it rejected it, did not answer, or could not
     * be reached. The patch may have given anything from nothing to the full bolus. Like the Dana drivers, wait
     * until the bolus must have ended, then take the real amount from the patch: its bolus total now minus the total
     * before the bolus. If the patch cannot tell, record the full bolus. Counting too much is the safer error,
     * because the loop then gives less insulin, not more.
     */
    private fun recordUnconfirmedStop(
        detailedInfo: DetailedBolusInfo,
        bolusTotalBefore: Double?,
        bolusStartMs: Long,
        address: String,
        result: PumpEnactResult,
        serialNumber: String,
        onStatusRefreshRequested: () -> Unit
    ) {
        aapsLogger.warn(LTag.PUMPCOMM, "newBle.deliverTreatment stop not confirmed, waiting for the bolus end")
        bolusProgressData.updateProgress(
            bolusProgressData.state.value?.percent ?: 0,
            CarelevoStrings.carelevo_bolus_stop_not_confirmed,
            bolusProgressData.state.value?.delivered ?: PumpInsulin(0.0)
        )
        val waitMs = bolusStartMs + bolusExpectMs + BOLUS_END_MARGIN_MS - Clock.System.now().toEpochMilliseconds()
        if (waitMs > 0) sleepBlocking(waitMs)
        val bolusTotalAfter = readBolusTotalAfterEnd(address)

        val requested = detailedInfo.insulin
        val given = if (bolusTotalBefore != null && bolusTotalAfter != null) bolusTotalAfter - bolusTotalBefore else null
        // A total lower than before means the patch counter started again; the amount is not known then. More than
        // asked for can come from a running extended bolus; this bolus cannot have given more than asked for.
        val fromPatch = given?.takeIf { it >= 0.0 }?.let { Round.roundTo(min(it, requested), BOLUS_TOTAL_STEP) }
        val delivered = fromPatch ?: requested
        aapsLogger.info(LTag.PUMPCOMM, "newBle.deliverTreatment stop not confirmed before=$bolusTotalBefore after=$bolusTotalAfter delivered=$delivered fromPatch=${fromPatch != null}")

        // The cancel answered late and has recorded the amount itself.
        if (isImmeBolusStop) return
        if (delivered > 0.0) {
            runBlocking {
                pumpSync.syncBolusWithPumpId(
                    detailedInfo.timestamp,
                    PumpInsulin(delivered),
                    detailedInfo.bolusType,
                    immeBolusPumpId,
                    PumpType.CAREMEDI_CARELEVO,
                    serialNumber
                )
            }
        }
        // The bolus has ended on the patch (or its expected end has passed), so the local record must not keep
        // rejecting the next bolus as "in progress".
        if (!cancelImmeBolusInfusionUseCase.persistImmeBolusCancelled()) aapsLogger.error(LTag.PUMPCOMM, "newBle.deliverTreatment stop not confirmed, clearing the local bolus record failed")
        onStatusRefreshRequested()

        val percent = bolusProgressData.state.value?.percent ?: 100
        result.enacted = delivered > 0.0
        result.bolusDelivered = delivered
        if (fromPatch != null) {
            bolusProgressData.updateProgress(percent, InterfacesStrings.bolus_delivered_successfully.withArgs(delivered.toFloat()), PumpInsulin(delivered))
            result.success = true
        } else {
            val text = rh.gs(CarelevoStrings.carelevo_bolus_stop_not_confirmed_full, rh.gs(InterfacesStrings.format_insulin_units, delivered))
            bolusProgressData.updateProgress(percent, TextRef.Literal(text), PumpInsulin(delivered))
            result.success = false
            result.comment(text)
        }
    }

    /**
     * The progress loop follows the time only, so a bolus the patch stopped on its own, as at an occlusion, looked given
     * in full. The patch's bolus total tells: its total now minus the total before is what it gave. When it gave less,
     * that amount is recorded, the bolus is not reported as given, so the user gets the bolus alarm, and the patch's
     * alarms are read at once, so its reason shows too. When the patch cannot tell, the whole dose stays: counting too
     * much is the safer error.
     */
    private fun checkPatchGaveAll(
        detailedInfo: DetailedBolusInfo,
        bolusTotalBefore: Double?,
        address: String,
        result: PumpEnactResult,
        serialNumber: String,
        onAlarmsRefreshRequested: suspend () -> Unit
    ) {
        if (bolusTotalBefore == null) return
        val bolusTotalAfter = readBolusTotalAfterEnd(address) ?: return
        val requested = detailedInfo.insulin
        val given = bolusTotalAfter - bolusTotalBefore
        // A total lower than before means the patch counter started again; the amount is not known then. More than
        // asked for can come from a running extended bolus.
        if (given < 0.0 || given >= requested - BOLUS_TOTAL_STEP / 2) return
        val delivered = Round.roundTo(given, BOLUS_TOTAL_STEP)
        aapsLogger.warn(LTag.PUMPCOMM, "newBle.deliverTreatment the patch stopped the bolus before=$bolusTotalBefore after=$bolusTotalAfter delivered=$delivered of $requested")
        // The same pump id as the record of the whole dose, so that record is corrected, also to 0 U.
        runBlocking {
            pumpSync.syncBolusWithPumpId(detailedInfo.timestamp, PumpInsulin(delivered), detailedInfo.bolusType, immeBolusPumpId, PumpType.CAREMEDI_CARELEVO, serialNumber)
        }
        _lastBolusAmount.value = PumpInsulin(delivered)
        val text = rh.gs(
            CarelevoStrings.carelevo_bolus_stopped_by_patch,
            rh.gs(InterfacesStrings.format_insulin_units, delivered),
            rh.gs(InterfacesStrings.format_insulin_units, requested)
        )
        bolusProgressData.updateProgress((delivered / requested * 100).toInt(), TextRef.Literal(text), PumpInsulin(delivered))
        result.success = false
        result.enacted = delivered > 0.0
        result.bolusDelivered = delivered
        result.comment(text)
        runBlocking { onAlarmsRefreshRequested() }
    }

    /** What [recoverLeftoverBolus] found and did. */
    enum class LeftoverBolus {

        /** No bolus record is left. */
        NONE,

        /** The patch could not be read, so nothing was changed. */
        UNKNOWN,

        /** The patch still gives the bolus. The full dose is recorded for now; the record stays. */
        RUNNING,

        /** The bolus had not been recorded. It is recorded now and the record is removed. */
        ADDED,

        /** The bolus was already recorded. Its amount is set to what the patch gave and the record is removed. */
        CORRECTED
    }

    /**
     * A bolus record is left when the app stopped during a bolus (an update, out of memory, a crash), or when a bolus
     * was not cleaned up. The patch then gave the bolus, but it may never have been recorded. Record it now, at its
     * start: the patch's bolus total now minus the total saved before the bolus, or the full dose when that is not
     * known. It uses the bolus' own pump id, so a bolus that was already recorded is only corrected, never counted
     * twice. While the patch still gives the bolus, the full dose is recorded and the record stays, so this runs
     * again at the next status read. Runs on the queue worker: from the status read and before a new bolus.
     */
    fun recoverLeftoverBolus(info: InfusionInfoResponse?, serialNumber: String): LeftoverBolus {
        val leftover = carelevoPatch.infusionInfo.latest?.immeBolusInfusionInfo ?: return LeftoverBolus.NONE
        if (info == null) return LeftoverBolus.UNKNOWN
        val running = info.isImmeBolusRunning()
        val volume = leftover.volume ?: 0.0
        // Another patch's total says nothing about this bolus.
        val samePatch = leftover.address.equals(carelevoPatch.getPatchInfoAddress(), ignoreCase = true)
        val fromPatch = leftover.bolusTotalBefore
            ?.takeIf { !running && samePatch }
            ?.let { info.infusedTotalBolusAmount - it }
            ?.takeIf { it >= 0.0 }
            ?.let { Round.roundTo(min(it, volume), BOLUS_TOTAL_STEP) }
        val amount = fromPatch ?: volume
        val pumpId = leftover.pumpId ?: leftover.createdAt.toEpochMilliseconds()
        val type = BS.Type.entries.firstOrNull { it.name == leftover.bolusType } ?: BS.Type.NORMAL
        // 0 U only when the patch totals say so: then a record of the whole dose, made for a start that got no answer,
        // is set to what was really given.
        val added = (amount > 0.0 || fromPatch != null) && runBlocking {
            pumpSync.syncBolusWithPumpId(pumpId, PumpInsulin(amount), type, pumpId, PumpType.CAREMEDI_CARELEVO, serialNumber)
        }
        aapsLogger.warn(LTag.PUMPCOMM, "newBle.leftoverBolus volume=$volume amount=$amount fromPatch=${fromPatch != null} running=$running added=$added pumpId=$pumpId")
        if (running) return LeftoverBolus.RUNNING
        if (!cancelImmeBolusInfusionUseCase.persistImmeBolusCancelled()) aapsLogger.error(LTag.PUMPCOMM, "newBle.leftoverBolus clearing the local bolus record failed")
        return if (added) LeftoverBolus.ADDED else LeftoverBolus.CORRECTED
    }

    /** Reads the patch until it reports no running immediate bolus. Returns its bolus total then, or null. */
    private fun readBolusTotalAfterEnd(address: String): Double? {
        repeat(BOLUS_END_MAX_READS) { attempt ->
            val info = readInfusionInfoOrNull(address)
            if (info != null && !info.isImmeBolusRunning()) return info.infusedTotalBolusAmount
            aapsLogger.warn(LTag.PUMPCOMM, "newBle.deliverTreatment bolus end not seen attempt=$attempt answered=${info != null}")
            if (attempt < BOLUS_END_MAX_READS - 1) sleepBlocking(BOLUS_END_READ_INTERVAL_MS)
        }
        return null
    }

    /** One status read (0x31 → 0x91). A failure is logged and gives null; it must not end the bolus flow. */
    private fun readInfusionInfoOrNull(address: String): InfusionInfoResponse? =
        try {
            runBlocking { bleSession.readInfusionInfo(address) }
        } catch (e: Exception) {
            aapsLogger.error(LTag.PUMPCOMM, "newBle.readInfusionInfo for bolus failed error=$e")
            null
        }

    private fun InfusionInfoResponse.isImmeBolusRunning(): Boolean =
        modeRaw.codeToInfusionModeCommand().let { it == InfusionModeResult.IMME_BOLUS || it == InfusionModeResult.EXTEND_IMME_BOLUS }

    /**
     * Immediate-bolus cancel core (Option A). Stop arrives OUT-OF-BAND (off the queue worker, via
     * `cancelAllBoluses`) while the delivery loop runs with no link, so this opens a FRESH cancel session —
     * the session mutex serializes it against any in-flight session (the start session has already closed).
     * Discrete `BolusCancelCommand` (0x2C→0x8C); on success record the pump-reported partial
     * `infusedAmount` ([PumpSync]) + delete/recompute persist + set [isImmeBolusStop] (which breaks the
     * delivery loop). Retries ONLY a timed-out attempt up to a small [NEW_STACK_CANCEL_MAX_RETRY] — each
     * attempt is a full fresh connect, so more retries only lengthen the two-GATT window.
     *
     * HARDWARE ASSUMPTION (load-bearing for the retry): re-sending `BolusCancelCommand` after a
     * timed-out attempt whose original write DID reach the pump must be a harmless no-op on an
     * already-cancelled/finished bolus (non-SUCCESS result, no side effect). This is not verifiable
     * in software — revalidate if the firmware protocol ever changes.
     * [immeBolusCancelInFlight] spans the whole call so the delivery worker's guard blocks until the
     * cancel's GATT is closed.
     */
    private fun cancelImmediateBolusInternal(
        serialNumber: String,
        onLastDataUpdated: () -> Unit,
        onStatusRefreshRequested: () -> Unit
    ) {
        immeBolusCancelInFlight = true
        try {
            val address = carelevoPatch.getPatchInfoAddress()
            if (address == null) {
                aapsLogger.error(LTag.PUMPCOMM, "newBle.cancelImmediateBolus no patch address")
                return
            }
            val maxRetry = min(calculateMaxRetry(totalAllowedMs = bolusExpectMs).coerceAtLeast(0), NEW_STACK_CANCEL_MAX_RETRY)
            var attempt = 0
            while (attempt <= maxRetry && !isImmeBolusStop) {
                try {
                    val response = runBlocking { bleSession.runSingle(address, BolusCancelCommand()) }
                    if (response.resultCode == RESULT_SUCCESS) {
                        onLastDataUpdated()
                        val infusedAmount = response.infusedAmount
                        bolusProgressData.updateProgress(
                            bolusProgressData.state.value?.percent ?: 100,
                            InterfacesStrings.bolus_delivered_successfully.withArgs(infusedAmount.toFloat()),
                            PumpInsulin(infusedAmount)
                        )
                        val persisted = cancelImmeBolusInfusionUseCase.persistImmeBolusCancelled()
                        if (!persisted) aapsLogger.error(LTag.PUMPCOMM, "newBle.cancelImmediateBolus persist failed — stale local bolus record until next status read")
                        runBlocking {
                            // At the bolus start, with its own type and pump id: a stopped priming bolus must stay
                            // PRIMING, and a later record of this bolus must update this one.
                            pumpSync.syncBolusWithPumpId(
                                immeBolusPumpId,
                                PumpInsulin(infusedAmount),
                                immeBolusType,
                                immeBolusPumpId,
                                PumpType.CAREMEDI_CARELEVO,
                                serialNumber
                            )
                        }
                        onStatusRefreshRequested()
                        immeBolusStopInfused = infusedAmount
                        isImmeBolusStop = true
                        aapsLogger.info(LTag.PUMPCOMM, "newBle.cancelImmediateBolus infused=$infusedAmount")
                        return
                    }
                    aapsLogger.error(LTag.PUMPCOMM, "newBle.cancelImmediateBolus failed result=${response.resultCode}")
                    return
                } catch (_: TimeoutCancellationException) {
                    // Only a timeout is worth another fresh-connect attempt.
                    aapsLogger.error(LTag.PUMPCOMM, "newBle.cancelImmediateBolus timeout attempt=$attempt")
                    attempt++
                } catch (e: Exception) {
                    // Any other failure (connect refused, BLE error): give up — do not retry.
                    aapsLogger.error(LTag.PUMPCOMM, "newBle.cancelImmediateBolus error=$e")
                    return
                }
            }
            if (!isImmeBolusStop) {
                aapsLogger.error(LTag.PUMPCOMM, "newBle.cancelImmediateBolus exhausted maxRetry=$maxRetry")
            }
        } finally {
            immeBolusCancelInFlight = false
            immeBolusCancelDone = true
        }
    }

    /** Runs the progress loop. Returns true when the bolus ran to its end, false when it was stopped. */
    private fun handleBolusSuccess(
        response: ResponseResult<*>,
        detailedInfo: DetailedBolusInfo,
        result: PumpEnactResult,
        serialNumber: String,
        onLastDataUpdated: () -> Unit,
        onStatusRefreshRequested: () -> Unit
    ): Boolean {
        if (response !is ResponseResult.Success) {
            val message = when (response) {
                is ResponseResult.Failure -> response.message
                is ResponseResult.Error   -> response.e.message ?: response.e.toString()
            }
            aapsLogger.error(LTag.PUMPCOMM, "deliverTreatment.nonSuccess response=$response")
            result.success = false
            result.enacted = false
            result.bolusDelivered = 0.0
            result.comment(message)
            return false
        }

        val data = response.data as StartImmeBolusInfusionResponseModel

        val now = Clock.System.now().toEpochMilliseconds()
        onLastDataUpdated()
        _lastBolusTime.value = now
        _lastBolusAmount.value = PumpInsulin(detailedInfo.insulin)

        val stepUnit = 0.05
        val totalInsulin = detailedInfo.insulin
        val totalSteps = (Round.ceilTo(totalInsulin, stepUnit) / stepUnit).roundToInt().coerceAtLeast(1)

        bolusExpectMs = data.expectSec * 1000L
        val delayMs = bolusExpectMs / totalSteps
        // The progress follows the time of day, not only the time slept. A locked iPhone freezes the app
        // between Bluetooth events, and a sleep counts only the time the app is awake: there a 38 s bolus
        // took 3 minutes, and held the pump link and the loop for all that time.
        val progressStart = dateUtil.now()

        var completed = false
        for (step in 0..totalSteps) {
            // Cancellation-cooperative: break promptly when the user presses stop.
            // isStopPressed is the core flag flipped the instant the user taps stop
            // (CommandQueue.cancelAllBoluses), while isImmeBolusStop is only set later once the
            // pump confirms the cancel. Poll both so the progress loop stops advancing immediately
            // instead of only after the pump round-trip.
            if (isImmeBolusStop || bolusProgressData.isStopPressed) break

            if (step == totalSteps) {
                bolusProgressData.updateProgress(
                    100,
                    InterfacesStrings.bolus_delivered_successfully.withArgs(detailedInfo.insulin.toFloat()),
                    PumpInsulin(detailedInfo.insulin)
                )
                runBlocking {
                    pumpSync.syncBolusWithPumpId(
                        detailedInfo.timestamp,
                        PumpInsulin(detailedInfo.insulin),
                        detailedInfo.bolusType,
                        immeBolusPumpId,
                        PumpType.CAREMEDI_CARELEVO,
                        serialNumber
                    )
                }
                handleFinishImmeBolus(
                    onLastDataUpdated = onLastDataUpdated,
                    onStatusRefreshRequested = onStatusRefreshRequested
                )
                completed = true
            } else {
                // Wait for the end of this step in short slices, so a mid-step stop is honored within
                // PROGRESS_POLL_MS (sleepBlocking is blocking and does not observe coroutine
                // cancellation). The step ends when the clock reaches its end, or when delayMs has been
                // slept, whichever comes first: the clock catches up after a freeze, and the time slept
                // still ends the step if the phone clock is set back.
                val stepEnd = progressStart + (step + 1) * delayMs
                var slept = 0L
                while (slept < delayMs && dateUtil.now() < stepEnd && !isImmeBolusStop && !bolusProgressData.isStopPressed) {
                    val chunk = min(PROGRESS_POLL_MS, delayMs - slept)
                    sleepBlocking(chunk)
                    slept += chunk
                }
                if (isImmeBolusStop || bolusProgressData.isStopPressed) break
                val delivering = min(step * stepUnit, detailedInfo.insulin)
                val percent = if (totalInsulin <= 0.0) 0 else ((delivering / totalInsulin) * 100).toInt()
                bolusProgressData.updateProgress(
                    percent,
                    InterfacesStrings.bolus_delivering.withArgs(delivering),
                    PumpInsulin(delivering)
                )
            }
        }

        if (completed) {
            result.success = true
            result.enacted = true
            result.bolusDelivered = detailedInfo.insulin
        } else {
            // User stopped mid-bolus (loop broke before the finish step). The actual partial amount is
            // recorded separately: by the cancel path via syncBolusWithPumpId(infusedAmount), or by
            // recordUnconfirmedStop when the patch did not confirm the stop. So don't report the full
            // requested dose as delivered here. deliverTreatmentInternal sets the final result once the
            // cancel settles: a pump-confirmed stop becomes a partial success.
            result.success = false
            result.enacted = false
            result.bolusDelivered = 0.0
            result.comment(rh.gs(CoreUiStrings.stop))
        }
        return completed
    }

    /**
     * Reason shown under the core's bolus-error alarm when the patch rejects the start. On
     * [SetBolusProgramResult.EXCEED_LIMIT] the response carries the amount still deliverable instead of the reservoir.
     */
    private fun startRejectedMessage(resultCode: Int, remains: Double): String = when (resultCode.codeToSetBolusProgramCommand()) {
        SetBolusProgramResult.INSULIN_DEFICIENCY -> rh.gs(CarelevoStrings.alarm_feat_title_warning_low_insulin)
        SetBolusProgramResult.EXPIRED            -> rh.gs(CarelevoStrings.alarm_feat_title_warning_expired_patch)
        SetBolusProgramResult.LOW_VOLTAGE        -> rh.gs(CarelevoStrings.alarm_feat_title_warning_low_battery)
        SetBolusProgramResult.ABNORMAL_TEMP      -> rh.gs(CarelevoStrings.alarm_feat_title_warning_invalid_temperature)
        SetBolusProgramResult.PUMP_ERROR         -> rh.gs(CarelevoStrings.alarm_feat_title_warning_patch_error)
        SetBolusProgramResult.EXCEED_LIMIT       ->
            if (remains < PumpType.CAREMEDI_CARELEVO.bolusSize()) rh.gs(CarelevoStrings.carelevo_bolus_rejected_exceed_limit_none)
            else rh.gs(CarelevoStrings.carelevo_bolus_rejected_exceed_limit, rh.gs(CarelevoStrings.common_label_unit_value_dose_with_space, decimalFormatter.to2Decimal(remains)))

        else                                     -> rh.gs(CarelevoStrings.alarm_feat_msg_check_patch_connect)
    }

    private fun handleBolusError(e: Throwable, result: PumpEnactResult) {
        aapsLogger.error(LTag.PUMPCOMM, "deliverTreatment.error error=$e")
        result.success = false
        result.enacted = false
        result.bolusDelivered = 0.0
        if (e is TimeoutCancellationException) {
            result.comment(rh.gs(CarelevoStrings.alarm_feat_msg_check_patch_connect))
        }
    }

    /** Writes the record of the bolus end. Nothing waits for it, and a failure is only logged. */
    private fun handleFinishImmeBolus(
        onLastDataUpdated: () -> Unit,
        onStatusRefreshRequested: () -> Unit
    ) {
        scope.launch {
            try {
                val response = withTimeoutOrNull(FINISH_RECORD_TIMEOUT) { finishImmeBolusInfusionUseCase.execute() }
                    ?: throw IllegalStateException("bolus end record did not end in $FINISH_RECORD_TIMEOUT")
                when (response) {
                    is ResponseResult.Success -> {
                        onLastDataUpdated()
                        onStatusRefreshRequested()
                        aapsLogger.debug(LTag.PUMPCOMM, "finishImmeBolus.success")
                    }

                    is ResponseResult.Error   -> {
                        aapsLogger.error(LTag.PUMPCOMM, "finishImmeBolus.responseError error=${response.e}")
                    }

                    else                      -> {
                        aapsLogger.error(LTag.PUMPCOMM, "finishImmeBolus.failure")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                aapsLogger.error(LTag.PUMPCOMM, "finishImmeBolus.subscribeError error=$e")
            }
        }
    }

    private fun calculateMaxRetry(
        totalAllowedMs: Long,
        timeoutMs: Long = STOP_BOLUS_TIME_OUT
    ): Int {
        aapsLogger.debug(LTag.PUMPCOMM, "stopBolus.calculateMaxRetry totalAllowedMs=$totalAllowedMs timeoutMs=$timeoutMs")
        if (timeoutMs == 0L) {
            return 3
        }
        return ((totalAllowedMs + timeoutMs - 1) / timeoutMs).toInt() - 1
    }
}
