package app.aaps.plugins.dexcomg7.driver.session

import app.aaps.plugins.dexcomg7.driver.gatt.G7GattClient
import app.aaps.plugins.dexcomg7.driver.oem.DeviceProfileRegistry
import app.aaps.plugins.dexcomg7.driver.oem.OemDeviceProfile
import app.aaps.plugins.dexcomg7.driver.oem.StandingConnect
import app.aaps.plugins.dexcomg7.driver.reconnect.G7ReconnectPolicy
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * How the watch waits for the sensor's next cycle (`standing`): with one standing connect
 * and no scan, where the phone scans all the time.
 *
 * Measured on a Galaxy Watch 5 with the scan wait: 34 minutes of Bluetooth scan in one hour, 18 % of
 * the battery. A watch that never heard its sensor was empty in 6 hours.
 */
class G7BleSessionStandingConnectTest {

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

    /** Every `autoConnect` ends without the sensor, as a standing connect does after a silent cycle. */
    private class SilentSensorGatt(
        private val real: FakeG7Gatt,
        private val stopAfterStandingConnects: Int,
    ) : G7GattClient by real {

        lateinit var session: G7BleSession
        var standingConnects = 0

        override fun connect(deviceAddress: String, autoConnect: Boolean) {
            real.connect(deviceAddress, autoConnect)
            if (!autoConnect) return
            standingConnects++
            if (standingConnects >= stopAfterStandingConnects) session.stop("test done")
            error("G7_GATT: connect/discover timeout 630000ms")
        }
    }

    private class Scans(private val fresh: Boolean) {

        val waits = mutableListOf<Long>()

        fun beforeConnect(attempt: Int, scanMs: Long?): G7ConnectPrep {
            if (scanMs != null) waits += scanMs
            // The first connect of the session comes from a sighting; after that the answer is the test's.
            return G7ConnectPrep(advFresh = attempt == 0 || fresh)
        }
    }

    /** A start with the sensor asleep: nothing at the first look, then seen in window [seenInWindow] (0 = never). */
    private class StartupScans(private val seenInWindow: Int) {

        val waits = mutableListOf<Long>()

        fun beforeConnect(scanMs: Long?): G7ConnectPrep {
            if (scanMs == null) return G7ConnectPrep(advFresh = false)
            waits += scanMs
            return G7ConnectPrep(advFresh = waits.size == seenInWindow)
        }
    }

    private fun session(
        gatt: G7GattClient,
        auth: G7SessionAuth,
        standing: Boolean,
        startupScanMs: Long = G7BleSessionCyclePolicy.STANDING_CONNECT_STARTUP_SCAN_MS,
        beforeConnect: (attempt: Int, scanMs: Long?) -> G7ConnectPrep,
    ) =
        G7BleSessionSkeleton(
            gatt = gatt,
            auth = auth,
            reconnectPolicy = NoRetryPause,
            profile = DeviceProfileRegistry.Watch,
            requestNewSensorStart = false,
            beforeConnect = { _, attempt, scanMs -> beforeConnect(attempt, scanMs) },
            postCycleAdvGuardMs = 1L,
            standing = StandingConnect(minGapMs = 1L, startupScanMs = startupScanMs, scanAfterMiss = true).takeIf { standing },
        )

    private fun session(gatt: G7GattClient, auth: G7SessionAuth, scans: Scans, standing: Boolean) =
        session(gatt, auth, standing) { attempt, scanMs -> scans.beforeConnect(attempt, scanMs) }

    @Test
    fun `after a start the watch scans until it sees the sensor and places no standing connect`() {
        val gatt = FakeG7Gatt()
        val auth = FailingAuth(stopAt = 1)
        val scans = StartupScans(seenInWindow = 3)
        val session = session(gatt, auth, standing = true) { _, scanMs -> scans.beforeConnect(scanMs) }
        auth.session = session

        session.startWithPairingCode(sensor, "1234")

        // Three scan windows, one after the other, then a direct connect. No standing connect.
        assertEquals(List(3) { G7BleSessionCyclePolicy.PERSISTENT_ADV_SCAN_MS }, scans.waits)
        assertEquals(listOf(false), gatt.autoConnects)
    }

