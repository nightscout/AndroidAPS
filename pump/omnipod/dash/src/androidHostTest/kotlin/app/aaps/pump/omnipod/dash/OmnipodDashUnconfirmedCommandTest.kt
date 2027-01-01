package app.aaps.pump.omnipod.dash

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.PumpProfile
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.omnipod.common.OmnipodCommonStrings
import app.aaps.pump.omnipod.common.OmnipodCommonStringsValues
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.FailedToConnectException
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.NotConnectedException
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.ScanFailFoundTooManyException
import app.aaps.pump.omnipod.common.bledriver.event.PodEvent
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ActivationProgress
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlarmType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BolusType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.DeliveryStatus
import app.aaps.pump.omnipod.common.bledriver.pod.state.CommandConfirmed
import app.aaps.pump.omnipod.common.bledriver.pod.state.OmnipodDashPodStateManager
import app.aaps.pump.omnipod.common.definition.OmnipodCommandType
import app.aaps.pump.omnipod.common.history.data.BolusRecord
import app.aaps.pump.omnipod.common.history.data.HistoryRecord
import app.aaps.pump.omnipod.common.history.data.InitialResult
import app.aaps.pump.omnipod.common.queue.command.CommandDeactivatePod
import app.aaps.pump.omnipod.common.queue.command.CommandDeliverBasalCorrection
import app.aaps.pump.omnipod.common.queue.command.CommandDisableSuspendAlerts
import app.aaps.pump.omnipod.common.queue.command.CommandInitializePod
import app.aaps.pump.omnipod.common.queue.command.CommandInsertCannula
import app.aaps.pump.omnipod.common.queue.command.CommandPlayTestBeep
import app.aaps.pump.omnipod.common.queue.command.CommandResumeDelivery
import app.aaps.pump.omnipod.common.queue.command.CommandSilenceAlerts
import app.aaps.pump.omnipod.common.queue.command.CommandUpdateAlertConfiguration
import app.aaps.pump.omnipod.dash.driver.OmnipodDashManager
import app.aaps.pump.omnipod.dash.history.DashHistory
import app.aaps.shared.tests.TestBaseWithProfile
import app.aaps.shared.tests.generatedTextResolver
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.stub
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import java.util.EnumSet

/**
 * A command the pod did not confirm, or did not take, is not reported as done.
 *
 * The driver does not know then if the pod ran the command. A result of "success" would tell the loop and the user
 * something the driver cannot know, and stored settings would count as written to the pod.
 */
class OmnipodDashUnconfirmedCommandTest : TestBaseWithProfile() {

    private val state = mock<OmnipodDashPodStateManager>()
    private val manager = mock<OmnipodDashManager>()
    private val history = mock<DashHistory>()
    private val sync = mock<PumpSync>()
    private val queue = mock<CommandQueue>()
    private val progress = mock<BolusProgressData>()
    private lateinit var plugin: OmnipodDashPumpPlugin
    private var delivery = DeliveryStatus.BASAL_ACTIVE
    private var active: OmnipodDashPodStateManager.ActiveCommand? = null

    /** The temp basal AAPS has in its records. */
    private var expectedTemp: PumpSync.PumpState.TemporaryBasal? = null
    private val records = mutableMapOf<Long, HistoryRecord>()

    /** False: the command is sent, no answer comes back, and the command stays unconfirmed. */
    private var podAnswers = true

    /** False: the pod answers, and its answer shows that it did not take the command. So does a pod with a new fault. */
    private var podTakes = true
    private var expirationSettingsStored = false
    private var reservoirSettingsStored = false

    /** True: a confirmation comes while the command that sent it still runs. False: a later status read brings it. */
    private var insideItsCommand = true

    /** The 4-bit number of the last programming command the pod took, as its status gives it. Null: no status yet. */
    private var lastProgrammingNumber: Short? = null

    /** The number the next message of the driver gets. */
    private var nextNumber: Short = 0
    private var statusReadAnswers = true

    /** What the plugin did, in its order. */
    private val steps = mutableListOf<String>()

    private fun podAnswer(): Flow<PodEvent> = flow {
        if (!podAnswers) throw IllegalStateException("no answer")
    }

