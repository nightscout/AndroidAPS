package app.aaps.pump.omnipod.common.bledriver.pod.state

import app.aaps.pump.omnipod.common.bledriver.comm.Id
import app.aaps.pump.omnipod.common.bledriver.comm.pair.PairResult
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ActivationProgress
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlarmType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BasalProgram
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BolusType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.DeliveryStatus
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodStatus
import app.aaps.pump.omnipod.common.bledriver.pod.definition.SoftwareVersion
import app.aaps.pump.omnipod.common.bledriver.pod.response.AlarmStatusResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.DefaultStatusResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.SetUniqueIdResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.VersionResponse
import app.aaps.pump.omnipod.common.util.PodTimeZone
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlin.time.Duration

sealed class CommandConfirmationFromState
object CommandSendingFailure : CommandConfirmationFromState()
object CommandSendingNotConfirmed : CommandConfirmationFromState()
object CommandConfirmationDenied : CommandConfirmationFromState()
object CommandConfirmationSuccess : CommandConfirmationFromState()
object NoActiveCommand : CommandConfirmationFromState()

interface OmnipodDashPodStateManager {

    var activationProgress: ActivationProgress
    val isUniqueIdSet: Boolean
    val isActivationCompleted: Boolean
    val isSuspended: Boolean
    val isPodRunning: Boolean
    val isPodKaput: Boolean

    /**
     * The pod stopped with a fault and started its counters again. It then reports 0 pulses, and a pod that was activated
     * has counted its priming, so it cannot report 0 in another way. Seen on a real pod: nightscout/Trio#1259.
     *
     * The sequence number of the last programming command and the bolus pulses that are left say nothing any more. For a
     * bolus that is not settled, AAPS counts the whole amount: insulin that was given and is not counted is the worse
     * mistake.
     */
    val countersReset: Boolean
    var bluetoothConnectionState: BluetoothConnectionState
    var connectionAttempts: Int
    var successfulConnections: Int
    val successfulConnectionAttemptsAfterRetries: Int
    val failedConnectionsAfterRetries: Int

    val timeZoneId: String?
    val timeZoneOffset: Int?
    val timeZoneUpdated: Long?
    var timeChangeInProgress: Boolean
    val sameTimeZone: Boolean // The TimeZone is the same on the phone and on the pod
    val lastUpdatedSystem: Long // System.currentTimeMillis()
    val lastStatusResponseReceived: Long

    /** The pod's clock now, in ms since 1970: its time at the last answer and the time since then. */
    val time: Long?

    /** How much the pod's clock is ahead of the phone's; negative when it is behind. */
    val timeDrift: Duration?

    /** When the pod expires, in ms since 1970. */
    val expiry: Long?

    val messageSequenceNumber: Short
    val sequenceNumberOfLastProgrammingCommand: Short?
    val activationTime: Long?
    var uniqueId: Long? // TODO make Int
    var bluetoothAddress: String?

    /** The same pod has another address on this phone. [bluetoothAddress] itself can be set only once for a pod. */
    fun replaceBluetoothAddress(address: String)
    var ltk: ByteArray?
    var eapAkaSequenceNumber: Long

    val bluetoothVersion: SoftwareVersion?
    val firmwareVersion: SoftwareVersion?
    val lotNumber: Long?
    val podSequenceNumber: Long?
    val pulseRate: Short?
    val primePulseRate: Short?
    val podLifeInHours: Short?
    val firstPrimeBolusVolume: Short?
    val secondPrimeBolusVolume: Short?

    val pulsesDelivered: Short?
    val pulsesRemaining: Short?
    val podStatus: PodStatus?
    val deliveryStatus: DeliveryStatus?
    val minutesSinceActivation: Short?
    val activeAlerts: Set<AlertType>?
    val alarmType: AlarmType?
    val pdmRef: String? // PDM-style "Ref: TT-VVVHH-IIIRR-FFF" fault reference, captured at the time the fault occurred

    /**
     * When a pod with a fault stopped its delivery, on the phone clock, see [AlarmStatusResponse.deliveryStoppedAt]. It is
     * set once, by the answer that reports the fault. It is null again when AAPS has the "no delivery" record: a record
     * that is written again later, for example after another pump was used, must not start in the past.
     */
    var deliveryStoppedAt: Long?

    var tempBasal: TempBasal?
    val tempBasalActive: Boolean
    var basalProgram: BasalProgram?
    val activeCommand: ActiveCommand?
    val lastBolus: LastBolus?
    var suspendAlertsEnabled: Boolean

    /** Counts the current expected rate up to [now] before changing it. */
    fun updateBasalExpected(now: Long)

