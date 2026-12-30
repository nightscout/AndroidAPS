package app.aaps.pump.diaconn.api

import app.aaps.shared.tests.AAPSLoggerTest
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The Diaconn cloud client against a fake cloud. The expected requests and the way each answer is taken are what the
 * Retrofit client did before it was replaced, captured on 2026-12-07.
 */
class DiaconnHttpCloudTest {

    private val requests = mutableListOf<HttpRequestData>()

    /** The scope of the uploads, so a test can wait for them. */
    private val uploads = CoroutineScope(SupervisorJob())

    private fun cloud(status: HttpStatusCode = HttpStatusCode.OK, body: String = """{"ok":true}"""): DiaconnHttpCloud =
        cloud { respond(body, status, headersOf(HttpHeaders.ContentType, "application/json")) }

    private fun cloud(answer: MockRequestHandler): DiaconnHttpCloud =
        DiaconnHttpCloud(
            http = HttpClient(MockEngine { request -> requests += request; answer(request) }),
            aapsLogger = AAPSLoggerTest(),
            appUid = { APP_UID },
            appVersion = { APP_VERSION },
            scope = uploads
        )

    private fun DiaconnHttpCloud.lastLogNumber(): Long? = lastLogNumber(PUMP_UID, PUMP_VERSION, INCARNATION)

    /** Uploads [LOGS], waits until the upload has ended and tells whether it was marked as failed. */
    private suspend fun DiaconnHttpCloud.uploadFails(): Boolean {
        var failed = false
        upload(PUMP_UID, PUMP_VERSION, INCARNATION, LOGS) { failed = true }
        uploads.coroutineContext.job.children.toList().joinAll()
        return failed
    }

    @Test
    fun theLastLogNumberIsAskedAsBefore() {
        val number = cloud(body = """{"ok":true,"info":{"pumplog_no":4125}}""").lastLogNumber()

        assertEquals(4125L, number)
        val request = requests.single()
        assertEquals(HttpMethod.Get, request.method)
        assertEquals("https://api.diaconn.com/aaps/v1/pumplog/last_no?pump_uid=75-71-22-03-15-007-01234&pump_version=3.53&incarnation_num=65536", request.url.toString())
        assertEquals(API_KEY, request.headers["api-key"])
    }

    @Test
    fun aRefusalAnHttpErrorOrNoBodyGivesNoLastLogNumber() {
        assertNull(cloud(body = """{"ok":false}""").lastLogNumber())
        assertNull(cloud(HttpStatusCode.InternalServerError, "<html>error</html>").lastLogNumber())
        assertNull(cloud(HttpStatusCode.NoContent, "").lastLogNumber())
    }

    @Test
    fun anAnswerThatCannotBeReadOrNoConnectionThrowsForTheServiceToLog() {
        assertFails { cloud(body = "<html>proxy</html>").lastLogNumber() }
        assertFails { cloud(body = """{"ok":true}""").lastLogNumber() }
        assertFails { cloud { throw IOException("no network") }.lastLogNumber() }
    }

    @Test
    fun theLogsAreSentAsBefore() = runTest {
        assertFalse(cloud().uploadFails())

        val request = requests.single()
        assertEquals(HttpMethod.Post, request.method)
        assertEquals("https://api.diaconn.com/aaps/v1/pumplog/save", request.url.toString())
        assertEquals(API_KEY, request.headers["api-key"])
        assertEquals("application/json; charset=UTF-8", request.body.contentType.toString())
        assertEquals(UPLOAD_BODY, request.body.toByteArray().decodeToString())
    }

    @Test
    fun onlyAnAnswerThatCannotBeReadOrNoConnectionFailsTheUpload() = runTest {
        assertFalse(cloud(body = """{"ok":false}""").uploadFails())
        assertFalse(cloud(HttpStatusCode.InternalServerError, "<html>error</html>").uploadFails())
        assertFalse(cloud(HttpStatusCode.NoContent, "").uploadFails())
        assertTrue(cloud(body = "<html>proxy</html>").uploadFails())
        assertTrue(cloud { throw IOException("no network") }.uploadFails())
    }

    private companion object {

        const val API_KEY = "D7B3DA9FA8229D5253F3D75E1E2B1BA4"
        const val APP_UID = "0b5f6a52-1c3e-4d7a-9a0e-2f1d3c4b5a69"
        const val APP_VERSION = "3.4.0.0-dev"
        const val PUMP_UID = "75-71-22-03-15-007-01234"
        const val PUMP_VERSION = "3.53"
        const val INCARNATION = 65536

        val LOGS = listOf(
            DiaconnCloudLog(number = 4125, wrappingCount = 0, data = "f8d9f46a8a640064000153ff", actType = "1"),
            DiaconnCloudLog(number = 4126, wrappingCount = 1, data = "d6d9f46a8a6400640001530a", actType = "1")
        )

        /** What the Retrofit client sent for [LOGS], written by Gson. */
        const val UPLOAD_BODY =
            """{"app_uid":"0b5f6a52-1c3e-4d7a-9a0e-2f1d3c4b5a69","app_version":"3.4.0.0-dev","pump_uid":"75-71-22-03-15-007-01234","pump_version":"3.53","incarnation_num":65536,"pumplog_info":[{"pumplog_no":4125,"pumplog_wrapping_count":0,"pumplog_data":"f8d9f46a8a640064000153ff","act_type":"1"},{"pumplog_no":4126,"pumplog_wrapping_count":1,"pumplog_data":"d6d9f46a8a6400640001530a","act_type":"1"}]}"""
    }
}
