package app.aaps.plugins.dexcomg7.driver

import app.aaps.core.interfaces.pump.ble.BleCentral
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.plugins.dexcomg7.driver.gatt.G7GattClient
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorIdentity
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorPrefs
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorStore
import app.aaps.plugins.dexcomg7.driver.identity.G7StoredSession
import app.aaps.plugins.dexcomg7.driver.oem.OemDeviceProfile
import app.aaps.plugins.dexcomg7.driver.scan.G7BleScanner
import app.aaps.plugins.dexcomg7.driver.scan.G7BleScannerStub
import app.aaps.plugins.dexcomg7.driver.session.G7AuthRefusalPolicy
import app.aaps.plugins.dexcomg7.driver.session.G7AuthRefusalStore
import app.aaps.plugins.dexcomg7.driver.session.G7AuthRefusals
import app.aaps.plugins.dexcomg7.driver.session.G7CpuLease
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock

/**
 * The real driver's own state, run on every platform the module builds for.
 *
 * Nothing here needs a radio: it is the part of the driver that decides.
 * The three things the move replaced - the lock, the counter and the clock - are all exercised.
 *
 * No test here connects. The fake platform's GATT client throws if it is ever asked for, so a test
 * that started a session by accident would say so instead of hanging on a radio that is not there.
 */
class G7CgmDriverRealSharedTest {

    @Test
    fun `a fresh driver has no session and no store`() {
        val driver = G7CgmDriverReal()
        assertNull(driver.sensorStore())
        assertFalse(driver.isSessionUp())
        assertEquals(G7WarmupState.Phase.IDLE, driver.warmupState().phase)
        assertNull(driver.lastCalibrationOutcome())
        assertFalse(driver.calibrationPending())
        driver.shutdown()
    }

    @Test
    fun `attach gives the slot its own store file and one refusal count to both`() {
        val platform = FakePlatform()
        val production = G7CgmDriverReal()
        val staging = G7CgmDriverReal(storeNamespace = "staging")
        production.attach(platform)
        staging.attach(platform)
        assertNotNull(production.sensorStore())
        assertNotNull(staging.sensorStore())
        assertEquals(
            listOf(
                G7SensorStore.prefsFileName(null),
                G7AuthRefusalStore.PREFS_FILE,
                G7SensorStore.prefsFileName("staging"),
                G7AuthRefusalStore.PREFS_FILE,
            ),
            platform.prefsAsked,
        )
        production.shutdown()
        staging.shutdown()
    }

    @Test
    fun `a promotion points the instance at the production file under its own link`() {
        val platform = FakePlatform()
        val staging = G7CgmDriverReal(storeNamespace = "staging")
        staging.attach(platform)
        staging.saveIdentity(G7SensorIdentity(pin = "1234"))
        staging.rebindStore(null)
        assertEquals(G7SensorStore.prefsFileName(null), platform.prefsAsked.last())
        // The production file is a different file, so the staging PIN is not in it.
        assertNull(staging.sensorStore()?.load()?.identity?.pin)
        staging.shutdown()
    }

    @Test
    fun `a pre-soak sensor is never calibrated`() {
        val driver = G7CgmDriverReal(storeNamespace = "staging")
        driver.attach(FakePlatform())
        assertFalse(driver.offerCalibration(glucoseMgdl = 120, bloodAtMs = nowMs()))
        assertNull(driver.lastCalibrationOutcome())
        driver.shutdown()
    }

    @Test
    fun `the watch driver is never calibrated and its slot cannot feed the loop`() {
        val driver = G7CgmDriverReal(storeNamespace = "watch", displaySlot = G7DisplaySlot.WATCH)
        driver.attach(FakePlatform())
        assertFalse(driver.offerCalibration(glucoseMgdl = 120, bloodAtMs = nowMs()))
        assertNull(driver.lastCalibrationOutcome())
        assertFalse(driver.displaySlot.mayFeedLoop)
        driver.shutdown()
    }

    @Test
    fun `only the phone slot keeps the library auth byte`() {
        assertNull(G7DisplaySlot.PHONE.authSlotOverride)
        assertEquals(3, G7DisplaySlot.WATCH.authSlotOverride)
        assertTrue(G7DisplaySlot.PHONE.mayFeedLoop)
        assertEquals(G7DisplaySlot.PHONE, G7GlucoseSample(mgdl = 100.0, timestampMs = 1L).displaySlot)
    }

    @Test
    fun `a fingerstick is refused while there is no session`() {
        val driver = G7CgmDriverReal()
        driver.attach(FakePlatform())
        assertFalse(driver.offerCalibration(glucoseMgdl = 120, bloodAtMs = nowMs()))
        assertFalse(driver.calibrationPending())
        driver.shutdown()
    }

