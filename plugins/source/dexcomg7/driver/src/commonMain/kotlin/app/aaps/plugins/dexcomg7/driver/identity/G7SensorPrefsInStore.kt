package app.aaps.plugins.dexcomg7.driver.identity

import app.aaps.core.interfaces.sharedPreferences.KeyValueStore

/**
 * [G7SensorPrefs] inside the app's own settings store, for a platform that has no other private file (iOS). Each key
 * gets the name of the file in front of it.
 *
 * The pairing code and the key still do not leave the phone: a settings export takes only the names that AAPS knows as
 * settings, and these are not.
 */
class G7SensorPrefsInStore(private val store: KeyValueStore, fileName: String) : G7SensorPrefs {

    private val prefix = "$fileName/"

    override fun getString(key: String): String? = store.getStringOrNull(prefix + key, null)
    override fun getLong(key: String, defaultValue: Long): Long = store.getLong(prefix + key, defaultValue)
    override fun getInt(key: String, defaultValue: Int): Int = store.getInt(prefix + key, defaultValue)
    override fun getBoolean(key: String, defaultValue: Boolean): Boolean = store.getBoolean(prefix + key, defaultValue)
    override fun contains(key: String): Boolean = store.contains(prefix + key)

    override fun edit(block: G7SensorPrefs.Editor.() -> Unit) = store.edit { InStore(this).block() }

    private inner class InStore(private val editor: KeyValueStore.Editor) : G7SensorPrefs.Editor {

        override fun putString(key: String, value: String?) = if (value == null) editor.remove(prefix + key) else editor.putString(prefix + key, value)
        override fun putLong(key: String, value: Long) = editor.putLong(prefix + key, value)
        override fun putInt(key: String, value: Int) = editor.putInt(prefix + key, value)
        override fun putBoolean(key: String, value: Boolean) = editor.putBoolean(prefix + key, value)
        override fun remove(key: String) = editor.remove(prefix + key)

        /** Only the keys of this file: the store holds all settings of the app. */
        override fun clear() = store.getAll().keys.filter { it.startsWith(prefix) }.forEach { editor.remove(it) }
    }
}
