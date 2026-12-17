package app.aaps.plugins.dexcomg7.driver

import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.concurrent.withLock
import app.aaps.plugins.dexcomg7.driver.gatt.G7GattClient
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorIdentity
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorStore
import app.aaps.plugins.dexcomg7.driver.identity.G7StoredSession
import app.aaps.plugins.dexcomg7.driver.oem.DeviceProfileRegistry
import app.aaps.plugins.dexcomg7.driver.oem.OemDeviceProfile
import app.aaps.plugins.dexcomg7.driver.pairing.G7PairingCertsStore
import app.aaps.plugins.dexcomg7.driver.parse.G7CalibrateRx
import app.aaps.plugins.dexcomg7.driver.parse.G7CalibrationBoundsRx
import app.aaps.plugins.dexcomg7.driver.scan.G7BleScanner
import app.aaps.plugins.dexcomg7.driver.scan.G7BleScannerStub
import app.aaps.plugins.dexcomg7.driver.scan.G7ScanListener
import app.aaps.plugins.dexcomg7.driver.scan.G7ScanResult
import app.aaps.plugins.dexcomg7.driver.session.G7AuthRefusalLedger
import app.aaps.plugins.dexcomg7.driver.session.G7AuthRefusalLedgerInMemory
import app.aaps.plugins.dexcomg7.driver.session.G7AuthRefusalPolicy
import app.aaps.plugins.dexcomg7.driver.session.G7AuthRefusalStore
import app.aaps.plugins.dexcomg7.driver.session.G7AuthRefusals
import app.aaps.plugins.dexcomg7.driver.session.G7BleSession
import app.aaps.plugins.dexcomg7.driver.session.G7BleSessionSkeleton
import app.aaps.plugins.dexcomg7.driver.session.G7BondRepairState
import app.aaps.plugins.dexcomg7.driver.session.G7CalibrationGate
import app.aaps.plugins.dexcomg7.driver.session.G7CalibrationQueue
import app.aaps.plugins.dexcomg7.driver.session.G7ConnectPrep
import app.aaps.plugins.dexcomg7.driver.session.G7MacArbiter
import app.aaps.plugins.dexcomg7.driver.session.G7SessionAuthKeks
import app.aaps.plugins.dexcomg7.driver.session.G7SessionStart
import app.aaps.plugins.dexcomg7.driver.session.G7WakeAlarm
import app.aaps.plugins.dexcomg7.driver.warmup.G7WarmupClock
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch
import kotlin.time.Clock

internal object G7CgmDriverResumePolicy {

    /**
     * True when the stored sensor can be connected again on our own: an address, a valid pairing
     * code, and a key, or a key that was deleted only because this same sensor refused it.
     *
     * After such a refusal the running session pairs again in full with the pairing code. Without
     * the second case, a restart of the app in that state left the phone with no connection at all,
     * for good (field log 26/11/2026: "auto-resume skipped — stored session incomplete" while the
     * watch still read the sensor). The resumed session does the same full pairing.
     *
     * @param refusals the refusals in a row of the stored sensor
     */
    fun canResume(storedSession: G7StoredSession?, refusals: G7AuthRefusals = G7AuthRefusals()): Boolean {
        if (storedSession == null) return false
        val mac = storedSession.lastMac
        if (mac.isNullOrBlank() || !G7SessionStart.isValidPairingCode(storedSession.identity.pin)) return false
        val hasKey = storedSession.sharedKey?.size == SHARED_KEY_SIZE
        val lostKeyToRefusal = refusals.count > 0 && refusals.lastWithSavedKey
        return hasKey || lostKeyToRefusal
    }

    private const val SHARED_KEY_SIZE = 16
}

/**
 * Real driver: LE scan + GATT + KEKS + Control EGV loop.
 *
 * ⚠️ ASYNC IMPACT: scan on binder; connect/auth/EGV on [bleExecutor] (blocks that thread).
 * [disconnect] / [shutdown] call [G7BleSession.stop] directly so GATT disconnect can
 * unblock [G7GattClient.awaitControlNotify]. Watchers may be off main.
 *
 * ## One driver, two platforms
 *
 * This is shared code. It was Android only for as long as it used an Android clock and the JVM's
 * threads and collections, none of which it needed for what it decides: everything the phone
 * really owns is behind [G7Platform] and its four members. Keep it that way - a rule that
 * lands here rather than behind the port is a rule only one of the two phones follows.
 *
 * @param storeNamespace per-slot key-value namespace for the sensor store (null = the original
 *   single-sensor file; "staging" = the pre-soak second sensor). Lets two driver instances run
 *   concurrently without sharing identity / MAC / KEKS key / ingest markers. **A second instance
 *   needs a platform that allows two Bluetooth scans at once**, as Android does.
 * @param displaySlot the sensor slot this driver asks for. [G7DisplaySlot.PHONE] is the phone
 *   and every existing caller. [G7DisplaySlot.WATCH] is the light watch mode of
 *   direct-to-watch on Wear OS: it reads in the sensor's watch slot with its own key, uses the
 *   generic radio profile instead of the phone maker's one, never starts a sensor session and never
 *   calibrates. The phone stays the master of the sensor. Its readings are tagged with this slot, so
 *   the ingest can refuse them, see [G7DisplaySlot.mayFeedLoop].
 */
