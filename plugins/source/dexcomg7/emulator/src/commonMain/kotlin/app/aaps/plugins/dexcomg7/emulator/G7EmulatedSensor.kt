package app.aaps.plugins.dexcomg7.emulator

import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.concurrent.withLock
import app.aaps.core.interfaces.pump.ble.Advertisement
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.source.emulator.EmulatedCgmRequest
import app.aaps.plugins.dexcomg7.driver.identity.G7AdvSlot
import app.aaps.plugins.dexcomg7.driver.parse.G7CalibrationState
import app.aaps.plugins.dexcomg7.driver.scan.G7CentralScanner
import app.aaps.plugins.dexcomg7.emulator.G7SensorMessages.bytes
import app.aaps.plugins.dexcomg7.emulator.G7SensorMessages.u16
import kotlin.io.encoding.Base64
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * One emulated Dexcom G7 / ONE+: its age, its readings, the phones it knows and when it advertises. The messages of a
 * connection are in [G7SensorLink].
 *
 * Every time here is the phone's time. What is not marked `UNVERIFIED` copies something seen on a real sensor, with the
 * source next to it.
 *
 * @param lock guards every sensor of the room. The sensor in use and the pre-soak are read from two threads.
 * @param onChanged saves the sensors
 */
class G7EmulatedSensor internal constructor(
    saved: SavedG7Sensor,
    private val clock: G7EmulatorClock,
    private val lock: AapsLock,
    private val onChanged: () -> Unit,
) {

    internal var saved: SavedG7Sensor = saved
        private set

    /** The link that is up, or the last one. */
    private var link: G7SensorLink? = null

    /** The last reading a phone has asked for. The sensor is silent until the next one. */
    private var servedReadingMs = 0L

    /** When the last link ended, for the "phone slot in use" mark of the advertisement. */
    private var lastLinkEndMs = 0L

    val kind: G7SensorKind = saved.kind

    /** The four digits printed on the applicator. */
    val code: String = (saved.kind.codeBase + saved.number).toString()

    /** What the sensor advertises. It ends with the [code], to read it from the list of sensors. A real name does not. */
    val name: String = "DX02$code"

    /** Made up. The last two bytes are the kind and the number. */
    val address: String = "E5:00:00:00:${hexByte(saved.kind.ordinal + 1)}:${hexByte(saved.number)}"

    /** The serial number of the applicator. Made up. */
    val serial: String = "EMULATED${saved.kind.letter}${saved.number}"

    /**
     * What the camera reads from the code printed on its applicator, in the GS1 form of a real one: the product number
     * (01), the [serial] (21, up to the separator) and the [code] (240).
     */
    val applicatorCode: String = "01${PRODUCT_NUMBER}21$serial${GS}240$code"

    /** A phone has paired with it. */
    val paired: Boolean get() = lock.withLock { saved.insertedAtMs > 0L }

    /** When it was applied, or 0 before the first pairing. */
    val insertedAtMs: Long get() = lock.withLock { saved.insertedAtMs }

    /** The calibrations it took, in mg/dL, oldest first. */
    val calibrations: List<Int> get() = lock.withLock { saved.calibrations.map { it.glucoseMgdl } }

    /** False takes the sensor away from the phone: no advertisement, and a link that is up is lost. */
    var inRange: Boolean = true
        get() = lock.withLock { field }
        set(value) = lock.withLock { field = value }

    /** True makes the sensor refuse every calibration. */
    var refusesCalibrations: Boolean = false
        get() = lock.withLock { field }
        set(value) = lock.withLock { field = value }

    /** True makes the sensor give no answer to 0x52, so the driver keeps a default. UNVERIFIED: no real sensor seen to do it. */
    internal var ignoresSensorInfo: Boolean = false
        get() = lock.withLock { field }
        set(value) = lock.withLock { field = value }

    /** The state the sensor reports in place of its own, with no value. Null when nothing is wrong with it. */
    internal var problem: G7CalibrationState? = null
        get() = lock.withLock { field }
        set(value) = lock.withLock { field = value }

    /** At the first pairing the last reading is this old. */
    internal var ageOfLastReadingMs: Long = 0L
        get() = lock.withLock { field }
        set(value) = lock.withLock { field = value }

    /** When a phone paired with it the last time, or 0. */
    internal val pairedAtMs: Long get() = lock.withLock { saved.pairedAtMs }

    /** How many links it has had, and how many times a phone has paired, since the app started. */
    internal var links: Int = 0
        get() = lock.withLock { field }
        private set
    internal var pairings: Int = 0
        get() = lock.withLock { field }
        private set

    /** Every reading the sensor gives out, oldest first. */
    internal val readings: List<Reading> get() = lock.withLock { history(fromAgeSeconds = 0, toAgeSeconds = kind.sessionSeconds) }

    /** The readings from now on have this value, or the sensor's own again for null. */
    internal fun setGlucose(mgdl: Int?) = lock.withLock { change { it.copy(glucose = mgdl?.let { value -> SavedG7Glucose(value, clock.nowMs()) }) } }

    /** What goes wrong with an answer of the sensor. */
    internal enum class Fault { ANSWER_LOST, LINK_LOST }

    private val faults = mutableListOf<Pair<EmulatedCgmRequest, Fault>>()

    /** [fault] hits the answer to the next [request], once. */
    internal fun failNext(request: EmulatedCgmRequest, fault: Fault) = lock.withLock { faults += request to fault }

    /**
     * Takes a reading now and not at the next five minutes, then one every five minutes from here on. For a test that
     * cannot wait. The readings before it keep their times.
     */
    fun readNow() = lock.withLock { change { it.copy(readingsFromMs = it.readingsFromMs + clock.nowMs()) } }

    /**
     * The sensor loses the keys and the bond of every phone, and the phone does not know it. This is the stale bond of
     * the field logs in the driver's `G7BondRepair`: the link works again only after the phone's bond is removed.
     *
     * UNVERIFIED that a sensor which forgot the phone also gives it any slot again: not seen on a real sensor.
     */
    fun forgetPhone() = lock.withLock { change { it.copy(keys = emptyMap(), bonded = false, phoneSlot = null) } }

    // ---------------- what the radio asks. Called with the lock held ----------------

    /** The advertisement the phone can hear now, or null. */
    internal fun advertisement(): Advertisement? {
        if (!advertises()) return null
        val phoneSlotHeld = lastLinkEndMs > 0L && clock.nowMs() - lastLinkEndMs < SLOT_MARK_MS
        val serialCrc = checkNotNull(G7AdvSlot.expectedSerialCrc16(serial))
        return Advertisement(
            device = DeviceId(address),
            name = name,
            rssi = -60 - 5 * kind.ordinal,
            serviceUuids = listOf(G7CentralScanner.ADVERTISED),
            manufacturerData = mapOf(G7AdvSlot.DEXCOM_COMPANY_ID to u16(serialCrc) + bytes(if (phoneSlotHeld) G7AdvSlot.PHONE_SLOT_MASK else 0)),
            serviceData = emptyMap(),
        )
    }

    /**
     * Measured on a Galaxy Watch 5 (see `TIMED_CONNECT_LEAD_MS` in the driver's `G7BleSession`): a sensor in use starts
     * to advertise about 2 s after its reading time, and advertises for about 20 s. After a phone has taken the reading
     * it is silent until the next one.
     *
     * UNVERIFIED: a sensor no phone has paired with advertises all the time.
     */
    private fun advertises(): Boolean {
        if (!inRange || link?.isUp() == true) return false
        if (saved.insertedAtMs == 0L) return true
        val reading = lastReadingMs() ?: return false
        return reading != servedReadingMs && clock.nowMs() - reading in ADVERTISES_AFTER_MS..ADVERTISES_UNTIL_MS
    }

    /** A new link, or null when the sensor does not advertise now. */
    internal fun connect(phone: G7LinkPhone): G7SensorLink? {
        if (!advertises()) return null
        links++
        return G7SensorLink(this, clock, phone).also { link = it }
    }

    /** What goes wrong with the answer to this [request], or null. Each fault is used once. */
    internal fun takeFault(request: EmulatedCgmRequest): Fault? =
        faults.firstOrNull { it.first == request }?.also { faults -= it }?.second

    /** @param servedReadingMs the reading the phone asked for on this link, or null */
    internal fun linkEnded(servedReadingMs: Long?) {
        lastLinkEndMs = clock.nowMs()
        servedReadingMs?.let { this.servedReadingMs = it }
    }

    internal fun keyFor(slot: Int): ByteArray? = saved.keys[slot]?.let { Base64.decode(it) }

    /**
     * True when this phone asks for another display slot than the one it paired in first.
     *
     * Seen on 2026-12-18 on four expired G7 sensors and one Pixel 10a: once a phone has used a sensor in one slot, the
     * sensor gives that phone no other slot. Phone (2) after Medical (1) and Medical after Phone were both refused,
     * and the first slot was still accepted after that. The phone's Bluetooth bond does not matter: a sensor still
     * refused after the bond was removed on the phone.
     *
     * Not copied: Receiver (4) after Medical was accepted once (one sensor). AAPS does not ask for Receiver.
     */
    internal fun refusesSlot(slot: Int): Boolean = saved.phoneSlot?.let { it != slot } ?: false

    /** A phone has logged in. With a new key it has paired: the sensor keeps the key, and the first one fixes its age. */
    internal fun keepKey(slot: Int, key: ByteArray) {
        if (keyFor(slot)?.contentEquals(key) == true) return
        pairings++
        change {
            val insertedAt = if (it.insertedAtMs > 0L) it.insertedAtMs
            else clock.nowMs() - it.kind.ageAtPairing.inWholeMilliseconds - ageOfLastReadingMs
            it.copy(
                insertedAtMs = insertedAt,
                readingsFromMs = it.readingsFromMs.ifEmpty { listOf(insertedAt) },
                keys = it.keys + (slot to Base64.encode(key)),
                phoneSlot = it.phoneSlot ?: slot,
                pairedAtMs = clock.nowMs(),
            )
        }
    }

    /**
     * What the sensor says about the bond at the end of a login. It goes by the phone's side: in the field logs of the
     * driver's `G7BondRepair` it said "bonded" while its own side was gone, and "not bonded" after the phone had removed
     * the bond.
     */
    internal val saysBonded: Boolean get() = saved.bondedOnPhone

    /** The bond is there on both sides. */
    internal val bonded: Boolean get() = saved.bonded && saved.bondedOnPhone

    internal fun bond() = change { it.copy(bonded = true, bondedOnPhone = true) }

    internal fun removePhoneBond() {
        if (saved.bondedOnPhone) change { it.copy(bondedOnPhone = false) }
    }

    // ---------------- readings. Called with the lock held ----------------

    /** @param trendTenths mg/dL per minute, times ten */
    internal class Reading(val atMs: Long, val sequence: Int, val glucoseMgdl: Int, val trendTenths: Int)

    internal enum class Phase { WARMING, RUNNING, EXPIRED }

    internal fun ageSeconds(atMs: Long = clock.nowMs()): Int = ((atMs - saved.insertedAtMs) / 1000L).toInt()

    internal val phase: Phase
        get() = when (ageSeconds()) {
            in 0 until kind.warmupSeconds  -> Phase.WARMING
            in 0 until kind.sessionSeconds -> Phase.RUNNING
            else                       -> Phase.EXPIRED
        }

    /** The session ended so long ago that the user has taken the sensor off. */
    internal val removed: Boolean
        get() = kind != G7SensorKind.EXPIRED && saved.insertedAtMs > 0L && ageSeconds() > kind.sessionSeconds + REMOVED_AFTER_SECONDS

    /** The newest reading, also one of the warm-up, which the sensor does not give out. */
    internal fun lastReading(): Reading? = lastReadingMs()?.let { readingAt(it, sequence = readingTimes().size) }

    /** The readings the sensor can give out between two of its ages, oldest first. */
    internal fun history(fromAgeSeconds: Int, toAgeSeconds: Int): List<Reading> =
        readingTimes().mapIndexedNotNull { index, time ->
            val age = ageSeconds(time)
            if (age in fromAgeSeconds..toAgeSeconds && age in kind.warmupSeconds until kind.sessionSeconds) readingAt(time, index + 1) else null
        }

    /** The scan asks for this many times a second, so it does not build the list of [readingTimes]. */
    private fun lastReadingMs(): Long? {
        val now = clock.nowMs()
        val start = saved.readingsFromMs.lastOrNull { it <= now } ?: return null
        return now - (now - start) % READING_INTERVAL_MS
    }

    /** Every reading up to now, oldest first. */
    private fun readingTimes(): List<Long> {
        val starts = saved.readingsFromMs
        return starts.flatMapIndexed { index, start ->
            val end = minOf(starts.getOrNull(index + 1)?.minus(1L) ?: Long.MAX_VALUE, clock.nowMs())
            (start..end step READING_INTERVAL_MS).toList()
        }
    }

    private fun readingAt(timeMs: Long, sequence: Int): Reading {
        val change = glucoseAt(timeMs) - glucoseAt(timeMs - READING_INTERVAL_MS)
        return Reading(
            atMs = timeMs,
            sequence = sequence,
            glucoseMgdl = glucoseAt(timeMs).roundToInt().coerceIn(MIN_GLUCOSE, MAX_GLUCOSE),
            trendTenths = (change * 10 / READING_INTERVAL_MINUTES).roundToInt().coerceIn(-MAX_TREND_TENTHS, MAX_TREND_TENTHS),
        )
    }

    /** A slow wave, the same for every sensor: they are on the same body. Each sensor is a few mg/dL off in its own way. */
    private fun glucoseAt(timeMs: Long): Double =
        saved.glucose?.takeIf { it.fromMs <= timeMs }?.mgdl?.toDouble()
            ?: (120 + 40 * sin(2 * PI * timeMs / WAVE_PERIOD_MS) + (saved.number * 3 + kind.ordinal) % 7 - 3 + calibrationOffsetAt(timeMs))

    // ---------------- calibration. Called with the lock held ----------------

    private fun calibrationOffsetAt(timeMs: Long): Int = saved.calibrations.lastOrNull { it.takenMs <= timeMs }?.offsetMgdl ?: 0

    internal val lastCalibration: SavedG7Calibration? get() = saved.calibrations.lastOrNull()

    /**
     * UNVERIFIED: how a sensor works a calibration in is not known. Here the readings after it are moved by the
     * difference. Those the sensor has given out stay as they are.
     *
     * @return false when the sensor refuses it
     */
    internal fun calibrate(glucoseMgdl: Int, atAgeSeconds: Int): Boolean {
        if (refusesCalibrations || phase != Phase.RUNNING) return false
        val atMs = saved.insertedAtMs + atAgeSeconds * 1000L
        val offset = calibrationOffsetAt(atMs) + glucoseMgdl - glucoseAt(atMs).roundToInt()
        change { it.copy(calibrations = it.calibrations + SavedG7Calibration(glucoseMgdl, atMs, clock.nowMs(), offset)) }
        return true
    }

    private fun change(edit: (SavedG7Sensor) -> SavedG7Sensor) {
        saved = edit(saved)
        onChanged()
    }

    internal companion object {

        /** Made up, 14 digits as a real one. */
        private const val PRODUCT_NUMBER = "00386270000000"

        /** Ends a field of a variable length in a GS1 code. */
        private const val GS = '\u001D'

        /** The sensor gives no number below 40 or above 400. */
        private const val MIN_GLUCOSE = 40
        private const val MAX_GLUCOSE = 400

        /** The trend is one signed byte, and 127 means "unknown". */
        private const val MAX_TREND_TENTHS = 100

        private const val READING_INTERVAL_MINUTES = 5
        private val READING_INTERVAL_MS = READING_INTERVAL_MINUTES.minutes.inWholeMilliseconds
        private val REMOVED_AFTER_SECONDS = 24.hours.inWholeSeconds.toInt()
        private val ADVERTISES_AFTER_MS = 2.seconds.inWholeMilliseconds
        private val ADVERTISES_UNTIL_MS = 22.seconds.inWholeMilliseconds

        /** UNVERIFIED: "in the last few minutes" is all that is known, see the driver's `G7AdvSlot`. */
        private val SLOT_MARK_MS = 10.minutes.inWholeMilliseconds

        /** Up and down in four hours, as the emulated Eversense. */
        private val WAVE_PERIOD_MS = 4.hours.inWholeMilliseconds.toDouble()

        private fun hexByte(value: Int): String = (value and 0xFF).toString(16).uppercase().padStart(2, '0')
    }
}
