package app.aaps.implementation.remotekeys

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.remotekeys.RemoteKeyResult
import app.aaps.core.interfaces.remotekeys.RemoteKeySource
import app.aaps.core.interfaces.remotekeys.RemoteKeyStore
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.implementation.remotekeys.keys.RemoteKeyStringKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout

/**
 * The [RemoteKeyStore] of the app: files are kept in [Preferences] under [RemoteKeyStringKey].
 *
 * The HTTP client is made without naming an engine. Each target of this module brings exactly one
 * (OkHttp on Android and the desktop, Darwin on iOS), and Ktor picks that one.
 */
@ContributesBinding(AppScope::class)
@SingleIn(AppScope::class)
@Inject
class RemoteKeyStoreImpl(
    aapsLogger: AAPSLogger,
    preferences: Preferences,
) : RemoteKeyStore {

    init {
        preferences.registerPreferences(RemoteKeyStringKey.entries)
    }

    private val fetcher = RemoteKeyFetcher(
        httpClient = {
            HttpClient {
                install(HttpTimeout) {
                    connectTimeoutMillis = CONNECT_TIMEOUT_MS
                    requestTimeoutMillis = REQUEST_TIMEOUT_MS
                }
            }
        },
        cache = PreferencesRemoteKeyCache(preferences),
        aapsLogger = aapsLogger,
    )

    override fun cached(source: RemoteKeySource): ByteArray? = fetcher.cached(source)

    override suspend fun fetch(source: RemoteKeySource): RemoteKeyResult = fetcher.fetch(source)

    override fun clear(source: RemoteKeySource) = fetcher.clear(source)

    private companion object {

        const val CONNECT_TIMEOUT_MS = 15_000L
        const val REQUEST_TIMEOUT_MS = 30_000L
    }
}
