package app.aaps.plugins.dexcomg7.driver.session

import app.aaps.plugins.dexcomg7.driver.gatt.G7GattClient
import app.aaps.plugins.dexcomg7.driver.gatt.G7KeksNotify
import app.aaps.plugins.dexcomg7.driver.parse.G7EGlucoseTx
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * When Bluetooth on the phone goes off, Android may not report that the link is down: the client
 * stays "connected" and every write fails. The Control loop must then end, so that the session
 * connects again (S10+, 2026-12-22: no reading until AAPS was restarted).
 */
class G7EgvLinkLostTest {

    @Test
    fun `EGV requests that fail in a row end the loop as a failure`() {
        val gatt = FailingGatt(failures = Int.MAX_VALUE)
        val session = G7EgvSession(gatt = gatt)

        assertThrows<IllegalStateException> {
            session.run(shouldContinue = { true }, notifyTimeoutMs = 1L, rewriteIntervalMs = Long.MAX_VALUE)
        }

        assertThat(gatt.egvWrites).isEqualTo(G7EgvSession.MAX_FAILED_EGV_WRITES)
    }

    @Test
    fun `a write that fails once does not end the loop`() {
        val gatt = FailingGatt(failures = 1)
        val session = G7EgvSession(gatt = gatt)
        var turns = 10

        session.run(shouldContinue = { turns-- > 0 }, notifyTimeoutMs = 1L, rewriteIntervalMs = Long.MAX_VALUE)

        assertThat(gatt.egvWrites).isGreaterThan(G7EgvSession.MAX_FAILED_EGV_WRITES)
    }

    /** "Connected", hears nothing, and fails the first [failures] EGV requests. */
    private class FailingGatt(private val failures: Int) : G7GattClient {

        var egvWrites = 0

        override fun writeControl(payload: ByteArray?) {
            if (payload == null || payload.isEmpty() || payload[0] != G7EGlucoseTx.OPCODE) return
            egvWrites++
            if (egvWrites <= failures) throw IllegalStateException("G7_GATT: write Control failed")
        }

        override fun connect(deviceAddress: String, autoConnect: Boolean) = error("not used in this test")
        override fun disconnect() = Unit
        override fun isConnected(): Boolean = true
        override fun writeAuthentication(payload: ByteArray?) = Unit
        override fun writeExtraData(payload: ByteArray?) = Unit
        override fun enableControlNotifications() = Unit
        override fun enableControlIndications() = Unit
        override fun enableBackfillNotifications() = Unit
        override fun isBonded(): Boolean = true
        override fun createBond(): Boolean = true
        override fun removeBond(): Boolean = false
        override fun awaitBondComplete(timeoutMs: Long): Boolean = true
        override fun awaitKeksNotify(timeoutMs: Long): G7KeksNotify? = null
        override fun awaitNotify(timeoutMs: Long): ByteArray? = null
        override fun awaitControlNotify(timeoutMs: Long): ByteArray? = null
        override fun awaitBackfillNotify(timeoutMs: Long): ByteArray? = null
    }
}
