package app.aaps.plugins.source.libre2

import android.content.Context
import app.aaps.plugins.source.libre2.Libre2LogMarkers.ERROR
import app.aaps.plugins.source.libre2.alerts.Libre2AlertRules
import app.aaps.plugins.source.libre2.di.libre2StoreDir
import app.aaps.core.interfaces.configuration.Config
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.Base64
import java.util.Properties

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
    val pairingLostAt: Long = 0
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
            errorSince == other.errorSince && pairingLostAt == other.pairingLostAt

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
 * @property lastGood the phone time of the last good value of each sensor.
 * @property lastFrame the phone time of the last Bluetooth frame of each sensor, so the alerts after a restart know which
 *   sensor still sends.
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
    val lastFrame: Map<String, Long> = emptyMap(),
    val removedStarts: Map<String, Long> = emptyMap(),
    val endingNotified: Set<String> = emptySet()
)

/**
 * Saves each sensor and its native algorithm state on this phone only, in private files.
 *
 * Not in `Preferences` on purpose: the uid, the enable code and the provisioning data unlock the
 * sensor, so they must not go into a settings export, and a restored copy on another phone would
 * fight this one for the sensor.
 */
@SingleIn(AppScope::class)
@Inject
class Libre2SensorStore(private val context: Context, private val config: Config) {

    // Lazy, so building the DI graph does no disk work (and works in JVM tests).
    private val dir by lazy { File(context.filesDir, libre2StoreDir(config)) }

    @Synchronized
    fun loadAll(): List<Libre2Sensor> {
        val legacySensor = File(dir, "sensor.properties")
        if (legacySensor.exists()) {
            val sensor = readSensor(legacySensor)
            save(sensor)
            val legacyState = File(dir, "state.bin")
            if (legacyState.exists()) {
                saveState(sensor, legacyState.readBytes())
                check(legacyState.delete()) { "Could not remove old Libre state" }
            }
            check(legacySensor.delete()) { "Could not remove old Libre sensor" }
        }
        if (!dir.exists()) return emptyList()
        // Each sensor has its own properties file. The links file is in the same folder, but it is not a sensor.
        return (dir.listFiles { file -> file.extension == "properties" && file.name != LINKS_FILE } ?: throw IOException("Could not read Libre sensors"))
            .sortedBy { it.name }
            .mapNotNull { file ->
                // One damaged file must not stop the app at each start. The sensor is lost, and the user scans it again.
                try {
                    readSensor(file)
                } catch (e: Exception) {
                    Libre2Log.e("$ERROR: Libre sensor file ${file.name} cannot be read, it is not used: ${e.message}", e)
                    null
                }
            }
    }

    private fun readSensor(sensorFile: File): Libre2Sensor {
        val p = Properties()
        sensorFile.inputStream().use { p.load(it) }
        val uid = requireNotNull(p.getProperty(UID)?.decode()) { "Missing Libre sensor UID" }
        val info = requireNotNull(p.getProperty(INFO)?.decode()) { "Missing Libre sensor info" }
        return Libre2Sensor(
            uid = uid,
            info = info,
            generation = p.int(GENERATION, -1),
            serial = p.getProperty(SERIAL, ""),
            start = p.getProperty(START)?.toLongOrNull() ?: 0,
            warmupMinutes = p.int(WARMUP, 60),
            wearMinutes = p.int(WEAR, 14 * 24 * 60),
            address = p.getProperty(ADDRESS),
            enableCode = p.int(ENABLE_CODE, 0),
            unlockCount = p.int(UNLOCK_COUNT, 0),
            provisioning = p.getProperty(PROVISIONING)?.decode(),
            sensorState = p.int(SENSOR_STATE, 0),
            errorSince = p.getProperty(ERROR_SINCE)?.toLongOrNull() ?: 0,
            pairingLostAt = p.getProperty(PAIRING_LOST_AT)?.toLongOrNull() ?: 0
        )
    }

    @Synchronized
    fun save(sensor: Libre2Sensor) {
        val p = Properties()
        p.setProperty(UID, sensor.uid.encode())
        p.setProperty(INFO, sensor.info.encode())
        p.setProperty(GENERATION, sensor.generation.toString())
        p.setProperty(SERIAL, sensor.serial)
        p.setProperty(START, sensor.start.toString())
        p.setProperty(WARMUP, sensor.warmupMinutes.toString())
        p.setProperty(WEAR, sensor.wearMinutes.toString())
        sensor.address?.let { p.setProperty(ADDRESS, it) }
        p.setProperty(ENABLE_CODE, sensor.enableCode.toString())
        p.setProperty(UNLOCK_COUNT, sensor.unlockCount.toString())
        sensor.provisioning?.let { p.setProperty(PROVISIONING, it.encode()) }
        p.setProperty(SENSOR_STATE, sensor.sensorState.toString())
        p.setProperty(ERROR_SINCE, sensor.errorSince.toString())
        p.setProperty(PAIRING_LOST_AT, sensor.pairingLostAt.toString())
        val bytes = ByteArrayOutputStream().also { p.store(it, null) }.toByteArray()
        writeSafely(sensorFile(sensor), bytes)
    }

