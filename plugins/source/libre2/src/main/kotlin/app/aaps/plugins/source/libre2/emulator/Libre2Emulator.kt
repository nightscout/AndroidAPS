package app.aaps.plugins.source.libre2.emulator

import app.aaps.plugins.source.libre2.Libre2Serial
import app.aaps.plugins.source.libre2.decoding.sensorSeconds
import app.aaps.core.interfaces.pump.ble.AdapterState
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.interfaces.pump.emulator.PumpEmulators
import app.aaps.core.interfaces.source.emulator.CgmEmulatorControl
import app.aaps.core.interfaces.source.emulator.EmulatedCgmAlarm
import app.aaps.core.interfaces.source.emulator.EmulatedCgmRequest
import app.aaps.core.interfaces.source.emulator.EmulatedCgmState
import app.aaps.core.interfaces.source.emulator.EmulatedReading
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File
import java.util.Properties
import java.util.TreeMap
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * An emulated FreeStyle Libre 2 sensor of the first generation (`_docs/CGM_DRIVER_ACCEPTANCE.md`, section E). The
 * option file `emulate_libre2` puts it in place of NFC, the Bluetooth of the phone and the decoding
 * ([EmulatedLibre2Reader], [EmulatedLibre2Peripheral], [EmulatedLibre2Algorithm]). `Libre2Manager` and `Libre2SensorLink`
 * above them are the real driver.
 *
 * Not emulated: the bytes on the air and the Abbott algorithm. Those are the work of `Libre2Decoder` and need recorded
 * frames of a real sensor (acceptance T1). The emulator has its own simple format between its parts. So it tests the
 * rules of the driver - what is stored, once, when; the sensor change; the pairing; the alerts - not the decoding.
 *
 * What it copies of a real sensor, from the Juggluco sources the decoding is ported from (2026-11) and the Libre 2
 * NFC and BLE layouts that xDrip+ and Juggluco document. All of it was checked against a real FreeStyle Libre 2 Plus (EU)
 * sensor on 2026-12-15 and matched (`_docs/CGM_DRIVER_ACCEPTANCE.md`, E2):
 * - one reading each minute, at the sensor start plus the sensor minute; no readings in the 60 minute warm-up;
 * - an NFC scan gives the newest minute and a point each 15 minutes for almost 8 hours. The newest point is 17 to 31
 *   minutes old. The decoding uses the trend minutes that the sensor also sends, but does not give them out;
 * - a Bluetooth frame gives the newest minute and only the newest of these points. A minute without a link is missing;
 * - Bluetooth unlocks with the enable code of the last NFC pairing and a count that must go up for each link;
 * - a failed sensor says so in the NFC state (6); over Bluetooth its values are only bad.
 *
 * The first sensor is a new one, as from the box: a scan starts it, and it warms up for 60 minutes. A test that needs one
 * that runs already asks for it with [CgmEmulatorControl.setAgeOfLastReading].
 *
 * The sensor clock is the phone clock (E3). Each change of a sensor is saved in [saveFile], and a new emulator reads it
 * (E4). So the sensor stays over an app restart, as a real one does. It wears on meanwhile.
 * It never reaches Abbott or a real sensor (E5): its uid is made up, and its address is not a real one.
 *
 * @param scope where the emulated Bluetooth runs. A test gives one with virtual time.
 */
