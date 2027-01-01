package app.aaps.plugins.dexcomg7.driver.session

import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.concurrent.withLock
import app.aaps.plugins.dexcomg7.driver.G7CalibrationOutcome
import app.aaps.plugins.dexcomg7.driver.G7GlucoseSample
import app.aaps.plugins.dexcomg7.driver.G7Log
import app.aaps.plugins.dexcomg7.driver.G7LogMarkers
import app.aaps.plugins.dexcomg7.driver.G7SentCalibration
import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import app.aaps.plugins.dexcomg7.driver.g7Sleep
import app.aaps.plugins.dexcomg7.driver.gatt.G7GattClient
import app.aaps.plugins.dexcomg7.driver.oem.DeviceProfileRegistry
import app.aaps.plugins.dexcomg7.driver.oem.OemDeviceProfile
import app.aaps.plugins.dexcomg7.driver.oem.StandingConnect
import app.aaps.plugins.dexcomg7.driver.parse.G7CalibrateRx
import app.aaps.plugins.dexcomg7.driver.parse.G7CalibrationBoundsRx
import app.aaps.plugins.dexcomg7.driver.parse.G7ExtendedVersionRx
import app.aaps.plugins.dexcomg7.driver.reconnect.G7ReconnectPolicy
import app.aaps.plugins.dexcomg7.driver.reconnect.OemAwareReconnectPolicy
import app.aaps.plugins.dexcomg7.driver.warmup.G7WarmupClock
import kotlin.concurrent.Volatile
import kotlin.time.Clock

/**
 * ONE+ BLE session lifecycle (scan already done → connect → auth → Control EGV → warm-up/glucose).
 *
 * ⚠️ ASYNC IMPACT: Real fills run on bleExecutor; [startWithPairingCode] blocks that thread
 * through KEKS + [G7EgvSession] loop + reconnect sleeps. [stop] must be callable without
 * waiting for the executor queue (sets [running] false + GATT disconnect to unblock awaits).
 */
interface G7BleSession {
    fun startWithPairingCode(deviceAddress: String, pairingCode: String)
    fun stop(reason: String?)
    fun isUp(): Boolean
    fun warmupState(): G7WarmupState

    /** Where a stale bond and its repair stand, see [G7BondRepair]. */
    fun bondRepairState(): G7BondRepairState = G7BondRepairState.NONE

    /**
     * The user asks to repair a stale bond: the bond is removed after the current link, see
     * [G7BondRepair]. A session that does not support it reports [G7BondRepairState.NONE]
     * and never offers it.
     */
    fun requestBondRepair() {}
}

/**
 * Outcome of the pre-connect step (`beforeConnect`).
 *
 * @param advFresh a recent ADV sighting for the target MAC is in hand (UI handoff or in-window
 *   rescan hit) → prefer a fast direct connect (`autoConnect=false`) over the OEM autoConnect park.
 * @param blindFallback the persistent ADV wait gave up waiting and authorises **one** connect
 *   without a sighting. Without this escape a restored session can never leave the wait, because
 *   [G7BleSessionCyclePolicy.allowConnection] refuses every ADV-less connect (field log
 *   2026-08-03: 18 min of `target ADV absent — remain waiting`, no glucose, no error, no retry).
 * @param foreignAdv redacted label of the strongest *other* ONE+ heard while the target stayed
 *   silent — the stale-stored-MAC signature.
 * @param timed the watch woke for the sensor's next cycle: connect directly, not with a standing
 *   connect. Always together with [blindFallback], because no sighting is in hand.
 */
data class G7ConnectPrep(
    val advFresh: Boolean = false,
    val blindFallback: Boolean = false,
    val foreignAdv: String? = null,
    val timed: Boolean = false,
)

/** Next persistent-ADV retry: raised strategy index plus the connect prep to use. */
private data class PersistentRetry(
    val attempt: Int,
    val prep: G7ConnectPrep?,
)

/**
 * Pure decisions for the post-Control-loop transition, kept separate from Android BLE calls so the
 * normal duty-cycle behavior can be unit tested.
 *
 * **Link robustness.** Early builds lost the sensor after a while in a car with its Bluetooth on,
 * with a Bluetooth headset playing audio, and in crowded places such as a metro. Audio uses the
 * same radio as BLE and goes first, so connects fail (133, 147) and links drop (8) far more often
 * there. These rules are what keeps the sensor connected in those places. Nothing in their names
 * says so, so check this list before you simplify any of them:
 * - a session that has sent Control traffic never ends in a terminal failure. It goes to the
 *   persistent ADV wait ([recoverExhaustedBudgetWithPersistentWait], [applyFailureBudget]);
 * - the wait listens in long windows that stay inside the platform scan quota
 *   ([PERSISTENT_ADV_SCAN_MS]), so the platform does not block our scans;
 * - it ignores the end of the burst of the cycle that just closed ([POST_CYCLE_ADV_GUARD_MS]);
 * - after a failed `autoConnect` it does not retry at once ([skipAdvWaitAfterFailedConnect]), and
 *   it connects without an ADV at most once per silence window ([authorizeBlindConnect]). Both
 *   stop a burst of connects on a busy radio;
 * - the link never asks for fast link parameters (`G7CentralGattClient`).
 *
 * `G7BleSessionCyclePolicyTest` holds these rules for every OEM profile. On Android the GATT
 * client logs the Bluetooth audio state on every link loss, so a field log shows whether a car
 * or a headset was in use.
 */
internal object G7BleSessionCyclePolicy {
    const val POST_COLLECTION_RECONNECT_ATTEMPT = 1

    /**
     * Continuous ADV silence after which the persistent wait authorises one blind connect. Long
     * enough that a normal G7 duty cycle (~5 min) never triggers it, short enough that a sensor the
     * phone simply stopped hearing is retried rather than waited on forever.
     */
    const val BLIND_CONNECT_AFTER_ADV_SILENCE_MS = 4L * 60_000L

    /** Continuous ADV silence after which a stale stored MAC is reported. */
    const val STALE_MAC_SUSPICION_AFTER_MS = 6L * 60_000L

    /**
     * Quiet period after a **successful** EGV cycle before the next ADV wait may start.
     *
     * The transmitter keeps radiating the tail of its current advertising burst for a few hundred
     * milliseconds after it closes the link. Re-arming the wait immediately latches that residual
     * burst, reports "next-cycle target ADV acquired" and connects into a sensor that is already
     * going to sleep. CUBOT field log 2026-08-20: cycle down 17:10:14.012 → ADV at 17:10:14.139
     * (+127 ms) → `connectGatt` → status 133 after 30 s → autoConnect retry → 60 s timeout. That is
     * 97 s of a 300 s cycle spent on a connect that could not succeed, and the silence clock only
     * starts once it ends, so the blind-connect escape is late for the real next window too.
     *
     * The next genuine burst is a whole duty cycle away (~5 min), so a guard of this size cannot
     * hide it. Applies to the healthy-cycle path only: after a *failed* connect the sensor may
     * legitimately still be advertising and that sighting is worth catching.
     */
    const val POST_CYCLE_ADV_GUARD_MS = 10_000L

    /**
     * Length of one filtered ADV window during the persistent wait.
     *
     * Android's throttle counts scan **registrations** (5 per 30 s), not scan time, so a few long
     * windows are far cheaper than many short ones *and* hear the advertisement the moment it
     * arrives instead of at the next poll. The per-OEM [OemDeviceProfile.preConnectScanMs] stays
     * what it is for the normal pre-connect rescan; only this open-ended wait uses the long window.
     *
     * Sized so that two slots (production + staging) polling together stay under the platform quota
     * with room to spare for the UI discovery scan: 20 s + [ADV_WAIT_RESTART_DELAY_MS] ≈ 3 starts
     * per minute per slot, against the 10 per minute the platform allows. It is also the worst-case
     * lag between `stop` and the wait loop noticing it, which is why it is not longer still.
     */
    const val PERSISTENT_ADV_SCAN_MS = 20_000L

    /**
     * Pause between two ADV windows of the persistent wait. Only long enough to keep `stop`
     * responsive between windows — the scan-start rate is governed by [PERSISTENT_ADV_SCAN_MS].
     */
    const val ADV_WAIT_RESTART_DELAY_MS = 250L

    /**
     * The least time between two standing connects of the watch (see `standing` of
     * [G7BleSessionSkeleton]), counted from the start of the one before.
     *
     * A standing connect normally ends with the sensor, or after a whole cycle without it. One that
     * fails at once (status 133 on a busy radio) must not be placed again at once: that is the burst
     * of connects the rules above exist to stop, and each round would also scan.
     */
    const val STANDING_CONNECT_MIN_GAP_MS = 60_000L

    /**
     * The longest the watch scans for the sensor at the start of a session, before it falls back to
     * standing connects: one sensor cycle and half a minute, so one wake-up of the sensor is inside
     * it wherever in its cycle the session starts.
     */
    const val STANDING_CONNECT_STARTUP_SCAN_MS = 330_000L

    /**
     * How long the processor is kept awake to place a standing connect: the settle after the last
     * link (up to 4 s), the handoff (0.5 s) and the connect call. Not longer, because the wait
     * itself is the point: the Bluetooth chip waits for the sensor, and the watch sleeps. The lock
     * cannot be released when the connect is placed, the call only returns with the sensor, so it
     * runs to this limit every time. At 10 s, the two locks of a round were held 4 minutes an hour.
     */
    const val STANDING_CONNECT_PLACE_WAKE_LOCK_MS = 6_000L

    /** Margin on the lock that covers the guard before a standing connect; the placing has its own. */
    const val STANDING_CONNECT_GUARD_WAKE_LOCK_MARGIN_MS = 2_000L

    /** A G7 / ONE+ takes a reading and wakes its radio every 5 minutes, to the second. */
    const val SENSOR_CYCLE_MS = 300_000L

    /**
     * How long before the sensor's next reading time the watch places its timed connect (see
     * `wakeAlarm` of [G7BleSessionSkeleton]).
     *
     * Measured on a Galaxy Watch 5: the sensor starts to advertise about 2 s after its reading time,
     * and placing the connect takes about half a second. The margin is for an alarm that comes late.
     */
    const val TIMED_CONNECT_LEAD_MS = 4_000L

