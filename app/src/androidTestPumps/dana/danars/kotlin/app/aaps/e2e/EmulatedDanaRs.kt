package app.aaps.e2e

import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.pump.danars.di.DanaRSAccessors
import app.aaps.pump.danars.emulator.DanaRsEmulatorPeripheral

/** The emulated Dana RS behind the driver's Bluetooth central, or null when no Dana RS emulator option is on. */
val DanaRSAccessors.emulatedDanaRs: DanaRsEmulatorPeripheral?
    get() = (danaRSBleCentral as? EmulatedBleCentral)?.devices?.singleOrNull() as? DanaRsEmulatorPeripheral
