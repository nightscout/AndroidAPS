package app.aaps.plugins.source.libre2

import app.aaps.core.interfaces.configuration.Config
import app.aaps.plugins.source.libre2.emulator.Libre2Emulator
import app.aaps.plugins.source.libre2.platform.AndroidLibre2Files
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockito.kotlin.mock
import java.io.File
import java.util.Properties

/**
 * The files on the phone keep their format. The first versions of the driver wrote them with [Properties]. When an update
 * of the app could not read them, it would lose the pairing: the user would have to scan a sensor again that works.
 * The other way counts too: [Properties] must read what is written now, for a user who goes back to an older version.
 */
class SavedFilesTest {

    @TempDir lateinit var dir: File

    private val folder get() = File(dir, "libre2")

    private fun store() = Libre2SensorStore(AndroidLibre2Files { dir }, mock<Config>())
    private fun emulator() = Libre2Emulator(AndroidLibre2Files { dir }) { NOW }

    private val gen1 = Libre2Sensor(
        uid = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8), info = byteArrayOf(9, 8, 7, 6, 5, 4), generation = 1, serial = "0M0001",
        start = 500_000_000L, address = "FF:0B:0A:03:02:01", enableCode = 42, unlockCount = 3, sensorState = 3
    )
    private val gen2 = gen1.copy(
        generation = 2, warmupMinutes = 61, wearMinutes = 21_600, enableCode = 0, unlockCount = 0,
        provisioning = ByteArray(12) { it.toByte() }, sensorState = 6, errorSince = 7L, pairingLostAt = 8L, pairedAt = 9L
    )
    private val links = Libre2Links(
        storing = "0M0001",
        storingFrom = 4_000L,
        lastGood = mapOf("0M0001" to 1_000L, "0M0002" to 2_000L),
        times = mapOf("0M0001" to Libre2SensorTime(3_000L, late = 1, done = setOf(30, 15))),
        removedStarts = mapOf("0M0003" to 500_000_000L),
        endingNotified = setOf("0M0001", "0M0002")
    )

    private fun java(file: File): Map<String, String> =
        Properties().apply { file.inputStream().use { load(it) } }.let { p -> p.stringPropertyNames().associateWith { p.getProperty(it) } }

    private fun java(file: File, values: Map<String, String>) {
        file.parentFile?.mkdirs()
        file.outputStream().use { out -> Properties().apply { putAll(values) }.store(out, null) }
    }

    private val gen1Values = mapOf(
        "uid" to "AQIDBAUGBwg=", "info" to "CQgHBgUE", "generation" to "1", "serial" to "0M0001", "start" to "500000000", "warmup" to "60",
        "wear" to "20160", "address" to "FF:0B:0A:03:02:01", "enable_code" to "42", "unlock_count" to "3", "sensor_state" to "3",
        "error_since" to "0", "pairing_lost_at" to "0", "paired_at" to "0"
    )
    private val gen2Values = mapOf(
        "uid" to "AQIDBAUGBwg=", "info" to "CQgHBgUE", "generation" to "2", "serial" to "0M0001", "start" to "500000000", "warmup" to "61",
        "wear" to "21600", "address" to "FF:0B:0A:03:02:01", "enable_code" to "0", "unlock_count" to "0", "provisioning" to "AAECAwQFBgcICQoL",
        "sensor_state" to "6", "error_since" to "7", "pairing_lost_at" to "8", "paired_at" to "9"
    )
    private val linkValues = mapOf(
        "storing" to "0M0001", "storingFrom" to "4000", "endingNotified" to "0M0001,0M0002", "lastGood.0M0001" to "1000", "lastGood.0M0002" to "2000",
        "time.0M0001" to Libre2SensorTime(3_000L, late = 1, done = setOf(30, 15)).write(), "removedStart.0M0003" to "500000000"
    )

    @Test
    fun aSensorFileOfAnOlderVersionIsRead() {
        folder.mkdirs()
        // As it is on a phone: Java writes the date first, and a backslash before each colon and equals sign.
        File(folder, "0102030405060708.properties").writeText(
            "#Sat Dec 26 10:00:00 CET 2026\naddress=FF\\:0B\\:0A\\:03\\:02\\:01\nenable_code=42\nerror_since=0\ngeneration=1\ninfo=CQgHBgUE\n" +
                "pairing_lost_at=0\nsensor_state=3\nserial=0M0001\nstart=500000000\nuid=AQIDBAUGBwg\\=\nunlock_count=3\nwarmup=60\nwear=20160\n"
        )
        File(folder, "0102030405060708.bin").writeBytes(byteArrayOf(1, 2, 3))

        assertThat(store().loadAll()).containsExactly(gen1)
        assertThat(store().loadState(gen1)).isEqualTo(byteArrayOf(1, 2, 3))
    }

    @Test
    fun aSensorFileIsReadInBothDirections() {
        val file = File(folder, "0102030405060708.properties")
        for ((sensor, values) in listOf(gen1 to gen1Values, gen2 to gen2Values)) {
            java(file, values)
            assertThat(store().loadAll()).containsExactly(sensor)

            store().save(sensor)
            assertThat(java(file)).isEqualTo(values)
        }
        assertThat(folder.list()?.toList()).containsExactly(file.name)
    }

    @Test
    fun theLinkStateIsReadInBothDirections() {
        val file = File(folder, "links.properties")
        java(file, linkValues)
        assertThat(store().loadLinks()).isEqualTo(links)

        store().saveLinks(links)
        assertThat(java(file)).isEqualTo(linkValues)
    }

    @Test
    fun theEmulatedSensorIsReadInBothDirections() {
        val file = File(dir, Libre2Emulator.SAVE_FILE)
        val start = NOW - 100 * Libre2Emulator.MINUTE_MS
        val values = mapOf(
            "number" to "2", "sensors" to "2", "glucose" to "1700000000000:45,1700000300000:",
            "0.uid" to "01004c32454d07e0", "0.start" to "0", "0.enableCode" to "0", "0.unlockCount" to "0", "0.removedAfter" to "5",
            "0.problems" to "", "0.offered" to "",
            "1.uid" to "02004c32454d07e0", "1.start" to "$start", "1.enableCode" to "77", "1.unlockCount" to "4", "1.pairedMinute" to "3",
            "1.failedFrom" to "9000", "1.problems" to "70:75,99:", "1.offered" to "61,62,75"
        )
        java(file, values)

        val emulator = emulator()

        assertThat(emulator.restored).isTrue()
        assertThat(emulator.sensorMinute()).isEqualTo(100)
        assertThat(emulator.control.saveState()).isTrue()
        assertThat(java(file)).isEqualTo(values)
    }

    private companion object {

        const val NOW = 1_800_000_000_000L
    }
}
