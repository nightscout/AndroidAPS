package app.aaps.implementation.download

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.download.VerifiedFileAttempt
import app.aaps.core.interfaces.download.VerifiedFileFailure
import app.aaps.core.interfaces.download.VerifiedFileResult
import app.aaps.core.interfaces.download.VerifiedFileSource
import app.aaps.implementation.download.VerifiedFileTestData.PAYLOAD
import app.aaps.implementation.download.VerifiedFileTestData.PAYLOAD_SHA256
import app.aaps.implementation.download.VerifiedFileTestData.XZ_CRC32
import app.aaps.implementation.download.VerifiedFileTestData.XZ_CRC32_SHA256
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
import io.ktor.utils.io.InternalAPI
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.io.Buffer
import kotlinx.io.IOException
import kotlinx.io.Source
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VerifiedFileFetcherTest {

    private val first = "https://first.example/file"
    private val second = "https://second.example/file"
    private val source = VerifiedFileSource(
        urls = listOf(first, second),
        sha256 = XZ_CRC32_SHA256,
        compression = VerifiedFileSource.Compression.XZ,
    )

    private val logger = RecordingLogger()
    private val requests = mutableListOf<String>()

    private fun fetcher(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData): VerifiedFileFetcher {
        val engine = MockEngine { request ->
            requests += request.url.toString()
            handler(request)
        }
        return VerifiedFileFetcher(httpClient = { HttpClient(engine) }, aapsLogger = logger)
    }

    private fun MockRequestHandleScope.file(bytes: ByteArray = XZ_CRC32) = respond(ByteReadChannel(bytes), HttpStatusCode.OK)

    @Test
    fun downloadsAndChecksTheFile() = runTest {
        val result = fetcher { file() }.download(source)

        val ready = assertIs<VerifiedFileResult.Ready>(result)
        assertContentEquals(PAYLOAD, ready.payload)
        assertEquals(listOf(first), requests)
    }

    @Test
    fun triesTheNextAddressWhenOneFails() = runTest {
        val result = fetcher { request ->
            if (request.url.toString() == first) respond("", HttpStatusCode.InternalServerError) else file()
        }.download(source)

        assertIs<VerifiedFileResult.Ready>(result)
        assertEquals(listOf(first, second), requests)
    }

    @Test
    fun followsARedirect() = runTest {
        val sandbox = "https://sandbox.first.example/file"
        val result = fetcher { request ->
            if (request.url.toString() == first) respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, sandbox))
            else file()
        }.download(source)

        assertIs<VerifiedFileResult.Ready>(result)
        assertEquals(listOf(first, sandbox), requests)
    }

    @Test
    fun givesNothingWhenEveryAddressHasTheWrongFile() = runTest {
        val other = VerifiedFileSource(source.urls, "0".repeat(64), VerifiedFileSource.Compression.XZ)

        val result = assertIs<VerifiedFileResult.Failed>(fetcher { file() }.download(other))

        assertEquals(
            listOf(
                VerifiedFileAttempt(first, VerifiedFileFailure.WrongHash(XZ_CRC32_SHA256)),
                VerifiedFileAttempt(second, VerifiedFileFailure.WrongHash(XZ_CRC32_SHA256)),
            ),
            result.attempts,
        )
    }

    @Test
    fun reportsTheStatusOfTheServer() = runTest {
        val result = assertIs<VerifiedFileResult.Failed>(fetcher { respond("", HttpStatusCode.NotFound) }.download(source))
        assertEquals(VerifiedFileFailure.HttpStatus(404), result.attempts.first().failure)
    }

    @Test
    fun reportsANetworkError() = runTest {
        val result = assertIs<VerifiedFileResult.Failed>(fetcher { throw IOException("no route to host") }.download(source))
        assertIs<VerifiedFileFailure.Network>(result.attempts.first().failure)
        assertEquals(2, result.attempts.size)
    }

    @Test
    fun reportsAConnectionThatBreaksAsANetworkError() = runTest {
        val part = XZ_CRC32.copyOf(XZ_CRC32.size / 2)
        val result = fetcher { respond(BreaksAfter(part), HttpStatusCode.OK) }.download(source)

        val failed = assertIs<VerifiedFileResult.Failed>(result)
        assertIs<VerifiedFileFailure.Network>(failed.attempts.first().failure)
        assertEquals(listOf(first, second), requests)
    }

    /** The part that came in must not be taken for the file: then the log says "wrong hash" for a bad network. */
    @Test
    fun aBreakBetweenTwoReadsIsAnError() = runTest {
        assertFailsWith<IOException> { BreaksAfter(XZ_CRC32).readAtMost(XZ_CRC32.size + 1L) }
    }

    @Test
    fun doesNotFollowARedirectToHttp() = runTest {
        val result = fetcher {
            respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "http://first.example/file"))
        }.download(source)

        val failed = assertIs<VerifiedFileResult.Failed>(result)
        assertEquals(VerifiedFileFailure.HttpStatus(302), failed.attempts.first().failure)
        assertEquals(listOf(first, second), requests)
    }

    @Test
    fun aCancelledDownloadDoesNotTryTheNextAddress() = runTest {
        val asked = CompletableDeferred<Unit>()
        var result: VerifiedFileResult? = null
        val fetcher = fetcher {
            asked.complete(Unit)
            awaitCancellation()
        }
        val job = launch { result = fetcher.download(source) }
        asked.await()

        job.cancelAndJoin()

        assertNull(result)
        assertEquals(listOf(first), requests)
    }

    /** The body here is the right file, so only the announced size can be the reason. */
    @Test
    fun refusesADownloadThatTheServerAnnouncesAsTooLarge() = runTest {
        val announced = headersOf(HttpHeaders.ContentLength, (source.maxDownloadBytes + 1).toString())
        val result = fetcher { respond(ByteReadChannel(XZ_CRC32), HttpStatusCode.OK, announced) }.download(source)

        assertEquals(VerifiedFileFailure.TooLarge, assertIs<VerifiedFileResult.Failed>(result).attempts.first().failure)
    }

    @Test
    fun refusesAFileThatIsNotPackedAndTooLarge() = runTest {
        val plain = source.copy(sha256 = PAYLOAD_SHA256, compression = VerifiedFileSource.Compression.NONE, maxPayloadBytes = PAYLOAD.size - 1)
        val result = assertIs<VerifiedFileResult.Failed>(fetcher { file(PAYLOAD) }.download(plain))
        assertEquals(VerifiedFileFailure.TooLarge, result.attempts.first().failure)
    }

    @Test
    fun refusesADownloadThatIsTooLarge() = runTest {
        val small = source.copy(maxDownloadBytes = XZ_CRC32.size - 1)
        val result = assertIs<VerifiedFileResult.Failed>(fetcher { file() }.download(small))
        assertEquals(VerifiedFileFailure.TooLarge, result.attempts.first().failure)
    }

    @Test
    fun refusesAFileThatUnpacksToMoreThanAllowed() = runTest {
        val small = source.copy(maxPayloadBytes = PAYLOAD.size - 1)
        val result = assertIs<VerifiedFileResult.Failed>(fetcher { file() }.download(small))
        assertEquals(VerifiedFileFailure.TooLarge, result.attempts.first().failure)
    }

    @Test
    fun reportsADownloadThatCannotBeUnpacked() = runTest {
        val result = assertIs<VerifiedFileResult.Failed>(fetcher { file(PAYLOAD) }.download(source.copy(sha256 = PAYLOAD_SHA256)))
        assertIs<VerifiedFileFailure.CannotUnpack>(result.attempts.first().failure)
    }

    @Test
    fun aFileWithTheWrongHashIsNeverUnpacked() = runTest {
        var unpacked = 0
        val fetcher = VerifiedFileFetcher(
            httpClient = { HttpClient(MockEngine { file(PAYLOAD) }) },
            aapsLogger = logger,
            unpackXz = { bytes, _ -> bytes.also { unpacked++ } },
        )

        val result = assertIs<VerifiedFileResult.Failed>(fetcher.download(source))

        assertEquals(VerifiedFileFailure.WrongHash(PAYLOAD_SHA256), result.attempts.first().failure)
        assertEquals(0, unpacked)
    }

    @Test
    fun takesAFileThatIsNotPacked() = runTest {
        val plain = source.copy(sha256 = PAYLOAD_SHA256, compression = VerifiedFileSource.Compression.NONE)
        val ready = assertIs<VerifiedFileResult.Ready>(fetcher { file(PAYLOAD) }.download(plain))
        assertContentEquals(PAYLOAD, ready.payload)
    }

    @Test
    fun neverWritesTheFileToTheLog() = runTest {
        fetcher { file() }.download(source)
        fetcher { file() }.download(source.copy(sha256 = "0".repeat(64)))
        fetcher { file(PAYLOAD) }.download(source.copy(sha256 = PAYLOAD_SHA256))

        val content = "00112233"
        val encoded = Base64.encode(PAYLOAD)
        assertTrue(logger.lines.isNotEmpty())
        assertTrue(logger.lines.none { content in it || encoded in it }, logger.lines.joinToString("\n"))
    }

    /** A connection that breaks when [part] is read, before the reader asks for more. Ktor gives no error then. */
    @OptIn(InternalAPI::class)
    private class BreaksAfter(part: ByteArray) : ByteReadChannel {

        private val buffer = Buffer().apply { write(part) }
        override val readBuffer: Source get() = buffer
        override val closedCause: Throwable? get() = if (buffer.exhausted()) IOException("connection reset") else null
        override val isClosedForRead: Boolean get() = closedCause != null
        override suspend fun awaitContent(min: Int): Boolean = closedCause?.let { throw it } ?: true
        override fun cancel(cause: Throwable?) = Unit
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
