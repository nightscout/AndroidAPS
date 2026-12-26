package app.aaps.pump.omnipod.omnipod5

import app.aaps.core.data.model.TE
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.omnipod.common.OmnipodCommonStrings
import app.aaps.pump.omnipod.common.bledriver.comm.PodEventSink
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.session.BleConnection
import app.aaps.pump.omnipod.common.bledriver.comm.session.ConnectionWaitCondition
import app.aaps.pump.omnipod.common.bledriver.pod.command.GetStatusCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.GetVersionCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.ProgramAlertsCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.ProgramBasalCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.ProgramBolusCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.SetUniqueIdCommand
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ActivationProgress
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertConfiguration
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertTrigger
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BeepRepetitionType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BeepType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodConstants
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodStatus
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ProgramReminder
import app.aaps.pump.omnipod.common.bledriver.pod.response.DefaultStatusResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.ResponseType
import app.aaps.pump.omnipod.common.bledriver.pod.response.SetUniqueIdResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.VersionResponse
import app.aaps.pump.omnipod.common.definition.OmnipodCommandType
import app.aaps.pump.omnipod.common.keys.OmnipodBooleanPreferenceKey
import app.aaps.pump.omnipod.common.keys.OmnipodIntPreferenceKey
import app.aaps.pump.omnipod.common.ui.activationErrorText
import app.aaps.pump.omnipod.common.util.mapProfileToBasalProgram
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.O5BleManager
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.runPodOperation
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.definition.O5_FIXED_NONCE
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.state.O5PodStateManager
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.util.buildO5ExpirationAlerts
import app.aaps.pump.omnipod.omnipod5.history.O5History
import app.aaps.pump.omnipod.omnipod5.util.I8n
import app.aaps.pump.omnipod.omnipod5.util.nowMillis
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * The activation of a new pod: pairing and priming, then the basal program and the cannula. [O5PumpPlugin] runs the
 * two parts as commands of the queue, so the wizard does not talk to the pod.
 *
 * The order of the commands is the one of `OmnipodDashManagerImpl.activatePodPart1` and `activatePodPart2`. O5 has
 * no manager layer like Dash, so the commands go to [O5BleManager] one after the other.
 *
 * Every step is guarded on [O5PodStateManager.activationProgress]. A part that failed can be run again and does not
 * send the commands the pod already took.
 */
