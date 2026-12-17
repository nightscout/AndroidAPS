package app.aaps.plugins.dexcomg7.driver.session

import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import app.aaps.plugins.dexcomg7.driver.oem.DeviceProfileRegistry
import app.aaps.plugins.dexcomg7.driver.oem.OemProfileId
import app.aaps.plugins.dexcomg7.driver.scan.G7ScanBudget
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class G7BleSessionCyclePolicyTest {

    @Test
    fun `successful collection waits for advertisement and suppresses SessionStart`() {
        val reconnectAttempt = G7BleSessionCyclePolicy.POST_COLLECTION_RECONNECT_ATTEMPT

        assertThat(
            G7BleSessionCyclePolicy.waitForAdvertisementAfterExit(
                sessionProvedHealthy = true,
            ),
        ).isTrue()
        assertThat(
            G7SessionStartPolicy.wantSessionStartOnAttempt(
                requestNewSensorStart = true,
                attempt = reconnectAttempt,
            ),
        ).isFalse()
        assertThat(
            G7BleSessionCyclePolicy.applyFailureBudget(
                preparedPostCollectionAdvertisement = true,
            ),
        ).isFalse()
        assertThat(
            G7BleSessionCyclePolicy.requireFreshAdvertisementBeforeReconnect(
                persistentAdvertisementMode = true,
            ),
        ).isTrue()
        assertThat(
            G7BleSessionCyclePolicy.allowConnection(
                restoredSessionMode = true,
                advertisementFresh = false,
            ),
        ).isFalse()
        assertThat(
            G7BleSessionCyclePolicy.allowConnection(
                restoredSessionMode = true,
                advertisementFresh = true,
            ),
        ).isTrue()
    }

    @Test
    fun `a restored session can leave the persistent wait through the blind-connect escape`() {
        val silence = G7BleSessionCyclePolicy.BLIND_CONNECT_AFTER_ADV_SILENCE_MS

        // Before the escape delay the restored session still refuses an ADV-less connect…
        assertThat(G7BleSessionCyclePolicy.authorizeBlindConnect(silence - 1)).isFalse()
        assertThat(
            G7BleSessionCyclePolicy.allowConnection(
                restoredSessionMode = true,
                advertisementFresh = false,
                blindFallbackAuthorized = false,
            ),
        ).isFalse()

        // …and once the silence is long enough it may connect without a sighting. Without this the
        // wait is unbounded (field log 2026-08-03: 18 min, no glucose, no error, no retry).
        assertThat(G7BleSessionCyclePolicy.authorizeBlindConnect(silence)).isTrue()
        assertThat(
            G7BleSessionCyclePolicy.allowConnection(
                restoredSessionMode = true,
                advertisementFresh = false,
                blindFallbackAuthorized = true,
            ),
        ).isTrue()
    }

    @Test
    fun `stale MAC is suspected from silence alone — a foreign ONE+ is not required`() {
        val threshold = G7BleSessionCyclePolicy.STALE_MAC_SUSPICION_AFTER_MS

        assertThat(
            G7BleSessionCyclePolicy.suspectStaleMac(continuousAdvSilenceMs = threshold, foreignSightings = 0),
        ).isTrue()
        assertThat(
            G7BleSessionCyclePolicy.suspectStaleMac(continuousAdvSilenceMs = threshold - 1, foreignSightings = 0),
        ).isFalse()
        assertThat(
            G7BleSessionCyclePolicy.suspectStaleMac(continuousAdvSilenceMs = threshold - 1, foreignSightings = 1),
        ).isFalse()
        assertThat(
            G7BleSessionCyclePolicy.suspectStaleMac(continuousAdvSilenceMs = threshold, foreignSightings = 1),
        ).isTrue()
    }

    @Test
    fun `the wait reports whole minutes of silence`() {
        assertThat(G7BleSessionCyclePolicy.advSilenceMinutes(-5L)).isEqualTo(0L)
        assertThat(G7BleSessionCyclePolicy.advSilenceMinutes(59_999L)).isEqualTo(0L)
        assertThat(G7BleSessionCyclePolicy.advSilenceMinutes(60_000L)).isEqualTo(1L)
        assertThat(G7BleSessionCyclePolicy.advSilenceMinutes(11L * 60_000L)).isEqualTo(11L)
    }

    @Test
    fun `blind-connect escape fires before the stale-MAC suspicion is conclusive`() {
        assertThat(G7BleSessionCyclePolicy.BLIND_CONNECT_AFTER_ADV_SILENCE_MS)
            .isLessThan(G7BleSessionCyclePolicy.STALE_MAC_SUSPICION_AFTER_MS)
    }

    @Test
    fun `warm-up Control traffic proves the session so a duty cycle does not burn the retry budget`() {
        // The reported field failure: a warming sensor never sends usable glucose, so every duty
        // cycle used the bounded budget and warm-up always ended in FAILED.
        assertThat(
            G7BleSessionCyclePolicy.controlTrafficProvesSession(G7WarmupState.Phase.WARMING),
        ).isTrue()
        assertThat(
            G7BleSessionCyclePolicy.controlTrafficProvesSession(G7WarmupState.Phase.READY),
        ).isTrue()
        assertThat(
            G7BleSessionCyclePolicy.waitForAdvertisementAfterExit(
                sessionProvedHealthy = G7BleSessionCyclePolicy.controlTrafficProvesSession(
                    G7WarmupState.Phase.WARMING,
                ),
            ),
        ).isTrue()

        // A stopped / expired / failed sensor keeps the bounded budget: waiting for its advertisement
        // would hide a real failure.
        listOf(
            G7WarmupState.Phase.FAILED,
            G7WarmupState.Phase.IDLE,
            G7WarmupState.Phase.PAIRING,
            G7WarmupState.Phase.CONNECTING,
            G7WarmupState.Phase.RECONNECTING,
        ).forEach { phase ->
            assertThat(G7BleSessionCyclePolicy.controlTrafficProvesSession(phase)).isFalse()
        }
    }

    @Test
    fun `a session with proven Control traffic recovers from an exhausted retry budget`() {
        assertThat(
            G7BleSessionCyclePolicy.recoverExhaustedBudgetWithPersistentWait(
                sessionEverProvedControlChannel = true,
            ),
        ).isTrue()
    }

    @Test
    fun `a sensor that never sent Control traffic still ends in the terminal failure`() {
        // Wrong PIN or wrong sensor — but also the case that made a working pairing impossible:
        // a sensor with no session started authenticates fully, then hangs up on the first glucose
        // request. Recovering there would loop for ever, and SessionStart (attempt 0 only) could
        // never be re-issued. The terminal failure is what lets the user start the sensor again.
        assertThat(
            G7BleSessionCyclePolicy.recoverExhaustedBudgetWithPersistentWait(
                sessionEverProvedControlChannel = false,
            ),
        ).isFalse()
    }

    @Test
    fun `the state the sensor sent holds between two radio windows until it sends another one`() {
        val failed = 0x19

        // What the sensor says now always wins.
        assertThat(
            G7BleSessionCyclePolicy.sensorStateCodeAfter(
                previousCode = failed,
                state = G7WarmupState(phase = G7WarmupState.Phase.READY, sensorStateCode = 0x06),
            ),
        ).isEqualTo(0x06)

        // Kept while the phone works on the link, and through a failure the phone concluded itself:
        // a session that gives up on a failed sensor is still a failed sensor.
        listOf(
            G7WarmupState.Phase.PAIRING,
            G7WarmupState.Phase.CONNECTING,
            G7WarmupState.Phase.RECONNECTING,
            G7WarmupState.Phase.FAILED,
        ).forEach { phase ->
            assertThat(
                G7BleSessionCyclePolicy.sensorStateCodeAfter(previousCode = failed, state = G7WarmupState(phase = phase)),
            ).isEqualTo(failed)
        }

        // Forgotten when the sensor says something without its byte, and when the session stops.
        listOf(
            G7WarmupState.Phase.WARMING,
            G7WarmupState.Phase.READY,
            G7WarmupState.Phase.IDLE,
        ).forEach { phase ->
            assertThat(
                G7BleSessionCyclePolicy.sensorStateCodeAfter(previousCode = failed, state = G7WarmupState(phase = phase)),
            ).isNull()
        }
    }

    @Test
    fun `the warm-up deadline survives the connection phases and is dropped when warm-up ends`() {
        val endsAt = 1_700_000_000_000L

        // Learned from a WARMING packet…
        assertThat(
            G7BleSessionCyclePolicy.warmupDeadlineAfter(
                previousEndsAtMs = null,
                state = G7WarmupState(
                    phase = G7WarmupState.Phase.WARMING,
                    endsAtEpochMs = endsAt,
                ),
            ),
        ).isEqualTo(endsAt)

        // …kept while the link is re-established (the UI countdown used to blank out here)…
        listOf(
            G7WarmupState.Phase.CONNECTING,
            G7WarmupState.Phase.RECONNECTING,
            G7WarmupState.Phase.PAIRING,
        ).forEach { phase ->
            assertThat(
                G7BleSessionCyclePolicy.warmupDeadlineAfter(
                    previousEndsAtMs = endsAt,
                    state = G7WarmupState(phase = phase),
                ),
            ).isEqualTo(endsAt)
        }

        // …a WARMING packet without its own clock keeps the known deadline…
        assertThat(
            G7BleSessionCyclePolicy.warmupDeadlineAfter(
                previousEndsAtMs = endsAt,
                state = G7WarmupState(phase = G7WarmupState.Phase.WARMING),
            ),
        ).isEqualTo(endsAt)

        // …and it is dropped once warm-up is over, stopped or failed.
        listOf(
            G7WarmupState.Phase.READY,
            G7WarmupState.Phase.IDLE,
            G7WarmupState.Phase.FAILED,
        ).forEach { phase ->
            assertThat(
                G7BleSessionCyclePolicy.warmupDeadlineAfter(
                    previousEndsAtMs = endsAt,
                    state = G7WarmupState(phase = phase),
                ),
            ).isNull()
        }
    }

    @Test
    fun `exit before any control traffic and unprepared retry retain failure budget`() {
        assertThat(
            G7BleSessionCyclePolicy.waitForAdvertisementAfterExit(
                sessionProvedHealthy = false,
            ),
        ).isFalse()
        assertThat(
            G7BleSessionCyclePolicy.applyFailureBudget(
                preparedPostCollectionAdvertisement = false,
            ),
        ).isTrue()
        assertThat(
            G7BleSessionCyclePolicy.requireFreshAdvertisementBeforeReconnect(
                persistentAdvertisementMode = false,
            ),
        ).isFalse()
        assertThat(
            G7BleSessionCyclePolicy.allowConnection(
                restoredSessionMode = false,
                advertisementFresh = false,
            ),
        ).isTrue()
    }

    @Test
    fun `persistent failure raises the strategy index instead of pinning it at 1`() {
        assertThat(G7BleSessionCyclePolicy.nextPersistentAttempt(1)).isEqualTo(2)
        assertThat(G7BleSessionCyclePolicy.nextPersistentAttempt(2)).isEqualTo(3)
    }

    @Test
    fun `Samsung still parks autoConnect on attempt 1 when there is no fresh ADV`() {
        // SamsungDefault.autoConnectFromAttempt = 0. This is the field-proven park; do not change it.
        assertThat(
            G7BleSessionCyclePolicy.useAutoConnect(
                advFresh = false,
                attempt = 1,
                autoConnectFromAttempt = 0,
            ),
        ).isTrue()
        assertThat(
            G7BleSessionCyclePolicy.useAutoConnect(
                advFresh = true,
                attempt = 1,
                autoConnectFromAttempt = 0,
            ),
        ).isFalse()
    }

    @Test
    fun `Generic reaches autoConnect on attempt 2, not on the pinned attempt 1`() {
        assertThat(
            G7BleSessionCyclePolicy.useAutoConnect(
                advFresh = false,
                attempt = 1,
                autoConnectFromAttempt = 2,
            ),
        ).isFalse()
        assertThat(
            G7BleSessionCyclePolicy.useAutoConnect(
                advFresh = false,
                attempt = 2,
                autoConnectFromAttempt = 2,
            ),
        ).isTrue()
    }

    @Test
    fun `Generic skips the ADV wait after a failed hard connect so autoConnect can run now`() {
        assertThat(
            G7BleSessionCyclePolicy.skipAdvWaitAfterFailedConnect(
                lastConnectUsedAutoConnect = false,
                nextAttempt = 2,
                autoConnectFromAttempt = 2,
            ),
        ).isTrue()
    }

    @Test
    fun `Samsung does not skip the ADV wait after a failed autoConnect — no GATT storm`() {
        assertThat(
            G7BleSessionCyclePolicy.skipAdvWaitAfterFailedConnect(
                lastConnectUsedAutoConnect = true,
                nextAttempt = 2,
                autoConnectFromAttempt = 0,
            ),
        ).isFalse()
    }

    @Test
    fun `a sensor that closed the link itself is not chased with an immediate autoConnect`() {
        assertThat(
            G7BleSessionCyclePolicy.retryAfterFailure(
                sensorReached = true,
                linkDownStatus = G7BleSessionCyclePolicy.GATT_STATUS_PEER_TERMINATED,
                lastConnectUsedAutoConnect = false,
                nextAttempt = 1,
                autoConnectFromAttempt = 0,
            ),
        ).isEqualTo(G7BleSessionCyclePolicy.FailureRetry.WAIT_AFTER_SENSOR_CLOSE)
    }

    @Test
    fun `a lost link after a hard connect keeps the immediate autoConnect`() {
        assertThat(
            G7BleSessionCyclePolicy.retryAfterFailure(
                sensorReached = true,
                linkDownStatus = 8,
                lastConnectUsedAutoConnect = false,
                nextAttempt = 1,
                autoConnectFromAttempt = 0,
            ),
        ).isEqualTo(G7BleSessionCyclePolicy.FailureRetry.IMMEDIATE_AUTO_CONNECT)
    }

    @Test
    fun `status 19 before the sensor was reached is not a sensor close`() {
        assertThat(
            G7BleSessionCyclePolicy.retryAfterFailure(
                sensorReached = false,
                linkDownStatus = G7BleSessionCyclePolicy.GATT_STATUS_PEER_TERMINATED,
                lastConnectUsedAutoConnect = false,
                nextAttempt = 1,
                autoConnectFromAttempt = 0,
            ),
        ).isEqualTo(G7BleSessionCyclePolicy.FailureRetry.IMMEDIATE_AUTO_CONNECT)
    }

    @Test
    fun `a sensor close after an autoConnect also waits with the guard`() {
        assertThat(
            G7BleSessionCyclePolicy.retryAfterFailure(
                sensorReached = true,
                linkDownStatus = G7BleSessionCyclePolicy.GATT_STATUS_PEER_TERMINATED,
                lastConnectUsedAutoConnect = true,
                nextAttempt = 2,
                autoConnectFromAttempt = 0,
            ),
        ).isEqualTo(G7BleSessionCyclePolicy.FailureRetry.WAIT_AFTER_SENSOR_CLOSE)
    }

    @Test
    fun `a failed autoConnect still waits for the advertisement`() {
        assertThat(
            G7BleSessionCyclePolicy.retryAfterFailure(
                sensorReached = false,
                linkDownStatus = null,
                lastConnectUsedAutoConnect = true,
                nextAttempt = 2,
                autoConnectFromAttempt = 0,
            ),
        ).isEqualTo(G7BleSessionCyclePolicy.FailureRetry.WAIT_FOR_ADV)
    }

    @Test
    fun `a second blind connect waits a full silence window after the last one`() {
        val silence = G7BleSessionCyclePolicy.BLIND_CONNECT_AFTER_ADV_SILENCE_MS

        assertThat(
            G7BleSessionCyclePolicy.authorizeBlindConnect(
                continuousAdvSilenceMs = silence,
                msSinceLastBlindConnect = 30_000L,
            ),
        ).isFalse()
        assertThat(
            G7BleSessionCyclePolicy.authorizeBlindConnect(
                continuousAdvSilenceMs = silence + silence,
                msSinceLastBlindConnect = silence,
            ),
        ).isTrue()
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
        assertThat(bothSlots).isLessThan(G7ScanBudget.MAX_STARTS_PER_WINDOW.toDouble())
        assertThat(startsPerWindowPerSlot).isLessThan(
            G7ScanBudget.MAX_STARTS_PER_WINDOW_PLATFORM.toDouble() / 2,
        )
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

            // Asking for more radio time than audio leaves us correlated with peer status 19.
            assertThat(profile.forceHighConnectionPriority).isFalse()

            // Never a terminal failure once the sensor has sent Control traffic.
            assertThat(G7BleSessionCyclePolicy.recoverExhaustedBudgetWithPersistentWait(true)).isTrue()
            assertThat(G7BleSessionCyclePolicy.applyFailureBudget(preparedPostCollectionAdvertisement = true)).isFalse()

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
                assertThat(skipsInARow).isAtMost(1)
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
            assertThat(blindAt.first()).isEqualTo(window)
            blindAt.zipWithNext { a, b -> assertThat(b - a).isEqualTo(window) }
            assertThat(blindAt.size.toLong()).isEqualTo(hourMs / window)
        }
    }

    @Test
    fun `the post-cycle guard outlasts a residual burst but never hides the next duty cycle`() {
        val guard = G7BleSessionCyclePolicy.POST_CYCLE_ADV_GUARD_MS

        // Field log 2026-08-20: the residual advertisement arrived 127 ms after the cycle closed.
        assertThat(guard).isGreaterThan(1_000L)
        // A G7 duty cycle is ~5 min, and the blind-connect escape fires at 4 min; the guard must be
        // far below both so it can never swallow a genuine window or delay the escape.
        assertThat(guard).isLessThan(G7BleSessionCyclePolicy.BLIND_CONNECT_AFTER_ADV_SILENCE_MS / 10)
    }
}
