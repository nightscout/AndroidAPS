package app.aaps.plugins.dexcomoneplus.session

import app.aaps.plugins.dexcomoneplus.oem.DeviceProfileRegistry
import app.aaps.plugins.dexcomoneplus.oem.OemDeviceProfile
import app.aaps.plugins.dexcomoneplus.parse.OnePlusByteWriter
import app.aaps.plugins.dexcomoneplus.parse.OnePlusFastCrc16
import app.aaps.plugins.dexcomoneplus.reconnect.OnePlusReconnectPolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The stale bond rule and the user's repair, see [OnePlusBondRepair].
 */
class OnePlusBondRepairTest {

    @Test
    fun `full pairings on a bonded link that end before any Control traffic count up`() {
        var count = 0
        count = OnePlusBondRepair.staleCycles(count, fullPairing = true, osBonded = true, provedHealthy = false)
        count = OnePlusBondRepair.staleCycles(count, fullPairing = true, osBonded = true, provedHealthy = false)
        assertEquals(2, count)
        assertEquals(OnePlusBondRepairState.BROKEN, OnePlusBondRepair.next(OnePlusBondRepairState.NONE, count, provedHealthy = false))
    }

    @Test
    fun `one stale cycle is not enough`() {
        val count = OnePlusBondRepair.staleCycles(0, fullPairing = true, osBonded = true, provedHealthy = false)
        assertEquals(OnePlusBondRepairState.NONE, OnePlusBondRepair.next(OnePlusBondRepairState.NONE, count, provedHealthy = false))
    }

    @Test
    fun `a healthy cycle clears the count and the state`() {
        assertEquals(0, OnePlusBondRepair.staleCycles(5, fullPairing = true, osBonded = true, provedHealthy = true))
        assertEquals(OnePlusBondRepairState.NONE, OnePlusBondRepair.next(OnePlusBondRepairState.BROKEN, 0, provedHealthy = true))
        assertEquals(OnePlusBondRepairState.NONE, OnePlusBondRepair.next(OnePlusBondRepairState.REPAIRING, 0, provedHealthy = true))
    }

    @Test
    fun `a saved key or no bond does not count`() {
        // A sensor with no session also drops the link after the handshake: with a saved key that is no stale bond.
        assertEquals(1, OnePlusBondRepair.staleCycles(1, fullPairing = false, osBonded = true, provedHealthy = false))
        // A first pairing, or the pairing after a repair, has no bond yet.
        assertEquals(1, OnePlusBondRepair.staleCycles(1, fullPairing = true, osBonded = false, provedHealthy = false))
    }

    @Test
    fun `a repair stays until a healthy cycle unless the bond goes stale again`() {
        assertEquals(OnePlusBondRepairState.REPAIRING, OnePlusBondRepair.next(OnePlusBondRepairState.REPAIRING, 1, provedHealthy = false))
        assertEquals(OnePlusBondRepairState.BROKEN, OnePlusBondRepair.next(OnePlusBondRepairState.REPAIRING, 2, provedHealthy = false))
    }

    private object NoRetryPause : OnePlusReconnectPolicy {
        override fun shouldRetry(attempt: Int, profile: OemDeviceProfile): Boolean = true
        override fun nextDelayMs(attempt: Int, profile: OemDeviceProfile): Long = 0L
    }

    /**
     * The field case: every full pairing is accepted, then the sensor closes the link before any
     * Control traffic. The user asks for a repair during call [repairAt]; the session stops at call
     * [stopAt].
     */
    private class AcceptedThenDropped(
        private val gatt: FakeOnePlusGatt,
        private val repairAt: Int,
        private val stopAt: Int,
    ) : OnePlusSessionAuth {

        var calls = 0
        lateinit var session: OnePlusBleSession

        override fun authenticate(pairingCode: String, savedSharedKey: ByteArray?): AuthResult {
            calls++
            if (calls == repairAt) session.requestBondRepair()
            if (calls >= stopAt) session.stop("test done")
            gatt.connected = false
            return AuthResult(ok = true, message = "keks_ok", sharedKey = ByteArray(16) { 1 })
        }
    }

