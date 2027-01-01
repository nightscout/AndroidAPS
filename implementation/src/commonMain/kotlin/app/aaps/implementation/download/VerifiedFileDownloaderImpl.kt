package app.aaps.implementation.download

import app.aaps.core.interfaces.concurrent.aapsIoDispatcher
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.download.VerifiedFileDownloader
import app.aaps.core.interfaces.download.VerifiedFileResult
import app.aaps.core.interfaces.download.VerifiedFileSource
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.withContext

/**
 * The [VerifiedFileDownloader] of the app.
 *
 * The HTTP client is made without naming an engine. Each target of this module brings exactly one
 * (OkHttp on Android and the desktop, Darwin on iOS), and Ktor picks that one.
 */
@ContributesBinding(AppScope::class)
@Inject
class VerifiedFileDownloaderImpl(
    aapsLogger: AAPSLogger,
) : VerifiedFileDownloader {

    private val fetcher = VerifiedFileFetcher(
        httpClient = {
            HttpClient {
                install(HttpTimeout) {
                    connectTimeoutMillis = CONNECT_TIMEOUT_MS
                    requestTimeoutMillis = REQUEST_TIMEOUT_MS
                }
            }
        },
        aapsLogger = aapsLogger,
    )

    /** Off the main thread: a screen may ask, and the client and the unpacking do some work of their own. */
    override suspend fun download(source: VerifiedFileSource): VerifiedFileResult = withContext(aapsIoDispatcher) { fetcher.download(source) }

    private companion object {

        const val CONNECT_TIMEOUT_MS = 15_000L
        const val REQUEST_TIMEOUT_MS = 30_000L
    }
}