    @Test
    fun `a watch that does not find its sensor at the start stops scanning and places a standing connect`() {
        val gatt = FakeG7Gatt()
        val auth = FailingAuth(stopAt = 1)
        val scans = StartupScans(seenInWindow = 0)
        // The start-up scan time is over at once.
        val session = session(gatt, auth, standing = true, startupScanMs = 0L) { _, scanMs -> scans.beforeConnect(scanMs) }
        auth.session = session

        session.startWithPairingCode(sensor, "1234")

        assertEquals(listOf(true), gatt.autoConnects)
        assertEquals(emptyList(), scans.waits)
    }

    @Test
    fun `after the sensor closed the link the watch places a standing connect and does not scan`() {
        val gatt = FakeG7Gatt().apply { linkDownStatus = G7BleSessionCyclePolicy.GATT_STATUS_PEER_TERMINATED }
        val auth = FailingAuth(stopAt = 2)
        val scans = Scans(fresh = true)
        val session = session(gatt, auth, scans, standing = true)
        auth.session = session

        session.startWithPairingCode(sensor, "1234")

        assertEquals(listOf(false, true), gatt.autoConnects)
        assertEquals(emptyList(), scans.waits)
    }

    @Test
    fun `the phone still scans for the next cycle`() {
        val gatt = FakeG7Gatt().apply { linkDownStatus = G7BleSessionCyclePolicy.GATT_STATUS_PEER_TERMINATED }
        val auth = FailingAuth(stopAt = 2)
        val scans = Scans(fresh = true)
        val session = session(gatt, auth, scans, standing = false)
        auth.session = session

        session.startWithPairingCode(sensor, "1234")

        assertEquals(listOf(false, false), gatt.autoConnects)
        assertEquals(listOf(G7BleSessionCyclePolicy.PERSISTENT_ADV_SCAN_MS), scans.waits)
    }

    @Test
    fun `a standing connect that ended without the sensor is followed by one scan window and the next standing connect`() {
        val real = FakeG7Gatt().apply { linkDownStatus = G7BleSessionCyclePolicy.GATT_STATUS_PEER_TERMINATED }
        val gatt = SilentSensorGatt(real, stopAfterStandingConnects = 3)
        val auth = FailingAuth(stopAt = Int.MAX_VALUE)
        val scans = Scans(fresh = false)
        val session = session(gatt, auth, scans, standing = true)
        auth.session = session
        gatt.session = session

        session.startWithPairingCode(sensor, "1234")

        // First link from a sighting, then three standing connects.
        assertEquals(listOf(false, true, true, true), real.autoConnects)
        // One scan window between two standing connects, never more: two gaps, two windows.
        assertEquals(
            listOf(G7BleSessionCyclePolicy.PERSISTENT_ADV_SCAN_MS, G7BleSessionCyclePolicy.PERSISTENT_ADV_SCAN_MS),
            scans.waits,
        )
    }

    @Test
    fun `a sensor seen in the scan window is connected to directly`() {
        val real = FakeG7Gatt().apply { linkDownStatus = G7BleSessionCyclePolicy.GATT_STATUS_PEER_TERMINATED }
        val gatt = SilentSensorGatt(real, stopAfterStandingConnects = Int.MAX_VALUE)
        // Calls: 1 after the first link, 2 after the direct connect that follows the sighting.
        val auth = FailingAuth(stopAt = 2)
        val scans = Scans(fresh = true)
        val session = session(gatt, auth, scans, standing = true)
        auth.session = session
        gatt.session = session

        session.startWithPairingCode(sensor, "1234")

        // Link, standing connect without the sensor, one window that sees it, a direct connect.
        assertEquals(listOf(false, true, false), real.autoConnects)
        assertEquals(listOf(G7BleSessionCyclePolicy.PERSISTENT_ADV_SCAN_MS), scans.waits)
    }