    /**
     * A watch that woke later than this after the planned moment does not place the timed connect:
     * the sensor advertises for about 20 s and is asleep again by then, so the fast connect would
     * only keep the watch awake for nothing. The standing connect takes over.
     */
    const val TIMED_CONNECT_LATE_LIMIT_MS = 20_000L

    /**
     * When the watch should place a fast connect for the sensor's next cycle, or null when it
     * cannot be planned: no reading yet, or the newest one is not from the cycle that just ended.
     *
     * The time comes from the sensor's own reading time, not from when the watch connected: a link
     * that came up late would move every later connect late with it.
     */
    fun timedConnectAtMs(
        newestReadingAtMs: Long,
        nowMs: Long,
        cycleMs: Long = SENSOR_CYCLE_MS,
        leadMs: Long = TIMED_CONNECT_LEAD_MS,
    ): Long? {
        if (newestReadingAtMs <= 0L || newestReadingAtMs > nowMs) return null
        val at = newestReadingAtMs + cycleMs - leadMs
        return if (at > nowMs) at else null
    }

    /** Whether a watch that reached [nowMs] may still place the timed connect planned for [plannedAtMs]. */
    fun timedConnectStillInTime(plannedAtMs: Long, nowMs: Long, lateLimitMs: Long = TIMED_CONNECT_LATE_LIMIT_MS): Boolean =
        nowMs - plannedAtMs <= lateLimitMs

    /**
     * How many times a timed connect that failed before the link came up is placed again in the
     * same cycle of the sensor.
     */
    const val TIMED_CONNECT_RETRIES = 3

    /**
     * How long the processor is kept awake at most from the wake-up for a timed connect until the
     * link is up or its retries are used up. Each connect holds its own lock, but between a failed
     * connect and the next one nothing did, and the watch fell asleep there: in a full train the
     * retries came 4.5 s, 7.6 s and 11.9 s apart, and the last one was placed when the sensor was
     * asleep again. The limit is the late limit plus the time the last connect may take.
     */
    const val TIMED_CONNECT_WAKE_LOCK_MS = 30_000L

    /**
     * Whether a timed connect that just failed is placed again at once, as a direct connect.
     *
     * Measured on a Galaxy Watch 5: in 13 of 108 cycles the direct connect ended with status 133
     * two to three seconds after it was placed, just as the sensor woke. The standing connect that
     * followed came up 7 to 24 s after the reading time, and missed the sensor once. The sensor is
     * still awake after such a fast failure, so a second direct connect reaches it.
     *
     * Not after a link that came up: a failure after that is about the handshake, and its own rules
     * decide when the sensor may be asked again.
     *
     * @param plannedAtMs when the failed timed connect was planned; 0 = the failed connect was not a timed one.
     */
    fun retryTimedConnect(
        plannedAtMs: Long,
        nowMs: Long,
        retriesDone: Int,
        sensorReached: Boolean,
        lateLimitMs: Long = TIMED_CONNECT_LATE_LIMIT_MS,
    ): Boolean =
        plannedAtMs > 0L && !sensorReached && retriesDone < TIMED_CONNECT_RETRIES &&
            timedConnectStillInTime(plannedAtMs, nowMs, lateLimitMs)

    /**
     * A cycle that proved the link works ends in the persistent ADV wait instead of the bounded
     * failure budget.
     *
     * Gating this on a *usable glucose value* made warm-up impossible to survive: a warming sensor
     * only sends `WarmingUp` packets, so every normal duty-cycle disconnect burned one retry, and the
     * budget was exhausted (FAILED, session dead) minutes into the ~30 min warm-up. Any parsed
     * Control packet proves the same thing a glucose value does — the sensor is ours, authenticated
     * and talking.
     */
    fun waitForAdvertisementAfterExit(sessionProvedHealthy: Boolean): Boolean =
        sessionProvedHealthy

    /**
     * Control traffic that proves the session is alive. [G7WarmupState.Phase.FAILED] is
     * excluded on purpose: a stopped / expired / failed sensor must keep the bounded budget so it
     * ends in a real failure instead of waiting for an advertisement that means nothing.
     */
    fun controlTrafficProvesSession(phase: G7WarmupState.Phase): Boolean =
        phase == G7WarmupState.Phase.WARMING || phase == G7WarmupState.Phase.READY

    /**
     * Retry budget exhausted: recover into the persistent ADV wait instead of the terminal FAILED,
     * but ONLY when the Control channel has already delivered at least once. Such a sensor is
     * asleep between radio windows, not lost, so waiting is right.
     *
     * The proof must be real Control traffic, never a successful authentication. A sensor that has
     * no session started completes the whole handshake and then hangs up on the first glucose
     * request, so "authenticated" is true on every cycle while the slot receives nothing at all.
     * Recovering on that signal removed the terminal FAILED, and with it the only way back to a
     * fresh sensor start (SessionStart is issued on attempt 0 only) — the slot then retried for
     * ever and could never come back.
     */
    fun recoverExhaustedBudgetWithPersistentWait(sessionEverProvedControlChannel: Boolean): Boolean =
        sessionEverProvedControlChannel

    /**
     * Warm-up deadline to remember once [state] has been emitted, so the countdown survives the
     * CONNECTING / RECONNECTING states of a duty cycle (those carry no clock of their own and used
     * to blank the UI countdown until the next EGV packet).
     */
    fun warmupDeadlineAfter(previousEndsAtMs: Long?, state: G7WarmupState): Long? =
        when (state.phase) {
            G7WarmupState.Phase.WARMING      -> state.endsAtEpochMs ?: previousEndsAtMs
            G7WarmupState.Phase.READY,
            G7WarmupState.Phase.IDLE,
            G7WarmupState.Phase.FAILED       -> null
            G7WarmupState.Phase.PAIRING,
            G7WarmupState.Phase.CONNECTING,
            G7WarmupState.Phase.RECONNECTING -> previousEndsAtMs
        }

    /**
     * The state byte of the sensor to remember once [state] has been emitted.
     *
     * The sensor says its state only while the link is up, a few seconds every five minutes. In
     * between the driver line is about the link ("waiting for the next round"), and without this
     * a failed sensor read as "Sensor OK" for the rest of each five minutes. So the last state the
     * sensor sent holds until it sends another one. It also holds through a failure the phone
     * concluded on its own: a session that gives up on a failed sensor is still a failed sensor.
     * A state of the sensor that comes without its byte, and a stopped session, forget it.
     */
    fun sensorStateCodeAfter(previousCode: Int?, state: G7WarmupState): Int? =
        state.sensorStateCode ?: when (state.phase) {
            G7WarmupState.Phase.PAIRING,
            G7WarmupState.Phase.CONNECTING,
            G7WarmupState.Phase.RECONNECTING,
            G7WarmupState.Phase.FAILED -> previousCode

            G7WarmupState.Phase.WARMING,
            G7WarmupState.Phase.READY,
            G7WarmupState.Phase.IDLE   -> null
        }

    fun applyFailureBudget(preparedPostCollectionAdvertisement: Boolean): Boolean =
        !preparedPostCollectionAdvertisement

    fun requireFreshAdvertisementBeforeReconnect(persistentAdvertisementMode: Boolean): Boolean =
        persistentAdvertisementMode

    fun allowConnection(
        restoredSessionMode: Boolean,
        advertisementFresh: Boolean,
        blindFallbackAuthorized: Boolean = false,
    ): Boolean = !restoredSessionMode || advertisementFresh || blindFallbackAuthorized

    /**
     * Long enough silence on the stored MAC to suspect it is stale.
     *
     * A foreign ONE+ sighting **strengthens** the log line; it must not **gate** the diagnosis.
     * Under the pre-connect MAC+FEBC filter, a house with one sensor never sees a foreign ADV, so
     * requiring one made this check unreachable (CUBOT field log 2026-08-16).
     */
    fun suspectStaleMac(continuousAdvSilenceMs: Long, foreignSightings: Int): Boolean {
        // [foreignSightings] is logged at the call site; it must not gate the diagnosis.
        return continuousAdvSilenceMs >= STALE_MAC_SUSPICION_AFTER_MS
    }

    /**
     * Strategy index after a persistent-ADV retryable failure. This must **rise**, not reset to
     * [POST_COLLECTION_RECONNECT_ATTEMPT]: Generic/Pixel only enable `autoConnect` from attempt 2,
     * and pinning at 1 made that park unreachable. The failure **budget** stays separate
     * ([applyFailureBudget] is still false while a post-collection wait is prepared).
     */
    fun nextPersistentAttempt(currentAttempt: Int): Int =
        currentAttempt + 1

    /**
     * Fresh ADV → hard connect (fail-fast). Otherwise the OEM `autoConnectFromAttempt` park.
     * Samsung uses `autoConnectFromAttempt = 0`, so a quiet sensor still parks a background connect
     * on attempt 1. That path must stay as-is.
     */
    fun useAutoConnect(
        advFresh: Boolean,
        attempt: Int,
        autoConnectFromAttempt: Int,
    ): Boolean = when {
        advFresh -> false
        autoConnectFromAttempt < 0 -> false
        else -> attempt >= autoConnectFromAttempt
    }

    /**
     * After a failed connect in persistent-ADV mode, skip the next ADV wait only when the failed
     * attempt was a **hard** connect and the next one would use `autoConnect`.
     *
     * Generic CUBOT log: attempt 1 `autoConnect=false` → 133 in 30 s. The next attempt (2) is the
     * first park and should run now, not after another 4 min of filtered scanning.
     *
     * Samsung: attempt 1 already used `autoConnect=true`. Immediate retry would GATT-storm after
     * 133. Return false so Samsung keeps the ADV wait and the 4 min blind cooldown.
     */
    fun skipAdvWaitAfterFailedConnect(
        lastConnectUsedAutoConnect: Boolean,
        nextAttempt: Int,
        autoConnectFromAttempt: Int,
    ): Boolean {
        if (lastConnectUsedAutoConnect) return false
        return useAutoConnect(
            advFresh = false,
            attempt = nextAttempt,
            autoConnectFromAttempt = autoConnectFromAttempt,
        )
    }

    /** Android GATT status when the peer ended the link itself (HCI 0x13, remote user terminated). */
    const val GATT_STATUS_PEER_TERMINATED = 19

    /** What to do after a failed cycle in persistent-ADV mode. */
    enum class FailureRetry {
        /** Park an `autoConnect` at once, without waiting for an advertisement. */
        IMMEDIATE_AUTO_CONNECT,

