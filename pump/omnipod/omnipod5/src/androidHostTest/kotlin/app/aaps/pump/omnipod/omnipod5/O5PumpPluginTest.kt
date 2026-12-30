package app.aaps.pump.omnipod.omnipod5
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.keys.interfaces.BooleanNonPreferenceKey
import app.aaps.core.keys.interfaces.IntNonPreferenceKey
import app.aaps.core.keys.interfaces.StringNonPreferenceKey
import app.aaps.core.keys.interfaces.TextRef.Companion.withArgs
import app.aaps.core.ui.compose.pump.BleReadyCheck

import app.aaps.core.data.pump.defs.ManufacturerType
import app.aaps.core.data.model.BS
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.interfaces.protection.ProtectionCheck
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.PumpProfile
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.plugin.OwnDatabasePlugin
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.omnipod.common.OmnipodCommonStrings
import app.aaps.pump.omnipod.common.OmnipodCommonStringsValues
import app.aaps.pump.omnipod.common.alerts.OmnipodAlertKind
import app.aaps.pump.omnipod.common.alerts.OmnipodAlerts
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PdmFaultCategory
import app.aaps.pump.omnipod.common.keys.DashStringNonPreferenceKey
import app.aaps.pump.omnipod.omnipod5.history.database.HistoryRecordDao
import app.aaps.pump.omnipod.omnipod5.ui.compose.O5PodFaultTexts
import app.aaps.shared.tests.RecordingAlerts
import app.aaps.shared.tests.generatedTextResolver
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.verifyBlocking
import org.mockito.verification.VerificationMode
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.queue.CustomCommand
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.O5BleManager
import app.aaps.pump.omnipod.common.bledriver.event.PodEvent
import app.aaps.pump.omnipod.common.bledriver.comm.exceptions.MessageIOException
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ActivationProgress
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BasalProgram
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlarmType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlertType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.DeliveryStatus
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodStatus
import app.aaps.pump.omnipod.common.bledriver.pod.command.DeactivateCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.StopDeliveryCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.SuspendDeliveryCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.GetStatusCommand
import app.aaps.pump.omnipod.common.bledriver.pod.response.AlarmStatusResponse
import app.aaps.pump.omnipod.common.bledriver.pod.command.ProgramBasalCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.ProgramBolusCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.ProgramTempBasalCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.ProgramAlertsCommand
import app.aaps.pump.omnipod.common.bledriver.pod.command.base.Command
import app.aaps.core.interfaces.queue.Command.CommandType
import app.aaps.pump.omnipod.common.queue.command.CommandDeactivatePod
import app.aaps.pump.omnipod.common.queue.command.CommandDeliverBasalCorrection
import app.aaps.pump.omnipod.common.queue.command.CommandDisableSuspendAlerts
import app.aaps.pump.omnipod.common.queue.command.CommandHandleTimeChange
import app.aaps.pump.omnipod.omnipod5.queue.command.CommandPairNewPod
import app.aaps.pump.omnipod.common.queue.command.CommandPlayTestBeep
import app.aaps.pump.omnipod.common.queue.command.CommandResumeDelivery
import app.aaps.pump.omnipod.common.queue.command.CommandSilenceAlerts
import app.aaps.pump.omnipod.common.queue.command.CommandSuspendDelivery
import app.aaps.pump.omnipod.common.queue.command.CommandUpdateAlertConfiguration
import app.aaps.pump.omnipod.common.util.mapProfileToBasalProgram
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.state.O5PodStateManager
import app.aaps.pump.omnipod.omnipod5.history.O5History
import app.aaps.pump.omnipod.omnipod5.history.database.O5HistoryDatabase
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.pair.O5RegistrationData
import app.aaps.pump.omnipod.omnipod5.keys.O5StringNonPreferenceKey
import app.aaps.shared.tests.TestBaseWithProfile
import com.google.common.truth.Truth.assertThat
import io.reactivex.rxjava3.core.Observable
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.Mock
import org.mockito.kotlin.after
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.atLeast
import org.mockito.kotlin.eq
import org.mockito.kotlin.argThat
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.timeout
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.util.EnumSet

