package app.aaps.e2e

import app.aaps.core.interfaces.configuration.ExternalOptions
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.interfaces.pump.emulator.PumpEmulatorControl
import app.aaps.core.interfaces.pump.emulator.PumpEmulators
import app.aaps.di.testGraphs
import app.aaps.e2e.scenario.PumpScenario
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ActivationProgress
import app.aaps.pump.omnipod.dash.OmnipodDashPumpPlugin
import app.aaps.pump.omnipod.dash.di.OmnipodDashAccessors
import app.aaps.pump.omnipod.dash.ui.wizard.compose.DashOmnipodWizardViewModel
import app.aaps.pump.omnipod.emulator.PodEmulator
import app.aaps.pump.omnipod.emulator.PodEmulatorPeripheral

/** The Omnipod Dash for [PumpScenario]. See [AbstractOmnipodPumpUnderTest] for how a pod is activated and removed. */
class DashPumpUnderTest : AbstractOmnipodPumpUnderTest<DashOmnipodWizardViewModel>(DashOmnipodWizardViewModel::class.java) {

    override val emulatorOption = ExternalOptions.EMULATE_OMNIPOD_DASH
    override val pluginName: String = OmnipodDashPumpPlugin::class.java.simpleName

    private val accessors get() = testGraphs.rootGraph as OmnipodDashAccessors

    /** The emulated pod is the one device of the driver's central, which has no radio when the emulator is on. */
    override fun control(): PumpEmulatorControl =
        checkNotNull((accessors.dashBleCentral as? EmulatedBleCentral)?.devices?.singleOrNull() as? PodEmulatorPeripheral) {
            "The Omnipod Dash emulator is not active"
        }

    override fun activationProgress(): ActivationProgress = accessors.dashPodStateManager.activationProgress

    override fun nextNumberIsTheLastProgrammingNumber(): Boolean = accessors.dashPodStateManager.let { state ->
        state.sequenceNumberOfLastProgrammingCommand?.let { (state.messageSequenceNumber.toInt() and 0x0f) == (it.toInt() and 0x0f) } == true
    }

    /** The basal the pod gave minus the basal it should have given, as the driver counts it. */
    fun basalDrift(): Double = accessors.dashPodStateManager.basalDrift

    override fun restoreEmulator(saved: ByteArray, emulators: PumpEmulators) {
        emulators.getOrCreate(PodEmulator.KEY) { PodEmulator.restore(saved) }
    }
}
