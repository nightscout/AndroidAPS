package app.aaps.e2e

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import app.aaps.core.interfaces.configuration.ExternalOptions
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.interfaces.pump.emulator.PumpEmulatorControl
import app.aaps.core.interfaces.pump.emulator.PumpEmulators
import app.aaps.di.testGraphs
import app.aaps.e2e.scenario.AppScenario
import app.aaps.e2e.scenario.PumpScenario
import app.aaps.e2e.scenario.PumpUnderTest
import app.aaps.pump.medtrum.MedtrumPlugin
import app.aaps.pump.medtrum.code.PatchStep
import app.aaps.pump.medtrum.compose.MedtrumOverviewViewModel
import app.aaps.pump.medtrum.compose.MedtrumPatchViewModel
import app.aaps.pump.medtrum.compose.MedtrumPatchViewModel.SetupStep
import app.aaps.pump.medtrum.di.MedtrumAccessors
import app.aaps.pump.medtrum.emulator.MedtrumEmulatorPeripheral
import app.aaps.pump.medtrum.emulator.MedtrumPumpEmulator

/**
 * The Medtrum patch for [PumpScenario]. The patch is activated and taken off as the wizard does it, with the wizard's own
 * ViewModel from the app's factory and no screen. What a screen of the wizard does by itself is done here.
 */
class MedtrumPumpUnderTest : PumpUnderTest {

    override val emulatorOption = ExternalOptions.EMULATE_MEDTRUM
    override val pluginName: String = MedtrumPlugin::class.java.simpleName

    /** The login with its model and time, the status, the subscribe, and the records since the last read. */
    override val maxCommandsPerStatusRead = 12

    /** Runs just before the wizard activates the patch, for a fault in the activation. */
    var beforeActivation: () -> Unit = {}

    /** The patch is out of range when the user activates it, and the user tries it again later. */
    var firstActivationFails = false

    private val accessors get() = testGraphs.rootGraph as MedtrumAccessors

    override fun control(): PumpEmulatorControl =
        checkNotNull((accessors.medtrumCentral as? EmulatedBleCentral)?.devices?.singleOrNull() as? MedtrumEmulatorPeripheral) { "The Medtrum emulator is not active" }

    override fun awaitStarted(scenario: PumpScenario) = Unit

    override fun pair(scenario: PumpScenario) {
        withWizard(scenario, PatchStep.PREPARE_PATCH) { wizard ->
            findBase(scenario, wizard)
            if (!firstActivationFails) activate(scenario, wizard)
            else {
                prime(scenario, wizard)
                failActivation(scenario, wizard)
            }
        }
        if (firstActivationFails) retryActivation(scenario)
    }

    private fun failActivation(scenario: PumpScenario, wizard: MedtrumPatchViewModel) {
        scenario.control.setOutOfRange(true)
        scenario.onMain { wizard.startActivate() }
        scenario.awaitTrue("the wizard shows that the activation failed", ACTIVATION_TIMEOUT) { wizard.setupStep.value == SetupStep.ERROR }
        scenario.onMain { wizard.handleCancel() }
        scenario.control.setOutOfRange(false)
    }

    /** "Change patch" on the overview, for a patch that is primed and not active. */
    private fun retryActivation(scenario: PumpScenario) {
        lateinit var first: PatchStep
        scenario.withViewModel(MedtrumOverviewViewModel::class.java) { overview -> first = overview.changePatchStep() }
        check(first == PatchStep.RETRY_ACTIVATION) { "\"Change patch\" starts at $first" }
        withWizard(scenario, first) { wizard ->
            awaitStep(scenario, wizard, PatchStep.RETRY_ACTIVATION)
            scenario.onMain { wizard.preparePatch() }
            tapUntil(scenario, wizard, PatchStep.RETRY_ACTIVATION_CONNECT) { wizard.moveStep(PatchStep.RETRY_ACTIVATION_CONNECT) }
            scenario.onMain { wizard.retryActivationConnect() }
            awaitSetup(scenario, wizard, SetupStep.PRIMED)
            scenario.onMain { wizard.forceMoveStep(PatchStep.PRIME_COMPLETE) }
            finishActivation(scenario, wizard)
        }
    }