    @BeforeEach
    fun setup() = runBlocking<Unit> {
        plugin = OmnipodDashPumpPlugin(
            mock<AAPSLogger>(), rh, preferences, queue, manager, state, history, sync, rxBus,
            mock(), notificationManager, pumpEnactResultProvider, progress, mock(), mock(), mock(), mock()
        )
        // The real English text of every string no test stubs. The stubs below and in the tests answer first.
        val texts = generatedTextResolver("omnipodDash" to OmnipodDashStringsValues::textOf, "omnipodCommon" to OmnipodCommonStringsValues::textOf)
        doAnswer { texts.gs(it.getArgument<TextRef>(0)) }.whenever(rh).gs(any<TextRef>())
        doReturn("cancel uncertain").whenever(rh).gs(OmnipodDashStrings.cancel_temp_basal_result_is_uncertain)
        doReturn("not confirmed").whenever(rh).gs(OmnipodDashStrings.command_not_confirmed)
        doReturn("not taken").whenever(rh).gs(OmnipodDashStrings.command_not_taken)
        doReturn("no insulin given").whenever(rh).gs(OmnipodDashStrings.omnipod_dash_bolus_not_taken)
        doReturn("resume unconfirmed").whenever(rh).gs(OmnipodDashStrings.unconfirmed_resumedelivery_command_please_refresh_pod_status)
        whenever(queue.isCustomCommandRunning(any())).thenAnswer { insideItsCommand }
        whenever(state.isPodRunning).thenReturn(true)
        // A mock would give 0 for both numbers, and they would clash before every command.
        whenever(state.sequenceNumberOfLastProgrammingCommand).thenAnswer { lastProgrammingNumber }
        whenever(state.messageSequenceNumber).thenAnswer { nextNumber }
        whenever(manager.getStatus(any())).thenAnswer {
            flow<PodEvent> {
                steps += "status read"
                if (statusReadAnswers) {
                    nextNumber = (nextNumber + 2).toShort()
                } else {
                    throw IllegalStateException("no answer to the status read")
                }
            }
        }
        whenever(state.isActivationCompleted).thenReturn(true)
        whenever(state.deliveryStatus).thenAnswer { delivery }
        whenever(state.isSuspended).thenAnswer { delivery.suspended() }
        whenever(state.tempBasalActive).thenAnswer { delivery.tempBasalActive() }
        whenever(state.activeAlerts).thenReturn(EnumSet.of(AlertType.LOW_RESERVOIR))
        whenever(state.expiry).thenReturn(System.currentTimeMillis() + 60 * 3_600_000L)
        whenever(state.activeCommand).thenAnswer { active }
        doAnswer { if (active != null) throw IllegalStateException("Unconfirmed") }.whenever(state).requireNoActiveCommand()
        whenever(state.createActiveCommand(any(), anyOrNull(), anyOrNull(), anyOrNull())).thenAnswer {
            val id = it.getArgument<Long>(0)
            steps += "command made"
            OmnipodDashPodStateManager.ActiveCommand(
                1, 0, historyId = id, sendError = null,
                basalProgram = null, tempBasal = null, requestedBolus = null
            ).also { command -> active = command }
        }
        whenever(state.updateActiveCommand()).thenAnswer {
            val command = active
            if (command == null || !podAnswers) {
                null
            } else {
                active = null
                CommandConfirmed(command, podTakes)
            }
        }
        doAnswer { expirationSettingsStored = true }.whenever(state).updateExpirationAlertSettings(any(), any(), any(), any())
        doAnswer { reservoirSettingsStored = true }.whenever(state).updateLowReservoirAlertSettings(any(), any())
        history.stub {
            on { createRecord(any(), any(), any(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull()) } doAnswer {
                val commandType = it.getArgument<OmnipodCommandType>(0)
                // The answer to a bolus command is handled with the amount in its record
                val bolusRecord = it.getArgument<BolusRecord?>(4)
                val id = records.size.toLong() + 1
                val now = System.currentTimeMillis()
                records[id] = HistoryRecord(id, now, now, commandType, InitialResult.SENT, bolusRecord, null, null, null)
                id
            }
            on { getById(any()) } doAnswer { records.getValue(it.getArgument(0)) }
        }
        val profile = mock<PumpProfile>()
        whenever(profile.getBasalValues()).thenReturn(arrayOf(Profile.ProfileValue(0, 1.0)))
        whenever(sync.expectedPumpState()).thenAnswer { PumpSync.PumpState(expectedTemp, null, null, profile, "12345") }
        whenever(sync.syncStopTemporaryBasalWithPumpId(any(), any(), any(), any(), any())).thenAnswer { expectedTemp = null; true }
        whenever(sync.syncTemporaryBasalWithPumpId(any(), any(), any(), any(), anyOrNull(), any(), any(), any())).thenReturn(true)
        whenever(state.deliveryStoppedAt).thenReturn(null)
        whenever(manager.stopTempBasal(any())).thenAnswer {
            podAnswer().onStart { steps += "command sent" }.onCompletion { if (it == null && podTakes) delivery = DeliveryStatus.BASAL_ACTIVE }
        }
        whenever(manager.silenceAlerts(any())).thenAnswer { podAnswer() }
        whenever(manager.playBeep(any())).thenAnswer { podAnswer() }
        whenever(manager.programAlerts(any())).thenAnswer { podAnswer() }
        whenever(manager.setBasalProgram(any(), any())).thenAnswer { podAnswer() }
        whenever(manager.setTempBasal(any(), any(), any())).thenAnswer { podAnswer() }
        whenever(manager.suspendDelivery(any())).thenAnswer { podAnswer() }
        whenever(manager.bolus(any(), any(), any())).thenAnswer { podAnswer() }
        whenever(manager.deactivatePod()).thenAnswer { podAnswer() }
    }

    /** A temp basal runs on the pod, and AAPS has its record. */
    private fun aTempBasalRuns() {
        delivery = DeliveryStatus.TEMP_BASAL_ACTIVE
        expectedTemp = PumpSync.PumpState.TemporaryBasal(
            System.currentTimeMillis() - 60000, 30 * 60000L, 0.7, true, PumpSync.TemporaryBasalType.NORMAL, 1, 1
        )
    }

    @Test
    fun `a temp basal cancel the pod confirmed is a success`() = runBlocking<Unit> {
        aTempBasalRuns()

        val result = plugin.cancelTempBasal(true)

        assertThat(result.success).isTrue()
        assertThat(result.enacted).isTrue()
        verify(sync).syncStopTemporaryBasalWithPumpId(any(), any(), any(), any(), any())
    }

    @Test
    fun `a temp basal cancel with no answer is not a success and ends no record`() = runBlocking<Unit> {
        aTempBasalRuns()
        podAnswers = false

        val result = plugin.cancelTempBasal(true)

        assertThat(result.success).isFalse()
        assertThat(result.enacted).isFalse()
        assertThat(result.comment).isEqualTo("cancel uncertain")
        assertThat(active).isNotNull()
        assertThat(expectedTemp).isNotNull()
        verify(sync, never()).syncStopTemporaryBasalWithPumpId(any(), any(), any(), any(), any())
    }

    // region The pod answered and did not take the command

    @Test
    fun `a temp basal cancel the pod did not take is not a success and ends no record`() = runBlocking<Unit> {
        aTempBasalRuns()
        podTakes = false

        val result = plugin.cancelTempBasal(true)

        assertThat(result.success).isFalse()
        assertThat(result.enacted).isFalse()
        assertThat(result.comment).isEqualTo("not taken")
        assertThat(active).isNull()
        assertThat(expectedTemp).isNotNull()
    }

    @Test
    fun `a temp basal the pod did not take is not a success`() = runBlocking<Unit> {
        podTakes = false

        val result = plugin.setTempBasalAbsolute(0.7, 30, false, PumpSync.TemporaryBasalType.NORMAL)

        assertThat(result.success).isFalse()
        assertThat(result.enacted).isFalse()
        assertThat(result.comment).isEqualTo("not taken")
    }

    @Test
    fun `the reason of a command a pod with a fault did not take is the fault`() = runBlocking<Unit> {
        podTakes = false
        whenever(state.alarmType).thenReturn(AlarmType.ALARM_OCCLUDED)
        doReturn("occlusion").whenever(rh).gs(OmnipodCommonStrings.omnipod_common_pod_status_pod_fault_description)

        val result = plugin.setTempBasalAbsolute(0.7, 30, false, PumpSync.TemporaryBasalType.NORMAL)

        assertThat(result.success).isFalse()
        assertThat(result.comment).isEqualTo("occlusion")
    }

    @Test
    fun `a basal profile the pod did not take is not a success`() = runBlocking<Unit> {
        delivery = DeliveryStatus.SUSPENDED
        podTakes = false
        val profile = mock<PumpProfile>()
        whenever(profile.getBasalValues()).thenReturn(arrayOf(Profile.ProfileValue(0, 1.0)))

        val result = plugin.setNewBasalProfile(profile)

        assertThat(result.success).isFalse()
        assertThat(result.comment).isEqualTo("not taken")
    }

    @Test
    fun `an unconfirmed basal profile after a confirmed stop says that it failed`() = runBlocking<Unit> {
        doReturn("failed").whenever(rh).gs(OmnipodDashStrings.failed_to_set_the_new_basal_profile)
        doReturn("might have failed").whenever(rh).gs(OmnipodDashStrings.setting_basal_profile_might_have_failed)
        // The pod confirms the stop of the delivery, then gives no answer to the new basal program
        whenever(manager.setBasalProgram(any(), any())).thenAnswer { flow<PodEvent> { podAnswers = false } }
        val profile = mock<PumpProfile>()
        whenever(profile.getBasalValues()).thenReturn(arrayOf(Profile.ProfileValue(0, 1.0)))

        val result = plugin.setNewBasalProfile(profile)

        assertThat(result.success).isFalse()
        assertThat(result.comment).isEqualTo("failed")
        assertThat(records.values.map { it.commandType })
            .containsExactly(OmnipodCommandType.SUSPEND_DELIVERY, OmnipodCommandType.SET_BASAL_PROFILE).inOrder()
    }

    @Test
    fun `a basal profile is not sent when the pod did not take the suspend before it`() = runBlocking<Unit> {
        podTakes = false
        val profile = mock<PumpProfile>()
        whenever(profile.getBasalValues()).thenReturn(arrayOf(Profile.ProfileValue(0, 1.0)))

        val result = plugin.setNewBasalProfile(profile)

        assertThat(result.success).isFalse()
        assertThat(records.values.map { it.commandType }).containsExactly(OmnipodCommandType.SUSPEND_DELIVERY)
    }

    @Test
    fun `commands that give no insulin are no success when the pod did not take them`() {
        podTakes = false

        assertThat(plugin.executeCustomCommand(CommandSilenceAlerts()).success).isFalse()
        assertThat(plugin.executeCustomCommand(CommandPlayTestBeep()).success).isFalse()
        assertThat(plugin.executeCustomCommand(CommandDisableSuspendAlerts(rh)).success).isFalse()
        assertThat(plugin.executeCustomCommand(CommandUpdateAlertConfiguration()).success).isFalse()
        assertThat(expirationSettingsStored).isFalse()
        assertThat(reservoirSettingsStored).isFalse()
        delivery = DeliveryStatus.SUSPENDED
        assertThat(plugin.executeCustomCommand(CommandResumeDelivery()).success).isFalse()
    }

    /** The wait for a bolus shows its progress. A bolus the pod did not take must end at once, with no progress. */
    @Test
    fun `a bolus the pod did not take ends at once and shows no progress`() = runBlocking<Unit> {
        podTakes = false
        whenever(state.activationProgress).thenReturn(ActivationProgress.COMPLETED)
        whenever(state.pulsesRemaining).thenReturn(null)

        val result = plugin.deliverTreatment(DetailedBolusInfo().also { it.insulin = 0.1 })

        assertThat(result.success).isFalse()
        assertThat(result.enacted).isFalse()
        assertThat(result.bolusDelivered).isEqualTo(0.0)
        assertThat(result.comment).isEqualTo("no insulin given")
        verifyNoInteractions(progress)
    }

    /** AAPS shows the comment of a bolus only when it is not a success. */
    @Test
    fun `a bolus of a pod that reset is counted in full, and the user is told that it can be less`() = runBlocking<Unit> {
        whenever(state.activationProgress).thenReturn(ActivationProgress.COMPLETED)
        whenever(state.pulsesRemaining).thenReturn(null)
        whenever(state.lastBolus).thenReturn(
            OmnipodDashPodStateManager.LastBolus(
                startTime = 0, requestedUnits = 0.1, bolusUnitsRemaining = 0.0, deliveryComplete = true, historyId = 1, bolusType = BolusType.DEFAULT
            )
        )
        // The first status read after the bolus finds the reset.
        whenever(manager.getStatus(any())).thenAnswer {
            flow<PodEvent> {
                whenever(state.isPodKaput).thenReturn(true)
                whenever(state.countersReset).thenReturn(true)
            }
        }

        val result = plugin.deliverTreatment(DetailedBolusInfo().also { it.insulin = 0.1 })

        assertThat(result.success).isFalse()
        assertThat(result.enacted).isTrue()
        assertThat(result.bolusDelivered).isWithin(0.001).of(0.1)
        assertThat(result.comment).contains(rh.gs(OmnipodCommonStrings.omnipod_common_bolus_counted_in_full))
    }

    /** As from the watch or another phone: the Stop comes while the pod gives a basal correction. */
    @Test
    fun `a stop during a basal correction does not stop the next bolus`() = runBlocking<Unit> {
        whenever(state.activationProgress).thenReturn(ActivationProgress.COMPLETED)
        whenever(state.needsBasalCorrection()).thenReturn(true)
        whenever(state.pulsesRemaining).thenReturn(null)
        var lastBolus: OmnipodDashPodStateManager.LastBolus? = null
        whenever(state.lastBolus).thenAnswer { lastBolus }
        var bolusCommands = 0
        whenever(manager.bolus(any(), any(), any())).thenAnswer {
            val units = it.getArgument<Double>(0)
            podAnswer().onStart {
                bolusCommands++
                // The first one is the basal correction
                if (bolusCommands == 1) plugin.stopBolusDelivering()
                // Given in full by the next status read. Its record is the last one made.
                lastBolus = OmnipodDashPodStateManager.LastBolus(0, units, 0.0, true, records.size.toLong(), BolusType.DEFAULT)
            }
        }
        whenever(manager.stopBolus(any())).thenAnswer { podAnswer() }
        // Shown while the end of a bolus is read
        doReturn("checking").whenever(rh).gs(OmnipodDashStrings.checking_delivery_status)
        plugin.executeCustomCommand(CommandDeliverBasalCorrection())

        val result = plugin.deliverTreatment(DetailedBolusInfo().also { it.insulin = 0.05 })

        assertThat(bolusCommands).isEqualTo(2)
        assertWithMessage(result.comment).that(result.success).isTrue()
        assertThat(result.enacted).isTrue()
        assertThat(result.bolusDelivered).isWithin(0.00001).of(0.05)
    }

    /**
     * The queue shows the progress box of a user bolus from the time the bolus was queued. A basal correction that runs
     * before it must not write into that box. On a real Dash pod (2026-12-20) it showed "Delivering 0.05U" and
     * "Checking delivery status" under the title of the user's bolus.
     */
    @Test
    fun `a basal correction writes nothing into the bolus progress`() = runBlocking<Unit> {
        whenever(state.activationProgress).thenReturn(ActivationProgress.COMPLETED)
        whenever(state.needsBasalCorrection()).thenReturn(true)
        whenever(state.pulsesRemaining).thenReturn(null)
        var lastBolus: OmnipodDashPodStateManager.LastBolus? = null
        whenever(state.lastBolus).thenAnswer { lastBolus }
        whenever(manager.bolus(any(), any(), any())).thenAnswer {
            val units = it.getArgument<Double>(0)
            podAnswer().onStart {
                // Given in full by the next status read. Its record is the last one made.
                lastBolus = OmnipodDashPodStateManager.LastBolus(0, units, 0.0, true, records.size.toLong(), BolusType.BASAL_CORRECTION)
            }
        }
        doReturn("checking").whenever(rh).gs(OmnipodDashStrings.checking_delivery_status)

        val result = plugin.executeCustomCommand(CommandDeliverBasalCorrection())

        assertWithMessage(result.comment).that(result.success).isTrue()
        assertThat(result.enacted).isTrue()
        verifyNoInteractions(progress)
    }

    /** A pod with a fault can answer the deactivation with its alarm only. The user takes it off, so it must go. */
    @Test
    fun `a pod with a fault is removed though it did not take the deactivation`() {
        podTakes = false
        whenever(state.isPodKaput).thenReturn(true)

        val result = plugin.executeCustomCommand(CommandDeactivatePod())

        assertThat(result.success).isTrue()
        verify(manager).removeBond()
        verify(state).reset()
    }

    // endregion

    /**
     * The pod gives 4 bits of the number of the last programming command it took. A command with that same number,
     * lost on its way, would look taken at the next status read. So a status read comes first and moves the number.
     * It comes before the command is made: a status answer after that moment counts as the answer about the command.
     */
    @Test
    fun `a command that would get the number of the last programming command waits for a status read`() = runBlocking<Unit> {
        aTempBasalRuns()
        lastProgrammingNumber = 5
        nextNumber = 5

        val result = plugin.cancelTempBasal(true)

        assertThat(result.success).isTrue()
        assertThat(steps).containsExactly("status read", "command made", "command sent").inOrder()
    }

    @Test
    fun `a command with another number than the last programming command is sent with no status read`() = runBlocking<Unit> {
        aTempBasalRuns()
        lastProgrammingNumber = 5
        nextNumber = 7

        val result = plugin.cancelTempBasal(true)

        assertThat(result.success).isTrue()
        assertThat(steps).containsExactly("command made", "command sent").inOrder()
    }

    @Test
    fun `a pod with no status yet gets its command with no status read`() = runBlocking<Unit> {
        aTempBasalRuns()
        lastProgrammingNumber = null

        plugin.cancelTempBasal(true)

        assertThat(steps).containsExactly("command made", "command sent").inOrder()
    }

    @Test
    fun `a command is not made and not sent when the status read before it fails`() = runBlocking<Unit> {
        aTempBasalRuns()
        lastProgrammingNumber = 5
        nextNumber = 5
        statusReadAnswers = false

        val result = plugin.cancelTempBasal(true)

        assertThat(result.success).isFalse()
        assertThat(result.enacted).isFalse()
        assertThat(steps).containsExactly("status read")
        assertThat(active).isNull()
        assertThat(expectedTemp).isNotNull()
        verify(sync, never()).syncStopTemporaryBasalWithPumpId(any(), any(), any(), any(), any())
    }

    @Test
    fun `silencing the alerts with no answer is not a success`() {
        podAnswers = false

        val result = plugin.executeCustomCommand(CommandSilenceAlerts())

        assertThat(result.success).isFalse()
        assertThat(result.comment).isEqualTo("not confirmed")
    }

    @Test
    fun `silencing the alerts is a success when the pod confirmed it`() {
        val result = plugin.executeCustomCommand(CommandSilenceAlerts())

        assertThat(result.success).isTrue()
        assertThat(result.enacted).isTrue()
    }

    @Test
    fun `a test beep with no answer is not a success`() {
        podAnswers = false

        val result = plugin.executeCustomCommand(CommandPlayTestBeep())

        assertThat(result.success).isFalse()
        assertThat(result.comment).isEqualTo("not confirmed")
    }

    @Test
    fun `a test beep is a success when the pod confirmed it`() {
        val result = plugin.executeCustomCommand(CommandPlayTestBeep())

        assertThat(result.success).isTrue()
        assertThat(result.enacted).isTrue()
    }

    @Test
    fun `a resume with no answer is not a success`() {
        delivery = DeliveryStatus.SUSPENDED
        podAnswers = false

        val result = plugin.executeCustomCommand(CommandResumeDelivery())

        assertThat(result.success).isFalse()
        assertThat(result.comment).isEqualTo("resume unconfirmed")
    }

    @Test
    fun `the suspended alert counts as on when turning it off got no answer`() {
        podAnswers = false

        val result = plugin.executeCustomCommand(CommandDisableSuspendAlerts(rh))

        assertThat(result.success).isFalse()
        verify(state, never()).suspendAlertsEnabled = false
    }

    @Test
    fun `the suspended alert counts as off when the pod confirmed it`() {
        val result = plugin.executeCustomCommand(CommandDisableSuspendAlerts(rh))

        assertThat(result.success).isTrue()
        verify(state).suspendAlertsEnabled = false
    }

    @Test
    fun `alert settings the pod did not confirm are not stored as the pod's`() {
        podAnswers = false

        val result = plugin.executeCustomCommand(CommandUpdateAlertConfiguration())

        assertThat(result.success).isFalse()
        assertThat(expirationSettingsStored).isFalse()
        assertThat(reservoirSettingsStored).isFalse()
    }

    @Test
    fun `alert settings the pod confirmed are stored`() {
        val result = plugin.executeCustomCommand(CommandUpdateAlertConfiguration())

        assertThat(result.success).isTrue()
        assertThat(expirationSettingsStored).isTrue()
        assertThat(reservoirSettingsStored).isTrue()
    }

    /** A status read settles an alert command that got no answer when it was sent. */
    private suspend fun aStatusReadSettlesAnAlertCommand(success: Boolean) {
        val now = System.currentTimeMillis()
        val id = records.size.toLong() + 1
        records[id] = HistoryRecord(id, now, now, OmnipodCommandType.CONFIGURE_ALERTS, InitialResult.SENT, null, null, null, null)
        val command = OmnipodDashPodStateManager.ActiveCommand(
            1, 0, historyId = id, sendError = null,
            basalProgram = null, tempBasal = null, requestedBolus = null
        )
        insideItsCommand = false
        plugin.handleCommandConfirmation(CommandConfirmed(command, success))
        insideItsCommand = true
    }

    @Test
    fun `alert settings confirmed inside their command are not sent again`() = runBlocking<Unit> {
        plugin.executeCustomCommand(CommandUpdateAlertConfiguration())

        verify(queue, never()).customCommand(any<CommandUpdateAlertConfiguration>())
    }

    @Test
    fun `alert settings are sent again when a status read finds the pod did not take them`() = runBlocking<Unit> {
        aStatusReadSettlesAnAlertCommand(success = false)

        verify(queue, times(1)).customCommand(any<CommandUpdateAlertConfiguration>())
    }

    @Test
    fun `alert settings are sent again when a status read finds the pod took them, to store them`() = runBlocking<Unit> {
        aStatusReadSettlesAnAlertCommand(success = true)

        verify(queue, times(1)).customCommand(any<CommandUpdateAlertConfiguration>())
    }

    @Test
    fun `alert settings are sent again three times at most, until the pod confirms them`() = runBlocking<Unit> {
        repeat(5) { aStatusReadSettlesAnAlertCommand(success = false) }
        verify(queue, times(3)).customCommand(any<CommandUpdateAlertConfiguration>())

        plugin.executeCustomCommand(CommandUpdateAlertConfiguration())
        aStatusReadSettlesAnAlertCommand(success = false)

        verify(queue, times(4)).customCommand(any<CommandUpdateAlertConfiguration>())
    }

    // region A status read compares the temp basal record of AAPS with what the pod reports
    // These tests are here for the pod and the records this class already has, not for an unconfirmed command.

    /** The record a discarded pod gets for its whole life. A settings import can bring such a pod back. */
    private fun aapsHasANoDeliveryRecord() {
        expectedTemp = PumpSync.PumpState.TemporaryBasal(
            System.currentTimeMillis() - 60000, 80 * 60 * 60000L, 0.0, true, PumpSync.TemporaryBasalType.PUMP_SUSPEND, 1, 1
        )
    }

    private suspend fun readStatus() {
        doReturn("out of sync").whenever(rh).gs(OmnipodDashStrings.temp_basal_out_of_sync)
        whenever(manager.getStatus(any())).thenAnswer { podAnswer() }
        whenever(state.activationProgress).thenReturn(ActivationProgress.COMPLETED)
        plugin.getPumpStatus("KeepAlive")
    }

    @Test
    fun `a status read with no open command does not update a command`() = runBlocking<Unit> {
        readStatus()

        verify(history, never()).updateFromState(any())
        verify(state, never()).updateActiveCommand()
    }

    @Test
    fun `a status read confirms a command that is still open`() = runBlocking<Unit> {
        val now = System.currentTimeMillis()
        records[1] = HistoryRecord(1, now, now, OmnipodCommandType.PLAY_TEST_BEEP, InitialResult.SENT, null, null, null, null)
        active = OmnipodDashPodStateManager.ActiveCommand(
            1, 0, historyId = 1, sendError = null, basalProgram = null, tempBasal = null, requestedBolus = null
        )

        readStatus()

        verify(history).updateFromState(any())
        assertThat(active).isNull()
    }

    /** A temp basal that was set with the type of a pump suspend runs on the pod, and its record is right. */
    @Test
    fun `the record of a temp basal the driver set as a pump suspend stays`() = runBlocking<Unit> {
        val start = System.currentTimeMillis() - 60000
        expectedTemp = PumpSync.PumpState.TemporaryBasal(start, 30 * 60000L, 0.0, true, PumpSync.TemporaryBasalType.PUMP_SUSPEND, 1, 1)
        whenever(state.tempBasal).thenReturn(OmnipodDashPodStateManager.TempBasal(start, 0.0, 30))
        delivery = DeliveryStatus.TEMP_BASAL_ACTIVE

        readStatus()

        assertThat(expectedTemp).isNotNull()
        verify(manager, never()).stopTempBasal(any())
    }

    @Test
    fun `a no-delivery record of a pod that runs a temp basal is ended, and the temp basal is cancelled on the pod`() = runBlocking<Unit> {
        aapsHasANoDeliveryRecord()
        delivery = DeliveryStatus.TEMP_BASAL_ACTIVE

        readStatus()

        assertThat(expectedTemp).isNull()
        verify(manager).stopTempBasal(any())
        assertThat(delivery).isEqualTo(DeliveryStatus.BASAL_ACTIVE)
    }

    @Test
    fun `a no-delivery record of a pod that gives its basal is ended, and no command is sent`() = runBlocking<Unit> {
        aapsHasANoDeliveryRecord()
        delivery = DeliveryStatus.BASAL_ACTIVE

        readStatus()

        assertThat(expectedTemp).isNull()
        verify(manager, never()).stopTempBasal(any())
    }

    @Test
    fun `the no-delivery record stays while the pod is stopped, and for a pod that does not run`() = runBlocking<Unit> {
        aapsHasANoDeliveryRecord()
        delivery = DeliveryStatus.SUSPENDED
        readStatus()

        delivery = DeliveryStatus.TEMP_BASAL_ACTIVE
        whenever(state.isPodRunning).thenReturn(false)
        readStatus()

        assertThat(expectedTemp).isNotNull()
        verify(sync, never()).syncStopTemporaryBasalWithPumpId(any(), any(), any(), any(), any())
        verify(manager, never()).stopTempBasal(any())
    }

    @Test
    fun `the record of a temp basal the pod still runs stays`() = runBlocking<Unit> {
        aTempBasalRuns()

        readStatus()

        assertThat(expectedTemp).isNotNull()
        verify(manager, never()).stopTempBasal(any())
    }

    // endregion

    // region an activation that fails tells why

    @Test
    fun `part 1 of an activation that cannot connect says so`() {
        doReturn("failed to connect").whenever(rh).gs(OmnipodDashStrings.omnipod_dash_failed_to_connect)
        whenever(manager.activatePodPart1(anyOrNull())).thenReturn(flow { throw FailedToConnectException("no answer") })

        val result = plugin.executeCustomCommand(CommandInitializePod())

        assertThat(result.success).isFalse()
        assertThat(result.comment).isEqualTo("failed to connect")
    }

    @Test
    fun `part 1 of an activation that finds two pods says so`() {
        doReturn("too many pods").whenever(rh).gs(OmnipodDashStrings.omnipod_dash_found_too_many_pods)
        whenever(manager.activatePodPart1(anyOrNull())).thenReturn(flow { throw ScanFailFoundTooManyException(emptyList()) })

        val result = plugin.executeCustomCommand(CommandInitializePod())

        assertThat(result.comment).isEqualTo("too many pods")
    }

    @Test
    fun `part 2 of an activation that loses the link says so`() {
        doReturn("connection lost").whenever(rh).gs(OmnipodDashStrings.omnipod_dash_connection_lost)
        whenever(manager.activatePodPart2(any(), anyOrNull(), anyOrNull())).thenReturn(flow { throw NotConnectedException("gone") })

        val result = plugin.executeCustomCommand(CommandInsertCannula())

        assertThat(result.success).isFalse()
        assertThat(result.comment).isEqualTo("connection lost")
    }

    @Test
    fun `an activation error without a text of its own gives the general text`() {
        doReturn("general error").whenever(rh).gs(OmnipodDashStrings.omnipod_dash_generic_error)
        whenever(manager.activatePodPart1(anyOrNull())).thenReturn(flow { throw IllegalStateException("odd") })

        val result = plugin.executeCustomCommand(CommandInitializePod())

        assertThat(result.comment).isEqualTo("general error")
    }

    // endregion
}