    @Test
    fun `the watch profile lets a standing connect wait for two sensor cycles`() {
        assertEquals(630_000L, DeviceProfileRegistry.Watch.autoConnectTimeoutMs)
        assertEquals(
            DeviceProfileRegistry.GenericFallback,
            DeviceProfileRegistry.Watch.copy(autoConnectTimeoutMs = DeviceProfileRegistry.GenericFallback.autoConnectTimeoutMs, standingConnect = null),
        )
    }

    // ---- iPhone: its timers stand still in the background, so a connect must always be in place ------------------------

    private class Leases : G7CpuLease {

        val holdsMs = mutableListOf<Long>()

        override fun hold(maxMillis: Long): G7CpuLease.Hold {
            holdsMs += maxMillis
            return object : G7CpuLease.Hold {
                override fun release() = Unit
            }
        }
    }

    private fun iPhoneSession(gatt: G7GattClient, auth: G7SessionAuth, scans: Scans, leases: Leases, minGapMs: Long) =
        G7BleSessionSkeleton(
            gatt = gatt,
            auth = auth,
            reconnectPolicy = NoRetryPause,
            profile = DeviceProfileRegistry.Apple,
            requestNewSensorStart = false,
            beforeConnect = { _, attempt, scanMs -> scans.beforeConnect(attempt, scanMs).copy(advFresh = false) },
            postCycleAdvGuardMs = GUARD_MS,
            cpuLease = leases,
            sensorClosedStatus = CLOSED_BY_SENSOR_ON_IOS,
            standing = DeviceProfileRegistry.Apple.standingConnect?.copy(minGapMs = minGapMs),
        )

    @Test
    fun `an iPhone places its connect at once at the start and never scans`() {
        val gatt = FakeG7Gatt().apply { linkDownStatus = LOST_ON_IOS }
        val auth = FailingAuth(stopAt = 3)
        val scans = Scans(fresh = true)
        val session = iPhoneSession(gatt, auth, scans, Leases(), minGapMs = 1L)
        auth.session = session

        session.startWithPairingCode(sensor, "1234")

        assertEquals(listOf(true, true, true), gatt.autoConnects)
        assertEquals(emptyList(), scans.waits)
    }

    @Test
    fun `an iPhone stays awake through the end of the burst of a sensor that closed the link`() {
        val gatt = FakeG7Gatt().apply { linkDownStatus = CLOSED_BY_SENSOR_ON_IOS }
        val auth = FailingAuth(stopAt = 2)
        val leases = Leases()
        val session = iPhoneSession(gatt, auth, Scans(fresh = false), leases, minGapMs = 1L)
        auth.session = session

        session.startWithPairingCode(sensor, "1234")

        assertEquals(listOf(true, true), gatt.autoConnects)
        assertEquals(1, leases.holdsMs.count { it == GUARD_MS + G7BleSessionCyclePolicy.STANDING_CONNECT_GUARD_WAKE_LOCK_MARGIN_MS })
    }

    @Test
    fun `an iPhone stays awake through the gap before the next connect`() {
        val gatt = FakeG7Gatt().apply { linkDownStatus = LOST_ON_IOS }
        val auth = FailingAuth(stopAt = 2)
        val leases = Leases()
        val session = iPhoneSession(gatt, auth, Scans(fresh = false), leases, minGapMs = 300L)
        auth.session = session

        session.startWithPairingCode(sensor, "1234")

        assertEquals(listOf(true, true), gatt.autoConnects)
        val margin = G7BleSessionCyclePolicy.STANDING_CONNECT_GUARD_WAKE_LOCK_MARGIN_MS
        assertEquals(1, leases.holdsMs.count { it in margin + 1..margin + 300L }, "${leases.holdsMs}")
    }

    private companion object {

        const val GUARD_MS = 5L

        /** `CBError.peripheralDisconnected` and `CBError.connectionTimeout` */
        const val CLOSED_BY_SENSOR_ON_IOS = 7
        const val LOST_ON_IOS = 6
    }
}
