package app.aaps.plugins.source.libre2.di

import androidx.lifecycle.ViewModel
import app.aaps.core.interfaces.alerts.AlertKindCatalogue
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.ExternalOptionCatalogue
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.emulator.PumpEmulators
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.plugins.source.libre2.Libre2Log
import app.aaps.plugins.source.libre2.Libre2LogMarkers.SESSION
import app.aaps.plugins.source.libre2.Libre2Options
import app.aaps.plugins.source.libre2.Libre2SensorStore
import app.aaps.plugins.source.libre2.Libre2SourcePlugin
import app.aaps.plugins.source.libre2.alerts.Libre2AlertCatalogue
import app.aaps.plugins.source.libre2.ble.Libre2LinkTimer
import app.aaps.plugins.source.libre2.ble.Libre2SensorLink
import app.aaps.plugins.source.libre2.compose.Libre2LogViewModel
import app.aaps.plugins.source.libre2.compose.Libre2ViewModel
import app.aaps.plugins.source.libre2.decoding.Libre2Decoder
import app.aaps.plugins.source.libre2.emulator.EmulatedLibre2Algorithm
import app.aaps.plugins.source.libre2.emulator.EmulatedLibre2Reader
import app.aaps.plugins.source.libre2.emulator.Libre2Emulator
import app.aaps.plugins.source.libre2.nfc.Libre2Nfc
import app.aaps.plugins.source.libre2.ports.Libre2Algorithm
import app.aaps.plugins.source.libre2.ports.Libre2BluetoothState
import app.aaps.plugins.source.libre2.ports.Libre2Files
import app.aaps.plugins.source.libre2.ports.Libre2LinkFactory
import app.aaps.plugins.source.libre2.ports.Libre2Phone
import app.aaps.plugins.source.libre2.ports.Libre2SensorReader
import app.aaps.plugins.source.libre2.recording.Libre2Recorder
import app.aaps.plugins.source.libre2.recording.RecordingLibre2Algorithm
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.IntoMap
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import dev.zacsweers.metro.IntKey as MetroIntKey

/**
 * The emulated Libre 2, when the `emulate_libre2` option file is there; null for a real sensor. It lives in
 * [PumpEmulators]: a driver reload in a test finds the same sensor.
 */
class Libre2EmulatorHost(val emulator: Libre2Emulator?)

/** The recorder of a real sensor's bytes (option file `record_libre2`), or null. Never with the emulator. */
class Libre2RecorderHost(val recorder: Libre2Recorder?)

/**
 * What makes the Libre 2 appear in the app: the BG source plugin, its alert kinds, its view models, and the parts of the
 * driver. These are the ones of a real sensor, or the emulator when the `emulate_libre2` option file is there
 * (`_docs/CGM_DRIVER_ACCEPTANCE.md`, E).
 *
 * It is not contributed by itself. A platform that can read the sensor includes it and gives [Libre2Phone],
 * [Libre2Files], `Libre2AppLog` and [Libre2LinkTimer]. Only Android does (`Libre2AndroidRegistration`). The other
 * platforms have no Libre 2 at all rather than one that cannot work.
 */
@BindingContainer
object Libre2Registration {

    @Provides
    @IntoSet
    fun options(): ExternalOptionCatalogue = ExternalOptionCatalogue { Libre2Options.entries }

    @Provides
    @IntoMap
    @MetroIntKey(560)
    fun plugin(plugin: Libre2SourcePlugin): PluginBase = plugin

    /** Its kinds of alert, for the alert settings (`_docs/ALARMS.md`, section 6). */
    @Provides
    @IntoSet
    fun alertKinds(catalogue: Libre2AlertCatalogue): AlertKindCatalogue = catalogue

    @Provides
    @IntoMap
    @ViewModelKey(Libre2ViewModel::class)
    fun viewModel(viewModel: Libre2ViewModel): ViewModel = viewModel

    @Provides
    @IntoMap
    @ViewModelKey(Libre2LogViewModel::class)
    fun logViewModel(viewModel: Libre2LogViewModel): ViewModel = viewModel

    @Provides
    @SingleIn(AppScope::class)
    fun emulatorHost(config: Config, files: Libre2Files, emulators: PumpEmulators): Libre2EmulatorHost {
        if (!config.isEnabled(Libre2Options.EMULATE_LIBRE2)) return Libre2EmulatorHost(null)
        val emulator = emulators.getOrCreate(Libre2Emulator.KEY) {
            Libre2Emulator(files).also { emulator ->
                // A new emulated sensor starts with an empty store. A saved one keeps it, so the driver still knows it.
                if (!emulator.restored) files.deleteFolder(Libre2SensorStore.EMULATED_FOLDER)
            }
        }
        Libre2Log.i("$SESSION: Libre 2 emulator active - no NFC, no real Bluetooth, no decoding of sensor bytes")
        return Libre2EmulatorHost(emulator)
    }

    /** The recorder of a real sensor's bytes, when the `record_libre2` option file is there; null otherwise. */
    @Provides
    @SingleIn(AppScope::class)
    fun recorderHost(config: Config, files: Libre2Files, emulatorHost: Libre2EmulatorHost): Libre2RecorderHost {
        if (emulatorHost.emulator != null || !config.isEnabled(Libre2Options.RECORD_LIBRE2)) return Libre2RecorderHost(null)
        Libre2Log.i("$SESSION: Libre 2 recording active, file=${Libre2Recorder.FILE_NAME}")
        return Libre2RecorderHost(Libre2Recorder(files))
    }

    @Provides
    fun reader(host: Libre2EmulatorHost, recorderHost: Libre2RecorderHost): Libre2SensorReader =
        host.emulator?.let(::EmulatedLibre2Reader) ?: Libre2Nfc(recorderHost.recorder?.let { it::rawFram })

    /**
     * Over the Bluetooth of the phone, or over the one of the emulator. The other drivers keep the one of the phone.
     * Each link gets a timer of its own.
     */
    @Provides
    fun linkFactory(host: Libre2EmulatorHost, phone: BleCentral, timer: () -> Libre2LinkTimer, dateUtil: DateUtil): Libre2LinkFactory {
        val central = host.emulator?.central ?: phone
        return Libre2LinkFactory { listener -> Libre2SensorLink(central, listener, timer(), dateUtil::now) }
    }

    /** An emulated sensor needs no radio: the emulator has a Bluetooth switch of its own, for the tests. */
    @Provides
    fun bluetoothState(host: Libre2EmulatorHost, phone: Libre2Phone): Libre2BluetoothState =
        Libre2BluetoothState { host.emulator?.bluetoothOn ?: phone.isBluetoothOn() }

    @Provides
    fun algorithm(host: Libre2EmulatorHost, recorderHost: Libre2RecorderHost): Libre2Algorithm {
        host.emulator?.let { return EmulatedLibre2Algorithm(it) }
        return recorderHost.recorder?.let { RecordingLibre2Algorithm(Libre2Decoder, it) } ?: Libre2Decoder
    }
}
