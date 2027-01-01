package app.aaps.pump.omnipod.common.bledriver.pod.state

import app.aaps.core.data.time.systemUtcOffsetAt
import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.concurrent.withLock
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.utils.Round
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.omnipod.common.EventOmnipodDashPumpValuesChanged
import app.aaps.pump.omnipod.common.bledriver.comm.Id
import app.aaps.pump.omnipod.common.bledriver.comm.pair.PairResult
import app.aaps.pump.omnipod.common.bledriver.comm.session.EapSqn
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ActivationProgress
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlarmType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BasalProgram
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BolusType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.DeliveryStatus
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodConstants
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodStatus
import app.aaps.pump.omnipod.common.bledriver.pod.definition.SoftwareVersion
import app.aaps.pump.omnipod.common.bledriver.pod.definition.isFault
import app.aaps.pump.omnipod.common.bledriver.pod.response.AlarmStatusResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.DefaultStatusResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.SetUniqueIdResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.VersionResponse
import app.aaps.pump.omnipod.common.keys.DashStringNonPreferenceKey
import app.aaps.pump.omnipod.common.util.PodTimeZone
import app.aaps.pump.omnipod.common.util.elapsedRealtimeMillis
import app.aaps.pump.omnipod.common.util.logDecimals
import dev.zacsweers.metro.Inject
import kotlinx.serialization.Serializable
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

