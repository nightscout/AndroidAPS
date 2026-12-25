package app.aaps.plugins.source.libre2.ports

import android.nfc.Tag
import app.aaps.plugins.source.libre2.Libre2Sensor
import app.aaps.plugins.source.libre2.ble.Libre2BleListener
import app.aaps.plugins.source.libre2.ble.Libre2ConnectionState
import app.aaps.plugins.source.libre2.nativelib.Libre2Result
import app.aaps.plugins.source.libre2.nfc.NfcScan
import kotlinx.coroutines.flow.StateFlow

/*
 * The three ports of the Libre 2 driver: the NFC scan, the Bluetooth link and the native decoding.
 *
 * `Libre2Manager` talks to the sensor only through them. The real ones are `Libre2Nfc`, `Libre2BleManager` and
 * `NativeLibre2Algorithm`. The emulator (`app.aaps.plugins.source.libre2.emulator`) gives all three, so the driver cannot tell
 * a test from a real sensor (`_docs/CGM_DRIVER_ACCEPTANCE.md`, D3).
 */

/** A sensor in the NFC field. */
interface Libre2Tag {

    /** The NFC uid of the sensor, 8 bytes. */
    val id: ByteArray
}

/** A tag that Android gave to the app. */
class AndroidLibre2Tag(val tag: Tag) : Libre2Tag {

    override val id: ByteArray get() = tag.id
}

/** Reads a sensor over NFC. All calls block, and must run off the main thread while the tag is in the field. */
interface Libre2SensorReader {

    /**
     * Reads the sensor. Activates it when it is new and [allowActivation] is true. Enables Bluetooth streaming when
     * [enableStreaming] is true and the sensor is not ended. A new sensor that may not be activated is only read, and
     * [NfcScan.needsActivation] is true.
     */
    fun scan(tag: Libre2Tag, enableStreaming: Boolean, allowActivation: Boolean, nowMillis: Long): NfcScan
}

/** The Bluetooth link to one sensor. */
interface Libre2Link {

    val state: StateFlow<Libre2ConnectionState>

    /** Last time a frame came in, 0 when none. */
    val lastFrameTime: StateFlow<Long>

    /** Starts (or starts again) the link to [sensor]. */
    fun connect(sensor: Libre2Sensor)

    /** Ends the link for good. A closed link does not call its listener any more. */
    fun close()
}

/** Makes a new link for each sensor. */
fun interface Libre2LinkFactory {

    fun create(listener: Libre2BleListener): Libre2Link
}

/**
 * The decoding of what the sensor sends: the FRAM of a scan, a frame of the stream, and the unlock of a gen 1 link.
 * Times are phone times in ms. The algorithm state is kept by the caller.
 */
interface Libre2Algorithm {

    /** False when the decoding cannot run on this phone, for example when the native library is missing. */
    val available: Boolean get() = true

    fun processScan(info: ByteArray, fram: ByteArray, state: ByteArray?, nowMillis: Long, knownStart: Int): Libre2Result?

    fun processStream(uid: ByteArray, info: ByteArray, frame: ByteArray, state: ByteArray?, nowMillis: Long, plaintext: Boolean): Libre2Result?

    /** Gen 1 only. [count] goes up by one for every Bluetooth connection. */
    fun streamingUnlockPayload(uid: ByteArray, info: ByteArray, enableCode: Int, count: Int): ByteArray?
}

/** Whether the phone's Bluetooth is on, for the screen. */
fun interface Libre2BluetoothState {

    fun isOn(): Boolean
}

/**
 * Whether a sensor held to the phone opens AAPS. Only while Libre 2 is the BG source: the system would else offer AAPS
 * for each NFC tag of this type, also to a user without a Libre sensor.
 */
fun interface Libre2NfcEntry {

    fun setEnabled(enabled: Boolean)
}
