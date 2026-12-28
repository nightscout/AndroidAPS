package app.aaps.e2e

import app.aaps.core.interfaces.configuration.ExternalOptions
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.interfaces.pump.emulator.PumpEmulatorControl
import app.aaps.core.interfaces.pump.emulator.PumpEmulators
import app.aaps.di.testGraphs
import app.aaps.e2e.scenario.PumpScenario
import app.aaps.pump.omnipod.common.bledriver.pod.definition.ActivationProgress
import app.aaps.pump.omnipod.emulator.PodEmulator
import app.aaps.pump.omnipod.emulator.PodEmulatorPeripheral
import app.aaps.pump.omnipod.omnipod5.O5PumpPlugin
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.state.basalDrift
import app.aaps.pump.omnipod.omnipod5.di.O5Accessors
import app.aaps.pump.omnipod.omnipod5.ui.wizard.compose.O5OmnipodWizardViewModel

/** The Omnipod 5 for [PumpScenario]. See [AbstractOmnipodPumpUnderTest] for how a pod is activated and removed. */
class O5PumpUnderTest : AbstractOmnipodPumpUnderTest<O5OmnipodWizardViewModel>(O5OmnipodWizardViewModel::class.java) {

    override val emulatorOption = ExternalOptions.EMULATE_OMNIPOD_5
    override val pluginName: String = O5PumpPlugin::class.java.simpleName

    private val accessors get() = testGraphs.rootGraph as O5Accessors

    /** The emulated pod is the one device of the driver's central, which has no radio when the emulator is on. */
    override fun control(): PumpEmulatorControl =
        checkNotNull((accessors.o5BleCentral as? EmulatedBleCentral)?.devices?.singleOrNull() as? PodEmulatorPeripheral) {
            "The Omnipod 5 emulator is not active"
        }

    override fun activationProgress(): ActivationProgress = accessors.o5PodStateManager.activationProgress

    override fun nextNumberIsTheLastProgrammingNumber(): Boolean = accessors.o5PodStateManager.let { state ->
        state.sequenceNumberOfLastProgrammingCommand?.let { (state.msgSequenceNumber.toInt() and 0x0f) == (it.toInt() and 0x0f) } == true
    }

    /** The basal the pod gave minus the basal it should have given, as the driver counts it. */
    fun basalDrift(): Double = accessors.o5PodStateManager.basalDrift

    override fun restoreEmulator(saved: ByteArray, emulators: PumpEmulators) {
        emulators.getOrCreate(PodEmulator.KEY_OMNIPOD_5) { PodEmulator.restore(saved, productId = PodEmulator.PRODUCT_ID_OMNIPOD_5) }
    }
}
