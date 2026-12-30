package app.aaps.pump.omnipod.dash.driver

import app.aaps.core.interfaces.concurrent.aapsIoDispatcher
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.utils.Round
import app.aaps.pump.omnipod.common.bledriver.comm.DashBleOperations
import app.aaps.pump.omnipod.common.bledriver.comm.PodEventSink
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.FailedToConnectException
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.session.BleConnection
import app.aaps.pump.omnipod.common.bledriver.comm.podEventFlow
import app.aaps.pump.omnipod.common.bledriver.comm.session.ConnectionWaitCondition
import app.aaps.pump.omnipod.common.bledriver.comm.session.StopConnecting
import app.aaps.pump.omnipod.common.bledriver.event.PodEvent
import app.aaps.pump.omnipod.common.bledriver.pod.command.DeactivateCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.GetStatusCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.GetVersionCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.GetVersionCommand.Companion.DEFAULT_UNIQUE_ID
import app.aaps.pump.omnipod.common.bledriver.pod.command.ProgramAlertsCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.ProgramBasalCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.ProgramBeepsCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.ProgramBolusCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.ProgramTempBasalCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.SetUniqueIdCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.SilenceAlertsCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.StopDeliveryCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.SuspendDeliveryCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.base.Command
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ActivationProgress
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertConfiguration
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertTrigger
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BasalProgram
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BeepRepetitionType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BeepType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodConstants.Companion.MAX_POD_LIFETIME
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodConstants.Companion.POD_EXPIRATION_ALERT_HOURS_REMAINING_DEFAULT
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodConstants.Companion.POD_EXPIRATION_IMMINENT_ALERT_HOURS_REMAINING
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodConstants.Companion.POD_PULSE_BOLUS_UNITS
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodStatus
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ProgramReminder
import app.aaps.pump.omnipod.common.bledriver.pod.response.AlarmStatusResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.DefaultStatusResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.Response
import app.aaps.pump.omnipod.common.bledriver.pod.response.ResponseType
import app.aaps.pump.omnipod.common.bledriver.pod.response.SetUniqueIdResponse
import app.aaps.pump.omnipod.common.bledriver.pod.response.VersionResponse
import app.aaps.pump.omnipod.common.bledriver.pod.state.OmnipodDashPodStateManager
import app.aaps.pump.omnipod.common.util.PodTimeZone
import app.aaps.pump.omnipod.common.util.elapsedRealtimeMillis
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.retry
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.reflect.KClass
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalAtomicApi::class)
@ContributesBinding(AppScope::class, binding = binding<OmnipodDashManager>())
@SingleIn(AppScope::class)
@Inject
class OmnipodDashManagerImpl(
    private val logger: AAPSLogger,
    private val podStateManager: OmnipodDashPodStateManager,
    private val bleManager: DashBleOperations
) : OmnipodDashManager {

    companion object {

        const val NONCE = 1229869870 // The Omnipod Dash seems to use a fixed nonce
    }

    /** Where the operations run. A test can set another dispatcher. */
    internal var dispatcher: CoroutineDispatcher = aapsIoDispatcher

    /** The waits of the activation for the priming and for the cannula. A test can wait by its own clock. */
    internal var wait: suspend (Duration) -> Unit = { delay(it) }

    private val activationRunning = AtomicBoolean(false)

    override val isActivationRunning: Boolean
        get() = activationRunning.load()

    private val observePodReadyForActivationPart1: Flow<PodEvent>
        get() = defer {
            if (podStateManager.activationProgress.isBefore(ActivationProgress.PHASE_1_COMPLETED)) {
                emptyFlow()
            } else {
                // TODO introduce specialized Exception
                throw IllegalStateException("Pod is in an incorrect state")
            }
        }

    private val observePodReadyForActivationPart2: Flow<PodEvent>
        get() = defer {
            if (podStateManager.activationProgress.isAtLeast(ActivationProgress.PHASE_1_COMPLETED) &&
                podStateManager.activationProgress.isBefore(ActivationProgress.COMPLETED)
            ) {
                emptyFlow()
            } else {
                // TODO introduce specialized Exception
                throw IllegalStateException("Pod is in an incorrect state")
            }
        }

    private val observeUniqueIdSet: Flow<PodEvent>
        get() = defer {
            if (podStateManager.activationProgress.isAtLeast(ActivationProgress.SET_UNIQUE_ID)) {
                emptyFlow()
            } else {
                // TODO introduce specialized Exception
                throw IllegalStateException("Pod is in an incorrect state")
            }
        }

    private val observePodRunning: Flow<PodEvent>
        get() = defer {
            if (podStateManager.activationProgress == ActivationProgress.COMPLETED && podStateManager.podStatus!!.isRunning()) {
                emptyFlow()
            } else {
                // TODO introduce specialized Exception
                throw IllegalStateException("Pod is in an incorrect state")
            }
        }

    override fun disconnect(closeGatt: Boolean) {
        bleManager.disconnect(closeGatt)
    }

    override fun closeLink() {
        bleManager.closeLink()
    }

    override fun removeBond() {
        bleManager.removeBond()
    }

    override fun connect(stop: StopConnecting): Flow<PodEvent> {
        return observeConnectToPodWithStop(stop)
            .interceptPodEvents()
    }

    private fun observeConnectToPodWithStop(stop: StopConnecting): Flow<PodEvent> {
        return bleOperation { bleManager.connect(ConnectionWaitCondition(stopConnection = stop), it) }
            .doOnError { throwable -> logger.warn(LTag.PUMPBTCOMM, "observeConnectToPodWithStop error=$throwable") }
    }

    private val observeConnectToPod: Flow<PodEvent>
        get() = bleOperation { bleManager.connect(ConnectionWaitCondition(timeoutMs = BleConnection.DEFAULT_CONNECT_TIMEOUT_MS), it) }
            .doOnError { throwable -> logger.warn(LTag.PUMPBTCOMM, "observeConnectToPod error=$throwable") }

    private val observePairNewPod: Flow<PodEvent>
        get() = bleOperation { bleManager.pairNewPod(it) }

    private fun observeSendProgramBolusCommand(
        units: Double,
        rateInEighthPulsesPerSeconds: Byte,
        confirmationBeeps: Boolean,
        completionBeeps: Boolean
    ): Flow<PodEvent> {
        return defer {
            sendCommand(
                ProgramBolusCommand.Builder()
                    .setUniqueId(podStateManager.uniqueId!!.toInt())
                    .setSequenceNumber(podStateManager.messageSequenceNumber)
                    .setNonce(NONCE)
                    .setNumberOfUnits(units)
                    .setDelayBetweenPulsesInEighthSeconds(rateInEighthPulsesPerSeconds)
                    .setProgramReminder(ProgramReminder(confirmationBeeps, completionBeeps, 0))
                    .build(),
                DefaultStatusResponse::class
            )
        }
    }

    private fun observeSendGetPodStatusCommand(type: ResponseType.StatusResponseType = ResponseType.StatusResponseType.DEFAULT_STATUS_RESPONSE): Flow<PodEvent> {
        // TODO move somewhere else
        val expectedResponseType = when (type) {
            ResponseType.StatusResponseType.DEFAULT_STATUS_RESPONSE -> DefaultStatusResponse::class
            ResponseType.StatusResponseType.ALARM_STATUS            -> AlarmStatusResponse::class

            else                                                    -> return flow { throw UnsupportedOperationException("No response type to class mapping for ${type.name}") }
        }

        return defer {
            sendCommand(
                GetStatusCommand.Builder()
                    .setUniqueId(podStateManager.uniqueId!!.toInt())
                    .setSequenceNumber(podStateManager.messageSequenceNumber)
                    .setStatusResponseType(type)
                    .build(),
                expectedResponseType
            )
        }
    }

    private val observeVerifyCannulaInsertion: Flow<PodEvent>
        get() = concat(
            observeSendGetPodStatusCommand(),
            defer {
                if (podStateManager.podStatus == PodStatus.RUNNING_ABOVE_MIN_VOLUME) {
                    emptyFlow()
                } else {
                    throw IllegalStateException("Unexpected Pod status")
                }
            }
        )

    private fun observeSendProgramAlertsCommand(
        alertConfigurations: List<AlertConfiguration>,
        multiCommandFlag: Boolean = false
    ): Flow<PodEvent> {
        return defer {
            sendCommand(
                ProgramAlertsCommand.Builder()
                    .setUniqueId(podStateManager.uniqueId!!.toInt())
                    .setSequenceNumber(podStateManager.messageSequenceNumber)
                    .setNonce(NONCE)
                    .setAlertConfigurations(alertConfigurations)
                    .setMultiCommandFlag(multiCommandFlag)
                    .build(),
                DefaultStatusResponse::class
            )
        }
    }

    private fun observeSendProgramBasalCommand(basalProgram: BasalProgram, hasBasalBeepEnabled: Boolean): Flow<PodEvent> {
        return defer {
            val currentTime = Clock.System.now().toEpochMilliseconds()
            val timeZone = PodTimeZone.now(currentTime)
            podStateManager.recordBasalProgramTimeZone(timeZone)
            logger.debug(LTag.PUMPCOMM, "Programming basal. currentTime={}, basalProgram={}", Instant.fromEpochMilliseconds(currentTime), basalProgram)
            sendCommand(
                ProgramBasalCommand.Builder()
                    .setUniqueId(podStateManager.uniqueId!!.toInt())
                    .setSequenceNumber(podStateManager.messageSequenceNumber)
                    .setNonce(NONCE)
                    .setProgramReminder(ProgramReminder(atStart = hasBasalBeepEnabled, atEnd = false, atInterval = 0))
                    .setBasalProgram(basalProgram)
                    .setCurrentTime(currentTime)
                    .build(),
                DefaultStatusResponse::class
            ).doOnComplete {
                // Activation has no active command; other programs record the zone on confirmation.
                if (podStateManager.activeCommand == null) podStateManager.confirmTimeZone(timeZone)
            }
        }
    }

    private val observeVerifyPrime: Flow<PodEvent>
        get() = concat(
            observeSendGetPodStatusCommand(ResponseType.StatusResponseType.DEFAULT_STATUS_RESPONSE),
            defer {
                if (podStateManager.podStatus == PodStatus.CLUTCH_DRIVE_ENGAGED) {
                    emptyFlow()
                } else {
                    throw IllegalStateException("Unexpected Pod status: got ${podStateManager.podStatus}, expected CLUTCH_DRIVE_ENGAGED")
                }
            }
        )

    private val observeSendSetUniqueIdCommand: Flow<PodEvent>
        get() = defer {
            sendCommand(
                SetUniqueIdCommand.Builder()
                    .setSequenceNumber(podStateManager.messageSequenceNumber)
                    .setUniqueId(podStateManager.uniqueId!!.toInt())
                    .setLotNumber(podStateManager.lotNumber!!.toInt())
                    .setPodSequenceNumber(podStateManager.podSequenceNumber!!.toInt())
                    .setInitializationTime(Clock.System.now().toEpochMilliseconds())
                    .build(),
                SetUniqueIdResponse::class
            )
        }

    private val observeSendGetVersionCommand: Flow<PodEvent>
        get() = defer {
            sendCommand(
                GetVersionCommand.Builder()
                    .setSequenceNumber(podStateManager.messageSequenceNumber)
                    .setUniqueId(DEFAULT_UNIQUE_ID)
                    .build(),
                VersionResponse::class
            )
        }

    override fun activatePodPart1(lowReservoirAlertTrigger: AlertTrigger.ReservoirVolumeTrigger?): Flow<PodEvent> {
        return concat(
            observePodReadyForActivationPart1,
            observePairNewPod,
            observeConnectToPod,
            observeActivationPart1Commands(lowReservoirAlertTrigger)
        ).doOnComplete(ActivationProgressUpdater(ActivationProgress.PHASE_1_COMPLETED))
            .interceptPodEvents()
            .markActivationRunning()
    }

    private fun observeActivationPart1Commands(lowReservoirAlertTrigger: AlertTrigger.ReservoirVolumeTrigger?): Flow<PodEvent> {
        val observables = createActivationPart1Observables(lowReservoirAlertTrigger)

        return if (observables.isEmpty()) {
            emptyFlow()
        } else {
            concat(observables).failOnAlarmStatus()
        }
    }

    private fun createActivationPart1Observables(lowReservoirAlertTrigger: AlertTrigger.ReservoirVolumeTrigger?): List<Flow<PodEvent>> {
        val observables = ArrayList<Flow<PodEvent>>()

        if (podStateManager.activationProgress.isBefore(ActivationProgress.PRIME_COMPLETED)) {
            observables.add(
                observeVerifyPrime.doOnComplete(ActivationProgressUpdater(ActivationProgress.PRIME_COMPLETED))
            )
        }

        if (podStateManager.activationProgress.isBefore(ActivationProgress.PRIMING)) {
            observables.add(observeConnectToPod) // connection can time out while waiting
            observables.add(
                flow {
                    wait(podStateManager.firstPrimeBolusVolume!!.toLong().seconds)
                }
            )
            observables.add(
                defer {
                    sendCommand(
                        ProgramBolusCommand.Builder()
                            .setUniqueId(podStateManager.uniqueId!!.toInt())
                            .setSequenceNumber(podStateManager.messageSequenceNumber)
                            .setNonce(NONCE)
                            .setNumberOfUnits(Round.roundTo(podStateManager.firstPrimeBolusVolume!! * POD_PULSE_BOLUS_UNITS, POD_PULSE_BOLUS_UNITS))
                            .setDelayBetweenPulsesInEighthSeconds(podStateManager.primePulseRate!!.toByte())
                            .setProgramReminder(ProgramReminder(atStart = false, atEnd = false, atInterval = 0))
                            .build(),
                        DefaultStatusResponse::class
                    )
                }.doOnComplete(ActivationProgressUpdater(ActivationProgress.PRIMING))
            )
        }

        if (podStateManager.activationProgress.isBefore(ActivationProgress.REPROGRAMMED_LUMP_OF_COAL_ALERT)) {
            observables.add(
                observeSendProgramAlertsCommand(
                    listOf(
                        AlertConfiguration(
                            AlertType.EXPIRATION,
                            enabled = true,
                            durationInMinutes = 55,
                            autoOff = false,
                            AlertTrigger.TimerTrigger(5),
                            BeepType.FOUR_TIMES_BIP_BEEP,
                            BeepRepetitionType.XXX5
                        )
                    )
                ).doOnComplete(ActivationProgressUpdater(ActivationProgress.REPROGRAMMED_LUMP_OF_COAL_ALERT))
            )
        }
        if (lowReservoirAlertTrigger != null && podStateManager.activationProgress.isBefore(ActivationProgress.PROGRAMMED_LOW_RESERVOIR_ALERTS)) {
            observables.add(
                observeSendProgramAlertsCommand(
                    listOf(
                        AlertConfiguration(
                            AlertType.LOW_RESERVOIR,
                            enabled = true,
                            durationInMinutes = 0,
                            autoOff = false,
                            lowReservoirAlertTrigger,
                            BeepType.FOUR_TIMES_BIP_BEEP,
                            BeepRepetitionType.XXX
                        )
                    )
                ).doOnComplete(ActivationProgressUpdater(ActivationProgress.PROGRAMMED_LOW_RESERVOIR_ALERTS))
            )
        }

        if (podStateManager.activationProgress.isBefore(ActivationProgress.SET_UNIQUE_ID)) {
            observables.add(
                observeSendSetUniqueIdCommand.doOnComplete(ActivationProgressUpdater(ActivationProgress.SET_UNIQUE_ID))
            )
        }
        if (podStateManager.activationProgress.isBefore(ActivationProgress.GOT_POD_VERSION)) {
            observables.add(
                observeSendGetVersionCommand.doOnComplete(ActivationProgressUpdater(ActivationProgress.GOT_POD_VERSION))
            )
        }

        return observables.reversed()
    }

    override fun activatePodPart2(basalProgram: BasalProgram, userConfiguredExpirationReminderHours: Long?, userConfiguredExpirationAlarmHours: Long?):
        Flow<PodEvent> {
        return concat(
            observePodReadyForActivationPart2,
            observeConnectToPod,
            observeActivationPart2Commands(basalProgram, userConfiguredExpirationReminderHours, userConfiguredExpirationAlarmHours)
        ).doOnComplete(ActivationProgressUpdater(ActivationProgress.COMPLETED))
            .interceptPodEvents()
            .markActivationRunning()
    }

    private fun observeActivationPart2Commands(basalProgram: BasalProgram, userConfiguredExpirationReminderHours: Long?, userConfiguredExpirationAlarmHours: Long?):
        Flow<PodEvent> {
        val observables = createActivationPart2Observables(basalProgram, userConfiguredExpirationReminderHours, userConfiguredExpirationAlarmHours)

        return if (observables.isEmpty()) {
            emptyFlow()
        } else {
            concat(observables).failOnAlarmStatus()
        }
    }

    private fun createActivationPart2Observables(
        basalProgram: BasalProgram,
        userConfiguredExpirationReminderHours: Long?,
        userConfiguredExpirationAlarmHours: Long?
    ):
        List<Flow<PodEvent>> {
        val observables = ArrayList<Flow<PodEvent>>()

        if (podStateManager.activationProgress.isBefore(ActivationProgress.CANNULA_INSERTED)) {
            observables.add(
                observeVerifyCannulaInsertion
                    .doOnComplete(ActivationProgressUpdater(ActivationProgress.CANNULA_INSERTED))
            )
        }
        if (podStateManager.activationProgress.isBefore(ActivationProgress.INSERTING_CANNULA)) {
            observables.add(observeConnectToPod) // connection can time out while waiting
            observables.add(
                flow {
                    wait(podStateManager.secondPrimeBolusVolume!!.toLong().seconds)
                }
            )
            observables.add(
                observeSendProgramBolusCommand(
                    Round.roundTo(podStateManager.secondPrimeBolusVolume!! * POD_PULSE_BOLUS_UNITS, POD_PULSE_BOLUS_UNITS),
                    podStateManager.primePulseRate!!.toByte(),
                    confirmationBeeps = false,
                    completionBeeps = false
                ).doOnComplete(ActivationProgressUpdater(ActivationProgress.INSERTING_CANNULA))
            )
        }
        if (podStateManager.activationProgress.isBefore(ActivationProgress.UPDATED_EXPIRATION_ALERTS)) {
            val podLifeLeft = (podStateManager.expiry!! - Clock.System.now().toEpochMilliseconds()).milliseconds

            val expirationAlarmEnabled = userConfiguredExpirationAlarmHours != null && userConfiguredExpirationAlarmHours > 0
            val expirationAlarmDelay = podLifeLeft -
                (userConfiguredExpirationAlarmHours ?: POD_EXPIRATION_ALERT_HOURS_REMAINING_DEFAULT).hours +
                8.hours // Add 8 hours for grace period

            val expirationImminentDelay = podLifeLeft -
                POD_EXPIRATION_IMMINENT_ALERT_HOURS_REMAINING.hours +
                8.hours // Add 8 hours for grace period

            val alerts = mutableListOf(
                AlertConfiguration(
                    AlertType.EXPIRATION,
                    enabled = expirationAlarmEnabled,
                    durationInMinutes = ((
                        userConfiguredExpirationAlarmHours ?: POD_EXPIRATION_ALERT_HOURS_REMAINING_DEFAULT
                        ).hours.inWholeMinutes - 60).toShort(),
                    autoOff = false,
                    AlertTrigger.TimerTrigger(
                        expirationAlarmDelay.toJavaMinutes().toShort()
                    ),
                    BeepType.FOUR_TIMES_BIP_BEEP,
                    BeepRepetitionType.XXX3
                ),
                AlertConfiguration(
                    AlertType.EXPIRATION_IMMINENT,
                    enabled = expirationAlarmEnabled,
                    durationInMinutes = 0,
                    autoOff = false,
                    AlertTrigger.TimerTrigger(
                        expirationImminentDelay.toJavaMinutes().toShort()
                    ),
                    BeepType.FOUR_TIMES_BIP_BEEP,
                    BeepRepetitionType.XXX4
                )
            )
            val userExpiryReminderEnabled = userConfiguredExpirationReminderHours != null && userConfiguredExpirationReminderHours > 0
            val userExpiryReminderDelay = podLifeLeft -
                (userConfiguredExpirationReminderHours ?: (MAX_POD_LIFETIME.inWholeHours + 1)).hours
            if (userExpiryReminderDelay.isNegative()) {
                logger.warn(
                    LTag.PUMPBTCOMM,
                    "createActivationPart2Observables negative " +
                        "expiryAlertDuration=$userExpiryReminderDelay"
                )
            } else {
                alerts.add(
                    AlertConfiguration(
                        AlertType.USER_SET_EXPIRATION,
                        enabled = userExpiryReminderEnabled,
                        durationInMinutes = 0,
                        autoOff = false,
                        AlertTrigger.TimerTrigger(
                            userExpiryReminderDelay.toJavaMinutes().toShort()
                        ),
                        BeepType.FOUR_TIMES_BIP_BEEP,
                        BeepRepetitionType.EVERY_MINUTE_AND_EVERY_15_MIN
                    )
                )
            }

            observables.add(
                observeSendProgramAlertsCommand(
                    alerts,
                    multiCommandFlag = true
                ).doOnComplete(ActivationProgressUpdater(ActivationProgress.UPDATED_EXPIRATION_ALERTS))
            )
        }
        if (podStateManager.activationProgress.isBefore(ActivationProgress.PROGRAMMED_BASAL)) {
            observables.add(
                observeSendProgramBasalCommand(basalProgram, false)
                    .doOnComplete(ActivationProgressUpdater(ActivationProgress.PROGRAMMED_BASAL))
            )
        }

        return observables.reversed()
    }

    override fun getStatus(type: ResponseType.StatusResponseType): Flow<PodEvent> {
        return concat(
            observeUniqueIdSet,
            observeConnectToPod,
            observeSendGetPodStatusCommand(type)
        ).interceptPodEvents()
    }

    override fun setBasalProgram(basalProgram: BasalProgram, hasBasalBeepEnabled: Boolean): Flow<PodEvent> {
        return concat(
            observePodRunning,
            observeConnectToPod,
            observeSendProgramBasalCommand(basalProgram, hasBasalBeepEnabled)
        ).interceptPodEvents()
    }

    private fun observeSendStopDeliveryCommand(
        deliveryType: StopDeliveryCommand.DeliveryType,
        beepEnabled: Boolean
    ): Flow<PodEvent> {
        return defer {
            val beepType = if (!beepEnabled)
                BeepType.SILENT
            else
                BeepType.LONG_SINGLE_BEEP

            sendCommand(
                StopDeliveryCommand.Builder()
                    .setSequenceNumber(podStateManager.messageSequenceNumber)
                    .setUniqueId(podStateManager.uniqueId!!.toInt())
                    .setNonce(NONCE)
                    .setDeliveryType(deliveryType)
                    .setBeepType(beepType)
                    .build(),
                DefaultStatusResponse::class
            )
        }
    }

    override fun suspendDelivery(hasBasalBeepEnabled: Boolean): Flow<PodEvent> {
        return concat(
            observePodRunning,
            observeConnectToPod,
            observeSuspendDeliveryCommand(hasBasalBeepEnabled)
        ).doOnComplete {
            podStateManager.suspendAlertsEnabled = true
        }.interceptPodEvents()
    }

    private fun observeSuspendDeliveryCommand(hasBasalBeepEnabled: Boolean): Flow<PodEvent> {
        return defer {
            val beepType = if (!hasBasalBeepEnabled)
                BeepType.SILENT
            else
                BeepType.LONG_SINGLE_BEEP

            sendCommand(
                SuspendDeliveryCommand.Builder()
                    .setSequenceNumber(podStateManager.messageSequenceNumber)
                    .setUniqueId(podStateManager.uniqueId!!.toInt())
                    .setNonce(NONCE)
                    .setBeepType(beepType)
                    .build(),
                DefaultStatusResponse::class
            )
        }
    }

    private fun observeSendProgramTempBasalCommand(rate: Double, durationInMinutes: Short, tempBasalBeeps: Boolean): Flow<PodEvent> {
        return defer {
            sendCommand(
                ProgramTempBasalCommand.Builder()
                    .setSequenceNumber(podStateManager.messageSequenceNumber)
                    .setUniqueId(podStateManager.uniqueId!!.toInt())
                    .setNonce(NONCE)
                    .setProgramReminder(ProgramReminder(tempBasalBeeps, tempBasalBeeps, 0))
                    .setRateInUnitsPerHour(rate)
                    .setDurationInMinutes(durationInMinutes)
                    .build(),
                DefaultStatusResponse::class
            )
        }
    }

    override fun setTempBasal(rate: Double, durationInMinutes: Short, tempBasalBeeps: Boolean): Flow<PodEvent> {
        return concat(
            observePodRunning,
            observeConnectToPod,
            observeSendProgramTempBasalCommand(rate, durationInMinutes, tempBasalBeeps)
        ).interceptPodEvents()
    }

    override fun stopTempBasal(hasTempBasalBeepEnabled: Boolean): Flow<PodEvent> {
        return concat(
            observePodRunning,
            observeConnectToPod,
            observeSendStopDeliveryCommand(StopDeliveryCommand.DeliveryType.TEMP_BASAL, hasTempBasalBeepEnabled)
        ).interceptPodEvents()
    }

    override fun bolus(units: Double, confirmationBeeps: Boolean, completionBeeps: Boolean): Flow<PodEvent> {
        return concat(
            observePodRunning,
            observeConnectToPod,
            observeSendProgramBolusCommand(
                units,
                podStateManager.pulseRate!!.toByte(),
                confirmationBeeps,
                completionBeeps
            )
        ).interceptPodEvents()
    }

    override fun stopBolus(beep: Boolean): Flow<PodEvent> {
        return concat(
            observePodRunning,
            observeConnectToPod,
            observeSendStopDeliveryCommand(StopDeliveryCommand.DeliveryType.BOLUS, beep)
        ).interceptPodEvents()
    }

    private fun observeSendConfigureBeepsCommand(
        basalReminder: ProgramReminder = ProgramReminder(atStart = false, atEnd = false, atInterval = 0),
        tempBasalReminder: ProgramReminder = ProgramReminder(atStart = false, atEnd = false, atInterval = 0),
        bolusReminder: ProgramReminder = ProgramReminder(atStart = false, atEnd = false, atInterval = 0),
        immediateBeepType: BeepType = BeepType.SILENT
    ): Flow<PodEvent> {
        return defer {
            sendCommand(
                ProgramBeepsCommand.Builder()
                    .setSequenceNumber(podStateManager.messageSequenceNumber)
                    .setUniqueId(podStateManager.uniqueId!!.toInt())
                    .setBasalReminder(basalReminder)
                    .setTempBasalReminder(tempBasalReminder)
                    .setBolusReminder(bolusReminder)
                    .setImmediateBeepType(immediateBeepType)
                    .build(),
                DefaultStatusResponse::class
            )
        }
    }

    override fun playBeep(beepType: BeepType): Flow<PodEvent> {
        return concat(
            observePodRunning,
            observeConnectToPod,
            observeSendConfigureBeepsCommand(immediateBeepType = beepType)
        ).interceptPodEvents()
    }

    override fun programAlerts(alertConfigurations: List<AlertConfiguration>): Flow<PodEvent> {
        return concat(
            observePodRunning,
            observeConnectToPod,
            observeSendProgramAlertsCommand(alertConfigurations)
        ).interceptPodEvents()
    }

    private fun observeSendSilenceAlertsCommand(alertTypes: Set<AlertType>): Flow<PodEvent> {
        return defer {
            sendCommand(
                SilenceAlertsCommand.Builder()
                    .setSequenceNumber(podStateManager.messageSequenceNumber)
                    .setUniqueId(podStateManager.uniqueId!!.toInt())
                    .setNonce(NONCE)
                    .setAlertTypes(alertTypes)
                    .build(),
                DefaultStatusResponse::class
            )
        }
    }

    override fun silenceAlerts(alertTypes: Set<AlertType>): Flow<PodEvent> {
        return concat(
            observePodRunning,
            observeConnectToPod,
            observeSendSilenceAlertsCommand(alertTypes)
        ).interceptPodEvents()
    }

    private val observeSendDeactivateCommand: Flow<PodEvent>
        get() = defer {
            sendCommand(
                DeactivateCommand.Builder()
                    .setSequenceNumber(podStateManager.messageSequenceNumber)
                    .setUniqueId(podStateManager.uniqueId!!.toInt())
                    .setNonce(NONCE)
                    .build(),
                DefaultStatusResponse::class
            )
        }

    override fun deactivatePod(): Flow<PodEvent> {
        return concat(
            // The command queue does not connect to a pod that does not run, so this is the only connect for a pod
            // that has stopped. It tries once more, because a first connect fails now and then.
            observeConnectToPod.retry(1) { it is FailedToConnectException },
            observeSendDeactivateCommand
        ).interceptPodEvents()
    }

    inner class PodEventInterceptor : (PodEvent) -> Unit {

        override fun invoke(event: PodEvent) {
            logger.debug(LTag.PUMP, "Intercepted PodEvent in OmnipodDashManagerImpl: ${event::class.simpleName}")

            when (event) {
                is PodEvent.AlreadyConnected        -> {
                }

                is PodEvent.BluetoothConnected      -> {
                }

                is PodEvent.Connected               -> {
                }

                is PodEvent.CommandSent             -> {
                    logger.debug(LTag.PUMP, "Command sent: ${event.command.commandType}")
                    podStateManager.activeCommand?.let {
                        if (it.sequence == event.command.sequenceNumber) {
                            it.sentRealtime = elapsedRealtimeMillis()
                        }
                    }
                    podStateManager.increaseMessageSequenceNumber()
                }

                is PodEvent.CommandSendNotConfirmed -> {
                    podStateManager.activeCommand?.let {
                        if (it.sequence == event.command.sequenceNumber) {
                            it.sentRealtime = elapsedRealtimeMillis()
                        }
                    }
                    podStateManager.increaseMessageSequenceNumber()
                }

                is PodEvent.ResponseReceived        -> {
                    podStateManager.increaseMessageSequenceNumber()
                    handleResponse(event.response)
                }

                is PodEvent.Paired                  -> {
                    podStateManager.uniqueId = event.uniqueId.toLong()
                }

                else                                -> {
                    // Do nothing
                }
            }
        }

        private fun handleResponse(response: Response) {
            when (response) {
                is VersionResponse       -> {
                    podStateManager.updateFromVersionResponse(response)
                }

                is SetUniqueIdResponse   -> {
                    podStateManager.updateFromSetUniqueIdResponse(response)
                }

                is DefaultStatusResponse -> {
                    podStateManager.updateFromDefaultStatusResponse(response)
                }

                is AlarmStatusResponse   -> {
                    podStateManager.updateFromAlarmStatusResponse(response)
                }
            }
        }
    }

    /**
     * An operation on the pod link. The pod state takes each event on the thread of the operation, as soon as the link
     * reports it and before the operation goes on, as `doOnNext` did in the Rx chain. Once nobody collects the flow any
     * more, the events are dropped and the state does not take them either, as before.
     */
    private fun bleOperation(operation: (PodEventSink) -> Unit): Flow<PodEvent> =
        podEventFlow(PodEventInterceptor(), operation)

    /** Sends [command] on the link. Call it inside [defer], so the command is built with the state at that time. */
    private fun sendCommand(command: Command, responseType: KClass<out Response>): Flow<PodEvent> =
        bleOperation { bleManager.sendCommand(command, responseType, it) }

    private fun Flow<PodEvent>.interceptPodEvents(): Flow<PodEvent> {
        return this.doOnError(ErrorInterceptor())
            .flowOn(dispatcher)
    }

    /**
     * Ends the activation at the first alarm status. A pod that has a fault, or whose activation took too long, answers
     * each command with it and does nothing. The step with that answer is not done, so its progress is not stored. The pod
     * state has the status already, see [bleOperation], and the wizard shows it.
     *
     * Only for the activation. For a running pod, a command that waits for its confirmation is settled from the pod state.
     */
    private fun Flow<PodEvent>.failOnAlarmStatus(): Flow<PodEvent> = onEach { event ->
        if (event is PodEvent.ResponseReceived && event.response is AlarmStatusResponse) {
            throw IllegalStateException("The pod stopped the activation: ${podStateManager.podStatus}, ${podStateManager.alarmType}")
        }
    }

    // Placed after flowOn, so the flag is set in the collecting coroutine before any BLE work starts.
    private fun Flow<PodEvent>.markActivationRunning(): Flow<PodEvent> {
        return this.onStart { activationRunning.store(true) }
            .onCompletion { activationRunning.store(false) }
    }

    inner class ErrorInterceptor : (Throwable) -> Unit {

        override fun invoke(throwable: Throwable) {
            logger.debug(LTag.PUMP, "Intercepted error in OmnipodDashManagerImpl: $throwable")
        }
    }

    inner class ActivationProgressUpdater(private val value: ActivationProgress) : () -> Unit {

        override fun invoke() {
            podStateManager.activationProgress = value
        }
    }
}

