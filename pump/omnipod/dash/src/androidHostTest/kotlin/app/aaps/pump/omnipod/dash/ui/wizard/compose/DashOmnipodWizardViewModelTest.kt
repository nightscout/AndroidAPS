package app.aaps.pump.omnipod.dash.ui.wizard.compose

import app.aaps.core.data.model.ICfg
import app.aaps.core.data.model.TE
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.insulin.InsulinManager
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileRepository
import app.aaps.core.interfaces.profile.ProfileStore
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.Event
import app.aaps.core.interfaces.rx.events.EventShowDialog
import app.aaps.core.interfaces.utils.fabric.FabricPrivacy
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.omnipod.common.bledriver.pod.definition.AlarmType
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodStatus
import app.aaps.pump.omnipod.common.bledriver.pod.state.OmnipodDashPodStateManager
import app.aaps.pump.omnipod.common.queue.command.CommandDeactivatePod
import app.aaps.pump.omnipod.common.queue.command.CommandInitializePod
import app.aaps.pump.omnipod.common.queue.command.CommandInsertCannula
import app.aaps.pump.omnipod.common.ui.wizard.compose.ActionState
import app.aaps.pump.omnipod.common.ui.wizard.compose.ActivationType
import app.aaps.pump.omnipod.common.ui.wizard.compose.OmnipodWizardStep
import app.aaps.pump.omnipod.dash.OmnipodDashLogSource
import app.aaps.pump.omnipod.dash.OmnipodDashPumpPlugin
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.MockitoAnnotations
import org.mockito.kotlin.any
import org.mockito.kotlin.argThat
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.timeout
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyBlocking
import org.mockito.kotlin.whenever

