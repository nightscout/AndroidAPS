package app.aaps.plugins.dexcomg7.driver.session

import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import app.aaps.plugins.dexcomg7.driver.oem.DeviceProfileRegistry
import app.aaps.plugins.dexcomg7.driver.oem.OemProfileId
import app.aaps.plugins.dexcomg7.driver.scan.G7ScanBudget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class G7BleSessionCyclePolicyTest {

    @Test
    fun `successful collection waits for advertisement and suppresses SessionStart`() {
        val reconnectAttempt = G7BleSessionCyclePolicy.POST_COLLECTION_RECONNECT_ATTEMPT

        assertTrue(G7BleSessionCyclePolicy.waitForAdvertisementAfterExit(
                sessionProvedHealthy = true,
            ),)
        assertFalse(G7SessionStartPolicy.wantSessionStartOnAttempt(
                requestNewSensorStart = true,
                attempt = reconnectAttempt,
            ),)
        assertFalse(G7BleSessionCyclePolicy.applyFailureBudget(
                preparedPostCollectionAdvertisement = true,
            ),)
        assertTrue(G7BleSessionCyclePolicy.requireFreshAdvertisementBeforeReconnect(
                persistentAdvertisementMode = true,
            ),)
        assertFalse(G7BleSessionCyclePolicy.allowConnection(
                restoredSessionMode = true,
                advertisementFresh = false,
            ),)
        assertTrue(G7BleSessionCyclePolicy.allowConnection(
                restoredSessionMode = true,
                advertisementFresh = true,
            ),)
    }

    @Test
    fun `a restored session can leave the persistent wait through the blind-connect escape`() {
        val silence = G7BleSessionCyclePolicy.BLIND_CONNECT_AFTER_ADV_SILENCE_MS

        // Before the escape delay the restored session still refuses an ADV-less connect…
        assertFalse(G7BleSessionCyclePolicy.authorizeBlindConnect(silence - 1))
        assertFalse(G7BleSessionCyclePolicy.allowConnection(
                restoredSessionMode = true,
                advertisementFresh = false,
                blindFallbackAuthorized = false,
            ),)

        // …and once the silence is long enough it may connect without a sighting. Without this the
        // wait is unbounded (field log 2026-08-03: 18 min, no glucose, no error, no retry).
        assertTrue(G7BleSessionCyclePolicy.authorizeBlindConnect(silence))
        assertTrue(G7BleSessionCyclePolicy.allowConnection(
                restoredSessionMode = true,
                advertisementFresh = false,
                blindFallbackAuthorized = true,
            ),)
    }

    @Test
    fun `stale MAC is suspected from silence alone — a foreign ONE+ is not required`() {
        val threshold = G7BleSessionCyclePolicy.STALE_MAC_SUSPICION_AFTER_MS

        assertTrue(G7BleSessionCyclePolicy.suspectStaleMac(continuousAdvSilenceMs = threshold, foreignSightings = 0))
        assertFalse(G7BleSessionCyclePolicy.suspectStaleMac(continuousAdvSilenceMs = threshold - 1, foreignSightings = 0))
        assertFalse(G7BleSessionCyclePolicy.suspectStaleMac(continuousAdvSilenceMs = threshold - 1, foreignSightings = 1))
        assertTrue(G7BleSessionCyclePolicy.suspectStaleMac(continuousAdvSilenceMs = threshold, foreignSightings = 1))
    }

    @Test
    fun `the wait reports whole minutes of silence`() {
        assertEquals(0L, G7BleSessionCyclePolicy.advSilenceMinutes(-5L))
        assertEquals(0L, G7BleSessionCyclePolicy.advSilenceMinutes(59_999L))
        assertEquals(1L, G7BleSessionCyclePolicy.advSilenceMinutes(60_000L))
        assertEquals(11L, G7BleSessionCyclePolicy.advSilenceMinutes(11L * 60_000L))
    }

    @Test
    fun `blind-connect escape fires before the stale-MAC suspicion is conclusive`() {
        assertTrue(G7BleSessionCyclePolicy.BLIND_CONNECT_AFTER_ADV_SILENCE_MS < G7BleSessionCyclePolicy.STALE_MAC_SUSPICION_AFTER_MS)
    }

    @Test
    fun `warm-up Control traffic proves the session so a duty cycle does not burn the retry budget`() {
        // The reported field failure: a warming sensor never sends usable glucose, so every duty
        // cycle used the bounded budget and warm-up always ended in FAILED.
        assertTrue(G7BleSessionCyclePolicy.controlTrafficProvesSession(G7WarmupState.Phase.WARMING))
        assertTrue(G7BleSessionCyclePolicy.controlTrafficProvesSession(G7WarmupState.Phase.READY))
        assertTrue(G7BleSessionCyclePolicy.waitForAdvertisementAfterExit(
                sessionProvedHealthy = G7BleSessionCyclePolicy.controlTrafficProvesSession(
                    G7WarmupState.Phase.WARMING,
                ),
            ),)

        // A stopped / expired / failed sensor keeps the bounded budget: waiting for its advertisement
        // would hide a real failure.
        listOf(
            G7WarmupState.Phase.FAILED,
            G7WarmupState.Phase.IDLE,
            G7WarmupState.Phase.PAIRING,
            G7WarmupState.Phase.CONNECTING,
            G7WarmupState.Phase.RECONNECTING,
        ).forEach { phase ->
            assertFalse(G7BleSessionCyclePolicy.controlTrafficProvesSession(phase))
        }
    }

    @Test
    fun `a session with proven Control traffic recovers from an exhausted retry budget`() {
        assertTrue(G7BleSessionCyclePolicy.recoverExhaustedBudgetWithPersistentWait(
                sessionEverProvedControlChannel = true,
            ),)
    }

    @Test
    fun `a sensor that never sent Control traffic still ends in the terminal failure`() {
        // Wrong PIN or wrong sensor — but also the case that made a working pairing impossible:
        // a sensor with no session started authenticates fully, then hangs up on the first glucose
        // request. Recovering there would loop for ever, and SessionStart (attempt 0 only) could
        // never be re-issued. The terminal failure is what lets the user start the sensor again.
        assertFalse(G7BleSessionCyclePolicy.recoverExhaustedBudgetWithPersistentWait(
                sessionEverProvedControlChannel = false,
            ),)
    }

    @Test
    fun `the state the sensor sent holds between two radio windows until it sends another one`() {
        val failed = 0x19

        // What the sensor says now always wins.
        assertEquals(0x06, G7BleSessionCyclePolicy.sensorStateCodeAfter(
                previousCode = failed,
                state = G7WarmupState(phase = G7WarmupState.Phase.READY, sensorStateCode = 0x06),
            ),)

        // Kept while the phone works on the link, and through a failure the phone concluded itself:
        // a session that gives up on a failed sensor is still a failed sensor.
        listOf(
            G7WarmupState.Phase.PAIRING,
            G7WarmupState.Phase.CONNECTING,
            G7WarmupState.Phase.RECONNECTING,
            G7WarmupState.Phase.FAILED,
        ).forEach { phase ->
            assertEquals(failed, G7BleSessionCyclePolicy.sensorStateCodeAfter(previousCode = failed, state = G7WarmupState(phase = phase)))
        }

        // Forgotten when the sensor says something without its byte, and when the session stops.
        listOf(
            G7WarmupState.Phase.WARMING,
            G7WarmupState.Phase.READY,
            G7WarmupState.Phase.IDLE,
        ).forEach { phase ->
            assertNull(G7BleSessionCyclePolicy.sensorStateCodeAfter(previousCode = failed, state = G7WarmupState(phase = phase)))
        }
    }

    @Test
    fun `the warm-up deadline survives the connection phases and is dropped when warm-up ends`() {
        val endsAt = 1_700_000_000_000L

        // Learned from a WARMING packet…
        assertEquals(endsAt, G7BleSessionCyclePolicy.warmupDeadlineAfter(
                previousEndsAtMs = null,
                state = G7WarmupState(
                    phase = G7WarmupState.Phase.WARMING,
                    endsAtEpochMs = endsAt,
                ),
            ),)

        // …kept while the link is re-established (the UI countdown used to blank out here)…
        listOf(
            G7WarmupState.Phase.CONNECTING,
            G7WarmupState.Phase.RECONNECTING,
            G7WarmupState.Phase.PAIRING,
        ).forEach { phase ->
            assertEquals(endsAt, G7BleSessionCyclePolicy.warmupDeadlineAfter(
                    previousEndsAtMs = endsAt,
                    state = G7WarmupState(phase = phase),
                ),)
        }

        // …a WARMING packet without its own clock keeps the known deadline…
        assertEquals(endsAt, G7BleSessionCyclePolicy.warmupDeadlineAfter(
                previousEndsAtMs = endsAt,
                state = G7WarmupState(phase = G7WarmupState.Phase.WARMING),
            ),)

        // …and it is dropped once warm-up is over, stopped or failed.
        listOf(
            G7WarmupState.Phase.READY,
            G7WarmupState.Phase.IDLE,
            G7WarmupState.Phase.FAILED,
        ).forEach { phase ->
            assertNull(G7BleSessionCyclePolicy.warmupDeadlineAfter(
                    previousEndsAtMs = endsAt,
                    state = G7WarmupState(phase = phase),
                ),)
        }
    }

    @Test
    fun `exit before any control traffic and unprepared retry retain failure budget`() {
        assertFalse(G7BleSessionCyclePolicy.waitForAdvertisementAfterExit(
                sessionProvedHealthy = false,
            ),)
        assertTrue(G7BleSessionCyclePolicy.applyFailureBudget(
                preparedPostCollectionAdvertisement = false,
            ),)
        assertFalse(G7BleSessionCyclePolicy.requireFreshAdvertisementBeforeReconnect(
                persistentAdvertisementMode = false,
            ),)
        assertTrue(G7BleSessionCyclePolicy.allowConnection(
                restoredSessionMode = false,
                advertisementFresh = false,
            ),)
    }

    @Test
    fun `persistent failure raises the strategy index instead of pinning it at 1`() {
        assertEquals(2, G7BleSessionCyclePolicy.nextPersistentAttempt(1))
        assertEquals(3, G7BleSessionCyclePolicy.nextPersistentAttempt(2))
    }

    @Test
    fun `Samsung still parks autoConnect on attempt 1 when there is no fresh ADV`() {
        // SamsungDefault.autoConnectFromAttempt = 0. This is the field-proven park; do not change it.
        assertTrue(G7BleSessionCyclePolicy.useAutoConnect(
                advFresh = false,
                attempt = 1,
                autoConnectFromAttempt = 0,
            ),)
        assertFalse(G7BleSessionCyclePolicy.useAutoConnect(
                advFresh = true,
                attempt = 1,
                autoConnectFromAttempt = 0,
            ),)
    }

    @Test
    fun `Generic reaches autoConnect on attempt 2 and not on the pinned attempt 1`() {
        assertFalse(G7BleSessionCyclePolicy.useAutoConnect(
                advFresh = false,
                attempt = 1,
                autoConnectFromAttempt = 2,
            ),)
        assertTrue(G7BleSessionCyclePolicy.useAutoConnect(
                advFresh = false,
                attempt = 2,
                autoConnectFromAttempt = 2,
            ),)
    }

    @Test
    fun `Generic skips the ADV wait after a failed hard connect so autoConnect can run now`() {
        assertTrue(G7BleSessionCyclePolicy.skipAdvWaitAfterFailedConnect(
                lastConnectUsedAutoConnect = false,
                nextAttempt = 2,
                autoConnectFromAttempt = 2,
            ),)
    }

    @Test
    fun `Samsung does not skip the ADV wait after a failed autoConnect — no GATT storm`() {
        assertFalse(G7BleSessionCyclePolicy.skipAdvWaitAfterFailedConnect(
                lastConnectUsedAutoConnect = true,
                nextAttempt = 2,
                autoConnectFromAttempt = 0,
            ),)
    }

    @Test
    fun `a sensor that closed the link itself is not chased with an immediate autoConnect`() {
        assertEquals(G7BleSessionCyclePolicy.FailureRetry.WAIT_AFTER_SENSOR_CLOSE, G7BleSessionCyclePolicy.retryAfterFailure(
                sensorReached = true,
                linkDownStatus = G7BleSessionCyclePolicy.GATT_STATUS_PEER_TERMINATED,
                lastConnectUsedAutoConnect = false,
                nextAttempt = 1,
                autoConnectFromAttempt = 0,
            ),)
    }

    @Test
    fun `a lost link after a hard connect keeps the immediate autoConnect`() {
        assertEquals(G7BleSessionCyclePolicy.FailureRetry.IMMEDIATE_AUTO_CONNECT, G7BleSessionCyclePolicy.retryAfterFailure(
                sensorReached = true,
                linkDownStatus = 8,
                lastConnectUsedAutoConnect = false,
                nextAttempt = 1,
                autoConnectFromAttempt = 0,
            ),)
    }

    @Test
    fun `status 19 before the sensor was reached is not a sensor close`() {
        assertEquals(G7BleSessionCyclePolicy.FailureRetry.IMMEDIATE_AUTO_CONNECT, G7BleSessionCyclePolicy.retryAfterFailure(
                sensorReached = false,
                linkDownStatus = G7BleSessionCyclePolicy.GATT_STATUS_PEER_TERMINATED,
                lastConnectUsedAutoConnect = false,
                nextAttempt = 1,
                autoConnectFromAttempt = 0,
            ),)
    }

    @Test
    fun `a sensor close after an autoConnect also waits with the guard`() {
        assertEquals(G7BleSessionCyclePolicy.FailureRetry.WAIT_AFTER_SENSOR_CLOSE, G7BleSessionCyclePolicy.retryAfterFailure(
                sensorReached = true,
                linkDownStatus = G7BleSessionCyclePolicy.GATT_STATUS_PEER_TERMINATED,
                lastConnectUsedAutoConnect = true,
                nextAttempt = 2,
                autoConnectFromAttempt = 0,
            ),)
    }

    @Test
    fun `a failed autoConnect still waits for the advertisement`() {
        assertEquals(G7BleSessionCyclePolicy.FailureRetry.WAIT_FOR_ADV, G7BleSessionCyclePolicy.retryAfterFailure(
                sensorReached = false,
                linkDownStatus = null,
                lastConnectUsedAutoConnect = true,
                nextAttempt = 2,
                autoConnectFromAttempt = 0,
            ),)
    }

    @Test
    fun `a second blind connect waits a full silence window after the last one`() {
        val silence = G7BleSessionCyclePolicy.BLIND_CONNECT_AFTER_ADV_SILENCE_MS

        assertFalse(G7BleSessionCyclePolicy.authorizeBlindConnect(
                continuousAdvSilenceMs = silence,
                msSinceLastBlindConnect = 30_000L,
            ),)
        assertTrue(G7BleSessionCyclePolicy.authorizeBlindConnect(
                continuousAdvSilenceMs = silence + silence,
                msSinceLastBlindConnect = silence,
            ),)
    }

    @Test
    fun `the persistent ADV wait stays inside the platform scan quota with both slots running`() {
        val cycleMs = G7BleSessionCyclePolicy.PERSISTENT_ADV_SCAN_MS +
            G7BleSessionCyclePolicy.ADV_WAIT_RESTART_DELAY_MS
        val startsPerWindowPerSlot = G7ScanBudget.WINDOW_MS.toDouble() / cycleMs
        val bothSlots = 2 * startsPerWindowPerSlot

        // The regression this guards: the wait used OemDeviceProfile.preConnectScanMs (3 s on
        // Generic, 2 s on Pixel) plus a 250 ms pause, i.e. a 3.25 s / 2.25 s cycle. That is 18 and
        // 27 scan starts per minute against a platform allowance of 10 — a single slot was over
        // quota on its own, and the app throttled itself blind trying to compensate.
        assertTrue(bothSlots < G7ScanBudget.MAX_STARTS_PER_WINDOW.toDouble())
        assertTrue(startsPerWindowPerSlot < G7ScanBudget.MAX_STARTS_PER_WINDOW_PLATFORM.toDouble() / 2)
    }

    /**
     * The busy-radio case: car Bluetooth, a headset playing audio, a crowded metro. Every connect
     * fails and no ADV is heard for an hour. The session must keep trying, and must not turn that
     * into a burst of connects. See the KDoc of [G7BleSessionCyclePolicy].
     */
    @Test
    fun `an hour of failed connects on a busy radio never ends the session and never bursts connects`() {
        val hourMs = 60L * 60_000L
        val stepMs = 10_000L
        for (id in OemProfileId.entries) {
            val profile = DeviceProfileRegistry.byId(id)

            // Never a terminal failure once the sensor has sent Control traffic.
            assertTrue(G7BleSessionCyclePolicy.recoverExhaustedBudgetWithPersistentWait(true))
            assertFalse(G7BleSessionCyclePolicy.applyFailureBudget(preparedPostCollectionAdvertisement = true))

            // A failed connect is retried without an ADV wait at most once in a row.
            var attempt = G7BleSessionCyclePolicy.POST_COLLECTION_RECONNECT_ATTEMPT
            var lastUsedAutoConnect = false
            var skipsInARow = 0
            repeat(50) {
                val skip = G7BleSessionCyclePolicy.skipAdvWaitAfterFailedConnect(
                    lastConnectUsedAutoConnect = lastUsedAutoConnect,
                    nextAttempt = G7BleSessionCyclePolicy.nextPersistentAttempt(attempt),
                    autoConnectFromAttempt = profile.autoConnectFromAttempt,
                )
                skipsInARow = if (skip) skipsInARow + 1 else 0
                assertTrue(skipsInARow <= 1)
                attempt = G7BleSessionCyclePolicy.nextPersistentAttempt(attempt)
                lastUsedAutoConnect = G7BleSessionCyclePolicy.useAutoConnect(
                    advFresh = false,
                    attempt = attempt,
                    autoConnectFromAttempt = profile.autoConnectFromAttempt,
                )
            }

            // Without any ADV, a connect is still tried once per silence window: never less, never more.
            val blindAt = mutableListOf<Long>()
            var t = 0L
            while (t <= hourMs) {
                val sinceBlind = blindAt.lastOrNull()?.let { t - it }
                if (G7BleSessionCyclePolicy.authorizeBlindConnect(t, sinceBlind)) blindAt += t
                t += stepMs
            }
            val window = G7BleSessionCyclePolicy.BLIND_CONNECT_AFTER_ADV_SILENCE_MS
            assertEquals(window, blindAt.first())
            val _ = blindAt.zipWithNext { a, b -> assertEquals(window, b - a) }
            assertEquals(hourMs / window, blindAt.size.toLong())
        }
    }

    @Test
    fun `the post-cycle guard outlasts a residual burst but never hides the next duty cycle`() {
        val guard = G7BleSessionCyclePolicy.POST_CYCLE_ADV_GUARD_MS

        // Field log 2026-08-20: the residual advertisement arrived 127 ms after the cycle closed.
        assertTrue(guard > 1_000L)
        // A G7 duty cycle is ~5 min, and the blind-connect escape fires at 4 min; the guard must be
        // far below both so it can never swallow a genuine window or delay the escape.
        assertTrue(guard < G7BleSessionCyclePolicy.BLIND_CONNECT_AFTER_ADV_SILENCE_MS / 10)
    }
}
