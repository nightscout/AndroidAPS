package app.aaps.pump.medtrum.compose

import app.aaps.core.data.model.ICfg
import app.aaps.core.data.model.TE
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.insulin.InsulinManager
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.profile.EffectiveProfile
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileRepository
import app.aaps.core.interfaces.profile.ProfileStore
import app.aaps.core.interfaces.pump.ble.AdapterState
import app.aaps.core.interfaces.pump.ble.Advertisement
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.Event
import app.aaps.core.interfaces.rx.events.EventProfileChangeRequested
import app.aaps.core.interfaces.rx.events.EventShowDialog
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.keys.interfaces.TextRef.Companion.withArgs
import app.aaps.pump.medtrum.MedtrumLogSource
import app.aaps.pump.medtrum.MedtrumPump
import app.aaps.pump.medtrum.MedtrumStrings
import app.aaps.pump.medtrum.ble.MedtrumConnection
import app.aaps.pump.medtrum.code.ConnectionState
import app.aaps.pump.medtrum.code.PatchStep
import app.aaps.pump.medtrum.comm.enums.MedtrumPumpState
import app.aaps.pump.medtrum.extension.label
import app.aaps.pump.medtrum.extension.toByteArray
import app.aaps.pump.medtrum.services.MedtrumService
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.MockitoAnnotations
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.timeout
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyBlocking
import org.mockito.kotlin.whenever

