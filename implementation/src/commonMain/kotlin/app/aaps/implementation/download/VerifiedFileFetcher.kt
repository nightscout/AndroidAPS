package app.aaps.implementation.download

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.download.VerifiedFileAttempt
import app.aaps.core.interfaces.download.VerifiedFileFailure
import app.aaps.core.interfaces.download.VerifiedFileResult
import app.aaps.core.interfaces.download.VerifiedFileSource
import app.aaps.core.objects.crypto.platformCryptoPrimitives
import io.ktor.client.HttpClient
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentLength
import io.ktor.utils.io.readBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.io.readByteArray

/**
 * The work behind [VerifiedFileDownloaderImpl]: download, unpack and check a file.
 *
 * Kept apart from the DI class so the tests can give it a scripted HTTP client.
 *
 * The file itself is never written to the log, in any form. Only its size and hash are.
 *
 * @param httpClient makes a fresh client for each download. The client is closed again when the
 *   download is done, because a file is fetched rarely and a client holds a connection pool.
 */
internal class VerifiedFileFetcher(
    private val httpClient: () -> HttpClient,
    private val aapsLogger: AAPSLogger,
    private val sha256: (ByteArray) -> ByteArray = { platformCryptoPrimitives().sha256Bytes(it) },
    private val unpackXz: (ByteArray, Int) -> ByteArray = ::xzDecompress,
) {

    suspend fun download(source: VerifiedFileSource): VerifiedFileResult {
        val attempts = ArrayList<VerifiedFileAttempt>(source.urls.size)
        for (url in source.urls) {
            when (val outcome = tryAddress(source, url)) {
                is Outcome.Usable   -> {
                    aapsLogger.info(LTag.CORE, "$LOG_PREFIX ${source.id}: downloaded from $url, ${outcome.payload.size} bytes")
                    return VerifiedFileResult.Ready(outcome.payload)
                }

                is Outcome.Unusable -> {
                    aapsLogger.warn(LTag.CORE, "$LOG_PREFIX ${source.id}: $url gave no usable file, ${outcome.failure}")
                    attempts += VerifiedFileAttempt(url, outcome.failure)
                }
            }
        }
        return VerifiedFileResult.Failed(attempts)
    }

    private suspend fun tryAddress(source: VerifiedFileSource, url: String): Outcome {
        val download = try {
            httpClient().use { client -> download(client, url, source.maxDownloadBytes) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Outcome.Unusable(VerifiedFileFailure.Network(e.message ?: e::class.simpleName ?: "unknown error"))
        }
        val packed = when (download) {
            is Outcome.Unusable -> return download
            is Outcome.Usable   -> download.payload
        }

        val payload = when (source.compression) {
            VerifiedFileSource.Compression.NONE -> {
                if (packed.size > source.maxPayloadBytes) return Outcome.Unusable(VerifiedFileFailure.TooLarge)
                packed
            }

            VerifiedFileSource.Compression.XZ   -> try {
                unpackXz(packed, source.maxPayloadBytes)
            } catch (e: XzDecodeException) {
                return Outcome.Unusable(
                    if (e.tooLarge) VerifiedFileFailure.TooLarge
                    else VerifiedFileFailure.CannotUnpack(e.message ?: "not a valid xz file")
                )
            }
        }

        val actual = sha256(payload).toHexString()
        if (actual != source.sha256) return Outcome.Unusable(VerifiedFileFailure.WrongHash(actual))
        return Outcome.Usable(payload)
    }

    /** Reads at most [limit] bytes. Redirects are followed by the client, which is the Ktor default. */
    private suspend fun download(client: HttpClient, url: String, limit: Int): Outcome =
        client.prepareGet(url).execute { response ->
            if (response.status != HttpStatusCode.OK) {
                return@execute Outcome.Unusable(VerifiedFileFailure.HttpStatus(response.status.value))
            }
            val announced = response.contentLength()
            if (announced != null && announced > limit) return@execute Outcome.Unusable(VerifiedFileFailure.TooLarge)
            // One byte more than allowed, so a body that is too long is seen without reading all of it.
            val body = response.bodyAsChannel().readBuffer(limit + 1L).readByteArray()
            if (body.size > limit) Outcome.Unusable(VerifiedFileFailure.TooLarge) else Outcome.Usable(body)
        }

    private sealed interface Outcome {
        class Usable(val payload: ByteArray) : Outcome
        class Unusable(val failure: VerifiedFileFailure) : Outcome
    }

    private companion object {

        const val LOG_PREFIX = "VerifiedFile"
    }
}