    /** The scan step when no base is paired, else the prepare step; then the connect to the base. */
    fun findBase(scenario: PumpScenario, wizard: MedtrumPatchViewModel) {
        scenario.awaitTrue("the wizard has its first step") { wizard.patchStep.value != null }
        if (wizard.patchStep.value == PatchStep.BLE_SCAN) {
            scenario.onMain { wizard.startDeviceScan() }
            scenario.awaitTrue("the emulated base is found") { wizard.scannedDevices.value.isNotEmpty() }
            scenario.onMain { wizard.onDeviceSelected(wizard.scannedDevices.value.first()) }
        } else {
            awaitStep(scenario, wizard, PatchStep.PREPARE_PATCH)
            scenario.onMain { wizard.preparePatch() }
            scenario.onMain { wizard.moveStep(PatchStep.PREPARE_PATCH_CONNECT) }
        }
        awaitStep(scenario, wizard, PatchStep.PREPARE_PATCH_CONNECT)
        scenario.onMain { wizard.preparePatchConnect() }
    }

    /** From a filled patch to an active one. */
    fun activate(scenario: PumpScenario, wizard: MedtrumPatchViewModel) {
        prime(scenario, wizard)
        finishActivation(scenario, wizard)
    }

    /** From a filled patch to the step where the user activates it. */
    private fun prime(scenario: PumpScenario, wizard: MedtrumPatchViewModel) {
        awaitSetup(scenario, wizard, SetupStep.FILLED)
        if (wizard.showInsulinStep) {
            tapUntil(scenario, wizard, PatchStep.SELECT_INSULIN) { wizard.moveStep(PatchStep.SELECT_INSULIN) }
            tapUntil(scenario, wizard, PatchStep.PRIME) { wizard.advanceFromInsulin() }
        } else tapUntil(scenario, wizard, PatchStep.PRIME) { wizard.moveStep(PatchStep.PRIME) }
        tapUntil(scenario, wizard, PatchStep.PRIMING) { wizard.moveStep(PatchStep.PRIMING) }
        scenario.onMain { wizard.startPrime() }
        awaitSetup(scenario, wizard, SetupStep.PRIMED, PRIME_TIMEOUT)
        tapUntil(scenario, wizard, PatchStep.PRIME_COMPLETE) { wizard.moveStep(PatchStep.PRIME_COMPLETE) }
        attach(scenario, wizard)
    }

    private fun attach(scenario: PumpScenario, wizard: MedtrumPatchViewModel) {
        tapUntil(scenario, wizard, PatchStep.ATTACH_PATCH) {
            if (wizard.patchStep.value == PatchStep.SITE_LOCATION) wizard.skipSiteLocation() else wizard.moveAfterPriming()
        }
        tapUntil(scenario, wizard, PatchStep.ACTIVATE) { wizard.moveStep(PatchStep.ACTIVATE) }
    }

    private fun finishActivation(scenario: PumpScenario, wizard: MedtrumPatchViewModel) {
        if (wizard.patchStep.value != PatchStep.ACTIVATE) attach(scenario, wizard)
        beforeActivation()
        scenario.onMain { wizard.startActivate() }
        awaitSetup(scenario, wizard, SetupStep.ACTIVATED, ACTIVATION_TIMEOUT)
        scenario.onMain { wizard.moveStep(PatchStep.ACTIVATE_COMPLETE) }
        awaitStep(scenario, wizard, PatchStep.ACTIVATE_COMPLETE)
        // The user reads the last screen and taps OK.
        scenario.onMain { wizard.moveToPostActivationStep() }
        scenario.awaitTrue("the patch is active") { testGraphs.activePlugin.activePump.isInitialized() }
        scenario.awaitQueueIdle()
    }

    /**
     * As the user removes a pump: the patch is stopped with the wizard, and discarded when it does not answer, and then
     * the base is unpaired on the overview screen.
     */
    override fun unpair(scenario: PumpScenario) {
        deactivate(scenario)
        forgetBase(scenario)
    }

