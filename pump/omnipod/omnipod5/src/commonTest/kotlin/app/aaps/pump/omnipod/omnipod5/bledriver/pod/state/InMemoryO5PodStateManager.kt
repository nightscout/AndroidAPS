package app.aaps.pump.omnipod.omnipod5.bledriver.pod.state

import app.aaps.core.data.time.CalendarTime
import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.concurrent.withLock
import app.aaps.pump.omnipod.common.bledriver.comm.pair.PairResult
import app.aaps.pump.omnipod.common.bledriver.comm.session.EapSqn
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ActivationProgress
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlarmType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BasalProgram
import app.aaps.pump.omnipod.common.bledriver.pod.definition.DeliveryStatus
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodStatus
import app.aaps.pump.omnipod.common.bledriver.pod.definition.SoftwareVersion
import app.aaps.pump.omnipod.common.bledriver.pod.definition.isFault
import app.aaps.pump.omnipod.common.bledriver.pod.response.AlarmStatusResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.DefaultStatusResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.PodInfoActivationTimeResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.PodInfoTriggeredAlertsResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.SetUniqueIdResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.VersionResponse
import app.aaps.pump.omnipod.common.bledriver.pod.state.deliveryStoppedAt
import app.aaps.pump.omnipod.common.util.PodTimeZone
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.O5IdRotation
import app.aaps.pump.omnipod.omnipod5.util.nowMillis
import kotlin.concurrent.Volatile

/**
 * A pod state in memory, for tests. The app uses [PersistedO5PodStateManager]. It is in the test sources, so the driver
 * has no test code (acceptance D3).
 */
class InMemoryO5PodStateManager : O5PodStateManager {

    @Volatile override var bluetoothConnectionState: O5PodStateManager.BluetoothConnectionState =
        O5PodStateManager.BluetoothConnectionState.DISCONNECTED

    /** One lock for the object, as its monitor was for `@Synchronized`. */
    private val lock = AapsLock()

    @Volatile override var connectionAttempts: Int = 0
    @Volatile override var successfulConnections: Int = 0

    @Volatile override var bluetoothAddress: String? = null
    @Volatile override var controllerId: Long? = null
    @Volatile override var podId: Long? = null
    @Volatile override var nextPodId: Long? = null
    @Volatile override var ltk: ByteArray? = null
    @Volatile override var msgSequenceNumber: Byte = 1

    @Volatile override var eapAkaSequenceNumber: Long = 0
    @Volatile private var pendingEapAkaSequenceNumber: Long = 0

    @Volatile override var activationProgress: ActivationProgress = ActivationProgress.NOT_STARTED
    @Volatile override var primePulseRate: Short? = null
    @Volatile override var firstPrimeBolusVolume: Short? = null
    @Volatile override var secondPrimeBolusVolume: Short? = null
    @Volatile override var podLifeInHours: Short? = null

    @Volatile override var basalProgram: BasalProgram? = null
    @Volatile override var timeZoneId: String? = null
        private set
    @Volatile override var timeZoneOffset: Int? = null
        private set
    @Volatile override var timeZoneUpdated: Long? = null
        private set
    @Volatile override var deliverySuspended: Boolean = false
    @Volatile override var lastBolusStartTime: Long? = null
    @Volatile override var lastBolusRequestedUnits: Double? = null
    @Volatile override var lastBolusDeliveredUnits: Double? = null
    @Volatile override var activeTempBasalStartTime: Long? = null
    @Volatile override var activeTempBasalRate: Double? = null
    @Volatile override var activeTempBasalDurationMinutes: Short? = null
    @Volatile override var pendingDoseCommand: O5PodStateManager.PendingDoseCommand? = null
    @Volatile override var timeChangeInProgress: Boolean = false

    override fun increaseMessageSequenceNumber() {
        msgSequenceNumber = ((msgSequenceNumber.toInt() + 1) and 0x0f).toByte()
    }

    override fun updateTimeZone() = confirmTimeZone(PodTimeZone.now())

    override fun confirmTimeZone(timeZone: PodTimeZone) {
        timeZoneOffset = timeZone.offset
        timeZoneId = timeZone.id
        timeZoneUpdated = timeZone.updatedAt
    }

    @Volatile override var podStatus: PodStatus? = null
        private set
    @Volatile override var deliveryStatus: DeliveryStatus? = null
        private set
    @Volatile override var firmwareVersion: SoftwareVersion? = null
        private set
    @Volatile override var bleVersion: SoftwareVersion? = null
        private set
    @Volatile override var lotNumber: Long? = null
        private set
    @Volatile override var podSequenceNumber: Long? = null
        private set
    @Volatile override var totalPulsesDelivered: Short? = null
        private set
    @Volatile override var bolusPulsesRemaining: Short? = null
        private set
    @Volatile override var reservoirPulsesRemaining: Short? = null
        private set
    @Volatile override var activeAlerts: Set<AlertType>? = null
        private set
    @Volatile override var minutesSinceActivation: Short? = null
        private set
    @Volatile override var sequenceNumberOfLastProgrammingCommand: Short? = null
        private set
    @Volatile override var lastStatusResponseReceived: Long? = null
        private set