class Libre2Emulator(
    private val saveFile: File?,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val clock: () -> Long = System::currentTimeMillis
) {

    /** One emulated sensor. Times are phone ms. */
    internal class Sensor(
        val uid: ByteArray,
        /** Insertion time, a whole second as the sensor counts in seconds. 0 while not activated. */
        var startMs: Long,
        /** The enable code of the phone it is paired with, 0 when it knows no phone. */
        var enableCode: Int = 0,
        /** The highest unlock count it took. */
        var unlockCount: Int = 0,
        /** The minute of the first pairing, null before. Older minutes were never offered to a phone. */
        var pairedMinute: Int? = null,
        /** From this minute on every value is bad, for good. */
        var failedFrom: Int? = null,
        /** Minutes with bad values: start to end (null while it lasts). */
        val problems: MutableList<Pair<Int, Int?>> = mutableListOf(),
        /** The last minute it was on the body, null while it is. */
        var removedAfter: Int? = null,
        /** The minutes that a scan or a frame brought to a paired phone. Only those can reach AAPS. */
        val offered: MutableSet<Int> = sortedSetOf()
    ) {

        val serial: String get() = Libre2Serial.short(FAMILY, uid)
        val activated: Boolean get() = startMs > 0
    }

    private val lock = Any()
    private var number = 1
    private var sensor: Sensor = newSensorAt(number)

    /** Glucose set by a test from a time on: time to mg/dL, or null for the emulator's own curve again. */
    private val glucose = TreeMap<Long, Int?>()
    private var outOfRange = false

    /** The Bluetooth of the phone, with the sensor on the body near it and nothing else. */
    internal val central = EmulatedBleCentral(scope = scope)

    /** For the Libre 2 screen. */
    internal val bluetoothOn: Boolean get() = central.adapterState.value == AdapterState.ON

    private var loseNextFrame = false
    private var breakNextFrame = false
    private var sendNow = false
    private var links = 0
    private var pairings = 0

    /** Set by a broken link: the link is lost once, and comes back. */
    private var outOfRangeOnce = false

    /** The sensors taken off the body. Their readings were given out too. */
    private val retired = mutableListOf<Sensor>()

    /** True when this emulator was read from [saveFile]: the driver may still know its sensors. */
    var restored: Boolean = false
        private set

    init {
        restore()
        putOnAir()
    }

    // ---- What the driver's ports see ----

    internal val uid: ByteArray get() = synchronized(lock) { sensor.uid.copyOf() }

    internal fun now(): Long = clock()

    internal fun minuteOf(sensor: Sensor, atMs: Long): Int = ((atMs - sensor.startMs) / MINUTE_MS).toInt()

    /** The sensor with [uid], when it is the one on the body now. */
    internal fun sensorFor(uid: ByteArray): Sensor? = synchronized(lock) { sensor.takeIf { it.uid.contentEquals(uid) } }

    /**
     * An NFC scan of the sensor on the body. Activates it when it is new and [allowActivation]. Pairs the phone when
     * [enableStreaming]. A new sensor that may not be activated is only read: nothing changes on it.
     */
    internal fun scan(uid: ByteArray, enableStreaming: Boolean, allowActivation: Boolean): ScanAnswer? = synchronized(lock) {
        val s = sensor.takeIf { it.uid.contentEquals(uid) } ?: return null
        val now = clock()
        if (!s.activated && !allowActivation) return ScanAnswer(s.uid.copyOf(), 0, 1, false, null, address(s), needsActivation = true)
        val activatedNow = !s.activated
        if (activatedNow) s.startMs = now / 1000 * 1000
        val minute = minuteOf(s, now)
        val state = stateOf(s, minute)
        var code: Int? = null
        if ((enableStreaming || activatedNow) && state in 1..3) {
            // A new code each pairing, as the real enable code is the time of the pairing.
            code = sensorSeconds(now).coerceAtLeast(1).let { if (it == s.enableCode) it + 1 else it }
            s.enableCode = code
            s.unlockCount = 0
            if (s.pairedMinute == null) s.pairedMinute = minute
            pairings++
        }
        if (s.pairedMinute != null) s.offered += historyOfScan(minute) + minute
        save()
        ScanAnswer(s.uid.copyOf(), minute, state, activatedNow, code, address(s))
    }

    /** A link asks to unlock with [enableCode] and [count]. True when the sensor takes it: then a new link counts. */
    internal fun unlock(uid: ByteArray, enableCode: Int, count: Int): Boolean = synchronized(lock) {
        val s = sensor.takeIf { it.uid.contentEquals(uid) } ?: return false
        if (s.enableCode == 0 || enableCode != s.enableCode || count <= s.unlockCount) return false
        s.unlockCount = count
        links++
        save()
        true
    }

    /** Whether a link to [uid] can be up now. */
    internal fun reachable(uid: ByteArray): Boolean = synchronized(lock) {
        val s = sensor
        !outOfRange && s.uid.contentEquals(uid) && s.activated && minuteOf(s, clock()) < WEAR_MINUTES
    }

    /** The next frame for a link that last got [lastMinute], or null when there is none yet. */
    internal fun nextFrame(uid: ByteArray, lastMinute: Int): Frame? = synchronized(lock) {
        val s = sensor.takeIf { it.uid.contentEquals(uid) } ?: return null
        val minute = minuteOf(s, clock())
        if (minute < 0 || minute >= WEAR_MINUTES || (minute <= lastMinute && !sendNow)) return null
        sendNow = false
        when {
            breakNextFrame -> {
                breakNextFrame = false
                outOfRangeOnce = true
                Frame(minute, null)
            }

            loseNextFrame  -> {
                loseNextFrame = false
                Frame(minute, null)
            }

            else           -> {
                s.offered += historyOfFrame(minute) + minute
                Frame(minute, frameBytes(s, minute))
            }
        }
    }

    /** True once after [breakLinkAt] or [CgmEmulatorControl.forgetPhone]: the link that is up is lost. */
    internal fun linkBroken(): Boolean = synchronized(lock) { outOfRangeOnce.also { outOfRangeOnce = false } }

    /** The value of minute [minute] of [s], or null for a bad value. */
    internal fun valueAt(s: Sensor, minute: Int): Int? {
        if (minute < WARMUP_MINUTES || minute >= WEAR_MINUTES) return null
        if (s.failedFrom?.let { minute >= it } == true) return null
        if (s.problems.any { (from, to) -> minute >= from && (to == null || minute < to) }) return null
        val at = s.startMs + minute * MINUTE_MS
        return glucose.floorEntry(at)?.value ?: curve(at)
    }

    // ---- The test hooks ----

    val control: CgmEmulatorControl = object : CgmEmulatorControl {

        override fun readNow(): Boolean = synchronized(lock) { sendNow = true; true }

        override fun setAgeOfLastReading(ageMs: Long): Boolean = synchronized(lock) {
            // Only for a sensor no phone has paired with: a paired one keeps its times. It then has run for 3 days.
            if (sensor.pairedMinute != null) return false
            val age = ageMs.coerceIn(0L, MINUTE_MS - 1000L)
            sensor.startMs = (clock() - age) / 1000 * 1000 - RUNNING_MINUTES * MINUTE_MS
            save()
            true
        }

        override fun setGlucose(mgdl: Int?): Boolean = synchronized(lock) { glucose[clock()] = mgdl; save(); true }

        override fun setOutOfRange(outOfRange: Boolean): Boolean = synchronized(lock) { this@Libre2Emulator.outOfRange = outOfRange; true }

        override fun setBluetoothOn(on: Boolean): Boolean {
            central.setAdapterState(if (on) AdapterState.ON else AdapterState.OFF)
            return true
        }

        // A Libre 2 sends a frame each minute by itself. Only the reading has an "answer" that can be lost.
        override fun loseAnswer(request: EmulatedCgmRequest): Boolean = synchronized(lock) {
            if (request != EmulatedCgmRequest.READING) return false
            loseNextFrame = true
            true
        }

        override fun breakLinkAt(request: EmulatedCgmRequest): Boolean = synchronized(lock) {
            if (request != EmulatedCgmRequest.READING) return false
            breakNextFrame = true
            true
        }

        // A reset sensor also drops the link it had: the reconnect is then refused.
        override fun forgetPhone(): Boolean = synchronized(lock) {
            sensor.enableCode = 0
            outOfRangeOnce = true
            save()
            true
        }

        // A Libre 2 is calibrated in the factory and takes no calibration.
        override fun refuseCalibrations(refuse: Boolean): Boolean = false

        override fun raise(alarm: EmulatedCgmAlarm): Boolean = synchronized(lock) {
            val next = minuteOf(sensor, clock()) + 1
            when (alarm) {
                EmulatedCgmAlarm.SENSOR_PROBLEM -> sensor.problems += next to null
                EmulatedCgmAlarm.SENSOR_FAILED  -> sensor.failedFrom = next
            }
            save()
            true
        }

        override fun drop(alarm: EmulatedCgmAlarm): Boolean = synchronized(lock) {
            if (alarm == EmulatedCgmAlarm.SENSOR_FAILED) return false
            val open = sensor.problems.indexOfLast { it.second == null }
            if (open < 0) return false
            sensor.problems[open] = sensor.problems[open].first to minuteOf(sensor, clock()) + 1
            save()
            true
        }

        override fun state(): EmulatedCgmState = synchronized(lock) {
            EmulatedCgmState(
                readings = (retired + sensor).flatMap { givenOut(it) }.sortedBy { it.atMs },
                insertedAtMs = if (sensor.pairedMinute != null) sensor.startMs else 0L,
                calibrations = emptyList(),
                links = links,
                pairings = pairings
            )
        }

        // Also what the frames since the last change gave out.
        override fun saveState(): Boolean = synchronized(lock) { save() }
    }

    /** The user puts on a new sensor. It is activated by the next NFC scan, and warms up. */
    fun newSensor(): Unit = synchronized(lock) {
        number++
        // One that was never started gave nothing out.
        if (sensor.activated) {
            sensor.removedAfter = minuteOf(sensor, clock())
            retired += sensor
        }
        sensor = newSensorAt(number)
        save()
        putOnAir()
    }

    /** The NFC uid of the sensor on the body, for the tag a test gives to the driver. */
    fun tagId(): ByteArray = uid

    /** The minute of the sensor on the body now: its newest reading. */
    fun sensorMinute(): Int = synchronized(lock) { minuteOf(sensor, clock()) }

    /** The time of [minute] of the sensor on the body. */
    fun timeOfMinute(minute: Int): Long = synchronized(lock) { sensor.startMs + minute * MINUTE_MS }

    // ---- Inside ----

    /** Only the sensor on the body can be reached over Bluetooth. */
    private fun putOnAir() {
        central.devices.map { it.device }.forEach(central::remove)
        central.add(EmulatedLibre2Peripheral(this, sensor.uid, address(sensor), scope))
    }

    /**
     * Every reading the sensor gave out: each minute with a good value that a scan or a frame brought to the phone (see
     * [Sensor.offered]). A minute it measured while no link was up is not one, unless it is a quarter hour: the history
     * has only those. That is the real Libre 2 too.
     */
    private fun givenOut(s: Sensor): List<EmulatedReading> =
        s.offered.mapNotNull { m -> valueAt(s, m)?.let { EmulatedReading(s.startMs + m * MINUTE_MS, it) } }

    private fun stateOf(s: Sensor, minute: Int): Int = when {
        !s.activated                                  -> 1
        s.failedFrom?.let { minute >= it } == true    -> 6
        minute >= WEAR_MINUTES                        -> 5
        minute < WARMUP_MINUTES                       -> 2
        else                                          -> 3
    }

    private fun frameBytes(s: Sensor, minute: Int): ByteArray = EmulatedLibre2Format.frame(s.uid, minute)

    private fun address(s: Sensor): String = "E0:00:00:00:%02X:%02X".format(s.uid[1].toInt() and 0xff, s.uid[0].toInt() and 0xff)

    private fun newSensorAt(n: Int): Sensor {
        // Made up: Libre uids end in E0 07. Not the uid of a real sensor.
        val uid = byteArrayOf(n.toByte(), (n shr 8).toByte(), 0x4c, 0x32, 0x45, 0x4d, 0x07, 0xe0.toByte())
        return Sensor(uid, startMs = 0L)
    }

    /** A slow wave between 90 and 150 mg/dL, the same for the same time. */
    private fun curve(atMs: Long): Int = (120 + 30 * sin(2 * PI * atMs / CURVE_PERIOD_MS)).roundToInt()

    /** Written to a temporary file first, so a killed app never leaves half a file. False when it cannot be written. */
    private fun save(): Boolean {
        val file = saveFile ?: return false
        val p = Properties()
        val sensors = retired + sensor
        p["number"] = number.toString()
        p["sensors"] = sensors.size.toString()
        sensors.forEachIndexed { i, s -> write(p, "$i.", s) }
        p["glucose"] = glucose.entries.joinToString(",") { (at, mgdl) -> "$at:${mgdl ?: ""}" }
        return runCatching {
            file.parentFile?.mkdirs()
            val temp = File(file.path + ".tmp")
            temp.outputStream().use { p.store(it, null) }
            temp.renameTo(file)
        }.getOrDefault(false)
    }

    private fun write(p: Properties, prefix: String, s: Sensor) {
        p[prefix + "uid"] = s.uid.joinToString("") { "%02x".format(it) }
        p[prefix + "start"] = s.startMs.toString()
        p[prefix + "enableCode"] = s.enableCode.toString()
        p[prefix + "unlockCount"] = s.unlockCount.toString()
        s.pairedMinute?.let { p[prefix + "pairedMinute"] = it.toString() }
        s.failedFrom?.let { p[prefix + "failedFrom"] = it.toString() }
        s.removedAfter?.let { p[prefix + "removedAfter"] = it.toString() }
        p[prefix + "problems"] = s.problems.joinToString(",") { (from, to) -> "$from:${to ?: ""}" }
        p[prefix + "offered"] = s.offered.joinToString(",")
    }

    private fun read(p: Properties, prefix: String): Sensor {
        fun int(key: String) = p.getProperty(prefix + key)?.toInt()
        return Sensor(
            uid = p.getProperty(prefix + "uid").chunked(2).map { it.toInt(16).toByte() }.toByteArray(),
            startMs = p.getProperty(prefix + "start").toLong(),
            enableCode = int("enableCode") ?: 0,
            unlockCount = int("unlockCount") ?: 0,
            pairedMinute = int("pairedMinute"),
            failedFrom = int("failedFrom"),
            problems = list(p, prefix + "problems").map { it.substringBefore(':').toInt() to it.substringAfter(':').toIntOrNull() }.toMutableList(),
            removedAfter = int("removedAfter"),
            offered = list(p, prefix + "offered").map { it.toInt() }.toSortedSet()
        )
    }

    private fun list(p: Properties, key: String): List<String> = p.getProperty(key).orEmpty().split(",").filter { it.isNotEmpty() }

    /**
     * Reads the saved sensors. The file stays, so each app start finds them. A file that cannot be read counts as none.
     * The links and pairings of before are not counted again: a restart test checks that nothing new is paired.
     */
    private fun restore() {
        val file = saveFile?.takeIf { it.exists() } ?: return
        runCatching {
            val p = Properties()
            file.inputStream().use { p.load(it) }
            val sensors = List(p.getProperty("sensors").toInt()) { read(p, "$it.") }
            val values = list(p, "glucose").associate { it.substringBefore(':').toLong() to it.substringAfter(':').toIntOrNull() }
            // Only now, so a damaged file changes nothing.
            number = p.getProperty("number").toInt()
            sensor = sensors.last()
            retired += sensors.dropLast(1)
            glucose += values
            restored = true
        }
    }

    /** What a scan gives. [enableCode] is set when the scan paired the phone. */
    internal class ScanAnswer(
        val uid: ByteArray,
        val minute: Int,
        val state: Int,
        val activated: Boolean,
        val enableCode: Int?,
        val address: String,
        val needsActivation: Boolean = false
    )

    /** A frame for [minute]. [bytes] is null when it is lost on the way. */
    internal class Frame(val minute: Int, val bytes: ByteArray?)

    companion object {

        val KEY = PumpEmulators.Key<Libre2Emulator>("libre2")

        /** The name of the save file, in the private files of the app. */
        const val SAVE_FILE = "libre2-emulator.properties"

        /** Libre 2 serials start with 3. */
        const val FAMILY = 3
        const val MINUTE_MS = 60_000L
        const val WARMUP_MINUTES = 60
        const val WEAR_MINUTES = 14 * 24 * 60

        /** How long the sensor of a test has run, see [CgmEmulatorControl.setAgeOfLastReading]. */
        const val RUNNING_MINUTES = 3 * 24 * 60L

        /** The history has a point each 15 minutes, and a scan gives 31 of them. */
        const val QUARTER = 15
        const val HISTORY_POINTS = 31

        private const val CURVE_PERIOD_MS = 4 * 60 * 60 * 1000L

        /** The older minutes that an NFC scan at [minute] gives. */
        fun historyOfScan(minute: Int): List<Int> {
            val newest = newestPoint(minute) ?: return emptyList()
            return (maxOf(1, newest - HISTORY_POINTS + 1)..newest).map { it * QUARTER }
        }

        /** The older minutes that a Bluetooth frame at [minute] gives: one, or none. */
        fun historyOfFrame(minute: Int): List<Int> = listOfNotNull(newestPoint(minute)?.let { it * QUARTER })

        /** The number of the newest history point. The decoding gives a point only when it also has the next one. */
        private fun newestPoint(minute: Int): Int? = ((minute - 2) / QUARTER - 1).takeIf { it >= 1 }
    }
}
