package app.aaps.pump.omnipod.omnipod5.di

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.ExternalOptions
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.interfaces.pump.emulator.PumpEmulators
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.utils.toHex
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodType
import app.aaps.pump.omnipod.emulator.PodEmulator
import app.aaps.pump.omnipod.emulator.PodEmulatorPeripheral
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.O5Radio
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.central.O5CentralRadio
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.pair.O5RegistrationData
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.state.O5PodStateManager
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.util.P256KeyGenerator
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.Qualifier
import dev.zacsweers.metro.SingleIn

/**
 * The Bluetooth central the Omnipod 5 driver talks through: the phone's, or one with no radio that holds the emulated
 * pod when the `emulate_omnipod_5` option is on. Only this driver gets the emulated one; the other pumps keep the
 * phone's.
 */
@Qualifier
annotation class OmnipodO5Central

/**
 * The radio of the Omnipod 5 driver. It talks through Bluetooth version 2 ([BleCentral]). With the emulator on, only
 * the central is another one, so the driver cannot tell an emulated pod from a real one.
 */
@ContributesTo(AppScope::class)
@BindingContainer
object O5RadioBindings {

    /**
     * The pod itself lives in [PumpEmulators]: it is the same pod after a test restarts the app, as a real one would
     * be. A new pod has a new address, so the central then gets the device again under that address.
     */
    @Provides
    @SingleIn(AppScope::class)
    @OmnipodO5Central
    fun provideCentral(
        config: Config,
        aapsLogger: AAPSLogger,
        pumpEmulators: PumpEmulators,
        p256KeyGenerator: P256KeyGenerator,
        phone: BleCentral
    ): BleCentral {
        if (!config.isEnabled(ExternalOptions.EMULATE_OMNIPOD_5)) return phone
        aapsLogger.debug(LTag.PUMPEMULATOR, "Omnipod 5 emulator active - real Bluetooth is not used")
        return O5EmulatedPod.central(aapsLogger, config, pumpEmulators, p256KeyGenerator)
    }

    @Provides
    @SingleIn(AppScope::class)
    fun provideO5Radio(
        @OmnipodO5Central central: BleCentral,
        aapsLogger: AAPSLogger,
        config: Config,
        preferences: Preferences,
        podState: O5PodStateManager,
        p256KeyGenerator: P256KeyGenerator
    ): O5Radio = O5CentralRadio(central, aapsLogger, config, preferences, podState, p256KeyGenerator)
}

/** The emulated Omnipod 5 pod as the driver gets it: behind a central with no radio. */
object O5EmulatedPod {

    /**
     * A central whose one device is the emulated pod. It also puts in the controller credentials that the driver needs
     * for a pairing, see [installCredentials].
     */
    fun central(aapsLogger: AAPSLogger, config: Config, pumpEmulators: PumpEmulators, p256KeyGenerator: P256KeyGenerator): EmulatedBleCentral {
        installCredentials(p256KeyGenerator)
        val central = EmulatedBleCentral(aapsLogger)
        val emulator = pumpEmulators.getOrCreate(PodEmulator.KEY_OMNIPOD_5) { PodEmulator(aapsLogger, productId = PodEmulator.PRODUCT_ID_OMNIPOD_5) }
        lateinit var pod: PodEmulatorPeripheral
        pod = PodEmulatorPeripheral(emulator, aapsLogger, config, PodType.OMNIPOD_5) { old ->
            central.remove(old)
            central.add(pod)
        }
        central.add(pod)
        return central
    }

    /**
     * A pairing needs controller credentials, which a user imports from the vendor. The emulated pod checks none, so a
     * key pair made here stands for them, with a controller id no real controller has. They are kept in memory only,
     * are never stored and never leave the phone, and the vendor is never asked.
     */
    private fun installCredentials(p256KeyGenerator: P256KeyGenerator) {
        if (O5RegistrationData.contains(CONTROLLER_ID)) return
        val privateKey = p256KeyGenerator.generatePrivateKey()
        O5RegistrationData.install(
            O5RegistrationData(
                controllerId = CONTROLLER_ID,
                privateKeyHex = privateKey.toHex(),
                publicKeyHex = p256KeyGenerator.publicFromPrivate(privateKey).toHex(),
                // The emulated pod reads no certificate. Empty ones are valid input for the driver.
                intermediateCABase64 = "",
                tlsCertificateBase64 = ""
            ),
            O5RegistrationData.O5RegistrationSource.BUILT_IN
        )
    }

    /** Not the id of a real controller. The low two bits are zero, as the driver's pod ids are made from it. */
    private const val CONTROLLER_ID = 0x0E0E0E00L
}
