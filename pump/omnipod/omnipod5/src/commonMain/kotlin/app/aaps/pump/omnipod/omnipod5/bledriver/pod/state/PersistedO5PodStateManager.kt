package app.aaps.pump.omnipod.omnipod5.bledriver.pod.state

import app.aaps.core.data.json.OrNullSerializer
import app.aaps.core.data.time.CalendarTime
import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.concurrent.withLock
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.omnipod.common.bledriver.comm.pair.PairResult
import app.aaps.pump.omnipod.common.bledriver.comm.session.EapSqn
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ActivationProgress
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlarmType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BasalProgram
import app.aaps.pump.omnipod.common.bledriver.pod.definition.DeliveryStatus
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodConstants
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodStatus
import app.aaps.pump.omnipod.common.bledriver.pod.definition.SoftwareVersion
import app.aaps.pump.omnipod.common.bledriver.pod.definition.isFault
import app.aaps.pump.omnipod.common.bledriver.pod.response.AlarmStatusResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.DefaultStatusResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.PodInfoActivationTimeResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.PodInfoTriggeredAlertsResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.SetUniqueIdResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.VersionResponse
import app.aaps.pump.omnipod.common.bledriver.pod.state.AlertSetOrNull
import app.aaps.pump.omnipod.common.bledriver.pod.state.BasalProgramOrNull
import app.aaps.pump.omnipod.common.bledriver.pod.state.SoftwareVersionOrNull
import app.aaps.pump.omnipod.common.bledriver.pod.state.deliveryStoppedAt
import app.aaps.pump.omnipod.common.bledriver.pod.state.podStateJson
import app.aaps.pump.omnipod.common.util.PodTimeZone
import app.aaps.pump.omnipod.common.util.logDecimals
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.O5IdRotation
import app.aaps.pump.omnipod.omnipod5.keys.O5StringNonPreferenceKey
import app.aaps.pump.omnipod.omnipod5.util.nowMillis
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonTransformingSerializer
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlin.concurrent.Volatile

/**
 * [O5PodStateManager] persisted across app restarts, mirroring
 * `OmnipodDashPodStateManagerImpl`'s JSON + [Preferences] store/load pattern exactly -
 * just for O5's smaller state surface (see [O5PodStateManager]'s class doc for why).
 */
