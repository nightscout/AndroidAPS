package app.aaps.plugins.source.libre2.emulator

import app.aaps.plugins.source.libre2.Libre2Sensor
import app.aaps.plugins.source.libre2.ble.Libre2BleListener
import app.aaps.plugins.source.libre2.ble.Libre2ConnectionState
import app.aaps.plugins.source.libre2.decoding.Libre2Result
import app.aaps.plugins.source.libre2.decoding.SENSOR_EPOCH_SECONDS
import app.aaps.plugins.source.libre2.nfc.NfcFailure
import app.aaps.plugins.source.libre2.nfc.NfcScan
import app.aaps.plugins.source.libre2.nfc.StreamingInfo
import app.aaps.plugins.source.libre2.ports.Libre2Algorithm
import app.aaps.plugins.source.libre2.ports.Libre2Link
import app.aaps.plugins.source.libre2.ports.Libre2SensorReader
import app.aaps.plugins.source.libre2.ports.Libre2Tag
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The emulated sensor in the NFC field: the tag a test gives to the Libre 2 screen. */
class EmulatedLibre2Tag(override val id: ByteArray) : Libre2Tag

/**
 * The emulator's own format between its parts, in place of the encrypted FRAM, frames and unlock. It is not the format
 * of a real sensor: the driver passes these bytes on to [EmulatedLibre2Algorithm] without reading them, as it does
 * with real ones and `Libre2Decoder`.
 */
internal object EmulatedLibre2Format {

    private const val FRAM_BYTES = 344
    private const val FRAME_BYTES = 46
    private const val FRAM_MAGIC = 0x4d45324c // "L2EM"
    private const val FRAME_MAGIC = 0x4645324c // "L2EF"
    private const val UNLOCK_MAGIC = 0x5545324c // "L2EU"

    /** Patch info of a Libre 2 (EU) sensor: 9D 08 30 01. */
    val INFO = byteArrayOf(0x9d.toByte(), 0x08, 0x30, 0x01, 0x00, 0x00)

    fun fram(uid: ByteArray, minute: Int, state: Int): ByteArray {
        val bytes = ByteArray(FRAM_BYTES)
        // The real FRAM has the sensor state at byte 4, and NfcScan reads it there.
        bytes[4] = state.toByte()
        ByteBuffer.wrap(bytes, 8, 14).order(ByteOrder.LITTLE_ENDIAN).putInt(FRAM_MAGIC).put(uid).putShort(minute.toShort())
        return bytes
    }

    fun frame(uid: ByteArray, minute: Int): ByteArray {
        val bytes = ByteArray(FRAME_BYTES)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).putInt(FRAME_MAGIC).put(uid).putShort(minute.toShort())
        return bytes
    }

    fun unlock(enableCode: Int, count: Int): ByteArray =
        ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).putInt(UNLOCK_MAGIC).putInt(enableCode).putInt(count).array()

    /** The uid and the minute of a FRAM, or null when it is not one of the emulator's. */
    fun readFram(bytes: ByteArray): Pair<ByteArray, Int>? = read(bytes, 8, FRAM_MAGIC, FRAM_BYTES)

    fun readFrame(bytes: ByteArray): Pair<ByteArray, Int>? = read(bytes, 0, FRAME_MAGIC, FRAME_BYTES)

    /** The enable code and the count, or null. */
    fun readUnlock(bytes: ByteArray): Pair<Int, Int>? {
        if (bytes.size != 12) return null
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (buffer.int != UNLOCK_MAGIC) return null
        return buffer.int to buffer.int
    }

    private fun read(bytes: ByteArray, offset: Int, magic: Int, size: Int): Pair<ByteArray, Int>? {
        if (bytes.size != size) return null
        val buffer = ByteBuffer.wrap(bytes, offset, 14).order(ByteOrder.LITTLE_ENDIAN)
        if (buffer.int != magic) return null
        val uid = ByteArray(8).also { buffer.get(it) }
        return uid to (buffer.short.toInt() and 0xffff)
    }
}

/** The NFC reader of the emulator: a scan of the emulated sensor, if [Libre2Tag.id] is its uid. */
class EmulatedLibre2Reader(private val emulator: Libre2Emulator) : Libre2SensorReader {

    override fun scan(tag: Libre2Tag, enableStreaming: Boolean, allowActivation: Boolean, nowMillis: Long): NfcScan {
        val answer = emulator.scan(tag.id, enableStreaming, allowActivation) ?: throw NfcFailure.NotLibre()
        return NfcScan(
            uid = answer.uid,
            info = EmulatedLibre2Format.INFO,
            generation = 1,
            family = Libre2Emulator.FAMILY,
            activationCommand = 0xA1,
            warmupMinutes = Libre2Emulator.WARMUP_MINUTES,
            wearMinutes = Libre2Emulator.WEAR_MINUTES,
            fram = EmulatedLibre2Format.fram(answer.uid, answer.minute, answer.state),
            activated = answer.activated,
            needsActivation = answer.needsActivation,
            streaming = answer.enableCode?.let { StreamingInfo(answer.address, it, null) }
        )
    }
}