    @Test
    fun `the session reports a broken bond and removes it only when asked and between two links`() {
        val gatt = FakeOnePlusGatt()
        val auth = AcceptedThenDropped(gatt, repairAt = 3, stopAt = 4)
        val states = mutableListOf<OnePlusBondRepairState>()
        val session = OnePlusBleSessionSkeleton(
            gatt = gatt,
            auth = auth,
            reconnectPolicy = NoRetryPause,
            profile = DeviceProfileRegistry.GenericFallback,
            requestNewSensorStart = false,
            beforeConnect = { _, _, _ -> OnePlusConnectPrep(advFresh = true) },
            postCycleAdvGuardMs = 1L,
            onBondRepair = { states += it },
        )
        auth.session = session

        session.startWithPairingCode("AA:BB:CC:DD:EE:FF", "1234")

        // Said at start, broken after the second stale cycle, repairing once the bond was removed after the third.
        assertEquals(listOf(OnePlusBondRepairState.NONE, OnePlusBondRepairState.BROKEN, OnePlusBondRepairState.REPAIRING), states)
        // Removed once, and never while a link was up.
        assertEquals(listOf(false), gatt.bondRemovalsWhileConnected)
        assertTrue(!gatt.bonded)
    }

    @Test
    fun `the session never removes the bond by itself`() {
        val gatt = FakeOnePlusGatt()
        val auth = AcceptedThenDropped(gatt, repairAt = Int.MAX_VALUE, stopAt = 5)
        val session = OnePlusBleSessionSkeleton(
            gatt = gatt,
            auth = auth,
            reconnectPolicy = NoRetryPause,
            profile = DeviceProfileRegistry.GenericFallback,
            requestNewSensorStart = false,
            beforeConnect = { _, _, _ -> OnePlusConnectPrep(advFresh = true) },
            postCycleAdvGuardMs = 1L,
        )
        auth.session = session

        session.startWithPairingCode("AA:BB:CC:DD:EE:FF", "1234")

        assertEquals(OnePlusBondRepairState.BROKEN, session.bondRepairState())
        assertEquals(emptyList(), gatt.bondRemovalsWhileConnected)
    }

    @Test
    fun `a repair asked while the bond is not broken removes nothing`() {
        val gatt = FakeOnePlusGatt()
        // Asked during the first cycle: after it the state is still NONE (one stale cycle only).
        val auth = AcceptedThenDropped(gatt, repairAt = 1, stopAt = 3)
        val states = mutableListOf<OnePlusBondRepairState>()
        val session = session(gatt, auth, states = states)
        auth.session = session

        session.startWithPairingCode("AA:BB:CC:DD:EE:FF", "1234")

        // The request was dropped, not kept for later: BROKEN came after it, and still no removal.
        assertEquals(OnePlusBondRepairState.BROKEN, session.bondRepairState())
        assertEquals(emptyList(), gatt.bondRemovalsWhileConnected)
        // NONE was said again when the request was dropped: the app showed REPAIRING from the tap.
        assertEquals(listOf(OnePlusBondRepairState.NONE, OnePlusBondRepairState.NONE, OnePlusBondRepairState.BROKEN), states)
    }

    @Test
    fun `a bond that could not be removed is reported broken again`() {
        val gatt = FakeOnePlusGatt().apply { removeBondWorks = false }
        val auth = RefusedLinkUp(repairAt = 1, stopAt = 2)
        val states = mutableListOf<OnePlusBondRepairState>()
        val session = session(gatt, auth, initial = OnePlusBondRepairState.BROKEN, states = states)
        auth.session = session

        session.startWithPairingCode("AA:BB:CC:DD:EE:FF", "1234")

        // Once at start, once after the failed removal, so the Repair button comes back.
        assertEquals(listOf(OnePlusBondRepairState.BROKEN, OnePlusBondRepairState.BROKEN), states)
        assertEquals(OnePlusBondRepairState.BROKEN, session.bondRepairState())
    }

    /** Every handshake fails while the link stays up, as after a failed cycle that is not the stale case. */
    private class RefusedLinkUp(private val repairAt: Int, private val stopAt: Int) : OnePlusSessionAuth {

        var calls = 0
        lateinit var session: OnePlusBleSession

        override fun authenticate(pairingCode: String, savedSharedKey: ByteArray?): AuthResult {
            calls++
            if (calls == repairAt) session.requestBondRepair()
            if (calls >= stopAt) session.stop("test done")
            return AuthResult(ok = false, message = "test handshake failed")
        }
    }

