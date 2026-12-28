package app.aaps.implementation.remotekeys

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.remotekeys.RemoteKeyAttempt
import app.aaps.core.interfaces.remotekeys.RemoteKeyFailure
import app.aaps.core.interfaces.remotekeys.RemoteKeyResult
import app.aaps.core.interfaces.remotekeys.RemoteKeySource
import app.aaps.implementation.remotekeys.RemoteKeyTestData.PAYLOAD
import app.aaps.implementation.remotekeys.RemoteKeyTestData.PAYLOAD_SHA256
import app.aaps.implementation.remotekeys.RemoteKeyTestData.XZ_CRC32
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RemoteKeyFetcherTest {

    private val first = "https://first.example/file"
    private val second = "https://second.example/file"
    private val source = RemoteKeySource(
        id = "test_device",
        urls = listOf(first, second),
        sha256 = PAYLOAD_SHA256,
        compression = RemoteKeySource.Compression.XZ,
    )

    private val cache = MapCache()
    private val logger = RecordingLogger()
    private val requests = mutableListOf<String>()

    private fun fetcher(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData): RemoteKeyFetcher {
        val engine = MockEngine { request ->
            requests += request.url.toString()
            handler(request)
        }
        return RemoteKeyFetcher(httpClient = { HttpClient(engine) }, cache = cache, aapsLogger = logger)
    }

    private fun MockRequestHandleScope.file(bytes: ByteArray = XZ_CRC32) = respond(ByteReadChannel(bytes), HttpStatusCode.OK)

    @Test
    fun downloadsChecksAndStoresTheFile() = runTest {
        val result = fetcher { file() }.fetch(source)

        val ready = assertIs<RemoteKeyResult.Ready>(result)
        assertContentEquals(PAYLOAD, ready.payload)
        assertTrue(ready.downloaded)
        assertEquals(listOf(first), requests)
        assertContentEquals(PAYLOAD, Base64.decode(cache.values.getValue("test_device")))
    }

    @Test
    fun usesTheStoredCopyWithoutTheNetwork() = runTest {
        cache.values["test_device"] = Base64.encode(PAYLOAD)

        val result = fetcher { error("no request expected") }.fetch(source)

        val ready = assertIs<RemoteKeyResult.Ready>(result)
        assertContentEquals(PAYLOAD, ready.payload)
        assertFalse(ready.downloaded)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun cachedReadsOnlyTheSettings() {
        val fetcher = fetcher { error("no request expected") }
        assertNull(fetcher.cached(source))

        cache.values["test_device"] = Base64.encode(PAYLOAD)
        assertContentEquals(PAYLOAD, fetcher.cached(source))
        assertTrue(requests.isEmpty())
    }

    /** What happens after a release pins a new file: the old copy is not used, the new one is fetched. */
    @Test
    fun replacesAStoredCopyThatIsNotTheExpectedFile() = runTest {
        cache.values["test_device"] = Base64.encode("an older file".encodeToByteArray())
        val fetcher = fetcher { file() }

        assertNull(fetcher.cached(source))
        assertIs<RemoteKeyResult.Ready>(fetcher.fetch(source))
        assertContentEquals(PAYLOAD, fetcher.cached(source))
    }

    @Test
    fun ignoresAStoredCopyThatIsNotBase64() {
        cache.values["test_device"] = "not base64 !"
        assertNull(fetcher { file() }.cached(source))
    }

    @Test
    fun triesTheNextAddressWhenOneFails() = runTest {
        val result = fetcher { request ->
            if (request.url.toString() == first) respond("", HttpStatusCode.InternalServerError) else file()
        }.fetch(source)

        assertIs<RemoteKeyResult.Ready>(result)
        assertEquals(listOf(first, second), requests)
    }

    @Test
    fun followsARedirect() = runTest {
        val sandbox = "https://sandbox.first.example/file"
        val result = fetcher { request ->
            if (request.url.toString() == first) respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, sandbox))
            else file()
        }.fetch(source)

        assertIs<RemoteKeyResult.Ready>(result)
        assertEquals(listOf(first, sandbox), requests)
    }

    @Test
    fun storesNothingWhenEveryAddressGivesTheWrongFile() = runTest {
        val other = RemoteKeySource(source.id, source.urls, "0".repeat(64), RemoteKeySource.Compression.XZ)

        val result = assertIs<RemoteKeyResult.Failed>(fetcher { file() }.fetch(other))

        assertEquals(
            listOf(
                RemoteKeyAttempt(first, RemoteKeyFailure.WrongHash(PAYLOAD_SHA256)),
                RemoteKeyAttempt(second, RemoteKeyFailure.WrongHash(PAYLOAD_SHA256)),
            ),
            result.attempts,
        )
        assertTrue(cache.values.isEmpty())
    }

    @Test
    fun reportsTheStatusOfTheServer() = runTest {
        val result = assertIs<RemoteKeyResult.Failed>(fetcher { respond("", HttpStatusCode.NotFound) }.fetch(source))
        assertEquals(RemoteKeyFailure.HttpStatus(404), result.attempts.first().failure)
    }

    @Test
    fun reportsANetworkError() = runTest {
        val result = assertIs<RemoteKeyResult.Failed>(fetcher { throw IOException("no route to host") }.fetch(source))
        assertIs<RemoteKeyFailure.Network>(result.attempts.first().failure)
        assertEquals(2, result.attempts.size)
    }

    @Test
    fun refusesADownloadThatIsTooLarge() = runTest {
        val small = source.copy(maxDownloadBytes = XZ_CRC32.size - 1)
        val result = assertIs<RemoteKeyResult.Failed>(fetcher { file() }.fetch(small))
        assertEquals(RemoteKeyFailure.TooLarge, result.attempts.first().failure)
    }

    @Test
    fun refusesAFileThatUnpacksToMoreThanAllowed() = runTest {
        val small = source.copy(maxPayloadBytes = PAYLOAD.size - 1)
        val result = assertIs<RemoteKeyResult.Failed>(fetcher { file() }.fetch(small))
        assertEquals(RemoteKeyFailure.TooLarge, result.attempts.first().failure)
    }

    @Test
    fun reportsADownloadThatCannotBeUnpacked() = runTest {
        val result = assertIs<RemoteKeyResult.Failed>(fetcher { file(PAYLOAD) }.fetch(source))
        assertIs<RemoteKeyFailure.CannotUnpack>(result.attempts.first().failure)
    }

    @Test
    fun takesAFileThatIsNotPacked() = runTest {
        val plain = source.copy(compression = RemoteKeySource.Compression.NONE)
        val ready = assertIs<RemoteKeyResult.Ready>(fetcher { file(PAYLOAD) }.fetch(plain))
        assertContentEquals(PAYLOAD, ready.payload)
    }

    @Test
    fun twoCallersAtTheSameTimeDownloadOnce() = runTest {
        val fetcher = fetcher { file() }

        val results = listOf(async { fetcher.fetch(source) }, async { fetcher.fetch(source) }).awaitAll()

        assertTrue(results.all { it is RemoteKeyResult.Ready })
        assertEquals(1, requests.size)
    }

    @Test
    fun clearRemovesTheStoredCopy() = runTest {
        val fetcher = fetcher { file() }
        fetcher.fetch(source)

        fetcher.clear(source)

        assertNull(fetcher.cached(source))
        assertTrue(cache.values.isEmpty())
    }

    @Test
    fun neverWritesTheFileToTheLog() = runTest {
        val fetcher = fetcher { file() }
        fetcher.fetch(source)
        fetcher.cached(source)

        val secret = "00112233"
        val encoded = Base64.encode(PAYLOAD)
        assertTrue(logger.lines.isNotEmpty())
        assertTrue(logger.lines.none { secret in it || encoded in it }, logger.lines.joinToString("\n"))
    }

    private class MapCache : RemoteKeyCache {

        val values = mutableMapOf<String, String>()
        override fun read(id: String): String? = values[id]
        override fun write(id: String, value: String) {
            values[id] = value
        }

        override fun remove(id: String) {
            values.remove(id)
        }
    }

    private class RecordingLogger : AAPSLogger {

        val lines = mutableListOf<String>()
        override fun debug(tag: LTag, message: String) {
            lines += message
        }

        override fun debug(message: String) {
            lines += message
        }

        override fun debug(enable: Boolean, tag: LTag, message: String) {
            lines += message
        }

        override fun debug(tag: LTag, accessor: () -> String) {
            lines += accessor()
        }

        override fun debug(tag: LTag, format: String, vararg arguments: Any?) {
            lines += format
        }

        override fun warn(tag: LTag, message: String) {
            lines += message
        }

        override fun warn(tag: LTag, format: String, vararg arguments: Any?) {
            lines += format
        }

        override fun info(tag: LTag, message: String) {
            lines += message
        }

        override fun info(tag: LTag, format: String, vararg arguments: Any?) {
            lines += format
        }

        override fun error(tag: LTag, message: String) {
            lines += message
        }

        override fun error(tag: LTag, message: String, throwable: Throwable) {
            lines += message
        }

        override fun error(tag: LTag, format: String, vararg arguments: Any?) {
            lines += format
        }

        override fun error(message: String) {
            lines += message
        }

        override fun error(message: String, throwable: Throwable) {
            lines += message
        }

        override fun error(format: String, vararg arguments: Any?) {
            lines += format
        }

        override fun debug(className: String, methodName: String, lineNumber: Int, tag: LTag, message: String) {
            lines += message
        }

        override fun info(className: String, methodName: String, lineNumber: Int, tag: LTag, message: String) {
            lines += message
        }

        override fun warn(className: String, methodName: String, lineNumber: Int, tag: LTag, message: String) {
            lines += message
        }

        override fun error(className: String, methodName: String, lineNumber: Int, tag: LTag, message: String) {
            lines += message
        }
    }
}
