package app.aaps.pump.danars.di

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.ExternalOptionCatalogue
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.interfaces.pump.emulator.PumpEmulators
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.dana.keys.DanaStringNonKey
import app.aaps.pump.danars.DanaRSOptions
import app.aaps.pump.danars.emulator.DanaRsEmulatorPeripheral
import app.aaps.pump.danars.emulator.DanaRsPumpSide
import app.aaps.pump.danars.emulator.NotificationPumpDisplay
import app.aaps.pump.danars.emulator.PumpEmulator
import app.aaps.pump.danars.encryption.EncryptionType
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.Qualifier
import dev.zacsweers.metro.SingleIn

/**
 * The Bluetooth central the Dana RS driver talks through (version 2): the phone's, or an emulated one that holds the
 * emulated pump. Only this driver gets the emulated one; the other pumps keep the phone's.
 */
@Qualifier
annotation class DanaRSCentral

/** The emulated Dana RS of this run, or none when the real one is used: the pump, and the emulated central it is on. */
class DanaRsEmulation(val pumpSide: DanaRsPumpSide?, aapsLogger: AAPSLogger) {

    /** The emulated pump is bonded, as it always was. */
    val central: EmulatedBleCentral? = pumpSide?.let { EmulatedBleCentral(aapsLogger).also { central -> central.add(DanaRsEmulatorPeripheral(it), bonded = true) } }
}

/**
 * Picks the Dana RS Bluetooth central: one that holds the in-tree emulator when one of the Dana RS emulator options is
 * on, otherwise the phone's. The option also picks the encryption the emulated pump uses.
 *
 * Lives in the driver rather than in the app's `withPumps` source set, where it used to be. It can,
 * because `:pump:dana:danars:emulator` sits on `:pump:dana:common` rather than on the driver, so the
 * driver is free to depend on the emulator without a cycle. The app now names no Dana RS type at all.
 */
@BindingContainer
object DanaRSTransportBindings {

    @Provides
    @IntoSet
    fun options(): ExternalOptionCatalogue = ExternalOptionCatalogue { DanaRSOptions.entries }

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
            config.isEnabled(DanaRSOptions.EMULATE_DANA_RS_V1) -> EncryptionType.ENCRYPTION_DEFAULT
            config.isEnabled(DanaRSOptions.EMULATE_DANA_RS_V3) -> EncryptionType.ENCRYPTION_RSv3
            config.isEnabled(DanaRSOptions.EMULATE_DANA_BLE5)  -> EncryptionType.ENCRYPTION_BLE5
            else                                               -> return DanaRsEmulation(null, aapsLogger)
        }
        aapsLogger.debug(LTag.PUMPEMULATOR, "Dana RS emulator active ($encryptionType) - real Bluetooth is not used")
        return DanaRsEmulation(
            DanaRsPumpSide(
                // The same pump after a test restarts the app: it runs on, as a real one would. The radio is new.
                emulator = pumpEmulators.getOrCreate(PumpEmulator.KEY) { PumpEmulator(aapsLogger = aapsLogger) },
                // It keeps its name too, as a real pump: the one a scan gave it, until a scan names it anew. The
                // driver checks the pump with the name it was paired with, so a pump that forgot it never answers.
                deviceName = preferences.get(DanaStringNonKey.EmulatorDeviceName).ifEmpty { DanaRsPumpSide.DEFAULT_NAME },
                encryptionType = encryptionType,
                pumpDisplay = NotificationPumpDisplay(notificationManager),
                aapsLogger = aapsLogger,
                deviceNameProvider = {
                    var name = preferences.get(DanaStringNonKey.EmulatorDeviceName)
                    if (name.isEmpty()) {
                        name = "UHH${(0..99999).random().toString().padStart(5, '0')}TI"
                        preferences.put(DanaStringNonKey.EmulatorDeviceName, name)
                    }
                    name
                },
                forgetDeviceName = { preferences.remove(DanaStringNonKey.EmulatorDeviceName) }
            ).also { it.pumpState.rejectTempBasal = config.isEnabled(DanaRSOptions.EMULATE_DANA_RS_REJECT_TBR) },
            aapsLogger
        )
    }

    @Provides
    @SingleIn(AppScope::class)
    @DanaRSCentral
    fun provideCentral(emulation: DanaRsEmulation, phone: BleCentral): BleCentral = emulation.central ?: phone
}