    @Test
    fun `a new session starts from the state of the session before it and says it`() {
        val gatt = FakeOnePlusGatt()
        val auth = RefusedLinkUp(repairAt = Int.MAX_VALUE, stopAt = 1)
        val states = mutableListOf<OnePlusBondRepairState>()
        val session = session(gatt, auth, initial = OnePlusBondRepairState.BROKEN, states = states)
        auth.session = session

        session.startWithPairingCode("AA:BB:CC:DD:EE:FF", "1234")

        assertEquals(OnePlusBondRepairState.BROKEN, states.first())
        assertEquals(OnePlusBondRepairState.BROKEN, session.bondRepairState())
    }

    @Test
    fun `the link is closed before the bond is removed`() {
        val gatt = FakeOnePlusGatt()
        // The link is still up after the failed handshake, when the repair runs.
        val auth = RefusedLinkUp(repairAt = 1, stopAt = 2)
        val session = session(gatt, auth, initial = OnePlusBondRepairState.BROKEN)
        auth.session = session

        session.startWithPairingCode("AA:BB:CC:DD:EE:FF", "1234")

        assertEquals(listOf(false), gatt.bondRemovalsWhileConnected)
        assertEquals(OnePlusBondRepairState.REPAIRING, session.bondRepairState())
    }

    /** A handshake with the saved key, accepted, with the link kept up; the session stops at call [stopAt]. */
    private class AcceptedLinkUp(private val stopAt: Int) : OnePlusSessionAuth {

        var calls = 0
        lateinit var session: OnePlusBleSession

        override fun authenticate(pairingCode: String, savedSharedKey: ByteArray?): AuthResult {
            calls++
            if (calls >= stopAt) session.stop("test done")
            return AuthResult(ok = true, message = "keks_ok", sharedKey = ByteArray(16) { 1 })
        }
    }

    /** One usable glucose packet on Control, as after the repair. */
    private fun glucosePacket(): ByteArray {
        val writer = OnePlusByteWriter(16)
        writer.put(0x4f)
        writer.put(0x00) // status
        writer.putInt(1) // sequence
        writer.putInt(100) // transmitter time
        writer.putShort(120) // glucose, not display only
        writer.put(0x06) // Ok
        writer.put(0) // trend
        writer.putShort(0) // predicted
        val raw = writer.array()
        val crc = OnePlusFastCrc16.calculate(raw, raw.size - 2)
        raw[raw.size - 2] = crc[0]
        raw[raw.size - 1] = crc[1]
        return raw
    }

    @Test
    fun `the repair notice goes as soon as the link is healthy and not at the end of the cycle`() {
        val gatt = FakeOnePlusGatt().apply {
            controlPackets.add(glucosePacket())
            closeLinkWhenControlRunsOut = true
        }
        val auth = AcceptedLinkUp(stopAt = 2)
        // Each reported state, with whether the link of the cycle was still up at that moment.
        val reports = mutableListOf<Pair<OnePlusBondRepairState, Boolean>>()
        val session = OnePlusBleSessionSkeleton(
            gatt = gatt,
            auth = auth,
            reconnectPolicy = NoRetryPause,
            profile = DeviceProfileRegistry.GenericFallback,
            requestNewSensorStart = false,
            beforeConnect = { _, _, _ -> OnePlusConnectPrep(advFresh = true) },
            postCycleAdvGuardMs = 1L,
            onBondRepair = { reports += it to gatt.connected },
            initialBondRepair = OnePlusBondRepairState.REPAIRING,
        )
        auth.session = session

        session.startWithPairingCode("AA:BB:CC:DD:EE:FF", "1234")

        assertEquals(listOf(OnePlusBondRepairState.REPAIRING to false, OnePlusBondRepairState.NONE to true), reports)
        assertEquals(OnePlusBondRepairState.NONE, session.bondRepairState())
    }

    private fun session(
        gatt: FakeOnePlusGatt,
        auth: OnePlusSessionAuth,
        initial: OnePlusBondRepairState = OnePlusBondRepairState.NONE,
        states: MutableList<OnePlusBondRepairState> = mutableListOf(),
    ) = OnePlusBleSessionSkeleton(
        gatt = gatt,
        auth = auth,
        reconnectPolicy = NoRetryPause,
        profile = DeviceProfileRegistry.GenericFallback,
        requestNewSensorStart = false,
        beforeConnect = { _, _, _ -> OnePlusConnectPrep(advFresh = true) },
        postCycleAdvGuardMs = 1L,
        onBondRepair = { states += it },
        initialBondRepair = initial,
    )
}
