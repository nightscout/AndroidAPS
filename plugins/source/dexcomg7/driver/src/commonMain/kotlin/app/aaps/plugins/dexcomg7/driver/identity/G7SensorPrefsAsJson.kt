package app.aaps.plugins.dexcomg7.driver.identity

import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.concurrent.withLock
import app.aaps.plugins.dexcomg7.driver.G7Log
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/**
 * [G7SensorPrefs] as one JSON text, for a platform where the app's settings are the only store (iOS). One text holds one
 * file, so an [edit] is one write.
 *
 * @param read gives the text that is stored now
 * @param write stores a new text
 */
class G7SensorPrefsAsJson(private val read: () -> String, private val write: (String) -> Unit) : G7SensorPrefs {

    override fun getString(key: String): String? = value(key)?.contentOrNull
    override fun getLong(key: String, defaultValue: Long): Long = value(key)?.longOrNull ?: defaultValue
    override fun getInt(key: String, defaultValue: Int): Int = value(key)?.intOrNull ?: defaultValue
    override fun getBoolean(key: String, defaultValue: Boolean): Boolean = value(key)?.booleanOrNull ?: defaultValue
    override fun contains(key: String): Boolean = key in values()

    override fun edit(block: G7SensorPrefs.Editor.() -> Unit) = lock.withLock {
        val changed = values().toMutableMap()
        Changes(changed).block()
        write(JsonObject(changed).toString())
    }

    private fun value(key: String): JsonPrimitive? = values()[key] as? JsonPrimitive

    /** A text that cannot be read is an unknown sensor: the user pairs it again. The driver must start with it. */
    private fun values(): JsonObject = try {
        Json.parseToJsonElement(read()) as? JsonObject
    } catch (e: SerializationException) {
        // Without the exception: its message shows a part of the text, and that can be the key.
        G7Log.e("the stored sensor state cannot be read: ${e::class.simpleName}")
        null
    } ?: JsonObject(emptyMap())

    private class Changes(private val values: MutableMap<String, JsonElement>) : G7SensorPrefs.Editor {

        override fun putString(key: String, value: String?) = if (value == null) remove(key) else values.set(key, JsonPrimitive(value))
        override fun putLong(key: String, value: Long) = values.set(key, JsonPrimitive(value))
        override fun putInt(key: String, value: Int) = values.set(key, JsonPrimitive(value))
        override fun putBoolean(key: String, value: Boolean) = values.set(key, JsonPrimitive(value))
        override fun remove(key: String) {
            values.remove(key)
        }

        override fun clear() = values.clear()
    }

    private companion object {

        /**
         * One for all files. The driver and the screens each open a file with an object of their own, and an edit reads
         * the whole text, changes it and writes it back. An edit is short.
         */
        val lock = AapsLock()
    }
}
