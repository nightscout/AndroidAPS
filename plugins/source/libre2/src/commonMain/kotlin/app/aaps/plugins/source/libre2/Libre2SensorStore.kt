package app.aaps.plugins.source.libre2

import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.concurrent.withLock
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.ExternalOptions
import app.aaps.plugins.source.libre2.Libre2LogMarkers.ERROR
import app.aaps.plugins.source.libre2.alerts.Libre2AlertRules
import app.aaps.plugins.source.libre2.ports.Libre2Files
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlin.io.encoding.Base64

/** What we know about a linked sensor. Byte arrays are kept as they come from the sensor. */
data class Libre2Sensor(
    val uid: ByteArray,
    val info: ByteArray,
    /** 0 = Libre 1, 1 = Libre 2 gen 1, 2 = Libre 2 Plus / gen 2. */
    val generation: Int,
    val serial: String,
    /** Sensor start in algorithm seconds, 0 when not known yet. */
    val start: Long = 0,
    val warmupMinutes: Int = 60,
    val wearMinutes: Int = 14 * 24 * 60,
    /** Bluetooth MAC, null when streaming is not enabled yet. */
    val address: String? = null,
    /** Gen 1: the code used when streaming was enabled. */
    val enableCode: Int = 0,
    /** Gen 1: counts the Bluetooth unlocks, must go up every time. */
    val unlockCount: Int = 0,
    /** Gen 2: streaming provisioning data from the NFC enable command (12 bytes). */
    val provisioning: ByteArray? = null,
    /** Last FRAM sensor state byte: 1 not active, 2 warm-up, 3 ready, 4/5 ended, 6 failure. */
    val sensorState: Int = 0,
    /**
     * Phone time when the sensor began to give no usable value, 0 while it gives good values. Kept, so the alert has
     * the same start after an app restart (acceptance A4).
     */
    val errorSince: Long = 0,
    /** Phone time when the sensor refused the Bluetooth link, 0 while it is paired. Cleared by the next NFC pairing. */
    val pairingLostAt: Long = 0,
    /** Phone time of the last NFC pairing, 0 when it is not known. The sensor said then that it runs. */
    val pairedAt: Long = 0
) {

    val streamingEnabled: Boolean get() = address != null && (generation != 2 || provisioning?.size == 12)

    fun sameSensor(otherUid: ByteArray): Boolean = uid.contentEquals(otherUid)

    /**
     * Gives a failed sensor an error start of [now] when it has none, so its alert has a start that is kept (acceptance
     * A4). Use it on every sensor before it is saved or loaded.
     */
    fun withErrorStart(now: Long): Libre2Sensor =
        if (sensorState == Libre2AlertRules.SENSOR_FAILURE && errorSince == 0L) copy(errorSince = now) else this

    /**
     * Time after which the Bluetooth link is stopped: the end of wear plus [LINK_END_MARGIN_MS].
     * Null when the start is not known yet. Without this, the link of an ended sensor waits for it
     * forever, because a streaming sensor does not tell us that it has ended.
     */
    fun linkEndMillis(): Long? = start.takeIf { it > 0 }?.let { Libre2Readings.startMillis(it) + wearMinutes * 60_000L + LINK_END_MARGIN_MS }

    /**
     * True when [other] has the same Bluetooth pairing: the same address, enable code and
     * provisioning. A new pairing by NFC changes the enable code (gen 1) or the provisioning (gen 2).
     */
    fun samePairing(other: Libre2Sensor): Boolean =
        address == other.address && enableCode == other.enableCode &&
            (provisioning?.contentEquals(other.provisioning) ?: (other.provisioning == null))

    override fun equals(other: Any?): Boolean =
        other is Libre2Sensor && uid.contentEquals(other.uid) && info.contentEquals(other.info) && generation == other.generation &&
            serial == other.serial && start == other.start && warmupMinutes == other.warmupMinutes && wearMinutes == other.wearMinutes &&
            address == other.address && enableCode == other.enableCode && unlockCount == other.unlockCount &&
            (provisioning?.contentEquals(other.provisioning) ?: (other.provisioning == null)) && sensorState == other.sensorState &&
            errorSince == other.errorSince && pairingLostAt == other.pairingLostAt && pairedAt == other.pairedAt

    override fun hashCode(): Int = uid.contentHashCode() * 31 + start.hashCode()

    companion object {

        /**
         * Extra time after the end of wear before the link is stopped. Large on purpose: stopping too
         * early would cut off real values (for example when the phone clock was wrong at the scan),
         * while waiting a few more hours costs almost nothing.
         */
        const val LINK_END_MARGIN_MS = 12 * 60 * 60 * 1000L
    }
}