    /** "Change patch" of a running patch, up to its last screen. */
    fun deactivate(scenario: PumpScenario) = withWizard(scenario, PatchStep.START_DEACTIVATION) { wizard ->
        awaitStep(scenario, wizard, PatchStep.START_DEACTIVATION)
        scenario.onMain {
            wizard.updateSetupStep(SetupStep.START_DEACTIVATION)
            wizard.moveStep(PatchStep.DEACTIVATE)
        }
        awaitStep(scenario, wizard, PatchStep.DEACTIVATE)
        scenario.onMain { wizard.deactivatePatch() }
        scenario.awaitTrue("the patch is stopped, or cannot be reached (${wizard.setupStep.value})", DEACTIVATION_TIMEOUT) {
            wizard.setupStep.value == SetupStep.STOPPED || wizard.setupStep.value == SetupStep.ERROR
        }
        // The screen moves by itself, or offers "Discard" when the patch did not answer.
        scenario.onMain { wizard.moveStep(if (wizard.setupStep.value == SetupStep.STOPPED) PatchStep.DEACTIVATION_COMPLETE else PatchStep.FORCE_DEACTIVATION) }
        awaitStep(scenario, wizard, PatchStep.DEACTIVATION_COMPLETE)
        scenario.onMain { wizard.moveStep(PatchStep.COMPLETE) }
        scenario.awaitQueueIdle()
    }

    /** "Unpair" on the overview screen, which does not ask whether a patch runs. */
    fun forgetBase(scenario: PumpScenario) {
        scenario.withViewModel(MedtrumOverviewViewModel::class.java) { overview -> scenario.onMain { overview.performUnpair() } }
        scenario.awaitTrue("no base is paired") { accessors.medtrumPump.pumpSN == 0L }
        scenario.awaitQueueIdle()
    }

    override fun restoreEmulator(saved: ByteArray, emulators: PumpEmulators) {
        emulators.getOrCreate(MedtrumPumpEmulator.KEY) { MedtrumPumpEmulator.restore(saved) }
    }

    /** The wizard's ViewModel from the app's factory, started at [step], and cleared after [block]. */
    fun withWizard(scenario: PumpScenario, step: PatchStep, block: (MedtrumPatchViewModel) -> Unit) {
        val viewModels = ViewModelStore()
        try {
            lateinit var wizard: MedtrumPatchViewModel
            scenario.onMain {
                wizard = ViewModelProvider(viewModels, testGraphs.viewModelFactory).get(MedtrumPatchViewModel::class.java)
                wizard.reset()
                wizard.initializePatchStep(step)
            }
            block(wizard)
        } finally {
            scenario.onMain { viewModels.clear() }
        }
    }

    /** The wizard refuses a tap while the link to the patch is not ready, and shows nothing. The user then taps again. */
    private fun tapUntil(scenario: PumpScenario, wizard: MedtrumPatchViewModel, step: PatchStep, tap: () -> Unit) =
        scenario.awaitTrue("the wizard is at $step") {
            if (wizard.patchStep.value != step) scenario.onMain(tap)
            wizard.patchStep.value == step
        }

    fun awaitStep(scenario: PumpScenario, wizard: MedtrumPatchViewModel, step: PatchStep) =
        scenario.awaitTrue("the wizard is at $step") { wizard.patchStep.value == step }

    fun awaitSetup(scenario: PumpScenario, wizard: MedtrumPatchViewModel, step: SetupStep, timeoutMs: Long = AppScenario.STEP_TIMEOUT) =
        scenario.awaitTrue("the patch is $step", timeoutMs) {
            check(wizard.setupStep.value != SetupStep.ERROR) { "The wizard shows an error at ${wizard.patchStep.value}" }
            wizard.setupStep.value == step
        }

    private companion object {

        const val PRIME_TIMEOUT = 60_000L
        const val ACTIVATION_TIMEOUT = 60_000L

        /** A patch that does not answer: the queue gives up first. */
        const val DEACTIVATION_TIMEOUT = 180_000L
    }
}
