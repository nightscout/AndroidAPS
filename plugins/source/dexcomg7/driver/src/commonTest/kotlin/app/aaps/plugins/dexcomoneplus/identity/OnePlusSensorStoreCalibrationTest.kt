package app.aaps.plugins.dexcomoneplus.identity

import app.aaps.plugins.dexcomoneplus.OnePlusCalibrationOutcome
import app.aaps.plugins.dexcomoneplus.OnePlusSentCalibration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The last value written to a sensor is kept across an app restart, and belongs to that sensor only.
 *
 * Test names here carry no comma: Kotlin/Native rejects one inside a backtick quoted name.
 */
class OnePlusSensorStoreCalibrationTest {

    private class MemoryPrefs : OnePlusSensorPrefs {
        val values = mutableMapOf<String, Any?>()
        override fun getString(key: String): String? = values[key] as? String
        override fun getLong(key: String, defaultValue: Long): Long = values[key] as? Long ?: defaultValue
        override fun getInt(key: String, defaultValue: Int): Int = values[key] as? Int ?: defaultValue
        override fun getBoolean(key: String, defaultValue: Boolean): Boolean = values[key] as? Boolean ?: defaultValue
        override fun contains(key: String): Boolean = values.containsKey(key)
        override fun edit(block: OnePlusSensorPrefs.Editor.() -> Unit) {
            object : OnePlusSensorPrefs.Editor {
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

    private val working = OnePlusSentCalibration(
        glucoseMgdl = 171,
        bloodAtMs = 1_700_000_000_000L,
        dexTimeSeconds = 259_200,
        outcome = OnePlusCalibrationOutcome.Accepted("Accepted (34000100)", OnePlusCalibrationOutcome.Progress.WORKING),
        stateReadsLeft = 2,
    )

    @Test
    fun `nothing is known before a value was written`() {
        val store = OnePlusSensorStore(MemoryPrefs())
        store.saveLastMac("AA:BB:CC:DD:EE:01")
        assertNull(store.loadCalibration())
    }

    @Test
    fun `a saved value reads back as it was after a restart`() {
        val prefs = MemoryPrefs()
        OnePlusSensorStore(prefs).apply {
            saveLastMac("AA:BB:CC:DD:EE:01")
            saveCalibration(working)
        }
        // A new store on the same file is what an app restart gives.
        assertEquals(working, OnePlusSensorStore(prefs).loadCalibration())
    }

    @Test
    fun `the other answers read back too`() {
        val store = OnePlusSensorStore(MemoryPrefs())
        store.saveLastMac("AA:BB:CC:DD:EE:01")
        val outcomes = listOf(
            OnePlusCalibrationOutcome.Refused("Rejected"),
            OnePlusCalibrationOutcome.Unknown("3400ff"),
            OnePlusCalibrationOutcome.NotArrived,
        )
        for (outcome in outcomes) {
            val sent = working.copy(outcome = outcome, stateReadsLeft = 0)
            store.saveCalibration(sent)
            assertEquals(sent, store.loadCalibration())
        }
    }

    @Test
    fun `another sensor does not inherit the value`() {
        val store = OnePlusSensorStore(MemoryPrefs())
        store.saveLastMac("AA:BB:CC:DD:EE:01")
        store.saveCalibration(working)
        store.saveLastMac("AA:BB:CC:DD:EE:02")
        assertNull(store.loadCalibration())
    }

    @Test
    fun `without a sensor MAC nothing is saved`() {
        val store = OnePlusSensorStore(MemoryPrefs())
        store.saveCalibration(working)
        assertNull(store.loadCalibration())
    }

    @Test
    fun `a value that was never written is not kept`() {
        val store = OnePlusSensorStore(MemoryPrefs())
        store.saveLastMac("AA:BB:CC:DD:EE:01")
        store.saveCalibration(working.copy(outcome = OnePlusCalibrationOutcome.Pending))
        assertNull(store.loadCalibration())
    }

    @Test
    fun `a promoted sensor starts without a calibration`() {
        val store = OnePlusSensorStore(MemoryPrefs())
        store.saveLastMac("AA:BB:CC:DD:EE:01")
        store.saveCalibration(working)
        val promoted = OnePlusStoredSession(
            identity = OnePlusSensorIdentity(pin = "1234", serial = "S2", gtin = null, rawGs1 = null),
            // No MAC: the old one stays in the file, so only the removal protects the new sensor.
            lastMac = null,
            lastDeviceName = "DXCM02",
            sharedKey = null,
        )
        store.adopt(promoted, sessionStartMs = 1_000L)
        assertNull(store.loadCalibration())
    }
}