@Inject
class OmnipodDashPodStateManagerImpl(
    private val logger: AAPSLogger,
    private val rxBus: RxBus,
    private val preferences: Preferences
) : OmnipodDashPodStateManager {

    /** One lock for the whole object, as its monitor was for `@Synchronized` and `synchronized(this)`. */
    private val lock = AapsLock()

    /** Read without the lock first (see [podState]), so it must be volatile: else a thread can see a state that is not built yet. */
    @Volatile private var _podState: PodState? = null

    /** The stored text this manager last read or wrote. A different text in storage was written by something else. */
    @Volatile private var lastStored: String? = null

    /** Internal (rather than private) to allow unit testing within this module.
     *  Lazily read on first access, to keep the JSON parsing off the main thread
     *  during app startup. */
    internal var podState: PodState
        get() = _podState ?: lock.withLock { _podState ?: load().also { _podState = it } }
        set(value) {
            lock.withLock { _podState = value }
        }

    override var activationProgress: ActivationProgress
        get() = podState.activationProgress
        set(activationProgress) {
            podState.activationProgress = activationProgress
            store()
        }

    override val isUniqueIdSet: Boolean
        get() = activationProgress.isAtLeast(ActivationProgress.SET_UNIQUE_ID)

    override val isActivationCompleted: Boolean
        get() = activationProgress == ActivationProgress.COMPLETED

    override val isSuspended: Boolean
        get() = podState.deliveryStatus?.equals(DeliveryStatus.SUSPENDED) == true

    override val isPodKaput: Boolean
        get() = podState.podStatus in arrayOf(PodStatus.ALARM, PodStatus.DEACTIVATED)

    override val countersReset: Boolean
        get() = isPodKaput && isActivationCompleted && podState.pulsesDelivered?.toInt() == 0

    override val isPodRunning: Boolean
        get() = podState.podStatus?.isRunning() == true

    override val lastUpdatedSystem: Long
        get() = podState.lastUpdatedSystem

    override val messageSequenceNumber: Short
        get() = podState.messageSequenceNumber

    override val sequenceNumberOfLastProgrammingCommand: Short?
        get() = podState.sequenceNumberOfLastProgrammingCommand

    override val activationTime: Long?
        get() = podState.activationTime

    override var uniqueId: Long?
        get() = podState.uniqueId
        set(uniqueId) {
            if (podState.uniqueId == null) {
                podState.uniqueId = uniqueId
                store()
            } else if (uniqueId != podState.uniqueId) {
                throw IllegalStateException("Trying to set Unique ID to $uniqueId, but it is already set to ${podState.uniqueId}")
            }
        }

    override var bluetoothAddress: String?
        get() = podState.bluetoothAddress
        set(bluetoothAddress) {
            if (podState.bluetoothAddress == null) {
                podState.bluetoothAddress = bluetoothAddress
                store()
            } else if (bluetoothAddress != podState.bluetoothAddress) {
                throw IllegalStateException("Trying to set Bluetooth Address to $bluetoothAddress, but it is already set to ${podState.bluetoothAddress}")
            }
        }

    override fun replaceBluetoothAddress(address: String) {
        podState.bluetoothAddress = address
        store()
    }

    override var connectionAttempts: Int
        get() = lock.withLock { podState.connectionAttempts }
        set(value) {
            lock.withLock {
                podState.connectionAttempts = value
            }
        }

    override var successfulConnections: Int
        get() = lock.withLock { podState.successfulConnections }
        set(value) {
            lock.withLock {
                podState.successfulConnections = value
            }
        }

    override val successfulConnectionAttemptsAfterRetries: Int
        get() = lock.withLock { podState.successfulConnectionAttemptsAfterRetries }

    override fun incrementSuccessfulConnectionAttemptsAfterRetries() {
        lock.withLock {
            podState.successfulConnectionAttemptsAfterRetries++
        }
    }

    override val failedConnectionsAfterRetries: Int
        get() = lock.withLock { podState.failedConnectionsAfterRetries }

    override fun incrementFailedConnectionsAfterRetries() {
        podState.failedConnectionsAfterRetries++
    }

    override val timeZoneId: String?
        get() = podState.timeZone

    override val timeZoneOffset: Int?
        get() = podState.timeZoneOffset

    override var timeChangeInProgress: Boolean
        get() = podState.timeChangeInProgress
        set(value) {
            podState.timeChangeInProgress = value
            store()
        }

    override val sameTimeZone: Boolean
        get() {
            val now = nowMillis()
            val currentOffset = systemUtcOffsetAt(now).toInt()
            val podOffset = podState.timeZoneOffset
            logger.debug(
                LTag.PUMPCOMM,
                "sameTimeZone " +
                    "currentOffset=$currentOffset " +
                    "podOffset=$podOffset"
            )
            return currentOffset == podOffset
        }

    override val bluetoothVersion: SoftwareVersion?
        get() = podState.bleVersion

    override val firmwareVersion: SoftwareVersion?
        get() = podState.firmwareVersion

    override val lotNumber: Long?
        get() = podState.lotNumber

    override val podSequenceNumber: Long?
        get() = podState.podSequenceNumber

    override val pulseRate: Short?
        get() = podState.pulseRate

    override val primePulseRate: Short?
        get() = podState.primePulseRate

    override val podLifeInHours: Short?
        get() = podState.podLifeInHours

    override val firstPrimeBolusVolume: Short?
        get() = podState.firstPrimeBolusVolume

    override val secondPrimeBolusVolume: Short?
        get() = podState.secondPrimeBolusVolume

    override val pulsesDelivered: Short?
        get() = podState.pulsesDelivered

    override val pulsesRemaining: Short?
        get() = podState.pulsesRemaining

    override val podStatus: PodStatus?
        get() = podState.podStatus

    override val deliveryStatus: DeliveryStatus?
        get() = podState.deliveryStatus

    override val minutesSinceActivation: Short?
        get() = podState.minutesSinceActivation

    override val activeAlerts: Set<AlertType>?
        get() = podState.activeAlerts

    override val alarmType: AlarmType?
        get() = podState.alarmType

    override val pdmRef: String?
        get() = podState.pdmRef

    override var tempBasal: OmnipodDashPodStateManager.TempBasal?
        get() = podState.tempBasal
        set(tempBasal) {
            podState.tempBasal = tempBasal
            rxBus.send(EventOmnipodDashPumpValuesChanged())
            store()
        }

    override val lastBolus: OmnipodDashPodStateManager.LastBolus?
        get() = lock.withLock { podState.lastBolus }

    override val tempBasalActive: Boolean
        get() = !isSuspended && tempBasal?.let {
            it.startTime + it.durationInMinutes * 60 * 1000 > nowMillis()
        } == true

    override var basalProgram: BasalProgram?
        get() = podState.basalProgram
        set(basalProgram) {
            podState.basalProgram = basalProgram
            rxBus.send(EventOmnipodDashPumpValuesChanged())
            store()
        }

    override var suspendAlertsEnabled: Boolean
        get() = podState.suspendAlertsEnabled
        set(enabled) {
            podState.suspendAlertsEnabled = enabled
            store()
        }

    private val bolusPulsesDelivered: Short?
        // Track pulses delivered via bolus for basal delivery detection
        get() = podState.bolusPulsesDelivered

    private val basalPulsesDelivered: Short?
        // Compute basal pulses (including corrections) by subtracting user bolus pulses from total
        get() = pulsesDelivered?.let { total ->
            bolusPulsesDelivered?.let { bolus ->
                (total - bolus).toShort()
            }
        }

    private val basalDelivered: Double
        // Compute basal delivered in insulin units
        get() = (basalPulsesDelivered ?: 0) * PodConstants.POD_PULSE_BOLUS_UNITS

    override val basalDrift: Double
        // Compute drift (actual - expected: positive = over-delivery, negative = under-delivery)
        get() = basalDelivered - (podState.basalExpected ?: basalDelivered)

    /**
     * Integrates expected basal delivery (in units) over [startTime, endTime].
     * Internal (rather than private) to allow unit testing within this module.
     */
    internal fun integrateExpectedDelivery(
        startTime: Long,
        endTime: Long,
        timeZoneOffset: Int?,
        tempBasal: OmnipodDashPodStateManager.TempBasal?,
        basalProgram: BasalProgram?
    ): Double? {
        logger.debug(LTag.PUMP, "integrateExpectedDelivery: period ${(endTime - startTime) / 1000.0}s")

        if (timeZoneOffset == null) {
            logger.error(LTag.PUMP, "integrateExpectedDelivery: pod timezone unknown, skipping")
            return null
        }

        // Validate time period
        if (startTime > endTime) {
            logger.error(LTag.PUMP, "Invalid time period: startTime=$startTime > endTime=$endTime")
            return null
        }
        
        // Build set of time boundaries where rate changes
        val boundaries = mutableSetOf(startTime, endTime)
        
        // Add temp basal start/end if within period
        tempBasal?.let { tb ->
            val tempStart = tb.startTime
            val tempEnd = tb.startTime + tb.durationInMinutes * 60_000L
            if (tempStart in startTime until endTime) boundaries.add(tempStart)
            if (tempEnd in startTime until endTime) boundaries.add(tempEnd)
        }
        
        // Add basal program segment boundaries
        basalProgram?.segments?.forEach { segment ->
            // Calculate day boundaries in pod's local timezone, not UTC

            val dayStartLocal = ((startTime + timeZoneOffset) / 86400_000L) * 86400_000L - timeZoneOffset
            var segmentStart = dayStartLocal + segment.startSlotIndex.toLong() * 30 * 60_000L
            
            // If segment already passed today, start checking tomorrow
            if (segmentStart <= startTime) {
                segmentStart += 86400_000L
            }
            
            // Add all occurrences of this segment boundary until endTime
            while (segmentStart < endTime) {
                boundaries.add(segmentStart)
                segmentStart += 86400_000L
            }
        }

        // Integrate over each segment
        return boundaries.sorted().windowed(2).mapIndexed { index, (boundaryStart, boundaryEnd) ->
            val segmentHours = (boundaryEnd - boundaryStart) / 3600_000.0
            val segmentMid = (boundaryStart + boundaryEnd) / 2
            
            // Get rate: temp basal if active at midpoint, otherwise scheduled basal program
            val rate = tempBasal?.let { tb ->
                val tempBasalEnd = tb.startTime + tb.durationInMinutes * 60_000L
                tb.rate.takeIf { segmentMid in tb.startTime until tempBasalEnd }
            } ?: basalProgram?.rateAt(segmentMid, timeZoneOffset) ?: return null  // Abort if rate unknown
            
            val delivery = rate * segmentHours
            
            logger.debug(
                LTag.PUMP,
                "  segment ${index + 1}/${boundaries.size - 1}: ${segmentHours * 3600}s @ ${rate}U/h = ${logDecimals(delivery, 4)}U"
            )
            delivery
        }.sum().also { total ->
            logger.debug(LTag.PUMP, "  total integrated delivery: ${logDecimals(total, 4)}U")
        }
    }

    override fun needsBasalCorrection(): Boolean {
        val correctionThreshold = -PodConstants.POD_PULSE_BOLUS_UNITS / 2  // -0.025U
        
        if (!isActivationCompleted) return false  // Don't correct during activation/priming
        if (isSuspended || isPodKaput) return false

        // Check cooldown: 2 minutes minimum between corrections (prevents rapid corrections while allowing timely response)
        podState.lastBasalCorrectionTime?.let {
            if (nowMillis() - it < 2 * 60 * 1000L) return false
        }

        // Compute drift once for efficiency
        val drift = basalDrift

        // Reset if drift exceeds boundaries (over-delivery or severe under-delivery).
        // Thresholds are intentionally tight: a reset is preferred over risking over-correction.
        // Even so, reaching this point is genuinely exceptional and has not been observed in practice; widen if needed.
        if (drift >= PodConstants.POD_PULSE_BOLUS_UNITS * 2 || drift <= -PodConstants.POD_PULSE_BOLUS_UNITS * 2) {
            logger.warn(
                LTag.PUMP,
                "Resetting basal drift: drift=${logDecimals(drift, 3)}U, " +
                    "expected=${logDecimals(podState.basalExpected ?: 0.0, 3)}U -> actual=${logDecimals(basalDelivered, 3)}U"
            )
            podState.basalExpected = basalDelivered
            store()
            return false
        }

        // No correction if drift too small
        if (drift > correctionThreshold) {
            return false
        }

        // Safety check: don't correct when TBR = 0 (algorithm explicitly requested zero insulin)
        // Except zero temp due to bolus delivery, allow corrections in that case
        if (tempBasal?.rate == 0.0) {
            val timeSinceLastBolus = podState.lastBolus?.startTime?.let { nowMillis() - it }
            if (timeSinceLastBolus == null || timeSinceLastBolus >= 5 * 60 * 1000L) {
                return false
            }
        }

        // Correction triggers when: -0.10U < drift <= -0.025U and no zero-TBR (unless recent bolus)
        return true
    }

    override var deliveryStoppedAt: Long?
        get() = podState.deliveryStoppedAt
        set(value) {
            podState.deliveryStoppedAt = value
            store()
        }

    override var lastBasalCorrectionTime: Long?
        get() = podState.lastBasalCorrectionTime
        set(value) {
            podState.lastBasalCorrectionTime = value
            store()
        }

    override val lastStatusResponseReceived: Long
        get() = podState.lastStatusResponseReceived

    override val time: Long?
        get() {
            val minutesSinceActivation = podState.minutesSinceActivation
            val activationTime = podState.activationTime
            val timeZoneOffset = podState.timeZoneOffset
            if ((activationTime != null) && (minutesSinceActivation != null) && (timeZoneOffset != null)) {
                return activationTime + minutesSinceActivation * MINUTE_MS + (nowMillis() - lastUpdatedSystem)
            }
            return null
        }

    override val timeDrift: Duration?
        get() {
            return time?.let {
                return (it - nowMillis()).milliseconds
            }
        }

    override val timeZoneUpdated: Long?
        get() {
            return podState.timeZoneUpdated
        }

    override fun updateTimeZone() = confirmTimeZone(PodTimeZone.now())

    override fun confirmTimeZone(timeZone: PodTimeZone) {
        podState.timeZoneOffset = timeZone.offset
        podState.timeZone = timeZone.id
        podState.timeZoneUpdated = timeZone.updatedAt
        store()
    }

    override fun recordBasalProgramTimeZone(timeZone: PodTimeZone) {
        podState.activeCommand?.basalTimeZone = timeZone
        store()
    }

    override val expiry: Long?
        get() {
            val podLifeInHours = podLifeInHours
            val minutesSinceActivation = podState.minutesSinceActivation
            if (podLifeInHours != null && minutesSinceActivation != null) {
                val now = nowMillis()
                return now +
                    podLifeInHours * HOUR_MS -
                    minutesSinceActivation * MINUTE_MS -
                    (now - lastUpdatedSystem) -
                    8 * HOUR_MS
            }
            return null
        }

    override var bluetoothConnectionState: OmnipodDashPodStateManager.BluetoothConnectionState
        get() = lock.withLock { podState.bluetoothConnectionState }
        set(bluetoothConnectionState) {
            lock.withLock {
                podState.bluetoothConnectionState = bluetoothConnectionState
                rxBus.send(EventOmnipodDashPumpValuesChanged())
                // do not store
            }
        }

    override fun increaseMessageSequenceNumber() {
        podState.messageSequenceNumber = ((podState.messageSequenceNumber.toInt() + 1) and 0x0f).toShort()
        store()
    }

    override var eapAkaSequenceNumber: Long
        get() = podState.eapAkaSequenceNumber
        set(eapAkaSequenceNumber) {
            podState.eapAkaSequenceNumber = eapAkaSequenceNumber
            store()
        }

    override var ltk: ByteArray?
        get() = podState.ltk
        set(ltk) {
            podState.ltk = ltk
            store()
        }

    override val activeCommand: OmnipodDashPodStateManager.ActiveCommand?
        get() = podState.activeCommand

    override fun createLastBolus(requestedUnits: Double, historyId: Long, bolusType: BolusType) {
        lock.withLock {
            // The record is made after the answer that confirmed the bolus was read, so that answer is not in it. Mostly
            // it is the answer to the bolus command, and all of the bolus is left. When that answer was lost, a later
            // status confirms the bolus, and the pod may have given a part or all of it by then. Without this a pod that
            // stopped with a fault before that status had its bolus counted as 0 U.
            val unitsRemaining = podState.bolusPulsesRemaining
                ?.let { Round.roundTo(it * PodConstants.POD_PULSE_BOLUS_UNITS, PodConstants.POD_PULSE_BOLUS_UNITS) }
                ?.takeIf { it in 0.0..requestedUnits }
                ?: requestedUnits
            podState.lastBolus = OmnipodDashPodStateManager.LastBolus(
                startTime = nowMillis(),
                requestedUnits = requestedUnits,
                bolusUnitsRemaining = unitsRemaining,
                deliveryComplete = unitsRemaining == 0.0, // cancelled, delivered 100% or pod failure
                historyId = historyId,
                bolusType = bolusType
            )
            // Stored at once: after an app restart during the bolus, the first status read needs this record to count
            // the pulses that the pod gave until then as bolus. Without it they were counted as basal.
            store()
        }
    }

    override fun markLastBolusComplete(): OmnipodDashPodStateManager.LastBolus? {
        lock.withLock {
            val lastBolus = podState.lastBolus

            lastBolus?.run {
                this.deliveryComplete = true
            }
                ?: logger.error(LTag.PUMP, "Trying to mark null bolus as complete")
            store()

            return lastBolus
        }
    }

    private fun updateLastBolusFromResponse(bolusPulsesRemaining: Short) {
        podState.lastBolus?.run {
            val remainingUnits = Round.roundTo(bolusPulsesRemaining * PodConstants.POD_PULSE_BOLUS_UNITS, PodConstants.POD_PULSE_BOLUS_UNITS)
            this.bolusUnitsRemaining = remainingUnits
            if (remainingUnits == 0.0) {
                this.deliveryComplete = true
            }
        }
    }

    override fun createActiveCommand(
        historyId: Long,
        basalProgram: BasalProgram?,
        tempBasal: OmnipodDashPodStateManager.TempBasal?,
        requestedBolus: Double?
    ): OmnipodDashPodStateManager.ActiveCommand {
        if (activeCommand != null) {
            throw IllegalStateException(
                "Trying to send a command " +
                    "and the last command was not confirmed"
            )
        }
        val command = OmnipodDashPodStateManager.ActiveCommand(
            podState.messageSequenceNumber,
            // Always later than the last status answer: that answer came before this command, so it says
            // nothing about it, also when both fall in the same millisecond. A status read can come right
            // before a command, see `OmnipodDashPumpPlugin.avoidSequenceClash`.
            createdRealtime = maxOf(elapsedRealtimeMillis(), podState.lastStatusResponseReceived + 1),
            historyId = historyId,
            sendError = null,
            basalProgram = basalProgram,
            tempBasal = tempBasal,
            requestedBolus = requestedBolus
        )
        podState.activeCommand = command
        return command
    }

    override fun requireNoActiveCommand() {
        if (activeCommand != null) {
            logger.warn(LTag.PUMPCOMM, "Active command already existing: $activeCommand")
            throw IllegalStateException(
                "Trying to send a command " +
                    "and the last command was not confirmed"
            )
        }
    }

    override fun recoverActivationFromPodStatus(): String? {
        val newActivationProgress = when (podState.podStatus) {
            PodStatus.FILLED                                                       ->
                ActivationProgress.NOT_STARTED

            PodStatus.UID_SET                                                      ->
                ActivationProgress.SET_UNIQUE_ID

            PodStatus.ENGAGING_CLUTCH_DRIVE, PodStatus.PRIMING                     ->
                return "Busy"

            PodStatus.CLUTCH_DRIVE_ENGAGED                                         ->
                ActivationProgress.PRIME_COMPLETED

            PodStatus.BASAL_PROGRAM_SET                                            ->
                ActivationProgress.PROGRAMMED_BASAL

            PodStatus.RUNNING_ABOVE_MIN_VOLUME, PodStatus.RUNNING_BELOW_MIN_VOLUME ->
                ActivationProgress.CANNULA_INSERTED

            else                                                                   ->
                null
        }
        newActivationProgress?.let {
            podState.activationProgress = it
        }
        return null
    }

    override fun updateActiveCommand(): CommandConfirmed? {
        val activeCommand = podState.activeCommand
        if (activeCommand == null) {
            logger.error(LTag.PUMPCOMM, "No active command to update")
            return null
        }
        val cmdConfirmation = getCommandConfirmationFromState()
        logger.info(LTag.PUMPCOMM, "Update active command with confirmation: $cmdConfirmation")
        return when (cmdConfirmation) {
            CommandSendingFailure      -> {
                podState.activeCommand = null
                throw activeCommand.sendError
                    ?: IllegalStateException(
                        "Could not send command and sendError is " +
                            "missing"
                    )
            }

            // we did not receive a valid response yet
            CommandSendingNotConfirmed -> null

            CommandConfirmationDenied  -> {
                podState.activeCommand = null
                CommandConfirmed(activeCommand, false)
            }

            CommandConfirmationSuccess -> {
                podState.activeCommand = null
                CommandConfirmed(activeCommand, true)
            }

            NoActiveCommand            -> null
        }
    }

    override fun sameAlertSettings(
        expirationReminderEnabled: Boolean,
        expirationReminderHours: Int,
        expirationAlarmEnabled: Boolean,
        expirationAlarmHours: Int,
        lowReservoirAlertEnabled: Boolean,
        lowReservoirAlertUnits: Int
    ): Boolean {
        return podState.expirationReminderEnabled == expirationReminderEnabled &&
            podState.expirationReminderHours == expirationReminderHours &&
            podState.expirationAlarmEnabled == expirationAlarmEnabled &&
            podState.expirationAlarmHours == expirationAlarmHours &&
            podState.lowReservoirAlertEnabled == lowReservoirAlertEnabled &&
            podState.lowReservoirAlertUnits == lowReservoirAlertUnits
    }

    override fun updateExpirationAlertSettings(
        expirationReminderEnabled: Boolean,
        expirationReminderHours: Int,
        expirationAlarmEnabled: Boolean,
        expirationAlarmHours: Int
    ) {
        podState.expirationReminderEnabled = expirationReminderEnabled
        podState.expirationReminderHours = expirationReminderHours
        podState.expirationAlarmEnabled = expirationAlarmEnabled
        podState.expirationAlarmHours = expirationAlarmHours
    }

    override fun updateLowReservoirAlertSettings(lowReservoirAlertEnabled: Boolean, lowReservoirAlertUnits: Int) {
        podState.lowReservoirAlertEnabled = lowReservoirAlertEnabled
        podState.lowReservoirAlertUnits = lowReservoirAlertUnits
    }

    override fun getCommandConfirmationFromState(): CommandConfirmationFromState {
        lock.withLock {
            return podState.activeCommand?.run {
                logger.debug(
                    LTag.PUMPCOMM,
                    "Getting command state with parameters: $activeCommand " +
                        "lastResponse=$lastStatusResponseReceived " +
                        "$sequenceNumberOfLastProgrammingCommand $historyId"
                )
                when {
                    createdRealtime <= podState.lastStatusResponseReceived && countersReset && requestedBolus != null ->
                        if (answeredWithFault == true) CommandConfirmationDenied else CommandConfirmationSuccess

                    createdRealtime <= podState.lastStatusResponseReceived &&
                        sequence == podState.sequenceNumberOfLastProgrammingCommand ->
                        CommandConfirmationSuccess

                    createdRealtime <= podState.lastStatusResponseReceived &&
                        sequence != podState.sequenceNumberOfLastProgrammingCommand ->
                        CommandConfirmationDenied
                    // no response received after this point
                    createdRealtime <= sentRealtime                                 ->
                        CommandSendingNotConfirmed

                    createdRealtime > sentRealtime                                  ->
                        CommandSendingFailure

                    else                                                            -> // this can't happen, see the previous two conditions
                        NoActiveCommand
                }
            } ?: NoActiveCommand
        }
    }

    override fun increaseEapAkaSequenceNumber(): ByteArray {
        podState.eapAkaSequenceNumber++
        return EapSqn(podState.eapAkaSequenceNumber).value
    }

    override fun commitEapAkaSequenceNumber() {
        store()
    }

    /** Internal (rather than private) to allow unit testing within this module. */
    internal fun calculateBolusPulseIncrease(
        previousTotalPulses: Short,
        newTotalPulses: Short,
        previousBolusPulsesRemaining: Short?,
        newBolusPulsesRemaining: Short
    ): Short {
        var increase = newTotalPulses - previousTotalPulses
        
        // Cap increase if we know the expected bolus pulse decrease
        if (previousBolusPulsesRemaining != null) {
            val expectedIncrease = previousBolusPulsesRemaining - newBolusPulsesRemaining
            when {
                increase > expectedIncrease -> {
                    logger.debug(
                        LTag.PUMP,
                        "Bolus pulse tracking: Total pulse increase ($increase) exceeds bolus decrease " +
                        "($expectedIncrease), indicating ${increase - expectedIncrease} basal pulses " +
                        "delivered concurrently. Capping bolus attribution to $expectedIncrease."
                    )
                    increase = expectedIncrease
                }
                increase != expectedIncrease -> {
                    logger.debug(
                        LTag.PUMP,
                        "Bolus pulse tracking anomaly: Expected $expectedIncrease bolus pulses based on " +
                        "remaining count, but total pulses increased by $increase. " +
                        "Difference: ${increase - expectedIncrease} pulses."
                    )
                }
            }
        }
        
        return increase.toShort()
    }

    override fun onStart() {
        when (getCommandConfirmationFromState()) {
            CommandConfirmationSuccess, CommandConfirmationDenied -> {
                val now = elapsedRealtimeMillis()
                val newCommand = podState.activeCommand?.copy(
                    createdRealtime = now,
                    sentRealtime = now + 1
                )
                podState.lastStatusResponseReceived = now + 2
                podState.activeCommand = newCommand
            }

            CommandSendingNotConfirmed                            -> {
                val now = elapsedRealtimeMillis()
                val newCommand = podState.activeCommand?.copy(
                    createdRealtime = now,
                    sentRealtime = now + 1
                )
                podState.activeCommand = newCommand
                podState.lastStatusResponseReceived = 0
            }

            CommandSendingFailure, NoActiveCommand                -> {
                podState.activeCommand = null
                podState.lastStatusResponseReceived = 0
            }
        }
    }

    /** Internal (rather than private) to allow unit testing within this module. */
    internal fun updatePodState(
        deliveryStatus: DeliveryStatus,
        podStatus: PodStatus,
        totalPulsesDelivered: Short,
        reservoirPulsesRemaining: Short,
        sequenceNumberOfLastProgrammingCommand: Short,
        minutesSinceActivation: Short,
        activeAlerts: Set<AlertType>,
        bolusPulsesRemaining: Short
    ) {
        // Capture current state for tracking calculations
        val now = nowMillis()
        val nowRealtime = elapsedRealtimeMillis()
        val previousBolusPulsesRemaining = podState.lastBolus?.let {
            Round.roundTo(
                it.bolusUnitsRemaining / PodConstants.POD_PULSE_BOLUS_UNITS,
                1.0
            ).toInt().toShort()
        }

        updateBasalExpected(now)
        
        // Update bolus pulses delivered. The pulses of a basal correction are basal. Its type is stored with the bolus, so
        // this also holds after an app restart during the correction.
        podState.bolusPulsesDelivered = podState.bolusPulsesDelivered?.let {
            podState.pulsesDelivered
                ?.takeIf { podState.lastBolus?.let { !it.deliveryComplete && it.bolusType != BolusType.BASAL_CORRECTION } == true }
                ?.let { previousTotalPulses ->
                    (it + calculateBolusPulseIncrease(
                        previousTotalPulses,
                        totalPulsesDelivered,
                        previousBolusPulsesRemaining,
                        bolusPulsesRemaining
                    )).toShort()
                } ?: it
        } ?: totalPulsesDelivered.takeIf { isActivationCompleted }

        // Update pod state from response
        podState.deliveryStatus = deliveryStatus
        podState.podStatus = podStatus
        podState.pulsesDelivered = totalPulsesDelivered
        if (reservoirPulsesRemaining < 1023) {
            podState.pulsesRemaining = reservoirPulsesRemaining
        }
        podState.sequenceNumberOfLastProgrammingCommand = sequenceNumberOfLastProgrammingCommand
        podState.minutesSinceActivation = minutesSinceActivation
        podState.activeAlerts = activeAlerts

        podState.lastUpdatedSystem = now
        podState.lastStatusResponseReceived = nowRealtime
        // After a reset the pod does not know what is left of a bolus. The whole bolus then counts as given.
        val bolusPulsesLeft = if (countersReset) 0 else bolusPulsesRemaining
        podState.bolusPulsesRemaining = bolusPulsesLeft
        updateLastBolusFromResponse(bolusPulsesLeft)
    }

    override fun updateBasalExpected(now: Long) {
        lock.withLock {
            // A pod with a fault gives no insulin any more. After AAPS has stored the fault, the basal that the pod should
            // give does not grow. Else the basal drift shows a shortfall that grows with the profile basal for as long as
            // the pod stays connected. The answer that reports the fault still adds the basal up to that answer: in
            // updatePodState, podState.podStatus is then still the one of the answer before. So the drift can show basal
            // that the pod did not give after its fault. It is only shown: no basal correction is given on such a pod
            // (needsBasalCorrection), and the "no delivery" record of AAPS starts at the fault (deliveryStoppedAt).
            if (isPodKaput) return
            val start = podState.basalExpectedUpdatedAt ?: podState.lastUpdatedSystem
            val end = maxOf(start, now)
            if (end != now) {
                logger.warn(LTag.PUMP, "Expected basal already counted to $end; requested update time was $now")
            }
            podState.basalExpected = podState.basalExpected?.let {
                integrateExpectedDelivery(
                    startTime = start,
                    endTime = end,
                    timeZoneOffset = podState.timeZoneOffset,
                    tempBasal = tempBasal,
                    basalProgram = basalProgram
                )?.let { delta -> it + delta }
            } ?: basalDelivered.takeIf { isActivationCompleted }
            podState.basalExpectedUpdatedAt = end
        }
    }

    private inline fun logBasalTracking(block: () -> Unit) {
        val driftBefore = basalDrift.takeIf { isActivationCompleted } ?: 0.0
        block()
        if (isActivationCompleted) {
            logger.info(
                LTag.PUMP,
                "PUMP_BASAL act=${logDecimals(basalDelivered, 2)}U " +
                    "(tot=${logDecimals((pulsesDelivered ?: 0) * PodConstants.POD_PULSE_BOLUS_UNITS, 2)}U " +
                    "bol=${logDecimals((bolusPulsesDelivered ?: 0) * PodConstants.POD_PULSE_BOLUS_UNITS, 2)}U) " +
                    "exp=${logDecimals(podState.basalExpected ?: 0.0, 4)}U " +
                    "err=${logDecimals(basalDrift, 4, signed = true)}U " +
                    "dErr=${logDecimals(basalDrift - driftBefore, 4, signed = true)}U"
            )
        }
    }

    override fun updateFromDefaultStatusResponse(response: DefaultStatusResponse) {
        logger.debug(LTag.PUMPCOMM, "Default status response :$response")
        
        logBasalTracking {
            updatePodState(
                response.deliveryStatus,
                response.podStatus,
                response.totalPulsesDelivered,
                response.reservoirPulsesRemaining,
                response.sequenceNumberOfLastProgrammingCommand,
                response.minutesSinceActivation,
                response.activeAlerts,
                response.bolusPulsesRemaining
            )
            if (podState.activationTime == null) {
                podState.activationTime = podState.lastUpdatedSystem - (response.minutesSinceActivation * 60_000)
            }
        }
        
        store()
        rxBus.send(EventOmnipodDashPumpValuesChanged())
    }

    override fun updateFromVersionResponse(response: VersionResponse) {
        podState.bleVersion = SoftwareVersion(
            response.bleVersionMajor,
            response.bleVersionMinor,
            response.bleVersionInterim
        )
        podState.firmwareVersion = SoftwareVersion(
            response.firmwareVersionMajor,
            response.firmwareVersionMinor,
            response.firmwareVersionInterim
        )
        podState.podStatus = response.podStatus
        podState.lotNumber = response.lotNumber
        podState.podSequenceNumber = response.podSequenceNumber

        podState.lastUpdatedSystem = nowMillis()

        store()
        rxBus.send(EventOmnipodDashPumpValuesChanged())
    }

    override fun updateFromSetUniqueIdResponse(response: SetUniqueIdResponse) {
        podState.pulseRate = response.pumpRate
        podState.primePulseRate = response.primePumpRate
        podState.firstPrimeBolusVolume = response.numberOfEngagingClutchDrivePulses
        podState.secondPrimeBolusVolume = response.numberOfPrimePulses
        podState.podLifeInHours = response.podExpirationTimeInHours
        podState.bleVersion = SoftwareVersion(
            response.bleVersionMajor,
            response.bleVersionMinor,
            response.bleVersionInterim
        )
        podState.firmwareVersion = SoftwareVersion(
            response.firmwareVersionMajor,
            response.firmwareVersionMinor,
            response.firmwareVersionInterim
        )
        podState.podStatus = response.podStatus
        podState.lotNumber = response.lotNumber
        podState.podSequenceNumber = response.podSequenceNumber
        podState.uniqueId = response.uniqueIdReceivedInCommand

        podState.lastUpdatedSystem = nowMillis()
        store()
        rxBus.send(EventOmnipodDashPumpValuesChanged())
    }

    override fun updateFromAlarmStatusResponse(response: AlarmStatusResponse) {
        logger.info(LTag.PUMPCOMM, "Received AlarmStatusResponse: $response")

        // Before the update, which changes the time of the last answer. Only the first answer with the fault counts.
        if (!podState.alarmType.isFault()) {
            podState.deliveryStoppedAt = response.deliveryStoppedAt(podState.lastUpdatedSystem, nowMillis())
        }
        logBasalTracking {
            updatePodState(
                response.deliveryStatus,
                response.podStatus,
                response.totalPulsesDelivered,
                response.reservoirPulsesRemaining,
                response.sequenceNumberOfLastProgrammingCommand,
                response.minutesSinceActivation,
                response.activeAlerts,
                response.bolusPulsesRemaining
            )
            // A faulted pod answers every later command with this same fault response, so only latch the
            // first one: its VV byte snapshot is the one a real PDM captures, later ones drift. An alarm status with no
            // fault in it does not count as the first one.
            if (!podState.alarmType.isFault()) {
                podState.alarmType = response.alarmType
                podState.pdmRef = response.pdmRef
            }
        }
        
        store()
        rxBus.send(EventOmnipodDashPumpValuesChanged())
    }

    override fun updateFromPairing(uniqueId: Id, pairResult: PairResult) {
        podState.eapAkaSequenceNumber = 1
        podState.ltk = pairResult.ltk
        podState.uniqueId = uniqueId.toLong()
    }

    override fun connectionSuccessRatio(): Float {
        if (failedConnectionsAfterRetries + successfulConnectionAttemptsAfterRetries == 0) {
            return 0.0F
        }
        return successfulConnectionAttemptsAfterRetries.toFloat() / (successfulConnectionAttemptsAfterRetries + failedConnectionsAfterRetries)
    }

    override fun reset() {
        podState = PodState()
        store()
        // The pod is gone: what the overview shows of it (the reservoir, the last bolus) must go too, and not stay
        // until the next status read (nightscout/AndroidAPS#5566).
        rxBus.send(EventOmnipodDashPumpValuesChanged())
    }

    private fun store() {
        try {
            val cleanPodState = podState.copy(ltk = byteArrayOf()) // do not log ltk
            logger.debug(LTag.PUMPCOMM, "Storing Pod state: ${podStateJson.encodeToString(PodState.serializer(), cleanPodState)}")

            val serialized = podStateJson.encodeToString(PodState.serializer(), podState)
            // In one step with the check in reloadIfChangedOutside, which must not see the new text in storage
            // before it is known here as our own.
            lock.withLock {
                lastStored = serialized
                preferences.put(DashStringNonPreferenceKey.PodState, serialized)
            }
        } catch (ex: Exception) {
            logger.error(LTag.PUMPCOMM, "Failed to store Pod state", ex)
        }
    }

    override fun onStop() {
        lock.withLock {
            // Some counters are only stored with the next change. Not when the stored state is somebody else's
            // by now: that one is the state to keep.
            if (_podState != null && preferences.getIfExists(DashStringNonPreferenceKey.PodState) == lastStored) store()
            _podState = null
        }
    }

    override fun reloadIfChangedOutside(): Boolean = lock.withLock {
        if (_podState == null || preferences.getIfExists(DashStringNonPreferenceKey.PodState) == lastStored) return false
        logger.info(LTag.PUMPCOMM, "Pod state was written from outside, loading it again")
        _podState = null
        true
    }

    private fun load(): PodState {
        val stored = preferences.getIfExists(DashStringNonPreferenceKey.PodState)
        lastStored = stored
        if (stored != null) {
            try {
                return podStateJson.decodeFromString(PodState.serializer(), stored)
            } catch (ex: Exception) {
                logger.error(LTag.PUMPCOMM, "Failed to deserialize Pod state", ex)
            }
        }
        return PodState()
    }

    @Serializable
    data class PodState(
        var activationProgress: ActivationProgress = ActivationProgress.NOT_STARTED,
        var lastUpdatedSystem: Long = 0,
        var lastStatusResponseReceived: Long = 0,
        var bluetoothConnectionState: OmnipodDashPodStateManager.BluetoothConnectionState =
            OmnipodDashPodStateManager.BluetoothConnectionState.DISCONNECTED,
        var connectionAttempts: Int = 0,
        var successfulConnections: Int = 0,
        var successfulConnectionAttemptsAfterRetries: Int = 0,
        var failedConnectionsAfterRetries: Int = 0,
        var messageSequenceNumber: Short = 0,
        var sequenceNumberOfLastProgrammingCommand: Short? = null,
        var activationTime: Long? = null,
        var uniqueId: Long? = null,
        var bluetoothAddress: String? = null,
        var ltk: ByteArray? = null,
        var eapAkaSequenceNumber: Long = 1,
        var timeZone: String? = null, // TimeZone ID (e.g. "Europe/Amsterdam")
        var timeZoneOffset: Int? = null,
        var timeZoneUpdated: Long? = null,
        var timeChangeInProgress: Boolean = false,
        var suspendAlertsEnabled: Boolean = false,

        @Serializable(with = SoftwareVersionOrNull::class) var bleVersion: SoftwareVersion? = null,
        @Serializable(with = SoftwareVersionOrNull::class) var firmwareVersion: SoftwareVersion? = null,
        var lotNumber: Long? = null,
        var podSequenceNumber: Long? = null,
        var pulseRate: Short? = null,
        var primePulseRate: Short? = null,
        var podLifeInHours: Short? = null,
        var firstPrimeBolusVolume: Short? = null,
        var secondPrimeBolusVolume: Short? = null,

        var expirationReminderEnabled: Boolean? = null,
        var expirationReminderHours: Int? = null,
        var expirationAlarmEnabled: Boolean? = null,
        var expirationAlarmHours: Int? = null,
        var lowReservoirAlertEnabled: Boolean? = null,
        var lowReservoirAlertUnits: Int? = null,

        var pulsesDelivered: Short? = null,
        var pulsesRemaining: Short? = null,
        /** The bolus pulses left, as the pod last reported them. Null in a state saved before this field was added. */
        var bolusPulsesRemaining: Short? = null,
        var podStatus: PodStatus? = null,
        var deliveryStatus: DeliveryStatus? = null,
        var minutesSinceActivation: Short? = null,
        @Serializable(with = AlertSetOrNull::class) var activeAlerts: Set<AlertType>? = null,
        var alarmType: AlarmType? = null,
        var pdmRef: String? = null,
        var deliveryStoppedAt: Long? = null,

        @Serializable(with = BasalProgramOrNull::class) var basalProgram: BasalProgram? = null,
        @Serializable(with = TempBasalOrNull::class) var tempBasal: OmnipodDashPodStateManager.TempBasal? = null,
        @Serializable(with = ActiveCommandOrNull::class) var activeCommand: OmnipodDashPodStateManager.ActiveCommand? = null,
        @Serializable(with = LastBolusOrNull::class) var lastBolus: OmnipodDashPodStateManager.LastBolus? = null,

        var bolusPulsesDelivered: Short? = null,  // Cumulative count of bolus pulses for basal tracking
        var basalExpected: Double? = null,  // Initialized to actual on first drift calculation
        var basalExpectedUpdatedAt: Long? = null, // Null in state saved before this field was added
        
        var lastBasalCorrectionTime: Long? = null  // Timestamp of last basal correction attempt (for cooldown)
    )
}

private const val MINUTE_MS = 60_000L
private const val HOUR_MS = 3_600_000L

private fun nowMillis(): Long = Clock.System.now().toEpochMilliseconds()

