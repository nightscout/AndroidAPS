package app.aaps.plugins.source.libre2.ports

import app.aaps.plugins.source.libre2.Libre2Sensor
import app.aaps.plugins.source.libre2.ble.Libre2BleListener
import app.aaps.plugins.source.libre2.ble.Libre2ConnectionState
import app.aaps.plugins.source.libre2.decoding.Libre2Result
import app.aaps.plugins.source.libre2.nfc.NfcScan
import kotlinx.coroutines.flow.StateFlow

/*
 * The three ports of the Libre 2 driver: the NFC scan, the Bluetooth link and the decoding.
 *
 * `Libre2Manager` talks to the sensor only through them. The real ones are `Libre2Nfc`, `Libre2SensorLink` and
 * `Libre2Decoder`. The emulator (`app.aaps.plugins.source.libre2.emulator`) replaces the NFC scan and the decoding, and
 * the Bluetooth of the phone below `Libre2SensorLink`. So the driver cannot tell a test from a real sensor
 * (`_docs/CGM_DRIVER_ACCEPTANCE.md`, D3).
 */

/** A sensor in the NFC field. */
interface Libre2Tag {

    /** The NFC uid of the sensor, 8 bytes. */
    val id: ByteArray
}

/**
 * A tag that the phone gave to the app. This is the one part of a scan that is the phone's own: it opens the link and
 * carries the bytes. What is sent is decided in `Libre2Nfc`.
 */
interface Libre2NfcTag : Libre2Tag {

    /**
     * Opens the link to the tag for [block], and closes it after it, also after an error.
     *
     * @throws app.aaps.plugins.source.libre2.nfc.NfcFailure when the tag is of another kind than NFC-V (ISO 15693), or when
     *   the link cannot be opened
     */
    suspend fun <T> connected(block: suspend (Libre2NfcLink) -> T): T
}

/** The open link to a tag. */
fun interface Libre2NfcLink {

    /**
     * Sends [command] once. Gives the answer with its status byte, or null when none came.
     *
     * @throws app.aaps.plugins.source.libre2.nfc.NfcFailure.TagLost when the tag left the field
     */
    suspend fun send(command: ByteArray): ByteArray?
}

/** Reads a sensor over NFC. A call can block, so it must run off the main thread, while the tag is in the field. */
interface Libre2SensorReader {

    /**
     * Reads the sensor. Activates it when it is new and [allowActivation] is true. Enables Bluetooth streaming when
     * [enableStreaming] is true and the sensor is not ended. A new sensor that may not be activated is only read, and
     * [NfcScan.needsActivation] is true.
     */
    suspend fun scan(tag: Libre2Tag, enableStreaming: Boolean, allowActivation: Boolean, nowMillis: Long): NfcScan
}

/** The Bluetooth link to one sensor. */
interface Libre2Link {

    val state: StateFlow<Libre2ConnectionState>

    /** Last time a frame came in, 0 when none. */
    val lastFrameTime: StateFlow<Long>

    /** Starts (or starts again) the link to [sensor]. */
    fun connect(sensor: Libre2Sensor)

    /**
     * Ends the link for good, and returns when it is closed. A closed link does not call its listener any more. Call it
     * before a new link to the same sensor is made: two links at the same time disturb each other.
     */
    suspend fun close()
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

    fun processScan(info: ByteArray, fram: ByteArray, state: ByteArray?, nowMillis: Long, knownStart: Int): Libre2Result?

    fun processStream(uid: ByteArray, info: ByteArray, frame: ByteArray, state: ByteArray?, nowMillis: Long, plaintext: Boolean): Libre2Result?

    /** Gen 1 only. [count] goes up by one for every Bluetooth connection. */
    fun streamingUnlockPayload(uid: ByteArray, info: ByteArray, enableCode: Int, count: Int): ByteArray?
}

/** Whether the phone's Bluetooth is on, for the screen. */
fun interface Libre2BluetoothState {

    fun isOn(): Boolean
}