/**
 * Unit test for [MedtrumPatchViewModel]'s synchronous pure state setters and its default state.
 *
 * The VM owns its OWN CoroutineScope (Dispatchers.Default + SupervisorJob). Its init{} launches two
 * collectors on `medtrumPump.connectionStateFlow` / `pumpStateFlow`; both must be stubbed or the
 * collector coroutine NPEs on a null flow. Those collectors are no-ops while `patchStep` is null
 * (which it is at construction and throughout the setter tests), so they never race those assertions.
 * The link tests set a step first and use [linkGoes] to wait for the collector.
 * StandardTestDispatcher is installed as Main so any viewModelScope work stays deferred.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class MedtrumPatchViewModelTest {

    @Mock private lateinit var aapsLogger: AAPSLogger
    @Mock private lateinit var commandQueue: CommandQueue
    @Mock private lateinit var insulinManager: InsulinManager
    @Mock private lateinit var profileFunction: ProfileFunction
    @Mock private lateinit var profileRepository: ProfileRepository
    @Mock private lateinit var preferences: Preferences
    @Mock private lateinit var persistenceLayer: PersistenceLayer

    @Mock private lateinit var rh: ResourceHelper
    @Mock private lateinit var rxBus: RxBus

    private val medtrumPump: MedtrumPump = mock()
    private val bleCentral: BleCentral = mock<BleCentral>().also { whenever(it.adapterState).thenReturn(MutableStateFlow(AdapterState.ON)) }
    private val service: MedtrumService = mock()
    private val mainDispatcher = StandardTestDispatcher()

    // The link to the patch as the wizard sees it. CONNECTING does nothing in the wizard, so the first
    // value of the collector does nothing, whenever the collector starts.
    private val connectionState = MutableStateFlow(ConnectionState.CONNECTING)

    private val pumpState = MutableStateFlow(MedtrumPumpState.NONE)

    // How many times the wizard has taken each link state, for [linkGoes].
    private val handled = mutableMapOf<ConnectionState, Int>()

    private lateinit var sut: MedtrumPatchViewModel

    @BeforeEach
    fun setUp() {
        MockitoAnnotations.openMocks(this)
        Dispatchers.setMain(mainDispatcher)

        // init{} launches two collectors that read these non-null StateFlow getters.
        whenever(medtrumPump.connectionStateFlow).thenReturn(connectionState)
        whenever(medtrumPump.pumpStateFlow).thenReturn(pumpState)
        whenever(rh.gs(any<TextRef>())).thenReturn("text")

        sut = MedtrumPatchViewModel(
            aapsLogger, service, commandQueue, medtrumPump, insulinManager,
            profileFunction, profileRepository, preferences, persistenceLayer, rh, rxBus, bleCentral
        )
    }

    /**
     * The collectors start on Dispatchers.Default. The link collector takes CONNECTING first: wait for it, so that the
     * counts of [linkGoes] are exact. Also wait for the pump state collector to take NONE. When it starts late, after the
     * test has set a step, NONE sets the setup step back to INITIAL.
     */
    private fun wizardWatchesTheLink() {
        verify(aapsLogger, timeout(2000)).debug(LTag.PUMP, "MedtrumPatchViewModel connectionStateFlow: CONNECTING")
        verify(aapsLogger, timeout(2000)).debug(LTag.PUMP, "MedtrumPatchViewModel pumpStateFlow: NONE")
        handled[ConnectionState.CONNECTING] = 1
    }

    /**
     * Sets the link state and waits until the wizard takes it. The collector logs each state first, and it takes the
     * next state only after it has handled this one. So when this returns, the state before is fully handled.
     */
    private fun linkGoes(state: ConnectionState) {
        val count = (handled[state] ?: 0) + 1
        handled[state] = count
        connectionState.value = state
        verify(aapsLogger, timeout(2000).times(count)).debug(LTag.PUMP, "MedtrumPatchViewModel connectionStateFlow: $state")
    }

    // #5776: on a phone that lost each link to the patch after 12 s, the connect step showed an error after 3 drops,
    // although every reconnect worked.
    @Test
    fun aLinkThatWorkedAndDroppedLater_isConnectedAgain() {
        wizardWatchesTheLink()
        sut.forceMoveStep(PatchStep.PREPARE_PATCH_CONNECT)

        repeat(5) { drop ->
            linkGoes(ConnectionState.CONNECTED)
            linkGoes(ConnectionState.DISCONNECTED)
            verify(service, timeout(2000).times(drop + 1)).openWizardLink("Try reconnect from viewModel")
        }

        assertThat(sut.setupStep.value).isNotEqualTo(MedtrumPatchViewModel.SetupStep.ERROR)
    }

    // A wrong session token never gets the link through the handshake (CONNECTED), so the limit of 3 tries stays.
    @Test
    fun aLinkThatNeverGetsThrough_endsInAnErrorAfterThreeTries() = runBlocking<Unit> {
        wizardWatchesTheLink()
        sut.forceMoveStep(PatchStep.PREPARE_PATCH_CONNECT)

        repeat(3) {
            linkGoes(ConnectionState.DISCONNECTED)
            linkGoes(ConnectionState.CONNECTING)
        }
        linkGoes(ConnectionState.DISCONNECTED)

        withTimeout(2000) { sut.setupStep.first { it == MedtrumPatchViewModel.SetupStep.ERROR } }
        verify(service, times(3)).openWizardLink("Try reconnect from viewModel")
    }

    // #5776: the patch reported "primed" while a dropped link was set up again. The move was refused, and the prime
    // screen stayed until the user closed the wizard.
    @Test
    fun primedWhileTheLinkIsSetUpAgain_movesOnWhenTheLinkIsReady() = runBlocking<Unit> {
        wizardWatchesTheLink()
        sut.forceMoveStep(PatchStep.PRIMING)
        sut.updateSetupStep(MedtrumPatchViewModel.SetupStep.PRIMED)
        whenever(service.isConnected).thenReturn(false)
        // What the prime screen does when it sees "primed".
        sut.moveStep(PatchStep.PRIME_COMPLETE)
        assertThat(sut.patchStep.value).isEqualTo(PatchStep.PRIMING)

        whenever(service.isConnected).thenReturn(true)
        linkGoes(ConnectionState.CONNECTED)

        withTimeout(2000) { sut.patchStep.first { it == PatchStep.PRIME_COMPLETE } }
    }

    // The wizard ignored a tap on "Next" while the link was set up again, and showed nothing.
    @Test
    fun aTapWhileTheLinkIsDown_isDoneWhenTheLinkIsReady() = runBlocking<Unit> {
        wizardWatchesTheLink()
        sut.forceMoveStep(PatchStep.ATTACH_PATCH)
        whenever(service.isConnected).thenReturn(false)
        sut.moveStep(PatchStep.ACTIVATE)
        assertThat(sut.patchStep.value).isEqualTo(PatchStep.ATTACH_PATCH)
        assertThat(sut.stepWaitingForLink.value).isEqualTo(PatchStep.ACTIVATE)

        whenever(service.isConnected).thenReturn(true)
        linkGoes(ConnectionState.CONNECTED)

        withTimeout(2000) { sut.patchStep.first { it == PatchStep.ACTIVATE } }
        withTimeout(2000) { sut.stepWaitingForLink.first { it == null } }
    }

    // After the old patch was stopped, its link is up for some seconds more. A new patch needs a new session.
    @Test
    fun aNewPatch_waitsForTheEndOfTheLinkToTheOldOne() = runBlocking<Unit> {
        wizardWatchesTheLink()
        whenever(service.isConnected).thenReturn(true)
        linkGoes(ConnectionState.CONNECTED)
        sut.forceMoveStep(PatchStep.PREPARE_PATCH)
        sut.moveStep(PatchStep.PREPARE_PATCH_CONNECT)
        assertThat(sut.patchStep.value).isEqualTo(PatchStep.PREPARE_PATCH)
        verify(service).closeWizardLink(any())

        whenever(service.isConnected).thenReturn(false)
        linkGoes(ConnectionState.DISCONNECTED)

        withTimeout(2000) { sut.patchStep.first { it == PatchStep.PREPARE_PATCH_CONNECT } }
        // The screen opens the link of the new session, not this end of the old one
        verify(service, never()).openWizardLink(any())
    }

    @Test
    fun aTapThatWaits_isForgottenWhenTheUserLeaves() {
        wizardWatchesTheLink()
        sut.forceMoveStep(PatchStep.ATTACH_PATCH)
        whenever(service.isConnected).thenReturn(false)
        sut.moveStep(PatchStep.ACTIVATE)

        sut.moveStep(PatchStep.CANCEL)

        assertThat(sut.stepWaitingForLink.value).isNull()
    }

    @Test
    fun aLinkThatComesBackWhilePriming_staysOnPriming() {
        wizardWatchesTheLink()
        sut.forceMoveStep(PatchStep.PRIMING)
        sut.updateSetupStep(MedtrumPatchViewModel.SetupStep.PRIMING)
        whenever(service.isConnected).thenReturn(true)

        linkGoes(ConnectionState.CONNECTED)
        // Taking the next state means that CONNECTED is fully handled.
        linkGoes(ConnectionState.DISCONNECTED)

        assertThat(sut.patchStep.value).isEqualTo(PatchStep.PRIMING)
    }

    // "Unexpected state: ERROR" did not say what to do.
    @Test
    fun anErrorSaysWhatToDo() {
        val error = MedtrumPatchViewModel.SetupStep.ERROR
        whenever(service.isConnected).thenReturn(false)
        assertThat(sut.errorFor(error).text).isEqualTo(MedtrumStrings.wizard_no_link)

        whenever(service.isConnected).thenReturn(true)
        assertThat(sut.errorFor(error).text).isEqualTo(MedtrumStrings.wizard_step_failed)

        whenever(medtrumPump.isRestarted).thenReturn(true)
        assertThat(sut.errorFor(error)).isEqualTo(MedtrumPatchViewModel.WizardError(MedtrumStrings.alert_patch_restarted, MedtrumStrings.patch_reset_after_primed_error))

        whenever(medtrumPump.isRestarted).thenReturn(false)
        whenever(medtrumPump.isPatchDead).thenReturn(true)
        whenever(medtrumPump.pumpState).thenReturn(MedtrumPumpState.PATCH_FAULT)
        assertThat(sut.errorFor(error)).isEqualTo(MedtrumPatchViewModel.WizardError(MedtrumPumpState.PATCH_FAULT.label, MedtrumStrings.wizard_patch_dead))
    }

    @Test
    fun aStateThatDoesNotFitIsNamed() {
        assertThat(sut.errorFor(MedtrumPatchViewModel.SetupStep.PRIMING).text).isEqualTo(MedtrumStrings.unexpected_state.withArgs("PRIMING"))
    }

    // Seen on 2026-12-31: after its power was off, the base was in the list with two addresses, and only one of them answered.
    @Test
    fun aBaseIsInTheListOnceWithItsNewestAddress() {
        fun seen(address: String, serial: Int) = Advertisement(
            DeviceId(address), name = "MT", rssi = -60, serviceUuids = emptyList(),
            manufacturerData = mapOf(MedtrumConnection.MANUFACTURER_ID to serial.toByteArray(4) + byteArrayOf(80, 1)), serviceData = emptyMap()
        )
        whenever(bleCentral.scan(any())).thenReturn(flowOf(seen("old", 1), seen("other", 2), seen("old", 1), seen("new", 1)))

        sut.startDeviceScan()
        mainDispatcher.scheduler.runCurrent()

        assertThat(sut.scannedDevices.value.map { it.address }).containsExactly("new", "other").inOrder()
    }

    /** The message of the one dialog the wizard sent. */
    private fun dialogMessage(): String {
        val sent = argumentCaptor<Event>()
        verify(rxBus, timeout(2000)).send(sent.capture())
        return (sent.firstValue as EventShowDialog.Ok).message
    }

    // A refused switch was only logged: the gate did nothing and did not say why.
    @Test
    fun aProfileTheGateCannotActivate_saysWhyAndStaysOnTheGate() = runBlocking<Unit> {
        val insulin = ICfg("Fiasp", peak = 55, dia = 7.0, concentration = 1.0)
        whenever(profileRepository.profile).thenReturn(MutableStateFlow(mock<ProfileStore>()))
        whenever(insulinManager.insulins).thenReturn(arrayListOf(insulin))
        // createProfileSwitch is not stubbed, so it refuses (null).
        whenever(profileFunction.profileSwitchRefusal(any(), eq("Night"), any(), any(), any(), eq(insulin))).thenReturn("The pump cannot take it")
        sut.selectProfile("Night")

        sut.activateSelectedProfile()

        assertThat(dialogMessage()).isEqualTo("The pump cannot take it")
        assertThat(sut.patchStep.value).isNull()
    }

    private val fiasp = ICfg("Fiasp", peak = 55, dia = 7.0, concentration = 1.0)
    private val lyumjev = ICfg("Lyumjev", peak = 45, dia = 7.0, concentration = 1.0)

    /** The wizard is on the insulin step with a filled patch, the link is up, and [active] is the insulin in use. */
    private fun onTheInsulinStep(active: ICfg) = runBlocking<Unit> {
        whenever(insulinManager.insulins).thenReturn(arrayListOf(fiasp, lyumjev))
        val profile: EffectiveProfile = mock()
        whenever(profile.iCfg).thenReturn(active)
        whenever(profileFunction.getProfile()).thenReturn(profile)
        whenever(service.isConnected).thenReturn(true)
        sut.forceMoveStep(PatchStep.SELECT_INSULIN)
    }

    // The switch is done before the prime, so the activation sends the basal of the new insulin.
    @Test
    fun anotherInsulin_isSwitchedBeforeThePrime() = runBlocking<Unit> {
        onTheInsulinStep(active = fiasp)
        whenever(profileFunction.createProfileSwitchWithNewInsulin(lyumjev, MedtrumLogSource)).thenReturn(true)
        sut.selectInsulin(lyumjev)

        sut.advanceFromInsulin()
        mainDispatcher.scheduler.advanceUntilIdle()

        verifyBlocking(profileFunction) { createProfileSwitchWithNewInsulin(lyumjev, MedtrumLogSource) }
        assertThat(sut.patchStep.value).isEqualTo(PatchStep.PRIME)
    }

    @Test
    fun theSameInsulin_isNotSwitched() = runBlocking<Unit> {
        onTheInsulinStep(active = fiasp)
        sut.selectInsulin(fiasp)

        sut.advanceFromInsulin()
        mainDispatcher.scheduler.advanceUntilIdle()

        verifyBlocking(profileFunction, never()) { createProfileSwitchWithNewInsulin(any(), any()) }
        assertThat(sut.patchStep.value).isEqualTo(PatchStep.PRIME)
    }

    // The patch must not be primed for an insulin that AAPS does not use. The user must know why the wizard stops.
    @Test
    fun anInsulinThatIsNotSwitched_saysSoAndStaysOnTheStep() = runBlocking<Unit> {
        onTheInsulinStep(active = fiasp)
        whenever(profileFunction.insulinSwitchRefusal(lyumjev)).thenReturn(null)
        // A mocked suspend Boolean answers null, so the refusal is stubbed.
        whenever(profileFunction.createProfileSwitchWithNewInsulin(lyumjev, MedtrumLogSource)).thenReturn(false)
        sut.selectInsulin(lyumjev)

        sut.advanceFromInsulin()
        mainDispatcher.scheduler.advanceUntilIdle()

        assertThat(dialogMessage()).isEqualTo("text")
        assertThat(sut.patchStep.value).isEqualTo(PatchStep.SELECT_INSULIN)
    }

    // The queue drops the profile write of the insulin step while the patch is not active. On a real Nano with U200,
    // the old U100 profile stayed in use for 4.5 minutes after the activation, until the next check of AAPS.
    @Test
    fun aDoneActivation_asksForAStatusReadAndTheProfileAtOnce() = runBlocking<Unit> {
        whenever(service.startActivate(anyOrNull())).thenReturn(true)

        sut.startActivate()

        verify(rxBus, timeout(2000)).send(any<EventProfileChangeRequested>())
        verify(service).patchActivated()
        assertThat(sut.setupStep.value).isEqualTo(MedtrumPatchViewModel.SetupStep.ACTIVATED)
    }

    // #5829: the patch says "active" some seconds before it answers the activation. The user went on and closed the
    // wizard, which closed the link, and the answer with the id of the new patch was lost.
    @Test
    fun anActivePatch_isNoReasonToGoOnBeforeTheActivationHasEnded() = runBlocking<Unit> {
        wizardWatchesTheLink()
        val answer = CompletableDeferred<Boolean>()
        whenever(service.startActivate(anyOrNull())).doSuspendableAnswer { answer.await() }
        sut.forceMoveStep(PatchStep.ACTIVATE)
        sut.startActivate()
        verifyBlocking(service, timeout(2000)) { startActivate(anyOrNull()) }

        pumpState.value = MedtrumPumpState.ACTIVE
        verify(aapsLogger, timeout(2000)).debug(LTag.PUMP, "MedtrumPatchViewModel pumpStateFlow: ACTIVE")
        // Taking the next state means that ACTIVE is fully handled.
        pumpState.value = MedtrumPumpState.ACTIVE_ALT
        verify(aapsLogger, timeout(2000)).debug(LTag.PUMP, "MedtrumPatchViewModel pumpStateFlow: ACTIVE_ALT")
        assertThat(sut.setupStep.value).isNotEqualTo(MedtrumPatchViewModel.SetupStep.ACTIVATED)

        answer.complete(true)
        withTimeout(2000) { sut.setupStep.first { it == MedtrumPatchViewModel.SetupStep.ACTIVATED } }
    }

    @Test
    fun aFailedActivation_doesNotAskForTheProfile() = runBlocking<Unit> {
        whenever(service.startActivate(anyOrNull())).thenReturn(false)

        sut.startActivate()

        withTimeout(2000) { sut.setupStep.first { it == MedtrumPatchViewModel.SetupStep.ERROR } }
        verify(rxBus, never()).send(any<EventProfileChangeRequested>())
    }

    @Test
    fun aRetryThatFindsThePatchActivated_asksForTheProfile() {
        sut.completeRetriedActivation()

        assertThat(sut.patchStep.value).isEqualTo(PatchStep.ACTIVATE_COMPLETE)
        verify(rxBus).send(any<EventProfileChangeRequested>())
    }

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun defaultState_isPrepareWizardStart() {
        assertThat(sut.patchStep.value).isNull()
        assertThat(sut.setupStep.value).isEqualTo(MedtrumPatchViewModel.SetupStep.INITIAL)
        assertThat(sut.title.value).isEqualTo(MedtrumStrings.step_prepare_patch)
        assertThat(sut.wizardPage.value).isEqualTo(WizardPage.PREPARE)
        assertThat(sut.totalSteps.value).isEqualTo(5)
        assertThat(sut.currentStepIndex.value).isEqualTo(0)
        assertThat(sut.canGoBack.value).isTrue()
        assertThat(sut.selectedInsulin.value).isNull()
        assertThat(sut.selectedProfile.value).isNull()
        assertThat(sut.siteLocation.value).isEqualTo(TE.Location.NONE)
        assertThat(sut.siteArrow.value).isEqualTo(TE.Arrow.NONE)
    }

    @Test
    fun selectInsulin_updatesSelectedInsulin() {
        val iCfg: ICfg = mock()

        sut.selectInsulin(iCfg)

        assertThat(sut.selectedInsulin.value).isSameInstanceAs(iCfg)
    }

    @Test
    fun selectProfile_updatesSelectedProfile() {
        sut.selectProfile("Night")

        assertThat(sut.selectedProfile.value).isEqualTo("Night")
    }

    @Test
    fun updateSiteLocation_updatesSiteLocation() {
        sut.updateSiteLocation(TE.Location.SIDE_LEFT_UPPER_ARM)

        assertThat(sut.siteLocation.value).isEqualTo(TE.Location.SIDE_LEFT_UPPER_ARM)
    }

    @Test
    fun updateSiteArrow_updatesSiteArrow() {
        sut.updateSiteArrow(TE.Arrow.UP)

        assertThat(sut.siteArrow.value).isEqualTo(TE.Arrow.UP)
    }

    @Test
    fun updateSetupStep_updatesSetupStep() {
        sut.updateSetupStep(MedtrumPatchViewModel.SetupStep.PRIMED)

        assertThat(sut.setupStep.value).isEqualTo(MedtrumPatchViewModel.SetupStep.PRIMED)
    }

    // A patch can stop delivery by itself just after the activation, for example at its daily maximum. The
    // wizard showed an error and closed, so the insulin switch was not made.

    @Test
    fun aPatchStoppedByItselfDuringTheActivationIsActivated() {
        for (state in listOf(MedtrumPumpState.DAILY_MAX_SUSPENDED, MedtrumPumpState.HOURLY_MAX_SUSPENDED, MedtrumPumpState.LOW_BG_SUSPENDED)) {
            assertThat(MedtrumPatchViewModel.setupStepFor(state, patchPrimed = true, patchStep = PatchStep.ACTIVATE))
                .isEqualTo(MedtrumPatchViewModel.SetupStep.ACTIVATED)
            assertThat(MedtrumPatchViewModel.setupStepFor(state, patchPrimed = true, patchStep = PatchStep.RETRY_ACTIVATION_CONNECT))
                .isEqualTo(MedtrumPatchViewModel.SetupStep.ACTIVATED)
        }
    }

    @Test
    fun aPatchStoppedByItselfOutsideTheActivationIsStillAnError() {
        assertThat(MedtrumPatchViewModel.setupStepFor(MedtrumPumpState.DAILY_MAX_SUSPENDED, patchPrimed = true, patchStep = PatchStep.DEACTIVATE))
            .isEqualTo(MedtrumPatchViewModel.SetupStep.ERROR)
        assertThat(MedtrumPatchViewModel.setupStepFor(MedtrumPumpState.DAILY_MAX_SUSPENDED, patchPrimed = true, patchStep = PatchStep.PRIME))
            .isEqualTo(MedtrumPatchViewModel.SetupStep.ERROR)
    }

    @Test
    fun aFaultDuringTheActivationIsStillAnError() {
        for (state in listOf(MedtrumPumpState.OCCLUSION, MedtrumPumpState.PATCH_FAULT, MedtrumPumpState.RESERVOIR_EMPTY, MedtrumPumpState.BASE_FAULT)) {
            assertThat(MedtrumPatchViewModel.setupStepFor(state, patchPrimed = true, patchStep = PatchStep.ACTIVATE))
                .isEqualTo(MedtrumPatchViewModel.SetupStep.ERROR)
        }
    }

    @Test
    fun theOtherStatesGiveTheSameStepsAsBefore() {
        val step = PatchStep.ACTIVATE
        assertThat(MedtrumPatchViewModel.setupStepFor(MedtrumPumpState.NONE, false, step)).isEqualTo(MedtrumPatchViewModel.SetupStep.INITIAL)
        assertThat(MedtrumPatchViewModel.setupStepFor(MedtrumPumpState.IDLE, false, step)).isEqualTo(MedtrumPatchViewModel.SetupStep.INITIAL)
        assertThat(MedtrumPatchViewModel.setupStepFor(MedtrumPumpState.IDLE, true, step)).isEqualTo(MedtrumPatchViewModel.SetupStep.ERROR)
        assertThat(MedtrumPatchViewModel.setupStepFor(MedtrumPumpState.FILLED, false, step)).isEqualTo(MedtrumPatchViewModel.SetupStep.FILLED)
        assertThat(MedtrumPatchViewModel.setupStepFor(MedtrumPumpState.PRIMING, true, step)).isEqualTo(MedtrumPatchViewModel.SetupStep.PRIMING)
        assertThat(MedtrumPatchViewModel.setupStepFor(MedtrumPumpState.PRIMED, true, step)).isEqualTo(MedtrumPatchViewModel.SetupStep.PRIMED)
        assertThat(MedtrumPatchViewModel.setupStepFor(MedtrumPumpState.EJECTED, true, step)).isEqualTo(MedtrumPatchViewModel.SetupStep.PRIMED)
        assertThat(MedtrumPatchViewModel.setupStepFor(MedtrumPumpState.ACTIVE, true, step)).isEqualTo(MedtrumPatchViewModel.SetupStep.ACTIVATED)
        assertThat(MedtrumPatchViewModel.setupStepFor(MedtrumPumpState.ACTIVE_ALT, true, step)).isEqualTo(MedtrumPatchViewModel.SetupStep.ACTIVATED)
        assertThat(MedtrumPatchViewModel.setupStepFor(MedtrumPumpState.STOPPED, true, step)).isEqualTo(MedtrumPatchViewModel.SetupStep.STOPPED)
    }
}
