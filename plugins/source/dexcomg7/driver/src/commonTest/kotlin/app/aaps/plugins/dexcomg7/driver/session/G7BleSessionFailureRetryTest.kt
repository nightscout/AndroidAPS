package app.aaps.plugins.dexcomg7.driver.session

import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import app.aaps.plugins.dexcomg7.driver.oem.DeviceProfileRegistry
import app.aaps.plugins.dexcomg7.driver.oem.OemDeviceProfile
import app.aaps.plugins.dexcomg7.driver.pairing.G7PairingCerts
import app.aaps.plugins.dexcomg7.driver.reconnect.G7ReconnectPolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

/**
 * The retry after a cycle that reached the sensor and then failed, on an Android phone that waits for
 * advertisements (GENERIC_FALLBACK).
 *
 * Field report 2026-11-14 (Cubot, snoop log): when the sensor closes the link itself (GATT status 19)
 * it sleeps until its next cycle, so an autoConnect parked at once cannot succeed. After a lost link
 * (status 8) the sensor is sometimes still awake, and the immediate park saved the cycle.
 */
class G7BleSessionFailureRetryTest {

    private val sensor = "AA:BB:CC:DD:EE:FF"

    private object NoRetryPause : G7ReconnectPolicy {
        override fun shouldRetry(attempt: Int, profile: OemDeviceProfile): Boolean = true
        override fun nextDelayMs(attempt: Int, profile: OemDeviceProfile): Long = 0L
    }

    /** The link comes up, then every handshake fails; the session stops at call [stopAt]. */
    private class FailingAuth(private val stopAt: Int) : G7SessionAuth {
        var calls = 0
        lateinit var session: G7BleSession
        override fun authenticate(pairingCode: String, savedSharedKey: ByteArray?): AuthResult {
            calls++
            if (calls >= stopAt) session.stop("test done")
            return AuthResult(ok = false, message = "G7_AUTH: GATT disconnected")
        }
    }

    private class Run(val gatt: FakeG7Gatt, val scanWaits: List<Long>)

    private fun run(linkDownStatus: Int?): Run {
        val gatt = FakeG7Gatt().apply { this.linkDownStatus = linkDownStatus }
        val auth = FailingAuth(stopAt = 2)
        val scanWaits = mutableListOf<Long>()
        val session = G7BleSessionSkeleton(
            gatt = gatt,
            auth = auth,
            reconnectPolicy = NoRetryPause,
            profile = DeviceProfileRegistry.GenericFallback,
            requestNewSensorStart = false,
            beforeConnect = { _, _, scanMs ->
                if (scanMs != null) scanWaits += scanMs
                G7ConnectPrep(advFresh = true)
            },
            postCycleAdvGuardMs = 1L,
        )
        auth.session = session
        session.startWithPairingCode(sensor, "1234")
        return Run(gatt, scanWaits)
    }

    @Test
    fun `after the sensor closed the link the session waits for its next cycle instead of parking an autoConnect`() {
        val run = run(linkDownStatus = G7BleSessionCyclePolicy.GATT_STATUS_PEER_TERMINATED)

        // Second connect comes from a fresh advertisement (hard connect), after a scan wait.
        assertEquals(listOf(false, false), run.gatt.autoConnects)
        assertEquals(listOf(G7BleSessionCyclePolicy.PERSISTENT_ADV_SCAN_MS), run.scanWaits)
    }

    @Test
    fun `after a lost link the session still parks an autoConnect at once`() {
        val run = run(linkDownStatus = 8)

        assertEquals(listOf(false, true), run.gatt.autoConnects)
        assertEquals(emptyList(), run.scanWaits)
    }

    @Test
    fun `with no link down status the immediate autoConnect stays as before`() {
        val run = run(linkDownStatus = null)

        assertEquals(listOf(false, true), run.gatt.autoConnects)
        assertEquals(emptyList(), run.scanWaits)
    }

