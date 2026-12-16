package app.aaps.plugins.source.libre2

import android.content.Context
import app.aaps.core.interfaces.configuration.Config
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import java.io.File

class Libre2SensorStoreTest {

    @TempDir lateinit var dir: File

    private fun store() = Libre2SensorStore(mock<Context> { on { filesDir } doReturn dir }, mock<Config>())

    @Test
    fun sensorSurvivesSaveAndLoad() {
        val sensor = Libre2Sensor(
            uid = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8),
            info = byteArrayOf(9, 8, 7, 6, 5, 4),
            generation = 2,
            serial = "3QKE7HNJM28",
            start = 500_000_000L,
            address = "FF:0B:0A:03:02:01",
            enableCode = 42,
            unlockCount = 3,
            provisioning = ByteArray(12) { it.toByte() },
            sensorState = 3
        )
        store().save(sensor)

        assertThat(store().loadAll()).containsExactly(sensor)
    }

    @Test
    fun linksSurviveSaveAndLoad() {
        assertThat(store().loadLinks()).isEqualTo(Libre2Links())
        val links = Libre2Links(
            storing = "0M0001",
            storingFrom = 4_000L,
            lastGood = mapOf("0M0001" to 1_000L, "0M0002" to 2_000L),
            lastFrame = mapOf("0M0001" to 3_000L),
            removedStarts = mapOf("0M0003" to 500_000_000L),
            endingNotified = setOf("0M0001", "0M0002")
        )
        store().saveLinks(links)
        assertThat(store().loadLinks()).isEqualTo(links)
    }

    @Test
    fun aDamagedSensorFileIsSkipped() {
        val sensor = Libre2Sensor(uid = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8), info = byteArrayOf(9, 8, 7, 6, 5, 4), generation = 1, serial = "0M0001")
        store().save(sensor)
        val folder = dir.walk().first { it.name.endsWith(".properties") }.parentFile
        File(folder, "0000000000000000.properties").writeText("serial=0M0002\n")

        assertThat(store().loadAll()).containsExactly(sensor)
    }

    @Test
    fun theLinksFileIsNotLoadedAsASensor() {
        val sensor = Libre2Sensor(uid = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8), info = byteArrayOf(9, 8, 7, 6, 5, 4), generation = 1, serial = "0M0001")
        store().save(sensor)
        store().saveLinks(Libre2Links(storing = "0M0001", lastFrame = mapOf("0M0001" to 3_000L)))

        assertThat(store().loadAll()).containsExactly(sensor)
    }

    @Test
    fun savingTheSameSensorAgainUpdatesItWithoutAddingADuplicate() {
        val sensor = Libre2Sensor(
            uid = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8),
            info = ByteArray(6),
            generation = 1,
            serial = "SENSOR1",
            sensorState = 2
        )
        val store = store()
        store.save(sensor)
        store.saveState(sensor, byteArrayOf(1, 2, 3))
        val scannedAgain = sensor.copy(
            uid = sensor.uid.copyOf(),
            info = sensor.info.copyOf(),
            sensorState = 3,
            address = "FF:0B:0A:03:02:01"
        )

        assertThat(sensor.sameSensor(scannedAgain.uid)).isTrue()
        store.save(scannedAgain)

        assertThat(store().loadAll()).containsExactly(scannedAgain)
        assertThat(store().loadState(scannedAgain)).isEqualTo(byteArrayOf(1, 2, 3))
    }

    @Test
    fun removingOneSensorKeepsTheOtherSensorAndItsState() {
        val store = store()
        val first = Libre2Sensor(uid = ByteArray(8), info = ByteArray(6), generation = 1, serial = "X", unlockCount = 4)
        val second = first.copy(uid = ByteArray(8) { 1 }, serial = "Y", unlockCount = 10)
        store.save(first)
        store.save(second)
        store.saveState(first, byteArrayOf(1, 2, 3))
        store.saveState(second, byteArrayOf(4, 5, 6))

        val reloaded = store()
        assertThat(reloaded.loadAll()).containsExactly(first, second)
        assertThat(reloaded.loadState(first)).isEqualTo(byteArrayOf(1, 2, 3))
        assertThat(reloaded.loadState(second)).isEqualTo(byteArrayOf(4, 5, 6))
        reloaded.save(first.copy(unlockCount = 5))
        assertThat(store.loadAll()).containsExactly(first.copy(unlockCount = 5), second)
        reloaded.remove(first)

        assertThat(store.loadAll()).containsExactly(second)
        assertThat(store.loadState(first)).isNull()
        assertThat(store.loadState(second)).isEqualTo(byteArrayOf(4, 5, 6))
    }

    @Test
    fun migratesTheExistingSensorAndStateWithoutLosingAnotherSensor() {
        val first = Libre2Sensor(uid = ByteArray(8), info = ByteArray(6), generation = 1, serial = "X", unlockCount = 7)
        val second = first.copy(uid = ByteArray(8) { 1 }, serial = "Y")
        val store = store()
        store.save(first)
        store.saveState(first, byteArrayOf(1, 2, 3))
        val files = File(dir, "libre2")
        assertThat(File(files, "0000000000000000.properties").renameTo(File(files, "sensor.properties"))).isTrue()
        assertThat(File(files, "0000000000000000.bin").renameTo(File(files, "state.bin"))).isTrue()
        store.save(second)
        store.saveState(second, byteArrayOf(4, 5, 6))

        assertThat(store.loadAll()).containsExactly(first, second)
        assertThat(store.loadState(first)).isEqualTo(byteArrayOf(1, 2, 3))
        assertThat(store.loadState(second)).isEqualTo(byteArrayOf(4, 5, 6))
        assertThat(File(files, "sensor.properties").exists()).isFalse()
        assertThat(File(files, "state.bin").exists()).isFalse()
        assertThat(store().loadAll()).containsExactly(first, second)
    }

    @Test
    fun samePairingIsTrueOnlyForTheSameAddressCodeAndProvisioning() {
        val gen2 = Libre2Sensor(
            uid = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8),
            info = ByteArray(6),
            generation = 2,
            serial = "3QKE7HNJM28",
            address = "FF:0B:0A:03:02:01",
            provisioning = ByteArray(12) { it.toByte() }
        )
        // Other values, such as the unlock count or the sensor state, do not change the pairing.
        assertThat(gen2.samePairing(gen2.copy(unlockCount = 5, sensorState = 3, provisioning = ByteArray(12) { it.toByte() }))).isTrue()
        // A new NFC pairing of a Libre 2 Plus gives new provisioning, often with the same address.
        assertThat(gen2.samePairing(gen2.copy(provisioning = ByteArray(12) { (it + 1).toByte() }))).isFalse()
        assertThat(gen2.samePairing(gen2.copy(address = null))).isFalse()

        val gen1 = gen2.copy(generation = 1, provisioning = null, enableCode = 100)
        assertThat(gen1.samePairing(gen1.copy(unlockCount = 7))).isTrue()
        // A new NFC pairing of a Libre 2 gives a new enable code.
        assertThat(gen1.samePairing(gen1.copy(enableCode = 200))).isFalse()
    }

    @Test
    fun linkEndIsWearEndPlusMargin() {
        val sensor = Libre2Sensor(ByteArray(8), ByteArray(6), 2, "S", start = 500_000_000L, wearMinutes = 15 * 24 * 60)

        assertThat(sensor.linkEndMillis())
            .isEqualTo(Libre2Readings.startMillis(500_000_000L) + 15 * 24 * 60 * 60_000L + Libre2Sensor.LINK_END_MARGIN_MS)
    }

    @Test
    fun linkEndIsUnknownWithoutStart() {
        assertThat(Libre2Sensor(ByteArray(8), ByteArray(6), 2, "S").linkEndMillis()).isNull()
    }
}