internal class O5PodActivation(
    private val bleManager: O5BleManager,
    private val podStateManager: O5PodStateManager,
    private val preferences: Preferences,
    private val rh: TextResolver,
    private val history: O5History,
    private val pumpSync: PumpSync,
    private val notificationManager: NotificationManager,
    private val pumpEnactResultProvider: () -> PumpEnactResult,
    private val aapsLogger: AAPSLogger,
    private val clock: O5Clock
) {

    private fun requirePodId(): Int =
        podStateManager.podId?.toInt() ?: throw IllegalStateException("O5 pod not paired")

    private fun nextSeq(): Short = podStateManager.msgSequenceNumber.toShort()

    /**
     * Runs one step on the pod link to its end, on this thread. As with the Rx `await()` before, a cancel of the caller
     * shows only after the step.
     */
    private suspend fun podStep(operation: (PodEventSink) -> Unit) {
        runPodOperation(operation = operation)
        currentCoroutineContext().ensureActive()
    }

    private suspend fun connect() =
        podStep { bleManager.connect(ConnectionWaitCondition(timeoutMs = BleConnection.DEFAULT_CONNECT_TIMEOUT_MS), it) }

    /** The first part: pair the pod and prime it. */
    suspend fun initializePod(): PumpEnactResult {
        bleManager.isActivationRunning = true
        return try {
            // A pairing with nothing else sent to the pod yet is thrown away and made again. On a real pod
            // (2026-11-16) a pairing ended as done, but its key never gave a session, not in this try and not in a
            // later one. Only "Discard Pod" by hand and a new pairing helped, and the same pod then paired well.
            if (podStateManager.ltk != null && podStateManager.activationProgress == ActivationProgress.NOT_STARTED) {
                aapsLogger.info(LTag.PUMP, "O5 pod is paired but took no command yet - pairing it again")
                bleManager.closeLink()
                podStateManager.reset()
            }
            if (podStateManager.ltk == null) {
                podStep { bleManager.pairNewPod(it) }
            }

            if (podStateManager.activationProgress.isBefore(ActivationProgress.GOT_POD_VERSION)) {
                val cmd = GetVersionCommand.Builder()
                    .setUniqueId(GetVersionCommand.DEFAULT_UNIQUE_ID)
                    .setSequenceNumber(nextSeq())
                    .build()
                podStep { bleManager.sendCommand(cmd, VersionResponse::class, it) }
                ensureActivationTimeNotExceeded()
                podStateManager.activationProgress = ActivationProgress.GOT_POD_VERSION
            }

            if (podStateManager.activationProgress.isBefore(ActivationProgress.AID_SETUP)) {
                podStep { bleManager.sendAidSetupCommands() }
                podStateManager.activationProgress = ActivationProgress.AID_SETUP
            }

            if (podStateManager.activationProgress.isBefore(ActivationProgress.SET_UNIQUE_ID)) {
                val cmd = SetUniqueIdCommand.Builder()
                    .setUniqueId(requirePodId())
                    .setSequenceNumber(nextSeq())
                    .setLotNumber(requireNotNull(podStateManager.lotNumber) { "Missing lotNumber" }.toInt())
                    .setPodSequenceNumber(requireNotNull(podStateManager.podSequenceNumber) { "Missing podSequenceNumber" }.toInt())
                    .setInitializationTime(nowMillis())
                    .build()
                podStep { bleManager.sendCommand(cmd, SetUniqueIdResponse::class, it) }
                ensureActivationTimeNotExceeded()
                podStateManager.activationProgress = ActivationProgress.SET_UNIQUE_ID
            }

            if (podStateManager.activationProgress.isBefore(ActivationProgress.PROGRAMMED_LOW_RESERVOIR_ALERTS)) {
                if (preferences.get(OmnipodBooleanPreferenceKey.LowReservoirAlert)) {
                    val lowReservoirAlertUnits = preferences.get(OmnipodIntPreferenceKey.LowReservoirAlertUnits)
                    val cmd = ProgramAlertsCommand.Builder()
                        .setUniqueId(requirePodId())
                        .setSequenceNumber(nextSeq())
                        .setNonce(O5_FIXED_NONCE)
                        .setAlertConfigurations(
                            listOf(
                                AlertConfiguration(
                                    AlertType.LOW_RESERVOIR, enabled = true, durationInMinutes = 0, autoOff = false,
                                    AlertTrigger.ReservoirVolumeTrigger((lowReservoirAlertUnits * 10).toShort()),
                                    BeepType.FOUR_TIMES_BIP_BEEP, BeepRepetitionType.XXX
                                )
                            )
                        )
                        .build()
                    podStep { bleManager.sendCommand(cmd, DefaultStatusResponse::class, it) }
                    ensureActivationTimeNotExceeded()
                }
                podStateManager.activationProgress = ActivationProgress.PROGRAMMED_LOW_RESERVOIR_ALERTS
            }

            if (podStateManager.activationProgress.isBefore(ActivationProgress.REPROGRAMMED_LUMP_OF_COAL_ALERT)) {
                val cmd = ProgramAlertsCommand.Builder()
                    .setUniqueId(requirePodId())
                    .setSequenceNumber(nextSeq())
                    .setNonce(O5_FIXED_NONCE)
                    .setAlertConfigurations(
                        listOf(
                            AlertConfiguration(
                                AlertType.EXPIRATION, enabled = true, durationInMinutes = 55, autoOff = false,
                                AlertTrigger.TimerTrigger(5), BeepType.FOUR_TIMES_BIP_BEEP, BeepRepetitionType.XXX5
                            )
                        )
                    )
                    .build()
                podStep { bleManager.sendCommand(cmd, DefaultStatusResponse::class, it) }
                ensureActivationTimeNotExceeded()
                podStateManager.activationProgress = ActivationProgress.REPROGRAMMED_LUMP_OF_COAL_ALERT
            }

            if (podStateManager.activationProgress.isBefore(ActivationProgress.PRIMING)) {
                connect()
                val firstPrimeBolusVolume = requireNotNull(podStateManager.firstPrimeBolusVolume) { "Missing firstPrimeBolusVolume" }
                val primePulseRate = requireNotNull(podStateManager.primePulseRate) { "Missing primePulseRate" }
                val cmd = ProgramBolusCommand.Builder()
                    .setUniqueId(requirePodId())
                    .setSequenceNumber(nextSeq())
                    .setNonce(O5_FIXED_NONCE)
                    .setNumberOfUnits(firstPrimeBolusVolume * PodConstants.POD_PULSE_BOLUS_UNITS)
                    .setDelayBetweenPulsesInEighthSeconds(primePulseRate.toByte())
                    .setProgramReminder(ProgramReminder(atStart = false, atEnd = false, atInterval = 0))
                    .setO5BolusInfo(mealUnits = 0.0, correctionUnits = 0.0)
                    .build()
                podStep { bleManager.sendCommand(cmd, DefaultStatusResponse::class, it) }
                ensureActivationTimeNotExceeded()
                podStateManager.activationProgress = ActivationProgress.PRIMING
            }

            if (podStateManager.activationProgress == ActivationProgress.PRIMING) {
                val pulses = podStateManager.firstPrimeBolusVolume ?: 0
                val pulseRateEighthSeconds = podStateManager.primePulseRate ?: 8
                clock.sleep(pulses.toLong() * pulseRateEighthSeconds.toLong() * 1000 / 8)
            }

            if (podStateManager.activationProgress.isBefore(ActivationProgress.PRIME_COMPLETED)) {
                connect()
                val cmd = GetStatusCommand.Builder()
                    .setUniqueId(requirePodId())
                    .setSequenceNumber(nextSeq())
                    .setStatusResponseType(ResponseType.StatusResponseType.DEFAULT_STATUS_RESPONSE)
                    .build()
                podStep { bleManager.sendCommand(cmd, DefaultStatusResponse::class, it) }
                ensureActivationTimeNotExceeded()
                check(podStateManager.podStatus == PodStatus.CLUTCH_DRIVE_ENGAGED) {
                    "Unexpected Pod status: got ${podStateManager.podStatus}, expected CLUTCH_DRIVE_ENGAGED"
                }
                podStateManager.activationProgress = ActivationProgress.PRIME_COMPLETED
            }

            podStateManager.activationProgress = ActivationProgress.PHASE_1_COMPLETED
            history.recordSuccess(OmnipodCommandType.INITIALIZE_POD)
            pumpEnactResultProvider().success(true).enacted(true)
        } catch (throwable: Exception) {
            aapsLogger.error(LTag.PUMP, "Error in O5 Pod activation part 1", throwable)
            pumpEnactResultProvider().success(false).enacted(false).comment(activationStepErrorText(throwable))
        } finally {
            bleManager.isActivationRunning = false
        }
    }

    /** The second part: set the basal program and insert the cannula. When it is done the pod is the pump AAPS counts from. */
    suspend fun insertCannula(): PumpEnactResult {
        bleManager.isActivationRunning = true
        return try {
            if (podStateManager.activationProgress.isBefore(ActivationProgress.PROGRAMMED_BASAL)) {
                val profile = pumpSync.expectedPumpState().profile ?: throw IllegalStateException("No profile set")
                val basalProgram = mapProfileToBasalProgram(profile, PumpType.OMNIPOD_5)
                val basalBeeps = preferences.get(OmnipodBooleanPreferenceKey.BasalBeepsEnabled)
                val cmd = ProgramBasalCommand.Builder()
                    .setUniqueId(requirePodId())
                    .setSequenceNumber(nextSeq())
                    .setNonce(O5_FIXED_NONCE)
                    .setBasalProgram(basalProgram)
                    .setProgramReminder(ProgramReminder(atStart = basalBeeps, atEnd = false, atInterval = 0))
                    .setCurrentTime(nowMillis())
                    .build()
                podStep { bleManager.sendCommand(cmd, DefaultStatusResponse::class, it) }
                // Stored at once, with the step. A later part of this step can fail, and the profile can change before
                // the retry. The retry does not send the program again, so the program of the new profile is not the
                // one on the pod. When they differ, the profile is written again after the activation.
                podStateManager.basalProgram = basalProgram
                podStateManager.updateTimeZone()
                ensureActivationTimeNotExceeded()
                podStateManager.activationProgress = ActivationProgress.PROGRAMMED_BASAL
            }

            if (podStateManager.activationProgress.isBefore(ActivationProgress.UPDATED_EXPIRATION_ALERTS)) {
                val cmd = ProgramAlertsCommand.Builder()
                    .setUniqueId(requirePodId())
                    .setSequenceNumber(nextSeq())
                    .setNonce(O5_FIXED_NONCE)
                    .setMultiCommandFlag(true)
                    .setAlertConfigurations(buildO5ExpirationAlerts(podStateManager, preferences, aapsLogger))
                    .build()
                podStep { bleManager.sendCommand(cmd, DefaultStatusResponse::class, it) }
                ensureActivationTimeNotExceeded()
                podStateManager.activationProgress = ActivationProgress.UPDATED_EXPIRATION_ALERTS
            }

            if (podStateManager.activationProgress.isBefore(ActivationProgress.INSERTING_CANNULA)) {
                connect()
                val secondPrimeBolusVolume = requireNotNull(podStateManager.secondPrimeBolusVolume) { "Missing secondPrimeBolusVolume" }
                val primePulseRate = requireNotNull(podStateManager.primePulseRate) { "Missing primePulseRate" }
                val cmd = ProgramBolusCommand.Builder()
                    .setUniqueId(requirePodId())
                    .setSequenceNumber(nextSeq())
                    .setNonce(O5_FIXED_NONCE)
                    .setNumberOfUnits(secondPrimeBolusVolume * PodConstants.POD_PULSE_BOLUS_UNITS)
                    .setDelayBetweenPulsesInEighthSeconds(primePulseRate.toByte())
                    .setProgramReminder(ProgramReminder(atStart = false, atEnd = false, atInterval = 0))
                    .setO5BolusInfo(mealUnits = 0.0, correctionUnits = 0.0)
                    .build()
                podStep { bleManager.sendCommand(cmd, DefaultStatusResponse::class, it) }
                ensureActivationTimeNotExceeded()
                podStateManager.activationProgress = ActivationProgress.INSERTING_CANNULA
            }

            if (podStateManager.activationProgress == ActivationProgress.INSERTING_CANNULA) {
                val pulses = podStateManager.secondPrimeBolusVolume ?: 0
                val pulseRateEighthSeconds = podStateManager.primePulseRate ?: 8
                clock.sleep(pulses.toLong() * pulseRateEighthSeconds.toLong() * 1000 / 8)
            }

            if (podStateManager.activationProgress.isBefore(ActivationProgress.CANNULA_INSERTED)) {
                connect()
                val cmd = GetStatusCommand.Builder()
                    .setUniqueId(requirePodId())
                    .setSequenceNumber(nextSeq())
                    .setStatusResponseType(ResponseType.StatusResponseType.DEFAULT_STATUS_RESPONSE)
                    .build()
                podStep { bleManager.sendCommand(cmd, DefaultStatusResponse::class, it) }
                ensureActivationTimeNotExceeded()
                check(podStateManager.podStatus == PodStatus.RUNNING_ABOVE_MIN_VOLUME) {
                    "Unexpected Pod status: got ${podStateManager.podStatus}, expected RUNNING_ABOVE_MIN_VOLUME"
                }
                podStateManager.activationProgress = ActivationProgress.CANNULA_INSERTED
            }

            // Also ends the zero "no delivery" temp basal that O5PumpPlugin records while no pod
            // is running (connectNewPump defaults to endRunning = true, and stops it under the
            // serial it was recorded with).
            pumpSync.connectNewPump()
            val serial = podStateManager.podId?.toString() ?: "n/a"
            pumpSync.insertTherapyEventIfNewWithTimestamp(
                timestamp = nowMillis(), type = TE.Type.CANNULA_CHANGE, pumpType = PumpType.OMNIPOD_5, pumpSerial = serial
            )
            pumpSync.insertTherapyEventIfNewWithTimestamp(
                timestamp = nowMillis(), type = TE.Type.INSULIN_CHANGE, pumpType = PumpType.OMNIPOD_5, pumpSerial = serial
            )
            notificationManager.dismiss(NotificationId.OMNIPOD_POD_NOT_ATTACHED)
            // The pod runs its basal program. The 0 U/h of the time before it can be in the pod state as well, for up to
            // the life of a pod, and then no basal is expected from this pod and no correction is given.
            podStateManager.activeTempBasalStartTime = null
            podStateManager.activeTempBasalRate = null
            podStateManager.activeTempBasalDurationMinutes = null
            podStateManager.activationProgress = ActivationProgress.COMPLETED
            podStateManager.cumulativeBolusPulsesDelivered = podStateManager.totalPulsesDelivered ?: 0
            history.recordSuccess(OmnipodCommandType.INSERT_CANNULA)
            pumpEnactResultProvider().success(true).enacted(true)
        } catch (throwable: Exception) {
            aapsLogger.error(LTag.PUMP, "Error in O5 Pod activation part 2", throwable)
            pumpEnactResultProvider().success(false).enacted(false).comment(activationStepErrorText(throwable))
        } finally {
            bleManager.isActivationRunning = false
        }
    }

    /** The error of a failed activation step for the user: the fault of the pod when it has one. */
    private fun activationStepErrorText(throwable: Throwable): String =
        activationErrorText(rh, podStateManager.alarmType, podStateManager.podStatus) { I8n.textFromException(throwable, rh) }

    private fun ensureActivationTimeNotExceeded() {
        if (podStateManager.isPodActivationTimeExceeded) {
            throw IllegalStateException(rh.gs(OmnipodCommonStrings.omnipod_common_error_pod_fault_activation_time_exceeded))
        }
    }
}
