package app.aaps.pump.equil.di

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.ExternalOptions
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.interfaces.pump.emulator.PumpEmulators
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.equil.emulator.EquilEmulatorPeripheral
import app.aaps.pump.equil.emulator.EquilPumpEmulator
import app.aaps.pump.equil.emulator.EquilPumpSide
import app.aaps.pump.equil.keys.EquilStringKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.Qualifier
import dev.zacsweers.metro.SingleIn

/**
 * The Bluetooth central of the Equil driver (version 2): the phone's, or an emulated one that holds the emulated pump.
 * Only this driver gets the emulated one; the other pumps keep the phone's. The pairing wizard scans through it, and the
 * driver's link runs on it.
 */
@Qualifier
annotation class EquilCentral

/**
 * Picks the Equil's central: an emulated one with the in-tree emulator when the `emulate_equil` option is on, otherwise
 * the phone's. The choice is read once, when the graph is built.
 *
 * Lives in the driver rather than in the app's `withPumps` source set, where it used to be. It can, because
 * `:pump:equil:emulator` sits on `:pump:equil:protocol` rather than on the driver, so the driver is free to depend on the
 * emulator without a cycle. The app names no Equil type at all.
 */
@ContributesTo(AppScope::class)
@BindingContainer
object EquilTransportBindings {

    @Provides
    @SingleIn(AppScope::class)
    @EquilCentral
    fun provideCentral(config: Config, aapsLogger: AAPSLogger, preferences: Preferences, pumpEmulators: PumpEmulators, phone: BleCentral): BleCentral {
        if (!config.isEnabled(ExternalOptions.EMULATE_EQUIL)) return phone
        aapsLogger.debug(LTag.PUMPEMULATOR, "Equil emulator active - real Bluetooth is not used")
        // The same pod after a test restarts the app: it runs on, as a real one would. The radio is new.
        val pumpEmulator = pumpEmulators.getOrCreate(EquilPumpEmulator.KEY) { EquilPumpEmulator(aapsLogger = aapsLogger) }
        val pumpSide = EquilPumpSide(
            emulator = pumpEmulator,
            aapsLogger = aapsLogger,
            serialNumberProvider = {
                val sn = "A${(0..99999).random().toString().padStart(5, '0')}"
                aapsLogger.debug(LTag.PUMPCOMM, "Equil emulator: a new pump with serial $sn")
                sn
            },
            storedPasswordProvider = {
                // Read the device password stored by CmdPair after pairing
                val pwd = preferences.get(EquilStringKey.Password)
                if (pwd.isNotEmpty()) pwd else null
            }
        )
        return EmulatedBleCentral(aapsLogger).also { it.add(EquilEmulatorPeripheral(pumpSide)) }
    }
}
