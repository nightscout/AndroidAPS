package app.aaps.implementation.remotekeys

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.remotekeys.RemoteKeyAttempt
import app.aaps.core.interfaces.remotekeys.RemoteKeyFailure
import app.aaps.core.interfaces.remotekeys.RemoteKeyResult
import app.aaps.core.interfaces.remotekeys.RemoteKeySource
import app.aaps.core.objects.crypto.platformCryptoPrimitives
import io.ktor.client.HttpClient
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentLength
import io.ktor.utils.io.readBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.io.readByteArray
import kotlin.io.encoding.Base64

/**
 * The work behind `RemoteKeyStoreImpl`: read, download, unpack, check and store a key file.
 *
 * Kept apart from the DI class so the tests can give it a scripted HTTP client, a map as the
 * settings, and no platform at all.
 *
 * The file itself is never written to the log, in any form. Only its size and hash are.
 *
 * @param httpClient makes a fresh client for each download. The client is closed again when the
 *   download is done, because a key file is fetched rarely and a client holds a connection pool.
 */
internal class RemoteKeyFetcher(
    private val httpClient: () -> HttpClient,
    private val cache: RemoteKeyCache,
    private val aapsLogger: AAPSLogger,
    private val sha256: (ByteArray) -> ByteArray = { platformCryptoPrimitives().sha256Bytes(it) },
    private val unpackXz: (ByteArray, Int) -> ByteArray = ::xzDecompress,
) {

    private val locksGuard = Mutex()
    private val locks = HashMap<String, Mutex>()

    fun cached(source: RemoteKeySource): ByteArray? {
        val stored = cache.read(source.id) ?: return null
        val payload = try {
            Base64.decode(stored)
        } catch (_: IllegalArgumentException) {
            aapsLogger.warn(LTag.CORE, "$LOG_PREFIX ${source.id}: the stored copy is not readable, it is ignored")
            return null
        }
        val actual = sha256(payload).toHexString()
        if (actual != source.sha256) {
            // Normal after a release that pins a new file: the old copy is simply not used again.
            aapsLogger.info(LTag.CORE, "$LOG_PREFIX ${source.id}: the stored copy is not the expected file, it is ignored")
            return null
        }
        return payload
    }

    suspend fun fetch(source: RemoteKeySource): RemoteKeyResult = lockFor(source.id).withLock {
        cached(source)?.let { return@withLock RemoteKeyResult.Ready(it, downloaded = false) }

        val attempts = ArrayList<RemoteKeyAttempt>(source.urls.size)
        for (url in source.urls) {
            when (val outcome = tryAddress(source, url)) {
                is Outcome.Usable -> {
                    cache.write(source.id, Base64.encode(outcome.payload))
                    aapsLogger.info(
                        LTag.CORE,
                        "$LOG_PREFIX ${source.id}: downloaded from $url, ${outcome.payload.size} bytes, stored",
                    )
                    return@withLock RemoteKeyResult.Ready(outcome.payload, downloaded = true)
                }

                is Outcome.Unusable -> {
                    aapsLogger.warn(LTag.CORE, "$LOG_PREFIX ${source.id}: $url gave no usable file, ${outcome.failure}")
                    attempts += RemoteKeyAttempt(url, outcome.failure)
                }
            }
        }
        RemoteKeyResult.Failed(attempts)
    }

    fun clear(source: RemoteKeySource) {
        cache.remove(source.id)
        aapsLogger.info(LTag.CORE, "$LOG_PREFIX ${source.id}: stored copy removed")
    }

    private suspend fun lockFor(id: String): Mutex = locksGuard.withLock { locks.getOrPut(id) { Mutex() } }

    private suspend fun tryAddress(source: RemoteKeySource, url: String): Outcome {
        val download = try {
            httpClient().use { client -> download(client, url, source.maxDownloadBytes) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Outcome.Unusable(RemoteKeyFailure.Network(e.message ?: e::class.simpleName ?: "unknown error"))
        }
        val packed = when (download) {
            is Outcome.Unusable -> return download
            is Outcome.Usable   -> download.payload
        }

        val payload = when (source.compression) {
            RemoteKeySource.Compression.NONE -> {
                if (packed.size > source.maxPayloadBytes) return Outcome.Unusable(RemoteKeyFailure.TooLarge)
                packed
            }

            RemoteKeySource.Compression.XZ   -> try {
                unpackXz(packed, source.maxPayloadBytes)
            } catch (e: XzDecodeException) {
                return Outcome.Unusable(
                    if (e.tooLarge) RemoteKeyFailure.TooLarge
                    else RemoteKeyFailure.CannotUnpack(e.message ?: "not a valid xz file")
                )
            }
        }

        val actual = sha256(payload).toHexString()
        if (actual != source.sha256) return Outcome.Unusable(RemoteKeyFailure.WrongHash(actual))
        return Outcome.Usable(payload)
    }

    /** Reads at most [limit] bytes. Redirects are followed by the client, which is the Ktor default. */
    private suspend fun download(client: HttpClient, url: String, limit: Int): Outcome =
        client.prepareGet(url).execute { response ->
            if (response.status != HttpStatusCode.OK) {
                return@execute Outcome.Unusable(RemoteKeyFailure.HttpStatus(response.status.value))
            }
            val announced = response.contentLength()
            if (announced != null && announced > limit) return@execute Outcome.Unusable(RemoteKeyFailure.TooLarge)
            // One byte more than allowed, so a body that is too long is seen without reading all of it.
            val body = response.bodyAsChannel().readBuffer(limit + 1L).readByteArray()
            if (body.size > limit) Outcome.Unusable(RemoteKeyFailure.TooLarge) else Outcome.Usable(body)
        }

    private sealed interface Outcome {
        class Usable(val payload: ByteArray) : Outcome
        class Unusable(val failure: RemoteKeyFailure) : Outcome
    }

    private companion object {

        const val LOG_PREFIX = "RemoteKeys"
    }
}
