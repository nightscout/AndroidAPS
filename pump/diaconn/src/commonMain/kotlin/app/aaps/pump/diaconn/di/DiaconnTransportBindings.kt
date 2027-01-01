package app.aaps.pump.diaconn.di

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.ExternalOptionCatalogue
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.interfaces.pump.emulator.PumpEmulators
import app.aaps.pump.diaconn.DiaconnOptions
import app.aaps.pump.diaconn.emulator.DiaconnEmulatorPeripheral
import app.aaps.pump.diaconn.emulator.DiaconnPumpEmulator
import app.aaps.pump.diaconn.emulator.DiaconnPumpSide
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.Qualifier
import dev.zacsweers.metro.SingleIn

/**
 * The Bluetooth central the Diaconn G8 driver talks through (version 2): the phone's, or an emulated one that holds the
 * emulated pump. Only this driver gets the emulated one; the other pumps keep the phone's.
 */
@Qualifier
annotation class DiaconnCentral

/** The emulated Diaconn G8 of this run, or none when the real one is used: the pump, and the emulated central it is on. */
class DiaconnEmulation(val pumpSide: DiaconnPumpSide?, aapsLogger: AAPSLogger) {

    /** The emulated pump is bonded, as it always was. */
    val central: EmulatedBleCentral? = pumpSide?.let { EmulatedBleCentral(aapsLogger).also { central -> central.add(DiaconnEmulatorPeripheral(it), bonded = true) } }
}

/**
 * Picks the Diaconn G8 central: one that holds the in-tree emulator when the `emulate_diaconn` option is on, otherwise
 * the phone's. The choice is read once, when the graph is built.
 */
@BindingContainer
object DiaconnTransportBindings {

    @Provides
    @IntoSet
    fun options(): ExternalOptionCatalogue = ExternalOptionCatalogue { DiaconnOptions.entries }

    @Provides
    @SingleIn(AppScope::class)
    fun provideEmulation(config: Config, aapsLogger: AAPSLogger, pumpEmulators: PumpEmulators): DiaconnEmulation =
        if (config.isEnabled(DiaconnOptions.EMULATE_DIACONN)) {
            aapsLogger.debug(LTag.PUMPEMULATOR, "Diaconn G8 emulator active - real Bluetooth is not used")
            // The same pump after a test restarts the app: it runs on, as a real one would. The radio is new.
            val emulator = pumpEmulators.getOrCreate(DiaconnPumpEmulator.KEY) { DiaconnPumpEmulator(aapsLogger = aapsLogger) }
            DiaconnEmulation(DiaconnPumpSide(emulator, aapsLogger), aapsLogger)
        } else {
            DiaconnEmulation(null, aapsLogger)
        }

    @Provides
    @SingleIn(AppScope::class)
    @DiaconnCentral
    fun provideCentral(emulation: DiaconnEmulation, phone: BleCentral): BleCentral = emulation.central ?: phone
}
