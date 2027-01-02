package app.aaps.pump.omnipod.dash.di

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.interfaces.pump.emulator.PumpEmulators
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.omnipod.common.bledriver.comm.DashBleManager
import app.aaps.pump.omnipod.common.bledriver.comm.DashBleOperations
import app.aaps.pump.omnipod.common.bledriver.comm.central.CentralBleDeviceManager
import app.aaps.pump.omnipod.common.bledriver.comm.central.DashCentralConnectionFactory
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.device.BleDeviceManager
import app.aaps.pump.omnipod.common.bledriver.comm.interfaces.session.BleConnectionFactory
import app.aaps.pump.omnipod.common.bledriver.pod.state.OmnipodDashPodStateManager
import app.aaps.pump.omnipod.common.bledriver.pod.state.OmnipodDashPodStateManagerImpl
import app.aaps.pump.omnipod.common.keys.DashStringNonPreferenceKey
import app.aaps.pump.omnipod.dash.OmnipodDashOptions
import app.aaps.pump.omnipod.emulator.PodEmulator
import app.aaps.pump.omnipod.emulator.PodEmulatorPeripheral
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.Qualifier
import dev.zacsweers.metro.SingleIn

/**
 * The Bluetooth central the Dash driver talks through: the phone's, or one with no radio that holds the emulated pod
 * when the `emulate_omnipod_dash` option is on. Only this driver gets the emulated one; the other pumps keep the
 * phone's.
 */
@Qualifier
annotation class OmnipodDashCentral

/**
 * Dash BLE and pod state, owned by Metro from `:app`.
 * The state and connection providers are scoped because the driver and UI must share the same live pod state.
 *
 * The driver talks through Bluetooth version 2 ([BleCentral]). With the emulator on, only the central is another one,
 * so the driver cannot tell an emulated pod from a real one.
 */
@BindingContainer
object OmnipodDashBindings {

    @Provides
    @SingleIn(AppScope::class)
    fun provideOmnipodDashPodStateManager(
        logger: AAPSLogger,
        rxBus: RxBus,
        preferences: Preferences
    ): OmnipodDashPodStateManager = OmnipodDashPodStateManagerImpl(logger, rxBus, preferences)

    /**
     * The pod itself lives in [PumpEmulators]: it is the same pod after a test restarts the app, as a real one would
     * be. A new pod has a new address, so the central then gets the device again under that address.
     *
     * It is also in the preferences, so it is the same pod after an app start, as long as the driver knows it. See
     * [PodEmulator.savedOrNew].
     */
    @Provides
    @SingleIn(AppScope::class)
    @OmnipodDashCentral
    fun provideCentral(
        config: Config,
        aapsLogger: AAPSLogger,
        pumpEmulators: PumpEmulators,
        preferences: Preferences,
        podState: OmnipodDashPodStateManager,
        phone: BleCentral
    ): BleCentral {
        if (!config.isEnabled(OmnipodDashOptions.EMULATE_OMNIPOD_DASH)) return phone
        aapsLogger.debug(LTag.PUMPEMULATOR, "Omnipod Dash emulator active - real Bluetooth is not used")
        val central = EmulatedBleCentral(aapsLogger)
        val emulator = pumpEmulators.getOrCreate(PodEmulator.KEY) {
            PodEmulator.savedOrNew(preferences.getIfExists(DashStringNonPreferenceKey.EmulatedPod), podState.bluetoothAddress, aapsLogger) {
                preferences.put(DashStringNonPreferenceKey.EmulatedPod, it)
            }
        }
        lateinit var pod: PodEmulatorPeripheral
        pod = PodEmulatorPeripheral(emulator, aapsLogger, config) { old ->
            central.remove(old)
            central.add(pod)
        }
        central.add(pod)
        return central
    }

    @Provides
    @SingleIn(AppScope::class)
    fun provideBleDeviceManager(
        @OmnipodDashCentral central: BleCentral,
        aapsLogger: AAPSLogger
    ): BleDeviceManager = CentralBleDeviceManager(central, aapsLogger)

    @Provides
    @SingleIn(AppScope::class)
    fun provideBleConnectionFactory(
        @OmnipodDashCentral central: BleCentral,
        aapsLogger: AAPSLogger,
        config: Config,
        podState: OmnipodDashPodStateManager
    ): BleConnectionFactory = DashCentralConnectionFactory(central, aapsLogger, config, podState)

    @Provides
    @SingleIn(AppScope::class)
    fun provideDashBleOperations(
        aapsLogger: AAPSLogger,
        podState: OmnipodDashPodStateManager,
        config: Config,
        bleConnectionFactory: BleConnectionFactory,
        bleDeviceManager: BleDeviceManager
    ): DashBleOperations = DashBleManager(aapsLogger, podState, config, bleConnectionFactory, bleDeviceManager)
}
