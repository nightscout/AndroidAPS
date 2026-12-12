package app.aaps.pump.equil.di

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.ExternalOptions
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.interfaces.pump.emulator.PumpEmulators
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.equil.ble.EquilBleTransport
import app.aaps.pump.equil.ble.EquilBleTransportImpl
import app.aaps.pump.equil.emulator.EquilEmulatorBleTransport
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
 * The Bluetooth central the Equil driver scans through (version 2): the phone's, or an emulated one that holds the
 * emulated pump. Only this driver gets the emulated one; the other pumps keep the phone's. The pairing wizard scans
 * through it; the driver's link still runs on the version 1 [EquilBleTransport] until it moves too.
 */
@Qualifier
annotation class EquilCentral

/**
 * The emulated Equil of this run, or none when the real one is used: the pump, and the emulated central it is on. Both
 * radios, the version 1 transport and the version 2 central, reach the same pump.
 */
class EquilEmulation(val pumpSide: EquilPumpSide?, aapsLogger: AAPSLogger) {

    val central: EmulatedBleCentral? = pumpSide?.let { EmulatedBleCentral(aapsLogger).also { central -> central.add(EquilEmulatorPeripheral(it)) } }
}

/**
 * Picks the Equil radios: the in-tree emulator when the `emulate_equil` option is on, otherwise the real ones. The
 * choice is read once, when the graph is built. `EquilBleTransportImpl` carries `@SingleIn(AppScope::class)` but no
 * `@ContributesBinding` - the binding for `EquilBleTransport` has to be here, or the emulator branch would be bypassed.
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
    fun provideEmulation(config: Config, aapsLogger: AAPSLogger, preferences: Preferences, pumpEmulators: PumpEmulators): EquilEmulation {
        if (!config.isEnabled(ExternalOptions.EMULATE_EQUIL)) return EquilEmulation(null, aapsLogger)
        aapsLogger.debug(LTag.PUMPEMULATOR, "Equil emulator active - real Bluetooth is not used")
        // The same pod after a test restarts the app: it runs on, as a real one would. The radios are new.
        val pumpEmulator = pumpEmulators.getOrCreate(EquilPumpEmulator.KEY) { EquilPumpEmulator(aapsLogger = aapsLogger) }
        val pumpSide = EquilPumpSide(
            emulator = pumpEmulator,
            aapsLogger = aapsLogger,
            serialNumberProvider = {
                val sn = "A${String.format("%05d", (0..99999).random())}"
                aapsLogger.debug(LTag.PUMPCOMM, "Equil emulator: a new pump with serial $sn")
                sn
            },
            storedPasswordProvider = {
                // Read the device password stored by CmdPair after pairing
                val pwd = preferences.get(EquilStringKey.Password)
                if (pwd.isNotEmpty()) pwd else null
            }
        )
        return EquilEmulation(pumpSide, aapsLogger)
    }

    @Provides
    @SingleIn(AppScope::class)
    fun provideEquilBleTransport(emulation: EquilEmulation, equilBleTransportImpl: EquilBleTransportImpl, aapsLogger: AAPSLogger): EquilBleTransport =
        emulation.pumpSide?.let { EquilEmulatorBleTransport(it, aapsLogger) } ?: equilBleTransportImpl

    @Provides
    @SingleIn(AppScope::class)
    @EquilCentral
    fun provideCentral(emulation: EquilEmulation, phone: BleCentral): BleCentral = emulation.central ?: phone
}
