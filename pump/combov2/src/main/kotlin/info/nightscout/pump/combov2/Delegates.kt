package info.nightscout.pump.combov2

import app.aaps.core.interfaces.sharedPreferences.KeyValueStore
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty
import kotlinx.coroutines.runBlocking

/*

These classes allow to combine SP values with Kotlin delegates like this:

    private var myValue: String
        by SPDelegateString(sp, "myValueKey", "default-value")

Then, accessing myValue works by simply using the Kotlin setters & getters:

    val value = myValue // reading from sp
    myValue = "newvalue" // writing to sp

*/

/**
 * [KeyValueStore.editAndSave] for a caller that cannot suspend. comboctl needs its state on the disk when the setter
 * returns, and it runs on a background thread. Android only, as this whole driver.
 */
internal fun KeyValueStore.editAndSaveNow(block: KeyValueStore.Editor.() -> Unit) = runBlocking { editAndSave(block) }

class SPDelegateBoolean(
    private val sp: KeyValueStore,
    private val key: String,
    private val defaultValue: Boolean = false
) : ReadWriteProperty<Any, Boolean> {

    override fun getValue(thisRef: Any, property: KProperty<*>) =
        sp.getBoolean(key, defaultValue)

    override fun setValue(thisRef: Any, property: KProperty<*>, value: Boolean) =
        sp.edit { putBoolean(key, value) }
}

class SPDelegateDouble(
    private val sp: KeyValueStore,
    private val key: String,
    private val defaultValue: Double = 0.0
) : ReadWriteProperty<Any, Double> {

    override fun getValue(thisRef: Any, property: KProperty<*>) =
        sp.getDouble(key, defaultValue)

    override fun setValue(thisRef: Any, property: KProperty<*>, value: Double) =
        sp.edit { putDouble(key, value) }
}

class SPDelegateLong(
    private val sp: KeyValueStore,
    private val key: String,
    private val defaultValue: Long = 0
) : ReadWriteProperty<Any, Long> {

    override fun getValue(thisRef: Any, property: KProperty<*>) =
        sp.getLong(key, defaultValue)

    override fun setValue(thisRef: Any, property: KProperty<*>, value: Long) =
        sp.edit { putLong(key, value) }
}

class SPDelegateInt(
    private val sp: KeyValueStore,
    private val key: String,
    private val defaultValue: Int = 0
) : ReadWriteProperty<Any, Int> {

    override fun getValue(thisRef: Any, property: KProperty<*>) =
        sp.getInt(key, defaultValue)

    override fun setValue(thisRef: Any, property: KProperty<*>, value: Int) =
        sp.edit { putInt(key, value) }
}

class SPDelegateString(
    private val sp: KeyValueStore,
    private val key: String,
    private val defaultValue: String = "",
    private val commit: Boolean = false
) : ReadWriteProperty<Any, String> {

    override fun getValue(thisRef: Any, property: KProperty<*>) =
        sp.getString(key, defaultValue)

    override fun setValue(thisRef: Any, property: KProperty<*>, value: String) =
        if (commit) sp.editAndSaveNow { putString(key, value) } else sp.edit { putString(key, value) }
}