    /** The handshake throws, as a write does when the sensor drops the link in the middle of it. */
    private class ThrowingAuth(private val stopAt: Int) : G7SessionAuth {
        var calls = 0
        lateinit var session: G7BleSession
        override fun authenticate(pairingCode: String, savedSharedKey: ByteArray?): AuthResult {
            calls++
            if (calls >= stopAt) session.stop("test done")
            error("G7_GATT: write Auth status=257")
        }
    }

    private fun sessionWith(gatt: FakeG7Gatt, auth: G7SessionAuth, errors: MutableList<String>) =
        G7BleSessionSkeleton(
            gatt = gatt,
            auth = auth,
            reconnectPolicy = NoRetryPause,
            profile = DeviceProfileRegistry.GenericFallback,
            requestNewSensorStart = false,
            onError = { message, _ -> errors += message },
            beforeConnect = { _, _, _ -> G7ConnectPrep(advFresh = true) },
            postCycleAdvGuardMs = 1L,
        )

    @Test
    fun `a handshake that throws is a failed cycle and the session connects again`() {
        val gatt = FakeG7Gatt()
        val auth = ThrowingAuth(stopAt = 2)
        val errors = mutableListOf<String>()
        val session = sessionWith(gatt, auth, errors)
        auth.session = session

        // Before the fix the exception left startWithPairingCode here, after one connect.
        session.startWithPairingCode(sensor, "1234")

        assertEquals(2, gatt.connects)
        assertEquals(listOf("G7_GATT: write Auth status=257"), errors)
    }

    /** A new attempt would end at the same question of the sensor. The saved key was not the problem, so it stays. */
    @Test
    fun `a session without the pairing certificates stops and says why`() {
        val gatt = FakeG7Gatt()
        var asked = 0
        val auth = object : G7SessionAuth {
            override fun authenticate(pairingCode: String, savedSharedKey: ByteArray?): AuthResult {
                asked++
                return AuthResult(ok = false, message = "${G7PairingCerts.MESSAGE_MISSING}: test", certsMissing = true)
            }
        }
        val errors = mutableListOf<Pair<String, Boolean>>()
        val states = mutableListOf<G7WarmupState>()
        var keyCleared = false
        val session = G7BleSessionSkeleton(
            gatt = gatt,
            auth = auth,
            reconnectPolicy = NoRetryPause,
            profile = DeviceProfileRegistry.GenericFallback,
            requestNewSensorStart = false,
            onWarmup = { states += it },
            onError = { message, fatal -> errors += message to fatal },
            onAuthInvalidate = { keyCleared = true },
            beforeConnect = { _, _, _ -> G7ConnectPrep(advFresh = true) },
            postCycleAdvGuardMs = 1L,
        )

        session.startWithPairingCode(sensor, "1234")

        assertFalse(keyCleared)
        assertEquals(1, asked)
        assertEquals(1, gatt.connects)
        assertFalse(gatt.connected)
        assertEquals(listOf("${G7PairingCerts.MESSAGE_MISSING}: test" to true), errors)
        assertEquals(G7WarmupState.Phase.FAILED, states.last().phase)
    }

    @Test
    fun `a session that ends by an exception does not leave its link open`() {
        val gatt = FakeG7Gatt()
        val auth = object : G7SessionAuth {
            override fun authenticate(pairingCode: String, savedSharedKey: ByteArray?): AuthResult =
                AuthResult(ok = false, message = "G7_AUTH: GATT disconnected")
        }
        // The callback of the session throws, so the exception leaves the session.
        val session = G7BleSessionSkeleton(
            gatt = gatt,
            auth = auth,
            reconnectPolicy = NoRetryPause,
            profile = DeviceProfileRegistry.GenericFallback,
            requestNewSensorStart = false,
            onError = { _, _ -> error("a watcher failed") },
            beforeConnect = { _, _, _ -> G7ConnectPrep(advFresh = true) },
            postCycleAdvGuardMs = 1L,
        )

        assertFailsWith<IllegalStateException> { session.startWithPairingCode(sensor, "1234") }

        assertEquals(1, gatt.connects)
        assertFalse(gatt.connected)
    }
}
