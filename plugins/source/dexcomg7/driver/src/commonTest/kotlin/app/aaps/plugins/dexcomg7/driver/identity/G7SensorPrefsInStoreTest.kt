package app.aaps.plugins.dexcomg7.driver.identity

import app.aaps.core.interfaces.sharedPreferences.KeyValueStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The sensor's private file inside the store of all settings (iOS). */
class G7SensorPrefsInStoreTest {

    private class MemoryStore : KeyValueStore {

        val values = mutableMapOf<String, Any>()

        private val editor = object : KeyValueStore.Editor {
            override fun clear() = values.clear()
            override fun remove(key: String) = Unit.also { values.remove(key) }
            override fun putBoolean(key: String, value: Boolean) = values.set(key, value)
            override fun putDouble(key: String, value: Double) = values.set(key, value)
            override fun putLong(key: String, value: Long) = values.set(key, value)
            override fun putInt(key: String, value: Int) = values.set(key, value)
            override fun putString(key: String, value: String) = values.set(key, value)
        }

        override fun edit(commit: Boolean, block: KeyValueStore.Editor.() -> Unit) = editor.block()
        override fun getAll(): Map<String, *> = values.toMap()
        override fun clear() = editor.clear()
        override fun contains(key: String): Boolean = key in values
        override fun remove(key: String) = editor.remove(key)
        override fun getString(key: String, defaultValue: String): String = values[key] as? String ?: defaultValue
        override fun getStringOrNull(key: String, defaultValue: String?): String? = values[key] as? String ?: defaultValue
        override fun getBoolean(key: String, defaultValue: Boolean): Boolean = values[key] as? Boolean ?: defaultValue
        override fun getDouble(key: String, defaultValue: Double): Double = values[key] as? Double ?: defaultValue
        override fun getInt(key: String, defaultValue: Int): Int = values[key] as? Int ?: defaultValue
        override fun getLong(key: String, defaultValue: Long): Long = values[key] as? Long ?: defaultValue
        override fun putString(key: String, value: String) = editor.putString(key, value)
        override fun putBoolean(key: String, value: Boolean) = editor.putBoolean(key, value)
        override fun putDouble(key: String, value: Double) = editor.putDouble(key, value)
        override fun putInt(key: String, value: Int) = editor.putInt(key, value)
        override fun putLong(key: String, value: Long) = editor.putLong(key, value)
        override fun incInt(key: String) = putInt(key, getInt(key, 0) + 1)
        override fun incLong(key: String) = putLong(key, getLong(key, 0L) + 1L)
    }

    private val store = MemoryStore()
    private val main = G7SensorPrefsInStore(store, "sensor")
    private val presoak = G7SensorPrefsInStore(store, "sensor_staging")

    @Test
    fun `every kind of value is read back`() {
        main.edit {
            putString("text", "a")
            putLong("long", 5L)
            putInt("int", 6)
            putBoolean("flag", true)
        }

        assertEquals("a", main.getString("text"))
        assertEquals(5L, main.getLong("long", 0L))
        assertEquals(6, main.getInt("int", 0))
        assertTrue(main.getBoolean("flag", false))
        assertTrue(main.contains("flag"))
    }

    @Test
    fun `a text of null removes the key`() {
        main.edit { putString("text", "a") }
        main.edit { putString("text", null) }

        assertFalse(main.contains("text"))
        assertNull(main.getString("text"))
    }

    @Test
    fun `clear leaves the other sensor and the settings of the app`() {
        store.putString("setting", "s")
        main.edit { putString("text", "a") }
        presoak.edit { putString("text", "b") }

        main.edit { clear() }

        assertNull(main.getString("text"))
        assertEquals("b", presoak.getString("text"))
        assertEquals("s", store.getString("setting", ""))
    }
}