/**
 * What the driver keeps between app starts besides the sensors.
 *
 * @property storing the serial of the sensor whose values are stored (see [Libre2StoringSensor]).
 * @property storingFrom values of [storing] at or before this phone time are not stored, see
 *   [Libre2StoringSensor.storingFrom].
 * @property lastGood the phone time of the last good value of each sensor, so the alerts after a restart know which
 *   sensor still gives values.
 * @property times the clock of each sensor, see [Libre2SensorTime].
 * @property removedStarts the start (algorithm seconds) of each sensor the user removed. When the user scans it again,
 *   the start stays the same. A start made again from the scan can differ by up to 59 seconds, and then every value
 *   and the sensor change would be stored a second time (acceptance B4, B5).
 * @property endingNotified the serials of the sensors whose "sensor ends soon" alert was raised. It is raised one time
 *   only, also over an app restart, because the core does not keep a silenced event alert.
 */
data class Libre2Links(
    val storing: String? = null,
    val storingFrom: Long = 0L,
    val lastGood: Map<String, Long> = emptyMap(),
    val times: Map<String, Libre2SensorTime> = emptyMap(),
    val removedStarts: Map<String, Long> = emptyMap(),
    val endingNotified: Set<String> = emptySet()
)

/**
 * Saves each sensor and its algorithm state on this phone only, in private files.
 *
 * Not in `Preferences` on purpose: the uid, the enable code and the provisioning data unlock the
 * sensor, so they must not go into a settings export, and a restored copy on another phone would
 * fight this one for the sensor.
 */
@SingleIn(AppScope::class)
@Inject
class Libre2SensorStore(private val files: Libre2Files, private val config: Config) {

    private val lock = AapsLock()

    /** An emulated sensor has its own folder, so a real sensor's keys stay as they are. */
    private val folder: String get() = if (config.isEnabled(ExternalOptions.EMULATE_LIBRE2)) EMULATED_FOLDER else FOLDER

    fun loadAll(): List<Libre2Sensor> = lock.withLock {
        // Each sensor has its own properties file. The links file is in the same folder, but it is not a sensor.
        files.names(folder).filter { it.endsWith(".properties") && it != LINKS_FILE }
            .mapNotNull { name ->
                // One damaged file must not stop the app at each start. The sensor is lost, and the user scans it again.
                try {
                    readSensor(name)
                } catch (e: Exception) {
                    Libre2Log.e("$ERROR: Libre sensor file $name cannot be read, it is not used: ${e.message}", e)
                    null
                }
            }
    }

    private fun readSensor(name: String): Libre2Sensor {
        val p = Libre2Properties()
        files.read("$folder/$name")?.let(p::load)
        val uid = requireNotNull(p[UID]?.decode()) { "Missing Libre sensor UID" }
        val info = requireNotNull(p[INFO]?.decode()) { "Missing Libre sensor info" }
        return Libre2Sensor(
            uid = uid,
            info = info,
            generation = p.int(GENERATION, -1),
            serial = p[SERIAL] ?: "",
            start = p[START]?.toLongOrNull() ?: 0,
            warmupMinutes = p.int(WARMUP, 60),
            wearMinutes = p.int(WEAR, 14 * 24 * 60),
            address = p[ADDRESS],
            enableCode = p.int(ENABLE_CODE, 0),
            unlockCount = p.int(UNLOCK_COUNT, 0),
            provisioning = p[PROVISIONING]?.decode(),
            sensorState = p.int(SENSOR_STATE, 0),
            errorSince = p[ERROR_SINCE]?.toLongOrNull() ?: 0,
            pairingLostAt = p[PAIRING_LOST_AT]?.toLongOrNull() ?: 0,
            pairedAt = p[PAIRED_AT]?.toLongOrNull() ?: 0
        )
    }

