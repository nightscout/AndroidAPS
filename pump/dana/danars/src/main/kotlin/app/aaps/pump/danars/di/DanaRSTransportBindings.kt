package app.aaps.pump.danars.di

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.ExternalOptions
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.BleTransport
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.interfaces.pump.emulator.PumpEmulators
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.dana.keys.DanaStringNonKey
import app.aaps.pump.danars.emulator.DanaRsEmulatorPeripheral
import app.aaps.pump.danars.emulator.DanaRsPumpSide
import app.aaps.pump.danars.emulator.EmulatorBleTransport
import app.aaps.pump.danars.emulator.NotificationPumpDisplay
import app.aaps.pump.danars.emulator.PumpEmulator
import app.aaps.pump.danars.encryption.EncryptionType
import app.aaps.pump.danars.services.BleTransportImpl
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.Qualifier
import dev.zacsweers.metro.SingleIn

/**
 * The Bluetooth central the Dana RS driver talks through (version 2): the phone's, or an emulated one that holds the
 * emulated pump. Only this driver gets the emulated one; the other pumps keep the phone's.
 */
@Qualifier
annotation class DanaRSCentral

/**
 * The emulated Dana RS of this run, or none when the real one is used: the pump, and the version 2 central it is on.
 * Both Bluetooth fronts talk to the same pump and see the same bonds, as both versions see one bond store on a phone.
 */
class DanaRsEmulation(val pumpSide: DanaRsPumpSide?, aapsLogger: AAPSLogger) {

    val central: EmulatedBleCentral? = pumpSide?.let { EmulatedBleCentral(aapsLogger).also { central -> central.add(DanaRsEmulatorPeripheral(it), bonded = true) } }
}

/**
 * Picks the Dana RS transport: the in-tree emulator when one of the Dana RS emulator options is on,
 * otherwise the real BLE one. The option also picks the encryption the emulated pump uses.
 *
 * Lives in the driver rather than in the app's `withPumps` source set, where it used to be. It can,
 * because `:pump:dana:danars:emulator` sits on `:pump:dana:common` rather than on the driver, so the
 * driver is free to depend on the emulator without a cycle. The app now names no Dana RS type at all.
 */
@ContributesTo(AppScope::class)
@BindingContainer
object DanaRSTransportBindings {

    @Provides
    @SingleIn(AppScope::class)
    fun provideEmulation(
        config: Config,
        notificationManager: NotificationManager,
        aapsLogger: AAPSLogger,
        preferences: Preferences,
        pumpEmulators: PumpEmulators
    ): DanaRsEmulation {
        val encryptionType = when {
            config.isEnabled(ExternalOptions.EMULATE_DANA_RS_V1) -> EncryptionType.ENCRYPTION_DEFAULT
            config.isEnabled(ExternalOptions.EMULATE_DANA_RS_V3) -> EncryptionType.ENCRYPTION_RSv3
            config.isEnabled(ExternalOptions.EMULATE_DANA_BLE5)  -> EncryptionType.ENCRYPTION_BLE5
            else                                                 -> return DanaRsEmulation(null, aapsLogger)
        }
        aapsLogger.debug(LTag.PUMPEMULATOR, "Dana RS emulator active ($encryptionType) - real Bluetooth is not used")
        return DanaRsEmulation(
            DanaRsPumpSide(
                // The same pump after a test restarts the app: it runs on, as a real one would. The radio is new.
                emulator = pumpEmulators.getOrCreate(PumpEmulator.KEY) { PumpEmulator() },
                encryptionType = encryptionType,
                pumpDisplay = NotificationPumpDisplay(notificationManager),
                aapsLogger = aapsLogger,
                deviceNameProvider = {
                    var name = preferences.get(DanaStringNonKey.EmulatorDeviceName)
                    if (name.isEmpty()) {
                        name = "UHH${String.format("%05d", (0..99999).random())}TI"
                        preferences.put(DanaStringNonKey.EmulatorDeviceName, name)
                    }
                    name
                }
            ).also { it.pumpState.rejectTempBasal = config.isEnabled(ExternalOptions.EMULATE_DANA_RS_REJECT_TBR) },
            aapsLogger
        )
    }

    /** Version 1, which the connection still uses. */
    @Provides
    @SingleIn(AppScope::class)
    fun provideBleTransport(emulation: DanaRsEmulation, bleTransportImpl: BleTransportImpl): BleTransport =
        emulation.pumpSide?.let { EmulatorBleTransport(it, emulation.central?.bonding) } ?: bleTransportImpl

    /** Version 2: the pair wizard scans and bonds through it. The emulated pump is bonded, as it always was. */
    @Provides
    @SingleIn(AppScope::class)
    @DanaRSCentral
    fun provideCentral(emulation: DanaRsEmulation, phone: BleCentral): BleCentral = emulation.central ?: phone
}