/**
 * Covers the safety-relevant gating logic and simple property surface of [O5PumpPlugin] -
 * not exhaustive RxJava-flow coverage (no other pump plugin in this codebase unit-tests its
 * full blocking-RxJava dosing flow either, see `OmnipodErosPumpPluginTest`
 * for the closest precedent). Focus: the gates that must reject
 * *before* any BLE command is sent (reservoir check, bolus-already-in-progress check,
 * no-op temp-basal-cancel), the `isBusy()`/`isConnected()`/`isInitialized()` state
 * transitions (the exact thing that caused the queue-deadlock bug during development), and
 * `executeCustomCommand` routing.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class O5PumpPluginTest : TestBaseWithProfile() {

    @Mock lateinit var bleManager: O5BleManager
    @Mock lateinit var podStateManager: O5PodStateManager
    @Mock lateinit var pumpSync: PumpSync
    @Mock lateinit var commandQueue: CommandQueue
    @Mock lateinit var bolusProgressData: BolusProgressData
    @Mock lateinit var protectionCheck: ProtectionCheck
    @Mock lateinit var bleReadyCheck: BleReadyCheck
    @Mock lateinit var central: BleCentral
    @Mock lateinit var history: O5History
    @Mock lateinit var historyDatabase: O5HistoryDatabase

    private lateinit var plugin: O5PumpPlugin
    private val alerts = RecordingAlerts()

    @BeforeEach
    fun setup() {
        // The real English text of every string no test stubs. The stubs below and in the tests answer first.
        val texts = generatedTextResolver("omnipod5" to Omnipod5StringsValues::textOf, "omnipodCommon" to OmnipodCommonStringsValues::textOf)
        doAnswer { texts.gs(it.getArgument<TextRef>(0)) }.whenever(rh).gs(any<TextRef>())
        // The raise times OmnipodAlerts keeps between app starts
        var raisedAt = ""
        whenever(preferences.get(DashStringNonPreferenceKey.AlertsRaisedAt)).thenAnswer { raisedAt }
        doAnswer { raisedAt = it.getArgument(1); null }.whenever(preferences).put(eq(DashStringNonPreferenceKey.AlertsRaisedAt), any<String>())
        plugin = O5PumpPlugin(
            aapsLogger, rh, preferences, commandQueue, bleManager, podStateManager, history, pumpSync,
            notificationManager, pumpEnactResultProvider, bolusProgressData, protectionCheck, bleReadyCheck, central, config, historyDatabase,
            OmnipodAlerts(alerts, preferences, dateUtil, aapsLogger), TestO5Clock()
        )
        // No status read yet. A mock would give 0, the number of the next command, and each dose command would read the
        // status first (avoidSequenceClash). The tests that need the number set it.
        whenever(podStateManager.sequenceNumberOfLastProgrammingCommand).thenReturn(null)
        // A mock would give 0, a controller this phone has no certificate of
        whenever(podStateManager.controllerId).thenReturn(null)
        // A mock would give 0, a pod that stopped in 1970
        whenever(podStateManager.deliveryStoppedAt).thenReturn(null)
        whenever { pumpSync.syncTemporaryBasalWithPumpId(any(), any(), any(), any(), anyOrNull(), any(), any(), any()) }.thenReturn(true)
        doReturn("Not enough insulin").whenever(rh).gs(Omnipod5Strings.omnipod_5_error_not_enough_insulin)
        doReturn("Bolus already in progress").whenever(rh).gs(Omnipod5Strings.omnipod_5_error_bolus_already_in_progress)
        doReturn("Extended bolus not supported").whenever(rh).gs(Omnipod5Strings.omnipod_5_error_extended_bolus_not_supported)
        doReturn("Unsupported custom command: %1\$s").whenever(rh).gs(OmnipodCommonStrings.omnipod_common_error_unsupported_custom_command)
        doReturn("No active profile").whenever(rh).gs(Omnipod5Strings.omnipod_5_error_no_active_profile)
        doReturn("No active alerts").whenever(rh).gs(Omnipod5Strings.omnipod_5_error_no_active_alerts)
        doReturn("Earlier dose unconfirmed").whenever(rh).gs(Omnipod5Strings.omnipod_5_error_unresolved_dose_pending)
        doReturn("Temp basal cancellation is uncertain").whenever(rh).gs(Omnipod5Strings.omnipod_5_error_cancel_temp_basal_result_is_uncertain)
        doReturn("Bolus delivery is uncertain").whenever(rh).gs(Omnipod5Strings.omnipod_5_error_bolus_delivery_status_uncertain)
        doReturn("Basal profile update is uncertain").whenever(rh).gs(Omnipod5Strings.omnipod_5_error_setting_basal_profile_might_have_failed)
        doReturn("Pod Fault: %1\$03d %2\$s").whenever(rh).gs(OmnipodCommonStrings.omnipod_common_pod_status_pod_fault_description)
        doReturn("Ref: %1\$s").whenever(rh).gs(OmnipodCommonStrings.omnipod_common_pdm_ref)
        whenever { history.createRecord(any(), any(), any(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull()) }.thenReturn(1L)
        // A command that opens the link itself finds it open.
        whenever(bleManager.connect(any(), any())).thenPlay(Observable.empty())
    }


    /**
     * A settings export holds only the keys a plugin lists. Without the pod state in it, a restore on a new phone lost
     * the running pod (seen on a real pod, 2026-12-13). The registration data is listed but stays out of the export.
     */
    @Test
    fun `a settings export holds the pod state but not the registration data`() {
        assertThat(plugin.ownPreferences).contains(O5StringNonPreferenceKey.PodState)
        assertThat(O5StringNonPreferenceKey.PodState.exportable).isTrue()
        assertThat(plugin.ownPreferences).contains(O5StringNonPreferenceKey.RegistrationData)
        assertThat(O5StringNonPreferenceKey.RegistrationData.exportable).isFalse()
    }

    /**
     * The activation runs as commands of the queue. A busy pump would keep the queue from running them, so the
     * pump is never busy, also not part way through the activation.
     */
    @Test
    fun `the pump is not busy at any point of the activation`() {
        whenever(bleManager.isActivationRunning).thenReturn(true)
        for (progress in listOf(ActivationProgress.NOT_STARTED, ActivationProgress.GOT_POD_VERSION, ActivationProgress.COMPLETED)) {
            whenever(podStateManager.activationProgress).thenReturn(progress)
            assertThat(plugin.isBusy()).isFalse()
        }
    }

    @Test
    fun `disconnect does not close the link while an activation step is running`() {
        whenever(bleManager.isActivationRunning).thenReturn(true)

        plugin.disconnect("Queue empty")

        verify(bleManager, never()).disconnect(any<Boolean>())
    }

    /** The queue is empty while the user puts the pod on. Closing the link there breaks the pairing (Dash #5219). */
    @Test
    fun `disconnect does not close the link between the two parts of the activation`() {
        whenever(bleManager.isActivationRunning).thenReturn(false)
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.PHASE_1_COMPLETED)

        plugin.disconnect("Queue empty")

        verify(bleManager, never()).disconnect(any<Boolean>())
    }

    @Test
    fun `disconnect closes the link when no activation is running`() {
        whenever(bleManager.isActivationRunning).thenReturn(false)
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.COMPLETED)

        plugin.disconnect("Queue empty")

        verify(bleManager).disconnect(false)
    }

    @Test
    fun `isInitialized is true only when activation is fully completed`() {
        whenever(podStateManager.isPodRunning).thenReturn(true)
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.COMPLETED)
        assertThat(plugin.isInitialized()).isTrue()

        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.PRIME_COMPLETED)
        assertThat(plugin.isInitialized()).isFalse()
    }

    @Test
    fun `isInitialized is false once an activated pod stops running - faulted or deactivated`() {
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.COMPLETED)
        whenever(podStateManager.isPodRunning).thenReturn(false)

        assertThat(plugin.isInitialized()).isFalse()
    }

    @Test
    fun `isConnected is true when unpaired - nothing to connect to yet`() {
        whenever(podStateManager.ltk).thenReturn(null)
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.NOT_STARTED)

        assertThat(plugin.isConnected()).isTrue()
    }

    /**
     * On a real pod a pairing was stored and the first activation step then failed. The queue saw "paired and not
     * connected", connected by itself before the retry, failed, and the retry never ran. The activation commands
     * open the link themselves, so the queue is told the link is up until the activation is complete.
     */
    @Test
    fun `isConnected is true for a pod that is paired but not yet activated`() {
        whenever(podStateManager.ltk).thenReturn(byteArrayOf(1))
        whenever(podStateManager.bluetoothConnectionState).thenReturn(O5PodStateManager.BluetoothConnectionState.DISCONNECTED)
        for (progress in listOf(ActivationProgress.NOT_STARTED, ActivationProgress.GOT_POD_VERSION, ActivationProgress.PHASE_1_COMPLETED)) {
            whenever(podStateManager.activationProgress).thenReturn(progress)
            assertThat(plugin.isConnected()).isTrue()
        }
    }

    @Test
    fun `isConnected reflects bluetoothConnectionState once the pod is activated`() {
        whenever(podStateManager.ltk).thenReturn(byteArrayOf(1))
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.COMPLETED)
        whenever(podStateManager.bluetoothConnectionState).thenReturn(O5PodStateManager.BluetoothConnectionState.CONNECTED)
        assertThat(plugin.isConnected()).isTrue()

        whenever(podStateManager.bluetoothConnectionState).thenReturn(O5PodStateManager.BluetoothConnectionState.DISCONNECTED)
        assertThat(plugin.isConnected()).isFalse()
    }


    @Test
    fun `deliverTreatment rejects carbs`() {
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { plugin.deliverTreatment(DetailedBolusInfo().also { it.carbs = 5.0; it.insulin = 1.0 }) }
        }
    }

    @Test
    fun `deliverTreatment rejects non-positive insulin`() {
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { plugin.deliverTreatment(DetailedBolusInfo().also { it.carbs = 0.0; it.insulin = 0.0 }) }
        }
    }

    @Test
    fun `deliverTreatment rejects a bolus larger than the reservoir without sending any command`() {
        // A pod the phone has the key of, with 1 U left: the reservoir is what refuses the bolus, not a missing pod.
        whenever(podStateManager.ltk).thenReturn(ByteArray(16))
        whenever(podStateManager.reservoirPulsesRemaining).thenReturn(20)
        whenever(podStateManager.lastStatusResponseReceived).thenReturn(System.currentTimeMillis())
        whenever(podStateManager.lastBolusStartTime).thenReturn(null)
        whenever(podStateManager.lastBolusRequestedUnits).thenReturn(null)
        whenever(podStateManager.deliveryStatus).thenReturn(DeliveryStatus.BASAL_ACTIVE)

        val result = runBlocking {
            plugin.deliverTreatment(DetailedBolusInfo().also { it.carbs = 0.0; it.insulin = 5.0 })
        }

        assertThat(result.success).isFalse()
        assertThat(result.enacted).isFalse()
        assertThat(result.bolusDelivered).isEqualTo(0.0)
        verify(bleManager, never()).sendCommand(any(), any(), any())
    }

    @Test
    fun `deliverTreatment rejects when a bolus is already delivering without sending any command`() {
        whenever(podStateManager.ltk).thenReturn(ByteArray(16))
        whenever(podStateManager.reservoirPulsesRemaining).thenReturn(2000)
        whenever(podStateManager.lastStatusResponseReceived).thenReturn(System.currentTimeMillis())
        whenever(podStateManager.lastBolusStartTime).thenReturn(null)
        whenever(podStateManager.lastBolusRequestedUnits).thenReturn(null)
        whenever(podStateManager.deliveryStatus).thenReturn(DeliveryStatus.BOLUS_AND_BASAL_ACTIVE)

        val result = runBlocking {
            plugin.deliverTreatment(DetailedBolusInfo().also { it.carbs = 0.0; it.insulin = 1.0 })
        }

        assertThat(result.success).isFalse()
        assertThat(result.enacted).isFalse()
        verify(bleManager, never()).sendCommand(any(), any(), any())
    }


    @Test
    fun `setTempBasalPercent is unsupported`() {
        assertThrows(IllegalStateException::class.java) {
            runBlocking { plugin.setTempBasalPercent(80, 30, false, PumpSync.TemporaryBasalType.NORMAL) }
        }
    }

    @Test
    fun `cancelTempBasal is a no-op when nothing is running - never touches the pod`() {
        whenever(podStateManager.deliveryStatus).thenReturn(DeliveryStatus.BASAL_ACTIVE)

        val result = runBlocking {
            whenever(pumpSync.expectedPumpState()).thenReturn(
                PumpSync.PumpState(temporaryBasal = null, extendedBolus = null, bolus = null, profile = null, serialNumber = "")
            )
            plugin.cancelTempBasal(false)
        }

        assertThat(result.success).isTrue()
        assertThat(result.enacted).isFalse()
        verify(bleManager, never()).sendCommand(any(), any(), any())
    }


    @Test
    fun `executeCustomCommand pairs a new pod for CommandPairNewPod`() {
        whenever(bleManager.pairNewPod(any())).thenPlay(Observable.empty<PodEvent>())

        val result = plugin.executeCustomCommand(CommandPairNewPod())

        assertThat(result).isNotNull()
        assertThat(result.success).isTrue()
        assertThat(result.enacted).isTrue()
        verify(bleManager).pairNewPod(any())
    }

    @Test
    fun `executeCustomCommand rejects an unrecognized custom command`() {
        val unknown = object : CustomCommand {
            override val statusDescription = "UNKNOWN"
        }

        val result = plugin.executeCustomCommand(unknown)

        assertThat(result).isNotNull()
        assertThat(result.success).isFalse()
        assertThat(result.enacted).isFalse()
    }

    @Test
    fun `executeCustomCommand deactivates the pod for CommandDeactivatePod`() {
        whenever(podStateManager.podId).thenReturn(12345L)
        whenever(bleManager.sendCommand(any(), any(), any())).thenPlay(Observable.empty())

        val result = plugin.executeCustomCommand(CommandDeactivatePod())

        assertThat(result.success).isTrue()
        assertThat(result.enacted).isTrue()
        verify(bleManager).sendCommand(any(), any(), any())
        verify(podStateManager).reset()
    }

    // What the overview shows of a pod goes with the pod (nightscout/AndroidAPS#5566)

    /** A status read of a pod with 4 U left and a last bolus, so the plugin shows both. */
    private suspend fun aPodWithFourUnitsIsShown() {
        stubStatusReadOfAPodWithATempBasal(startedMinutesAgo = 5)
        // A reset leaves a pod state with nothing in it.
        var podGone = false
        doAnswer { podGone = true; null }.whenever(podStateManager).reset()
        whenever(podStateManager.ltk).thenAnswer { if (podGone) null else ByteArray(16) }
        whenever(podStateManager.reservoirPulsesRemaining).thenAnswer { if (podGone) null else 80.toShort() }
        whenever(podStateManager.lastBolusStartTime).thenAnswer { if (podGone) null else 1_000L }
        whenever(podStateManager.lastBolusRequestedUnits).thenAnswer { if (podGone) null else 2.0 }
        whenever(pumpSync.expectedPumpState()).thenReturn(pumpState())
        plugin.getPumpStatus("KeepAlive")
        assertThat(plugin.reservoirLevel.value?.cU).isWithin(0.001).of(4.0)
        assertThat(plugin.lastBolusTime.value).isEqualTo(1_000L)
    }

    @Test
    fun `a discarded pod is no longer shown`() = runBlocking<Unit> {
        aPodWithFourUnitsIsShown()

        plugin.removeDiscardedPod()

        assertThat(plugin.reservoirLevel.value?.cU).isEqualTo(0.0)
        assertThat(plugin.lastBolusTime.value).isNull()
        assertThat(plugin.lastBolusAmount.value).isNull()
    }

    @Test
    fun `a deactivated pod is no longer shown`() = runBlocking<Unit> {
        aPodWithFourUnitsIsShown()

        val result = plugin.executeCustomCommand(CommandDeactivatePod())

        assertThat(result.success).isTrue()
        assertThat(plugin.reservoirLevel.value?.cU).isEqualTo(0.0)
        assertThat(plugin.lastBolusTime.value).isNull()
    }

    /** A pod that has not reported its reservoir has more than 50 U; only no pod at all is 0 U. */
    @Test
    fun `a pod that has not reported its reservoir is shown as over 50 U`() = runBlocking<Unit> {
        stubStatusReadOfAPodWithATempBasal(startedMinutesAgo = 5)
        // A mock answers 0 for a number, and a pod above 50 U reports none.
        whenever(podStateManager.reservoirPulsesRemaining).thenReturn(null)
        whenever(pumpSync.expectedPumpState()).thenReturn(pumpState())

        plugin.getPumpStatus("KeepAlive")

        assertThat(plugin.reservoirLevel.value?.cU).isGreaterThan(50.0)
    }

    @Test
    fun `deactivation cancels all delivery first for a running pod`() {
        stubPodReadyForPreDeactivationCancel()
        whenever(podStateManager.podId).thenReturn(12345L)
        var deactivated = false
        whenever(podStateManager.isPodKaput).thenAnswer { deactivated }
        val sentCommands = mutableListOf<Command>()
        whenever(bleManager.sendCommand(any(), any(), any())).thenPlay {
            val command = it.getArgument<Command>(0)
            sentCommands += command
            if (command is DeactivateCommand) deactivated = true
            Observable.empty<PodEvent>()
        }

        val result = plugin.executeCustomCommand(CommandDeactivatePod())

        assertThat(result.success).isTrue()
        assertThat(sentCommands).hasSize(2)
        val cancelAll = requireNotNull(sentCommands[0] as? StopDeliveryCommand)
        assertThat(cancelAll.toString()).contains("deliveryType=ALL")
        assertThat(cancelAll.toString()).contains("beepType=SILENT")
        assertThat(sentCommands[1]).isInstanceOf(DeactivateCommand::class.java)
    }

    @Test
    fun `deactivation reads an existing fault and announces it without ringing`() = runBlocking {
        val alarm = AlarmType.ALARM_OCCLUDED
        val description = "Pod Fault: 020 $alarm"
        var deactivated = false
        var faultRead = false
        whenever(podStateManager.podId).thenReturn(12345L)
        whenever(podStateManager.isPodKaput).thenReturn(true)
        whenever(podStateManager.podStatus).thenAnswer { if (deactivated) PodStatus.DEACTIVATED else PodStatus.ALARM }
        whenever(podStateManager.alarmType).thenAnswer { if (faultRead) alarm else null }
        doReturn(description).whenever(rh).gs(OmnipodCommonStrings.omnipod_common_pod_status_pod_fault_description, alarm.code, alarm.toString())
        // The queue counts the deactivation that runs
        whenever(commandQueue.isCustomCommandInQueue(CommandDeactivatePod::class)).thenReturn(true)
        val sentCommands = mutableListOf<Command>()
        whenever(bleManager.sendCommand(any(), any(), any())).thenPlay {
            val command = it.getArgument<Command>(0)
            sentCommands += command
            if (command is GetStatusCommand) {
                assertThat(deactivated).isFalse()
                assertThat(it.arguments[1]).isEqualTo(AlarmStatusResponse::class)
                faultRead = true
            }
            if (command is DeactivateCommand) deactivated = true
            Observable.empty<PodEvent>()
        }

        val result = plugin.executeCustomCommand(CommandDeactivatePod())

        assertThat(result.success).isTrue()
        assertThat(sentCommands).hasSize(2)
        assertThat(sentCommands[0]).isInstanceOf(GetStatusCommand::class.java)
        assertThat(sentCommands[1]).isInstanceOf(DeactivateCommand::class.java)
        val order = inOrder(bleManager, podStateManager)
        order.verify(bleManager).sendCommand(argThat { this is GetStatusCommand }, eq(AlarmStatusResponse::class), any())
        order.verify(bleManager).sendCommand(argThat { this is DeactivateCommand }, any(), any())
        order.verify(podStateManager).reset()
        // The user is already changing the pod: no alert, but the history says why insulin stopped
        assertThat(alerts.raised).isEmpty()
        verify(pumpSync, timeout(2_000)).insertAnnouncement(eq(description), any<Long>(), eq(PumpType.OMNIPOD_5), eq("12345"))
    }

    @Test
    fun `failed deactivation still reads a newly reported fault`() {
        whenever(podStateManager.podId).thenReturn(12345L)
        whenever(podStateManager.isSuspended).thenReturn(true)
        var faulted = false
        whenever(podStateManager.isPodKaput).thenAnswer { faulted }
        whenever(podStateManager.podStatus).thenAnswer { if (faulted) PodStatus.ALARM else PodStatus.RUNNING_ABOVE_MIN_VOLUME }
        doReturn("Failed to deactivate pod").whenever(rh).gs(Omnipod5Strings.omnipod_5_error_failed_to_deactivate_pod)
        val sentCommands = mutableListOf<Command>()
        whenever(bleManager.sendCommand(any(), any(), any())).thenPlay {
            val command = it.getArgument<Command>(0)
            sentCommands += command
            if (command is DeactivateCommand) {
                faulted = true
                Observable.error<PodEvent>(RuntimeException("deactivation failed"))
            } else {
                Observable.empty<PodEvent>()
            }
        }

        val result = plugin.executeCustomCommand(CommandDeactivatePod())

        assertThat(result.success).isFalse()
        assertThat(sentCommands).hasSize(2)
        assertThat(sentCommands[0]).isInstanceOf(DeactivateCommand::class.java)
        assertThat(sentCommands[1]).isInstanceOf(GetStatusCommand::class.java)
        verify(bleManager).sendCommand(argThat { this is GetStatusCommand }, eq(AlarmStatusResponse::class), any())
        verify(podStateManager, never()).reset()
    }

    /**
     * Seen on a real pod with fault 0x31 (firmware 7.5.1) on 2026-12-16: it answered the deactivation with its alarm
     * status, which said "deactivated". The link puts that answer into the pod state and then reports an error,
     * because every alarm status is an error for it. The driver took the error as a failed deactivation, so the wizard
     * offered only "Discard Pod" for a pod that was deactivated.
     */
    @Test
    fun `a faulted pod that answers the deactivation with its alarm status is deactivated`() {
        val alarm = AlarmType.ALARM_ILLEGAL_PUMP_STATE
        var deactivated = false
        whenever(podStateManager.podId).thenReturn(12345L)
        whenever(podStateManager.isPodKaput).thenReturn(true)
        whenever(podStateManager.podStatus).thenAnswer { if (deactivated) PodStatus.DEACTIVATED else PodStatus.ALARM }
        whenever(podStateManager.alarmType).thenReturn(alarm)
        doReturn("Pod Fault: 049 $alarm").whenever(rh).gs(OmnipodCommonStrings.omnipod_common_pod_status_pod_fault_description, alarm.code, alarm.toString())
        whenever(commandQueue.isCustomCommandInQueue(CommandDeactivatePod::class)).thenReturn(true)
        whenever(bleManager.sendCommand(any(), any(), any())).thenPlay {
            if (it.getArgument<Command>(0) is DeactivateCommand) {
                deactivated = true
                Observable.error<PodEvent>(MessageIOException("Could not read response: the pod reported a fault"))
            } else {
                Observable.empty<PodEvent>()
            }
        }

        val result = plugin.executeCustomCommand(CommandDeactivatePod())

        assertThat(result.success).isTrue()
        verify(podStateManager).reset()
    }

    @ParameterizedTest
    @ValueSource(strings = ["dose outcome uncertain", "suspended", "AAPS suspended", "faulted", "not running", "activation incomplete"])
    fun `deactivation skips cancel all unless the pod is ready`(condition: String) {
        stubPodReadyForPreDeactivationCancel()
        whenever(podStateManager.podId).thenReturn(12345L)
        when (condition) {
            "dose outcome uncertain" -> whenever(podStateManager.pendingDoseCommand).thenReturn(pendingBolus(4))
            "suspended" -> whenever(podStateManager.isSuspended).thenReturn(true)
            "AAPS suspended" -> whenever(podStateManager.deliverySuspended).thenReturn(true)
            "faulted" -> {
                whenever(podStateManager.alarmType).thenReturn(AlarmType.ALARM_OCCLUDED)
                whenever(podStateManager.isPodKaput).thenReturn(true)
            }
            "not running" -> whenever(podStateManager.isPodRunning).thenReturn(false)
            "activation incomplete" -> whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.PRIME_COMPLETED)
            else -> error("Unknown deactivation condition: $condition")
        }
        val sentCommands = mutableListOf<Command>()
        whenever(bleManager.sendCommand(any(), any(), any())).thenPlay {
            sentCommands += it.getArgument<Command>(0)
            Observable.empty<PodEvent>()
        }

        val result = plugin.executeCustomCommand(CommandDeactivatePod())

        assertThat(result.success).isTrue()
        assertThat(sentCommands).hasSize(1)
        assertThat(sentCommands.single()).isInstanceOf(DeactivateCommand::class.java)
    }

    @Test
    fun `deactivation does not continue when cancel all fails`() {
        stubPodReadyForPreDeactivationCancel()
        whenever(podStateManager.podId).thenReturn(12345L)
        doReturn("Failed to deactivate pod").whenever(rh).gs(Omnipod5Strings.omnipod_5_error_failed_to_deactivate_pod)
        whenever(bleManager.sendCommand(any(), any(), any()))
            .thenPlay(Observable.error(RuntimeException("cancel all failed")))

        val result = plugin.executeCustomCommand(CommandDeactivatePod())

        assertThat(result.success).isFalse()
        verify(bleManager).sendCommand(argThat { this is StopDeliveryCommand }, any(), any())
        verify(bleManager, never()).sendCommand(argThat { this is DeactivateCommand }, any(), any())
        verify(podStateManager, never()).reset()
    }

    @Test
    fun `failed deactivation leaves a successfully stopped pod suspended`() = runBlocking {
        stubPodReadyForPreDeactivationCancel()
        whenever(podStateManager.podId).thenReturn(12345L)
        whenever(pumpSync.expectedPumpState()).thenReturn(pumpState())
        doReturn("Failed to deactivate pod").whenever(rh).gs(Omnipod5Strings.omnipod_5_error_failed_to_deactivate_pod)
        whenever(bleManager.sendCommand(any(), any(), any()))
            .thenPlay(Observable.empty<PodEvent>())
            .thenPlay(Observable.error(RuntimeException("deactivation failed")))

        val result = plugin.executeCustomCommand(CommandDeactivatePod())

        assertThat(result.success).isFalse()
        verify(podStateManager).deliverySuspended = true
        verify(pumpSync).syncTemporaryBasalWithPumpId(
            any(), argThat { cU == 0.0 }, any(), eq(true), eq(PumpSync.TemporaryBasalType.PUMP_SUSPEND),
            any(), eq(PumpType.OMNIPOD_5), eq("12345")
        )
        verify(podStateManager, never()).reset()
    }

    private fun stubPodReadyForPreDeactivationCancel() {
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.COMPLETED)
        whenever(podStateManager.isPodRunning).thenReturn(true)
        whenever(podStateManager.isPodKaput).thenReturn(false)
        whenever(podStateManager.isSuspended).thenReturn(false)
        whenever(podStateManager.deliverySuspended).thenReturn(false)
        whenever(podStateManager.pendingDoseCommand).thenReturn(null)
    }

    @Test
    fun `executeCustomCommand silences alerts for CommandSilenceAlerts when there are active alerts`() {
        whenever(podStateManager.podId).thenReturn(12345L)
        whenever(podStateManager.activeAlerts).thenReturn(java.util.EnumSet.of(AlertType.LOW_RESERVOIR))
        whenever(bleManager.sendCommand(any(), any(), any())).thenPlay(Observable.empty())

        val result = plugin.executeCustomCommand(CommandSilenceAlerts())

        assertThat(result.success).isTrue()
        assertThat(result.enacted).isTrue()
        verify(bleManager).sendCommand(any(), any(), any())
    }

    @Test
    fun `executeCustomCommand rejects CommandSilenceAlerts when there are no active alerts`() {
        whenever(podStateManager.activeAlerts).thenReturn(null)

        val result = plugin.executeCustomCommand(CommandSilenceAlerts())

        assertThat(result.success).isFalse()
        assertThat(result.enacted).isFalse()
        verify(bleManager, never()).sendCommand(any(), any(), any())
    }

    @Test
    fun `executeCustomCommand suspends delivery for CommandSuspendDelivery`() {
        whenever(podStateManager.podId).thenReturn(12345L)
        whenever(bleManager.sendCommand(any(), any(), any())).thenPlay(Observable.empty())

        val result = plugin.executeCustomCommand(CommandSuspendDelivery())

        assertThat(result.success).isTrue()
        assertThat(result.enacted).isTrue()
        verify(bleManager).sendCommand(any(), any(), any())
        verify(podStateManager).deliverySuspended = true
    }

    @Test
    fun `executeCustomCommand plays a test beep for CommandPlayTestBeep`() {
        whenever(podStateManager.podId).thenReturn(12345L)
        whenever(bleManager.sendCommand(any(), any(), any())).thenPlay(Observable.empty())

        val result = plugin.executeCustomCommand(CommandPlayTestBeep())

        assertThat(result.success).isTrue()
        assertThat(result.enacted).isTrue()
        verify(bleManager).sendCommand(any(), any(), any())
    }

    @Test
    fun `executeCustomCommand for CommandResumeDelivery fails cleanly when there is no active profile`() {
        runBlocking {
            whenever(pumpSync.expectedPumpState()).thenReturn(
                PumpSync.PumpState(temporaryBasal = null, extendedBolus = null, bolus = null, profile = null, serialNumber = "")
            )

            val result = plugin.executeCustomCommand(CommandResumeDelivery())

            assertThat(result.success).isFalse()
            assertThat(result.enacted).isFalse()
            verify(bleManager, never()).sendCommand(any(), any(), any())
        }
    }

    @Test
    fun `executeCustomCommand for CommandHandleTimeChange fails cleanly when there is no active profile`() {
        runBlocking {
            whenever(pumpSync.expectedPumpState()).thenReturn(
                PumpSync.PumpState(temporaryBasal = null, extendedBolus = null, bolus = null, profile = null, serialNumber = "")
            )

            val result = plugin.executeCustomCommand(CommandHandleTimeChange(true))

            assertThat(result.success).isFalse()
            assertThat(result.enacted).isFalse()
            verify(bleManager, never()).sendCommand(any(), any(), any())
        }
    }


    @Test
    fun `manufacturer and model are fixed and time handling supports an inactive pod`() {
        assertThat(plugin.manufacturer()).isEqualTo(ManufacturerType.Insulet)
        assertThat(plugin.model()).isEqualTo(PumpType.OMNIPOD_5)
        assertThat(plugin.canHandleDST()).isTrue()
        assertThat(plugin.isFakingTempsByExtendedBoluses).isFalse()
    }

    @Test
    fun `an active pod needs a known offset before disabling the old DST guard`() {
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.COMPLETED)
        whenever(podStateManager.isPodRunning).thenReturn(true)
        whenever(podStateManager.timeZoneOffset).thenReturn(null)
        assertThat(plugin.canHandleDST()).isFalse()
        whenever(podStateManager.timeZoneOffset).thenReturn(3600000)
        assertThat(plugin.canHandleDST()).isTrue()
    }

    @Test
    fun `serialNumber falls back to a placeholder before pairing`() {
        whenever(podStateManager.podId).thenReturn(null)
        assertThat(plugin.serialNumber()).isEqualTo("O5-unpaired")

        whenever(podStateManager.podId).thenReturn(4242L)
        assertThat(plugin.serialNumber()).isEqualTo("4242")
    }

    @Test
    fun `extended bolus is unsupported`() {
        val deliver = runBlocking { plugin.setExtendedBolus(1.0, 60) }
        assertThat(deliver.success).isFalse()

        val cancel = runBlocking { plugin.cancelExtendedBolus() }
        assertThat(cancel.success).isFalse()
    }


    @Test
    fun `isThisProfileSet is true before pairing - prevents premature basal-set attempts`() {
        whenever(podStateManager.ltk).thenReturn(null)
        whenever(podStateManager.isActivationCompleted).thenReturn(false)

        assertThat(plugin.isThisProfileSet(mock())).isTrue()
    }

    @Test
    fun `isThisProfileSet is true on a paired pod until the activation is complete - no basal write between the two steps`() {
        whenever(podStateManager.ltk).thenReturn(byteArrayOf(1))
        whenever(podStateManager.isActivationCompleted).thenReturn(false)
        // What a paired pod has between the two steps: no confirmed program yet. Without the activation check this
        // compares as "not set", and KeepAlive queues a write.
        whenever(podStateManager.basalProgram).thenReturn(null)

        assertThat(plugin.isThisProfileSet(flatProfile())).isTrue()
    }

    @Test
    fun `isThisProfileSet is false while delivery is suspended - a set is genuinely needed`() {
        whenever(podStateManager.ltk).thenReturn(byteArrayOf(1))
        whenever(podStateManager.isActivationCompleted).thenReturn(true)
        whenever(podStateManager.deliverySuspended).thenReturn(true)

        assertThat(plugin.isThisProfileSet(mock())).isFalse()
    }

    @Test
    fun `isThisProfileSet is true on a pod that has a fault or is deactivated - no profile write, so no second alarm`() {
        whenever(podStateManager.ltk).thenReturn(byteArrayOf(1))
        whenever(podStateManager.isActivationCompleted).thenReturn(true)
        // Such a pod is also suspended. Without the check this answers "not set", the keep-alive tries a write the
        // pod refuses, and "Profile not set in the pump" rings on top of the fault. isPodKaput is ALARM,
        // DEACTIVATED or an activation that timed out (PersistedO5PodStateManagerTest).
        whenever(podStateManager.deliverySuspended).thenReturn(true)
        whenever(podStateManager.isPodKaput).thenReturn(true)

        assertThat(plugin.isThisProfileSet(mock())).isTrue()
    }

    @Test
    fun `delivered basal reports the confirmed rounded program hour by hour`() {
        val profile = mock<PumpProfile>()
        whenever(profile.getBasalValues()).thenReturn(arrayOf(Profile.ProfileValue(0, 0.42), Profile.ProfileValue(6 * 3600, 0.43)))
        val program = mapProfileToBasalProgram(profile, PumpType.OMNIPOD_5)
        whenever(podStateManager.isActivationCompleted).thenReturn(true)
        whenever(podStateManager.basalProgram).thenReturn(program)

        val delivered = plugin.deliveredBasal()!!

        assertThat(delivered.map { it.timeAsSeconds }).containsExactlyElementsIn((0..23).map { it * 3600 }).inOrder()
        assertThat(delivered.map { it.value }).containsExactlyElementsIn((0..23).map { if (it < 6) 0.40 else 0.45 }).inOrder()
    }

    @Test
    fun `delivered basal averages half hour rates within each hour`() {
        val profile = mock<PumpProfile>()
        whenever(profile.getBasalValues()).thenReturn(arrayOf(Profile.ProfileValue(0, 0.40), Profile.ProfileValue(1800, 0.45)))
        val program = mapProfileToBasalProgram(profile, PumpType.OMNIPOD_5)
        whenever(podStateManager.isActivationCompleted).thenReturn(true)
        whenever(podStateManager.basalProgram).thenReturn(program)

        assertThat(plugin.deliveredBasal()!!.map { it.value })
            .containsExactlyElementsIn(listOf(0.425) + List(23) { 0.45 }).inOrder()
    }

    @Test
    fun `delivered basal is unknown before activation completes`() {
        whenever(podStateManager.isActivationCompleted).thenReturn(false)
        whenever(podStateManager.basalProgram).thenReturn(BasalProgram(listOf(BasalProgram.Segment(0, 48, 100))))

        assertThat(plugin.deliveredBasal()).isNull()
    }

    @Test
    fun `delivered basal is unknown before a program is confirmed`() {
        whenever(podStateManager.isActivationCompleted).thenReturn(true)
        whenever(podStateManager.basalProgram).thenReturn(null)

        assertThat(plugin.deliveredBasal()).isNull()
    }

    @Test
    fun `database reset clears the O5 history through OwnDatabasePlugin`() {
        val databasePlugin: OwnDatabasePlugin = plugin
        val dao = mock<HistoryRecordDao>()
        whenever(historyDatabase.historyRecordDao()).thenReturn(dao)

        databasePlugin.clearAllTables()

        verifyBlocking(dao) { deleteAll() }
    }


    @Test
    fun `executeCustomCommand rejects CommandUpdateAlertConfiguration when settings already match`() {
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.COMPLETED)
        whenever(podStateManager.syncedAlertSettings).thenReturn(
            O5PodStateManager.SyncedAlertSettings(
                expirationReminderEnabled = false, expirationReminderHours = 0,
                expirationAlarmEnabled = false, expirationAlarmHours = 0,
                lowReservoirAlertEnabled = false, lowReservoirAlertUnits = 0
            )
        )

        val result = plugin.executeCustomCommand(CommandUpdateAlertConfiguration())

        assertThat(result.success).isTrue()
        assertThat(result.enacted).isFalse()
        verify(bleManager, never()).sendCommand(any(), any(), any())
    }

    @Test
    fun `executeCustomCommand rejects CommandUpdateAlertConfiguration before activation completes`() {
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.PRIME_COMPLETED)

        val result = plugin.executeCustomCommand(CommandUpdateAlertConfiguration())

        assertThat(result.success).isTrue()
        assertThat(result.enacted).isFalse()
        verify(bleManager, never()).sendCommand(any(), any(), any())
    }

    @Test
    fun `executeCustomCommand pushes CommandUpdateAlertConfiguration when settings changed and records the sync`() {
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.COMPLETED)
        whenever(podStateManager.syncedAlertSettings).thenReturn(null)
        whenever(podStateManager.podId).thenReturn(12345L)
        whenever(podStateManager.podLifeInHours).thenReturn(80.toShort())
        whenever(podStateManager.minutesSinceActivation).thenReturn(60.toShort())
        whenever(podStateManager.lastStatusResponseReceived).thenReturn(System.currentTimeMillis())
        whenever(bleManager.sendCommand(any(), any(), any())).thenPlay(Observable.empty())

        val result = plugin.executeCustomCommand(CommandUpdateAlertConfiguration())

        assertThat(result.success).isTrue()
        assertThat(result.enacted).isTrue()
        verify(bleManager).sendCommand(any(), any(), any())
        verify(podStateManager).syncedAlertSettings = any()
    }

    @Test
    fun `executeCustomCommand rejects CommandDisableSuspendAlerts when nothing is armed`() {
        whenever(podStateManager.suspendAlertsEnabled).thenReturn(false)

        val result = plugin.executeCustomCommand(CommandDisableSuspendAlerts(rh))

        assertThat(result.success).isTrue()
        assertThat(result.enacted).isFalse()
        verify(bleManager, never()).sendCommand(any(), any(), any())
    }

    @Test
    fun `executeCustomCommand silences the pod for CommandDisableSuspendAlerts when armed`() {
        whenever(podStateManager.suspendAlertsEnabled).thenReturn(true)
        whenever(podStateManager.podId).thenReturn(12345L)
        whenever(bleManager.sendCommand(any(), any(), any())).thenPlay(Observable.empty())

        val result = plugin.executeCustomCommand(CommandDisableSuspendAlerts(rh))

        assertThat(result.success).isTrue()
        assertThat(result.enacted).isTrue()
        verify(bleManager).sendCommand(any(), any(), any())
        verify(podStateManager).suspendAlertsEnabled = false
    }

    @Test
    fun `executeCustomCommand rejects CommandDeliverBasalCorrection when drift compensation is disabled - the default`() {
        val result = plugin.executeCustomCommand(CommandDeliverBasalCorrection())

        assertThat(result.success).isTrue()
        assertThat(result.enacted).isFalse()
        verify(bleManager, never()).sendCommand(any(), any(), any())
    }

    @Test
    fun `zero temp basal allows a correction within 5 minutes of a bolus - same as Dash`() {
        stubBasalCorrectionDrift(0.0)
        whenever(podStateManager.lastBolusStartTime).thenReturn(System.currentTimeMillis())
        whenever(bleManager.sendCommand(argThat { this is ProgramBolusCommand }, any(), any()))
            .thenPlay(Observable.error(IllegalStateException("Correction command not sent")))

        plugin.executeCustomCommand(CommandDeliverBasalCorrection())

        verify(bleManager).sendCommand(argThat { this is ProgramBolusCommand }, any(), any())
    }

    @Test
    fun `zero temp basal blocks a correction more than 5 minutes after a bolus`() {
        stubBasalCorrectionDrift(0.0)
        whenever(podStateManager.lastBolusStartTime).thenReturn(System.currentTimeMillis() - 6 * 60 * 1000L)

        val result = plugin.executeCustomCommand(CommandDeliverBasalCorrection())

        assertThat(result.success).isTrue()
        assertThat(result.enacted).isFalse()
        verify(bleManager, never()).sendCommand(any(), any(), any())
        verify(podStateManager, never()).lastBasalCorrectionTime = anyOrNull()
    }

    @Test
    fun `zero temp basal blocks a correction without a recent bolus`() {
        stubBasalCorrectionDrift(0.0)

        val result = plugin.executeCustomCommand(CommandDeliverBasalCorrection())

        assertThat(result.enacted).isFalse()
        verify(bleManager, never()).sendCommand(any(), any(), any())
    }

    @Test
    fun `replacing a temp basal with zero queues no correction before or after the replacement`() = runBlocking<Unit> {
        stubBasalCorrectionDrift(0.55)
        stubStopTempBasal()

        val result = plugin.setTempBasalAbsolute(0.0, 30, false, PumpSync.TemporaryBasalType.NORMAL)

        assertThat(result.success).isTrue()
        assertThat(result.enacted).isTrue()
        val commands = inOrder(bleManager)
        commands.verify(bleManager).sendCommand(argThat { this is StopDeliveryCommand }, any(), any())
        commands.verify(bleManager).sendCommand(argThat { this is ProgramTempBasalCommand }, any(), any())
        commands.verifyNoMoreInteractions()
        verify(commandQueue, after(500).never()).customCommand(any())
        verify(podStateManager, never()).lastBasalCorrectionTime = anyOrNull()
    }

    @Test
    fun `replacing a temp basal queues a correction only after the positive replacement`() = runBlocking<Unit> {
        stubBasalCorrectionDrift(0.55)
        stubStopTempBasal()

        val result = plugin.setTempBasalAbsolute(0.4, 30, false, PumpSync.TemporaryBasalType.NORMAL)

        assertThat(result.success).isTrue()
        // No wait: the correction is in the queue before the command returns.
        verify(commandQueue).customCommand(argThat { this is CommandDeliverBasalCorrection })
        val commands = inOrder(bleManager, commandQueue)
        commands.verify(bleManager).sendCommand(argThat { this is StopDeliveryCommand }, any(), any())
        commands.verify(bleManager).sendCommand(argThat { this is ProgramTempBasalCommand }, any(), any())
        commands.verify(commandQueue).customCommand(argThat { this is CommandDeliverBasalCorrection })
        verify(bleManager, never()).sendCommand(argThat { this is ProgramBolusCommand }, any(), any())
        verify(podStateManager, never()).lastBasalCorrectionTime = anyOrNull()
    }

    @Test
    fun `a correction is not queued twice`() = runBlocking<Unit> {
        stubBasalCorrectionDrift(0.55)
        stubStopTempBasal()
        whenever(commandQueue.isCustomCommandInQueue(CommandDeliverBasalCorrection::class)).thenReturn(true)

        val result = plugin.setTempBasalAbsolute(0.4, 30, false, PumpSync.TemporaryBasalType.NORMAL)

        assertThat(result.success).isTrue()
        verify(commandQueue, after(500).never()).customCommand(any())
    }

    @Test
    fun `a failed zero temp basal replacement does not queue a correction`() = runBlocking<Unit> {
        stubBasalCorrectionDrift(0.55)
        stubStopTempBasal()
        // The pod takes the cancel, so a status read after it shows no temp basal.
        whenever(bleManager.sendCommand(argThat { this is StopDeliveryCommand }, any(), any())).thenPlay {
            whenever(podStateManager.deliveryStatus).thenReturn(DeliveryStatus.BASAL_ACTIVE)
            Observable.empty<PodEvent>()
        }
        // The last command the pod took is the cancel, not the temp basal: the sequence numbers differ.
        whenever(podStateManager.msgSequenceNumber).thenReturn(5)
        whenever(podStateManager.sequenceNumberOfLastProgrammingCommand).thenReturn(4)
        whenever(bleManager.sendCommand(argThat { this is ProgramTempBasalCommand }, any(), any()))
            .thenPlay(Observable.error(IllegalStateException("Temp basal command not sent")))
        doReturn("Temp basal failed").whenever(rh).gs(Omnipod5Strings.omnipod_5_error_setting_temp_basal_might_have_failed)

        val result = plugin.setTempBasalAbsolute(0.0, 30, false, PumpSync.TemporaryBasalType.NORMAL)

        assertThat(result.success).isFalse()
        verify(bleManager, never()).sendCommand(argThat { this is ProgramBolusCommand }, any(), any())
        verify(commandQueue, after(500).never()).customCommand(any())
        verify(podStateManager, never()).lastBasalCorrectionTime = anyOrNull()
    }

    @Test
    fun `a standalone temp basal cancel queues a correction after the cancel`() = runBlocking<Unit> {
        stubBasalCorrectionDrift(0.0)
        stubStopTempBasal()

        val result = plugin.cancelTempBasal(false)

        assertThat(result.success).isTrue()
        // No wait: the correction is in the queue before the command returns.
        verify(commandQueue).customCommand(argThat { this is CommandDeliverBasalCorrection })
        val commands = inOrder(bleManager, commandQueue)
        commands.verify(bleManager).sendCommand(argThat { this is StopDeliveryCommand }, any(), any())
        commands.verify(commandQueue).customCommand(argThat { this is CommandDeliverBasalCorrection })
        verify(bleManager, never()).sendCommand(argThat { this is ProgramBolusCommand }, any(), any())
    }

    @Test
    fun `a pending dose blocks the drift reset and the correction`() {
        stubBasalCorrectionDrift(0.55)
        // 3 bolus pulses are not counted yet, so basal looks 0.15 U too high
        whenever(podStateManager.totalPulsesDelivered).thenReturn(23)
        whenever(podStateManager.basalExpected).thenReturn(0.0)
        whenever(podStateManager.pendingDoseCommand).thenReturn(pendingBolus(sequenceNumber = 4))

        val result = plugin.executeCustomCommand(CommandDeliverBasalCorrection())

        assertThat(result.success).isFalse()
        assertThat(result.enacted).isFalse()
        verify(podStateManager, never()).basalExpected = any()
        // The open dose is checked on the pod with a status read. What must not go out is a dose.
        verify(bleManager, never()).sendCommand(argThat { this is ProgramBolusCommand }, any(), any())
        verify(podStateManager, never()).lastBasalCorrectionTime = anyOrNull()
    }

    private fun stubBasalCorrectionDrift(initialRate: Double) {
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.COMPLETED)
        whenever(podStateManager.totalPulsesDelivered).thenReturn(20)
        whenever(podStateManager.cumulativeBolusPulsesDelivered).thenReturn(20)
        whenever(podStateManager.basalExpected).thenReturn(0.05)
        whenever(podStateManager.ltk).thenReturn(ByteArray(16))
        whenever(podStateManager.reservoirPulsesRemaining).thenReturn(1000)
        whenever(podStateManager.podId).thenReturn(12345L)
        whenever(podStateManager.deliveryStatus).thenReturn(DeliveryStatus.TEMP_BASAL_ACTIVE)
        whenever(bleManager.sendCommand(any(), any(), any())).thenPlay(Observable.empty())
        var activeRate: Double? = initialRate
        whenever(podStateManager.activeTempBasalRate).thenAnswer { activeRate }
        doAnswer {
            activeRate = it.getArgument<Double?>(0)
            null
        }.whenever(podStateManager).activeTempBasalRate = anyOrNull()
        stubAcceptedDoseCommands()
    }

    private fun stubAcceptedDoseCommands() {
        var pending: O5PodStateManager.PendingDoseCommand? = null
        whenever(podStateManager.pendingDoseCommand).thenAnswer { pending }
        doAnswer {
            pending = it.getArgument(0)
            null
        }.whenever(podStateManager).pendingDoseCommand = anyOrNull()
        whenever(bleManager.sendCommand(any(), any(), any())).thenPlay {
            val command = it.getArgument<Command>(0)
            if (command is ProgramBasalCommand || command is ProgramTempBasalCommand) {
                pending = pending?.copy(confirmedByStatus = true)
                whenever(podStateManager.deliveryStatus).thenReturn(
                    if (command is ProgramBasalCommand) DeliveryStatus.BASAL_ACTIVE else DeliveryStatus.TEMP_BASAL_ACTIVE
                )
            }
            Observable.empty<PodEvent>()
        }
    }


    // The certificate of the pod. A settings import on a new phone brings the pod without it.

    private fun aPodPairedWithController(controllerId: Long) {
        whenever(podStateManager.podId).thenReturn(9999L)
        whenever(podStateManager.ltk).thenReturn(ByteArray(16))
        whenever(podStateManager.controllerId).thenReturn(controllerId)
    }

    @Test
    fun `a pod whose certificate is not on this phone rings until the certificate is here`() {
        aPodPairedWithController(CONTROLLER_ID)

        plugin.updateAlerts()

        val alert = alerts.active.value.single()
        assertThat(alert.kind).isEqualTo(OmnipodAlertKind.CERTIFICATE_MISSING)
        assertThat(alert.text).isEqualTo(Omnipod5Strings.omnipod_5_alert_certificate_missing.withArgs("0x00ABCDE0"))

        O5RegistrationData.install(O5RegistrationData(CONTROLLER_ID, "01", "02", "", ""), O5RegistrationData.O5RegistrationSource.IMPORTED)
        try {
            plugin.updateAlerts()
            assertThat(alerts.active.value).isEmpty()
        } finally {
            O5RegistrationData.remove(CONTROLLER_ID)
        }
    }

    @Test
    fun `no pod needs no certificate, and for a pod with a fault only the fault rings`() {
        whenever(podStateManager.podId).thenReturn(null)
        whenever(podStateManager.ltk).thenReturn(null)
        whenever(podStateManager.controllerId).thenReturn(CONTROLLER_ID)
        plugin.updateAlerts()
        assertThat(alerts.active.value).isEmpty()

        aPodPairedWithController(CONTROLLER_ID)
        whenever(podStateManager.podStatus).thenReturn(PodStatus.ALARM)
        whenever(podStateManager.alarmType).thenReturn(AlarmType.ALARM_OCCLUDED)
        plugin.updateAlerts()
        assertThat(alerts.activeKinds()).containsExactly(OmnipodAlertKind.OCCLUSION)
    }

    /** The kinds of the pod's faults, to check that none rings. */
    private val faultKinds = listOf(
        OmnipodAlertKind.OCCLUSION, OmnipodAlertKind.EMPTY_RESERVOIR, OmnipodAlertKind.POD_EXPIRED,
        OmnipodAlertKind.POD_SHUT_OFF, OmnipodAlertKind.POD_ERROR
    )

    @Test
    fun `a fault rings as a pump alert in the words of the Omnipod 5 app`() {
        val ref = "17-00003-02251-020"
        whenever(podStateManager.podStatus).thenReturn(PodStatus.ALARM)
        whenever(podStateManager.alarmType).thenReturn(AlarmType.ALARM_OCCLUDED)
        whenever(podStateManager.pdmRef).thenReturn(ref)
        whenever(podStateManager.podId).thenReturn(9999L)

        plugin.updateAlerts()

        val alert = alerts.active.value.single()
        assertThat(alert.kind).isEqualTo(OmnipodAlertKind.OCCLUSION)
        assertThat(alert.title).isEqualTo(O5PodFaultTexts.title(PdmFaultCategory.OCCLUDED))
        assertThat(alert.text).isEqualTo(O5PodFaultTexts.text(PdmFaultCategory.OCCLUDED, ref))
        // The alert core writes the one announcement of an alert, so the driver writes none of its own
        runBlocking { verify(pumpSync, never()).insertAnnouncement(any(), anyOrNull(), any(), any()) }
    }

    @Test
    fun `an unread fault is read from the pod before it rings`() = runBlocking {
        whenever(podStateManager.podStatus).thenReturn(PodStatus.ALARM)
        whenever(podStateManager.alarmType).thenReturn(null)
        whenever(podStateManager.podId).thenReturn(9999L)
        whenever(bleManager.sendCommand(any(), any(), any())).thenPlay {
            whenever(podStateManager.alarmType).thenReturn(AlarmType.ALARM_OCCLUDED)
            Observable.empty<PodEvent>()
        }

        plugin.checkPodFault()
        plugin.updateAlerts()

        verify(bleManager).sendCommand(any(), eq(AlarmStatusResponse::class), any())
        assertThat(alerts.activeKinds()).containsExactly(OmnipodAlertKind.OCCLUSION)
    }

    @Test
    fun `a fault that cannot be read still rings, as a pod error`() = runBlocking {
        whenever(podStateManager.podStatus).thenReturn(PodStatus.ALARM)
        whenever(podStateManager.alarmType).thenReturn(null)
        whenever(podStateManager.podId).thenReturn(9999L)
        whenever(bleManager.sendCommand(any(), any(), any())).thenPlay(Observable.error(RuntimeException("pod unreachable")))

        plugin.checkPodFault()
        plugin.updateAlerts()

        assertThat(alerts.activeKinds()).containsExactly(OmnipodAlertKind.POD_ERROR)
    }

    @Test
    fun `status polling raises a stopped pod fault once`() = runBlocking {
        whenever(podStateManager.ltk).thenReturn(ByteArray(16))
        whenever(podStateManager.podId).thenReturn(9999L)
        whenever(podStateManager.isPodKaput).thenReturn(true)
        whenever(podStateManager.podStatus).thenReturn(PodStatus.ALARM)
        whenever(podStateManager.alarmType).thenReturn(AlarmType.ALARM_OCCLUDED)
        whenever(podStateManager.podActivatedAt).thenReturn(1L)
        whenever(pumpSync.expectedPumpState()).thenReturn(pumpState())
        whenever(bleManager.connect(any(), any())).thenPlay(Observable.empty())
        whenever(bleManager.sendCommand(any(), any(), any())).thenPlay(Observable.empty())

        plugin.getPumpStatus("Fault")
        plugin.getPumpStatus("Fault")

        assertThat(alerts.activeKinds()).containsExactly(OmnipodAlertKind.OCCLUSION)
        // Raised again by the second read, but the same occurrence: it does not ring again
        assertThat(alerts.raised.map { it.raisedAt }.distinct()).hasSize(1)
        verify(pumpSync, never()).insertAnnouncement(any(), anyOrNull(), any(), any())
    }

    @Test
    fun `a rejected temp basal cancel returns the fault and reference without throwing`() = runBlocking {
        val description = stubExpiredPodResponse()
        whenever(podStateManager.deliveryStatus).thenReturn(DeliveryStatus.TEMP_BASAL_ACTIVE)

        val result = plugin.cancelTempBasal(false)

        assertThat(result.success).isFalse()
        assertThat(result.enacted).isFalse()
        assertThat(result.comment).isEqualTo(description)
        // The fault found by the command rings at once
        assertThat(alerts.activeKinds()).containsExactly(OmnipodAlertKind.POD_EXPIRED)
    }

    @Test
    fun `a rejected temp basal start returns the fault details and rings`() = runBlocking {
        val description = stubExpiredPodResponse()

        val result = plugin.setTempBasalAbsolute(0.2, 30, false, PumpSync.TemporaryBasalType.NORMAL)

        assertThat(result.success).isFalse()
        assertThat(result.enacted).isFalse()
        assertThat(result.comment).isEqualTo(description)
        assertThat(alerts.activeKinds()).contains(OmnipodAlertKind.POD_EXPIRED)
    }

    @Test
    fun `a failed status poll still raises the returned alarm and records zero delivery`() = runBlocking {
        stubExpiredPodResponse()
        whenever(podStateManager.ltk).thenReturn(ByteArray(16))
        whenever(bleManager.connect(any(), any())).thenPlay(Observable.empty())

        plugin.getPumpStatus("Fault")
        plugin.getPumpStatus("Fault")

        assertThat(alerts.activeKinds()).containsExactly(OmnipodAlertKind.POD_EXPIRED)
        verify(pumpSync, never()).insertAnnouncement(any(), anyOrNull(), any(), any())
        verify(pumpSync, times(2)).syncTemporaryBasalWithPumpId(
            any(), argThat { cU == 0.0 }, any(), eq(true), eq(PumpSync.TemporaryBasalType.PUMP_SUSPEND),
            any(), eq(PumpType.OMNIPOD_5), eq("9999")
        )
    }

    @ParameterizedTest
    @ValueSource(strings = ["suspend", "silence", "beep"])
    fun `a rejected custom command returns the fault details and rings`(command: String) = runBlocking {
        val description = stubExpiredPodResponse()
        whenever(podStateManager.activeAlerts).thenReturn(EnumSet.of(AlertType.LOW_RESERVOIR))
        val customCommand = when (command) {
            "suspend" -> CommandSuspendDelivery()
            "silence" -> CommandSilenceAlerts()
            "beep"    -> CommandPlayTestBeep()
            else      -> error("Unknown test command: $command")
        }

        val result = plugin.executeCustomCommand(customCommand)

        assertThat(result.success).isFalse()
        assertThat(result.enacted).isFalse()
        assertThat(result.comment).isEqualTo(description)
        assertThat(alerts.activeKinds()).contains(OmnipodAlertKind.POD_EXPIRED)
        verify(pumpSync, never()).insertAnnouncement(any(), anyOrNull(), any(), any())
    }

    /** An alarm status response with fault code 0 gives NONE, and the pod state stores it. It is not a fault. */
    @Test
    fun `a rejected command on a pod past its activation time with the fault code NONE tells the activation time`() = runBlocking {
        val description = "Activation time exceeded"
        whenever(podStateManager.podId).thenReturn(9999L)
        whenever(pumpSync.expectedPumpState()).thenReturn(pumpState())
        doReturn(description).whenever(rh).gs(OmnipodCommonStrings.omnipod_common_error_pod_fault_activation_time_exceeded)
        whenever(bleManager.sendCommand(any(), any(), any())).thenPlay {
            whenever(podStateManager.alarmType).thenReturn(AlarmType.NONE)
            whenever(podStateManager.podStatus).thenReturn(PodStatus.LUMP_OF_COAL)
            whenever(podStateManager.isPodActivationTimeExceeded).thenReturn(true)
            whenever(podStateManager.isPodKaput).thenReturn(true)
            Observable.error<PodEvent>(MessageIOException("Pod reported a fault"))
        }

        val result = plugin.executeCustomCommand(CommandPlayTestBeep())

        assertThat(result.success).isFalse()
        assertThat(result.comment).isEqualTo(description)
    }

    /** The user is already changing the pod: the fault does not ring, but the history still says why insulin stopped. */
    @Test
    fun `a fault found by a deactivation does not ring but is announced once`() = runBlocking {
        val description = stubExpiredPodResponse()
        whenever(commandQueue.isCustomCommandInQueue(CommandDeactivatePod::class)).thenReturn(true)

        val result = plugin.executeCustomCommand(CommandDeactivatePod())
        plugin.updateAlerts()

        assertThat(result.success).isFalse()
        assertThat(result.comment).isEqualTo(description)
        assertThat(alerts.raised).isEmpty()
        verify(pumpSync, timeout(2_000)).insertAnnouncement(eq(description), any<Long>(), eq(PumpType.OMNIPOD_5), eq("9999"))
        verify(pumpSync, after(200).times(1)).insertAnnouncement(any(), anyOrNull(), any(), any())
        verify(podStateManager, never()).reset()
    }

    @Test
    fun `a connection error without a pod fault returns a nonempty cancellation message`() = runBlocking {
        whenever(podStateManager.podId).thenReturn(9999L)
        whenever(podStateManager.deliveryStatus).thenReturn(DeliveryStatus.TEMP_BASAL_ACTIVE)
        whenever(bleManager.sendCommand(any(), any(), any())).thenPlay(Observable.error(MessageIOException("No response")))

        val result = plugin.cancelTempBasal(false)

        assertThat(result.success).isFalse()
        assertThat(result.enacted).isFalse()
        assertThat(result.comment).isEqualTo("Temp basal cancellation is uncertain")
        assertThat(alerts.activeKinds()).containsNoneIn(faultKinds)
    }

    private fun stubExpiredPodResponse(): String {
        val alarm = AlarmType.ALARM_PUMP_EXPIRED
        val fault = "Pod Fault: 028 $alarm"
        val ref = "16-00000-00000-028"
        whenever(podStateManager.podId).thenReturn(9999L)
        runBlocking { whenever(pumpSync.expectedPumpState()).thenReturn(pumpState()) }
        doReturn(fault).whenever(rh).gs(OmnipodCommonStrings.omnipod_common_pod_status_pod_fault_description, alarm.code, alarm.toString())
        doReturn("Ref: $ref").whenever(rh).gs(OmnipodCommonStrings.omnipod_common_pdm_ref, ref)
        whenever(bleManager.sendCommand(any(), any(), any())).thenPlay {
            whenever(podStateManager.alarmType).thenReturn(alarm)
            whenever(podStateManager.pdmRef).thenReturn(ref)
            whenever(podStateManager.podStatus).thenReturn(PodStatus.ALARM)
            whenever(podStateManager.isPodKaput).thenReturn(true)
            Observable.error<PodEvent>(MessageIOException("Pod reported a fault"))
        }
        return "$fault\nRef: $ref"
    }

    @Test
    fun `an activation that took too long rings as a pod error`() {
        whenever(podStateManager.isPodKaput).thenReturn(true)
        whenever(podStateManager.isPodActivationTimeExceeded).thenReturn(true)
        whenever(podStateManager.podStatus).thenReturn(PodStatus.LUMP_OF_COAL)
        whenever(podStateManager.podId).thenReturn(9999L)

        plugin.updateAlerts()

        assertThat(alerts.activeKinds()).containsExactly(OmnipodAlertKind.POD_ERROR)
    }

    @Test
    fun `a healthy pod raises nothing`() {
        whenever(podStateManager.podStatus).thenReturn(PodStatus.RUNNING_ABOVE_MIN_VOLUME)
        whenever(podStateManager.isActivationCompleted).thenReturn(true)
        whenever(podStateManager.deliveryStatus).thenReturn(DeliveryStatus.BASAL_ACTIVE)
        whenever(podStateManager.podId).thenReturn(9999L)

        runBlocking { plugin.checkPodFault() }
        plugin.updateAlerts()

        assertThat(alerts.raised).isEmpty()
        verify(bleManager, never()).sendCommand(any(), any(), any())
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `the announcement of a silent fault has the unsigned code and the reference when there is one`(hasRef: Boolean) {
        val alarm = AlarmType.ALARM_SYNC_WITHOUT_CLOSED_LOOP
        val fault = "Pod Fault: 152 $alarm"
        val ref = "19-00006-02251-152"
        whenever(podStateManager.podStatus).thenReturn(PodStatus.ALARM)
        whenever(podStateManager.alarmType).thenReturn(alarm)
        whenever(podStateManager.pdmRef).thenReturn(ref.takeIf { hasRef })
        whenever(podStateManager.podId).thenReturn(9999L)
        whenever(commandQueue.isCustomCommandInQueue(CommandDeactivatePod::class)).thenReturn(true)
        doReturn(fault).whenever(rh).gs(OmnipodCommonStrings.omnipod_common_pod_status_pod_fault_description, 152, alarm.toString())
        doReturn("Ref: $ref").whenever(rh).gs(OmnipodCommonStrings.omnipod_common_pdm_ref, ref)

        plugin.updateAlerts()

        val expected = if (hasRef) "$fault\nRef: $ref" else fault
        runBlocking { verify(pumpSync, timeout(2_000)).insertAnnouncement(eq(expected), any<Long>(), eq(PumpType.OMNIPOD_5), eq("9999")) }
    }

    private fun pendingBolus(sequenceNumber: Short?) = O5PodStateManager.PendingDoseCommand(
        type = O5PodStateManager.PendingDoseType.BOLUS,
        requestedUnits = 3.0,
        bolusType = BS.Type.NORMAL,
        startedAt = 1_000L,
        sequenceNumber = sequenceNumber
    )

    @Test
    fun `an uncertain bolus the pod never received records no insulin`() {
        whenever(podStateManager.pendingDoseCommand).thenReturn(pendingBolus(sequenceNumber = 4))
        whenever(podStateManager.sequenceNumberOfLastProgrammingCommand).thenReturn(9)
        whenever(podStateManager.deliveryStatus).thenReturn(DeliveryStatus.BASAL_ACTIVE)

        runBlocking {
            plugin.reconcilePendingDose()

            verify(pumpSync, never()).syncBolusWithPumpId(
                any<Long>(), any(), any(), any<Long>(), any(), any<String>()
            )
        }
        verify(podStateManager).pendingDoseCommand = null
    }

    @Test
    fun `an uncertain bolus the pod never received corrects conservative accounting to zero`() {
        whenever(podStateManager.pendingDoseCommand).thenReturn(
            pendingBolus(sequenceNumber = 4).copy(bolusRecordExpected = true)
        )
        whenever(podStateManager.sequenceNumberOfLastProgrammingCommand).thenReturn(9)
        whenever(podStateManager.deliveryStatus).thenReturn(DeliveryStatus.BASAL_ACTIVE)
        whenever(podStateManager.podId).thenReturn(9999L)

        runBlocking {
            plugin.reconcilePendingDose()

            verify(pumpSync).syncBolusWithPumpId(
                eq(1_000L),
                argThat<PumpInsulin> { cU == 0.0 },
                eq(BS.Type.NORMAL),
                eq(1_000L),
                eq(PumpType.OMNIPOD_5),
                eq("9999")
            )
        }
        verify(podStateManager).pendingDoseCommand = null
    }

    @Test
    fun `an uncertain bolus the pod did receive is finalized`() {
        whenever(podStateManager.pendingDoseCommand).thenReturn(pendingBolus(sequenceNumber = 9))
        whenever(podStateManager.sequenceNumberOfLastProgrammingCommand).thenReturn(9)
        whenever(podStateManager.deliveryStatus).thenReturn(DeliveryStatus.BASAL_ACTIVE)
        whenever(podStateManager.bolusPulsesRemaining).thenReturn(0)
        whenever(podStateManager.lastBolusDeliveredUnits).thenReturn(null)
        whenever(podStateManager.podId).thenReturn(9999L)

        runBlocking {
            plugin.reconcilePendingDose()

            verify(pumpSync).syncBolusWithPumpId(
                any<Long>(), any(), any(), any<Long>(), eq(PumpType.OMNIPOD_5), eq("9999")
            )
        }
        verify(podStateManager).completeBolus(1_000L, 3.0, 3.0, 60)
    }

    // On a real pod a bolus stopped after 14 pulses was stored as 0.7000000000000001 U.
    @Test
    fun `a bolus stopped after 14 pulses is stored as 0_7 U without a float tail`() {
        whenever(podStateManager.pendingDoseCommand).thenReturn(pendingBolus(sequenceNumber = 9))
        whenever(podStateManager.sequenceNumberOfLastProgrammingCommand).thenReturn(9)
        whenever(podStateManager.deliveryStatus).thenReturn(DeliveryStatus.BASAL_ACTIVE)
        whenever(podStateManager.bolusPulsesRemaining).thenReturn(46)
        whenever(podStateManager.lastBolusDeliveredUnits).thenReturn(null)
        whenever(podStateManager.podId).thenReturn(9999L)

        runBlocking {
            plugin.reconcilePendingDose()

            verify(pumpSync).syncBolusWithPumpId(
                eq(1_000L), argThat<PumpInsulin> { cU == 0.7 }, eq(BS.Type.NORMAL), eq(1_000L), eq(PumpType.OMNIPOD_5), eq("9999")
            )
        }
        verify(podStateManager).completeBolus(1_000L, 3.0, 0.7, 14)
    }

    // On a real pod the "delivery status is uncertain" alarm stayed after the pod had answered.
    @Test
    fun `a bolus that is settled takes the not confirmed alert away`() {
        whenever(podStateManager.pendingDoseCommand).thenReturn(pendingBolus(sequenceNumber = 9))
        whenever(podStateManager.sequenceNumberOfLastProgrammingCommand).thenReturn(9)
        whenever(podStateManager.deliveryStatus).thenReturn(DeliveryStatus.BASAL_ACTIVE)
        whenever(podStateManager.bolusPulsesRemaining).thenReturn(0)
        whenever(podStateManager.podId).thenReturn(9999L)
        OmnipodAlerts(alerts, preferences, dateUtil, aapsLogger).deliveryNotConfirmed(true, TextRef.Literal("not confirmed"))
        doAnswer { whenever(podStateManager.pendingDoseCommand).thenReturn(null); null }
            .whenever(podStateManager).pendingDoseCommand = anyOrNull()

        runBlocking { plugin.reconcilePendingDose() }

        assertThat(alerts.activeKinds()).doesNotContain(OmnipodAlertKind.DELIVERY_NOT_CONFIRMED)
    }

    // A pod in alarm keeps its fault alert: settling a dose does not take it away.
    @Test
    fun `a bolus settled on a pod in alarm keeps the fault alert`() {
        whenever(podStateManager.pendingDoseCommand).thenReturn(pendingBolus(sequenceNumber = 9))
        whenever(podStateManager.sequenceNumberOfLastProgrammingCommand).thenReturn(9)
        whenever(podStateManager.deliveryStatus).thenReturn(DeliveryStatus.BASAL_ACTIVE)
        whenever(podStateManager.bolusPulsesRemaining).thenReturn(0)
        whenever(podStateManager.podId).thenReturn(9999L)
        whenever(podStateManager.isPodKaput).thenReturn(true)
        whenever(podStateManager.podStatus).thenReturn(PodStatus.ALARM)
        whenever(podStateManager.alarmType).thenReturn(AlarmType.ALARM_OCCLUDED)
        plugin.updateAlerts()

        runBlocking { plugin.reconcilePendingDose() }

        assertThat(alerts.activeKinds()).contains(OmnipodAlertKind.OCCLUSION)
    }

    // A temp basal the pod still runs after another pump was the active one for a while. AAPS ended its record then.

    private fun stubStatusReadOfAPodWithATempBasal(startedMinutesAgo: Long) {
        whenever(podStateManager.ltk).thenReturn(ByteArray(16))
        whenever(podStateManager.podId).thenReturn(9999L)
        whenever(podStateManager.pendingDoseCommand).thenReturn(null)
        whenever(podStateManager.deliveryStatus).thenReturn(DeliveryStatus.TEMP_BASAL_ACTIVE)
        whenever(podStateManager.activeTempBasalRate).thenReturn(0.5)
        whenever(podStateManager.activeTempBasalStartTime).thenReturn(System.currentTimeMillis() - startedMinutesAgo * 60_000L)
        whenever(podStateManager.activeTempBasalDurationMinutes).thenReturn(30)
        whenever(bleManager.connect(any(), any())).thenPlay(Observable.empty())
        whenever(bleManager.sendCommand(any(), any(), any())).thenPlay(Observable.empty())
    }

    @Test
    fun `a temp basal the pod runs and AAPS has no record of is recorded for the time it has left`() = runBlocking<Unit> {
        stubStatusReadOfAPodWithATempBasal(startedMinutesAgo = 5)
        whenever(pumpSync.expectedPumpState()).thenReturn(pumpState())

        plugin.getPumpStatus("Pump driver changed")

        verify(pumpSync).syncTemporaryBasalWithPumpId(
            any(), argThat { this.cU == 0.5 }, argThat { this in (24 * 60_000L)..(25 * 60_000L) }, eq(true),
            eq(PumpSync.TemporaryBasalType.NORMAL), any(), eq(PumpType.OMNIPOD_5), eq("9999")
        )
    }

    @Test
    fun `a temp basal AAPS knows is not recorded a second time`() = runBlocking<Unit> {
        stubStatusReadOfAPodWithATempBasal(startedMinutesAgo = 5)
        whenever(pumpSync.expectedPumpState()).thenReturn(
            pumpState(PumpSync.PumpState.TemporaryBasal(timestamp = 1_000L, duration = 1_800_000L, rate = 0.5, isAbsolute = true, type = PumpSync.TemporaryBasalType.NORMAL, id = 1L, pumpId = 1L))
        )

        plugin.getPumpStatus("KeepAlive")

        verifyNoTempBasalSynced()
    }

    @Test
    fun `a temp basal whose time is over is not recorded again`() = runBlocking<Unit> {
        stubStatusReadOfAPodWithATempBasal(startedMinutesAgo = 31)
        whenever(pumpSync.expectedPumpState()).thenReturn(pumpState())

        plugin.getPumpStatus("KeepAlive")

        verifyNoTempBasalSynced()
    }

    // A record in AAPS that the pod does not run. Seen on a real pod on 2026-12-13: a discarded pod was brought back
    // with a settings import, and its 80 hour "no delivery" record stayed until the loop set a temp basal.

    private val normalTempBasal = PumpSync.PumpState.TemporaryBasal(
        timestamp = 1_000L, duration = 1_800_000L, rate = 0.5, isAbsolute = true, type = PumpSync.TemporaryBasalType.NORMAL, id = 1L, pumpId = 1L
    )

    /** A status read of a running pod, while AAPS has [record]. Once the record is ended, AAPS has none. */
    private suspend fun stubStatusReadWhileAapsHas(record: PumpSync.PumpState.TemporaryBasal, podReports: DeliveryStatus) {
        stubStatusReadOfAPodWithATempBasal(startedMinutesAgo = 5)
        whenever(podStateManager.deliveryStatus).thenReturn(podReports)
        whenever(podStateManager.isPodRunning).thenReturn(true)
        var ended = false
        whenever(pumpSync.syncStopTemporaryBasalWithPumpId(any(), any(), any(), any(), any())).thenAnswer { ended = true; true }
        whenever(pumpSync.expectedPumpState()).thenAnswer { if (ended) pumpState() else pumpState(record) }
    }

    private suspend fun verifyRecordEnded() =
        verify(pumpSync).syncStopTemporaryBasalWithPumpId(any(), any(), eq(PumpType.OMNIPOD_5), eq("9999"), eq(false))

    private suspend fun verifyNoRecordEnded() =
        verify(pumpSync, never()).syncStopTemporaryBasalWithPumpId(any(), any(), any(), any(), any())

    @Test
    fun `a no-delivery record of a pod that gives its basal is ended at the status read`() = runBlocking<Unit> {
        stubStatusReadWhileAapsHas(zeroTempBasal(PumpSync.TemporaryBasalType.PUMP_SUSPEND), podReports = DeliveryStatus.BASAL_ACTIVE)

        plugin.getPumpStatus("KeepAlive")

        verifyRecordEnded()
        verifyNoTempBasalSynced()
    }

    @Test
    fun `a no-delivery record of a pod that runs a temp basal is ended, and the rest of the temp basal is recorded`() = runBlocking<Unit> {
        stubStatusReadWhileAapsHas(zeroTempBasal(PumpSync.TemporaryBasalType.PUMP_SUSPEND), podReports = DeliveryStatus.TEMP_BASAL_ACTIVE)

        plugin.getPumpStatus("KeepAlive")

        verifyRecordEnded()
        verify(pumpSync).syncTemporaryBasalWithPumpId(
            any(), argThat { this.cU == 0.5 }, argThat { this in (24 * 60_000L)..(25 * 60_000L) }, eq(true),
            eq(PumpSync.TemporaryBasalType.NORMAL), any(), eq(PumpType.OMNIPOD_5), eq("9999")
        )
    }

    @Test
    fun `the no-delivery record stays while the pod is stopped`() = runBlocking<Unit> {
        stubStatusReadWhileAapsHas(zeroTempBasal(PumpSync.TemporaryBasalType.PUMP_SUSPEND), podReports = DeliveryStatus.SUSPENDED)
        plugin.getPumpStatus("KeepAlive")

        // The driver stopped the pod itself, and an answer that says otherwise has not settled that yet.
        whenever(podStateManager.deliveryStatus).thenReturn(DeliveryStatus.BASAL_ACTIVE)
        whenever(podStateManager.deliverySuspended).thenReturn(true)
        plugin.getPumpStatus("KeepAlive")

        verifyNoRecordEnded()
    }

    @Test
    fun `the no-delivery record stays for a pod that does not run`() = runBlocking<Unit> {
        stubStatusReadWhileAapsHas(zeroTempBasal(PumpSync.TemporaryBasalType.PUMP_SUSPEND), podReports = DeliveryStatus.BASAL_ACTIVE)
        whenever(podStateManager.isPodRunning).thenReturn(false)

        plugin.getPumpStatus("KeepAlive")

        verifyNoRecordEnded()
    }

    /** A temp basal that was set with the type of a pump suspend runs on the pod, and its record is right. */
    @Test
    fun `the record of a temp basal the driver set as a pump suspend stays`() = runBlocking<Unit> {
        val start = System.currentTimeMillis() - 5 * 60_000L
        val ownRecord = PumpSync.PumpState.TemporaryBasal(
            timestamp = start, duration = 1_800_000L, rate = 0.0, isAbsolute = true, type = PumpSync.TemporaryBasalType.PUMP_SUSPEND, id = 1L, pumpId = 1L
        )
        stubStatusReadWhileAapsHas(ownRecord, podReports = DeliveryStatus.TEMP_BASAL_ACTIVE)
        whenever(podStateManager.activeTempBasalStartTime).thenReturn(start)

        plugin.getPumpStatus("KeepAlive")

        verifyNoRecordEnded()
        verifyNoTempBasalSynced()
    }

    @Test
    fun `a temp basal record is ended when the pod runs none`() = runBlocking<Unit> {
        stubStatusReadWhileAapsHas(normalTempBasal, podReports = DeliveryStatus.BASAL_ACTIVE)

        plugin.getPumpStatus("KeepAlive")

        verifyRecordEnded()
    }

    @Test
    fun `a temp basal record stays while the pod runs a temp basal`() = runBlocking<Unit> {
        stubStatusReadWhileAapsHas(normalTempBasal, podReports = DeliveryStatus.TEMP_BASAL_ACTIVE)

        plugin.getPumpStatus("KeepAlive")

        verifyNoRecordEnded()
        verifyNoTempBasalSynced()
    }

    @Test
    fun `a confirmed partial bolus updates accounting and cumulative pulses`() {
        whenever(podStateManager.pendingDoseCommand).thenReturn(pendingBolus(sequenceNumber = 9))
        whenever(podStateManager.sequenceNumberOfLastProgrammingCommand).thenReturn(9)
        whenever(podStateManager.deliveryStatus).thenReturn(DeliveryStatus.BASAL_ACTIVE)
        whenever(podStateManager.bolusPulsesRemaining).thenReturn(40)
        whenever(podStateManager.lastBolusDeliveredUnits).thenReturn(null)
        whenever(podStateManager.cumulativeBolusPulsesDelivered).thenReturn(10)
        whenever(podStateManager.podId).thenReturn(9999L)

        runBlocking {
            plugin.reconcilePendingDose()

            verify(pumpSync).syncBolusWithPumpId(
                eq(1_000L),
                argThat<PumpInsulin> { cU == 1.0 },
                eq(BS.Type.NORMAL),
                eq(1_000L),
                eq(PumpType.OMNIPOD_5),
                eq("9999")
            )
        }
        verify(podStateManager).completeBolus(1_000L, 3.0, 1.0, 20)
    }

    @Test
    fun `a confirmed bolus remains unresolved when remaining pulses are unavailable`() {
        whenever(podStateManager.pendingDoseCommand).thenReturn(pendingBolus(sequenceNumber = 9))
        whenever(podStateManager.sequenceNumberOfLastProgrammingCommand).thenReturn(9)
        whenever(podStateManager.deliveryStatus).thenReturn(DeliveryStatus.BASAL_ACTIVE)
        whenever(podStateManager.bolusPulsesRemaining).thenReturn(null)

        runBlocking {
            plugin.reconcilePendingDose()

            verify(pumpSync, never()).syncBolusWithPumpId(
                any<Long>(), any(), any(), any<Long>(), any(), any<String>()
            )
        }
        verify(podStateManager, never()).pendingDoseCommand = null
    }

    @Test
    fun `a still-running bolus is confirmed by delivery status even when the sequence disagrees`() {
        val pending = pendingBolus(sequenceNumber = 4)
        whenever(podStateManager.pendingDoseCommand).thenReturn(pending)
        whenever(podStateManager.sequenceNumberOfLastProgrammingCommand).thenReturn(9)
        whenever(podStateManager.deliveryStatus).thenReturn(DeliveryStatus.BOLUS_AND_BASAL_ACTIVE)

        runBlocking { plugin.reconcilePendingDose() }

        verify(podStateManager).pendingDoseCommand = pending.copy(confirmedByStatus = true)
    }

    @Test
    fun `sequence numbers are compared as 4 bits so a wrapped counter still matches`() {
        whenever(podStateManager.pendingDoseCommand).thenReturn(pendingBolus(sequenceNumber = 0x1F))
        whenever(podStateManager.sequenceNumberOfLastProgrammingCommand).thenReturn(0x0F)
        whenever(podStateManager.deliveryStatus).thenReturn(DeliveryStatus.BASAL_ACTIVE)
        whenever(podStateManager.bolusPulsesRemaining).thenReturn(0)
        whenever(podStateManager.lastBolusDeliveredUnits).thenReturn(null)
        whenever(podStateManager.podId).thenReturn(9999L)

        runBlocking {
            plugin.reconcilePendingDose()

            verify(pumpSync).syncBolusWithPumpId(
                any<Long>(), any(), any(), any<Long>(), eq(PumpType.OMNIPOD_5), eq("9999")
            )
        }
    }

    @Test
    fun `a pending dose restored without a sequence number stays unknown when inactive`() {
        whenever(podStateManager.pendingDoseCommand).thenReturn(pendingBolus(sequenceNumber = null))
        whenever(podStateManager.sequenceNumberOfLastProgrammingCommand).thenReturn(9)
        whenever(podStateManager.deliveryStatus).thenReturn(DeliveryStatus.BASAL_ACTIVE)
        whenever(podStateManager.bolusPulsesRemaining).thenReturn(0)
        whenever(podStateManager.lastBolusDeliveredUnits).thenReturn(null)
        whenever(podStateManager.podId).thenReturn(9999L)

        runBlocking {
            plugin.reconcilePendingDose()

            verify(pumpSync, never()).syncBolusWithPumpId(
                any<Long>(), any(), any(), any<Long>(), eq(PumpType.OMNIPOD_5), eq("9999")
            )
        }
        verify(podStateManager, never()).pendingDoseCommand = null
    }

    @Test
    fun `an uncertain temp basal the pod never received is dropped without activating one`() {
        whenever(podStateManager.pendingDoseCommand).thenReturn(
            O5PodStateManager.PendingDoseCommand(
                type = O5PodStateManager.PendingDoseType.TEMP_BASAL_START,
                requestedRate = 0.5,
                requestedDurationMinutes = 30,
                startedAt = 1_000L,
                sequenceNumber = 4
            )
        )
        whenever(podStateManager.sequenceNumberOfLastProgrammingCommand).thenReturn(9)
        whenever(podStateManager.deliveryStatus).thenReturn(DeliveryStatus.BASAL_ACTIVE)

        runBlocking { plugin.reconcilePendingDose() }

        verify(podStateManager).pendingDoseCommand = null
    }

    @Test
    fun `reconcile is a no-op when nothing is pending`() {
        whenever(podStateManager.pendingDoseCommand).thenReturn(null)

        runBlocking { plugin.reconcilePendingDose() }

        verify(podStateManager, never()).pendingDoseCommand = anyOrNull()
    }


    @Test
    fun `a temp basal is refused while an earlier dose stays unresolved`() {
        whenever(podStateManager.ltk).thenReturn(ByteArray(16))
        whenever(podStateManager.podId).thenReturn(12345L)
        whenever(podStateManager.pendingDoseCommand).thenReturn(pendingBolus(sequenceNumber = 4))
        whenever(podStateManager.sequenceNumberOfLastProgrammingCommand).thenReturn(9)
        whenever(podStateManager.deliveryStatus).thenReturn(DeliveryStatus.BOLUS_AND_BASAL_ACTIVE)
        whenever(bleManager.sendCommand(any(), any(), any())).thenPlay(Observable.empty())

        val result = runBlocking {
            plugin.setTempBasalAbsolute(1.0, 30, false, PumpSync.TemporaryBasalType.NORMAL)
        }

        assertThat(result.success).isFalse()
        assertThat(result.enacted).isFalse()
    }

    @Test
    fun `a command that ends with an unresolved dose has the status read in the queue before it returns`() {
        whenever(podStateManager.ltk).thenReturn(ByteArray(16))
        whenever(podStateManager.podId).thenReturn(12345L)
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.COMPLETED)
        whenever(podStateManager.pendingDoseCommand).thenReturn(pendingBolus(sequenceNumber = 4))
        whenever(podStateManager.sequenceNumberOfLastProgrammingCommand).thenReturn(9)
        whenever(podStateManager.deliveryStatus).thenReturn(DeliveryStatus.BOLUS_AND_BASAL_ACTIVE)
        whenever(bleManager.sendCommand(any(), any(), any())).thenPlay(Observable.empty())
        doReturn("Unconfirmed command").whenever(rh).gs(Omnipod5Strings.omnipod_5_unconfirmed_command)

        runBlocking { plugin.setTempBasalAbsolute(1.0, 30, false, PumpSync.TemporaryBasalType.NORMAL) }

        // No wait: the read is queued before the command returns.
        runBlocking { verify(commandQueue).readStatus("Unconfirmed command") }
    }

    /**
     * The new basal of a profile write is lost and the pod stays stopped. The read in the write came while it ran, when
     * a stop is a step of the change, so "delivery suspended" was not raised. One read is queued to judge it at once.
     */
    @Test
    fun `a profile write that leaves the pod stopped queues one status read`() = runBlocking<Unit> {
        stubLostBasalOnStoppedPod()

        assertThat(plugin.setNewBasalProfile(flatProfile()).success).isFalse()

        // No wait: the read is queued before the command returns
        verify(commandQueue).readStatus("Pod left stopped")
    }

    /**
     * A command that changes no delivery, on a pod whose stop rings already: the alert stays, and no read is needed.
     * (A profile write is different: while it runs the stop is a step of the change and the alert ends, so after a
     * failed write the read above raises it again.)
     */
    @Test
    fun `a stopped pod whose stop rings already queues no read after another command`() = runBlocking<Unit> {
        stubLostBasalOnStoppedPod()
        profileWriteRunning = false
        plugin.updateAlerts()
        assertThat(alerts.active.value.map { it.kind }).containsExactly(OmnipodAlertKind.DELIVERY_SUSPENDED)

        // No temp basal runs: the cancel ends at once, without a word to the pod
        whenever(pumpSync.expectedPumpState()).thenReturn(pumpState())
        plugin.cancelTempBasal(false)

        verify(commandQueue, after(300).never()).readStatus(any())
    }

    /** The pod gives basal again after the resume: its answer ends the alert, with no status read after it. */
    @Test
    fun `a resume that works ends delivery suspended at once`() = runBlocking<Unit> {
        stubLostBasalOnStoppedPod()
        profileWriteRunning = false
        plugin.updateAlerts()
        assertThat(alerts.active.value.map { it.kind }).containsExactly(OmnipodAlertKind.DELIVERY_SUSPENDED)
        stubStopTempBasal()
        stubAcceptedDoseCommands()
        val profile = flatProfile()
        whenever(pumpSync.expectedPumpState()).thenReturn(pumpState(profile = profile))

        profileWriteRunning = true
        assertThat(plugin.executeCustomCommand(CommandResumeDelivery()).success).isTrue()

        assertThat(alerts.active.value).isEmpty()
        verify(commandQueue, after(300).never()).readStatus(any())
    }

    /** The answer of the pod to the silence has the slots it still holds: the silenced slot's alert ends at once. */
    @Test
    fun `a silenced slot ends its alert at once`() {
        whenever(podStateManager.podId).thenReturn(12345L)
        whenever(podStateManager.isActivationCompleted).thenReturn(true)
        var slots = EnumSet.of(AlertType.LOW_RESERVOIR)
        whenever(podStateManager.activeAlerts).thenAnswer { slots }
        plugin.updateAlerts()
        assertThat(alerts.active.value.map { it.kind }).containsExactly(OmnipodAlertKind.LOW_RESERVOIR)
        whenever(bleManager.sendCommand(any(), any(), any())).thenPlay {
            slots = EnumSet.noneOf(AlertType::class.java)
            Observable.empty<PodEvent>()
        }

        assertThat(plugin.executeCustomCommand(CommandSilenceAlerts(setOf(AlertType.LOW_RESERVOIR))).success).isTrue()

        assertThat(alerts.active.value).isEmpty()
    }

    /** What the queue says of the profile write: it runs while the driver writes the profile, as on the real queue. */
    private var profileWriteRunning = true

    /** An activated pod that is stopped already, so the write sends no suspend, and the new basal is lost. */
    private fun stubLostBasalOnStoppedPod() {
        whenever(commandQueue.isRunning(CommandType.BASAL_PROFILE)).thenAnswer { profileWriteRunning }
        whenever(podStateManager.ltk).thenReturn(ByteArray(16))
        whenever(podStateManager.podId).thenReturn(12345L)
        whenever(podStateManager.isActivationCompleted).thenReturn(true)
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.COMPLETED)
        whenever(podStateManager.deliveryStatus).thenReturn(DeliveryStatus.SUSPENDED)
        whenever(bleManager.sendCommand(any(), any(), any())).thenPlay(Observable.error(IllegalStateException("Command lost")))
        doReturn("Pod left stopped").whenever(rh).gs(OmnipodCommonStrings.omnipod_common_pod_left_stopped)
    }

    @Test
    fun `a command that ends with nothing open queues no status read`() = runBlocking<Unit> {
        stubBasalCorrectionDrift(0.0)
        stubStopTempBasal()
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.COMPLETED)

        plugin.cancelTempBasal(false)

        verify(commandQueue, after(300).never()).readStatus(any())
    }

    @Test
    fun `a stop closes the link and drops the pod state in memory`() = runBlocking<Unit> {
        plugin.onStop()

        val order = inOrder(bleManager, podStateManager)
        order.verify(bleManager).closeLink()
        order.verify(podStateManager).bluetoothConnectionState = O5PodStateManager.BluetoothConnectionState.DISCONNECTED
        order.verify(podStateManager).onStop()
    }

    @Test
    fun `a bolus is refused while an earlier dose stays unresolved and no insulin is reported`() {
        whenever(podStateManager.ltk).thenReturn(ByteArray(16))
        whenever(podStateManager.podId).thenReturn(12345L)
        whenever(podStateManager.pendingDoseCommand).thenReturn(pendingBolus(sequenceNumber = 4))
        whenever(podStateManager.sequenceNumberOfLastProgrammingCommand).thenReturn(9)
        whenever(podStateManager.deliveryStatus).thenReturn(DeliveryStatus.BOLUS_AND_BASAL_ACTIVE)
        whenever(bleManager.sendCommand(any(), any(), any())).thenPlay(Observable.empty())

        val result = runBlocking {
            plugin.deliverTreatment(DetailedBolusInfo().also { it.insulin = 2.0; it.carbs = 0.0 })
        }

        assertThat(result.success).isFalse()
        assertThat(result.enacted).isFalse()
        assertThat(result.bolusDelivered).isEqualTo(0.0)
    }

    @Test
    fun `the guard lets a command through once the status read settles the earlier dose`() {
        whenever(podStateManager.ltk).thenReturn(ByteArray(16))
        whenever(podStateManager.podId).thenReturn(12345L)
        whenever(podStateManager.pendingDoseCommand)
            .thenReturn(pendingBolus(sequenceNumber = 9))
            .thenReturn(null)
        whenever(podStateManager.sequenceNumberOfLastProgrammingCommand).thenReturn(9)
        whenever(podStateManager.deliveryStatus).thenReturn(DeliveryStatus.BOLUS_AND_BASAL_ACTIVE)
        whenever(bleManager.connect(any(), any())).thenPlay(Observable.empty())
        whenever(bleManager.sendCommand(any(), any(), any())).thenPlay(Observable.empty())

        runBlocking { plugin.setTempBasalAbsolute(1.0, 30, false, PumpSync.TemporaryBasalType.NORMAL) }

        verify(bleManager, atLeast(2)).sendCommand(any(), any(), any())
    }

    @Test
    fun `nothing pending means no extra status read before a dose`() {
        whenever(podStateManager.ltk).thenReturn(ByteArray(16))
        whenever(podStateManager.podId).thenReturn(12345L)
        whenever(podStateManager.pendingDoseCommand).thenReturn(null)
        whenever(podStateManager.deliveryStatus).thenReturn(DeliveryStatus.BASAL_ACTIVE)
        whenever(bleManager.sendCommand(any(), any(), any())).thenPlay(Observable.empty())

        runBlocking { plugin.setTempBasalAbsolute(1.0, 30, false, PumpSync.TemporaryBasalType.NORMAL) }

        verify(bleManager, times(1)).sendCommand(any(), any(), any())
    }

    @Test
    fun `a canceled bolus reconnects and re-sends the stop command when the link dropped mid-delivery`() {
        var pending: O5PodStateManager.PendingDoseCommand? = null
        whenever(podStateManager.pendingDoseCommand).thenAnswer { pending }
        doAnswer {
            pending = it.getArgument(0)
            null
        }.whenever(podStateManager).pendingDoseCommand = anyOrNull()
        // As a real pod: an older number before the bolus, and the number of the bolus (0 in this mock) after it.
        var bolusSent = false
        whenever(podStateManager.sequenceNumberOfLastProgrammingCommand).thenAnswer { if (bolusSent) 0.toShort() else 9.toShort() }
        whenever(podStateManager.bolusPulsesRemaining).thenReturn(0)
        whenever(podStateManager.ltk).thenReturn(ByteArray(16))
        whenever(podStateManager.reservoirPulsesRemaining).thenReturn(2000)
        whenever(podStateManager.lastStatusResponseReceived).thenReturn(System.currentTimeMillis())
        whenever(podStateManager.lastBolusStartTime).thenReturn(null)
        whenever(podStateManager.lastBolusRequestedUnits).thenReturn(null)
        whenever(podStateManager.podId).thenReturn(12345L)
        // Not bolus-active: lets the initial gate pass and the retry loop settle after one cancel.
        whenever(podStateManager.deliveryStatus).thenReturn(DeliveryStatus.BASAL_ACTIVE)
        // Reconnect is a no-op success - simulates the link being brought back up before the stop.
        whenever(bleManager.connect(any(), any())).thenPlay(Observable.empty())
        // The user presses cancel while the bolus program command is in flight.
        whenever(bleManager.sendCommand(any(), any(), any())).thenPlay {
            val command = it.getArgument<Command>(0)
            if (command is ProgramBolusCommand) {
                pending = pending?.copy(confirmedByStatus = true)
                bolusSent = true
            }
            plugin.stopBolusDelivering()
            Observable.just<PodEvent>(PodEvent.CommandSent(command))
        }

        val result = runBlocking {
            plugin.deliverTreatment(DetailedBolusInfo().also { it.carbs = 0.0; it.insulin = 0.5 })
        }

        assertThat(result.success).isTrue()
        // The stop must reach the pod, and only after a (re)connect.
        verify(bleManager).connect(any(), any())
        verify(bleManager).sendCommand(argThat { this is StopDeliveryCommand }, any(), any())
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `bolus status and cancellation checks save a newly reported fault`(cancel: Boolean) = runBlocking {
        var pending: O5PodStateManager.PendingDoseCommand? = null
        var faulted = false
        var alarm: AlarmType? = null
        val fault = "Pod Fault: 020 ALARM_OCCLUDED"
        val ref = "17-00003-02251-020"
        whenever(podStateManager.pendingDoseCommand).thenAnswer { pending }
        doAnswer {
            pending = it.getArgument(0)
            null
        }.whenever(podStateManager).pendingDoseCommand = anyOrNull()
        whenever(podStateManager.isPodKaput).thenAnswer { faulted }
        whenever(podStateManager.alarmType).thenAnswer { alarm }
        whenever(podStateManager.pdmRef).thenAnswer { ref.takeIf { alarm != null } }
        whenever(podStateManager.podStatus).thenAnswer { if (faulted) PodStatus.ALARM else PodStatus.RUNNING_ABOVE_MIN_VOLUME }
        whenever(podStateManager.deliveryStatus).thenAnswer { if (faulted) DeliveryStatus.SUSPENDED else DeliveryStatus.BASAL_ACTIVE }
        whenever(podStateManager.sequenceNumberOfLastProgrammingCommand).thenReturn(0)
        whenever(podStateManager.bolusPulsesRemaining).thenReturn(0)
        whenever(podStateManager.ltk).thenReturn(ByteArray(16))
        whenever(podStateManager.reservoirPulsesRemaining).thenReturn(2000)
        whenever(podStateManager.podId).thenReturn(12345L)
        whenever(pumpSync.expectedPumpState()).thenReturn(pumpState())
        whenever(bleManager.connect(any(), any())).thenPlay(Observable.empty())
        doReturn(fault).whenever(rh).gs(OmnipodCommonStrings.omnipod_common_pod_status_pod_fault_description, AlarmType.ALARM_OCCLUDED.code, AlarmType.ALARM_OCCLUDED.toString())
        doReturn("Ref: $ref").whenever(rh).gs(OmnipodCommonStrings.omnipod_common_pdm_ref, ref)
        whenever(bleManager.sendCommand(any(), any(), any())).thenPlay {
            val command = it.getArgument<Command>(0)
            val alarmResponse = it.arguments[1] == AlarmStatusResponse::class
            Observable.defer {
                when {
                    command is ProgramBolusCommand -> {
                        pending = pending?.copy(confirmedByStatus = true)
                        if (cancel) plugin.stopBolusDelivering()
                    }
                    alarmResponse -> alarm = AlarmType.ALARM_OCCLUDED
                    command is GetStatusCommand || command is StopDeliveryCommand -> faulted = true
                }
                if (command is ProgramBolusCommand) Observable.just<PodEvent>(PodEvent.CommandSent(command))
                else Observable.empty<PodEvent>()
            }
        }

        val result = plugin.deliverTreatment(DetailedBolusInfo().also { it.carbs = 0.0; it.insulin = 0.05 })

        assertThat(result.success).isTrue()
        assertThat(result.bolusDelivered).isEqualTo(0.05)
        verifyZeroTempBasalSynced("12345")
        assertThat(alerts.activeKinds()).contains(OmnipodAlertKind.OCCLUSION)
        if (cancel) verify(bleManager).sendCommand(argThat { this is StopDeliveryCommand }, any(), any())
    }

    private fun pumpState(temporaryBasal: PumpSync.PumpState.TemporaryBasal? = null, serial: String = "", profile: PumpProfile? = null) =
        PumpSync.PumpState(temporaryBasal = temporaryBasal, extendedBolus = null, bolus = null, profile = profile, serialNumber = serial)

    private fun zeroTempBasal(type: PumpSync.TemporaryBasalType) = PumpSync.PumpState.TemporaryBasal(
        timestamp = 1_000L, duration = 60_000L, rate = 0.0, isAbsolute = true, type = type, id = 1L, pumpId = 1L
    )

    private suspend fun verifyZeroTempBasalSynced(serial: String) {
        verify(pumpSync).syncTemporaryBasalWithPumpId(
            any(), argThat { this.cU == 0.0 }, any(), eq(true), eq(PumpSync.TemporaryBasalType.PUMP_SUSPEND),
            any(), eq(PumpType.OMNIPOD_5), eq(serial)
        )
    }

    private suspend fun stubStopTempBasal() {
        whenever(pumpSync.syncStopTemporaryBasalWithPumpId(any(), any(), any(), any(), any())).thenReturn(true)
        whenever(pumpSync.syncTemporaryBasalWithPumpId(any(), any(), any(), any(), anyOrNull(), any(), any(), any())).thenReturn(true)
    }

    private suspend fun verifyNoTempBasalSynced() {
        verify(pumpSync, never()).syncTemporaryBasalWithPumpId(any(), any(), any(), any(), anyOrNull(), any(), any(), any())
    }

    @Test
    fun `a faulted pod records a zero temp basal under the pod serial`() = runBlocking<Unit> {
        whenever(podStateManager.isPodKaput).thenReturn(true)
        whenever(podStateManager.podId).thenReturn(9999L)
        whenever(pumpSync.expectedPumpState()).thenReturn(pumpState())

        plugin.checkPodKaput()

        verifyZeroTempBasalSynced("9999")
    }

    /** AAPS found the fault later than it happened. The insulin after the fault was not given and must not count. */
    @Test
    fun `the zero temp basal of a faulted pod starts when the pod stopped`() = runBlocking<Unit> {
        stubStopTempBasal()
        whenever(podStateManager.isPodKaput).thenReturn(true)
        whenever(podStateManager.podId).thenReturn(9999L)
        whenever(podStateManager.deliveryStoppedAt).thenReturn(5_000L)
        whenever(pumpSync.expectedPumpState()).thenReturn(pumpState())

        plugin.checkPodKaput()

        verify(pumpSync).syncTemporaryBasalWithPumpId(
            eq(5_000L), argThat { this.cU == 0.0 }, any(), eq(true), eq(PumpSync.TemporaryBasalType.PUMP_SUSPEND),
            eq(5_000L), eq(PumpType.OMNIPOD_5), eq("9999")
        )
        // Used once: a later record must not start in the past.
        verify(podStateManager).deliveryStoppedAt = null
    }

    @Test
    fun `the time a faulted pod stopped is kept when AAPS does not take the record`() = runBlocking<Unit> {
        whenever(pumpSync.syncTemporaryBasalWithPumpId(any(), any(), any(), any(), anyOrNull(), any(), any(), any())).thenReturn(false)
        whenever(podStateManager.isPodKaput).thenReturn(true)
        whenever(podStateManager.podId).thenReturn(9999L)
        whenever(podStateManager.deliveryStoppedAt).thenReturn(5_000L)
        whenever(pumpSync.expectedPumpState()).thenReturn(pumpState())

        plugin.checkPodKaput()

        verify(podStateManager, never()).deliveryStoppedAt = null
    }

    @Test
    fun `a discarded pod with a fault still records the time it stopped`() = runBlocking<Unit> {
        stubStopTempBasal()
        var stoppedAt: Long? = 5_000L
        whenever(podStateManager.podId).thenReturn(9999L)
        whenever(podStateManager.deliveryStoppedAt).thenAnswer { stoppedAt }
        doAnswer { stoppedAt = null }.whenever(podStateManager).reset()
        whenever(pumpSync.expectedPumpState()).thenReturn(pumpState())

        plugin.removeDiscardedPod()

        verify(pumpSync, timeout(2_000)).syncTemporaryBasalWithPumpId(
            eq(5_000L), argThat { this.cU == 0.0 }, any(), eq(true), eq(PumpSync.TemporaryBasalType.PUMP_SUSPEND),
            eq(5_000L), eq(PumpType.OMNIPOD_5), eq("9999")
        )
    }

    @Test
    fun `a faulted pod does not record a second zero temp basal when one is already running`() = runBlocking<Unit> {
        whenever(podStateManager.isPodKaput).thenReturn(true)
        whenever(podStateManager.podId).thenReturn(9999L)
        whenever(pumpSync.expectedPumpState()).thenReturn(pumpState(zeroTempBasal(PumpSync.TemporaryBasalType.PUMP_SUSPEND)))

        plugin.checkPodKaput()

        verifyNoTempBasalSynced()
    }

    @Test
    fun `a faulted pod replaces a short zero temp basal from the loop`() = runBlocking<Unit> {
        whenever(podStateManager.isPodKaput).thenReturn(true)
        whenever(podStateManager.podId).thenReturn(9999L)
        whenever(pumpSync.expectedPumpState()).thenReturn(pumpState(zeroTempBasal(PumpSync.TemporaryBasalType.NORMAL)))

        plugin.checkPodKaput()

        verifyZeroTempBasalSynced("9999")
    }

    @Test
    fun `a healthy pod records no zero temp basal`() = runBlocking<Unit> {
        whenever(podStateManager.isPodKaput).thenReturn(false)

        plugin.checkPodKaput()

        verifyNoTempBasalSynced()
    }

    @Test
    fun `no running pod records a zero temp basal under the serial AAPS has registered`() = runBlocking<Unit> {
        whenever(podStateManager.isPodRunning).thenReturn(false)
        whenever(pumpSync.expectedPumpState()).thenReturn(pumpState(serial = "4242"))

        plugin.createFakeTBRWhenNoActivePod()

        verifyZeroTempBasalSynced("4242")
    }

    @Test
    fun `no running pod and no registered pump records the zero temp basal under the unpaired serial`() = runBlocking<Unit> {
        whenever(podStateManager.isPodRunning).thenReturn(false)
        whenever(pumpSync.expectedPumpState()).thenReturn(pumpState(serial = ""))

        plugin.createFakeTBRWhenNoActivePod()

        verifyZeroTempBasalSynced(O5PumpPlugin.UNPAIRED_SERIAL)
    }

    /** Kept there, the record would count as a temp basal of the next pod. */
    @Test
    fun `the zero temp basal of the time without a pod is not stored in the pod state`() = runBlocking<Unit> {
        whenever(podStateManager.isPodRunning).thenReturn(false)
        whenever(podStateManager.podId).thenReturn(null)
        whenever(pumpSync.expectedPumpState()).thenReturn(pumpState(serial = "4242"))

        plugin.createFakeTBRWhenNoActivePod()

        verifyZeroTempBasalSynced("4242")
        verify(podStateManager, never()).activeTempBasalRate = 0.0
    }

    @Test
    fun `a running pod gets no fake zero temp basal`() = runBlocking<Unit> {
        whenever(podStateManager.isPodRunning).thenReturn(true)

        plugin.createFakeTBRWhenNoActivePod()

        verifyNoTempBasalSynced()
        verify(pumpSync, never()).expectedPumpState()
    }

    @Test
    fun `deactivation records a zero temp basal under the old pod serial`() = runBlocking<Unit> {
        whenever(podStateManager.podId).thenReturn(12345L)
        whenever(bleManager.sendCommand(any(), any(), any())).thenPlay(Observable.empty())
        whenever(pumpSync.expectedPumpState()).thenReturn(pumpState(serial = "12345"))

        plugin.executeCustomCommand(CommandDeactivatePod())

        verifyZeroTempBasalSynced("12345")
    }

    @Test
    fun `suspending delivery records a zero temp basal`() = runBlocking<Unit> {
        whenever(podStateManager.podId).thenReturn(12345L)
        whenever(bleManager.sendCommand(any(), any(), any())).thenPlay(Observable.empty())

        plugin.executeCustomCommand(CommandSuspendDelivery())

        verifyZeroTempBasalSynced("12345")
    }

    @Test
    fun `a confirmed temp basal cancel tells AAPS the temp basal ended`() = runBlocking<Unit> {
        stubStopTempBasal()
        whenever(podStateManager.podId).thenReturn(12345L)
        whenever(podStateManager.pendingDoseCommand).thenReturn(null)
        whenever(podStateManager.deliveryStatus).thenReturn(DeliveryStatus.TEMP_BASAL_ACTIVE, DeliveryStatus.BASAL_ACTIVE)
        whenever(bleManager.sendCommand(any(), any(), any())).thenPlay(Observable.empty())

        val result = plugin.cancelTempBasal(false)

        assertThat(result.enacted).isTrue()
        verify(pumpSync).syncStopTemporaryBasalWithPumpId(any(), any(), eq(PumpType.OMNIPOD_5), eq("12345"), any())
    }

    @Test
    fun `a temp basal cancel while delivery is suspended keeps the zero temp basal`() = runBlocking<Unit> {
        whenever(podStateManager.podId).thenReturn(12345L)
        whenever(podStateManager.pendingDoseCommand).thenReturn(null)
        whenever(podStateManager.deliveryStatus).thenReturn(DeliveryStatus.SUSPENDED)
        whenever(pumpSync.expectedPumpState()).thenReturn(pumpState(zeroTempBasal(PumpSync.TemporaryBasalType.PUMP_SUSPEND)))
        whenever(bleManager.sendCommand(any(), any(), any())).thenPlay(Observable.empty())

        plugin.cancelTempBasal(false)

        verify(pumpSync, never()).syncStopTemporaryBasalWithPumpId(any(), any(), any(), any(), any())
        verify(podStateManager, never()).activeTempBasalRate = null
    }

    @Test
    fun `a reconciled temp basal cancel tells AAPS the temp basal ended`() = runBlocking<Unit> {
        stubStopTempBasal()
        whenever(podStateManager.podId).thenReturn(12345L)
        whenever(podStateManager.pendingDoseCommand).thenReturn(
            O5PodStateManager.PendingDoseCommand(
                type = O5PodStateManager.PendingDoseType.TEMP_BASAL_CANCEL, startedAt = 5_000L, sequenceNumber = 4, historyId = 7L
            )
        )
        whenever(podStateManager.sequenceNumberOfLastProgrammingCommand).thenReturn(4)
        whenever(podStateManager.deliveryStatus).thenReturn(DeliveryStatus.BASAL_ACTIVE)

        plugin.reconcilePendingDose()

        verify(pumpSync).syncStopTemporaryBasalWithPumpId(eq(5_000L), eq(7L), eq(PumpType.OMNIPOD_5), eq("12345"), any())
    }

    @Test
    fun `a reconciled basal program ends the temp basal and stores the pod time zone`() = runBlocking<Unit> {
        stubStopTempBasal()
        whenever(podStateManager.podId).thenReturn(12345L)
        whenever(podStateManager.pendingDoseCommand).thenReturn(
            O5PodStateManager.PendingDoseCommand(
                type = O5PodStateManager.PendingDoseType.BASAL_PROGRAM, startedAt = 5_000L, sequenceNumber = 4, historyId = 7L,
                requestedBasalProgram = BasalProgram(listOf(BasalProgram.Segment(0, 48, 100)))
            )
        )
        whenever(podStateManager.sequenceNumberOfLastProgrammingCommand).thenReturn(4)
        whenever(podStateManager.deliveryStatus).thenReturn(DeliveryStatus.BASAL_ACTIVE)

        plugin.reconcilePendingDose()

        verify(pumpSync).syncStopTemporaryBasalWithPumpId(eq(5_000L), eq(7L), eq(PumpType.OMNIPOD_5), eq("12345"), any())
        verify(podStateManager).updateTimeZone()
        verify(podStateManager).deliverySuspended = false
    }

    private fun flatProfile(): PumpProfile = mock<PumpProfile>().also {
        whenever(it.getBasalValues()).thenReturn(arrayOf(Profile.ProfileValue(0, 1.0)))
    }

    @Test
    fun `profile change disables the suspend alert even when it was previously disabled`() = runBlocking<Unit> {
        stubStopTempBasal()
        whenever(podStateManager.ltk).thenReturn(ByteArray(16))
        whenever(podStateManager.isActivationCompleted).thenReturn(true)
        whenever(podStateManager.podId).thenReturn(12345L)
        whenever(podStateManager.deliveryStatus).thenReturn(DeliveryStatus.BASAL_ACTIVE)
        var suspendAlertsEnabled = false
        whenever(podStateManager.suspendAlertsEnabled).thenAnswer { suspendAlertsEnabled }
        doAnswer {
            suspendAlertsEnabled = it.getArgument(0)
            null
        }.whenever(podStateManager).suspendAlertsEnabled = any()
        whenever(bleManager.sendCommand(any(), any(), any())).thenPlay(Observable.empty())

        stubAcceptedDoseCommands()
        val result = plugin.setNewBasalProfile(flatProfile())

        assertThat(result.success).isTrue()
        assertThat(result.enacted).isTrue()
        inOrder(bleManager, podStateManager) {
            verify(bleManager).sendCommand(argThat { this is SuspendDeliveryCommand }, any(), any())
            verify(podStateManager).suspendAlertsEnabled = true
            verify(bleManager).sendCommand(argThat { this is ProgramBasalCommand }, any(), any())
            verify(bleManager).sendCommand(argThat { this is ProgramAlertsCommand }, any(), any())
            verify(podStateManager).suspendAlertsEnabled = false
        }
        assertThat(suspendAlertsEnabled).isFalse()
    }

    @Test
    fun `failed profile write keeps the suspend alert armed`() = runBlocking<Unit> {
        stubStopTempBasal()
        whenever(podStateManager.ltk).thenReturn(ByteArray(16))
        whenever(podStateManager.isActivationCompleted).thenReturn(true)
        whenever(podStateManager.podId).thenReturn(12345L)
        whenever(podStateManager.deliveryStatus).thenReturn(DeliveryStatus.BASAL_ACTIVE)
        whenever(bleManager.sendCommand(any(), any(), any())).thenPlay(Observable.empty())
        whenever(bleManager.sendCommand(argThat { this is ProgramBasalCommand }, any(), any()))
            .thenPlay(Observable.error(IllegalStateException("Profile write failed")))

        val result = plugin.setNewBasalProfile(flatProfile())

        assertThat(result.success).isFalse()
        verify(podStateManager).suspendAlertsEnabled = true
        verify(podStateManager, never()).suspendAlertsEnabled = false
        verify(bleManager, never()).sendCommand(argThat { this is ProgramAlertsCommand }, any(), any())
    }

    @Test
    fun `setting a basal profile records the suspend, then ends it, and posts no PROFILE_SET_OK itself`() = runBlocking<Unit> {
        stubStopTempBasal()
        whenever(podStateManager.ltk).thenReturn(ByteArray(16))
        whenever(podStateManager.isActivationCompleted).thenReturn(true)
        whenever(podStateManager.podId).thenReturn(12345L)
        whenever(podStateManager.pendingDoseCommand).thenReturn(null)
        whenever(podStateManager.deliveryStatus).thenReturn(DeliveryStatus.BASAL_ACTIVE)
        whenever(bleManager.sendCommand(any(), any(), any())).thenPlay(Observable.empty())

        stubAcceptedDoseCommands()
        val result = plugin.setNewBasalProfile(flatProfile())

        assertThat(result.success).isTrue()
        assertThat(result.enacted).isTrue()
        verifyZeroTempBasalSynced("12345")
        verify(pumpSync).syncStopTemporaryBasalWithPumpId(any(), any(), eq(PumpType.OMNIPOD_5), eq("12345"), any())
        verify(podStateManager).confirmTimeZone(any())
        verify(notificationManager, never()).post(eq(NotificationId.PROFILE_SET_OK), any<TextRef>(), any(), any(), any(), any(), anyOrNull(), any(), anyOrNull())
    }

    @Test
    fun `resuming delivery ends the zero temp basal`() = runBlocking<Unit> {
        stubStopTempBasal()
        val profile = flatProfile()
        whenever(podStateManager.ltk).thenReturn(ByteArray(16))
        whenever(podStateManager.isActivationCompleted).thenReturn(true)
        whenever(podStateManager.podId).thenReturn(12345L)
        whenever(podStateManager.pendingDoseCommand).thenReturn(null)
        whenever(podStateManager.deliveryStatus).thenReturn(DeliveryStatus.SUSPENDED)
        whenever(pumpSync.expectedPumpState()).thenReturn(pumpState(zeroTempBasal(PumpSync.TemporaryBasalType.PUMP_SUSPEND), profile = profile))
        whenever(bleManager.sendCommand(any(), any(), any())).thenPlay(Observable.empty())

        stubAcceptedDoseCommands()
        val result = plugin.executeCustomCommand(CommandResumeDelivery())

        assertThat(result.success).isTrue()
        verify(pumpSync).syncStopTemporaryBasalWithPumpId(any(), any(), eq(PumpType.OMNIPOD_5), eq("12345"), any())
    }

    @Test
    fun `setting a basal profile before pairing is deferred, not reported as a write`() = runBlocking<Unit> {
        whenever(podStateManager.ltk).thenReturn(null)
        whenever(podStateManager.isActivationCompleted).thenReturn(false)

        val result = plugin.setNewBasalProfile(flatProfile())

        assertThat(result.success).isTrue()
        assertThat(result.enacted).isFalse()
        verify(bleManager, never()).sendCommand(any(), any(), any())
    }

    /**
     * Seen on a real pod on 2026-11-16: KeepAlive queued a profile write during the first activation step, and it ran
     * right after it, before the cannula step.
     */
    @Test
    fun `setting a basal profile between the two activation steps is deferred and sends nothing to the pod`() = runBlocking<Unit> {
        whenever(podStateManager.ltk).thenReturn(ByteArray(16))
        whenever(podStateManager.podId).thenReturn(12345L)
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.PHASE_1_COMPLETED)
        whenever(podStateManager.isActivationCompleted).thenReturn(false)
        whenever(podStateManager.deliveryStatus).thenReturn(DeliveryStatus.SUSPENDED)

        val result = plugin.setNewBasalProfile(flatProfile())

        assertThat(result.success).isTrue()
        assertThat(result.enacted).isFalse()
        verify(bleManager, never()).sendCommand(any(), any(), any())
        verifyBlocking(history, never()) { createRecord(any(), any(), any(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull(), anyOrNull()) }
    }

    /** Starts the driver with its scope on [scheduler], so its minute checks run in virtual time. */
    private suspend fun startInTestTime(scheduler: TestCoroutineScheduler) {
        whenever(preferences.observe(any<BooleanNonPreferenceKey>())).thenReturn(MutableStateFlow(true))
        whenever(preferences.observe(any<IntNonPreferenceKey>())).thenReturn(MutableStateFlow(0))
        whenever(preferences.observe(any<StringNonPreferenceKey>())).thenReturn(MutableStateFlow(""))
        plugin.dispatcher = StandardTestDispatcher(scheduler)
        plugin.onStart()
        scheduler.runCurrent()
    }

    private fun TestCoroutineScheduler.advanceAndRun(millis: Long) {
        advanceTimeBy(millis)
        runCurrent()
    }

    @Test
    fun `a dose left unconfirmed at the start gets a status read each minute until it is confirmed`() = runBlocking<Unit> {
        val reason = rh.gs(Omnipod5Strings.omnipod_5_unconfirmed_command)
        var pending: O5PodStateManager.PendingDoseCommand? = pendingBolus(sequenceNumber = 4)
        whenever(podStateManager.pendingDoseCommand).thenAnswer { pending }
        whenever(podStateManager.activationProgress).thenReturn(ActivationProgress.COMPLETED)
        val scheduler = TestCoroutineScheduler()
        startInTestTime(scheduler)

        scheduler.advanceAndRun(59_000)
        verify(commandQueue, after(300).never()).readStatus(reason)
        scheduler.advanceAndRun(2_000)
        verify(commandQueue, timeout(2_000).times(1)).readStatus(reason)
        scheduler.advanceAndRun(60_000)
        verify(commandQueue, timeout(2_000).times(2)).readStatus(reason)
        // Confirmed: the next check finds nothing open, and the checks end
        pending = null
        scheduler.advanceAndRun(180_000)
        verify(commandQueue, after(300).times(2)).readStatus(reason)
        plugin.onStop()
    }

    @Test
    fun `while the driver runs its minute check warns when no pod runs`() = runBlocking<Unit> {
        whenever(podStateManager.isPodRunning).thenReturn(false)
        val scheduler = TestCoroutineScheduler()
        startInTestTime(scheduler)

        scheduler.advanceAndRun(59_000)
        verifyTextRefPosted(NotificationId.OMNIPOD_POD_NOT_ATTACHED, never())
        scheduler.advanceAndRun(2_000)
        verifyTextRefPosted(NotificationId.OMNIPOD_POD_NOT_ATTACHED)
        plugin.onStop()
    }

    private fun verifyTextRefPosted(id: NotificationId, mode: VerificationMode = times(1)) {
        verify(notificationManager, mode).post(eq(id), any<TextRef>(), any(), any(), any(), any(), anyOrNull(), any(), anyOrNull())
    }

    @Test
    fun `pod warnings report a missing pod, but only once per 15 minutes`() {
        whenever(podStateManager.isPodRunning).thenReturn(false)

        plugin.updatePodWarnings()
        plugin.updatePodWarnings()

        verifyTextRefPosted(NotificationId.OMNIPOD_POD_NOT_ATTACHED)
    }

    @Test
    fun `a suspended pod is a pump alert, not a card`() {
        whenever(podStateManager.isPodRunning).thenReturn(true)
        whenever(podStateManager.isSuspended).thenReturn(true)
        whenever(podStateManager.isActivationCompleted).thenReturn(true)
        whenever(podStateManager.deliveryStatus).thenReturn(DeliveryStatus.SUSPENDED)
        whenever(podStateManager.podId).thenReturn(9999L)

        plugin.updatePodWarnings()
        plugin.updateAlerts()

        verify(notificationManager).dismiss(NotificationId.OMNIPOD_POD_NOT_ATTACHED)
        verify(notificationManager, never()).post(any(), any<TextRef>(), any(), any(), any(), any(), anyOrNull(), any(), anyOrNull())
        assertThat(alerts.activeKinds()).containsExactly(OmnipodAlertKind.DELIVERY_SUSPENDED)
    }

    @Test
    fun `pod warnings report a pod time zone that differs from the phone`() {
        whenever(podStateManager.isPodRunning).thenReturn(true)
        whenever(podStateManager.isSuspended).thenReturn(false)
        whenever(podStateManager.sameTimeZone).thenReturn(false)

        plugin.updatePodWarnings()

        verifyTextRefPosted(NotificationId.OMNIPOD_TIME_OUT_OF_SYNC)
    }

    @Test
    fun `pod warnings stay quiet for a healthy running pod`() {
        whenever(podStateManager.isPodRunning).thenReturn(true)
        whenever(podStateManager.isSuspended).thenReturn(false)
        whenever(podStateManager.sameTimeZone).thenReturn(true)

        plugin.updatePodWarnings()

        verify(notificationManager, never()).post(any(), any<TextRef>(), any(), any(), any(), any(), anyOrNull(), any(), anyOrNull())
        verify(notificationManager, never()).post(
            any(), any<String>(), level = any(), validMinutes = any(),
            sound = anyOrNull(), actions = any(), validityCheck = anyOrNull()
        )
    }

    private companion object {

        const val CONTROLLER_ID = 0xABCDE0L
    }
}