@OptIn(ExperimentalAtomicApi::class)
class G7CgmDriverReal(
    storeNamespace: String? = null,
    val displaySlot: G7DisplaySlot = G7DisplaySlot.PHONE,
) : G7CgmDriver {

    /** True for the light watch mode, see [displaySlot]. */
    private val watchMode: Boolean get() = displaySlot != G7DisplaySlot.PHONE

    /**
     * Which preferences file this instance's sessions read and write.
     *
     * A `var` and not a constructor `val`: a promotion hands a **live link** from the staging slot
     * over to production, and the link must not be dropped — but from that moment every new session
     * this instance opens has to read and write the production file. See [rebindStore].
     */
    @Volatile
    private var storeNamespace: String? = storeNamespace

    /**
     * `prod` / `staging` — logged on every marker so a dual-sensor trace is attributable.
     *
     * Fixed for the whole life of the instance, even after a promotion, so a bug report stays
     * readable across the swap: a promoted instance is production but still calls itself "staging"
     * in the log.
     */
    private val slot: String = G7LogMarkers.slotOf(storeNamespace)

    /**
     * [G7MacArbiter] owner token for this instance: unique for its whole life, unlike [slot]
     * which the next staging instance reuses. Keying the arbiter on [slot] would let that next
     * pre-soak's claim silently release the promoted instance's claim on the sensor still feeding
     * the loop — see [G7MacArbiter]'s warning.
     */
    private val arbiterOwner: String = "$slot#${nextInstance.incrementAndFetch()}"

    /**
     * Guards [watchers] only, never anything else.
     *
     * This used to be a `CopyOnWriteArrayList`, which has no multiplatform form. The list is read
     * far more often than it is written and it is read while a session thread is running, so
     * [watchersSnapshot] copies it under this lock and the callers walk the copy - which is exactly
     * what iterating a copy-on-write list did. [lifecycleLock] is never taken from inside this one,
     * so the two cannot deadlock against each other.
     */
    private val watchersLock = AapsLock()
    private val watchers = mutableListOf<G7GlucoseWatcher>()
    private val lifecycleLock = AapsLock()

    /** The host this driver is attached to. Null until [attach]. */
    @Volatile
    private var platform: G7Platform? = null
    private var operationGeneration = 0L
    private var resumeQueued = false

    /**
     * A sensor the user started waits for its turn on [bleExecutor]: the session before it needs up to half a minute to
     * end. There is no session in that time, but the driver is not idle.
     */
    @Volatile
    private var connectQueued = false

    /**
     * How the last session failed, until the next start or stop. The session itself is let go at once, and without
     * this the screens would say "idle" and not what the user has to do.
     */
    private var lastFailure: G7WarmupState? = null

    @Volatile
    private var bleExecutor: G7BleExecutor = g7BleExecutor()

    @Volatile
    private var scanner: G7BleScanner = G7BleScannerStub()

    @Volatile
    private var session: G7BleSession? = null

    @Volatile
    private var profile: OemDeviceProfile = DeviceProfileRegistry.GenericFallback

    /** Wakes the watch for the sensor's next cycle. Null on the phone, and on a host without one. */
    @Volatile
    private var wakeAlarm: G7WakeAlarm? = null

    @Volatile
    private var sensorStore: G7SensorStore? = null

    /**
     * The last stale-bond state a session reported, with its sensor address. A session is often
     * replaced (Connect, auto-resume), and a new one would otherwise start at
     * [G7BondRepairState.NONE] and say nothing: the plugin would keep showing BROKEN or
     * REPAIRING after the link is healthy again. The next session on the same sensor starts from
     * this state, and reports it when it starts. See [G7BondRepair].
     */
    @Volatile
    private var lastBondRepair: Pair<String, G7BondRepairState>? = null

    /** The state a new session on [deviceAddress] starts from, see [lastBondRepair]. */
    private fun bondRepairToCarry(deviceAddress: String): G7BondRepairState =
        lastBondRepair?.takeIf { it.first.equals(deviceAddress, ignoreCase = true) }?.second ?: G7BondRepairState.NONE

    /** Last ADV name seen for [connect] target — persisted on auth success. */
    @Volatile
    private var pendingDeviceName: String? = null

    /**
     * When the ADV sighting handed off from the UI for the [connect] target was seen, on the
     * monotonic clock of [g7ElapsedMs] (0 = none). Lets [prepareConnect] skip the blind
     * re-scan when the sensor was just seen.
     */
    @Volatile
    private var pendingAdvSightingElapsedMs: Long = 0L

    /**
     * Fingersticks waiting to be handed to the sensor, for this instance's sessions.
     *
     * One queue per driver instance, so a pre-soak sensor cannot receive the calibration meant for
     * the sensor that feeds the loop. [offerCalibration] refuses outright on a staging slot, and a
     * promoted instance keeps calling itself "staging" in the log but is production from the
     * arbiter's point of view — which is why the check below is on [storeNamespace], read live,
     * rather than on the fixed [slot] label.
     *
     * Every session gets this queue, the pre-soak ones too. That is safe because the refusal in
     * [offerCalibration] keeps a pre-soak queue empty, and it is needed because a promotion keeps
     * the session the instance had as a pre-soak: a session built without the queue would never
     * send anything for the rest of the sensor's life.
     */
    private val calibrationQueue = G7CalibrationQueue()

    /**
     * News about a value that did not reach the sensor: it is waiting, or it was dropped before the
     * write. Null once a value is written. What became of a written value is kept in the slot store
     * ([sentCalibration]), with the sensor it went to.
     */
    @Volatile
    private var unwrittenCalibration: G7CalibrationOutcome? = null

    /**
     * The last value written to the sensor of this slot. Read from the slot store on every call,
     * never kept here: the store ties it to the sensor's MAC, and the start wizard and a promotion
     * change that sensor without telling this instance.
     */
    private fun sentCalibration(): G7SentCalibration? = runCatching { sensorStore?.loadCalibration() }.getOrNull()

    /** Changes the stored value with [change] and returns the result, or null when there is none. */
    private fun updateSentCalibration(change: (G7SentCalibration) -> G7SentCalibration): G7SentCalibration? {
        val next = change(sentCalibration() ?: return null)
        runCatching { sensorStore?.saveCalibration(next) }
        return next
    }

    /** Right before the write: from here on the value counts as sent, whatever happens next. */
    private fun onCalibrationWrite(glucoseMgdl: Int, bloodAtMs: Long, dexTimeSeconds: Int) {
        unwrittenCalibration = null
        runCatching { sensorStore?.saveCalibration(G7SentCalibration.written(glucoseMgdl, bloodAtMs, dexTimeSeconds)) }
    }

    /**
     * Hands out the value whose calibration state should be read again, and counts the try before
     * the answer: a sensor that stays silent is asked [G7SentCalibration.STATE_READS] times at
     * most. Null when the sensor is done, was never working, or the tries are used up.
     */
    private fun takeCalibrationToFollow(): G7SentCalibration? {
        val sent = sentCalibration()?.takeIf { it.wantsStateRead() } ?: return null
        runCatching { sensorStore?.saveCalibration(sent.stateReadStarted()) }
        return sent
    }

    /**
     * Newest reading of this instance's sensor, for the checks run again right before a value is
     * written ([calibrationSendCheck]). Kept across radio windows: a value is written at the start
     * of a window, before that window's own reading. Forgotten when the sensor changes.
     */
    @Volatile
    private var lastReading: G7GlucoseSample? = null

    /**
     * The checks of [G7CalibrationGate] at send time, on this driver's live warm-up phase and
     * last reading: the sensor may have gone back to warm-up, or glucose may change fast now.
     */
    private fun calibrationSendCheck(glucoseMgdl: Int, bloodAtMs: Long, nowMs: Long): G7CalibrationGate.Refusal? =
        G7CalibrationGate.check(glucoseMgdl, bloodAtMs, nowMs, warmupState().phase, lastReading)

    /**
     * Drop the waiting value, if any, because the sensor or its session changed: a new sensor, a
     * new pairing, a restarted session, a promotion, a new identity, a disconnect or a shutdown.
     * A value confirmed for one sensor must never be written to the next one. Nothing was written,
     * so it is reported as [G7CalibrationOutcome.NotSent] and the user may enter it again.
     */
    private fun dropPendingCalibration(why: String) {
        if (calibrationQueue.take() == null) return
        unwrittenCalibration = G7CalibrationOutcome.NotSent(G7CalibrationOutcome.NotSent.Reason.SENSOR_CHANGED)
        G7Log.w("${G7LogMarkers.SESSION}: [$slot] calibration dropped before the write — $why")
    }

    /** A waiting value failed the checks at send time and was dropped before any write. */
    private fun onCalibrationNotSent(reason: G7CalibrationOutcome.NotSent.Reason) {
        unwrittenCalibration = G7CalibrationOutcome.NotSent(reason)
        G7Log.i("${G7LogMarkers.SESSION}: [$slot] calibration outcome = $unwrittenCalibration")
    }

    override fun offerCalibration(glucoseMgdl: Int, bloodAtMs: Long): Boolean {
        if (watchMode) {
            G7Log.w("${G7LogMarkers.SESSION}: [$slot] calibration refused — the watch never calibrates")
            return false
        }
        if (storeNamespace != null) {
            G7Log.w(
                "${G7LogMarkers.SESSION}: [$slot] calibration refused — a pre-soak sensor is never calibrated",
            )
            return false
        }
        // A session that exists but is not "up" is only between two radio windows: a G7 / ONE+
        // connects for a few seconds every 5 minutes. The value waits in the queue and is sent at
        // the next connection, or dropped there when it is older than one hour. Asking for `isUp()`
        // here refused almost every fingerstick.
        if (session == null) {
            G7Log.w("${G7LogMarkers.SESSION}: [$slot] calibration refused — no session")
            return false
        }
        val accepted = calibrationQueue.offer(glucoseMgdl, bloodAtMs, Clock.System.now().toEpochMilliseconds())
        G7Log.i(
            "${G7LogMarkers.SESSION}: [$slot] calibration queued=$accepted glucose=$glucoseMgdl",
        )
        if (accepted) unwrittenCalibration = G7CalibrationOutcome.Pending
        return accepted
    }

    override fun lastCalibrationOutcome(): G7CalibrationOutcome? = unwrittenCalibration ?: sentCalibration()?.outcome

    override fun lastSentCalibration(): G7SentCalibration? = sentCalibration()

    /**
     * What the sensor answered to the calibration itself, see [G7SentCalibration.outcomeOf].
     * The calibration state read just after can still settle an answer that was lost.
     */
    private fun onCalibrationAnswered(reply: G7CalibrateRx?) {
        val sent = updateSentCalibration { it.answered(reply) }
        G7Log.i(
            "${G7LogMarkers.SESSION}: [$slot] calibration outcome = " +
                "${sent?.outcome ?: G7SentCalibration.outcomeOf(reply)}",
        )
    }

    /**
     * The sensor's calibration state, read right after a calibration was sent, and again in the
     * next connections while the sensor says it is still working the value in.
     *
     * See [G7SentCalibration.withState]. The value is never sent again, whatever comes back.
     */
    private fun onCalibrationState(state: G7CalibrationBoundsRx, matchesSent: Boolean) {
        val sent = updateSentCalibration { it.withState(state.processing, matchesSent) }
        G7Log.i(
            "${G7LogMarkers.SESSION}: [$slot] calibration state matchesSent=$matchesSent " +
                "processing=${state.processing} readsLeft=${sent?.stateReadsLeft} outcome=${sent?.outcome}",
        )
    }

    override fun calibrationPending(): Boolean = calibrationQueue.peek() != null

    override fun attach(platform: G7Platform) {
        this.platform = platform
        val store = storeFor(platform, storeNamespace)
        sensorStore = store
        refusalLedger = G7AuthRefusalStore(platform.sensorPrefs(G7AuthRefusalStore.PREFS_FILE))
        scanner = platform.scanner(hint = store.load(), slot = slot)
        // The OEM profiles are tuned for phones. A watch takes the generic one, with a longer autoConnect.
        profile = if (watchMode) DeviceProfileRegistry.Watch else DeviceProfileRegistry.resolve()
        // One alarm for the life of the driver, not one per session: each holds a receiver.
        wakeAlarm = if (watchMode) platform.wakeAlarm(slot) else null
    }

    private fun storeFor(platform: G7Platform, namespace: String?): G7SensorStore =
        G7SensorStore(platform.sensorPrefs(G7SensorStore.prefsFileName(namespace)))

    fun sensorStore(): G7SensorStore? = sensorStore

    /**
     * Points this instance at another slot's preferences file, without dropping a running link.
     *
     * Used once, by a promotion. The running Control/EGV loop must follow the new file at once: it
     * reconnects itself every few minutes and never ends before an app restart, and the promotion
     * clears the staging file right after this call. So the session reads `sensorStore` on every
     * call instead of keeping it in a local (see `createSession`).
     */
    fun rebindStore(namespace: String?) {
        // A promotion: from here on this instance feeds the loop. Start with an empty queue.
        dropPendingCalibration("promotion")
        lastReading = null
        storeNamespace = namespace
        platform?.let { sensorStore = storeFor(it, namespace) }
    }

    fun saveIdentity(identity: G7SensorIdentity) {
        // Only the start wizard calls this, right before a new connect: a new sensor or a new code.
        dropPendingCalibration("new sensor identity")
        lastReading = null
        sensorStore?.saveIdentity(identity)
        scanner.updateSessionHint(sensorStore?.load())
    }

    /**
     * KEKS key of the slot this instance owns **right now**, for the running session's short auth.
     *
     * Read through the live field, never through a captured store: a promotion rebinds this instance
     * under its own running link (see [rebindStore]).
     */
    fun savedSharedKey(): ByteArray? = sensorStore?.load()?.sharedKey

    /** Warm-up length the sensor of this slot reported (0x52), or the default while it is unknown. */
    private fun sensorWarmupMs(): Long =
        runCatching { sensorStore?.loadSensorInfo()?.warmupMs }.getOrNull()?.takeIf { it > 0L }
            ?: G7WarmupClock.DEFAULT_WARMUP_MS

    /**
     * Let go of a session that has ended on its own, so the reconnect watchdog can start a new one.
     *
     * `startWithPairingCode` blocks for the whole life of the link and returns when the link is
     * over. That includes the terminal `G7BleSession.fail` path (for example after
     * `G7_RECONNECT_EXHAUSTED` or a bad PIN), which sets its own `running` flag to false and
     * **returns normally instead of throwing**. Before this, nothing then cleared [session] and
     * [resumeQueued], so the driver stayed "busy" for ever with a link that was down:
     * `isSessionUp()` said false, while every wake-up of the plugin's reconnect watchdog got the
     * answer "auto-resume already active". The only ways out were an app restart or a manual
     * Connect, and no glucose came in until then.
     *
     * Guarded on both the operation generation and the session identity: a newer connect may have
     * replaced this one while its thread was ending, and the old session must not release the newer
     * one.
     */
    private fun releaseSessionIfCurrent(generation: Long, ended: G7BleSession, failure: G7WarmupState? = null) {
        lifecycleLock.withLock {
            if (generation != operationGeneration || session !== ended) return
            lastFailure = failure ?: ended.warmupState().takeIf { it.phase == G7WarmupState.Phase.FAILED }
            session = null
            resumeQueued = false
        }
        G7Log.i(
            "${G7LogMarkers.SESSION}: [$slot] session released — the watchdog may start a new one",
        )
    }

    /** Persist the MAC / KEKS key of a successful auth into the slot this instance owns right now. */
    fun onAuthSucceeded(address: String, key: ByteArray) {
        val store = sensorStore
        store?.saveLastMac(address)
        store?.saveSharedKey(key)
        pendingDeviceName?.let { store?.saveLastDeviceName(it) }
        scanner.updateSessionHint(store?.load())
    }

    /** Forget the stored KEKS key of the slot this instance owns right now (auth refused it). */
    fun onAuthInvalidated() {
        val store = sensorStore
        store?.clearSharedKey()
        scanner.updateSessionHint(store?.load())
    }

    private val refusalPolicy = G7AuthRefusalPolicy()

    /** The refusals of each sensor, one file for both slots. See [G7AuthRefusalStore]. */
    private var refusalLedger: G7AuthRefusalLedger = G7AuthRefusalLedgerInMemory()

    /** True when the stored sensor refused us so often that only the user may start it again. */
    private fun refusedTooOften(address: String): Boolean =
        refusalPolicy.decide(refusalLedger.load(address), Clock.System.now().toEpochMilliseconds()) ==
            G7AuthRefusalPolicy.Decision.Locked

    override fun addWatcher(watcher: G7GlucoseWatcher) {
        watchersLock.withLock {
            if (!watchers.contains(watcher)) watchers.add(watcher)
        }
    }

    override fun removeWatcher(watcher: G7GlucoseWatcher) {
        watchersLock.withLock { watchers.remove(watcher) }
    }

    /**
     * The watchers as they are right now, for a caller that is about to walk them.
     *
     * A copy, so a watcher that adds or removes one while it is being told something cannot change
     * the list under the walk. That is what iterating a copy-on-write list gave before.
     */
    private fun watchersSnapshot(): List<G7GlucoseWatcher> =
        watchersLock.withLock { watchers.toList() }

    override fun startScan(listener: G7ScanListener) {
        G7Log.i("${G7LogMarkers.SCAN}: [$slot] start")
        scanner.startScan(listener)
    }

    override fun stopScan() {
        G7Log.i("${G7LogMarkers.SCAN}: [$slot] stop")
        scanner.stopScan()
    }

    override fun connect(deviceAddress: String, pairingCode: String) {
        G7Log.i(
            "${G7LogMarkers.SESSION}: [$slot] connect requested (Real GATT+KEKS+EGV)",
        )
        // The transmitter has one owner — see G7MacArbiter. Refused means the other slot is on
        // this sensor, and opening a second session would corrupt both KEKS handshakes. Nothing is
        // written to the store on a refusal: the slot must stay exactly as it was.
        if (!G7MacArbiter.claim(deviceAddress, arbiterOwner)) {
            watchersSnapshot().forEach {
                it.onError("G7_SESSION: sensor already in use by the other slot", false)
            }
            return
        }
        scanner.stopScan()
        // Stop any in-flight reconnect loop (may still be targeting a previous MAC).
        // The three values come back as one result: `withLock` declares no callsInPlace contract,
        // so a `val` cannot be assigned inside the block.
        val (previousSession, generation, executor) = lifecycleLock.withLock {
            operationGeneration++
            val newGeneration = operationGeneration
            val previous = session
            session = null
            resumeQueued = false
            connectQueued = true
            lastFailure = null
            Triple(previous, newGeneration, bleExecutor)
        }
        previousSession?.stop("superseded")
        // A new pairing is a new sensor, or a new session on it.
        dropPendingCalibration("new pairing")
        lastReading = null
        // The user pressed Connect: a corrected code need not wait for the pause. See G7AuthRefusalPolicy.
        refusalLedger.save(deviceAddress, refusalPolicy.afterUserStart(refusalLedger.load(deviceAddress), pairingCode))
        sensorStore?.saveIdentity(
            G7SensorIdentity(
                pin = pairingCode,
                serial = sensorStore?.load()?.identity?.serial,
                gtin = sensorStore?.load()?.identity?.gtin,
                rawGs1 = sensorStore?.load()?.identity?.rawGs1,
            ),
        )
        sensorStore?.saveLastMac(deviceAddress)
        // Fresh (re)pairing from the UI: drop any stale KEKS shared key so attempt 0 runs full
        // J-PAKE instead of a short-auth that the transmitter rejects (field: stale preload →
        // auth=2 → a wasted connect cycle + FAILED). A successful auth re-persists a new key, so
        // silent reconnects inside the session loop still short-auth.
        sensorStore?.clearSharedKey()
        scanner.updateSessionHint(sensorStore?.load())
        try {
            lifecycleLock.withLock {
                if (generation != operationGeneration || executor !== bleExecutor) return
                executor.execute {
                    val created = lifecycleLock.withLock {
                        if (generation != operationGeneration) return@execute
                        connectQueued = false
                        createSession(
                            deviceAddress = deviceAddress,
                            requestNewSensorStart = true,
                            generation = generation,
                        ).also { session = it }
                    }
                    var failure: G7WarmupState? = null
                    try {
                        created.startWithPairingCode(deviceAddress, pairingCode)
                    } catch (t: Throwable) {
                        G7Log.e("${G7LogMarkers.ERROR}: [$slot] ${t.message}", t)
                        val failed = G7WarmupState(phase = G7WarmupState.Phase.FAILED, message = t.message)
                        failure = failed
                        watchersSnapshot().forEach {
                            it.onError(t.message ?: "G7_CONNECT_FAILED", fatal = false)
                            it.onWarmup(failed)
                        }
                    } finally {
                        releaseSessionIfCurrent(generation, created, failure)
                    }
                }
            }
        } catch (t: Throwable) {
            lifecycleLock.withLock {
                if (generation == operationGeneration) connectQueued = false
            }
            G7Log.e(
                "${G7LogMarkers.ERROR}: [$slot] connect queue ${t.message}",
                t,
            )
        }
    }

    /**
     * Restores an authenticated sensor after process/plugin recreation without clearing its KEKS
     * key and without allowing SessionStart.
     *
     * ⚠️ ASYNC IMPACT: queues at most one resume on [bleExecutor]. The resumed session itself owns
     * persistent ADV waiting and all later reconnects.
     */
    override fun resumeStoredSession(): Boolean {
        val stored = sensorStore?.load()
        val refusals = stored?.lastMac?.let { refusalLedger.load(it) } ?: G7AuthRefusals()
        if (!G7CgmDriverResumePolicy.canResume(stored, refusals)) {
            G7Log.i(
                "${G7LogMarkers.SESSION}: [$slot] auto-resume skipped — stored session incomplete",
            )
            return false
        }
        val deviceAddress = stored?.lastMac ?: return false
        // Never on our own after the sensor refused us too often: the next refusal could lock it.
        if (refusedTooOften(deviceAddress)) {
            G7Log.w(
                "${G7LogMarkers.SESSION}: [$slot] auto-resume skipped — the sensor refused us " +
                    "${refusals.count} times in a row; the user has to start it again",
            )
            return false
        }
        // The path that reproduced the collision on every plugin start for an install whose two
        // stores already held the same MAC. Claim before queueing anything.
        if (!G7MacArbiter.claim(deviceAddress, arbiterOwner)) {
            G7Log.w(
                "${G7LogMarkers.SESSION}: [$slot] auto-resume skipped — the other slot owns this sensor",
            )
            return false
        }
        val pairingCode = stored.identity.pin
        // One result from the lock, see connect(): `withLock` declares no callsInPlace contract.
        val (generation, executor) = lifecycleLock.withLock {
            // A queued connect is the sensor the user has just started: a resume must not take its place.
            if (resumeQueued || connectQueued || session != null) {
                G7Log.i(
                    "${G7LogMarkers.SESSION}: [$slot] auto-resume already active",
                )
                return false
            }
            resumeQueued = true
            lastFailure = null
            operationGeneration++
            val queuedGeneration = operationGeneration
            val queuedExecutor = bleExecutor
            // A stored device name is identity metadata, not a fresh UI ADV selection.
            pendingDeviceName = null
            pendingAdvSightingElapsedMs = 0L
            scanner.updateSessionHint(stored)
            queuedGeneration to queuedExecutor
        }
        // A restarted session: a value confirmed for the session that ended does not carry over.
        dropPendingCalibration("session restart")
        G7Log.i(
            "${G7LogMarkers.SESSION}: [$slot] auto-resume queued mac=***${deviceAddress.takeLast(5)} " +
                "savedKey=${stored.sharedKey != null} newStart=false",
        )
        try {
            lifecycleLock.withLock {
                if (generation != operationGeneration || executor !== bleExecutor) return false
                executor.execute {
                    val created = lifecycleLock.withLock {
                        if (generation != operationGeneration) return@execute
                        createSession(
                            deviceAddress = deviceAddress,
                            requestNewSensorStart = false,
                            generation = generation,
                        ).also { session = it }
                    }
                    try {
                        created.startWithPairingCode(deviceAddress, pairingCode)
                    } catch (t: Throwable) {
                        G7Log.e(
                            "${G7LogMarkers.ERROR}: [$slot] auto-resume ${t.message}",
                            t,
                        )
                        watchersSnapshot().forEach {
                            it.onError(t.message ?: "G7_AUTO_RESUME_FAILED", fatal = false)
                        }
                    } finally {
                        releaseSessionIfCurrent(generation, created)
                    }
                }
            }
        } catch (t: Throwable) {
            lifecycleLock.withLock {
                if (generation == operationGeneration) {
                    resumeQueued = false
                }
            }
            G7Log.e(
                "${G7LogMarkers.ERROR}: [$slot] auto-resume queue ${t.message}",
                t,
            )
            return false
        }
        return true
    }

    /**
     * UI entry point: hands off the freshest ADV [sighting] (name + `seenElapsedMs`) so
     * [prepareConnect] can connect in-window without a blind re-scan.
     */
    fun connect(
        deviceAddress: String,
        pairingCode: String,
        sighting: G7ScanResult?,
    ) {
        val name = sighting?.name
        pendingDeviceName = name
        pendingAdvSightingElapsedMs = sighting?.seenElapsedMs ?: 0L
        if (!name.isNullOrBlank()) {
            sensorStore?.saveLastDeviceName(name)
        }
        connect(deviceAddress, pairingCode)
    }

    override fun disconnect() {
        // Must not queue behind a blocking Control/EGV loop on bleExecutor.
        val previousSession = lifecycleLock.withLock {
            operationGeneration++
            resumeQueued = false
            connectQueued = false
            lastFailure = null
            session.also { session = null }
        }
        previousSession?.stop("disconnect")
        dropPendingCalibration("disconnect")
        G7MacArbiter.release(arbiterOwner)
    }

    override fun shutdown() {
        try {
            scanner.stopScan()
        } catch (_: Throwable) {
        }
        // One result from the lock, see connect(): `withLock` declares no callsInPlace contract.
        val (previousSession, previousExecutor) = lifecycleLock.withLock {
            operationGeneration++
            resumeQueued = false
            connectQueued = false
            lastFailure = null
            val previous = session
            session = null
            val oldExecutor = bleExecutor
            bleExecutor = g7BleExecutor()
            previous to oldExecutor
        }
        try {
            previousSession?.stop("shutdown")
        } catch (_: Throwable) {
        }
        dropPendingCalibration("shutdown")
        watchersLock.withLock { watchers.clear() }
        previousExecutor.shutdownNow()
        G7MacArbiter.release(arbiterOwner)
        G7Log.i("${G7LogMarkers.SESSION}: [$slot] shutdown")
    }

    /**
     * With no session, a sensor that refused us too often still says so, also after a restart:
     * otherwise the screens would show "idle" and the user would not know why nothing comes in.
     */
    override fun warmupState(): G7WarmupState {
        session?.let { return it.warmupState() }
        if (connectQueued) return G7WarmupState(phase = G7WarmupState.Phase.CONNECTING)
        lifecycleLock.withLock { lastFailure }?.let { return it }
        // A status read must never throw: a store that cannot be read only hides the refusal note.
        val locked = try {
            sensorStore?.load()?.lastMac?.let { refusedTooOften(it) } == true
        } catch (_: Throwable) {
            false
        }
        if (locked) {
            return G7WarmupState(
                phase = G7WarmupState.Phase.FAILED,
                message = G7AuthRefusalPolicy.MESSAGE_LOCKED,
            )
        }
        return G7WarmupState(phase = G7WarmupState.Phase.IDLE)
    }

    override fun isSessionUp(): Boolean = session?.isUp() == true

    override fun bondRepairState(): G7BondRepairState = session?.bondRepairState() ?: G7BondRepairState.NONE

    override fun requestBondRepair() {
        session?.requestBondRepair()
    }

    private fun createSession(
        deviceAddress: String,
        requestNewSensorStart: Boolean,
        generation: Long,
    ): G7BleSession {
        val host = platform ?: error("G7_SESSION: attach required")
        val gatt = host.gattClient(profile)
        val certsStore = G7PairingCertsStore(host.sensorPrefs(G7PairingCertsStore.PREFS_FILE))
        val auth = G7SessionAuthKeks(gatt, displaySlot = displaySlot, pairingCerts = { certsStore.load() })
        val created = G7BleSessionSkeleton(
            gatt = gatt,
            auth = auth,
            profile = profile,
            onWarmup = { state ->
                ifCurrentOperation(generation) {
                    watchersSnapshot().forEach { it.onWarmup(state) }
                }
            },
            onSession = { up, reason ->
                ifCurrentOperation(generation) {
                    watchersSnapshot().forEach { it.onSession(up, reason) }
                }
            },
            onError = { message, fatal ->
                ifCurrentOperation(generation) {
                    watchersSnapshot().forEach { it.onError(message, fatal) }
                }
            },
            onGlucose = { sample ->
                ifCurrentOperation(generation) {
                    if (sample.timestampMs > (lastReading?.timestampMs ?: Long.MIN_VALUE)) lastReading = sample
                    val tagged = sample.copy(displaySlot = displaySlot)
                    watchersSnapshot().forEach { it.onGlucose(tagged) }
                }
            },
            // Auto-resume always passes false; only an explicit new-sensor connect may start. The
            // watch never starts a sensor: the phone is the master of the sensor's session.
            requestNewSensorStart = requestNewSensorStart && !watchMode,
            beforeConnect = { address, attempt, scanMs -> prepareConnect(address, attempt, scanMs) },
            // Read `sensorStore` on every call, never through a captured local: a promotion calls
            // [rebindStore] under a LIVE link, and that link then runs for the rest of the session.
            // A captured store would keep reading the cleared staging file (no PIN -> load() null ->
            // a full re-pair on every reconnect) and would write the new key back into it.
            savedSharedKeyProvider = { savedSharedKey() },
            onAuthSuccess = { address, key ->
                ifCurrentOperation(generation) {
                    onAuthSucceeded(address, key)
                }
            },
            onAuthInvalidate = {
                ifCurrentOperation(generation) {
                    onAuthInvalidated()
                    G7Log.i(
                        "${G7LogMarkers.SESSION}: [$slot] cleared persisted KEKS shared key",
                    )
                }
            },
            cpuLease = host.cpuLease(slot),
            slot = slot,
            // Always passed, see [calibrationQueue]: the pre-soak refusal lives in offerCalibration.
            calibrationQueue = calibrationQueue,
            onCalibrationResult = { reply -> onCalibrationAnswered(reply) },
            onCalibrationState = { state, matchesSent -> onCalibrationState(state, matchesSent) },
            calibrationSendCheck = { glucoseMgdl, bloodAtMs, nowMs -> calibrationSendCheck(glucoseMgdl, bloodAtMs, nowMs) },
            onCalibrationNotSent = { reason -> onCalibrationNotSent(reason) },
            onCalibrationWrite = { glucoseMgdl, bloodAtMs, dexTimeSeconds -> onCalibrationWrite(glucoseMgdl, bloodAtMs, dexTimeSeconds) },
            takeCalibrationToFollow = { takeCalibrationToFollow() },
            refusalLedger = refusalLedger,
            refusalPolicy = refusalPolicy,
            // Read `sensorStore` on every call, like savedSharedKeyProvider: a promotion rebinds it.
            // The watch only reads the sensor; the phone asks.
            askSensorInfo = { !watchMode && runCatching { sensorStore?.shouldAskSensorInfo() == true }.getOrDefault(false) },
            onSensorInfoAsked = { runCatching { sensorStore?.noteSensorInfoAsked() } },
            onSensorInfo = { info ->
                ifCurrentOperation(generation) {
                    runCatching { sensorStore?.saveSensorInfo(info) }
                }
            },
            onLongWarmup = { info ->
                ifCurrentOperation(generation) {
                    runCatching {
                        val store = sensorStore ?: return@runCatching
                        if (store.loadSensorInfo() != null) return@runCatching
                        store.saveSensorInfo(info)
                        G7Log.i("${G7LogMarkers.SESSION}: long warm-up, kept as a 15-day sensor sessionLength=${info.sessionLengthSeconds}s")
                    }
                }
            },
            warmupMs = { sensorWarmupMs() },
            // A phone scans for the sensor between two readings. A watch has no battery for that.
            standingConnectWait = watchMode,
            // And it wakes for the sensor's next cycle, so it can connect the fast way in time.
            wakeAlarm = wakeAlarm,
            initialBondRepair = bondRepairToCarry(deviceAddress),
            onBondRepair = { state ->
                ifCurrentOperation(generation) {
                    lastBondRepair = deviceAddress to state
                    watchersSnapshot().forEach { it.onBondRepair(state) }
                }
            },
        )
        return created
    }

    private fun ifCurrentOperation(generation: Long, action: () -> Unit) {
        lifecycleLock.withLock {
            if (generation == operationGeneration) {
                action()
            }
        }
    }

    /**
     * Ob1 / Samsung recovery before the GATT `connect`, returning [G7ConnectPrep]
     * (whether a **fresh ADV** is in hand → session does a fast direct connect).
     *
     * 1. **Handoff fast-path:** if the UI (or a prior in-window rescan) saw this MAC within
     *    [ADV_HANDOFF_FRESH_MS], connect immediately — no blind re-scan. This is what removes the
     *    ~8 s wasted scan + the ~48 s autoConnect park seen in the field log.
     * 2. Otherwise LE-scan via [G7BleScanner.awaitTarget] (private ScanCallback so UI
     *    [stopScan] cannot cancel it). A hit → fresh; a miss with
     *    [OemDeviceProfile.requireAdvBeforeConnect] on attempt 0 (and no UI selection) → defer.
     *
     * ⚠️ ASYNC IMPACT: blocks bleExecutor; binder delivers ADV into awaitTarget.
     */
    private fun prepareConnect(
        deviceAddress: String,
        attempt: Int,
        /** Overrides [app.aaps.plugins.dexcomg7.driver.oem.OemDeviceProfile.preConnectScanMs]; null keeps the profile value. */
        scanMsOverride: Long? = null,
    ): G7ConnectPrep {
        val target = deviceAddress.uppercase()
        val sightingAgeMs =
            if (pendingAdvSightingElapsedMs > 0L) {
                g7ElapsedMs() - pendingAdvSightingElapsedMs
            } else {
                Long.MAX_VALUE
            }
        if (sightingAgeMs in 0..ADV_HANDOFF_FRESH_MS) {
            G7Log.i(
                "${G7LogMarkers.SCAN}: [$slot] pre-connect handoff — fresh ADV ${sightingAgeMs}ms old, " +
                    "skip rescan (attempt=$attempt mac=***${target.takeLast(5)})",
            )
            return G7ConnectPrep(advFresh = true)
        }

        // A long window costs the same single scan registration as a short one but hears the ADV the
        // moment it arrives, so the persistent wait overrides the profile value here.
        val scanMs = scanMsOverride ?: profile.preConnectScanMs
        if (scanMs <= 0L) return G7ConnectPrep(advFresh = false)
        // UI Connect just selected this ADV → don't hard-fail if re-scan misses briefly.
        //
        // A name alone is not enough. The start wizard may pre-select a sensor it has only ever read
        // from the store, and that entry carries the stored ADV name with no sighting behind it. Such
        // an entry used to claim "the UI just selected this", which switched off
        // [OemDeviceProfile.requireAdvBeforeConnect] — the one guard that stops a blind connect. The
        // timestamp is what separates a real sighting from a remembered name.
        val uiJustSelected = !pendingDeviceName.isNullOrBlank() && pendingAdvSightingElapsedMs > 0L
        val hardRequireAdv =
            profile.requireAdvBeforeConnect && attempt == 0 && !uiJustSelected
        G7Log.i(
            "${G7LogMarkers.SCAN}: [$slot] pre-connect awaitTarget ${scanMs}ms attempt=$attempt " +
                "requireAdv=${profile.requireAdvBeforeConnect} hardRequire=$hardRequireAdv " +
                "uiJustSelected=$uiJustSelected",
        )
        try {
            val wait = scanner.awaitTarget(target, scanMs)
            val hit = wait.target
            if (hit != null) {
                G7Log.i(
                    "${G7LogMarkers.SCAN}: [$slot] pre-connect ADV name=${hit.name} " +
                        "rssi=${hit.rssi} mac=***${target.takeLast(5)}",
                )
                if (!hit.name.isNullOrBlank()) pendingDeviceName = hit.name
                return G7ConnectPrep(advFresh = true)
            }
            // Our MAC stayed silent. Any OTHER ONE+ heard in the same window is the signature of a
            // stale stored MAC (sensor replaced, or started into the other slot) — the session turns
            // this into a user-visible error once the silence is long enough to be conclusive.
            val foreign = wait.strongestForeign()?.let { other ->
                "name=${other.name ?: "?"} rssi=${other.rssi} mac=***${other.address.takeLast(5)}"
            }
            if (hardRequireAdv) {
                throw IllegalStateException(
                    "G7_SCAN: ADV not seen in ${scanMs}ms — defer connect (keep screen on, sensor close)",
                )
            }
            G7Log.w(
                "${G7LogMarkers.SCAN}: [$slot] pre-connect ADV not seen in ${scanMs}ms " +
                    "(attempt=$attempt known MAC uiJustSelected=$uiJustSelected foreign=${foreign ?: "-"})",
            )
            return G7ConnectPrep(advFresh = false, foreignAdv = foreign)
        } catch (t: IllegalStateException) {
            throw t
        } catch (t: Throwable) {
            G7Log.w("${G7LogMarkers.SCAN}: [$slot] pre-connect ${t.message}")
            if (hardRequireAdv) {
                throw IllegalStateException(
                    "G7_SCAN: pre-connect failed — ${t.message}",
                    t,
                )
            }
            return G7ConnectPrep(advFresh = false)
        }
    }

    private companion object {
        /**
         * Max age of a handed-off ADV sighting still treated as "fresh" (skip rescan, direct
         * connect). G7/ONE+ advertises in short windows, so a sighting older than this may already
         * be quiet and a direct connect would miss the window.
         */
        const val ADV_HANDOFF_FRESH_MS = 6_000L

        /** Process-wide counter so every instance's [arbiterOwner] is unique — see its doc comment. */
        val nextInstance = AtomicInt(0)
    }
}