    fun increaseMessageSequenceNumber()
    fun increaseEapAkaSequenceNumber(): ByteArray
    fun commitEapAkaSequenceNumber()
    fun updateFromDefaultStatusResponse(response: DefaultStatusResponse)
    fun updateFromVersionResponse(response: VersionResponse)
    fun updateFromSetUniqueIdResponse(response: SetUniqueIdResponse)
    fun updateFromAlarmStatusResponse(response: AlarmStatusResponse)
    fun updateFromPairing(uniqueId: Id, pairResult: PairResult)
    fun reset()
    fun connectionSuccessRatio(): Float
    fun incrementSuccessfulConnectionAttemptsAfterRetries()
    fun incrementFailedConnectionsAfterRetries()
    fun updateTimeZone()
    fun confirmTimeZone(timeZone: PodTimeZone)
    fun recordBasalProgramTimeZone(timeZone: PodTimeZone)

    /**
     * Makes the command that is sent now the active command, which waits for the pod's confirmation.
     *
     * @throws IllegalStateException when the last command is not confirmed yet
     */
    fun createActiveCommand(
        historyId: Long,
        basalProgram: BasalProgram? = null,
        tempBasal: TempBasal? = null,
        requestedBolus: Double? = null
    ): ActiveCommand

    /**
     * Reads the confirmation of the active command from the pod's last answer. When the answer says how it went, the
     * command is not active any more.
     *
     * @return the confirmation, or null when it is not known yet or when there is no active command
     * @throws Throwable the error of the send, when the command could not be sent
     */
    fun updateActiveCommand(): CommandConfirmed?

    /** @throws IllegalStateException when the last command is not confirmed yet */
    fun requireNoActiveCommand()
    fun getCommandConfirmationFromState(): CommandConfirmationFromState

    fun createLastBolus(requestedUnits: Double, historyId: Long, bolusType: BolusType)
    fun markLastBolusComplete(): LastBolus?
    fun onStart()

    /**
     * Stores the state and drops the copy in memory. The next read loads the stored state again, as a start of the
     * app does.
     */
    fun onStop()

    /**
     * Loads the stored state again when something else wrote it, as a settings import does.
     *
     * @return true when the state in memory was dropped, so the pod can be another one now
     */
    fun reloadIfChangedOutside(): Boolean

    /*
    This is called only:. It overwrites activationStatus
       - when activation was interrupted(application crash, killed, etc)
       - after getPodStatus was successful(we have an up-to-date podStatus)
     */
    fun recoverActivationFromPodStatus(): String?
    fun sameAlertSettings(
        expirationReminderEnabled: Boolean,
        expirationReminderHours: Int,
        expirationAlarmEnabled: Boolean,
        expirationAlarmHours: Int,
        lowReservoirAlertEnabled: Boolean,
        lowReservoirAlertUnits: Int
    ): Boolean

    fun updateExpirationAlertSettings(
        expirationReminderEnabled: Boolean,
        expirationReminderHours: Int,
        expirationAlarmEnabled: Boolean,
        expirationAlarmHours: Int
    )

    fun updateLowReservoirAlertSettings(lowReservoirAlertEnabled: Boolean, lowReservoirAlertUnits: Int)

    /**
     * The basal the pod gave minus the basal it should have given, in units. Below 0 the pod is behind, and a basal
     * correction can make that up (see [needsBasalCorrection]).
     */
    val basalDrift: Double
    var lastBasalCorrectionTime: Long?
    fun needsBasalCorrection(): Boolean

    @Serializable
    data class ActiveCommand(
        val sequence: Short,
        val createdRealtime: Long,
        var sentRealtime: Long = 0,
        val historyId: Long,
        // Runtime-only: set on a failed send and read back immediately from the in-memory command in the
        // confirm path; never restored from persistence. @Transient keeps it out of the saved JSON: a
        // Throwable cannot be stored.
        @Transient var sendError: Throwable? = null,
        var basalProgram: BasalProgram?,
        val tempBasal: TempBasal?,
        val requestedBolus: Double?,
        var basalTimeZone: PodTimeZone? = null,
        /**
         * True when the answer to this command was the fault of the pod: the pod did not take the command. Else null, which
         * is not stored. See [countersReset].
         */
        var answeredWithFault: Boolean? = null
    )

    // TODO: set created to "now" on boot
    @Serializable
    data class TempBasal(val startTime: Long, val rate: Double, val durationInMinutes: Short)

    @Serializable
    data class LastBolus(
        val startTime: Long,
        val requestedUnits: Double,
        var bolusUnitsRemaining: Double,
        var deliveryComplete: Boolean,
        val historyId: Long,
        val bolusType: BolusType
    ) {

        fun deliveredUnits(): Double? {
            return if (deliveryComplete) {
                requestedUnits - bolusUnitsRemaining
            } else {
                null
            }
        }
    }

    enum class BluetoothConnectionState {
        CONNECTING, CONNECTED, DISCONNECTED
    }
}
