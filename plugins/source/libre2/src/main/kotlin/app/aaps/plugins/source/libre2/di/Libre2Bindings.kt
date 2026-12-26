package app.aaps.plugins.source.libre2.di

import android.bluetooth.BluetoothManager
import android.content.Context
import app.aaps.plugins.source.libre2.Libre2Log
import app.aaps.plugins.source.libre2.Libre2LogMarkers.SESSION
import app.aaps.plugins.source.libre2.alerts.Libre2AlertCatalogue
import app.aaps.plugins.source.libre2.ble.Libre2SensorLink
import app.aaps.plugins.source.libre2.ble.Libre2WakeAlarm
import app.aaps.plugins.source.libre2.emulator.EmulatedLibre2Algorithm
import app.aaps.plugins.source.libre2.emulator.EmulatedLibre2Reader
import app.aaps.plugins.source.libre2.emulator.Libre2Emulator
import app.aaps.plugins.source.libre2.decoding.Libre2Decoder
import app.aaps.plugins.source.libre2.nfc.Libre2Nfc
import app.aaps.plugins.source.libre2.ports.Libre2Algorithm
import app.aaps.plugins.source.libre2.ports.Libre2BluetoothState
import app.aaps.plugins.source.libre2.ports.Libre2LinkFactory
import app.aaps.plugins.source.libre2.ports.Libre2SensorReader
import app.aaps.plugins.source.libre2.recording.Libre2Recorder
import app.aaps.plugins.source.libre2.recording.RecordingLibre2Algorithm
import app.aaps.core.interfaces.alerts.AlertKindCatalogue
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.ExternalOptions
import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.emulator.PumpEmulators
import app.aaps.core.interfaces.utils.DateUtil
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import java.io.File

/**
 * The emulated Libre 2, when the `emulate_libre2` option file is there; null for a real sensor. It lives in
 * [PumpEmulators]: a driver reload in a test finds the same sensor.
 */
class Libre2EmulatorHost(val emulator: Libre2Emulator?)

/** The recorder of a real sensor's bytes (option file `record_libre2`), or null. Never with the emulator. */
class Libre2RecorderHost(val recorder: Libre2Recorder?)

/**
 * The ports of the Libre 2 driver: NFC, Bluetooth and the decoding of a real sensor, or the emulator when the
 * `emulate_libre2` option file is there (`_docs/CGM_DRIVER_ACCEPTANCE.md`, E). Also its alert kinds (A8).
 */
@ContributesTo(AppScope::class)
@BindingContainer
object Libre2Bindings {

    @Provides
    @SingleIn(AppScope::class)
    fun emulatorHost(config: Config, context: Context, emulators: PumpEmulators): Libre2EmulatorHost {
        if (!config.isEnabled(ExternalOptions.EMULATE_LIBRE2)) return Libre2EmulatorHost(null)
        val emulator = emulators.getOrCreate(Libre2Emulator.KEY) {
            Libre2Emulator(File(context.filesDir, Libre2Emulator.SAVE_FILE)).also { emulator ->
                // A new emulated sensor starts with an empty store. A saved one keeps it, so the driver still knows it.
                if (!emulator.restored) File(context.filesDir, EMULATED_STORE_DIR).deleteRecursively()
            }
        }
        Libre2Log.i("$SESSION: Libre 2 emulator active - no NFC, no real Bluetooth, no decoding of sensor bytes")
        return Libre2EmulatorHost(emulator)
    }

    /** The recorder of a real sensor's bytes, when the `record_libre2` option file is there; null otherwise. */
    @Provides
    @SingleIn(AppScope::class)
    fun recorderHost(config: Config, context: Context, emulatorHost: Libre2EmulatorHost): Libre2RecorderHost {
        if (emulatorHost.emulator != null || !config.isEnabled(ExternalOptions.RECORD_LIBRE2)) return Libre2RecorderHost(null)
        val file = File(context.filesDir, Libre2Recorder.FILE_NAME)
        Libre2Log.i("$SESSION: Libre 2 recording active, file=${file.name}")
        return Libre2RecorderHost(Libre2Recorder(file))
    }

    @Provides
    fun reader(host: Libre2EmulatorHost, recorderHost: Libre2RecorderHost): Libre2SensorReader =
        host.emulator?.let(::EmulatedLibre2Reader) ?: Libre2Nfc(recorderHost.recorder?.let { it::rawFram })

    /** Over the Bluetooth of the phone, or over the one of the emulator. The other drivers keep the one of the phone. */
    @Provides
    fun linkFactory(host: Libre2EmulatorHost, phone: BleCentral, context: Context, dateUtil: DateUtil): Libre2LinkFactory {
        val central = host.emulator?.central ?: phone
        return Libre2LinkFactory { listener -> Libre2SensorLink(central, listener, Libre2WakeAlarm(context.applicationContext), dateUtil::now) }
    }

    /**
     * An emulated sensor needs no radio: the emulator has a Bluetooth switch of its own, for the tests. A phone that does
     * not tell its state counts as on, as in the Dexcom G7 driver.
     */
    @Provides
    fun bluetoothState(host: Libre2EmulatorHost, context: Context): Libre2BluetoothState = Libre2BluetoothState {
        host.emulator?.bluetoothOn ?: (context.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled != false)
    }

    @Provides
    fun algorithm(host: Libre2EmulatorHost, recorderHost: Libre2RecorderHost): Libre2Algorithm {
        host.emulator?.let { return EmulatedLibre2Algorithm(it) }
        return recorderHost.recorder?.let { RecordingLibre2Algorithm(Libre2Decoder, it) } ?: Libre2Decoder
    }

    /** Its kinds of alert, for the alert settings (`_docs/ALARMS.md`, section 6). */
    @Provides
    @IntoSet
    fun alertKinds(catalogue: Libre2AlertCatalogue): AlertKindCatalogue = catalogue
}

/** The folder of the sensor store: an emulated sensor has its own, so a real sensor's keys stay as they are. */
internal fun libre2StoreDir(config: Config): String = if (config.isEnabled(ExternalOptions.EMULATE_LIBRE2)) EMULATED_STORE_DIR else STORE_DIR

private const val STORE_DIR = "libre2"
private const val EMULATED_STORE_DIR = "libre2-emulated"

/** What an instrumented test needs from the Libre 2 driver, read from the app's own graph (as `EquilAccessors`). */
@ContributesTo(AppScope::class)
interface Libre2Accessors {

    val libre2EmulatorHost: Libre2EmulatorHost
}