@ContributesBinding(AppScope::class, binding = binding<O5PodStateManager>())
@SingleIn(AppScope::class)
@Inject
class PersistedO5PodStateManager(
    private val logger: AAPSLogger,
    private val preferences: Preferences
) : O5PodStateManager {

    /** One lock for the whole object, as its monitor was for `@Synchronized` and `synchronized(this)`. */
    private val lock = AapsLock()

    private var _podState: PodState? = null

    /** The stored text this manager last read or wrote. A different text in storage was written by something else. */
    @Volatile private var lastStored: String? = null

    /** Internal (rather than private) to allow unit testing within this module.
     *  Lazily read on first access, matching Dash's rationale: keep the JSON
     *  parsing off the main thread during app startup. */
    internal var podState: PodState
        get() = _podState ?: lock.withLock { _podState ?: load().also { _podState = it } }
        set(value) {
            lock.withLock { _podState = value }
        }

    override var bluetoothConnectionState: O5PodStateManager.BluetoothConnectionState
        get() = podState.bluetoothConnectionState
        set(value) {
            podState.bluetoothConnectionState = value
            store()
        }

    override var connectionAttempts: Int
        get() = podState.connectionAttempts
        set(value) {
            podState.connectionAttempts = value
            store()
        }

    override var successfulConnections: Int
        get() = podState.successfulConnections
        set(value) {
            podState.successfulConnections = value
            store()
        }

    override var bluetoothAddress: String?
        get() = podState.bluetoothAddress
        set(value) {
            podState.bluetoothAddress = value
            store()
        }

    override var controllerId: Long?
        get() = podState.controllerId
        set(value) {
            podState.controllerId = value
            store()
        }

    override var podId: Long?
        get() = podState.podId
        set(value) {
            podState.podId = value
            store()
        }

    override var nextPodId: Long?
        get() = podState.nextPodId
        set(value) {
            podState.nextPodId = value
            store()
        }

    override var ltk: ByteArray?
        get() = podState.ltk
        set(value) {
            podState.ltk = value
            store()
        }

    override var msgSequenceNumber: Byte
        get() = podState.msgSequenceNumber
        set(value) {
            podState.msgSequenceNumber = value
            store()
        }

    override var eapAkaSequenceNumber: Long
        get() = podState.eapAkaSequenceNumber
        set(value) {
            podState.eapAkaSequenceNumber = value
            store()
        }

    private var pendingEapAkaSequenceNumber: Long = 0

    override fun increaseMessageSequenceNumber() {
        podState.msgSequenceNumber = ((podState.msgSequenceNumber.toInt() + 1) and 0x0f).toByte()
        store()
    }

    override var activationProgress: ActivationProgress
        get() = podState.activationProgress
        set(value) {
            podState.activationProgress = value
            store()
        }

    override var primePulseRate: Short?
        get() = podState.primePulseRate
        set(value) {
            podState.primePulseRate = value
            store()
        }

    override var firstPrimeBolusVolume: Short?
        get() = podState.firstPrimeBolusVolume
        set(value) {
            podState.firstPrimeBolusVolume = value
            store()
        }

    override var secondPrimeBolusVolume: Short?
        get() = podState.secondPrimeBolusVolume
        set(value) {
            podState.secondPrimeBolusVolume = value
            store()
        }

    override var podLifeInHours: Short?
        get() = podState.podLifeInHours
        set(value) {
            podState.podLifeInHours = value
            store()
        }

    override var basalProgram: BasalProgram?
        get() = podState.basalProgram
        set(value) {
            podState.basalProgram = value
            store()
        }

    override val timeZoneId: String? get() = podState.timeZone
    override val timeZoneOffset: Int? get() = podState.timeZoneOffset
    override val timeZoneUpdated: Long? get() = podState.timeZoneUpdated

    override fun updateTimeZone() = confirmTimeZone(PodTimeZone.now())

    override fun confirmTimeZone(timeZone: PodTimeZone) {
        podState.timeZoneOffset = timeZone.offset
        podState.timeZone = timeZone.id
        podState.timeZoneUpdated = timeZone.updatedAt
        store()
    }

    override var timeChangeInProgress: Boolean
        get() = podState.timeChangeInProgress
        set(value) {
            podState.timeChangeInProgress = value
            store()
        }

    override var deliverySuspended: Boolean
        get() = podState.deliverySuspended
        set(value) {
            podState.deliverySuspended = value
            store()
        }

    override var lastBolusStartTime: Long?
        get() = podState.lastBolusStartTime
        set(value) {
            podState.lastBolusStartTime = value
            store()
        }

    override var lastBolusRequestedUnits: Double?
        get() = podState.lastBolusRequestedUnits
        set(value) {
            podState.lastBolusRequestedUnits = value
            store()
        }

    override var lastBolusDeliveredUnits: Double?
        get() = podState.lastBolusDeliveredUnits
        set(value) {
            podState.lastBolusDeliveredUnits = value
            store()
        }

    override var activeTempBasalStartTime: Long?
        get() = podState.activeTempBasalStartTime
        set(value) {
            podState.activeTempBasalStartTime = value
            store()
        }

    override var activeTempBasalRate: Double?
        get() = podState.activeTempBasalRate
        set(value) {
            podState.activeTempBasalRate = value
            store()
        }

    override var activeTempBasalDurationMinutes: Short?
        get() = podState.activeTempBasalDurationMinutes
        set(value) {
            podState.activeTempBasalDurationMinutes = value
            store()
        }

    override var pendingDoseCommand: O5PodStateManager.PendingDoseCommand?
        get() = podState.pendingDoseCommand
        set(value) {
            podState.pendingDoseCommand = value
            store()
        }

    override val podStatus: PodStatus? get() = podState.podStatus
    override val deliveryStatus: DeliveryStatus? get() = podState.deliveryStatus
    override val firmwareVersion: SoftwareVersion? get() = podState.firmwareVersion
    override val bleVersion: SoftwareVersion? get() = podState.bleVersion
    override val lotNumber: Long? get() = podState.lotNumber
    override val podSequenceNumber: Long? get() = podState.podSequenceNumber
    override val totalPulsesDelivered: Short? get() = podState.totalPulsesDelivered
    override val bolusPulsesRemaining: Short? get() = podState.bolusPulsesRemaining
    override val reservoirPulsesRemaining: Short? get() = podState.reservoirPulsesRemaining?.takeIf { it < 1023 }
    override val activeAlerts: Set<AlertType>? get() = podState.activeAlerts
    override val minutesSinceActivation: Short? get() = podState.minutesSinceActivation
    override val sequenceNumberOfLastProgrammingCommand: Short? get() = podState.sequenceNumberOfLastProgrammingCommand
    override val lastStatusResponseReceived: Long? get() = podState.lastStatusResponseReceived

    override val alarmType: AlarmType? get() = podState.alarmType
    override val pdmRef: String? get() = podState.pdmRef
    override val alarmTime: Short? get() = podState.alarmTime
    override val occlusionAlarm: Boolean? get() = podState.occlusionAlarm
    override val podStatusWhenAlarmOccurred: PodStatus? get() = podState.podStatusWhenAlarmOccurred
    override val rssi: Short? get() = podState.rssi

    private inline fun logBasalTracking(block: () -> Unit) {
        val driftBefore = basalDrift.takeIf { isActivationCompleted } ?: 0.0
        block()
        if (isActivationCompleted) {
            logger.info(
                LTag.PUMP,
                "PUMP_BASAL act=${logDecimals(basalDelivered, 2)}U " +
                    "(tot=${logDecimals((podState.totalPulsesDelivered ?: 0) * PodConstants.POD_PULSE_BOLUS_UNITS, 2)}U " +
                    "bol=${logDecimals((podState.cumulativeBolusPulsesDelivered ?: 0) * PodConstants.POD_PULSE_BOLUS_UNITS, 2)}U) " +
                    "exp=${logDecimals(podState.basalExpected ?: 0.0, 4)}U " +
                    "err=${logDecimals(basalDrift, 4, signed = true)}U " +
                    "dErr=${logDecimals(basalDrift - driftBefore, 4, signed = true)}U"
            )
        }
    }

    override val podActivatedAt: Long? get() = podState.podActivatedAt
    override val triggeredAlertTimes: Map<AlertType, Short>? get() = podState.triggeredAlertTimes

    override var suspendAlertsEnabled: Boolean
        get() = podState.suspendAlertsEnabled
        set(value) {
            podState.suspendAlertsEnabled = value
            store()
        }

    override var syncedAlertSettings: O5PodStateManager.SyncedAlertSettings?
        get() = podState.syncedAlertSettings
        set(value) {
            podState.syncedAlertSettings = value
            store()
        }

    override var basalExpected: Double?
        get() = podState.basalExpected
        set(value) {
            podState.basalExpected = value
            store()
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

    override var cumulativeBolusPulsesDelivered: Short?
        get() = podState.cumulativeBolusPulsesDelivered
        set(value) {
            podState.cumulativeBolusPulsesDelivered = value
            store()
        }

    override fun increaseEapAkaSequenceNumber(): ByteArray {
        pendingEapAkaSequenceNumber = eapAkaSequenceNumber + 1
        return EapSqn(pendingEapAkaSequenceNumber).value
    }

    override fun commitEapAkaSequenceNumber() {
        eapAkaSequenceNumber = pendingEapAkaSequenceNumber
        store()
    }

    override fun updateFromPairing(controllerId: Long, podId: Long, pairResult: PairResult) {
        podState.controllerId = controllerId
        podState.podId = podId
        podState.ltk = pairResult.ltk
        podState.msgSequenceNumber = pairResult.msgSeq
        store()
    }

    override fun updateFromVersionResponse(response: VersionResponse) {
        podState.podStatus = response.podStatus
        podState.firmwareVersion = SoftwareVersion(
            response.firmwareVersionMajor, response.firmwareVersionMinor, response.firmwareVersionInterim
        )
        podState.bleVersion = SoftwareVersion(
            response.bleVersionMajor, response.bleVersionMinor, response.bleVersionInterim
        )
        podState.lotNumber = response.lotNumber
        podState.podSequenceNumber = response.podSequenceNumber
        podState.lastStatusResponseReceived = nowMillis()
        store()
    }

    override fun updateFromDefaultStatusResponse(response: DefaultStatusResponse) {
        lock.withLock {
            val previousUpdate = podState.lastStatusResponseReceived
            val now = nowMillis()
            logger.debug(LTag.PUMPCOMM, "Default status response :$response")
            logBasalTracking {
                updatePodState(
                    response.totalPulsesDelivered,
                    response.podStatus,
                    response.deliveryStatus,
                    response.bolusPulsesRemaining,
                    response.reservoirPulsesRemaining,
                    response.activeAlerts,
                    response.minutesSinceActivation,
                    response.sequenceNumberOfLastProgrammingCommand,
                    now
                )
                podState.basalExpected = nextBasalExpected(previousUpdate, now)
            }
            store()
        }
    }

    private fun updatePodState(
        totalPulsesDelivered: Short,
        podStatus: PodStatus,
        deliveryStatus: DeliveryStatus,
        bolusPulsesRemaining: Short,
        reservoirPulsesRemaining: Short,
        activeAlerts: Set<AlertType>,
        minutesSinceActivation: Short,
        sequenceNumberOfLastProgrammingCommand: Short,
        now: Long
    ) {
        podState.totalPulsesDelivered = totalPulsesDelivered
        podState.podStatus = podStatus
        podState.deliveryStatus = deliveryStatus
        podState.bolusPulsesRemaining = bolusPulsesRemaining
        if (reservoirPulsesRemaining < 1023) {
            podState.reservoirPulsesRemaining = reservoirPulsesRemaining
        }
        podState.activeAlerts = activeAlerts
        podState.minutesSinceActivation = minutesSinceActivation
        podState.sequenceNumberOfLastProgrammingCommand = sequenceNumberOfLastProgrammingCommand
        // The numbers of a pod that reset say nothing about the command that waits.
        if (!countersReset) podState.pendingDoseCommand?.let { pending ->
            val updated = pending.withPodProgress(sequenceNumberOfLastProgrammingCommand, deliveryStatus, bolusPulsesRemaining)
            val delta = updated.accountedBolusPulses - pending.accountedBolusPulses
            if (delta > 0) podState.cumulativeBolusPulsesDelivered = ((podState.cumulativeBolusPulsesDelivered ?: 0) + delta).toShort()
            podState.pendingDoseCommand = updated
        }
        podState.lastStatusResponseReceived = now
    }

    override fun updateFromAlarmStatusResponse(response: AlarmStatusResponse) {
        lock.withLock {
            logger.info(LTag.PUMPCOMM, "Received AlarmStatusResponse: $response")
            // Before the update, which changes the time of the last answer. Only the first answer with the fault counts.
            if (!podState.alarmType.isFault()) {
                podState.deliveryStoppedAt = response.deliveryStoppedAt(podState.lastStatusResponseReceived, nowMillis())
            }
            logBasalTracking {
                updatePodState(
                    response.totalPulsesDelivered,
                    response.podStatus,
                    response.deliveryStatus,
                    response.bolusPulsesRemaining,
                    response.reservoirPulsesRemaining,
                    response.activeAlerts,
                    response.minutesSinceActivation,
                    response.sequenceNumberOfLastProgrammingCommand,
                    nowMillis()
                )
            }
            podState.alarmType = response.alarmType
            podState.alarmTime = response.alarmTime
            // Keep the first fault snapshot, including across app restarts.
            if (podState.pdmRef == null) podState.pdmRef = response.pdmRef
            podState.occlusionAlarm = response.occlusionAlarm
            podState.podStatusWhenAlarmOccurred = response.podStatusWhenAlarmOccurred
            podState.rssi = response.rssi
            store()
        }
    }

    override fun updateFromActivationTimeResponse(response: PodInfoActivationTimeResponse) {
        // The pod sends its local clock without a zone, read in the phone zone as java.util.Calendar did
        podState.podActivatedAt = CalendarTime.millis(2000 + response.year, response.month, response.day, response.hour, response.minute, 0)
        podState.alarmType = response.faultEventCode
        podState.alarmTime = response.faultTime
        store()
    }

    override fun updateFromTriggeredAlertsResponse(response: PodInfoTriggeredAlertsResponse) {
        podState.triggeredAlertTimes = response.alertActivations.filterValues { it != 0.toShort() }
        store()
    }

    override fun updateFromSetUniqueIdResponse(response: SetUniqueIdResponse) {
        podState.primePulseRate = response.primePumpRate
        podState.firstPrimeBolusVolume = response.numberOfEngagingClutchDrivePulses
        podState.secondPrimeBolusVolume = response.numberOfPrimePulses
        podState.podLifeInHours = response.podExpirationTimeInHours
        podState.firmwareVersion = SoftwareVersion(
            response.firmwareVersionMajor, response.firmwareVersionMinor, response.firmwareVersionInterim
        )
        podState.bleVersion = SoftwareVersion(
            response.bleVersionMajor, response.bleVersionMinor, response.bleVersionInterim
        )
        podState.podStatus = response.podStatus
        podState.lotNumber = response.lotNumber
        podState.podSequenceNumber = response.podSequenceNumber
        podState.lastStatusResponseReceived = nowMillis()
        store()
    }

    override fun completeBolus(startedAt: Long, requestedUnits: Double, deliveredUnits: Double, deliveredPulses: Short?) {
        lock.withLock {
            val alreadyCompleted = podState.lastBolusStartTime == startedAt && podState.lastBolusDeliveredUnits != null
            val pending = podState.pendingDoseCommand?.takeIf { it.startedAt == startedAt }
            if (!alreadyCompleted && deliveredPulses != null && pending?.isBasalCorrection != true) {
                val remainder = (deliveredPulses.toInt() - (pending?.accountedBolusPulses ?: 0)).coerceAtLeast(0)
                podState.cumulativeBolusPulsesDelivered =
                    ((podState.cumulativeBolusPulsesDelivered ?: 0) + remainder).toShort()
            }
            podState.lastBolusStartTime = startedAt
            podState.lastBolusRequestedUnits = requestedUnits
            podState.lastBolusDeliveredUnits = deliveredUnits
            if (pending != null) {
                podState.pendingDoseCommand = null
            }
            store()
        }
    }

    override fun reset() {
        val retainedControllerId = podState.controllerId
        val retainedNextPodId = podState.podId?.let(O5IdRotation::nextPodId) ?: podState.nextPodId
        podState = PodState(controllerId = retainedControllerId, nextPodId = retainedNextPodId)
        store()
    }

    private fun store() {
        try {
            val cleanPodState = podState.copy(ltk = null)
            logger.debug(LTag.PUMPCOMM, "Storing O5 Pod state: ${podStateJson.encodeToString(PodState.serializer(), cleanPodState)}")

            val serialized = podStateJson.encodeToString(PodState.serializer(), podState)
            // In one step with the check in reloadIfChangedOutside, which must not see the new text in storage
            // before it is known here as our own.
            lock.withLock {
                lastStored = serialized
                preferences.put(O5StringNonPreferenceKey.PodState, serialized)
            }
        } catch (ex: Exception) {
            logger.error(LTag.PUMPCOMM, "Failed to store O5 Pod state", ex)
        }
    }

    override fun onStop() {
        lock.withLock {
            // Not when the stored state is somebody else's by now: that one is the state to keep.
            if (_podState != null && preferences.getIfExists(O5StringNonPreferenceKey.PodState) == lastStored) store()
            _podState = null
        }
    }

    override fun reloadIfChangedOutside(): Boolean = lock.withLock {
        if (_podState == null || preferences.getIfExists(O5StringNonPreferenceKey.PodState) == lastStored) return false
        logger.info(LTag.PUMPCOMM, "O5 Pod state was written from outside, loading it again")
        _podState = null
        true
    }

    private fun load(): PodState {
        val stored = preferences.getIfExists(O5StringNonPreferenceKey.PodState)
        lastStored = stored
        if (stored != null) {
            try {
                return podStateJson.decodeFromString(PodState.serializer(), stored)
            } catch (ex: Exception) {
                logger.error(LTag.PUMPCOMM, "Failed to deserialize O5 Pod state", ex)
            }
        }
        return PodState()
    }

    /** Internal (rather than private) to allow unit testing within this module. */
    @Serializable
    internal data class PodState(
        var bluetoothConnectionState: O5PodStateManager.BluetoothConnectionState =
            O5PodStateManager.BluetoothConnectionState.DISCONNECTED,
        var connectionAttempts: Int = 0,
        var successfulConnections: Int = 0,
        var bluetoothAddress: String? = null,
        var controllerId: Long? = null,
        var podId: Long? = null,
        var nextPodId: Long? = null,
        var ltk: ByteArray? = null,
        var msgSequenceNumber: Byte = 1,
        var eapAkaSequenceNumber: Long = 0,
        var activationProgress: ActivationProgress = ActivationProgress.NOT_STARTED,
        var primePulseRate: Short? = null,
        var firstPrimeBolusVolume: Short? = null,
        var secondPrimeBolusVolume: Short? = null,
        var podLifeInHours: Short? = null,
        @Serializable(with = BasalProgramOrNull::class) var basalProgram: BasalProgram? = null,
        var timeZone: String? = null, // TimeZone ID (e.g. "Europe/Amsterdam")
        var timeZoneOffset: Int? = null,
        var timeZoneUpdated: Long? = null,
        var timeChangeInProgress: Boolean = false,
        var deliverySuspended: Boolean = false,
        var lastBolusStartTime: Long? = null,
        var lastBolusRequestedUnits: Double? = null,
        var lastBolusDeliveredUnits: Double? = null,
        var activeTempBasalStartTime: Long? = null,
        var activeTempBasalRate: Double? = null,
        var activeTempBasalDurationMinutes: Short? = null,
        @Serializable(with = PendingDoseCommandOrNull::class) var pendingDoseCommand: O5PodStateManager.PendingDoseCommand? = null,
        var podStatus: PodStatus? = null,
        var deliveryStatus: DeliveryStatus? = null,
        @Serializable(with = SoftwareVersionOrNull::class) var firmwareVersion: SoftwareVersion? = null,
        @Serializable(with = SoftwareVersionOrNull::class) var bleVersion: SoftwareVersion? = null,
        var lotNumber: Long? = null,
        var podSequenceNumber: Long? = null,
        var totalPulsesDelivered: Short? = null,
        var bolusPulsesRemaining: Short? = null,
        var reservoirPulsesRemaining: Short? = null,
        @Serializable(with = AlertSetOrNull::class) var activeAlerts: Set<AlertType>? = null,
        var minutesSinceActivation: Short? = null,
        var sequenceNumberOfLastProgrammingCommand: Short? = null,
        var lastStatusResponseReceived: Long? = null,
        var alarmType: AlarmType? = null,
        var pdmRef: String? = null,
        var alarmTime: Short? = null,
        var deliveryStoppedAt: Long? = null,
        var occlusionAlarm: Boolean? = null,
        var podStatusWhenAlarmOccurred: PodStatus? = null,
        var rssi: Short? = null,
        var podActivatedAt: Long? = null,
        @Serializable(with = TriggeredAlertTimesOrNull::class) var triggeredAlertTimes: Map<AlertType, Short>? = null,
        var suspendAlertsEnabled: Boolean = true,
        @Serializable(with = SyncedAlertSettingsOrNull::class) var syncedAlertSettings: O5PodStateManager.SyncedAlertSettings? = null,
        var basalExpected: Double? = null,
        var lastBasalCorrectionTime: Long? = null,
        var cumulativeBolusPulsesDelivered: Short? = null
    )
}

/**
 * A command that an older build saved has no `bolusCancelRequested`. It is read as null, "not known", as Gson read it: the
 * default `false` would say "not cancelled", and `isStopLastOnPod` would then not count a stop that was sent.
 */
internal object PendingDoseCommandStored : JsonTransformingSerializer<O5PodStateManager.PendingDoseCommand>(O5PodStateManager.PendingDoseCommand.serializer()) {

    override fun transformDeserialize(element: JsonElement): JsonElement =
        if (element is JsonObject && "bolusCancelRequested" !in element) JsonObject(element + ("bolusCancelRequested" to JsonNull)) else element
}

internal object PendingDoseCommandOrNull : OrNullSerializer<O5PodStateManager.PendingDoseCommand>(PendingDoseCommandStored)
internal object SyncedAlertSettingsOrNull : OrNullSerializer<O5PodStateManager.SyncedAlertSettings>(O5PodStateManager.SyncedAlertSettings.serializer())

/** A map with an alert name that this build does not know is read as no map. */
internal object TriggeredAlertTimesOrNull : OrNullSerializer<Map<AlertType, Short>>(MapSerializer(AlertType.serializer(), Short.serializer()))
