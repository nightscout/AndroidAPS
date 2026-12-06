package app.aaps.pump.diaconn.di

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.ExternalOptions
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.BleTransport
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.interfaces.pump.emulator.PumpEmulators
import app.aaps.pump.diaconn.emulator.DiaconnEmulatorBleTransport
import app.aaps.pump.diaconn.emulator.DiaconnEmulatorPeripheral
import app.aaps.pump.diaconn.emulator.DiaconnPumpEmulator
import app.aaps.pump.diaconn.emulator.DiaconnPumpSide
import app.aaps.pump.diaconn.service.DiaconnBleTransportImpl
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.Qualifier
import dev.zacsweers.metro.SingleIn

/** The version 1 Bluetooth link of the Diaconn G8. Goes when the driver talks through [DiaconnCentral]. */
@Qualifier
annotation class DiaconnBle

/**
 * The Bluetooth central the Diaconn G8 driver talks through (version 2): the phone's, or an emulated one that holds the
 * emulated pump. Only this driver gets the emulated one; the other pumps keep the phone's.
 */
@Qualifier
annotation class DiaconnCentral

/**
 * The emulated Diaconn G8 of this run, or none when the real one is used: the pump, and the emulated central it is on.
 * While the driver moves to version 2, the version 1 transport drives the same pump.
 */
class DiaconnEmulation(val pumpSide: DiaconnPumpSide?, aapsLogger: AAPSLogger) {

    /** The emulated pump is bonded, as it always was. */
    val central: EmulatedBleCentral? = pumpSide?.let { EmulatedBleCentral(aapsLogger).also { central -> central.add(DiaconnEmulatorPeripheral(it), bonded = true) } }
}

/**
 * Picks the Diaconn G8 radio: the in-tree emulator when the `emulate_diaconn` option is on, otherwise the real
 * Bluetooth. The choice is read once, when the graph is built.
 */
@ContributesTo(AppScope::class)
@BindingContainer
object DiaconnTransportBindings {

    @Provides
    @SingleIn(AppScope::class)
    fun provideEmulation(config: Config, aapsLogger: AAPSLogger, pumpEmulators: PumpEmulators): DiaconnEmulation =
        if (config.isEnabled(ExternalOptions.EMULATE_DIACONN)) {
            aapsLogger.debug(LTag.PUMPEMULATOR, "Diaconn G8 emulator active - real Bluetooth is not used")
            // The same pump after a test restarts the app: it runs on, as a real one would. The radio is new.
            val emulator = pumpEmulators.getOrCreate(DiaconnPumpEmulator.KEY) { DiaconnPumpEmulator(aapsLogger = aapsLogger) }
            DiaconnEmulation(DiaconnPumpSide(emulator, aapsLogger), aapsLogger)
        } else {
            DiaconnEmulation(null, aapsLogger)
        }

    @Provides
    @SingleIn(AppScope::class)
    @DiaconnBle
    fun provideBleTransport(emulation: DiaconnEmulation, diaconnBleTransportImpl: DiaconnBleTransportImpl): BleTransport =
        emulation.pumpSide?.let { DiaconnEmulatorBleTransport(it) } ?: diaconnBleTransportImpl

    @Provides
    @SingleIn(AppScope::class)
    @DiaconnCentral
    fun provideCentral(emulation: DiaconnEmulation, phone: BleCentral): BleCentral = emulation.central ?: phone
}