    @Test
    fun `nothing is resumed when the store is empty`() {
        val driver = G7CgmDriverReal()
        driver.attach(FakePlatform())
        assertFalse(driver.resumeStoredSession())
        driver.shutdown()
    }

    @Test
    fun `nothing is resumed when the stored session has no key`() {
        val platform = FakePlatform()
        val driver = G7CgmDriverReal()
        driver.attach(platform)
        driver.saveIdentity(G7SensorIdentity(pin = "1234"))
        driver.sensorStore()?.saveLastMac("AA:BB:CC:DD:EE:FF")
        assertFalse(driver.resumeStoredSession())
        driver.shutdown()
    }

    @Test
    fun `a sensor that refused us too often is not resumed and says why`() {
        val platform = FakePlatform()
        val driver = G7CgmDriverReal()
        driver.attach(platform)
        val store = assertNotNull(driver.sensorStore())
        // A session that would resume: code, MAC and key are all there.
        store.saveIdentity(G7SensorIdentity(pin = "1234"))
        store.saveLastMac("AA:BB:CC:DD:EE:FF")
        store.saveSharedKey(ByteArray(16) { it.toByte() })
        G7AuthRefusalStore(platform.sensorPrefs(G7AuthRefusalStore.PREFS_FILE)).save(
            "AA:BB:CC:DD:EE:FF",
            G7AuthRefusals(count = G7AuthRefusalPolicy.MAX_REFUSALS_IN_A_ROW, lastAtMs = nowMs()),
        )
        // No GATT client is asked for: the fake platform would throw if it were.
        assertFalse(driver.resumeStoredSession())
        val state = driver.warmupState()
        assertEquals(G7WarmupState.Phase.FAILED, state.phase)
        assertEquals(G7AuthRefusalPolicy.MESSAGE_LOCKED, state.message)
        driver.shutdown()
    }

    @Test
    fun `scan start and stop reach the scanner`() {
        val platform = FakePlatform()
        val driver = G7CgmDriverReal()
        driver.attach(platform)
        driver.startScan { }
        assertTrue(platform.scanner.isScanning())
        driver.stopScan()
        assertFalse(platform.scanner.isScanning())
        driver.shutdown()
    }

    @Test
    fun `shutdown can be called twice`() {
        val driver = G7CgmDriverReal()
        driver.attach(FakePlatform())
        driver.shutdown()
        driver.shutdown()
        assertFalse(driver.isSessionUp())
    }

    private fun nowMs(): Long = Clock.System.now().toEpochMilliseconds()

    /** A host with a store and a scanner, and nothing that needs a radio. */
    internal class FakePlatform : G7Platform {

        val prefsAsked = mutableListOf<String>()
        val scanner = G7BleScannerStub()
        private val files = mutableMapOf<String, FakePrefs>()

        override fun sensorPrefs(fileName: String): G7SensorPrefs {
            prefsAsked += fileName
            return files.getOrPut(fileName) { FakePrefs() }
        }

        override val central: BleCentral = EmulatedBleCentral()

        override fun scanner(hint: G7StoredSession?, slot: String): G7BleScanner = scanner

        override fun gattClient(profile: OemDeviceProfile): G7GattClient =
            throw IllegalStateException("a test asked for a GATT client; no test here connects")

        override fun cpuLease(slot: String): G7CpuLease = NoLease

        private object NoLease : G7CpuLease {

            override fun hold(maxMillis: Long): G7CpuLease.Hold? = null
        }
    }

    /** In memory [G7SensorPrefs]. A null string removes the key, as the real ones do. */
    private class FakePrefs : G7SensorPrefs {

        private val values = mutableMapOf<String, Any>()

        override fun getString(key: String): String? = values[key] as? String

        override fun getLong(key: String, defaultValue: Long): Long = values[key] as? Long ?: defaultValue

        override fun getInt(key: String, defaultValue: Int): Int = values[key] as? Int ?: defaultValue

        override fun getBoolean(key: String, defaultValue: Boolean): Boolean =
            values[key] as? Boolean ?: defaultValue

        override fun contains(key: String): Boolean = values.containsKey(key)

        override fun edit(block: G7SensorPrefs.Editor.() -> Unit) {
            object : G7SensorPrefs.Editor {
                override fun putString(key: String, value: String?) {
                    if (value == null) values.remove(key) else values[key] = value
                }

                override fun putLong(key: String, value: Long) {
                    values[key] = value
                }

                override fun putInt(key: String, value: Int) {
                    values[key] = value
                }

                override fun putBoolean(key: String, value: Boolean) {
                    values[key] = value
                }

                override fun remove(key: String) {
                    values.remove(key)
                }

                override fun clear() {
                    values.clear()
                }
            }.block()
        }
    }
}
