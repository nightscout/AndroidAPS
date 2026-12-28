package app.aaps.pump.equil.compose

import android.content.Context
import app.aaps.core.data.model.ICfg
import app.aaps.core.data.model.TE
import app.aaps.core.data.ue.Sources
import app.aaps.core.interfaces.constraints.ConstraintsChecker
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.insulin.ConcentrationHelper
import app.aaps.core.interfaces.insulin.InsulinManager
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileRepository
import app.aaps.core.interfaces.profile.ProfileStore
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.queue.CustomCommand
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.Event
import app.aaps.core.interfaces.rx.events.EventShowDialog
import app.aaps.core.interfaces.utils.HardLimits
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.equil.EquilConst
import app.aaps.pump.equil.EquilPumpPlugin
import app.aaps.pump.equil.R
import app.aaps.pump.equil.ble.EquilBleTransport
import app.aaps.pump.equil.database.EquilHistoryRecordDao
import app.aaps.pump.equil.manager.EquilManager
import app.aaps.pump.equil.manager.command.CmdStepSet
import com.google.common.truth.Truth.assertThat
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
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyBlocking
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever

/**
 * Unit test for the SYNCHRONOUS state logic of [EquilWizardViewModel].
 *
 * The VM has no `init {}` block; every asynchronous action runs through `viewModelScope.launch`,
 * so a StandardTestDispatcher on Main defers all of them (no `advanceUntilIdle` is called). That
 * leaves the default state and the pure setter/navigation methods to assert deterministically.
 * `initializeWorkflow(...)` and most BLE/command flows are NOT exercised (they need stubbed
 * pump-command round-trips). Where one is, the test drains the dispatcher itself.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class EquilWizardViewModelTest {

    @Mock private lateinit var context: Context
    @Mock private lateinit var rh: ResourceHelper
    @Mock private lateinit var aapsLogger: AAPSLogger
    @Mock private lateinit var preferences: Preferences
    @Mock private lateinit var commandQueue: CommandQueue
    @Mock private lateinit var pumpSync: PumpSync
    @Mock private lateinit var persistenceLayer: PersistenceLayer
    @Mock private lateinit var constraintsChecker: ConstraintsChecker
    @Mock private lateinit var ch: ConcentrationHelper
    @Mock private lateinit var profileFunction: ProfileFunction
    @Mock private lateinit var profileRepository: ProfileRepository
    @Mock private lateinit var rxBus: RxBus
    @Mock private lateinit var insulinManager: InsulinManager
    @Mock private lateinit var hardLimits: HardLimits

    // Concrete final / abstract classes -> mockito-kotlin mock() (Mockito 5 inline mock maker)
    private val equilPumpPlugin: EquilPumpPlugin = mock()
    private val equilManager: EquilManager = mock()
    private val equilHistoryRecordDao: EquilHistoryRecordDao = mock()
    private val bleTransport: EquilBleTransport = mock()

    private lateinit var sut: EquilWizardViewModel
    private val mainDispatcher = StandardTestDispatcher()

    @BeforeEach
    fun setUp() {
        MockitoAnnotations.openMocks(this)
        // StandardTestDispatcher never auto-runs the viewModelScope.launch bodies, so construction
        // stays clean and we assert against the default state + synchronous methods. A test that needs
        // a launched body runs it with mainDispatcher.scheduler.advanceUntilIdle().
        Dispatchers.setMain(mainDispatcher)
        sut = EquilWizardViewModel(
            context, rh, aapsLogger, preferences, commandQueue, equilPumpPlugin, equilManager,
            pumpSync, persistenceLayer, equilHistoryRecordDao, constraintsChecker, ch, profileFunction,
            profileRepository, rxBus, insulinManager, bleTransport, hardLimits
        )
    }

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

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
        whenever(rh.gs(any<TextRef>())).thenReturn("text")
        whenever(profileRepository.profile).thenReturn(MutableStateFlow(mock<ProfileStore>()))
        whenever(insulinManager.insulins).thenReturn(arrayListOf(insulin))
        // createProfileSwitch is not stubbed, so it refuses (null).
        whenever(profileFunction.profileSwitchRefusal(any(), eq("Night"), any(), any(), any(), eq(insulin))).thenReturn("The pump cannot take it")
        sut.selectProfile("Night")

        sut.activateSelectedProfile()
        mainDispatcher.scheduler.advanceUntilIdle()

        assertThat(dialogMessage()).isEqualTo("The pump cannot take it")
        assertThat(sut.wizardStep.value).isNull()
    }

    // The pump is running by then, so the wizard goes on, but the user must know the old insulin is still in use.
    @Test
    fun `an insulin that is not switched says so`() = runBlocking<Unit> {
        val chosen = ICfg("Lyumjev", peak = 45, dia = 7.0, concentration = 1.0)
        whenever(rh.gs(any<TextRef>())).thenReturn("The insulin was not switched.")
        // A mocked suspend Boolean answers null, so the refusal is stubbed.
        whenever(profileFunction.createProfileSwitchWithNewInsulin(chosen, Sources.Equil)).thenReturn(false)
        sut.selectInsulin(chosen)

        sut.executeInsulinProfileSwitch()
        mainDispatcher.scheduler.advanceUntilIdle()

        assertThat(dialogMessage()).isEqualTo("The insulin was not switched.")
        verifyBlocking(profileFunction) { createProfileSwitchWithNewInsulin(chosen, Sources.Equil) }
    }

    @Test
    fun `default state exposes the PAIR workflow and cleared progress`() {
        assertThat(sut.workflow.value).isEqualTo(EquilWorkflow.PAIR)
        assertThat(sut.totalSteps.value).isEqualTo(6)
        assertThat(sut.currentStepIndex.value).isEqualTo(0)
        assertThat(sut.wizardStep.value).isNull()
        assertThat(sut.isLoading.value).isFalse()
        assertThat(sut.errorMessage.value).isNull()
        assertThat(sut.fillComplete.value).isFalse()
        assertThat(sut.autoFilling.value).isFalse()
        assertThat(sut.scanning.value).isFalse()
        assertThat(sut.siteLocation.value).isEqualTo(TE.Location.NONE)
        assertThat(sut.siteArrow.value).isEqualTo(TE.Arrow.NONE)
        assertThat(sut.showInsulinStep).isFalse()
        assertThat(sut.serialNumberDisplay.value).isEqualTo("")
        assertThat(sut.canGoBack.value).isFalse()
    }

    @Test
    fun `moveStep sets the step, its title and clears loading and error`() {
        sut.moveStep(EquilWizardStep.FILL)

        assertThat(sut.wizardStep.value).isEqualTo(EquilWizardStep.FILL)
        assertThat(sut.isLoading.value).isFalse()
        assertThat(sut.errorMessage.value).isNull()
        // workflowSteps is still empty before a workflow is initialized -> index coerced to 0
        assertThat(sut.currentStepIndex.value).isEqualTo(0)
        assertThat(sut.titleResId.value).isEqualTo(EquilWizardStep.FILL.titleResId)
    }

    @Test
    fun `starting a reservoir change clears the battery level, the battery may be swapped (#4477)`() {
        val success = mock<PumpEnactResult> { on { success } doReturn true }
        runBlocking { whenever(commandQueue.customCommand(any())).thenReturn(success) }
        whenever(equilManager.getResistanceThreshold()).thenReturn(500)

        sut.startChangeInsulin()
        mainDispatcher.scheduler.advanceUntilIdle()

        // The old level would stay until the next advertisement; "unknown" is honest until then.
        verify(equilManager).setBattery(null)
        assertThat(sut.wizardStep.value).isEqualTo(EquilWizardStep.ASSEMBLE)
    }

    /**
     * A pump AAPS does not support is told so before the reservoir change stops it. The fill that would follow could
     * not tell when the reservoir is full, and the pump would stay stopped.
     */
    @Test
    fun `a pump that is not supported is not stopped for a reservoir change`() {
        whenever(equilManager.getResistanceThreshold()).thenReturn(null)
        whenever(rh.gs(R.string.equil_not_supported)).thenReturn("not supported")

        sut.startChangeInsulin()
        mainDispatcher.scheduler.advanceUntilIdle()

        assertThat(sut.errorMessage.value).isEqualTo("not supported")
        assertThat(sut.isLoading.value).isFalse()
        verifyNoInteractions(commandQueue)
        assertThat(sut.wizardStep.value).isNull()
    }

    @Test
    fun `a pump that is not supported is not filled`() {
        whenever(equilManager.getResistanceThreshold()).thenReturn(null)
        whenever(rh.gs(R.string.equil_not_supported)).thenReturn("not supported")

        sut.startFill()
        mainDispatcher.scheduler.advanceUntilIdle()

        assertThat(sut.errorMessage.value).isEqualTo("not supported")
        assertThat(sut.autoFilling.value).isFalse()
        verifyNoInteractions(commandQueue)
    }

    @Test
    fun `the new infusion set answer starts unanswered and follows the user`() {
        assertThat(sut.newInfusionSet.value).isNull()

        sut.selectNewInfusionSet(false)
        assertThat(sut.newInfusionSet.value).isFalse()

        sut.selectNewInfusionSet(true)
        assertThat(sut.newInfusionSet.value).isTrue()
    }

    /** The reservoir change after its first step, with the answer to "also a new infusion set?". */
    private fun startReservoirChange(newInfusionSet: Boolean) {
        whenever(insulinManager.insulins).thenReturn(arrayListOf())
        runBlocking { whenever(persistenceLayer.getTherapyEventDataFromTime(any(), any())).thenReturn(emptyList()) }
        whenever(equilPumpPlugin.serialNumber()).thenReturn("A00001")
        sut.initializeWorkflow(EquilWorkflow.CHANGE_INSULIN)
        mainDispatcher.scheduler.advanceUntilIdle()
        sut.selectNewInfusionSet(newInfusionSet)
        sut.moveStep(EquilWizardStep.FILL)
    }

    /** #5854: with the old infusion set there was no step to fill the needle of the pump. */
    @Test
    fun `with the old infusion set the air can be purged as often as needed before the pump is attached`() = runBlocking<Unit> {
        val success = mock<PumpEnactResult> { on { success } doReturn true }
        whenever(commandQueue.customCommand(any())).thenReturn(success)
        startReservoirChange(newInfusionSet = false)

        sut.finishFill()
        assertThat(sut.wizardStep.value).isEqualTo(EquilWizardStep.PURGE_AIR)

        repeat(3) {
            sut.startAirRemoval()
            mainDispatcher.scheduler.advanceUntilIdle()
            assertThat(sut.wizardStep.value).isEqualTo(EquilWizardStep.PURGE_AIR)
            assertThat(sut.isLoading.value).isFalse()
        }
        val sent = argumentCaptor<CustomCommand>()
        verifyBlocking(commandQueue, times(3)) { customCommand(sent.capture()) }
        assertThat(sent.allValues.map { (it as CmdStepSet).step }.distinct()).containsExactly(EquilConst.EQUIL_STEP_AIR)

        sut.moveToNextStep(EquilWizardStep.PURGE_AIR)
        assertThat(sut.wizardStep.value).isEqualTo(EquilWizardStep.ATTACH)
    }

    @Test
    fun `a purge that fails says so and stays on its step`() = runBlocking<Unit> {
        val failure = mock<PumpEnactResult> { on { success } doReturn false }
        whenever(commandQueue.customCommand(any())).thenReturn(failure)
        whenever(rh.gs(R.string.equil_error)).thenReturn("error")
        startReservoirChange(newInfusionSet = false)
        sut.finishFill()

        sut.startAirRemoval()
        mainDispatcher.scheduler.advanceUntilIdle()

        assertThat(sut.errorMessage.value).isEqualTo("error")
        assertThat(sut.wizardStep.value).isEqualTo(EquilWizardStep.PURGE_AIR)
    }

    /** The cannula of a new set is primed after the pump is attached, so there is nothing to purge before. */
    @Test
    fun `with a new infusion set the pump is attached right after the fill`() {
        startReservoirChange(newInfusionSet = true)

        sut.finishFill()

        assertThat(sut.wizardStep.value).isEqualTo(EquilWizardStep.ATTACH)
    }

    @Test
    fun `selectInsulin updates the selected insulin`() {
        val iCfg: ICfg = mock()

        sut.selectInsulin(iCfg)

        assertThat(sut.selectedInsulin.value).isSameInstanceAs(iCfg)
    }

    @Test
    fun `selectProfile updates the selected profile`() {
        sut.selectProfile("Morning")

        assertThat(sut.selectedProfile.value).isEqualTo("Morning")
    }

    @Test
    fun `updateSiteLocation and updateSiteArrow update state`() {
        sut.updateSiteLocation(TE.Location.SIDE_RIGHT_UPPER_ARM)
        sut.updateSiteArrow(TE.Arrow.UP)

        assertThat(sut.siteLocation.value).isEqualTo(TE.Location.SIDE_RIGHT_UPPER_ARM)
        assertThat(sut.siteArrow.value).isEqualTo(TE.Arrow.UP)
    }

    @Test
    fun `skipSiteLocation resets location and arrow to NONE`() {
        sut.updateSiteLocation(TE.Location.SIDE_RIGHT_UPPER_ARM)
        sut.updateSiteArrow(TE.Arrow.UP)

        sut.skipSiteLocation()

        assertThat(sut.siteLocation.value).isEqualTo(TE.Location.NONE)
        assertThat(sut.siteArrow.value).isEqualTo(TE.Arrow.NONE)
    }

    @Test
    fun `hasPreviousStep is false before a workflow is initialized`() {
        assertThat(sut.hasPreviousStep(EquilWizardStep.ASSEMBLE)).isFalse()
        assertThat(sut.hasPreviousStep(EquilWizardStep.CONFIRM)).isFalse()
    }
}
