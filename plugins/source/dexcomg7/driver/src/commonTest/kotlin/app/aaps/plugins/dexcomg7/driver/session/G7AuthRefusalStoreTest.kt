package app.aaps.plugins.dexcomg7.driver.session

import app.aaps.plugins.dexcomg7.driver.identity.G7SensorPrefs
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorStore
import kotlin.test.Test
import kotlin.test.assertEquals

/** The refusal count is kept in a file of its own, so it outlives a session, an app restart and a change of the slot. */
class G7AuthRefusalStoreTest {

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

    private val mac = "AA:BB:CC:DD:EE:FF"
    private val saved = G7AuthRefusals(count = 2, lastAtMs = 123L, lastWithSavedKey = true, lastCode = "1234", userStarted = true)

    @Test
    fun `nothing stored reads as no refusals`() {
        assertEquals(G7AuthRefusals(), G7AuthRefusalStore(MemoryPrefs()).load(mac))
    }

    @Test
    fun `a saved count reads back in a new store on the same file`() {
        val prefs = MemoryPrefs()
        G7AuthRefusalStore(prefs).save(mac, saved)
        assertEquals(saved, G7AuthRefusalStore(prefs).load(mac))
        assertEquals(saved, G7AuthRefusalStore(prefs).load(mac.lowercase()))
        G7AuthRefusalStore(prefs).save(mac, saved.copy(lastCode = null))
        assertEquals(saved.copy(lastCode = null), G7AuthRefusalStore(prefs).load(mac))
    }

    @Test
    fun `each sensor has its own count`() {
        val store = G7AuthRefusalStore(MemoryPrefs())
        store.save(mac, saved)
        assertEquals(G7AuthRefusals(), store.load("11:22:33:44:55:66"))
        store.save("11:22:33:44:55:66", saved.copy(count = 1))
        assertEquals(saved, store.load(mac))
    }

    /** Cancel pre-soak wipes the slot. The sensor does not forget its refusals then, and neither do we. */
    @Test
    fun `the count is not in the files of the sensor slots`() {
        val files = listOf(G7SensorStore.prefsFileName(null), G7SensorStore.prefsFileName("staging"))
        assertEquals(false, G7AuthRefusalStore.PREFS_FILE in files)
    }

    @Test
    fun `a cleared count leaves no keys behind`() {
        val prefs = MemoryPrefs()
        val store = G7AuthRefusalStore(prefs)
        store.save(mac, saved)
        store.save(mac, G7AuthRefusals())
        assertEquals(emptyMap(), prefs.values)
    }
}