    @Volatile override var alarmType: AlarmType? = null
        private set
    @Volatile override var pdmRef: String? = null
        private set
    @Volatile override var alarmTime: Short? = null
        private set
    @Volatile override var deliveryStoppedAt: Long? = null
    @Volatile override var occlusionAlarm: Boolean? = null
        private set
    @Volatile override var podStatusWhenAlarmOccurred: PodStatus? = null
        private set
    @Volatile override var rssi: Short? = null
        private set

    @Volatile override var podActivatedAt: Long? = null
        private set
    @Volatile override var triggeredAlertTimes: Map<AlertType, Short>? = null
        private set

    @Volatile override var suspendAlertsEnabled: Boolean = true
    @Volatile override var syncedAlertSettings: O5PodStateManager.SyncedAlertSettings? = null
    @Volatile override var basalExpected: Double? = null
    @Volatile override var lastBasalCorrectionTime: Long? = null
    @Volatile override var cumulativeBolusPulsesDelivered: Short? = null

    override fun increaseEapAkaSequenceNumber(): ByteArray {
        pendingEapAkaSequenceNumber = eapAkaSequenceNumber + 1
        return EapSqn(pendingEapAkaSequenceNumber).value
    }

    override fun commitEapAkaSequenceNumber() {
        eapAkaSequenceNumber = pendingEapAkaSequenceNumber
    }

    override fun updateFromPairing(controllerId: Long, podId: Long, pairResult: PairResult) {
        this.controllerId = controllerId
        this.podId = podId
        ltk = pairResult.ltk
        msgSequenceNumber = pairResult.msgSeq
    }

    override fun updateFromVersionResponse(response: VersionResponse) {
        podStatus = response.podStatus
        firmwareVersion = SoftwareVersion(response.firmwareVersionMajor, response.firmwareVersionMinor, response.firmwareVersionInterim)
        bleVersion = SoftwareVersion(response.bleVersionMajor, response.bleVersionMinor, response.bleVersionInterim)
        lotNumber = response.lotNumber
        podSequenceNumber = response.podSequenceNumber
        lastStatusResponseReceived = nowMillis()
    }

    override fun updateFromDefaultStatusResponse(response: DefaultStatusResponse) {
        lock.withLock {
            val previousUpdate = lastStatusResponseReceived
            val now = nowMillis()
            totalPulsesDelivered = response.totalPulsesDelivered
            updatePendingBolus(response.sequenceNumberOfLastProgrammingCommand, response.deliveryStatus, response.bolusPulsesRemaining)
            basalExpected = nextBasalExpected(previousUpdate, now)
            podStatus = response.podStatus
            deliveryStatus = response.deliveryStatus
            bolusPulsesRemaining = response.bolusPulsesRemaining
            if (response.reservoirPulsesRemaining < 1023) {
                reservoirPulsesRemaining = response.reservoirPulsesRemaining
            }
            activeAlerts = response.activeAlerts
            minutesSinceActivation = response.minutesSinceActivation
            sequenceNumberOfLastProgrammingCommand = response.sequenceNumberOfLastProgrammingCommand
            lastStatusResponseReceived = now
        }
    }

    override fun updateFromAlarmStatusResponse(response: AlarmStatusResponse) {
        lock.withLock {
            if (!alarmType.isFault()) deliveryStoppedAt = response.deliveryStoppedAt(lastStatusResponseReceived, nowMillis())
            podStatus = response.podStatus
            deliveryStatus = response.deliveryStatus
            totalPulsesDelivered = response.totalPulsesDelivered
            bolusPulsesRemaining = response.bolusPulsesRemaining
            if (response.reservoirPulsesRemaining < 1023) {
                reservoirPulsesRemaining = response.reservoirPulsesRemaining
            }
            activeAlerts = response.activeAlerts
            minutesSinceActivation = response.minutesSinceActivation
            sequenceNumberOfLastProgrammingCommand = response.sequenceNumberOfLastProgrammingCommand
            updatePendingBolus(response.sequenceNumberOfLastProgrammingCommand, response.deliveryStatus, response.bolusPulsesRemaining)
            alarmType = response.alarmType
            alarmTime = response.alarmTime
            // Later responses can change the diagnostic snapshot used in the reference.
            if (pdmRef == null) pdmRef = response.pdmRef
            occlusionAlarm = response.occlusionAlarm
            podStatusWhenAlarmOccurred = response.podStatusWhenAlarmOccurred
            rssi = response.rssi
            lastStatusResponseReceived = nowMillis()
        }
    }