    fun save(sensor: Libre2Sensor) = lock.withLock {
        val p = Libre2Properties()
        p[UID] = sensor.uid.encode()
        p[INFO] = sensor.info.encode()
        p[GENERATION] = sensor.generation.toString()
        p[SERIAL] = sensor.serial
        p[START] = sensor.start.toString()
        p[WARMUP] = sensor.warmupMinutes.toString()
        p[WEAR] = sensor.wearMinutes.toString()
        sensor.address?.let { p[ADDRESS] = it }
        p[ENABLE_CODE] = sensor.enableCode.toString()
        p[UNLOCK_COUNT] = sensor.unlockCount.toString()
        sensor.provisioning?.let { p[PROVISIONING] = it.encode() }
        p[SENSOR_STATE] = sensor.sensorState.toString()
        p[ERROR_SINCE] = sensor.errorSince.toString()
        p[PAIRING_LOST_AT] = sensor.pairingLostAt.toString()
        p[PAIRED_AT] = sensor.pairedAt.toString()
        files.write(sensorFile(sensor), p.toBytes())
    }

    fun loadState(sensor: Libre2Sensor): ByteArray? = lock.withLock { files.read(stateFile(sensor)) }

    fun saveState(sensor: Libre2Sensor, state: ByteArray) = lock.withLock { files.write(stateFile(sensor), state) }

    fun remove(sensor: Libre2Sensor) = lock.withLock {
        files.delete(sensorFile(sensor))
        files.delete(stateFile(sensor))
    }

    /** What the driver keeps between app starts besides the sensors: see [Libre2Links]. */
    fun loadLinks(): Libre2Links = lock.withLock {
        val p = Libre2Properties().apply { val _ = runCatching { files.read("$folder/$LINKS_FILE")?.let(::load) } }
        fun <T : Any> values(prefix: String, read: (String) -> T?): Map<String, T> = p.keys.filter { it.startsWith(prefix) }
            .mapNotNull { key -> p[key]?.let(read)?.let { key.removePrefix(prefix) to it } }.toMap()
        Libre2Links(
            storing = p["storing"], storingFrom = p["storingFrom"]?.toLongOrNull() ?: 0L,
            lastGood = values("lastGood.", String::toLongOrNull), times = values("time.", Libre2SensorTime::read),
            removedStarts = values("removedStart.", String::toLongOrNull),
            endingNotified = p["endingNotified"]?.split(',')?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()
        )
    }

    fun saveLinks(links: Libre2Links) = lock.withLock {
        val p = Libre2Properties()
        links.storing?.let { p["storing"] = it }
        p["storingFrom"] = links.storingFrom.toString()
        if (links.endingNotified.isNotEmpty()) p["endingNotified"] = links.endingNotified.joinToString(",")
        links.lastGood.forEach { (serial, time) -> p["lastGood.$serial"] = time.toString() }
        links.times.forEach { (serial, time) -> p["time.$serial"] = time.write() }
        links.removedStarts.forEach { (serial, start) -> p["removedStart.$serial"] = start.toString() }
        files.write("$folder/$LINKS_FILE", p.toBytes())
    }

    private fun sensorFile(sensor: Libre2Sensor) = "$folder/${sensor.uid.toHexString()}.properties"
    private fun stateFile(sensor: Libre2Sensor) = "$folder/${sensor.uid.toHexString()}.bin"

    private fun Libre2Properties.int(key: String, default: Int): Int = get(key)?.toIntOrNull() ?: default
    private fun ByteArray.encode(): String = Base64.encode(this)
    private fun String.decode(): ByteArray? = runCatching { Base64.decode(this) }.getOrNull()

    internal companion object {

        const val EMULATED_FOLDER = "libre2-emulated"
        private const val FOLDER = "libre2"
        private const val LINKS_FILE = "links.properties"
        private const val UID = "uid"
        private const val INFO = "info"
        private const val GENERATION = "generation"
        private const val SERIAL = "serial"
        private const val START = "start"
        private const val WARMUP = "warmup"
        private const val WEAR = "wear"
        private const val ADDRESS = "address"
        private const val ENABLE_CODE = "enable_code"
        private const val UNLOCK_COUNT = "unlock_count"
        private const val PROVISIONING = "provisioning"
        private const val SENSOR_STATE = "sensor_state"
        private const val ERROR_SINCE = "error_since"
        private const val PAIRING_LOST_AT = "pairing_lost_at"
        private const val PAIRED_AT = "paired_at"
    }
}