        /** The sensor closed the link and went back to sleep: wait for its next cycle, with the guard. */
        WAIT_AFTER_SENSOR_CLOSE,

        /** Wait for the next advertisement. */
        WAIT_FOR_ADV,
    }

    /**
     * Picks the retry after a failed cycle.
     *
     * A link the sensor closed itself ([sensorClosedStatus]) after we reached it means the
     * sensor is asleep until its next wake-up, about 4.5 min later. An `autoConnect` parked at once
     * cannot succeed then (field log 2026-11-14 06:47: 60 s park, no connect). After a lost link
     * (status 8, supervision timeout) the sensor is sometimes still awake, and the same immediate
     * park saved the cycle 2 times in 5 in a snoop log, so that case keeps
     * [skipAdvWaitAfterFailedConnect].
     *
     * @param sensorReached the connect of this cycle finished (link up, services found)
     * @param linkDownStatus [app.aaps.plugins.dexcomg7.driver.gatt.G7GattClient.lastLinkDownStatus]
     */
    fun retryAfterFailure(
        sensorReached: Boolean,
        linkDownStatus: Int?,
        lastConnectUsedAutoConnect: Boolean,
        nextAttempt: Int,
        autoConnectFromAttempt: Int,
        sensorClosedStatus: Int = GATT_STATUS_PEER_TERMINATED,
    ): FailureRetry = when {
        sensorReached && linkDownStatus == sensorClosedStatus -> FailureRetry.WAIT_AFTER_SENSOR_CLOSE
        skipAdvWaitAfterFailedConnect(lastConnectUsedAutoConnect, nextAttempt, autoConnectFromAttempt) ->
            FailureRetry.IMMEDIATE_AUTO_CONNECT
        else -> FailureRetry.WAIT_FOR_ADV
    }

    /**
     * One blind connect after [BLIND_CONNECT_AFTER_ADV_SILENCE_MS] of silence, then not again until
     * another full silence window has passed **since that blind**. The silence clock itself must
     * keep running (stale-MAC at 6 min); only the escape is rate-limited.
     *
     * [msSinceLastBlindConnect] null means no blind has been issued in this silence episode.
     */
    fun authorizeBlindConnect(
        continuousAdvSilenceMs: Long,
        msSinceLastBlindConnect: Long? = null,
    ): Boolean {
        if (continuousAdvSilenceMs < BLIND_CONNECT_AFTER_ADV_SILENCE_MS) return false
        val sinceBlind = msSinceLastBlindConnect ?: Long.MAX_VALUE
        return sinceBlind >= BLIND_CONNECT_AFTER_ADV_SILENCE_MS
    }

    /** Whole minutes of silence — the granularity at which the wait re-emits a warm-up state. */
    fun advSilenceMinutes(continuousAdvSilenceMs: Long): Long =
        continuousAdvSilenceMs.coerceAtLeast(0L) / 60_000L
}

/**
 * Session: pairing validation → GATT connect → KEKS auth → Control/EGV loop, with OEM
 * reconnect retries after GATT drop / connect-auth failure. After a successful EGV cycle, the
 * transmitter's disconnect is treated as normal duty cycling: wait persistently for its next ADV
 * instead of consuming the finite failure budget while the radio is asleep.
 *
 * A handshake that fails is retried like a failed connect: olorinmaia, #256.
 */