/** Builds the flow when it is collected, as `Observable.defer` did. */
private fun defer(block: suspend () -> Flow<PodEvent>): Flow<PodEvent> = flow { emitAll(block()) }

/** The flows one after the other, each when the one before has completed, as `Observable.concat` did. */
private fun concat(vararg flows: Flow<PodEvent>): Flow<PodEvent> = concat(flows.asList())

private fun concat(flows: List<Flow<PodEvent>>): Flow<PodEvent> = flow { flows.forEach { emitAll(it) } }

/** Runs [action] when the flow has completed without an error, as `doOnComplete` did. */
private fun Flow<PodEvent>.doOnComplete(action: () -> Unit): Flow<PodEvent> = flow {
    emitAll(this@doOnComplete)
    action()
}

/** Runs [action] when the flow ends with an error and passes the error on, as `doOnError` did. A cancel is no error. */
private fun Flow<PodEvent>.doOnError(action: (Throwable) -> Unit): Flow<PodEvent> = catch {
    action(it)
    throw it
}

/**
 * Whole minutes as `java.time.Duration.toMinutes()` counted them: the seconds rounded down, then divided by 60 with
 * the rest dropped. It differs from [Duration.inWholeMinutes] only for a negative time with a part of a second.
 */
private fun Duration.toJavaMinutes(): Long = inWholeMilliseconds.floorDiv(1000L) / 60
