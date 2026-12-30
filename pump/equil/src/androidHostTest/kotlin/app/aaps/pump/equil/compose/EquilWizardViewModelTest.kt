package app.aaps.pump.equil.compose

import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.ICfg
import app.aaps.core.data.model.TE
import app.aaps.core.interfaces.constraints.ConstraintsChecker
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.insulin.ConcentrationHelper
import app.aaps.core.interfaces.insulin.InsulinManager
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.profile.EffectiveProfile
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileRepository
import app.aaps.core.interfaces.profile.ProfileStore
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.interfaces.pump.ble.ScannedDevice
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.queue.CustomCommand
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.Event
import app.aaps.core.interfaces.rx.events.EventShowDialog
import app.aaps.core.interfaces.utils.HardLimits
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.objects.constraints.ConstraintObject
import app.aaps.pump.equil.EquilConst
import app.aaps.pump.equil.EquilLogSource
import app.aaps.pump.equil.EquilPumpPlugin
import app.aaps.pump.equil.EquilStrings
import app.aaps.pump.equil.database.EquilHistoryRecordDao
import app.aaps.pump.equil.emulator.EquilEmulatorPeripheral
import app.aaps.pump.equil.emulator.EquilPumpEmulator
import app.aaps.pump.equil.emulator.EquilPumpSide
import app.aaps.pump.equil.emulator.EquilPumpState
import app.aaps.pump.equil.emulator.HistoryEvent
import app.aaps.pump.equil.manager.EquilManager
import app.aaps.pump.equil.manager.command.CmdInsulinChange
import app.aaps.pump.equil.manager.command.CmdDevicesOldGet
import app.aaps.pump.equil.manager.command.CmdStepSet
import app.aaps.pump.equil.manager.command.CmdPair
import app.aaps.pump.equil.manager.command.CmdSettingSet
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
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
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.doSuspendableAnswer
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
    // The emulated pump on an emulated central, as with the emulator option on
    private val pumpState = EquilPumpState().apply { serialNumber = "A12345" }
    private val central = EmulatedBleCentral().also { it.add(EquilEmulatorPeripheral(EquilPumpSide(EquilPumpEmulator(pumpState)))) }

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
            rh, aapsLogger, preferences, commandQueue, equilPumpPlugin, equilManager,
            pumpSync, persistenceLayer, equilHistoryRecordDao, constraintsChecker, ch, profileFunction,
            profileRepository, rxBus, insulinManager, hardLimits, central
        )
    }

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    /**
     * The scan finds the pump through the driver's central, and the selection takes the newest log record from the
     * pump's state block. A real Equil sends a second block of the same company (its device info), which Android's map
     * of blocks keeps in place of the state. The scan runs until it is stopped, so the time is moved on, not run idle.
     */
    @Test
    fun `the scan lists the pump and the selection takes its newest log record`() {
        pumpState.historyEvents.add(HistoryEvent.now(index = 1590, type = 0))
        sut.startDeviceScan()
        mainDispatcher.scheduler.advanceTimeBy(100)
        mainDispatcher.scheduler.runCurrent()

        val found = sut.scannedDevices.value.single()
        assertThat(found.name).isEqualTo("Equil - A12345")
        sut.onDeviceSelected(found)

        verify(equilManager).setStartHistoryIndex(1590)
        verify(equilManager).setHistoryIndex(1590)
        assertThat(sut.deviceScanState.value.scanning).isFalse()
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
        whenever(profileFunction.createProfileSwitchWithNewInsulin(chosen, EquilLogSource)).thenReturn(false)
        sut.selectInsulin(chosen)

        sut.executeInsulinProfileSwitch()
        mainDispatcher.scheduler.advanceUntilIdle()

        assertThat(dialogMessage()).isEqualTo("The insulin was not switched.")
        verifyBlocking(profileFunction) { createProfileSwitchWithNewInsulin(chosen, EquilLogSource) }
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
        assertThat(sut.title.value).isEqualTo(EquilWizardStep.FILL.title)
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
     * A detach that does not reach the pump (out of range, 2026-12-13) goes on to the unpair step and says so there.
     * The move to that step cleared the error, so the user never saw that the pump was not reached.
     */
    @Test
    fun `a detach that fails goes on to the unpair step with the error`() {
        val failed = mock<PumpEnactResult> { on { success } doReturn false }
        runBlocking { whenever(commandQueue.customCommand(any())).thenReturn(failed) }
        doReturn("Connection error").whenever(rh).gs(EquilStrings.equil_error)

        sut.startUnpairDetach()
        mainDispatcher.scheduler.advanceUntilIdle()

        assertThat(sut.wizardStep.value).isEqualTo(EquilWizardStep.UNPAIR_CONFIRM)
        assertThat(sut.errorMessage.value).isEqualTo("Connection error")
        assertThat(sut.isLoading.value).isFalse()
    }

    /**
     * A pump AAPS does not support is told so before the reservoir change stops it. The fill that would follow could
     * not tell when the reservoir is full, and the pump would stay stopped.
     */
    @Test
    fun `a pump that is not supported is not stopped for a reservoir change`() {
        whenever(equilManager.getResistanceThreshold()).thenReturn(null)
        doReturn("not supported").whenever(rh).gs(EquilStrings.equil_not_supported)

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
        doReturn("not supported").whenever(rh).gs(EquilStrings.equil_not_supported)

        sut.startFill()
        mainDispatcher.scheduler.advanceUntilIdle()

        assertThat(sut.errorMessage.value).isEqualTo("not supported")
        assertThat(sut.autoFilling.value).isFalse()
        verifyNoInteractions(commandQueue)
    }

    /**
     * The pairing stores the address of the pump before it sends the settings, not after.
     *
     * CmdSettingSet does not carry an address of its own: the driver reads it from the state to open the link. On
     * Android the link of the pair step before it was still open, so the empty address was never used. On iOS the
     * command queue closes the link at once, this command had to connect again, found no address, connected to
     * nothing and failed after the full connect timeout (a real pump on a real iPhone, 2026-12-13).
     */
    @Test
    fun `the pairing stores the address before it sends the settings`() {
        openWizard(EquilWorkflow.PAIR)
        val events = mutableListOf<String>()
        doAnswer { events += "address=${it.getArgument<String>(0)}"; Unit }.whenever(equilManager).setAddress(any())
        doAnswer { events += "serial=${it.getArgument<String>(0)}"; Unit }.whenever(equilManager).setSerialNumber(any())
        whenever(hardLimits.maxBasal()).thenReturn(10.0)
        whenever(constraintsChecker.getMaxBolusAllowed()).thenReturn(ConstraintObject(3.0, aapsLogger))
        whenever(ch.toPump(any<Double>())).thenAnswer { PumpInsulin(it.getArgument<Double>(0)) }
        whenever(ch.toPumpRate(any())).thenAnswer { PumpRate(it.getArgument<Double>(0)) }
        runBlocking {
            whenever(pumpSync.expectedPumpState()).thenReturn(PumpSync.PumpState(null, null, null, null, "A12345"))
            whenever(commandQueue.customCommand(any())).thenAnswer { invocation ->
                when (val cmd = invocation.arguments[0]) {
                    // The pump answers with firmware 5.4, which AAPS supports for a serial that starts with "A".
                    is CmdDevicesOldGet -> {
                        events += "version"
                        cmd.decodeConfirmData(ByteArray(20).also { it[18] = 5; it[19] = 4 })
                    }

                    is CmdPair          -> events += "pair"
                    is CmdSettingSet    -> events += "settings"
                }
                mock<PumpEnactResult> {
                    on { success } doReturn true
                    on { enacted } doReturn true
                }
            }
        }

        sut.onDeviceSelected(ScannedDevice(name = "Equil - A12345", address = "AA:BB:CC:DD:EE:FF", rssi = -50))
        sut.startPairing("1234")
        mainDispatcher.scheduler.advanceUntilIdle()

        assertThat(events).containsExactly(
            "address=", "serial=", "version", "pair", "address=AA:BB:CC:DD:EE:FF", "serial=Equil - A12345", "settings"
        ).inOrder()
        assertThat(sut.wizardStep.value).isEqualTo(EquilWizardStep.FILL)
        assertThat(sut.scanError.value).isNull()
    }

    /** The fill commands the queue got, in order: "rewind", "step" or "read". */
    private val fillCommands = mutableListOf<String>()

    /** The test time of the first pin move after the last rewind, and of that rewind. */
    private var rewindAt = -1L
    private var firstStepAfterRewindAt = -1L

    /**
     * Answers the fill commands. [stepFails] is asked for each pin move with its number (from 1, counted over the
     * whole test). [rewindWorks] is asked for each rewind. The pin never reaches the piston, so a fill that does not
     * fail runs until the step limit.
     */
    private fun answerFill(stepFails: (Int) -> Boolean = { false }, rewindWorks: () -> Boolean = { true }, onStep: (Int) -> Unit = {}) {
        whenever(equilManager.getResistanceThreshold()).thenReturn(500)
        doReturn("interrupted").whenever(rh).gs(EquilStrings.equil_fill_interrupted)
        doReturn("empty").whenever(rh).gs(EquilStrings.equil_replace_reservoir)
        var steps = 0
        runBlocking {
            whenever(commandQueue.customCommand(any())).thenAnswer { invocation ->
                val ok = when (invocation.arguments[0]) {
                    is CmdInsulinChange -> {
                        fillCommands += "rewind"
                        rewindAt = mainDispatcher.scheduler.currentTime
                        firstStepAfterRewindAt = -1L
                        rewindWorks()
                    }

                    is CmdStepSet       -> {
                        if (firstStepAfterRewindAt < 0) firstStepAfterRewindAt = mainDispatcher.scheduler.currentTime
                        fillCommands += "step"
                        steps++
                        onStep(steps)
                        !stepFails(steps)
                    }

                    else                -> {
                        fillCommands += "read"
                        true
                    }
                }
                mock<PumpEnactResult> {
                    on { success } doReturn ok
                    on { enacted } doReturn false
                }
            }
        }
    }

    private fun fill() {
        sut.startFill()
        mainDispatcher.scheduler.advanceUntilIdle()
    }

    /** The number of pin moves the last fill made, after its rewind if it had one. */
    private fun stepsOfLastFill(): Int = fillCommands.takeLastWhile { it != "rewind" }.count { it == "step" }

    /**
     * A weak battery reset a real pump during the fill (2026-12-13): the pump moved the pin back to the start, but the
     * count went on from step 18240, and after 14080 more steps the wizard said that the reservoir was empty. After a
     * failed step the next fill now moves the pin back first and counts from 0.
     */
    @Test
    fun `a fill step that fails makes the next fill move the pin back and count from the start`() {
        answerFill(stepFails = { it == 4 })

        fill()
        assertThat(sut.errorMessage.value).isEqualTo("interrupted")
        assertThat(sut.autoFilling.value).isFalse()

        fillCommands.clear()
        fill()
        assertThat(fillCommands.first()).isEqualTo("rewind")
        // The pump drops the moves it gets while the pin goes back. 3 moves were made, so the pin is at most at step 1280:
        // 2.56 s at 500 steps per second, and 1 s more.
        assertThat(firstStepAfterRewindAt - rewindAt).isAtLeast(3560L)
        // 32000 steps is the limit, checked after each move of 320: the 101st move goes past it.
        assertThat(stepsOfLastFill()).isEqualTo(101)
        assertThat(sut.errorMessage.value).isEqualTo("empty")
    }

    /** A fill the user stops while the pin goes back makes no move, and the next fill moves the pin back again. */
    @Test
    fun `a fill stopped while the pin goes back moves it back again the next time`() {
        answerFill(stepFails = { it == 1 })
        fill()

        fillCommands.clear()
        sut.startFill()
        mainDispatcher.scheduler.advanceTimeBy(500)
        sut.stopFill()
        mainDispatcher.scheduler.advanceUntilIdle()
        assertThat(fillCommands).containsExactly("rewind")
        assertThat(sut.autoFilling.value).isFalse()

        fillCommands.clear()
        fill()
        assertThat(fillCommands.first()).isEqualTo("rewind")
        assertThat(stepsOfLastFill()).isEqualTo(101)
    }

    /** A fill the user stopped has its pin where the count says: the next fill goes on without a rewind. */
    @Test
    fun `a fill the user stopped goes on from its count`() {
        answerFill(onStep = { if (it == 3) sut.stopFill() })

        fill()
        assertThat(sut.errorMessage.value).isNull()

        fillCommands.clear()
        fill()
        assertThat(fillCommands).doesNotContain("rewind")
        assertThat(stepsOfLastFill()).isEqualTo(98)
    }

    /** A rewind that gets no answer leaves the pin position unknown, so the fill after it tries the rewind again. */
    @Test
    fun `a rewind that fails moves no pin and is tried again`() {
        var rewindAnswers = false
        answerFill(stepFails = { it == 1 }, rewindWorks = { rewindAnswers })

        fill()
        fillCommands.clear()
        fill()
        assertThat(fillCommands).containsExactly("rewind")
        assertThat(sut.errorMessage.value).isEqualTo("interrupted")
        assertThat(sut.autoFilling.value).isFalse()

        rewindAnswers = true
        fillCommands.clear()
        fill()
        assertThat(fillCommands.first()).isEqualTo("rewind")
        assertThat(stepsOfLastFill()).isEqualTo(101)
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
        doReturn("error").whenever(rh).gs(EquilStrings.equil_error)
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

    private val fiasp = ICfg("Fiasp", peak = 55, dia = 7.0, concentration = 1.0)
    private val lyumjev = ICfg("Lyumjev", peak = 45, dia = 7.0, concentration = 1.0)

    /** Opens the wizard. [profileTakesMs] is how long the read of the running profile takes, which the list of insulins waits for. */
    private fun openWizard(workflow: EquilWorkflow, siteRotation: Boolean = false, insulins: List<ICfg> = listOf(fiasp), active: ICfg = fiasp, profileTakesMs: Long = 0L) {
        val running = mock<EffectiveProfile> { on { iCfg } doReturn active }
        whenever(preferences.get(BooleanKey.SiteRotationManagePump)).thenReturn(siteRotation)
        whenever(insulinManager.insulins).thenReturn(ArrayList(insulins))
        whenever(equilPumpPlugin.serialNumber()).thenReturn("A00001")
        runBlocking {
            whenever(persistenceLayer.getTherapyEventDataFromTime(any(), any())).thenReturn(emptyList())
            whenever(profileFunction.getRequestedProfile()).thenReturn(mock())
            whenever(profileFunction.getProfile()).doSuspendableAnswer {
                delay(profileTakesMs)
                running
            }
        }
        sut.initializeWorkflow(workflow)
        mainDispatcher.scheduler.advanceUntilIdle()
    }

    /** The pump takes every command. */
    private fun answerEveryCommand() {
        val done = mock<PumpEnactResult> {
            on { success } doReturn true
            on { enacted } doReturn true
        }
        runBlocking {
            whenever(commandQueue.customCommand(any())).doAnswer {
                (it.arguments[0] as? CmdDevicesOldGet)?.decodeConfirmData(ByteArray(20).also { answer -> answer[18] = 5; answer[19] = 4 })
                done
            }
            whenever(pumpSync.expectedPumpState()).thenReturn(PumpSync.PumpState(null, null, null, null, ""))
        }
        whenever(constraintsChecker.getMaxBolusAllowed()).thenReturn(ConstraintObject(10.0, aapsLogger))
        whenever(ch.toPump(any())).thenReturn(PumpInsulin(10.0))
        whenever(ch.toPumpRate(any())).thenReturn(PumpRate(2.0))
    }

    /** The user picks the pump and taps Pair. */
    private fun pairThePump() {
        answerEveryCommand()
        sut.onDeviceSelected(ScannedDevice("Equil - A00001", "00:11:22:33:44:55"))
        sut.startPairing("")
        mainDispatcher.scheduler.advanceUntilIdle()
    }

    /** The wizard went from Fill to Attach by name, so the site was never asked. */
    @Test
    fun `pairing asks for the site after the fill`() {
        openWizard(EquilWorkflow.PAIR, siteRotation = true)
        sut.moveStep(EquilWizardStep.FILL)

        sut.finishFill()
        assertThat(sut.wizardStep.value).isEqualTo(EquilWizardStep.SITE_LOCATION)

        sut.updateSiteLocation(TE.Location.SIDE_RIGHT_UPPER_ARM)
        sut.completeSiteLocation()
        assertThat(sut.wizardStep.value).isEqualTo(EquilWizardStep.ATTACH)
    }

    @Test
    fun `a new infusion set asks for the site after the fill and the site can be skipped`() {
        openWizard(EquilWorkflow.CHANGE_INSULIN, siteRotation = true)
        sut.selectNewInfusionSet(true)
        sut.moveStep(EquilWizardStep.FILL)

        sut.finishFill()
        assertThat(sut.wizardStep.value).isEqualTo(EquilWizardStep.SITE_LOCATION)

        sut.skipSiteLocation()
        assertThat(sut.wizardStep.value).isEqualTo(EquilWizardStep.ATTACH)
    }

    @Test
    fun `with the old infusion set there is no new site to ask for`() {
        openWizard(EquilWorkflow.CHANGE_INSULIN, siteRotation = true)
        sut.selectNewInfusionSet(false)
        sut.moveStep(EquilWizardStep.FILL)

        sut.finishFill()

        assertThat(sut.wizardStep.value).isEqualTo(EquilWizardStep.PURGE_AIR)
    }

    @Test
    fun `the end of the pairing stores the site with the cannula change`() = runBlocking<Unit> {
        val cannulaChange = TE(timestamp = 1, type = TE.Type.CANNULA_CHANGE, glucoseUnit = GlucoseUnit.MGDL)
        openWizard(EquilWorkflow.PAIR, siteRotation = true)
        answerEveryCommand()
        whenever(persistenceLayer.getTherapyEventDataFromToTime(any(), any())).thenReturn(listOf(cannulaChange))
        sut.updateSiteLocation(TE.Location.SIDE_RIGHT_UPPER_ARM)
        sut.updateSiteArrow(TE.Arrow.UP)

        sut.startConfirm()
        mainDispatcher.scheduler.advanceUntilIdle()

        verifyBlocking(persistenceLayer) {
            insertOrUpdateTherapyEvent(cannulaChange.copy(location = TE.Location.SIDE_RIGHT_UPPER_ARM, arrow = TE.Arrow.UP))
        }
    }

    /** The wizard went from the password to Fill by name, so the insulin was never asked. */
    @Test
    fun `pairing asks for the insulin when there is more than one`() {
        openWizard(EquilWorkflow.PAIR, insulins = listOf(fiasp, lyumjev))

        pairThePump()

        assertThat(sut.scanError.value).isNull()
        assertThat(sut.wizardStep.value).isEqualTo(EquilWizardStep.SELECT_INSULIN)
        sut.moveToNextStep(EquilWizardStep.SELECT_INSULIN)
        assertThat(sut.wizardStep.value).isEqualTo(EquilWizardStep.FILL)
    }

    @Test
    fun `pairing with one insulin goes to the fill`() {
        openWizard(EquilWorkflow.PAIR)

        pairThePump()

        assertThat(sut.scanError.value).isNull()
        assertThat(sut.wizardStep.value).isEqualTo(EquilWizardStep.FILL)
    }

    /** The steps were built without waiting for the list, so a slow read of the profile hid the insulin step. */
    @Test
    fun `the insulin step does not depend on how fast the insulins are read`() {
        openWizard(EquilWorkflow.PAIR, insulins = listOf(fiasp, lyumjev), profileTakesMs = 200)

        assertThat(sut.wizardStep.value).isEqualTo(EquilWizardStep.ASSEMBLE)
        assertThat(sut.totalSteps.value).isEqualTo(EquilWorkflow.PAIR.steps(siteRotationEnabled = false, insulinSelectionEnabled = true).size)
    }

    /** The view model lives as long as the pump page, so a second wizard started with the answers of the first one. */
    @Test
    fun `a second wizard on the same page starts without the answers of the first one`() {
        openWizard(EquilWorkflow.CHANGE_INSULIN, siteRotation = true, insulins = listOf(fiasp, lyumjev), active = fiasp)
        sut.updateSiteLocation(TE.Location.SIDE_RIGHT_UPPER_ARM)
        sut.updateSiteArrow(TE.Arrow.UP)
        sut.selectInsulin(lyumjev)

        // The first one switched to Lyumjev.
        openWizard(EquilWorkflow.CHANGE_INSULIN, siteRotation = true, insulins = listOf(fiasp, lyumjev), active = lyumjev)

        assertThat(sut.siteLocation.value).isEqualTo(TE.Location.NONE)
        assertThat(sut.siteArrow.value).isEqualTo(TE.Arrow.NONE)
        assertThat(sut.activeInsulinLabel.value).isEqualTo("Lyumjev")
        assertThat(sut.selectedInsulin.value?.insulinLabel).isEqualTo("Lyumjev")
    }

    /** With the active insulin of the first wizard, going back to that insulin looked like no change and did nothing. */
    @Test
    fun `a second wizard on the same page can switch back to the first insulin`() = runBlocking<Unit> {
        openWizard(EquilWorkflow.CHANGE_INSULIN, insulins = listOf(fiasp, lyumjev), active = fiasp)
        openWizard(EquilWorkflow.CHANGE_INSULIN, insulins = listOf(fiasp, lyumjev), active = lyumjev)
        whenever(profileFunction.createProfileSwitchWithNewInsulin(any(), any())).thenReturn(true)
        sut.selectInsulin(fiasp)

        sut.executeInsulinProfileSwitch()
        mainDispatcher.scheduler.advanceUntilIdle()

        verifyBlocking(profileFunction) { createProfileSwitchWithNewInsulin(fiasp, EquilLogSource) }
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
