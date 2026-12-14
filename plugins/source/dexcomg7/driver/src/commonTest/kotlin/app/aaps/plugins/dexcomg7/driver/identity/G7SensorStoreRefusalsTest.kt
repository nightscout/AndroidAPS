package app.aaps.plugins.dexcomg7.driver.identity

import app.aaps.plugins.dexcomg7.driver.session.G7AuthRefusals
import kotlin.test.Test
import kotlin.test.assertEquals

/** The refusal count is kept in the slot store, so it outlives a session and an app restart. */
class G7SensorStoreRefusalsTest {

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

    @Test
    fun `nothing stored reads as no refusals`() {
        assertEquals(G7AuthRefusals(), G7SensorStore(MemoryPrefs()).loadAuthRefusals())
    }

    @Test
    fun `a saved count reads back in a new store on the same file`() {
        val prefs = MemoryPrefs()
        val saved = G7AuthRefusals(address = "AA:BB:CC:DD:EE:FF", count = 2, lastAtMs = 123L, lastWithSavedKey = true)
        G7SensorStore(prefs).saveAuthRefusals(saved)
        assertEquals(saved, G7SensorStore(prefs).loadAuthRefusals())
    }

    @Test
    fun `a cleared count leaves no keys behind`() {
        val prefs = MemoryPrefs()
        val store = G7SensorStore(prefs)
        store.saveAuthRefusals(G7AuthRefusals(address = "AA:BB:CC:DD:EE:FF", count = 3, lastAtMs = 1L))
        store.saveAuthRefusals(G7AuthRefusals())
        assertEquals(emptyMap(), prefs.values)
    }
}
