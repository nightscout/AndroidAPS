package app.aaps.pump.medtrum.di

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.ExternalOptions
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.interfaces.pump.emulator.PumpEmulators
import app.aaps.pump.medtrum.emulator.MedtrumEmulatorPeripheral
import app.aaps.pump.medtrum.emulator.MedtrumPumpEmulator
import app.aaps.pump.medtrum.emulator.MedtrumPumpSide
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.Qualifier
import dev.zacsweers.metro.SingleIn

/**
 * The Bluetooth central of the Medtrum driver: the phone's, or an emulated one that holds the emulated base. Only this
 * driver gets the emulated one; the other pumps keep the phone's.
 */
@Qualifier
annotation class MedtrumCentral

/**
 * Picks the Medtrum's Bluetooth: the in-tree emulator when the `emulate_medtrum` option is on, otherwise the phone's. The
 * choice is read once, when the graph is built.
 */
@BindingContainer
object MedtrumTransportBindings {

    @Provides
    @SingleIn(AppScope::class)
    @MedtrumCentral
    fun provideCentral(config: Config, aapsLogger: AAPSLogger, pumpEmulators: PumpEmulators, phone: BleCentral): BleCentral {
        if (!config.isEnabled(ExternalOptions.EMULATE_MEDTRUM)) return phone
        aapsLogger.debug(LTag.PUMPEMULATOR, "Medtrum emulator active - real Bluetooth is not used")
        // The same patch after a test restarts the app: it runs on, as a real one would. The radio is new.
        val patch = pumpEmulators.getOrCreate(MedtrumPumpEmulator.KEY) { MedtrumPumpEmulator(aapsLogger = aapsLogger) }
        return EmulatedBleCentral(aapsLogger).also { it.add(MedtrumEmulatorPeripheral(MedtrumPumpSide(patch, aapsLogger))) }
    }
}
