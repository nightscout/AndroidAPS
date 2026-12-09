package app.aaps.plugins.eversense.util

import app.aaps.plugins.eversense.storage.EversenseStore
import app.aaps.plugins.eversense.enums.CalibrationFlag
import app.aaps.plugins.eversense.enums.EversenseTrendArrow
import app.aaps.plugins.eversense.models.EversenseCGMResult
import app.aaps.plugins.eversense.packets.e365.CalibrationHistoryItem
import app.aaps.shared.tests.AAPSLoggerTest
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class EversenseHttp365UtilTest {

    private val aapsLogger = AAPSLoggerTest()
    private lateinit var mockWebServer: MockWebServer
    private lateinit var prefs: EversenseStore
    private lateinit var editor: EversenseStore.Editor

    private val validTokenJson = """
        {
            "access_token": "test_access_token_abc123",
            "expires_in": 3600,
            "token_type": "Bearer",
            "expires": "2099-01-01T00:00:00Z",
            "lastLogin": "2026-04-10T00:00:00Z"
        }
    """.trimIndent()

    @BeforeEach
    fun setUp() {
        mockWebServer = MockWebServer()
        mockWebServer.start()

        val baseUrl = mockWebServer.url("/").toString()
        EversenseHttp365Util.tokenBaseUrl = baseUrl
        EversenseHttp365Util.uploadBaseUrl = baseUrl
        EversenseHttp365Util.careBaseUrl = baseUrl

        prefs = mock()
        editor = mock()
        whenever(prefs.edit()).thenReturn(editor)
        whenever(editor.putString(any(), anyOrNull())).thenReturn(editor)
        whenever(editor.putLong(any(), any())).thenReturn(editor)
        whenever(editor.commit()).thenReturn(true)
        whenever(editor.apply()).then { }

        // Default: no stored state (empty secure state)
        whenever(prefs.getString(StorageKeys.SECURE_STATE, null)).thenReturn(null)
    }

    @AfterEach
    fun tearDown() {
        mockWebServer.close()
        // Restore production URLs
        EversenseHttp365Util.tokenBaseUrl = "https://usiamapi.eversensedms.com/"
        EversenseHttp365Util.uploadBaseUrl = "https://usmobileappmsprod.eversensedms.com/"
        EversenseHttp365Util.careBaseUrl = "https://usapialpha.eversensedms.com/"
    }

    @Test
    fun `calibration only device events include the current sensor ID in alert bytes`(): Unit = runBlocking {
        whenever(prefs.getLong(StorageKeys.ACCESS_TOKEN_EXPIRY, 0)).thenReturn(System.currentTimeMillis() + 600_000L)
        whenever(prefs.getString(StorageKeys.ACCESS_TOKEN, null)).thenReturn("cached_token_xyz")
        mockWebServer.enqueue(MockResponse.Builder().code(200).body("[0,1,1]").build())

        val result = EversenseHttp365Util.putDeviceEvents(
            aapsLogger, prefs, emptyList(), "TX-12345",
            calibrations = listOf(CalibrationHistoryItem(1_700_000_000_000L, 110, CalibrationFlag.ACTUALLY_USED_FOR_CALIBRATION, 12)),
            currentSensorId = "0123456789ABCDEF9988"
        )

        assertTrue(result.success)
        val request = mockWebServer.takeRequest()
        assertEquals("/api/care/PutDeviceEvents", request.target)
        val alertBytes = Json.parseToJsonElement(request.body!!.utf8()).jsonObject.getValue("alertBytes").jsonPrimitive.content
        assertArrayEquals(
            byteArrayOf(0x93.toByte(), 1, 0, 0, 0, 0x01, 0x23, 0x45, 0x67, 0x89.toByte(), 0xAB.toByte(), 0xCD.toByte(), 0xEF.toByte(), 0),
            java.util.Base64.getDecoder().decode(alertBytes)
        )
    }

    // ─── getOrRefreshToken ────────────────────────────────────────────────────

    @Test
    fun `getOrRefreshToken returns cached token when not expired`(): Unit = runBlocking {
        val futureExpiry = System.currentTimeMillis() + 600_000L // 10 minutes from now
        whenever(prefs.getLong(StorageKeys.ACCESS_TOKEN_EXPIRY, 0)).thenReturn(futureExpiry)
        whenever(prefs.getString(StorageKeys.ACCESS_TOKEN, null)).thenReturn("cached_token_xyz")

        val token = EversenseHttp365Util.getOrRefreshToken(aapsLogger, prefs)

        assertEquals("cached_token_xyz", token)
        // No requests should have been made to the server
        assertEquals(0, mockWebServer.requestCount)
    }

    @Test
    fun `getOrRefreshToken fetches new token when cache is expired`(): Unit = runBlocking {
        whenever(prefs.getLong(StorageKeys.ACCESS_TOKEN_EXPIRY, 0)).thenReturn(0L)
        whenever(prefs.getString(StorageKeys.ACCESS_TOKEN, null)).thenReturn(null)
        whenever(prefs.getString(StorageKeys.SECURE_STATE, null)).thenReturn(
            """{"username":"user@example.com","password":"testpass"}"""
        )

        mockWebServer.enqueue(MockResponse.Builder().body(validTokenJson).code(200).build())

        val token = EversenseHttp365Util.getOrRefreshToken(aapsLogger, prefs)

        assertEquals("test_access_token_abc123", token)
        assertEquals(1, mockWebServer.requestCount)
        val request = mockWebServer.takeRequest()
        assertEquals("/connect/token", request.target)
        assertEquals("POST", request.method)
        assertTrue(request.body!!.utf8().contains("grant_type=password"))
    }

    @Test
    fun `getOrRefreshToken returns null when login fails`(): Unit = runBlocking {
        whenever(prefs.getLong(StorageKeys.ACCESS_TOKEN_EXPIRY, 0)).thenReturn(0L)
        whenever(prefs.getString(StorageKeys.ACCESS_TOKEN, null)).thenReturn(null)

        mockWebServer.enqueue(MockResponse.Builder().code(401).body("""{"error":"invalid_client"}""").build())

        val token = EversenseHttp365Util.getOrRefreshToken(aapsLogger, prefs)

        assertNull(token)
    }

    @Test
    fun `getOrRefreshToken refreshes token within 5 minutes of expiry`(): Unit = runBlocking {
        // Token expires in 4 minutes — within the 5-minute refresh window
        val nearExpiryMs = System.currentTimeMillis() + 240_000L
        whenever(prefs.getLong(StorageKeys.ACCESS_TOKEN_EXPIRY, 0)).thenReturn(nearExpiryMs)
        whenever(prefs.getString(StorageKeys.ACCESS_TOKEN, null)).thenReturn("old_token")
        whenever(prefs.getString(StorageKeys.SECURE_STATE, null)).thenReturn(
            """{"username":"user@example.com","password":"testpass"}"""
        )

        mockWebServer.enqueue(MockResponse.Builder().body(validTokenJson).code(200).build())

        val token = EversenseHttp365Util.getOrRefreshToken(aapsLogger, prefs)

        assertEquals("test_access_token_abc123", token)
        assertEquals(1, mockWebServer.requestCount)
    }

    // ─── uploadGlucoseReadings ────────────────────────────────────────────────

    @Test
    fun `uploadGlucoseReadings posts to correct endpoint with bearer token`(): Unit = runBlocking {
        val futureExpiry = System.currentTimeMillis() + 600_000L
        whenever(prefs.getLong(StorageKeys.ACCESS_TOKEN_EXPIRY, 0)).thenReturn(futureExpiry)
        whenever(prefs.getString(StorageKeys.ACCESS_TOKEN, null)).thenReturn("my_bearer_token")

        mockWebServer.enqueue(MockResponse.Builder().code(200).body("[]").build())

        val readings = listOf(
            EversenseCGMResult(
                glucoseInMgDl = 120,
                datetime = 1700000000000L,
                trend = EversenseTrendArrow.FLAT,
                sensorId = "sensor_001",
                rawResponseHex = "deadbeef"
            )
        )

        val result = EversenseHttp365Util.uploadGlucoseReadings(aapsLogger, prefs, readings, "TX-12345", "1.2.3")

        assertTrue(result.success, "Expected upload to succeed on HTTP 200")
        assertEquals(1, result.sentCount, "Expected the reading to be counted as actually sent")
        assertEquals(200, result.httpStatus)
        assertEquals(1, mockWebServer.requestCount)
        val request = mockWebServer.takeRequest()
        assertEquals("/api/v1.0/DiagnosticLog/PostEssentialLogs", request.target)
        assertEquals("POST", request.method)
        assertEquals("Bearer my_bearer_token", request.headers["Authorization"])
        assertEquals("application/json", request.headers["Content-Type"])
    }

    @Test
    fun `uploadGlucoseReadings sends correct JSON body fields`(): Unit = runBlocking {
        val futureExpiry = System.currentTimeMillis() + 600_000L
        whenever(prefs.getLong(StorageKeys.ACCESS_TOKEN_EXPIRY, 0)).thenReturn(futureExpiry)
        whenever(prefs.getString(StorageKeys.ACCESS_TOKEN, null)).thenReturn("my_bearer_token")

        mockWebServer.enqueue(MockResponse.Builder().code(200).body("[]").build())

        val readings = listOf(
            EversenseCGMResult(
                glucoseInMgDl = 95,
                datetime = 1700000000000L,
                trend = EversenseTrendArrow.FLAT,
                sensorId = "abc123",
                rawResponseHex = "cafebabe"
            )
        )

        EversenseHttp365Util.uploadGlucoseReadings(aapsLogger, prefs, readings, "TXSERIAL", "2.0.1")

        val body = mockWebServer.takeRequest().body!!.utf8()

        assertTrue(body.startsWith("[") && body.endsWith("]"), "Body must be a bare JSON array")
        assertTrue(body.contains("\"SensorId\":\"23C1AB\""), "Missing SensorId")
        assertTrue(body.contains("\"TransmitterId\":\"TXSERIAL\""), "Missing TransmitterId")
        assertTrue(body.contains("\"CurrentGlucoseValue\":95"), "Missing CurrentGlucoseValue")
        assertTrue(body.contains("\"FWVersion\":\"2.0.1\""), "Missing FWVersion")
        // EssentialLog must be base64-encoded bytes, not a hex string
        val expectedBase64 = java.util.Base64.getEncoder().encodeToString(byteArrayOf(0xca.toByte(), 0xfe.toByte(), 0xba.toByte(), 0xbe.toByte()))
        assertTrue(body.contains("\"EssentialLog\":\"$expectedBase64\""), "EssentialLog must be base64 bytes, got: $body")
    }

    @Test
    fun `uploadGlucoseReadings sends multiple readings in one request`(): Unit = runBlocking {
        val futureExpiry = System.currentTimeMillis() + 600_000L
        whenever(prefs.getLong(StorageKeys.ACCESS_TOKEN_EXPIRY, 0)).thenReturn(futureExpiry)
        whenever(prefs.getString(StorageKeys.ACCESS_TOKEN, null)).thenReturn("token")

        mockWebServer.enqueue(MockResponse.Builder().code(200).body("[]").build())

        val readings = listOf(
            EversenseCGMResult(100, 1700000000000L, EversenseTrendArrow.FLAT, "s1", "aa"),
            EversenseCGMResult(110, 1700000300000L, EversenseTrendArrow.SINGLE_UP, "s1", "bb"),
            EversenseCGMResult(105, 1700000600000L, EversenseTrendArrow.SINGLE_DOWN, "s1", "cc")
        )

        EversenseHttp365Util.uploadGlucoseReadings(aapsLogger, prefs, readings, "TX99", "3.0")

        assertEquals(1, mockWebServer.requestCount)
        val body = mockWebServer.takeRequest().body!!.utf8()
        assertTrue(body.contains("\"CurrentGlucoseValue\":100"))
        assertTrue(body.contains("\"CurrentGlucoseValue\":110"))
        assertTrue(body.contains("\"CurrentGlucoseValue\":105"))
    }

    @Test
    fun `uploadGlucoseReadings does nothing when readings list is empty`(): Unit = runBlocking {
        EversenseHttp365Util.uploadGlucoseReadings(aapsLogger, prefs, emptyList(), "TX99", "1.0")

        assertEquals(0, mockWebServer.requestCount)
    }

    /**
     * The case that made missing DMS readings look like healthy uploads: a reading carrying no
     * raw BLE data is filtered out before the POST, nothing reaches the server, and this used to
     * return success — so the caller logged "1 reading(s) sent" for an upload that never left the
     * phone. It must report failure and say how many were skipped.
     */
    @Test
    fun `uploadGlucoseReadings reports a skip and not a success when no reading carries raw BLE data`(): Unit = runBlocking {
        val futureExpiry = System.currentTimeMillis() + 600_000L
        whenever(prefs.getLong(StorageKeys.ACCESS_TOKEN_EXPIRY, 0)).thenReturn(futureExpiry)
        whenever(prefs.getString(StorageKeys.ACCESS_TOKEN, null)).thenReturn("token")

        val readings = listOf(
            EversenseCGMResult(
                glucoseInMgDl = 120,
                datetime = 1700000000000L,
                trend = EversenseTrendArrow.FLAT,
                sensorId = "sensor_001",
                rawResponseHex = ""
            )
        )

        val result = EversenseHttp365Util.uploadGlucoseReadings(aapsLogger, prefs, readings, "TX1", "1.0")

        assertFalse(result.success, "Sending nothing is not a successful upload")
        assertEquals(0, result.sentCount)
        assertEquals(1, result.skippedNoRawData)
        assertEquals(0, mockWebServer.requestCount, "Nothing should have been POSTed")
    }

    @Test
    fun `uploadGlucoseReadings counts only readings that carry raw BLE data as sent`(): Unit = runBlocking {
        val futureExpiry = System.currentTimeMillis() + 600_000L
        whenever(prefs.getLong(StorageKeys.ACCESS_TOKEN_EXPIRY, 0)).thenReturn(futureExpiry)
        whenever(prefs.getString(StorageKeys.ACCESS_TOKEN, null)).thenReturn("token")
        mockWebServer.enqueue(MockResponse.Builder().code(200).body("[]").build())

        val readings = listOf(
            EversenseCGMResult(120, 1700000000000L, EversenseTrendArrow.FLAT, "sensor_001", "deadbeef"),
            EversenseCGMResult(121, 1700000300000L, EversenseTrendArrow.FLAT, "sensor_001", "")
        )

        val result = EversenseHttp365Util.uploadGlucoseReadings(aapsLogger, prefs, readings, "TX1", "1.0")

        assertTrue(result.success)
        assertEquals(1, result.sentCount, "Only the reading with raw data was sent")
        assertEquals(1, result.skippedNoRawData, "The other must be reported as skipped, not sent")
    }

    @Test
    fun `uploadGlucoseReadings does not throw on 4xx server error`(): Unit = runBlocking {
        val futureExpiry = System.currentTimeMillis() + 600_000L
        whenever(prefs.getLong(StorageKeys.ACCESS_TOKEN_EXPIRY, 0)).thenReturn(futureExpiry)
        whenever(prefs.getString(StorageKeys.ACCESS_TOKEN, null)).thenReturn("token")

        mockWebServer.enqueue(MockResponse.Builder().code(400).body("""{"error":"bad request"}""").build())

        val readings = listOf(
            EversenseCGMResult(120, System.currentTimeMillis(), EversenseTrendArrow.FLAT, "s1", "ff")
        )

        // Should not throw — errors are logged internally, returns false
        val result = EversenseHttp365Util.uploadGlucoseReadings(aapsLogger, prefs, readings, "TX1", "1.0")

        assertFalse(result.success, "Expected upload to fail on HTTP 400")
        assertEquals(0, result.sentCount, "A rejected request must not report readings as sent")
        assertEquals(400, result.httpStatus)
        assertEquals(1, mockWebServer.requestCount)
    }

    @Test
    fun `uploadGlucoseReadings does not throw on 5xx server error`(): Unit = runBlocking {
        val futureExpiry = System.currentTimeMillis() + 600_000L
        whenever(prefs.getLong(StorageKeys.ACCESS_TOKEN_EXPIRY, 0)).thenReturn(futureExpiry)
        whenever(prefs.getString(StorageKeys.ACCESS_TOKEN, null)).thenReturn("token")

        mockWebServer.enqueue(MockResponse.Builder().code(500).body("Internal Server Error").build())

        val readings = listOf(
            EversenseCGMResult(80, System.currentTimeMillis(), EversenseTrendArrow.FLAT, "s1", "01")
        )

        val result = EversenseHttp365Util.uploadGlucoseReadings(aapsLogger, prefs, readings, "TX1", "1.0")

        assertFalse(result.success, "Expected upload to fail on HTTP 500")
        assertEquals(0, result.sentCount, "A rejected request must not report readings as sent")
        assertEquals(500, result.httpStatus)
        assertEquals(1, mockWebServer.requestCount)
    }

    @Test
    fun `uploadGlucoseReadings skips upload when no valid token available`(): Unit = runBlocking {
        // Token expired and login fails
        whenever(prefs.getLong(StorageKeys.ACCESS_TOKEN_EXPIRY, 0)).thenReturn(0L)
        whenever(prefs.getString(StorageKeys.ACCESS_TOKEN, null)).thenReturn(null)

        mockWebServer.enqueue(MockResponse.Builder().code(401).body("""{"error":"unauthorized"}""").build())

        val readings = listOf(
            EversenseCGMResult(100, System.currentTimeMillis(), EversenseTrendArrow.FLAT, "s1", "ab")
        )

        EversenseHttp365Util.uploadGlucoseReadings(aapsLogger, prefs, readings, "TX1", "1.0")

        // Only the login attempt should have been made, not the upload
        assertEquals(1, mockWebServer.requestCount)
        assertEquals("/connect/token", mockWebServer.takeRequest().target)
    }

    // ─── login ───────────────────────────────────────────────────────────────

    @Test
    fun `login sends correct form-encoded body`(): Unit = runBlocking {
        whenever(prefs.getString(StorageKeys.SECURE_STATE, null)).thenReturn(
            """{"username":"testuser@test.com","password":"secret123"}"""
        )

        mockWebServer.enqueue(MockResponse.Builder().body(validTokenJson).code(200).build())

        val result = EversenseHttp365Util.login(aapsLogger, prefs)

        assertNotNull(result)
        assertEquals("test_access_token_abc123", result!!.access_token)
        assertEquals(3600, result.expires_in)

        val request = mockWebServer.takeRequest()
        val body = request.body!!.utf8()
        assertTrue(body.contains("grant_type=password"))
        assertTrue(body.contains("client_id=eversenseMMAAndroid"))
        assertTrue(body.contains("username=testuser%40test.com") || body.contains("username=testuser@test.com"))
    }

    @Test
    fun `login returns null on 401 response`(): Unit = runBlocking {
        whenever(prefs.getString(StorageKeys.SECURE_STATE, null)).thenReturn(
            """{"username":"bad@user.com","password":"wrong"}"""
        )

        mockWebServer.enqueue(MockResponse.Builder().code(401).body("""{"error":"invalid_grant"}""").build())

        val result = EversenseHttp365Util.login(aapsLogger, prefs)

        assertNull(result)
    }

    // ─── timestamp formatting (guards the thread-safe ThreadLocal change) ──────

    @Test
    fun `uploadGlucoseReadings formats timestamp as UTC in the expected pattern`(): Unit = runBlocking {
        val futureExpiry = System.currentTimeMillis() + 600_000L
        whenever(prefs.getLong(StorageKeys.ACCESS_TOKEN_EXPIRY, 0)).thenReturn(futureExpiry)
        whenever(prefs.getString(StorageKeys.ACCESS_TOKEN, null)).thenReturn("token")

        mockWebServer.enqueue(MockResponse.Builder().code(200).body("[]").build())

        // 1700000000000 ms == 2023-11-14T22:13:20 UTC. The formatter must emit UTC with
        // no offset, regardless of the machine's default time zone.
        val readings = listOf(
            EversenseCGMResult(120, 1700000000000L, EversenseTrendArrow.FLAT, "s1", "ab")
        )

        EversenseHttp365Util.uploadGlucoseReadings(aapsLogger, prefs, readings, "TX1", "1.0")

        val body = mockWebServer.takeRequest().body!!.utf8()
        assertTrue(
            body.contains("\"Timestamp\":\"2023-11-14T22:13:20\""),
            "Timestamp must be UTC in yyyy-MM-dd'T'HH:mm:ss; got: $body"
        )
    }
}