    private fun updatePendingBolus(sequence: Short, status: DeliveryStatus, remaining: Short) {
        val pending = pendingDoseCommand ?: return
        val updated = pending.withPodProgress(sequence, status, remaining)
        val delta = updated.accountedBolusPulses - pending.accountedBolusPulses
        if (delta > 0) cumulativeBolusPulsesDelivered = ((cumulativeBolusPulsesDelivered ?: 0) + delta).toShort()
        pendingDoseCommand = updated
    }

    override fun updateFromActivationTimeResponse(response: PodInfoActivationTimeResponse) {
        podActivatedAt = CalendarTime.millis(2000 + response.year, response.month, response.day, response.hour, response.minute, 0)
        alarmType = response.faultEventCode
        alarmTime = response.faultTime
    }

    override fun updateFromTriggeredAlertsResponse(response: PodInfoTriggeredAlertsResponse) {
        triggeredAlertTimes = response.alertActivations.filterValues { it != 0.toShort() }
    }

    override fun updateFromSetUniqueIdResponse(response: SetUniqueIdResponse) {
        primePulseRate = response.primePumpRate
        firstPrimeBolusVolume = response.numberOfEngagingClutchDrivePulses
        secondPrimeBolusVolume = response.numberOfPrimePulses
        podLifeInHours = response.podExpirationTimeInHours
        firmwareVersion = SoftwareVersion(response.firmwareVersionMajor, response.firmwareVersionMinor, response.firmwareVersionInterim)
        bleVersion = SoftwareVersion(response.bleVersionMajor, response.bleVersionMinor, response.bleVersionInterim)
        podStatus = response.podStatus
        lotNumber = response.lotNumber
        podSequenceNumber = response.podSequenceNumber
        lastStatusResponseReceived = nowMillis()
    }

    override fun completeBolus(startedAt: Long, requestedUnits: Double, deliveredUnits: Double, deliveredPulses: Short?) {
        lock.withLock {
            val alreadyCompleted = lastBolusStartTime == startedAt && lastBolusDeliveredUnits != null
            val pending = pendingDoseCommand?.takeIf { it.startedAt == startedAt }
            if (!alreadyCompleted && deliveredPulses != null && pending?.isBasalCorrection != true) {
                val remainder = (deliveredPulses.toInt() - (pending?.accountedBolusPulses ?: 0)).coerceAtLeast(0)
                cumulativeBolusPulsesDelivered = ((cumulativeBolusPulsesDelivered ?: 0) + remainder).toShort()
            }
            lastBolusStartTime = startedAt
            lastBolusRequestedUnits = requestedUnits
            lastBolusDeliveredUnits = deliveredUnits
            if (pendingDoseCommand?.startedAt == startedAt) {
                pendingDoseCommand = null
            }
        }
    }

    override fun reset() {
        val retainedControllerId = controllerId
        val retainedNextPodId = podId?.let(O5IdRotation::nextPodId) ?: nextPodId
        bluetoothConnectionState = O5PodStateManager.BluetoothConnectionState.DISCONNECTED
        connectionAttempts = 0
        successfulConnections = 0
        bluetoothAddress = null
        controllerId = retainedControllerId
        podId = null
        nextPodId = retainedNextPodId
        ltk = null
        msgSequenceNumber = 1
        eapAkaSequenceNumber = 0
        pendingEapAkaSequenceNumber = 0
        activationProgress = ActivationProgress.NOT_STARTED
        primePulseRate = null
        firstPrimeBolusVolume = null
        secondPrimeBolusVolume = null
        podLifeInHours = null
        basalProgram = null
        timeZoneId = null
        timeZoneOffset = null
        timeZoneUpdated = null
        timeChangeInProgress = false
        deliverySuspended = false
        lastBolusStartTime = null
        lastBolusRequestedUnits = null
        lastBolusDeliveredUnits = null
        activeTempBasalStartTime = null
        activeTempBasalRate = null
        activeTempBasalDurationMinutes = null
        pendingDoseCommand = null
        podStatus = null
        deliveryStatus = null
        firmwareVersion = null
        bleVersion = null
        lotNumber = null
        podSequenceNumber = null
        totalPulsesDelivered = null
        bolusPulsesRemaining = null
        reservoirPulsesRemaining = null
        activeAlerts = null
        minutesSinceActivation = null
        sequenceNumberOfLastProgrammingCommand = null
        lastStatusResponseReceived = null
        alarmType = null
        pdmRef = null
        alarmTime = null
        deliveryStoppedAt = null
        occlusionAlarm = null
        podStatusWhenAlarmOccurred = null
        rssi = null
        podActivatedAt = null
        triggeredAlertTimes = null
        suspendAlertsEnabled = true
        syncedAlertSettings = null
        basalExpected = null
        lastBasalCorrectionTime = null
        cumulativeBolusPulsesDelivered = null
    }
}
