package app.aaps.plugins.dexcomg7.driver.reconnect

import app.aaps.plugins.dexcomg7.driver.oem.DeviceProfileRegistry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OemAwareReconnectPolicyTest {

    private val policy = OemAwareReconnectPolicy()

    @Test
    fun `pixel profile retries within connectRetryCount`() {
        val profile = DeviceProfileRegistry.PixelDefault
        assertTrue(policy.shouldRetry(0, profile))
        assertTrue(policy.shouldRetry(profile.connectRetryCount - 1, profile))
        assertFalse(policy.shouldRetry(profile.connectRetryCount, profile))
        // Non-aggressive: flat base delay, independent of attempt index.
        assertEquals(profile.connectRetryDelayMs, policy.nextDelayMs(0, profile))
        assertEquals(profile.connectRetryDelayMs, policy.nextDelayMs(5, profile))
    }

    @Test
    fun `aggressive profile uses fast first retry then capped linear backoff`() {
        val profile = DeviceProfileRegistry.SamsungDefault
        assertTrue(profile.aggressiveReconnect)
        assertEquals(10_000L, profile.connectRetryDelayMs)
        assertEquals(0, profile.autoConnectFromAttempt)
        assertTrue(profile.requireAdvBeforeConnect)
        assertEquals(8_000L, profile.preConnectScanMs)
        // First reconnect is fast to catch the next ADV window (was base*2 = 20 s).
        assertEquals(OemAwareReconnectPolicy.FIRST_RETRY_MS, policy.nextDelayMs(1, profile))
        // Then linear from the base…
        assertEquals(profile.connectRetryDelayMs, policy.nextDelayMs(2, profile))
        assertEquals(profile.connectRetryDelayMs * 2, policy.nextDelayMs(3, profile))
        // …capped so late attempts never stretch to minute-scale gaps.
        assertEquals(OemAwareReconnectPolicy.MAX_RECONNECT_DELAY_MS, policy.nextDelayMs(10, profile))
    }
}