    @Synchronized
    fun loadState(sensor: Libre2Sensor): ByteArray? = stateFile(sensor).let { if (it.exists()) it.readBytes() else null }

    @Synchronized
    fun saveState(sensor: Libre2Sensor, state: ByteArray) = writeSafely(stateFile(sensor), state)

    @Synchronized
    fun remove(sensor: Libre2Sensor) {
        listOf(sensorFile(sensor), stateFile(sensor)).forEach {
            check(!it.exists() || it.delete()) { "Could not remove Libre file ${it.name}" }
        }
    }

    /** What the driver keeps between app starts besides the sensors: see [Libre2Links]. */
    @Synchronized
    fun loadLinks(): Libre2Links {
        val file = File(dir, LINKS_FILE)
        if (!file.exists()) return Libre2Links()
        val p = Properties().apply { runCatching { file.inputStream().use { load(it) } } }
        fun times(prefix: String) = p.stringPropertyNames().filter { it.startsWith(prefix) }
            .mapNotNull { key -> p.getProperty(key).toLongOrNull()?.let { key.removePrefix(prefix) to it } }.toMap()
        return Libre2Links(
            storing = p.getProperty("storing"), storingFrom = p.getProperty("storingFrom")?.toLongOrNull() ?: 0L,
            lastGood = times("lastGood."), lastFrame = times("lastFrame."), removedStarts = times("removedStart."),
            endingNotified = p.getProperty("endingNotified")?.split(',')?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()
        )
    }

    @Synchronized
    fun saveLinks(links: Libre2Links) {
        val p = Properties()
        links.storing?.let { p.setProperty("storing", it) }
        p.setProperty("storingFrom", links.storingFrom.toString())
        if (links.endingNotified.isNotEmpty()) p.setProperty("endingNotified", links.endingNotified.joinToString(","))
        links.lastGood.forEach { (serial, time) -> p.setProperty("lastGood.$serial", time.toString()) }
        links.lastFrame.forEach { (serial, time) -> p.setProperty("lastFrame.$serial", time.toString()) }
        links.removedStarts.forEach { (serial, start) -> p.setProperty("removedStart.$serial", start.toString()) }
        val out = ByteArrayOutputStream()
        p.store(out, null)
        writeSafely(File(dir, LINKS_FILE), out.toByteArray())
    }

    private fun key(sensor: Libre2Sensor): String = sensor.uid.joinToString("") { "%02x".format(it) }
    private fun sensorFile(sensor: Libre2Sensor) = File(dir, "${key(sensor)}.properties")
    private fun stateFile(sensor: Libre2Sensor) = File(dir, "${key(sensor)}.bin")

    /** Writes to a temporary file first, so a crash never leaves half a file. */
    private fun writeSafely(target: File, bytes: ByteArray) {
        dir.mkdirs()
        val temp = File(dir, target.name + ".tmp")
        temp.writeBytes(bytes)
        if (!temp.renameTo(target)) {
            target.writeBytes(bytes)
            temp.delete()
        }
    }

    private fun Properties.int(key: String, default: Int): Int = getProperty(key)?.toIntOrNull() ?: default
    private fun ByteArray.encode(): String = Base64.getEncoder().encodeToString(this)
    private fun String.decode(): ByteArray? = runCatching { Base64.getDecoder().decode(this) }.getOrNull()

    private companion object {

        const val LINKS_FILE = "links.properties"
        const val UID = "uid"
        const val INFO = "info"
        const val GENERATION = "generation"
        const val SERIAL = "serial"
        const val START = "start"
        const val WARMUP = "warmup"
        const val WEAR = "wear"
        const val ADDRESS = "address"
        const val ENABLE_CODE = "enable_code"
        const val UNLOCK_COUNT = "unlock_count"
        const val PROVISIONING = "provisioning"
        const val SENSOR_STATE = "sensor_state"
        const val ERROR_SINCE = "error_since"
        const val PAIRING_LOST_AT = "pairing_lost_at"
    }
}