class G7BleSessionSkeleton(
    private val gatt: G7GattClient,
    private val auth: G7SessionAuth,
    private val reconnectPolicy: G7ReconnectPolicy = OemAwareReconnectPolicy(),
    private val profile: OemDeviceProfile = DeviceProfileRegistry.resolve(),
    private val onWarmup: (G7WarmupState) -> Unit = {},
    private val onGlucose: (G7GlucoseSample) -> Unit = {},
    private val onSession: (Boolean, String?) -> Unit = { _, _ -> },
    private val onError: (String, Boolean) -> Unit = { _, _ -> },
    /**
     * When true on the **first** successful connect only: SessionStart **if** the
     * transmitter has no session yet. Never auto SessionStop (Dexcom recovery).
     * Reconnect attempts always pass false.
     */
    private val requestNewSensorStart: Boolean = true,
    /**
     * Ob1-style pre-connect: LE rescan / handoff before [G7GattClient.connect].
     * Runs on bleExecutor; must not touch UI. Returns [G7ConnectPrep] (ADV freshness).
     *
     * `scanMs` overrides [OemDeviceProfile.preConnectScanMs] for this call; null keeps the profile
     * value. The persistent ADV wait passes
     * [G7BleSessionCyclePolicy.PERSISTENT_ADV_SCAN_MS] so an open-ended wait costs few scan
     * registrations instead of one every few seconds.
     *
     * Default no-op (tests / stub).
     */
    private val beforeConnect: (deviceAddress: String, attempt: Int, scanMs: Long?) -> G7ConnectPrep =
        { _, _, _ -> G7ConnectPrep() },
    /** Juggluco-style reconnect: preload 16-byte KEKS shared key when available. */
    private val savedSharedKeyProvider: () -> ByteArray? = { null },
    /** Persist MAC + shared key after successful auth. */
    private val onAuthSuccess: (deviceAddress: String, sharedKey: ByteArray) -> Unit = { _, _ -> },
    /** Clear persisted shared key when short-auth / bond path is invalidated. */
    private val onAuthInvalidate: () -> Unit = {},
    /** Keeps the processor awake during connect / auth (Juggluco does the same). */
    private val cpuLease: G7CpuLease? = null,
    /** Sensor slot owning this session (`prod` / `staging`) — logged on every marker. */
    private val slot: String = G7LogMarkers.SLOT_PRODUCTION,
    /** [G7BleSessionCyclePolicy.POST_CYCLE_ADV_GUARD_MS]; a test shortens it, the app never does. */
    private val postCycleAdvGuardMs: Long = G7BleSessionCyclePolicy.POST_CYCLE_ADV_GUARD_MS,
    /**
     * Fingersticks waiting to be handed to the sensor's own algorithm, or null when this session may
     * not calibrate.
     *
     * The driver passes its queue to every session, the pre-soak ones too, so a promoted session
     * can calibrate. A pre-soak sensor must never be calibrated — it is not the one feeding the
     * loop, and a sensor keeps a calibration for good — so the driver refuses every offer on a
     * pre-soak slot and that queue stays empty. The plugin switch and its checks are a second gate:
     * while the switch is off nothing is offered.
     */
    private val calibrationQueue: G7CalibrationQueue? = null,
    /** What the sensor answered to a calibration, so a refusal or an unreadable answer reaches the user. */
    private val onCalibrationResult: (G7CalibrateRx?) -> Unit = {},
    /** The sensor's calibration state read after a calibration, and whether it holds the value sent. */
    private val onCalibrationState: (G7CalibrationBoundsRx, Boolean) -> Unit = { _, _ -> },
    /** Checks run again right before a waiting value is written, see `G7EgvSession`. Default: refuse. */
    private val calibrationSendCheck: (Int, Long, Long) -> G7CalibrationGate.Refusal? = { _, _, _ ->
        G7CalibrationGate.Refusal.NOT_READY
    },
    /** A waiting value was dropped before any write, and why. */
    private val onCalibrationNotSent: (G7CalibrationOutcome.NotSent.Reason) -> Unit = {},
    /** A value is about to be written: glucose, time of the blood, and that time on the sensor's clock. */
    private val onCalibrationWrite: (Int, Long, Int) -> Unit = { _, _, _ -> },
    /** The value whose calibration state should be read again in this connection, see `G7EgvSession`. */
    private val takeCalibrationToFollow: () -> G7SentCalibration? = { null },
    /**
     * Where the refusals in a row of each sensor are kept. The driver backs it with a file, so the
     * count outlives this session and an app restart. See [G7AuthRefusals].
     */
    private val refusalLedger: G7AuthRefusalLedger = G7AuthRefusalLedgerInMemory(),
    private val refusalPolicy: G7AuthRefusalPolicy = G7AuthRefusalPolicy(),
    /** Whether the session length of this slot's sensor may still be asked (0x52), see `G7EgvSession`. */
    private val askSensorInfo: () -> Boolean = { false },
    private val onSensorInfoAsked: () -> Unit = {},
    private val onSensorInfo: (G7ExtendedVersionRx) -> Unit = {},
    private val onLongWarmup: (G7ExtendedVersionRx) -> Unit = {},
    /** Warm-up length of this slot's sensor. */
    private val warmupMs: () -> Long = { G7WarmupClock.DEFAULT_WARMUP_MS },
    /** What [G7GattClient.lastLinkDownStatus] says when the sensor closed the link itself. It is 7 on iOS. */
    private val sensorClosedStatus: Int = G7BleSessionCyclePolicy.GATT_STATUS_PEER_TERMINATED,
    /**
     * Wait for the sensor's next cycle with a standing connect (`autoConnect`), not with a scan. The watch and the
     * iPhone do; the iPhone for the reason in [app.aaps.plugins.dexcomg7.driver.oem.DeviceProfileRegistry.Apple].
     *
     * The scan wait listens at full power for almost the whole 5 minutes between two readings. A
     * phone can afford that, and it is what keeps the sensor in a car or a metro. A watch cannot:
     * it scanned 34 minutes in an hour and used 18 % of its battery (Galaxy Watch 5), and a watch
     * that never heard its sensor was empty in 6 hours. With this on:
     * - after a cycle that reached the sensor, one standing connect is placed and nothing scans.
     *   The Bluetooth chip waits for the sensor, and the processor may sleep;
     * - after a standing connect that ended without the sensor, one scan window follows before the
     *   next one. It keeps the stale address diagnosis and catches a sensor that is advertising now.
     *   Not on the iPhone ([StandingConnect.scanAfterMiss]);
     * - two standing connects are at least [StandingConnect.minGapMs] apart;
     * - until the sensor was reached once in this session, the watch scans as the phone does, for at
     *   most [StandingConnect.startupScanMs]. A standing connect placed at an unknown moment of the
     *   sensor's cycle missed its next wake-up.
     * Every other rule of [G7BleSessionCyclePolicy] is unchanged.
     */
    private val standing: StandingConnect? = profile.standingConnect,
    /**
     * Wakes the watch for the sensor's next cycle. Used only together with [standing].
     *
     * A standing connect alone listens too little: on a Galaxy Watch 5 its link came up more than
     * 15 s after the sensor's reading time in a quarter of the rounds, and in 10 of 146 rounds not
     * at all, while the sensor advertises for about 20 s. So after a reading the watch sleeps with
     * no connect in place, wakes [timedConnectLeadMs] before the next reading is due, and connects
     * directly, which listens hard for a short time.
     *
     * A connect that fails before the link is up is placed again a few times while the sensor can
     * still be awake (`retryTimedConnect`). After that the standing connect follows, as without this.
     * Null, or an alarm that cannot be set, leaves the standing connect as the only wait.
     */
    private val wakeAlarm: G7WakeAlarm? = null,
    /** [G7BleSessionCyclePolicy.SENSOR_CYCLE_MS]; a test shortens it, the app never does. */
    private val sensorCycleMs: Long = G7BleSessionCyclePolicy.SENSOR_CYCLE_MS,
    /** [G7BleSessionCyclePolicy.TIMED_CONNECT_LEAD_MS]; a test shortens it, the app never does. */
    private val timedConnectLeadMs: Long = G7BleSessionCyclePolicy.TIMED_CONNECT_LEAD_MS,
    /** The state of a stale bond and of its repair changed, see [G7BondRepair]. */
    private val onBondRepair: (G7BondRepairState) -> Unit = {},
    /** Where the stale bond stood in the session before this one, on the same sensor. Reported at start. */
    initialBondRepair: G7BondRepairState = G7BondRepairState.NONE,
) : G7BleSession {

    @Volatile
    private var up = false

    @Volatile
    private var running = false

    @Volatile
    private var cancelled = false

    private val lifecycleLock = AapsLock()

    @Volatile
    private var warmup = G7WarmupState(phase = G7WarmupState.Phase.IDLE)

    /**
     * Last known end of warm-up, kept across connection phases so the UI countdown does not blank
     * out on every duty cycle. Maintained by [G7BleSessionCyclePolicy.warmupDeadlineAfter].
     */
    @Volatile
    private var warmupEndsAtEpochMs: Long? = null

    /**
     * The last state byte the sensor sent, kept between two radio windows. Maintained by
     * [G7BleSessionCyclePolicy.sensorStateCodeAfter].
     */
    @Volatile
    private var sensorStateCode: Int? = null

    /**
     * At least one cycle received real Control traffic (warm-up state or glucose) — the sensor is
     * ours AND its data channel works.
     *
     * This must NOT be "auth succeeded": a sensor with no active session completes the whole KEKS
     * handshake and then drops the link as soon as it is asked for glucose (peer status 19). Using
     * auth as the proof kept such a sensor in the persistent wait for ever, so the retry budget
     * never ran out, the session never reached FAILED, and the only path that re-issues
     * SessionStart (a fresh start on attempt 0) could never be reached again.
     */
    @Volatile
    private var everProvedControlChannel = false

    /** Stale-bond cycles in a row, see [G7BondRepair.staleCycles]. Only the BLE executor uses it. */
    private var staleBondCycles = 0

    @Volatile
    private var bondRepairState = initialBondRepair

    /** The user asked for a bond repair. Done between two links, see [runRequestedBondRepair]. */
    @Volatile
    private var bondRepairRequested = false

    /**
     * Start of the current ADV-silence episode. 0 = not in an episode.
     * Reset only on a real target sighting (or a proven healthy cycle), never on a failed connect.
     */
    private var advSilenceStartedMs = 0L

    /** Wall-clock of the last blind-connect escape in this silence episode. 0 = none yet. */
    private var lastBlindConnectAtMs = 0L

    /** Stale-MAC [onError] already posted for this silence episode. */
    private var staleMacReportedThisSilence = false

    /**
     * Whether the connect that just failed used `autoConnect=true`.
     * Used so Generic can skip the ADV wait to reach the autoConnect park, while Samsung
     * (which already parked) does not GATT-storm after status 133.
     */
    private var lastConnectUsedAutoConnect = false

    /** When the connect of the current cycle finished (link up, services found); 0 = not reached. */
    private var cycleLinkReadyAtMs = 0L

    /** When the last standing connect was placed (see `standing`); 0 = none yet. */
    private var lastStandingConnectAtMs = 0L

    /** True once a connect of this session reached the sensor: from then on its cycle is known. */
    private var sensorReachedThisSession = false

    /** When the watch's start-up scan began, see [startupScanRuns]; 0 = not yet. */
    private var startupScanStartedAtMs = 0L

    /** The sensor's own time of the newest reading of this session, see [waitForSensorDue]; 0 = none yet. */
    private var newestReadingAtMs = 0L

    /** The planned moment of the timed connect that is being placed; 0 = the connect is not a timed one. */
    private var timedConnectPlannedAtMs = 0L

    /** How many times the timed connect of this cycle was placed again, see `retryTimedConnect`. */
    private var timedConnectRetries = 0

    /** Keeps the watch awake between the tries of a timed connect, see `TIMED_CONNECT_WAKE_LOCK_MS`. */
    private var timedConnectHold: G7CpuLease.Hold? = null

    private fun releaseTimedConnectHold() {
        timedConnectHold?.release()
        timedConnectHold = null
    }

    /** A reading arrived: its time plans the watch's next timed connect. Backfill is older and changes nothing. */
    internal fun noteReading(timestampMs: Long) {
        if (timestampMs > newestReadingAtMs) newestReadingAtMs = timestampMs
    }

    /**
     * Sleep until just before the sensor's next cycle, with no connect in place and no wake lock.
     * The alarm wakes the processor; the sleep below then sees that the time has come.
     *
     * @return true when the watch is awake in time and should connect directly now. False when the
     *   moment cannot be planned, no alarm can be set, or the watch woke too late: the caller then
     *   places a standing connect.
     */
    private fun waitForSensorDue(): Boolean {
        timedConnectPlannedAtMs = 0L
        releaseTimedConnectHold()
        val alarm = wakeAlarm ?: return false
        val connectAtMs = G7BleSessionCyclePolicy.timedConnectAtMs(
            newestReadingAtMs = newestReadingAtMs,
            nowMs = nowMs(),
            cycleMs = sensorCycleMs,
            leadMs = timedConnectLeadMs,
        ) ?: return false
        if (!alarm.wakeAt(connectAtMs)) {
            G7Log.w(
                "${G7LogMarkers.SESSION}: [$slot] no exact alarm on this device — " +
                    "the standing connect waits for the sensor",
            )
            return false
        }
        val waitMs = connectAtMs - nowMs()
        G7Log.i(
            "${G7LogMarkers.SESSION}: [$slot] timed connect in ${waitMs / 1000}s — " +
                "sleeping until the sensor is due, nothing in place",
        )
        if (!sleepWhileRunning(waitMs)) {
            alarm.cancel()
            return false
        }
        val lateMs = nowMs() - connectAtMs
        if (!G7BleSessionCyclePolicy.timedConnectStillInTime(connectAtMs, nowMs())) {
            G7Log.w(
                "${G7LogMarkers.SESSION}: [$slot] woke ${lateMs / 1000}s late for the timed connect — " +
                    "the standing connect waits for the sensor",
            )
            return false
        }
        G7Log.i("${G7LogMarkers.SESSION}: [$slot] awake for the timed connect, ${lateMs}ms after the planned moment")
        timedConnectPlannedAtMs = connectAtMs
        timedConnectRetries = 0
        timedConnectHold = cpuLease?.hold(G7BleSessionCyclePolicy.TIMED_CONNECT_WAKE_LOCK_MS)
        return true
    }

    /**
     * True while the watch still looks for the sensor by scanning, as the phone does, and places no
     * standing connect: from the start of a session until the sensor was reached once, for at most
     * [StandingConnect.startupScanMs].
     *
     * A standing connect placed right after a reading catches the sensor's next wake-up. One placed
     * at any other moment did not: on a Galaxy Watch 5 the first reading after each start of the
     * watch app was missed, twice out of two. So the first reading is found by scanning. The time
     * limit keeps a watch that never hears its sensor from scanning without end, which is how a
     * watch battery went empty in 6 hours.
     */
    private fun startupScanRuns(nowMs: Long): Boolean {
        if (sensorReachedThisSession) return false
        if (startupScanStartedAtMs == 0L) startupScanStartedAtMs = nowMs
        return nowMs - startupScanStartedAtMs < (standing?.startupScanMs ?: 0L)
    }

    override fun startWithPairingCode(deviceAddress: String, pairingCode: String) {
        try {
            runUntilEnded(deviceAddress, pairingCode)
        } finally {
            // However the session ended, its link must not stay behind. A GATT client that is left
            // open keeps connecting to the sensor each time it wakes, with nobody listening
            // (field log 26/11/2026: two of them, for hours).
            try {
                gatt.disconnect()
            } catch (_: Throwable) {
            }
        }
    }

    private fun runUntilEnded(deviceAddress: String, pairingCode: String) {
        val codeError = G7SessionStart.validationError(pairingCode)
        if (codeError != null) {
            fail(codeError, fatal = false)
            return
        }
        val normalized = G7SessionStart.normalizePairingCode(pairingCode)
        // Said once at start, even when nothing changed: the session before this one may have
        // reported BROKEN or REPAIRING, and that must not stay on screen if this one starts clean.
        onBondRepair(bondRepairState)
        if (deviceAddress.isBlank()) {
            G7Log.i(
                "${G7LogMarkers.SESSION}: [$slot] start pairing (addr blank) profile=${profile.id}",
            )
        } else {
            G7Log.i(
                "${G7LogMarkers.SESSION}: [$slot] start pairing addr=${redactAddress(deviceAddress)} profile=${profile.id}",
            )
        }

        val startAllowed = lifecycleLock.withLock {
            if (cancelled) {
                false
            } else {
                running = true
                true
            }
        }
        if (!startAllowed) {
            G7Log.i(
                "${G7LogMarkers.SESSION}: [$slot] start ignored — session already stopped",
            )
            return
        }
        setWarmup(G7WarmupState(phase = G7WarmupState.Phase.PAIRING, message = "pairing"))

        resetAdvSilenceTracking()
        lastConnectUsedAutoConnect = false
        var attempt = 0
        var preparedConnect: G7ConnectPrep? = null
        // A restored session must never fall back to a blind connect while the transmitter sleeps.
        // Explicit new-sensor setup may use its existing bounded initial-connect policy.
        var persistentAdvertisementMode = !requestNewSensorStart
        while (running) {
            if (attempt > 0) {
                val applyFailureBudget = G7BleSessionCyclePolicy.applyFailureBudget(
                    preparedPostCollectionAdvertisement = preparedConnect != null,
                )
                if (applyFailureBudget && !reconnectPolicy.shouldRetry(attempt, profile)) {
                    if (!G7BleSessionCyclePolicy.recoverExhaustedBudgetWithPersistentWait(everProvedControlChannel)) {
                        fail("G7_RECONNECT_EXHAUSTED: attempts=$attempt", fatal = false)
                        return
                    }
                    // A sensor that has already sent us Control traffic is asleep, not lost: keep
                    // waiting for its next radio window instead of ending in a terminal FAILED only
                    // a manual restart could leave.
                    G7Log.w(
                        "${G7LogMarkers.RECONNECT}: [$slot] retry budget exhausted after proven Control " +
                            "traffic (attempts=$attempt) — switch to persistent ADV wait",
                    )
                    persistentAdvertisementMode = true
                    preparedConnect = preparePostCollectionReconnect(
                        deviceAddress = deviceAddress,
                        reason = "retry_budget_exhausted_waiting_for_adv",
                    )
                    if (!running || preparedConnect == null) return
                    attempt = G7BleSessionCyclePolicy.POST_COLLECTION_RECONNECT_ATTEMPT
                    // The prepared fresh ADV bypasses the backoff delay and the pre-connect rescan.
                    continue
                }
                if (applyFailureBudget) {
                    val delayMs = reconnectPolicy.nextDelayMs(attempt, profile)
                    G7Log.i(
                        "${G7LogMarkers.RECONNECT}: [$slot] attempt=$attempt delayMs=$delayMs " +
                            "profile=${profile.id} aggressive=${profile.aggressiveReconnect}",
                    )
                    if (!sleepWhileRunning(delayMs)) {
                        stop("cancelled")
                        return
                    }
                } else {
                    val bypassReason = when {
                        preparedConnect?.advFresh == true -> "fresh_adv"
                        preparedConnect?.blindFallback == true -> "blind_escape"
                        else -> "prepared_connect"
                    }
                    G7Log.i(
                        "${G7LogMarkers.RECONNECT}: [$slot] bypass retry delay " +
                            "reason=$bypassReason attempt=$attempt profile=${profile.id}",
                    )
                }
            } else {
                G7Log.i(
                    "${G7LogMarkers.RECONNECT}: [$slot] attempt=0 " +
                        "maxRetries=${profile.connectRetryCount} timeoutMs=${profile.connectTimeoutMs}",
                )
            }

            val wantSessionStart = G7SessionStartPolicy.wantSessionStartOnAttempt(
                requestNewSensorStart = requestNewSensorStart,
                attempt = attempt,
            )
            val outcome = runConnectionCycle(
                deviceAddress = deviceAddress,
                pairingCode = normalized,
                requestNewSensorStart = wantSessionStart,
                attempt = attempt,
                preparedConnect = preparedConnect,
            )
            preparedConnect = null
            if (!running) return
            // The link of this cycle is closed: the one safe moment for a bond repair.
            runRequestedBondRepair()

            when (outcome) {
                CycleOutcome.Stopped -> return
                CycleOutcome.HealthyCycleThenExited -> {
                    persistentAdvertisementMode = true
                    resetAdvSilenceTracking()
                    preparedConnect = preparePostCollectionReconnect(
                        deviceAddress = deviceAddress,
                        reason = "egv_cycle_complete_waiting_for_adv",
                        postCycleQuietMs = postCycleAdvGuardMs,
                    )
                    if (!running || preparedConnect == null) return
                    // Attempt 1 suppresses SessionStart and reports a reconnect, while the prepared
                    // fresh ADV bypasses both the backoff delay and a second pre-connect scan.
                    attempt = G7BleSessionCyclePolicy.POST_COLLECTION_RECONNECT_ATTEMPT
                }
                CycleOutcome.EgvExited -> {
                    if (G7BleSessionCyclePolicy.requireFreshAdvertisementBeforeReconnect(
                            persistentAdvertisementMode,
                        )
                    ) {
                        val retry = persistentRetryAfterFailure(
                            deviceAddress = deviceAddress,
                            currentAttempt = attempt,
                            reason = "egv_loop_exit_waiting_for_adv",
                        )
                        if (!running || retry.prep == null) return
                        attempt = retry.attempt
                        preparedConnect = retry.prep
                    } else {
                        // Drop before the first usable EGV: retain bounded failure retries.
                        up = false
                        try {
                            gatt.disconnect()
                        } catch (_: Throwable) {
                        }
                        onSession(false, "egv_loop_exit")
                        enterReconnecting("egv_loop_exit")
                        G7Log.i(
                            "${G7LogMarkers.SESSION}: [$slot] down reason=egv_loop_exit → reconnect",
                        )
                        attempt++
                    }
                }
                CycleOutcome.RetryableFailure -> {
                    if (G7BleSessionCyclePolicy.requireFreshAdvertisementBeforeReconnect(
                            persistentAdvertisementMode,
                        )
                    ) {
                        val retry = persistentRetryAfterFailure(
                            deviceAddress = deviceAddress,
                            currentAttempt = attempt,
                            reason = "cycle_failure_waiting_for_adv",
                        )
                        if (!running || retry.prep == null) return
                        attempt = retry.attempt
                        preparedConnect = retry.prep
                    } else {
                        up = false
                        try {
                            gatt.disconnect()
                        } catch (_: Throwable) {
                        }
                        attempt++
                    }
                }
                CycleOutcome.Fatal -> return
            }
        }
    }

    /**
     * Safe to call from any thread. Clears [running] and disconnects GATT so Control awaits unblock.
     *
     * ⚠️ ASYNC IMPACT: Must not be queued behind [startWithPairingCode] on the same single-thread
     * executor alone — callers should invoke [stop] directly (see `G7CgmDriverReal.disconnect`).
     */
    override fun stop(reason: String?) {
        lifecycleLock.withLock {
            cancelled = true
            running = false
            up = false
            warmup = G7WarmupState(phase = G7WarmupState.Phase.IDLE, message = reason)
            warmupEndsAtEpochMs = null
        }
        gatt.disconnect()
        emitWarmup()
        onSession(false, reason)
        G7Log.i("${G7LogMarkers.SESSION}: [$slot] down reason=$reason")
    }

    override fun isUp(): Boolean = up

    override fun warmupState(): G7WarmupState = warmup

    override fun bondRepairState(): G7BondRepairState = bondRepairState

    override fun requestBondRepair() {
        G7Log.i("${G7LogMarkers.SESSION}: [$slot] bond repair asked by the user — the bond goes after the current link")
        bondRepairRequested = true
    }

    private fun setBondRepairState(state: G7BondRepairState) {
        if (state == bondRepairState) return
        G7Log.i("${G7LogMarkers.SESSION}: [$slot] bond repair $bondRepairState -> $state staleCycles=$staleBondCycles")
        bondRepairState = state
        onBondRepair(state)
    }

    /**
     * Counts the stale-bond cycles after a cycle that reached an accepted authentication, and
     * reports a broken bond or the end of a repair. See [G7BondRepair].
     */
    private fun noteBondAfterCycle(fullPairing: Boolean, osBonded: Boolean, provedHealthy: Boolean) {
        staleBondCycles = G7BondRepair.staleCycles(staleBondCycles, fullPairing, osBonded, provedHealthy)
        setBondRepairState(G7BondRepair.next(bondRepairState, staleBondCycles, provedHealthy))
    }

    /**
     * The link of this cycle is proven healthy (Control traffic or glucose): a broken bond or a
     * repair is over now. Said at once, not at the end of the cycle, which can come tens of seconds
     * later (backfill), while the glucose already shows. The end of the cycle comes to the same
     * state, see [noteBondAfterCycle].
     */
    private fun noteHealthyLink() {
        if (bondRepairState == G7BondRepairState.NONE) return
        staleBondCycles = 0
        setBondRepairState(G7BondRepairState.NONE)
    }

    /**
     * Removes the bond when the user asked for it. Called between two links only: removing a bond
     * during a link may drop it. The next pairing then asks for a new bond.
     *
     * Only while the bond is still [G7BondRepairState.BROKEN]: the cycle after the tap may have
     * been healthy, and removing a working bond would make the user pair again for nothing. The link
     * of the cycle is closed first: after the stale case the sensor already closed it, but after
     * other failed cycles it can still be up here.
     *
     * The app already shows REPAIRING from the tap. When the bond is not removed, the state is
     * reported again so that the screen shows the truth.
     */
    private fun runRequestedBondRepair() {
        if (!bondRepairRequested) return
        bondRepairRequested = false
        if (bondRepairState != G7BondRepairState.BROKEN) {
            G7Log.i("${G7LogMarkers.SESSION}: [$slot] bond repair not done: the state is now $bondRepairState")
            onBondRepair(bondRepairState)
            return
        }
        if (gatt.isConnected()) {
            up = false
            try {
                gatt.disconnect()
            } catch (_: Throwable) {
            }
        }
        val removed = try {
            gatt.removeBond()
        } catch (t: Throwable) {
            G7Log.e("${G7LogMarkers.ERROR}: [$slot] bond repair: removeBond ${t.message}", t)
            false
        }
        G7Log.i("${G7LogMarkers.SESSION}: [$slot] bond repair: removeBond ok=$removed")
        if (!removed) {
            onBondRepair(bondRepairState)
            return
        }
        staleBondCycles = 0
        setBondRepairState(G7BondRepairState.REPAIRING)
    }

    private fun runConnectionCycle(
        deviceAddress: String,
        pairingCode: String,
        requestNewSensorStart: Boolean,
        attempt: Int,
        preparedConnect: G7ConnectPrep?,
    ): CycleOutcome {
        // CONNECTING (first attempt) / RECONNECTING (retry) — never PAIRING here, so the UI can tell
        // "establishing link" from the terminal FAILED it used to flash between retries.
        val connectingPhase =
            if (attempt == 0) G7WarmupState.Phase.CONNECTING else G7WarmupState.Phase.RECONNECTING
        setWarmup(G7WarmupState(phase = connectingPhase, message = "connect_attempt_$attempt"))

        // Before anything else, even the scan: a sensor that refused us must not be asked again too
        // soon, nor at all once it refused enough times to lock itself. Normal link losses never
        // reach this, they are not refusals.
        var usablePrep = preparedConnect
        when (val decision = refusalPolicy.decide(refusalLedger.load(deviceAddress), nowMs())) {
            G7AuthRefusalPolicy.Decision.Locked  -> {
                failRefusedTooOften(refusalLedger.load(deviceAddress).count)
                return CycleOutcome.Fatal
            }

            is G7AuthRefusalPolicy.Decision.Wait -> {
                val waitMs = decision.untilMs - nowMs()
                G7Log.w(
                    "${G7LogMarkers.SESSION}: [$slot] the sensor refused us " +
                        "${refusalLedger.load(deviceAddress).count} time(s) in a row, waiting ${waitMs / 1000}s before asking again " +
                        "(${G7AuthRefusalPolicy.MAX_REFUSALS_IN_A_ROW + 1} in a row lock it)",
                )
                enterReconnecting(G7AuthRefusalPolicy.MESSAGE_PAUSED)
                if (!sleepWhileRunning(waitMs)) return CycleOutcome.Stopped
                // A sighting from before the pause is long out of date.
                usablePrep = null
            }

            G7AuthRefusalPolicy.Decision.Allowed -> Unit
        }

        val prep = usablePrep ?: try {
            beforeConnect(deviceAddress, attempt, null)
        } catch (t: Throwable) {
            val msg = t.message ?: "G7_BEFORE_CONNECT_FAILED"
            G7Log.e(
                "${G7LogMarkers.ERROR}: [$slot] beforeConnect failed: $msg attempt=$attempt",
            )
            onError(msg, false)
            enterReconnecting(msg)
            return if (running) CycleOutcome.RetryableFailure else CycleOutcome.Stopped
        }
        if (!running) return CycleOutcome.Stopped
        if (!G7BleSessionCyclePolicy.allowConnection(
                restoredSessionMode = !this.requestNewSensorStart,
                advertisementFresh = prep.advFresh,
                blindFallbackAuthorized = prep.blindFallback,
            )
        ) {
            G7Log.i(
                "${G7LogMarkers.SCAN}: [$slot] restored session requires fresh ADV — remain waiting",
            )
            enterReconnecting("waiting_for_next_adv")
            return CycleOutcome.RetryableFailure
        }
        if (prep.blindFallback && standing == null) {
            G7Log.w(
                "${G7LogMarkers.SESSION}: [$slot] blind connect — no ADV sighting, " +
                    "persistent wait escape (attempt=$attempt)",
            )
        }

        // Fresh ADV in hand → fast direct connect (fail-fast status 133 → quick retry). Otherwise fall
        // back to the OEM autoConnect policy (Samsung parks a background connect when the sensor is
        // quiet — that park cost ~48 s in the field log; the handoff avoids it when a sighting exists).
        // A timed connect of the watch is direct too: the sensor is due in a few seconds, and a
        // direct connect listens hard for the short time that takes.
        val useAutoConnect = !prep.timed && G7BleSessionCyclePolicy.useAutoConnect(
            advFresh = prep.advFresh,
            attempt = attempt,
            autoConnectFromAttempt = profile.autoConnectFromAttempt,
        )
        lastConnectUsedAutoConnect = useAutoConnect
        if (!prep.timed) {
            timedConnectPlannedAtMs = 0L
            releaseTimedConnectHold()
        }
        cycleLinkReadyAtMs = 0L
        G7Log.i(
            "${G7LogMarkers.SESSION}: [$slot] connect decision advFresh=${prep.advFresh} " +
                "autoConnect=$useAutoConnect timed=${prep.timed} attempt=$attempt profile=${profile.id}",
        )
        // Hold the CPU awake through settle, scan→connect handoff, connectGatt and discovery.
        // The wait clock freezes under suspend (Android sleeps on CLOCK_MONOTONIC): field log 26/08/2026
        // showed a 500 ms handoff taking 27.7 s with the screen off, so the in-window connect
        // missed the ADV the wait had just caught. The lock used to start only after connect
        // returned, which was too late.
        //
        // A standing connect of the watch is the exception: it may wait for minutes, and holding the
        // processor awake for that long would cost more than the scan it replaces. So the lock only
        // covers placing the connect, and the full one is taken when the link is up. In between, the
        // GATT client holds its own short lock from the moment the sensor connects.
        val standingConnect = standing != null && useAutoConnect
        if (standingConnect) {
            lastStandingConnectAtMs = nowMs()
            G7Log.i(
                "${G7LogMarkers.SESSION}: [$slot] standing connect — waiting for the sensor " +
                    "without a scan (attempt=$attempt)",
            )
        }
        var wakeLock = cpuLease?.hold(
            if (standingConnect) G7BleSessionCyclePolicy.STANDING_CONNECT_PLACE_WAKE_LOCK_MS else AUTH_WAKE_LOCK_MS,
        )
        try {
            try {
                gatt.connect(deviceAddress, autoConnect = useAutoConnect)
            } catch (t: Throwable) {
                val msg = t.message ?: "G7_GATT_FAILED"
                G7Log.e("${G7LogMarkers.ERROR}: [$slot] $msg attempt=$attempt", t)
                onError(msg, false)
                enterReconnecting(msg)
                return if (running) CycleOutcome.RetryableFailure else CycleOutcome.Stopped
            }
            if (standingConnect) {
                wakeLock?.release()
                wakeLock = cpuLease?.hold(AUTH_WAKE_LOCK_MS)
            }
            // The link is up: the lock of this cycle covers the rest.
            releaseTimedConnectHold()

            if (!running) return CycleOutcome.Stopped
            cycleLinkReadyAtMs = Clock.System.now().toEpochMilliseconds()
            sensorReachedThisSession = true

            // A write that fails because the sensor drops the link in the middle of the handshake
            // throws. Uncaught, it ended the whole session and nothing started a new one: no
            // glucose until the app was restarted (field log 26/11/2026, `write Auth status=257`).
            // It is a failed cycle like a failed connect, so the session tries again.
            val savedSharedKey = savedSharedKeyProvider()
            // Read before the handshake: the bond the sensor was talking to (see G7BondRepair).
            val osBondedAtAuth = gatt.isBonded()
            val authResult = try {
                auth.authenticate(pairingCode, savedSharedKey)
            } catch (t: Throwable) {
                if (!running) return CycleOutcome.Stopped
                val msg = t.message ?: "G7_AUTH_FAILED"
                G7Log.e("${G7LogMarkers.ERROR}: [$slot] $msg attempt=$attempt", t)
                onError(msg, false)
                enterReconnecting(msg)
                return CycleOutcome.RetryableFailure
            }
            if (!running) return CycleOutcome.Stopped
            if (!authResult.ok) {
                val msg = authResult.message ?: "G7_AUTH_FAILED"
                G7Log.e("${G7LogMarkers.ERROR}: [$slot] $msg attempt=$attempt")
                if (authResult.invalidateSharedKey ||
                    msg.contains("bond failure", ignoreCase = true) ||
                    msg.contains("key refresh", ignoreCase = true) ||
                    msg.contains("short-auth rejected", ignoreCase = true)
                ) {
                    // Stale shared key / cert path — force full KEKS next attempt (Juggluco resetCerts).
                    try {
                        onAuthInvalidate()
                    } catch (_: Throwable) {
                    }
                }
                if (authResult.certsMissing) {
                    // Every new attempt would end at the same question of the sensor, until the app has the certificates.
                    fail(msg, fatal = true)
                    return CycleOutcome.Fatal
                }
                if (authResult.refusedBySensor && recordRefusal(deviceAddress, pairingCode, authResult.refusedSavedKey)) {
                    return CycleOutcome.Fatal
                }
                onError(msg, false)
                // Retryable: the loop will re-attempt (short-auth reject wipes the key → full J-PAKE
                // next). Show RECONNECTING, NOT FAILED — the old FAILED flash made the user abandon
                // during the reconnect delay (field log 23:18:40).
                enterReconnecting(msg)
                return if (running) CycleOutcome.RetryableFailure else CycleOutcome.Stopped
            }

            if (refusalLedger.load(deviceAddress).count > 0) {
                G7Log.i("${G7LogMarkers.SESSION}: [$slot] the sensor accepted us, refusal count cleared")
                refusalLedger.save(deviceAddress, refusalPolicy.afterSuccess())
            }
            authResult.sharedKey?.let { key ->
                try {
                    onAuthSuccess(deviceAddress, key)
                } catch (t: Throwable) {
                    G7Log.w(
                        "${G7LogMarkers.SESSION}: [$slot] onAuthSuccess persist failed: ${t.message}",
                    )
                }
            }

            // Do NOT invent a 30 min WARMING clock here — that blocked ingest even when the
            // transmitter was already producing Ok EGVs. Protocol (TransmitterTime / EGV) sets phase.
            up = true
            setWarmup(G7WarmupState(phase = G7WarmupState.Phase.PAIRING, message = "auth_ok"))
            onSession(true, if (attempt == 0) "session_up" else "session_reconnected")
            G7Log.i(
                "${G7LogMarkers.SESSION}: [$slot] up attempt=$attempt newStart=$requestNewSensorStart — Control/EGV",
            )

            // Any Control traffic proves the link — a warming sensor never sends usable glucose, so
            // gating the persistent ADV wait on glucose alone made warm-up burn the retry budget.
            var sessionProvedHealthy = false
            val egv = G7EgvSession(
                gatt = gatt,
                onWarmup = { state ->
                    if (G7BleSessionCyclePolicy.controlTrafficProvesSession(state.phase)) {
                        sessionProvedHealthy = true
                        everProvedControlChannel = true
                        noteHealthyLink()
                    }
                    setWarmup(state)
                },
                onGlucose = { sample ->
                    sessionProvedHealthy = true
                    everProvedControlChannel = true
                    noteHealthyLink()
                    noteReading(sample.timestampMs)
                    onGlucose(sample)
                },
                onError = onError,
                requestNewSensorStart = requestNewSensorStart,
                calibrationQueue = calibrationQueue,
                onCalibrationResult = onCalibrationResult,
                onCalibrationState = onCalibrationState,
                calibrationSendCheck = calibrationSendCheck,
                onCalibrationNotSent = onCalibrationNotSent,
                onCalibrationWrite = onCalibrationWrite,
                takeCalibrationToFollow = takeCalibrationToFollow,
                askSensorInfo = askSensorInfo,
                onSensorInfoAsked = onSensorInfoAsked,
                onSensorInfo = onSensorInfo,
                onLongWarmup = onLongWarmup,
                warmupMs = warmupMs,
            )
            try {
                egv.run(shouldContinue = { running && gatt.isConnected() })
            } catch (t: Throwable) {
                if (!running) return CycleOutcome.Stopped
                val msg = t.message ?: "G7_CONTROL_FAILED"
                G7Log.e("${G7LogMarkers.ERROR}: [$slot] $msg", t)
                onError(msg, false)
                enterReconnecting(msg)
                return CycleOutcome.RetryableFailure
            }
            noteBondAfterCycle(
                fullPairing = savedSharedKey == null,
                osBonded = osBondedAtAuth,
                provedHealthy = sessionProvedHealthy,
            )

            return when {
                !running -> CycleOutcome.Stopped
                G7BleSessionCyclePolicy.waitForAdvertisementAfterExit(sessionProvedHealthy) ->
                    CycleOutcome.HealthyCycleThenExited
                else -> CycleOutcome.EgvExited
            }
        } finally {
            // Held from before connect through the first EGV cycle; Juggluco holds it unbounded.
            wakeLock?.release()
        }
    }

    /**
     * Transient / retryable transition. UI shows RECONNECTING (never terminal FAILED) so the user
     * keeps waiting through the reconnect delay. Terminal failure stays in [fail].
     */
    private fun enterReconnecting(
        message: String?,
        advSilenceMinutes: Long? = null,
        staleMacSuspected: Boolean = false,
    ) {
        if (!running) return
        setWarmup(
            G7WarmupState(
                phase = G7WarmupState.Phase.RECONNECTING,
                message = message,
                advSilenceMinutes = advSilenceMinutes,
                staleMacSuspected = staleMacSuspected,
            ),
        )
    }

    /**
     * Persistent-ADV failure: raise the strategy index (so Generic/Pixel can reach autoConnect)
     * without touching the failure budget. Samsung already parked on attempt 1, so it keeps the
     * ADV wait instead of a tight GATT retry after status 133.
     */
    private fun persistentRetryAfterFailure(
        deviceAddress: String,
        currentAttempt: Int,
        reason: String,
    ): PersistentRetry {
        val nextAttempt = G7BleSessionCyclePolicy.nextPersistentAttempt(currentAttempt)
        val sensorReachedAtMs = cycleLinkReadyAtMs
        cycleLinkReadyAtMs = 0L
        if (sensorReachedAtMs != 0L) {
            // The sensor was there a moment ago, so its cycle is known again: count the silence from
            // that moment, and the blind connect lands near its next wake-up instead of being placed
            // from an older silence or blocked by an older blind.
            advSilenceStartedMs = sensorReachedAtMs
            lastBlindConnectAtMs = 0L
            staleMacReportedThisSilence = false
        }
        val linkDownStatus = gatt.lastLinkDownStatus()
        if (G7BleSessionCyclePolicy.retryTimedConnect(
                plannedAtMs = timedConnectPlannedAtMs,
                nowMs = nowMs(),
                retriesDone = timedConnectRetries,
                sensorReached = sensorReachedAtMs != 0L,
            )
        ) {
            timedConnectRetries++
            G7Log.i(
                "${G7LogMarkers.RECONNECT}: [$slot] the timed connect failed before the link came up " +
                    "(status $linkDownStatus) — placing it again, retry $timedConnectRetries of " +
                    "${G7BleSessionCyclePolicy.TIMED_CONNECT_RETRIES}",
            )
            return PersistentRetry(
                attempt = nextAttempt,
                prep = G7ConnectPrep(advFresh = false, blindFallback = true, timed = true),
            )
        }
        // No more tries of the timed connect: what follows may wait for minutes.
        releaseTimedConnectHold()
        val retry = G7BleSessionCyclePolicy.retryAfterFailure(
            sensorReached = sensorReachedAtMs != 0L,
            linkDownStatus = linkDownStatus,
            lastConnectUsedAutoConnect = lastConnectUsedAutoConnect,
            nextAttempt = nextAttempt,
            autoConnectFromAttempt = profile.autoConnectFromAttempt,
            sensorClosedStatus = sensorClosedStatus,
        )
        // On the watch an autoConnect placed at once is a standing connect at an unknown moment of
        // the sensor's cycle. Until the sensor was reached once, the watch scans for it instead.
        val startupScan = standing != null &&
            retry == G7BleSessionCyclePolicy.FailureRetry.IMMEDIATE_AUTO_CONNECT && startupScanRuns(nowMs())
        return when (if (startupScan) G7BleSessionCyclePolicy.FailureRetry.WAIT_FOR_ADV else retry) {
            G7BleSessionCyclePolicy.FailureRetry.IMMEDIATE_AUTO_CONNECT -> {
                G7Log.i(
                    "${G7LogMarkers.RECONNECT}: [$slot] skip ADV wait — previous was hard connect, " +
                        "retry autoConnect attempt=$nextAttempt profile=${profile.id} linkDown=$linkDownStatus",
                )
                // Not counted as a blind connect: it would block the real blind escape for a whole
                // silence window, and that escape is how the next cycle is caught.
                PersistentRetry(
                    attempt = nextAttempt,
                    prep = G7ConnectPrep(advFresh = false, blindFallback = true),
                )
            }

            G7BleSessionCyclePolicy.FailureRetry.WAIT_AFTER_SENSOR_CLOSE -> {
                G7Log.i(
                    "${G7LogMarkers.RECONNECT}: [$slot] sensor closed the link (status $linkDownStatus) — " +
                        "no immediate retry, wait for its next cycle attempt=$nextAttempt",
                )
                PersistentRetry(
                    attempt = nextAttempt,
                    prep = preparePostCollectionReconnect(deviceAddress, reason, postCycleQuietMs = postCycleAdvGuardMs),
                )
            }

            G7BleSessionCyclePolicy.FailureRetry.WAIT_FOR_ADV -> PersistentRetry(
                attempt = nextAttempt,
                prep = preparePostCollectionReconnect(deviceAddress, reason),
            )
        }
    }

    private fun resetAdvSilenceTracking() {
        advSilenceStartedMs = 0L
        lastBlindConnectAtMs = 0L
        staleMacReportedThisSilence = false
    }

    /**
     * Ends the current successful duty cycle and waits for the next transmitter radio window.
     * Watcher exceptions are isolated so they cannot terminate the persistent BLE loop.
     */
    private fun preparePostCollectionReconnect(
        deviceAddress: String,
        reason: String,
        /**
         * Quiet period before the first ADV window, so the transmitter's residual advertising burst
         * is not mistaken for the next cycle — see
         * [G7BleSessionCyclePolicy.POST_CYCLE_ADV_GUARD_MS]. Only the healthy-cycle path passes
         * a value; after a failure the sensor may still be advertising for real.
         */
        postCycleQuietMs: Long = 0L,
    ): G7ConnectPrep? {
        if (!running) return null
        up = false
        try {
            gatt.disconnect()
        } catch (_: Throwable) {
        }
        if (!running) return null
        try {
            onSession(false, reason)
        } catch (t: Throwable) {
            G7Log.w(
                "${G7LogMarkers.SESSION}: [$slot] down callback failed: ${t.message}",
            )
        }
        if (!running) return null
        try {
            enterReconnecting("waiting_for_next_adv")
        } catch (t: Throwable) {
            G7Log.w(
                "${G7LogMarkers.WARMUP}: [$slot] waiting callback failed: ${t.message}",
            )
        }
        if (!running) return null
        G7Log.i(
            "${G7LogMarkers.SESSION}: [$slot] cycle down reason=$reason — wait persistently for next ADV",
        )
        // The guard is passed exactly when the sensor was reached a moment ago and closed the link
        // itself. The watch then knows where the sensor is in its cycle and has nothing to scan for.
        val sensorWasJustHere = postCycleQuietMs > 0L
        // Awake through the guard, or a sleeping watch ends it late, places the connect late and
        // misses the sensor. The placing takes its own lock. This one ends by itself: the wait that
        // follows must not hold it.
        if (standing != null && sensorWasJustHere) {
            cpuLease?.hold(postCycleQuietMs + G7BleSessionCyclePolicy.STANDING_CONNECT_GUARD_WAKE_LOCK_MARGIN_MS)
        }
        if (postCycleQuietMs > 0L) {
            G7Log.i(
                "${G7LogMarkers.SCAN}: [$slot] post-cycle ADV guard ${postCycleQuietMs}ms — " +
                    "ignoring the residual advertising burst of the cycle that just closed",
            )
            if (!sleepWhileRunning(postCycleQuietMs)) return null
        }
        if (standing != null && sensorWasJustHere) {
            val timed = waitForSensorDue()
            if (!running) return null
            return G7ConnectPrep(advFresh = false, blindFallback = true, timed = timed)
        }
        return awaitFreshAdvertisement(deviceAddress)
    }

    /**
     * A successful EGV cycle resets failure semantics. Dexcom advertises only in short windows, so
     * repeatedly scan until the target MAC is actually visible and hand that fresh sighting directly
     * to the next connection cycle — no finite retry exhaustion while the radio is merely asleep.
     *
     * The wait is **not** unbounded any more:
     * - every whole minute of silence re-emits a RECONNECTING state, so the UI / ongoing
     *   notification shows progress instead of a frozen warm-up;
     * - after [G7BleSessionCyclePolicy.BLIND_CONNECT_AFTER_ADV_SILENCE_MS] it returns a
     *   `blindFallback` prep so the cycle may connect without a sighting (a sensor whose ADV the
     *   phone can no longer hear is otherwise never retried);
     * - if the stored MAC stays silent long enough, the stale-MAC suspicion is surfaced through
     *   [onError] once per silence episode (a foreign ONE+ sighting only enriches the message).
     *
     * ⚠️ ASYNC IMPACT: blocks bleExecutor in bounded scan calls; [stop] clears [running], so this
     * loop exits as soon as the current bounded pre-connect scan returns.
     */
    private fun awaitFreshAdvertisement(deviceAddress: String): G7ConnectPrep? {
        if (advSilenceStartedMs == 0L) {
            advSilenceStartedMs = Clock.System.now().toEpochMilliseconds()
        }
        val silenceStartedMs = advSilenceStartedMs
        if (standing != null && lastStandingConnectAtMs != 0L) {
            // A standing connect that failed at once: no new one, and no scan, before the gap is over.
            val sinceLastMs = nowMs() - lastStandingConnectAtMs
            if (sinceLastMs in 0 until standing.minGapMs) {
                val waitMs = standing.minGapMs - sinceLastMs
                G7Log.i(
                    "${G7LogMarkers.RECONNECT}: [$slot] the standing connect ended after ${sinceLastMs}ms — " +
                        "waiting ${waitMs}ms before the next one",
                )
                // An iPhone that sleeps here has no connect in place, and only a connect wakes it.
                if (!standing.scanAfterMiss) cpuLease?.hold(waitMs + G7BleSessionCyclePolicy.STANDING_CONNECT_GUARD_WAKE_LOCK_MARGIN_MS)
                if (!sleepWhileRunning(waitMs)) return null
            }
        }
        if (standing?.scanAfterMiss == false) return if (running) G7ConnectPrep(advFresh = false, blindFallback = true) else null
        var lastEmittedMinute = -1L
        var lastEmittedStale = false
        var foreignEverSeen: String? = null
        while (running) {
            val prep = try {
                beforeConnect(
                    deviceAddress,
                    G7BleSessionCyclePolicy.POST_COLLECTION_RECONNECT_ATTEMPT,
                    G7BleSessionCyclePolicy.PERSISTENT_ADV_SCAN_MS,
                )
            } catch (t: Throwable) {
                G7Log.w(
                    "${G7LogMarkers.SCAN}: [$slot] waiting for next ADV failed: ${t.message}",
                )
                G7ConnectPrep(advFresh = false)
            }
            if (!running) return null
            if (prep.advFresh) {
                G7Log.i(
                    "${G7LogMarkers.SCAN}: [$slot] next-cycle target ADV acquired",
                )
                resetAdvSilenceTracking()
                return prep
            }

            val nowMs = Clock.System.now().toEpochMilliseconds()
            val silenceMs = nowMs - silenceStartedMs
            val silenceMinutes = G7BleSessionCyclePolicy.advSilenceMinutes(silenceMs)
            // A transmitter only advertises in short windows, so a foreign sighting is sporadic:
            // remember it for the whole wait instead of requiring it in the same 8 s scan as the
            // suspicion threshold.
            prep.foreignAdv?.let { foreignEverSeen = it }
            val foreignCount = if (foreignEverSeen != null) 1 else 0

            if (!staleMacReportedThisSilence &&
                G7BleSessionCyclePolicy.suspectStaleMac(silenceMs, foreignCount)
            ) {
                staleMacReportedThisSilence = true
                val message = if (foreignEverSeen != null) {
                    "G7_ADV_STALE_MAC: target ${redactAddress(deviceAddress)} silent " +
                        "${silenceMinutes}min while another ONE+ advertises ($foreignEverSeen) — " +
                        "sensor replaced or started in the other slot?"
                } else {
                    "G7_ADV_STALE_MAC: target ${redactAddress(deviceAddress)} silent " +
                        "${silenceMinutes}min with no advertisement — stored MAC may be stale"
                }
                G7Log.e("${G7LogMarkers.ERROR}: [$slot] $message")
                try {
                    onError(message, false)
                } catch (_: Throwable) {
                }
            }

            if (standing != null && !startupScanRuns(nowMs)) {
                // The watch scans one window, not without end: the sensor did not answer the standing
                // connect and is not advertising now, so the next standing connect waits for it.
                enterReconnecting(
                    message = "waiting_for_adv",
                    advSilenceMinutes = silenceMinutes,
                    staleMacSuspected = staleMacReportedThisSilence,
                )
                if (!running) return null
                G7Log.i(
                    "${G7LogMarkers.SCAN}: [$slot] target ADV absent after one window — " +
                        "standing connect silentMs=$silenceMs foreign=${foreignEverSeen ?: "-"}",
                )
                return prep.copy(blindFallback = true)
            }

            val msSinceLastBlind =
                if (lastBlindConnectAtMs == 0L) null else nowMs - lastBlindConnectAtMs
            // Not during the watch's start-up scan: its blind connect is a standing connect, and one
            // placed at an unknown moment is what the start-up scan is there to avoid.
            if (standing == null && G7BleSessionCyclePolicy.authorizeBlindConnect(silenceMs, msSinceLastBlind)) {
                G7Log.w(
                    "${G7LogMarkers.SCAN}: [$slot] ADV silent ${silenceMinutes}min — " +
                        "authorising one blind connect (escape from persistent wait)",
                )
                lastBlindConnectAtMs = nowMs
                return prep.copy(blindFallback = true)
            }

            // One state per whole minute (and immediately when the stale-MAC suspicion appears):
            // enough for the UI / ongoing notification to show progress, rare enough not to churn
            // the notification every 8 s.
            if (silenceMinutes != lastEmittedMinute || staleMacReportedThisSilence != lastEmittedStale) {
                lastEmittedMinute = silenceMinutes
                lastEmittedStale = staleMacReportedThisSilence
                enterReconnecting(
                    message = "waiting_for_adv",
                    advSilenceMinutes = silenceMinutes,
                    staleMacSuspected = staleMacReportedThisSilence,
                )
                if (!running) return null
            }
            G7Log.i(
                "${G7LogMarkers.SCAN}: [$slot] target ADV absent — remain waiting " +
                    "silentMs=$silenceMs foreign=${foreignEverSeen ?: "-"}",
            )
            if (!sleepWhileRunning(G7BleSessionCyclePolicy.ADV_WAIT_RESTART_DELAY_MS)) return null
        }
        return null
    }

    /**
     * Counts one refusal from [deviceAddress].
     *
     * @return true when that was the last refusal we allow: the session has then failed for good and
     *   the caller must stop.
     */
    private fun recordRefusal(deviceAddress: String, pairingCode: String, withSavedKey: Boolean): Boolean {
        val updated = refusalPolicy.afterRefusal(refusalLedger.load(deviceAddress), nowMs(), withSavedKey, pairingCode)
        refusalLedger.save(deviceAddress, updated)
        G7Log.w(
            "${G7LogMarkers.SESSION}: [$slot] the sensor refused authentication " +
                "${updated.count} time(s) in a row savedKey=$withSavedKey",
        )
        if (refusalPolicy.decide(updated, nowMs()) != G7AuthRefusalPolicy.Decision.Locked) return false
        failRefusedTooOften(updated.count)
        return true
    }

    /** Stops for good, before the refusal that would lock the sensor. Only the user starts again. */
    private fun failRefusedTooOften(count: Int) {
        fail(
            "${G7AuthRefusalPolicy.MESSAGE_LOCKED}: the sensor refused us $count times in a row, " +
                "stopped before it locks itself; check the code, close other apps that use the sensor, then start it again",
            fatal = false,
        )
    }

    private fun nowMs(): Long = Clock.System.now().toEpochMilliseconds()

    private fun fail(message: String, fatal: Boolean) {
        running = false
        up = false
        try {
            gatt.disconnect()
        } catch (_: Throwable) {
        }
        setWarmup(G7WarmupState(phase = G7WarmupState.Phase.FAILED, message = message))
        onError(message, fatal)
        onSession(false, message)
        G7Log.e("${G7LogMarkers.ERROR}: [$slot] $message fatal=$fatal")
        G7Log.i("${G7LogMarkers.SESSION}: [$slot] down reason=fail")
    }

    /**
     * Publishes [state] and keeps the warm-up deadline sticky: connection phases carry no clock of
     * their own, so without this the UI countdown (and the ongoing notification) went blank on every
     * duty cycle and only came back with the next EGV packet.
     */
    private fun setWarmup(state: G7WarmupState) {
        val published = lifecycleLock.withLock {
            // A stopped / superseded session must not be resurrected by a late callback still queued
            // on the BLE executor: it would republish a stale phase and, worse, bring the sticky
            // deadline back for every later state. [stop] owns the final IDLE state.
            if (cancelled && state.phase != G7WarmupState.Phase.IDLE) return
            val endsAt = G7BleSessionCyclePolicy.warmupDeadlineAfter(warmupEndsAtEpochMs, state)
            warmupEndsAtEpochMs = endsAt
            val stateCode = G7BleSessionCyclePolicy.sensorStateCodeAfter(sensorStateCode, state)
            sensorStateCode = stateCode
            warmup = state.copy(endsAtEpochMs = state.endsAtEpochMs ?: endsAt, sensorStateCode = stateCode)
            warmup
        }
        emitWarmup(published)
    }

    /** Logs and publishes [state] to the watcher — outside [lifecycleLock], callbacks are foreign code. */
    private fun emitWarmup(state: G7WarmupState = warmup) {
        val remaining = G7WarmupClock.resolveRemainingMs(state, Clock.System.now().toEpochMilliseconds())
        G7Log.i(
            "${G7LogMarkers.WARMUP}: [$slot] phase=${state.phase} remainingMs=$remaining " +
                "msg=${state.message} sensorState=${state.sensorStateCode ?: "-"} advSilenceMin=${state.advSilenceMinutes ?: "-"} " +
                "staleMac=${state.staleMacSuspected}",
        )
        onWarmup(state)
    }

    /** Interruptible sleep that exits early when [stop] clears [running]. */
    private fun sleepWhileRunning(delayMs: Long): Boolean {
        if (delayMs <= 0L) return running
        val end = Clock.System.now().toEpochMilliseconds() + delayMs
        while (running && Clock.System.now().toEpochMilliseconds() < end) {
            val slice = (end - Clock.System.now().toEpochMilliseconds()).coerceAtMost(200L).coerceAtLeast(1L)
            if (!g7Sleep(slice)) return false
        }
        return running
    }

    private fun redactAddress(address: String): String {
        if (address.length <= 5) return "***"
        return "***" + address.takeLast(5)
    }

    private enum class CycleOutcome {
        /** The cycle proved the session works (glucose or warm-up Control traffic) before exiting. */
        HealthyCycleThenExited,
        EgvExited,
        RetryableFailure,
        Stopped,
        Fatal,
    }

    companion object {
        /**
         * Cover settle, scan→connect handoff, connectGatt + discovery, KEKS, bond, first EGV.
         * Must be held before those waits: the clock they use freezes under CPU suspend.
         * Juggluco uses an unbounded wake lock for the whole connection; we bound it.
         */
        private const val AUTH_WAKE_LOCK_MS = 600_000L
    }
}
