package app.aaps.pump.equil.di

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.ExternalOptions
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.emulator.PumpEmulators
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.equil.ble.EquilBleTransport
import app.aaps.pump.equil.ble.EquilBleTransportImpl
import app.aaps.pump.equil.emulator.EquilEmulatorBleTransport
import app.aaps.pump.equil.emulator.EquilPumpEmulator
import app.aaps.pump.equil.emulator.EquilPumpSide
import app.aaps.pump.equil.keys.EquilStringKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

/**
 * Picks the Equil transport: the in-tree emulator when that option is on, otherwise the real BLE one.
 * `EquilBleTransportImpl` carries `@SingleIn(AppScope::class)` but no `@ContributesBinding` - the
 * binding for `EquilBleTransport` has to be this function, or the emulator branch would be bypassed.
 *
 * Lives in the driver rather than in the app's `withPumps` source set, where it used to be. It can,
 * because `:pump:equil:emulator` sits on `:pump:equil:protocol` rather than on the driver, so the
 * driver is free to depend on the emulator without a cycle. The app now names no Equil type at all.
 */
@ContributesTo(AppScope::class)
@BindingContainer
object EquilTransportBindings {

    @Provides
    @SingleIn(AppScope::class)
    fun provideEquilBleTransport(
        config: Config,
        equilBleTransportImpl: EquilBleTransportImpl,
        aapsLogger: AAPSLogger,
        preferences: Preferences,
        pumpEmulators: PumpEmulators
    ): EquilBleTransport {
        return if (config.isEnabled(ExternalOptions.EMULATE_EQUIL)) {
            // The same pod after a test restarts the app: it runs on, as a real one would. The radio is new.
            val pumpEmulator = pumpEmulators.getOrCreate(EquilPumpEmulator.KEY) { EquilPumpEmulator(aapsLogger = aapsLogger) }
            val pumpSide = EquilPumpSide(
                emulator = pumpEmulator,
                aapsLogger = aapsLogger,
                serialNumberProvider = {
                    val sn = "A${String.format("%05d", (0..99999).random())}"
                    preferences.put(EquilStringKey.EmulatorDeviceName, "Equil - $sn")
                    aapsLogger.debug(LTag.PUMPCOMM, "Equil emulator scan with serial: $sn")
                    sn
                },
                storedPasswordProvider = {
                    // Read the device password stored by CmdPair after pairing
                    val pwd = preferences.get(EquilStringKey.Password)
                    if (pwd.isNotEmpty()) pwd else null
                }
            )
            EquilEmulatorBleTransport(pumpSide, aapsLogger)
        } else {
            equilBleTransportImpl
        }
    }
}
