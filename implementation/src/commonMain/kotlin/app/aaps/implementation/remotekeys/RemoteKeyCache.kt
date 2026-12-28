package app.aaps.implementation.remotekeys

import app.aaps.core.keys.interfaces.Preferences
import app.aaps.implementation.remotekeys.keys.RemoteKeyStringKey

/**
 * Where [RemoteKeyFetcher] keeps a file, as text. One value per source id.
 *
 * It is this small so the tests can keep the files in a map instead of a full [Preferences].
 */
internal interface RemoteKeyCache {

    fun read(id: String): String?
    fun write(id: String, value: String)
    fun remove(id: String)
}

/** The settings of the phone, under [RemoteKeyStringKey.Payload]. */
internal class PreferencesRemoteKeyCache(private val preferences: Preferences) : RemoteKeyCache {

    override fun read(id: String): String? =
        preferences.getIfExists(RemoteKeyStringKey.Payload, id)?.takeIf { it.isNotEmpty() }

    override fun write(id: String, value: String) {
        preferences.put(RemoteKeyStringKey.Payload, id, value = value)
    }

    override fun remove(id: String) {
        preferences.remove(RemoteKeyStringKey.Payload, id)
    }
}
