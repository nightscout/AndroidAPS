package app.aaps.plugins.dexcomg7.driver.identity

import app.aaps.plugins.dexcomg7.driver.G7CalibrationOutcome
import app.aaps.plugins.dexcomg7.driver.G7SentCalibration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The last value written to a sensor is kept across an app restart, and belongs to that sensor only.
 *
 * Test names here carry no comma: Kotlin/Native rejects one inside a backtick quoted name.
 */
class G7SensorStoreCalibrationTest {

    private class MemoryPrefs : G7SensorPrefs {
        val values = mutableMapOf<String, Any?>()
        override fun getString(key: String): String? = values[key] as? String
        override fun getLong(key: String, defaultValue: Long): Long = values[key] as? Long ?: defaultValue
        override fun getInt(key: String, defaultValue: Int): Int = values[key] as? Int ?: defaultValue
        override fun getBoolean(key: String, defaultValue: Boolean): Boolean = values[key] as? Boolean ?: defaultValue
        override fun contains(key: String): Boolean = values.containsKey(key)
        override fun edit(block: G7SensorPrefs.Editor.() -> Unit) {
            object : G7SensorPrefs.Editor {
                override fun putString(key: String, value: String?) {
                    values[key] = value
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

    private val working = G7SentCalibration(
        glucoseMgdl = 171,
        bloodAtMs = 1_700_000_000_000L,
        dexTimeSeconds = 259_200,
        outcome = G7CalibrationOutcome.Accepted("Accepted (34000100)", G7CalibrationOutcome.Progress.WORKING),
        stateReadsLeft = 2,
    )

    @Test
    fun `nothing is known before a value was written`() {
        val store = G7SensorStore(MemoryPrefs())
        store.saveLastMac("AA:BB:CC:DD:EE:01")
        assertNull(store.loadCalibration())
    }

    @Test
    fun `a saved value reads back as it was after a restart`() {
        val prefs = MemoryPrefs()
        G7SensorStore(prefs).apply {
            saveLastMac("AA:BB:CC:DD:EE:01")
            saveCalibration(working)
        }
        // A new store on the same file is what an app restart gives.
        assertEquals(working, G7SensorStore(prefs).loadCalibration())
    }

    @Test
    fun `the other answers read back too`() {
        val store = G7SensorStore(MemoryPrefs())
        store.saveLastMac("AA:BB:CC:DD:EE:01")
        val outcomes = listOf(
            G7CalibrationOutcome.Refused("Rejected"),
            G7CalibrationOutcome.Unknown("3400ff"),
            G7CalibrationOutcome.NotArrived,
        )
        for (outcome in outcomes) {
            val sent = working.copy(outcome = outcome, stateReadsLeft = 0)
            store.saveCalibration(sent)
            assertEquals(sent, store.loadCalibration())
        }
    }

    @Test
    fun `another sensor does not inherit the value`() {
        val store = G7SensorStore(MemoryPrefs())
        store.saveLastMac("AA:BB:CC:DD:EE:01")
        store.saveCalibration(working)
        store.saveLastMac("AA:BB:CC:DD:EE:02")
        assertNull(store.loadCalibration())
    }

    @Test
    fun `without a sensor MAC nothing is saved`() {
        val store = G7SensorStore(MemoryPrefs())
        store.saveCalibration(working)
        assertNull(store.loadCalibration())
    }

    @Test
    fun `a value that was never written is not kept`() {
        val store = G7SensorStore(MemoryPrefs())
        store.saveLastMac("AA:BB:CC:DD:EE:01")
        store.saveCalibration(working.copy(outcome = G7CalibrationOutcome.Pending))
        assertNull(store.loadCalibration())
    }

    @Test
    fun `a promoted sensor starts without a calibration`() {
        val store = G7SensorStore(MemoryPrefs())
        store.saveLastMac("AA:BB:CC:DD:EE:01")
        store.saveCalibration(working)
        val promoted = G7StoredSession(
            identity = G7SensorIdentity(pin = "1234", serial = "S2", gtin = null, rawGs1 = null),
            // No MAC: the old one stays in the file, so only the removal protects the new sensor.
            lastMac = null,
            lastDeviceName = "DXCM02",
            sharedKey = null,
        )
        store.adopt(promoted, sessionStartMs = 1_000L)
        assertNull(store.loadCalibration())
    }
}