/** The decoding of the emulator's format: what `Libre2Decoder` does for a real sensor. */
class EmulatedLibre2Algorithm(private val emulator: Libre2Emulator) : Libre2Algorithm {

    override fun processScan(info: ByteArray, fram: ByteArray, state: ByteArray?, nowMillis: Long, knownStart: Int): Libre2Result? {
        val (uid, minute) = EmulatedLibre2Format.readFram(fram) ?: return null
        val sensor = emulator.sensorFor(uid) ?: return null
        return result(sensor, minute, Libre2Emulator.historyOfScan(minute))
    }

    override fun processStream(uid: ByteArray, info: ByteArray, frame: ByteArray, state: ByteArray?, nowMillis: Long, plaintext: Boolean): Libre2Result? {
        val (frameUid, minute) = EmulatedLibre2Format.readFrame(frame) ?: return null
        if (!frameUid.contentEquals(uid)) return null
        val sensor = emulator.sensorFor(uid) ?: return null
        return result(sensor, minute, Libre2Emulator.historyOfFrame(minute))
    }

    override fun streamingUnlockPayload(uid: ByteArray, info: ByteArray, enableCode: Int, count: Int): ByteArray =
        EmulatedLibre2Format.unlock(enableCode, count)

    private fun result(sensor: Libre2Emulator.Sensor, minute: Int, history: List<Int>): Libre2Result {
        val value = emulator.valueAt(sensor, minute)
        return Libre2Result(
            status = 0,
            start = sensor.startMs / 1000 - SENSOR_EPOCH_SECONDS,
            minute = minute,
            glucose = value ?: 0,
            quality = if (value == null) BAD else 0,
            rateHundredths = 0,
            rateQuality = 1,
            trend = if (value == null) 0 else 3,
            history = history.map { m ->
                val v = emulator.valueAt(sensor, m)
                Libre2Result.HistoryPoint(m, if (v == null) BAD else 0, v ?: 0)
            },
            state = STATE
        )
    }

    private companion object {

        const val BAD = 0x8000
        val STATE = byteArrayOf(1)
    }
}

/**
 * The Bluetooth link of the emulator: it stands in for `Libre2BleManager` and the sensor together. It connects while
 * the sensor is in range, unlocks with the count the driver gives, and passes each minute's frame on. A sensor that
 * refuses the unlock twice is reported as a lost pairing, as `Libre2BleManager` does.
 */
class EmulatedLibre2Link(private val emulator: Libre2Emulator, private val listener: Libre2BleListener) : Libre2Link {

    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private var job: Job? = null

    private val _state = MutableStateFlow(Libre2ConnectionState.IDLE)
    override val state: StateFlow<Libre2ConnectionState> = _state.asStateFlow()

    private val _lastFrameTime = MutableStateFlow(0L)
    override val lastFrameTime: StateFlow<Long> = _lastFrameTime.asStateFlow()

    @Volatile private var closed = false

    @Synchronized
    override fun connect(sensor: Libre2Sensor) {
        if (closed) return
        job?.cancel()
        job = scope.launch { run(sensor) }
    }

    @Synchronized
    override fun close() {
        closed = true
        scope.cancel()
        _state.value = Libre2ConnectionState.IDLE
    }

    private suspend fun run(sensor: Libre2Sensor) {
        var refused = 0
        var lastMinute = -1
        while (scope.isActive) {
            _state.value = Libre2ConnectionState.SCANNING
            while (!emulator.reachable(sensor.uid)) {
                // With Bluetooth off the real link does not scan. It waits and tries again.
                _state.value = if (emulator.bluetoothOn) Libre2ConnectionState.SCANNING else Libre2ConnectionState.WAITING
                delay(POLL_MS)
            }
            _state.value = Libre2ConnectionState.AUTHENTICATING
            val unlock = listener.gen1UnlockPayload(sensor)?.let(EmulatedLibre2Format::readUnlock)
            if (unlock == null || !emulator.unlock(sensor.uid, unlock.first, unlock.second)) {
                if (++refused >= REFUSALS_FOR_LOST_PAIRING) {
                    _state.value = Libre2ConnectionState.IDLE
                    if (!closed) listener.onPairingLost(this, sensor)
                    return
                }
                _state.value = Libre2ConnectionState.WAITING
                delay(RECONNECT_MS)
                continue
            }
            refused = 0
            _state.value = Libre2ConnectionState.STREAMING
            while (scope.isActive && emulator.reachable(sensor.uid)) {
                if (emulator.linkBroken()) break
                val frame = emulator.nextFrame(sensor.uid, lastMinute)
                if (frame != null) {
                    lastMinute = frame.minute
                    frame.bytes?.let { bytes ->
                        _lastFrameTime.value = emulator.now()
                        if (!closed) listener.onFrame(sensor, bytes, plaintext = false)
                    }
                }
                delay(POLL_MS)
            }
            _state.value = Libre2ConnectionState.WAITING
            delay(RECONNECT_MS)
        }
    }

    private companion object {

        const val POLL_MS = 500L
        const val RECONNECT_MS = 5_000L
        const val REFUSALS_FOR_LOST_PAIRING = 2
    }
}
