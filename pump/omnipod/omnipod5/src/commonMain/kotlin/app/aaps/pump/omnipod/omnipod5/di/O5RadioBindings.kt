package app.aaps.pump.omnipod.omnipod5.di

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.interfaces.pump.emulator.PumpEmulators
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodType
import app.aaps.pump.omnipod.emulator.PodEmulator
import app.aaps.pump.omnipod.emulator.PodEmulatorPeripheral
import app.aaps.pump.omnipod.omnipod5.Omnipod5Options
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.O5Radio
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.central.O5CentralRadio
import app.aaps.pump.omnipod.omnipod5.bledriver.comm.pair.O5RegistrationData
import app.aaps.pump.omnipod.omnipod5.bledriver.pod.state.O5PodStateManager
import app.aaps.pump.omnipod.omnipod5.keys.O5StringNonPreferenceKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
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
@BindingContainer
object O5RadioBindings {

    /**
     * The pod itself lives in [PumpEmulators]: it is the same pod after a test restarts the app, as a real one would
     * be. A new pod has a new address, so the central then gets the device again under that address.
     *
     * It is also in the preferences, so it is the same pod after an app start, as long as the driver knows it. See
     * [PodEmulator.savedOrNew].
     */
    @Provides
    @SingleIn(AppScope::class)
    @OmnipodO5Central
    fun provideCentral(
        config: Config,
        aapsLogger: AAPSLogger,
        pumpEmulators: PumpEmulators,
        preferences: Preferences,
        podState: O5PodStateManager,
        phone: BleCentral
    ): BleCentral {
        if (!config.isEnabled(Omnipod5Options.EMULATE_OMNIPOD_5)) return phone
        aapsLogger.debug(LTag.PUMPEMULATOR, "Omnipod 5 emulator active - real Bluetooth is not used")
        val emulator = pumpEmulators.getOrCreate(PodEmulator.KEY_OMNIPOD_5) {
            PodEmulator.savedOrNew(
                preferences.getIfExists(O5StringNonPreferenceKey.EmulatedPod), podState.bluetoothAddress, aapsLogger, PodEmulator.PRODUCT_ID_OMNIPOD_5
            ) {
                preferences.put(O5StringNonPreferenceKey.EmulatedPod, it)
            }
        }
        return O5EmulatedPod.central(aapsLogger, config, emulator)
    }

    @Provides
    @SingleIn(AppScope::class)
    fun provideO5Radio(
        @OmnipodO5Central central: BleCentral,
        aapsLogger: AAPSLogger,
        config: Config,
        podState: O5PodStateManager
    ): O5Radio = O5CentralRadio(central, aapsLogger, config, podState)
}

/** The emulated Omnipod 5 pod as the driver gets it: behind a central with no radio. */
object O5EmulatedPod {

    /**
     * A central whose one device is the emulated pod [emulator]. It also puts in the controller credentials that the driver needs
     * for a pairing, see [installCredentials].
     */
    fun central(aapsLogger: AAPSLogger, config: Config, emulator: PodEmulator): EmulatedBleCentral {
        installCredentials()
        val central = EmulatedBleCentral(aapsLogger)
        lateinit var pod: PodEmulatorPeripheral
        pod = PodEmulatorPeripheral(emulator, aapsLogger, config, PodType.OMNIPOD_5, { O5RegistrationData.get(it)?.publicKey }) { old ->
            central.remove(old)
            central.add(pod)
        }
        central.add(pod)
        return central
    }

    /**
     * A pairing needs controller credentials, which a user imports from the vendor. A made-up key pair stands for them, with
     * a controller id no real controller has. They are kept in memory only, are never stored and never leave the phone, and
     * the vendor is never asked.
     *
     * The key pair is always the same one. An emulated pod keeps the public key from its pairing, so a pod that lives on
     * after an app start still knows the signature of the driver.
     *
     * When the user imported other credentials, the driver picks one of them at random for a new pod. The emulated pod then
     * gets the public key of that one.
     */
    private fun installCredentials() {
        if (O5RegistrationData.contains(CONTROLLER_ID)) return
        O5RegistrationData.install(
            O5RegistrationData(
                controllerId = CONTROLLER_ID,
                privateKeyHex = CONTROLLER_PRIVATE_KEY,
                publicKeyHex = CONTROLLER_PUBLIC_KEY,
                // The emulated pod reads no certificate. Empty ones are valid input for the driver.
                intermediateCABase64 = "",
                tlsCertificateBase64 = ""
            ),
            O5RegistrationData.O5RegistrationSource.BUILT_IN
        )
    }

    /** Not the id of a real controller. The low two bits are zero, as the driver's pod ids are made from it. */
    private const val CONTROLLER_ID = 0x0E0E0E00L

    /** The number 1: a valid P-256 key that everybody can see is no secret. */
    private const val CONTROLLER_PRIVATE_KEY = "0000000000000000000000000000000000000000000000000000000000000001"

    /** The public key of the number 1 is the base point of the P-256 curve (X and Y). */
    private const val CONTROLLER_PUBLIC_KEY =
        "6b17d1f2e12c4247f8bce6e563a440f277037d812deb33a0f4a13945d898c296" +
            "4fe342e2fe1a7f9b8ee7eb4a7c0f9e162bce33576b315ececbb6406837bf51f5"
}