/**
 * Unit test for [DashOmnipodWizardViewModel]'s synchronous, pure wizard-navigation and selection
 * logic (inherited from OmnipodWizardViewModel and the Dash pod-state overrides).
 *
 * The VM's init{} launches a coroutine (loadInsulins / site-rotation / profile-gate) via
 * viewModelScope. A StandardTestDispatcher as Main DEFERS that coroutine (no advanceUntilIdle here),
 * so construction stays clean and every assertion runs against the deterministic default state.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class DashOmnipodWizardViewModelTest {

    @Mock private lateinit var omnipodDashPumpPlugin: OmnipodDashPumpPlugin
    @Mock private lateinit var podStateManager: OmnipodDashPodStateManager
    @Mock private lateinit var preferences: Preferences
    @Mock private lateinit var rh: ResourceHelper
    @Mock private lateinit var commandQueue: CommandQueue
    @Mock private lateinit var fabricPrivacy: FabricPrivacy
    @Mock private lateinit var insulinManager: InsulinManager
    @Mock private lateinit var profileFunction: ProfileFunction
    @Mock private lateinit var profileRepository: ProfileRepository
    @Mock private lateinit var persistenceLayer: PersistenceLayer
    @Mock private lateinit var pumpEnactResultProvider: () -> PumpEnactResult
    @Mock private lateinit var logger: AAPSLogger
    @Mock private lateinit var rxBus: RxBus

    private lateinit var sut: DashOmnipodWizardViewModel
    private val mainDispatcher = StandardTestDispatcher()

    @BeforeEach
    fun setUp() {
        MockitoAnnotations.openMocks(this)
        Dispatchers.setMain(mainDispatcher)
        sut = DashOmnipodWizardViewModel(
            omnipodDashPumpPlugin, podStateManager, preferences, rh, commandQueue,
            fabricPrivacy, insulinManager, profileFunction,
            profileRepository, persistenceLayer, pumpEnactResultProvider, logger, rxBus
        )
    }

    /** Runs the init of the wizard, which loads the insulins, so a test can choose one after it. */
    private fun runInit(insulins: List<ICfg>) {
        whenever(insulinManager.insulins).thenReturn(ArrayList(insulins))
        runBlocking { whenever(persistenceLayer.getTherapyEventDataFromTime(any(), any())).thenReturn(emptyList()) }
        mainDispatcher.scheduler.advanceUntilIdle()
    }

    /** The message of the one dialog the wizard sent. */
    private fun dialogMessage(): String {
        val sent = argumentCaptor<Event>()
        verify(rxBus).send(sent.capture())
        return (sent.firstValue as EventShowDialog.Ok).message
    }

    // A refused switch was only logged: the gate did nothing and did not say why.
    @Test
    fun `a profile the gate cannot activate says why and stays on the gate`() = runBlocking<Unit> {
        val insulin = ICfg("Fiasp", peak = 55, dia = 7.0, concentration = 1.0)
        runInit(listOf(insulin))
        whenever(rh.gs(any<TextRef>())).thenReturn("text")
        whenever(profileRepository.profile).thenReturn(MutableStateFlow(mock<ProfileStore>()))
        // createProfileSwitch is not stubbed, so it refuses (null).
        whenever(profileFunction.profileSwitchRefusal(any(), eq("Night"), any(), any(), any(), eq(insulin))).thenReturn("The pump cannot take it")
        sut.selectProfile("Night")

        sut.activateSelectedProfile()
        mainDispatcher.scheduler.advanceUntilIdle()

        assertThat(dialogMessage()).isEqualTo("The pump cannot take it")
        assertThat(sut.currentStep.value).isNull()
    }

    // The pod is running by then, so the wizard goes on, but the user must know the old insulin is still in use.
    @Test
    fun `an insulin that is not switched says so`() = runBlocking<Unit> {
        val chosen = ICfg("Lyumjev", peak = 45, dia = 7.0, concentration = 1.0)
        runInit(listOf(ICfg("Fiasp", peak = 55, dia = 7.0, concentration = 1.0), chosen))
        whenever(rh.gs(any<TextRef>())).thenReturn("The insulin was not switched.")
        // A mocked suspend Boolean answers null, so the refusal is stubbed.
        whenever(profileFunction.createProfileSwitchWithNewInsulin(chosen, OmnipodDashLogSource)).thenReturn(false)
        sut.selectInsulin(chosen)

        sut.executeInsulinProfileSwitch()
        mainDispatcher.scheduler.advanceUntilIdle()

        assertThat(dialogMessage()).isEqualTo("The insulin was not switched.")
        verifyBlocking(profileFunction) { createProfileSwitchWithNewInsulin(chosen, OmnipodDashLogSource) }
    }

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun defaultState_isIdleAndUninitialized() {
        assertThat(sut.currentStep.value).isNull()
        assertThat(sut.totalSteps.value).isEqualTo(0)
        assertThat(sut.currentStepIndex.value).isEqualTo(0)
        assertThat(sut.canGoBack.value).isFalse()
        assertThat(sut.actionState.value).isEqualTo(ActionState.Idle)
        assertThat(sut.ready.value).isFalse()
        assertThat(sut.availableInsulins.value).isEmpty()
        assertThat(sut.selectedInsulin.value).isNull()
        assertThat(sut.showInsulinStep).isFalse()
        assertThat(sut.siteLocation.value).isEqualTo(TE.Location.NONE)
        assertThat(sut.siteArrow.value).isEqualTo(TE.Arrow.NONE)
    }

    // These two decide if the error of an activation step offers "Deactivate Pod". Both were always false for Dash, so a
    // pod that failed with LUMP_OF_COAL offered only Retry, which cannot work.

    @Test
    fun `a healthy pod during the activation is not in alarm and not past its activation time`() {
        whenever(podStateManager.podStatus).thenReturn(PodStatus.CLUTCH_DRIVE_ENGAGED)

        assertThat(sut.isPodInAlarm()).isFalse()
        assertThat(sut.isPodActivationTimeExceeded()).isFalse()
        assertThat(sut.isPodDeactivatable()).isTrue()
    }

    @Test
    fun `a pod with no status yet is not in alarm and not past its activation time`() {
        assertThat(sut.isPodInAlarm()).isFalse()
        assertThat(sut.isPodActivationTimeExceeded()).isFalse()
    }

    @Test
    fun `a pod that reports LUMP_OF_COAL is past its activation time`() {
        whenever(podStateManager.podStatus).thenReturn(PodStatus.LUMP_OF_COAL)

        assertThat(sut.isPodActivationTimeExceeded()).isTrue()
    }

    @Test
    fun `a pod with an alarm is in alarm`() {
        whenever(podStateManager.alarmType).thenReturn(AlarmType.ALARM_OCCLUDED)

        assertThat(sut.isPodInAlarm()).isTrue()
    }

    @Test
    fun `a pod that reports ALARM before its fault code is read is in alarm`() {
        whenever(podStateManager.podStatus).thenReturn(PodStatus.ALARM)

        assertThat(sut.isPodInAlarm()).isTrue()
    }

    @Test
    fun `the fault code NONE is not an alarm`() {
        whenever(podStateManager.alarmType).thenReturn(AlarmType.NONE)
        whenever(podStateManager.podStatus).thenReturn(PodStatus.CLUTCH_DRIVE_ENGAGED)

        assertThat(sut.isPodInAlarm()).isFalse()
    }

    @Test
    fun profileGateStep_hasNoBodyTextResource() {
        // PROFILE_GATE uses its own composable and returns the literal 0 (deterministic, no R lookup).
        assertThat(sut.getTextForStep(OmnipodWizardStep.PROFILE_GATE)).isEqualTo(TextRef.Literal(""))
    }

    @Test
    fun initializeDeactivation_buildsThreeStepFlow() {
        sut.initializeDeactivation()

        assertThat(sut.totalSteps.value).isEqualTo(3)
        assertThat(sut.currentStepIndex.value).isEqualTo(0)
        assertThat(sut.currentStep.value).isEqualTo(OmnipodWizardStep.START_POD_DEACTIVATION)
        assertThat(sut.canGoBack.value).isFalse()

        sut.moveToNext()
        assertThat(sut.currentStepIndex.value).isEqualTo(1)
        assertThat(sut.currentStep.value).isEqualTo(OmnipodWizardStep.DEACTIVATE_POD)

        sut.moveToNext()
        assertThat(sut.currentStepIndex.value).isEqualTo(2)
        assertThat(sut.currentStep.value).isEqualTo(OmnipodWizardStep.POD_DEACTIVATED)
    }

    @Test
    fun initializeActivationLong_buildsFullFlow_withoutOptionalSteps() {
        // No extra profile gate, no insulin step (0 insulins), no site-location step.
        whenever(preferences.get(BooleanKey.SiteRotationManagePump)).thenReturn(false)

        sut.initializeActivation(ActivationType.LONG)

        assertThat(sut.totalSteps.value).isEqualTo(5)
        assertThat(sut.currentStepIndex.value).isEqualTo(0)
        assertThat(sut.currentStep.value).isEqualTo(OmnipodWizardStep.START_POD_ACTIVATION)

        sut.moveToNext()
        assertThat(sut.currentStep.value).isEqualTo(OmnipodWizardStep.INITIALIZE_POD)
    }

    @Test
    fun selectInsulin_updatesSelectedInsulin() {
        val insulin: ICfg = mock()

        sut.selectInsulin(insulin)

        assertThat(sut.selectedInsulin.value).isSameInstanceAs(insulin)
    }

    @Test
    fun selectProfile_updatesSelectedProfile() {
        sut.selectProfile("Default")

        assertThat(sut.selectedProfile.value).isEqualTo("Default")
    }

    @Test
    fun updateSiteLocationAndArrow_areReflectedInSelectors() {
        sut.updateSiteLocation(TE.Location.SIDE_RIGHT_UPPER_ARM)
        sut.updateSiteArrow(TE.Arrow.UP)

        assertThat(sut.siteLocation.value).isEqualTo(TE.Location.SIDE_RIGHT_UPPER_ARM)
        assertThat(sut.siteArrow.value).isEqualTo(TE.Arrow.UP)
        assertThat(sut.getSelectedSiteLocation()).isEqualTo(TE.Location.SIDE_RIGHT_UPPER_ARM)
        assertThat(sut.getSelectedSiteArrow()).isEqualTo(TE.Arrow.UP)
    }

    // The wizard does not talk to the pod. Each step that does is one command of the queue.

    private fun runStep(step: OmnipodWizardStep) {
        sut.moveToStep(step)
        sut.executeAction()
    }

    @Test
    fun `pairing and priming the pod is a command of the queue`() {
        runStep(OmnipodWizardStep.INITIALIZE_POD)

        verifyBlocking(commandQueue, timeout(2_000)) { customCommand(argThat { this is CommandInitializePod }) }
    }

    @Test
    fun `inserting the cannula is a command of the queue`() {
        runStep(OmnipodWizardStep.INSERT_CANNULA)

        verifyBlocking(commandQueue, timeout(2_000)) { customCommand(argThat { this is CommandInsertCannula }) }
    }

    // "Deactivate Pod" on the error of an activation step goes on to the deactivation in the same wizard. Before, it closed
    // the wizard, and the user saw "Activate Pod" and "Deactivate Pod" side by side.
    @Test
    fun `the deactivation after a failed activation step starts clean`() {
        runStep(OmnipodWizardStep.INITIALIZE_POD) // the unstubbed queue gives no result, so the step fails
        val deadline = System.currentTimeMillis() + 2_000
        while (sut.actionState.value !is ActionState.Error && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertThat(sut.actionState.value).isInstanceOf(ActionState.Error::class.java)

        sut.initializeDeactivation()

        assertThat(sut.currentStep.value).isEqualTo(OmnipodWizardStep.START_POD_DEACTIVATION)
        assertThat(sut.actionState.value).isEqualTo(ActionState.Idle)
    }

    @Test
    fun `deactivating the pod is a command of the queue`() {
        runStep(OmnipodWizardStep.DEACTIVATE_POD)

        verifyBlocking(commandQueue, timeout(2_000)) { customCommand(argThat { this is CommandDeactivatePod }) }
    }

    // The deactivation step counts the seconds from this time, so the user sees that AAPS still tries to reach the pod.
    @Test
    fun `the deactivation keeps its start time while it runs and drops it at the end`() = runBlocking<Unit> {
        val answer = CompletableDeferred<PumpEnactResult>()
        whenever(commandQueue.customCommand(any())).doSuspendableAnswer { answer.await() }
        val failed = mock<PumpEnactResult>()
        whenever(failed.success).thenReturn(false)
        whenever(failed.comment).thenReturn("No answer from the pod")
        assertThat(sut.actionStartedAt.value).isNull()
        val before = System.currentTimeMillis()

        runStep(OmnipodWizardStep.DEACTIVATE_POD)

        assertThat(sut.actionStartedAt.value).isAtLeast(before)
        answer.complete(failed)
        val deadline = System.currentTimeMillis() + 2_000
        while (sut.actionStartedAt.value != null && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertThat(sut.actionStartedAt.value).isNull()
        assertThat(sut.actionState.value).isEqualTo(ActionState.Error("No answer from the pod"))
    }
}
