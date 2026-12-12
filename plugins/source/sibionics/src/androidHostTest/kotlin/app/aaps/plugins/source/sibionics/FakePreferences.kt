package app.aaps.plugins.source.sibionics

import app.aaps.core.keys.interfaces.BooleanNonPreferenceKey
import app.aaps.core.keys.interfaces.DoubleNonPreferenceKey
import app.aaps.core.keys.interfaces.IntNonPreferenceKey
import app.aaps.core.keys.interfaces.LongNonPreferenceKey
import app.aaps.core.keys.interfaces.NonPreferenceKey
import app.aaps.core.keys.interfaces.Preferences
import org.mockito.Mockito.mock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class FakePreferences {
    val store = ConcurrentHashMap<String, String>()
    val getCalls = AtomicInteger()

    val prefs: Preferences = mock(Preferences::class.java) { invocation ->
        val key = invocation.arguments.firstOrNull() as? NonPreferenceKey
        when (invocation.method.name) {
            "get", "getIfExists" -> {
                getCalls.incrementAndGet()
                val stored = store[key?.key]
                if (stored == null && invocation.method.name == "getIfExists") {
                    null
                } else {
                    val fallback = key?.javaClass?.methods
                        ?.firstOrNull { it.name == "getDefaultValue" }
                        ?.invoke(key)
                    val raw: Any? = stored ?: fallback
                    when (key) {
                        is BooleanNonPreferenceKey -> (raw as? String)?.toBooleanStrictOrNull() ?: raw as? Boolean ?: key.defaultValue
                        is DoubleNonPreferenceKey -> (raw as? String)?.toDoubleOrNull() ?: raw as? Double ?: key.defaultValue
                        is IntNonPreferenceKey -> (raw as? String)?.toIntOrNull() ?: raw as? Int ?: key.defaultValue
                        is LongNonPreferenceKey -> (raw as? String)?.toLongOrNull() ?: raw as? Long ?: key.defaultValue
                        else -> raw?.toString().orEmpty()
                    }
                }
            }

            "put" -> {
                if (key != null) store[key.key] = invocation.arguments[1].toString()
                null
            }

            else -> null
        }
    }
}
