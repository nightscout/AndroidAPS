package app.aaps.plugins.source.sibionics

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.TrendArrow
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * Sibionics protocol driver.
 *
 * Ported from JugglucoNG's `SibionicsBleManager`: phases, auth key rotation, activation, time sync,
 * data requests, packet parsing and the exact-core algorithm pipeline are the same. The Android
 * GATT plumbing lives in [SibionicsGattClient]; Juggluco-specific storage (`Natives`, HistorySync,
 * UiRefreshBus, managed-sensor framework) is replaced by [Listener] callbacks. Values are emitted
 * in mg/dL already — the single mmol/L→mg/dL conversion stays inside the P1 algorithm layer.
 */
internal class SibionicsBleManager(
    private val record: SibionicsRegistry.SensorRecord,
    private val registry: SibionicsRegistry,
    private val transport: SibionicsGattClient,
    private val listener: Listener,
    private val filesDir: File,
    private val anchorSource: SibionicsCalibrationAnchorSource = SibionicsCalibrationAnchorSource.None,
    post: ((Runnable) -> Unit)? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    interface Listener {
        fun onReadings(readings: List<EmittedReading>)

        /**
         * Same as [onReadings], but [onCommitted] runs only after the readings are durably stored.
         * The driver uses it to move the restart checkpoint and emission floor behind the insert;
         * a storage failure must leave both behind so the next manager re-serves the minutes.
         */
        fun onReadings(readings: List<EmittedReading>, onCommitted: () -> Unit) {
            onReadings(readings)
            onCommitted()
        }

        fun onStatus(status: String)
        fun onBattery(percent: Int?)
        fun onError(message: String)
        fun onDisconnected()

        /** The sensor is inside the reset window; [nowMs] is when the policy fired. */
        fun onResetReminder(dueAtMs: Long, hardDeadlineMs: Long, nowMs: Long) = Unit

        /** The sensor passed its expected lifetime. */
        fun onSensorExpired() = Unit

        /** A reset command reached the transmitter. */
        fun onResetSent() = Unit

        /** The driver established the start of a sensor session (first minute of the index). */
        fun onSessionStart(startMs: Long) = Unit
    }

    data class EmittedReading(
        val sampleMs: Long,
        val glucoseMgdl: Float,
        val rawMgdl: Float,
        val temperatureC: Float,
        val impedance: Float,
        val index: Int,
        val live: Boolean,
        val uncertainty: GlucoseUncertainty? = null,
        val trendArrow: TrendArrow = TrendArrow.NONE,
        val noise: Double? = null,
        val noiseSigma: Double? = null,
    )

    private enum class Phase { IDLE, HANDSHAKE, AUTHENTICATING, ACTIVATING, REQUESTING_DATA, STREAMING }

    private val worker: HandlerThread? = if (post == null) HandlerThread("sibionics-ble").apply { start() } else null
    private val handler = Handler(worker?.looper ?: Looper.getMainLooper())

    /** Runs driver work on the worker thread; the injected [post] keeps this synchronous in tests. */
    private val marshal: (Runnable) -> Unit = post ?: { handler.post(it); Unit }
    private val dispatcher = SibionicsNotificationDispatcher(marshal) { handlePacket(it) }
    private var algorithm = SibionicsAlgorithmContext(record.sensorId)
    private val noiseEstimator = SibionicsNoiseEstimator()
    private val journal = SibionicsSampleJournal(
        File(filesDir, "sibionics-managed/${SibionicsJournalPath.directoryFor(record.sensorId)}/source-samples-v1.bin"),
    )

    @Volatile
    private var phase = Phase.IDLE
    @Volatile
    private var protocolMode = record.variant.let { registry.loadProtocolMode(record.sensorId) }
        .let { SibionicsConstants.initialProtocolMode(record.variant, it) }
    @Volatile
    private var keyGroupIndex = 0
    @Volatile
    private var lastIndex = registry.loadLastIndex(record.sensorId)
    @Volatile
    private var startTimeMs = registry.loadStartTimeMs(record.sensorId)
    @Volatile
    private var lastSeenMs = 0L

    /**
     * Anchors apply a linear correction over the whole session, so they are only safe once the
     * session start is known. Before that the DB query would start at epoch zero and pull in
     * every fingerstick ever recorded. Once known, the result is reused for [ANCHOR_CACHE_TTL_MS]
     * instead of querying the database per sample.
     */
    private var anchorCacheStartMs = Long.MIN_VALUE
    private var anchorCacheAtMs = 0L
    private var anchorCache: List<SibionicsCalibrationAnchor> = emptyList()
    @Volatile
    private var stopped = false

    /** Consecutive reconnect failures; reset as soon as the sensor delivers a page again. */
    private val reconnectAttempts = AtomicInteger()

    private var latestGlucoseMgdl = Float.NaN
    private var latestRateMgdlPerMin = Float.NaN
    private var latestReadingTimeMs = 0L

    private val autoResetDays = SibionicsResetPolicy.normalizedDays(
        record.variant,
        registry.loadAutoResetDays(record.sensorId),
        registry.hasAutoResetSetting(record.sensorId),
    )

    @Volatile
    private var autoResetNotBeforeMs = registry.loadAutoResetNotBeforeMs(record.sensorId)

    @Volatile
    private var pendingResetCommand = registry.isResetRequested(record.sensorId)

    @Volatile
    private var autoResetScheduled = false

    /** A reset was written; wait for the sensor to restart, or force a reconnect if it does not. */
    private var resetAwaitingDisconnect = false

    /** A restarted session's page was set aside; drop the rest of the old link until reconnect. */
    @Volatile
    private var restartDownloadPending = false

    /**
     * Samples recorded before this instant are model and journal input, but they are never
     * emitted to AAPS: enabling the source mid-session must not backfill the graph with history.
     * After a clean stop the floor restarts at "now", so the minutes the sensor recorded while the
     * source was off are not inserted. A crash leaves no clean-stop marker: the floor then starts
     * at the last committed batch, so the readings the app missed while dead are still emitted.
     */
    private var emissionFloorMs: Long = if (registry.consumeCleanStop(record.sensorId)) {
        clock()
    } else {
        registry.loadEmissionFloorMs(record.sensorId).coerceAtMost(clock()).takeIf { it > 0L } ?: clock()
    }

    /** First index below the cursor the source journal is missing, or -1 when it is whole. */
    @Volatile
    private var journalBackfillFromIndex = -1
    @Volatile
    private var journalBackfillTurn = false
    private var connectionRequestedBackfillPage = false

    /** Consecutive connections on which the sensor served a page ahead of the requested index. */
    private var unrequestedPageConnections = 0
    private var unrequestedPageSeenThisConnection = false
    private var unrequestedPageCountedThisConnection = false
    private var unrequestedPageFirstIndex = -1

    /** A data-request was written on this link; only then can an ahead-page be "unrequested". */
    @Volatile
    private var dataRequestSentThisConnection = false

    /** The exact state could not be restored; a complete journal is needed before rebuilding. */
    private var backfillRebuildPending = false

    private enum class BatteryReadPurpose { STABILIZATION, PERIODIC }

    private var batteryPurpose: BatteryReadPurpose? = null
    private var batteryRequestedAtMs = 0L
    private var batteryAttempts = 0
    private val batterySamples = ArrayList<Int>(SibionicsBattery.MAX_STABILIZATION_ATTEMPTS)
    private var batteryStabilizationComplete = false
    private var batteryLevelPercent: Int? = null
    private var batteryLevelAtMs = 0L

    private val gattListener = object : SibionicsGattClient.Listener {
        override fun onConnected() {
            handler.removeCallbacks(connectCallbackTimeoutRunnable)
            scheduleSetupStageTimeout()
            unrequestedPageSeenThisConnection = false
            unrequestedPageCountedThisConnection = false
            dataRequestSentThisConnection = false
            restartDownloadPending = false
            connectionRequestedBackfillPage = false
            dispatcher.beginSession()
            listener.onStatus("Connected")
        }

        override fun onServicesReady() {
            handler.removeCallbacks(setupStageTimeoutRunnable)
            // A sensor that signs in takes the reset only after the sign-in, see handleHandshake.
            if (pendingResetCommand && linkTakesReset()) {
                writePendingReset()
                return
            }
            beginHandshake()
        }

        override fun onPacket(bytes: ByteArray) {
            dispatcher.dispatch(bytes)
        }

        override fun onWriteResult(ok: Boolean) {
            if (!ok) listener.onError("Sibionics write failed")
        }

        override fun onBattery(percent: Int?) {
            // GATT callbacks arrive on a binder thread; battery bookkeeping stays on the worker.
            marshal {
                val purpose = batteryPurpose
                if (purpose == null) {
                    percent?.let(::publishBattery)
                    return@marshal
                }
                batteryPurpose = null
                finishBatteryRead(purpose, percent)
            }
        }

        override fun onDisconnected(status: Int) {
            dispatcher.invalidateSession()
            clearProtocolTimeouts()
            marshal { resetBatterySession() }
            resetAwaitingDisconnect = false
            listener.onDisconnected()
            scheduleReconnect()
        }

        override fun onError(message: String) = listener.onError(message)
    }

    init {
        transport.listener = gattListener
        restoreState()
    }

    private fun restoreState() {
        val sensitivity = sensitivity()
        val selection = registry.loadAlgorithmSelection(record.sensorId)
        algorithm = SibionicsAlgorithmContext(record.sensorId).also {
            it.configure(
                shortCode = record.shortCode,
                sensitivity = sensitivity,
                variant = record.variant,
                selection = selection,
            )
        }
        if (lastIndex <= 0) return
        if (algorithm.restore(registry.loadAlgorithmState(record.sensorId))) {
            startJournalBackfillIfGap()
            return
        }
        rebuildFromJournal(selection, sensitivity)
    }

    /**
     * The exact state is intact, so a hole in the journal only affects future rebuilds. Repair it
     * in the background: every other connection fetches one missing page while the live stream
     * keeps running on the exact model.
     */
    private fun startJournalBackfillIfGap() {
        val gap = journalRepairStart() ?: return
        journalBackfillFromIndex = gap
        journalBackfillTurn = true
        listener.onStatus("journal-backfill-from-$gap")
    }

    /**
     * First missing page worth asking the sensor for. A journal that does not begin at the
     * sensor's first minute was started mid-session (the app was installed later, or the file
     * belongs to another session) - refilling it backwards would mix sessions, so only a hole
     * inside a journal that already spans the session start is repaired.
     */
    private fun journalRepairStart(): Int? {
        if (lastIndex <= 1) return null
        val snapshot = journal.snapshot()
        if (snapshot.none { it.index <= 1 }) return null
        if (snapshot.any { it.variantId != record.variant.ordinal }) return null
        return journal.firstMissingIndex(1, lastIndex)
    }

    private fun sensitivity(): Float =
        registry.loadAlgorithmSensitivityOverride(record.sensorId)
            ?: SibionicsSensitivity.sensitivityFor(record.shortCode, record.variant, registry.loadProbeCode(record.sensorId))

    /**
     * A snapshot that no longer matches the journal (selection change, corrupt or older checkpoint)
     * is rebuilt from the journalled source samples instead of silently restarting the model cold.
     * A journal that does not represent this cursor belongs to another session and is never mixed.
     */
    private fun rebuildFromJournal(selection: SibionicsAlgorithmSelection, sensitivity: Float) {
        val sources = SibionicsStartupRecovery.sourcesForCheckpoint(journal.snapshot(), lastIndex, record.variant)
        if (sources == null) {
            val gap = journalRepairStart()
            if (gap != null) {
                // The sensor still has the missing pages: fetch them page by page and rebuild
                // once the journal covers the cursor. Live samples keep flowing from a cold model.
                listener.onStatus("restore-failed-backfill-$gap")
                journalBackfillFromIndex = gap
                journalBackfillTurn = true
                backfillRebuildPending = true
                val cursor = lastIndex
                algorithm.reset()
                registry.clearAlgorithmState(record.sensorId)
                registry.saveLastIndex(record.sensorId, cursor)
                return
            }
            listener.onStatus("restore-failed-reset")
            algorithm.reset()
            lastIndex = 0
            registry.clearAlgorithmState(record.sensorId)
            return
        }
        listener.onStatus("restore-failed-rebuilding-${sources.size}")
        val anchors = if (selection.calibrationEnabled) anchorsForSession(clock()) else emptyList()
        val calibration = SibionicsAlgorithmContext(record.sensorId).also {
            it.configure(record.shortCode, sensitivity, record.variant, selection)
        }
        val rebuilt = SibionicsAlgorithmRebuilder.rebuild(
            sensorId = record.sensorId,
            sourceSamples = sources,
            selection = selection,
            variant = record.variant,
            shortCode = record.shortCode,
            sensitivity = sensitivity,
            unitIsMmol = false,
            referenceAnchors = anchors,
            calibrateDisplaySeries = { display, timestamps ->
                if (!selection.calibrationEnabled) {
                    display
                } else {
                    FloatArray(display.size) { index ->
                        calibration.applyIntegratedCalibration(
                            stockMmol = display[index] / SibionicsConstants.MGDL_PER_MMOLL,
                            eventTimeMs = timestamps[index],
                            anchors = anchors,
                        ) * SibionicsConstants.MGDL_PER_MMOLL
                    }
                }
            },
        )
        algorithm = rebuilt.context
        journalBackfillFromIndex = -1
        journalBackfillTurn = false
        backfillRebuildPending = false
        registry.saveAlgorithmCheckpoint(record.sensorId, lastIndex, algorithm.snapshot())
        rebuilt.calibrationBaseline?.let { baseline ->
            registry.saveIntegratedCalibrationBaseline(
                record.sensorId,
                SibionicsRegistry.IntegratedCalibrationBaseline(
                    unit = GlucoseUnit.MGDL.ordinal,
                    values = baseline.values,
                    timestamps = baseline.timestamps,
                ),
            )
        }
        listener.onStatus("rebuilt-${rebuilt.readings.size}")
    }

    fun start() {
        stopped = false
        reconnectAttempts.set(0)
        handler.removeCallbacks(expiryCheckRunnable)
        handler.postDelayed(expiryCheckRunnable, EXPIRY_CHECK_INTERVAL_MS)
        scheduleConnectCallbackTimeout(0L)
        transport.connect(0)
    }

    fun stop() {
        stopped = true
        registry.markCleanStop(record.sensorId)
        emissionFloorMs = clock()
        registry.saveEmissionFloorMs(record.sensorId, emissionFloorMs)
        handler.removeCallbacksAndMessages(null)
        resetBatterySession()
        transport.close()
        phase = Phase.IDLE
        val worker = worker
        worker?.quitSafely()
        if (worker != null && Thread.currentThread() != worker) worker.join(WORKER_JOIN_TIMEOUT_MS)
    }

    private fun write(bytes: ByteArray, what: String) {
        if (!transport.write(bytes)) listener.onError("Sibionics $what write rejected")
    }

    /**
     * Reads the SIG battery level on the sensor's own one-minute cadence: three stabilization
     * samples inside a two-percent band, then a periodic refresh. A GATT connection carries one
     * operation at a time, so a pending read is abandoned after [BATTERY_READ_TIMEOUT_MS] instead
     * of queuing another one behind the notification stream.
     */
    private fun refreshBatteryIfDue(nowMs: Long = clock()) {
        if (stopped || lastSeenMs <= 0L) return
        val pending = batteryPurpose
        if (pending != null) {
            if (nowMs - batteryRequestedAtMs < BATTERY_READ_TIMEOUT_MS) return
            batteryPurpose = null
            finishBatteryRead(pending, null)
        }
        when {
            !batteryStabilizationComplete -> requestBatteryRead(BatteryReadPurpose.STABILIZATION, nowMs)
            batteryLevelPercent != null && nowMs - batteryLevelAtMs >= BATTERY_PERIODIC_INTERVAL_MS ->
                requestBatteryRead(BatteryReadPurpose.PERIODIC, nowMs)
        }
    }

    private fun requestBatteryRead(purpose: BatteryReadPurpose, nowMs: Long) {
        batteryPurpose = purpose
        batteryRequestedAtMs = nowMs
        if (!transport.readBattery()) {
            batteryPurpose = null
            finishBatteryRead(purpose, null)
        }
    }

    private fun finishBatteryRead(purpose: BatteryReadPurpose, percent: Int?) {
        if (purpose == BatteryReadPurpose.STABILIZATION) {
            batteryAttempts++
            if (percent != null) batterySamples += percent
            when (SibionicsBattery.stabilizationDecision(batteryAttempts, batterySamples)) {
                SibionicsBattery.StabilizationDecision.CONTINUE -> Unit
                SibionicsBattery.StabilizationDecision.STABLE,
                SibionicsBattery.StabilizationDecision.EXHAUSTED,
                -> batteryStabilizationComplete = true
            }
        }
        percent?.let(::publishBattery)
    }

    private fun publishBattery(percent: Int) {
        batteryLevelPercent = percent
        batteryLevelAtMs = clock()
        listener.onBattery(percent)
    }

    private fun resetBatterySession() {
        batteryPurpose = null
        batteryRequestedAtMs = 0L
        batteryAttempts = 0
        batterySamples.clear()
        batteryStabilizationComplete = false
    }

    private fun hardDeadlineMs(): Long =
        SibionicsResetPolicy.hardDeadlineMs(startTimeMs, record.variant.expectedLifetimeMs)

    private fun announceExpiryIfDue(nowMs: Long) {
        if (startTimeMs > 0L && nowMs >= hardDeadlineMs()) listener.onSensorExpired()
    }

    private val expiryCheckRunnable = object : Runnable {
        override fun run() {
            if (stopped) return
            announceExpiryIfDue(clock())
            handler.postDelayed(this, EXPIRY_CHECK_INTERVAL_MS)
        }
    }

    /**
     * Runs the ported Sibionics 2 reset policy on the sensor's own cadence: a reminder inside the
     * four-hour lead window, an early reset once glucose is steady enough to be safe, and a forced
     * reset just before the transmitter would expire.
     */
    private fun runResetMaintenance(nowMs: Long) {
        if (startTimeMs <= 0L) return
        val hardDeadline = hardDeadlineMs()
        announceExpiryIfDue(nowMs)
        if (record.variant != SibionicsConstants.Variant.SIBIONICS2) return
        if (autoResetScheduled || pendingResetCommand) return
        if (nowMs < autoResetNotBeforeMs) return
        val decision = SibionicsResetPolicy.evaluate(
            nowMs = nowMs,
            startTimeMs = startTimeMs,
            autoResetDays = autoResetDays,
            postponedUntilMs = registry.loadResetPostponedUntilMs(record.sensorId),
            lastReminderAtMs = registry.loadResetReminderAtMs(record.sensorId),
            glucoseMgdl = latestGlucoseMgdl,
            rateMgdlPerMin = latestRateMgdlPerMin,
        )
        if (decision.showReminder) {
            registry.markResetReminderShown(record.sensorId, nowMs)
            listener.onResetReminder(
                dueAtMs = SibionicsResetPolicy.dueAtMs(startTimeMs, autoResetDays),
                hardDeadlineMs = hardDeadline,
                nowMs = nowMs,
            )
        }
        if (!decision.resetNow) return
        autoResetScheduled = true
        listener.onStatus("auto-reset-due-${decision.forced}")
        requestReset()
    }

    /**
     * Sends the maintenance reset, or queues it when the link cannot carry it yet. The queued
     * command goes out on the next connection, as soon as the sensor has taken the sign-in.
     */
    fun requestReset(): Boolean {
        registry.requestReset(record.sensorId)
        pendingResetCommand = false
        if (linkTakesReset() && writeResetCommand("user")) return true
        pendingResetCommand = true
        listener.onStatus("reset-queued")
        if (!transport.isConnected) {
            scheduleConnectCallbackTimeout(0L)
            transport.connect(0)
        }
        return true
    }

    /**
     * True when a reset written now is taken by the sensor. A sensor of the V120 protocol must
     * be signed in first: Juggluco sends the reset as the answer to the accepted sign-in, and a
     * reset written before it left the session of the transmitter as it was.
     */
    private fun linkTakesReset(): Boolean =
        protocolMode != SibionicsConstants.ProtocolMode.V120 ||
            phase == Phase.ACTIVATING || phase == Phase.REQUESTING_DATA || phase == Phase.STREAMING

    private fun writePendingReset() {
        pendingResetCommand = false
        if (!writeResetCommand("pending")) {
            pendingResetCommand = true
            listener.onStatus("reset-write-failed")
        }
    }

    private fun writeResetCommand(reason: String): Boolean {
        val ok = transport.write(SibionicsProtocol.buildMaintenanceResetPacket(record.variant))
        if (ok) markResetSent() else listener.onError("Sibionics reset-$reason write rejected")
        return ok
    }

    /**
     * The write reached the GATT stack, not the sensor restarting: the tracked session is kept
     * until the next link proves the new one, so no old page is re-published as fresh data.
     */
    private fun markResetSent() {
        autoResetScheduled = false
        pendingResetCommand = false
        resetAwaitingDisconnect = true
        handler.removeCallbacks(resetReconnectRunnable)
        handler.postDelayed(resetReconnectRunnable, RESET_RECONNECT_DELAY_MS)
        autoResetNotBeforeMs = clock() + AUTO_RESET_BACKOFF_MS
        registry.clearResetMaintenanceState(record.sensorId)
        registry.saveAutoResetNotBeforeMs(record.sensorId, autoResetNotBeforeMs)
        listener.onResetSent()
        listener.onStatus("reset-sent")
    }

    /** A transmitter that ignored the reset would otherwise leave the link half-open forever. */
    private val resetReconnectRunnable = Runnable {
        if (!resetAwaitingDisconnect || stopped) return@Runnable
        resetAwaitingDisconnect = false
        transport.close()
        transport.connect(0)
    }

    private fun beginHandshake() {
        when (protocolMode) {
            SibionicsConstants.ProtocolMode.V120 -> {
                phase = Phase.AUTHENTICATING
                listener.onStatus("Authenticating")
                sendAuthPacket()
            }

            SibionicsConstants.ProtocolMode.CHINESE -> {
                phase = Phase.HANDSHAKE
                listener.onStatus("Requesting data")
                writeChineseDataRequest()
                scheduleChineseDataTimeout()
            }

            SibionicsConstants.ProtocolMode.UNKNOWN -> {
                // The probe decides the protocol: an AA55 answer confirms Chinese, the V120 auth
                // marker switches the link. Without an answer the timeout assumes V120.
                phase = Phase.HANDSHAKE
                listener.onStatus("Probing")
                writeChineseDataRequest()
                scheduleChineseProbeTimeout()
            }
        }
    }

    private fun writeChineseDataRequest() {
        dataRequestSentThisConnection = true
        write(
            SibionicsProtocol.buildChineseDataRequest(nextDataRequestIndex().coerceAtLeast(1), macBytes()),
            "data-request",
        )
    }

    private fun sendAuthPacket() {
        val order = SibionicsVariantLock.keyOrder(record.variant)
        val variant = order[keyGroupIndex.coerceIn(0, order.lastIndex)]
        val key = SibionicsProtocol.deriveSessionKey(variant)
        if (key == null) {
            if (++keyGroupIndex < order.size) sendAuthPacket()
            else listener.onError("No usable Sibionics key")
            return
        }
        phase = Phase.AUTHENTICATING
        write(SibionicsProtocol.buildAuthPacket(macBytes(), key), "auth")
        scheduleAuthTimeout()
    }

    private fun macBytes(): ByteArray? = SibionicsConstants.macBytes(record.address)

    private fun handlePacket(bytes: ByteArray) {
        if (stopped) return
        if (phase == Phase.STREAMING) scheduleStreamingTimeout()
        // Frame-level trace: the 2026-11-22 hardware log had no packet visibility, which turned
        // a diagnosable sensor behaviour into a guessing session.
        SibionicsLog.d(SibionicsLog.TAG, "rx ${SibionicsProtocol.toHex(bytes)} mode=$protocolMode phase=$phase")
        // AA55 frames belong to the Chinese parser no matter which protocol mode the session
        // recorded: the frame magic says which protocol the firmware speaks, not the type chosen
        // at setup. Routing by the recorded mode instead is what fed Chinese pages to the V120
        // decoder in the 2026-11-22 hardware log.
        if (bytes.size >= 2 && bytes[0] == 0xAA.toByte() && bytes[1] == 0x55.toByte()) {
            handleChinesePacket(SibionicsProtocol.parseChinese(bytes))
            return
        }
        // The V120 auth marker is unmistakable even when the sensor was first seen as Chinese
        // hardware. Switching here keeps the following handshake on the V120 parser, otherwise
        // the EU/Hematonix variants would authenticate and then parse the ACK with the wrong
        // decoder and never stream.
        if (SibionicsProtocol.parseV120(bytes) is SibionicsProtocol.ParseResult.V120AuthRequired) {
            switchToV120("auth marker")
            return
        }
        handleV120Packet(SibionicsProtocol.parseV120(bytes))
    }

    private fun handleV120Packet(parsed: SibionicsProtocol.ParseResult) {
        when (parsed) {
            is SibionicsProtocol.ParseResult.V120AuthRequired -> switchToV120("auth marker")
            is SibionicsProtocol.ParseResult.Handshake -> handleHandshake(parsed.response)
            is SibionicsProtocol.ParseResult.V120Data -> {
                if (protocolMode != SibionicsConstants.ProtocolMode.V120) {
                    registry.saveProtocolMode(record.sensorId, SibionicsConstants.ProtocolMode.V120)
                    protocolMode = SibionicsConstants.ProtocolMode.V120
                }
                handler.removeCallbacks(handshakeTimeoutRunnable)
                phase = Phase.STREAMING
                val now = clock()
                emitEntries(parsed.entries.map {
                    val current = it.eventTimeMs in
                        (now - CURRENT_FRESH_MS)..(now + MAX_FUTURE_DRIFT_MS)
                    Sample(it.index, it.eventTimeMs, it.rawMmol, it.temperatureC, it.rawImpedance.toFloat(), current, it.trend)
                })
                scheduleStreamingTimeout()
            }

            is SibionicsProtocol.ParseResult.ChecksumError -> listener.onStatus("Checksum error")
            else -> Unit
        }
    }

    private fun handleChinesePacket(parsed: SibionicsProtocol.ParseResult) {
        when (parsed) {
            is SibionicsProtocol.ParseResult.ChineseData -> {
                if (protocolMode != SibionicsConstants.ProtocolMode.CHINESE) {
                    registry.saveProtocolMode(record.sensorId, SibionicsConstants.ProtocolMode.CHINESE)
                    protocolMode = SibionicsConstants.ProtocolMode.CHINESE
                }
                handler.removeCallbacks(chineseProbeTimeoutRunnable)
                handler.removeCallbacks(chineseDataTimeoutRunnable)
                phase = Phase.STREAMING
                emitEntries(parsed.entries.map {
                    Sample(it.index, it.eventTimeMs(nowMs = clock()), it.rawMmol, it.temperatureC, it.rawImpedance.toFloat(), it.isLive)
                })
                scheduleChinesePoll()
                scheduleStreamingTimeout()
            }

            is SibionicsProtocol.ParseResult.ChineseEcho -> {
                if (protocolMode == SibionicsConstants.ProtocolMode.UNKNOWN) {
                    registry.saveProtocolMode(record.sensorId, SibionicsConstants.ProtocolMode.CHINESE)
                    protocolMode = SibionicsConstants.ProtocolMode.CHINESE
                }
                handler.removeCallbacks(chineseProbeTimeoutRunnable)
                handler.removeCallbacks(chineseDataTimeoutRunnable)
                if (phase != Phase.STREAMING) scheduleChineseDataTimeout()
            }

            SibionicsProtocol.ParseResult.V120AuthRequired -> switchToV120("auth marker")
            is SibionicsProtocol.ParseResult.ChecksumError -> listener.onStatus("Checksum error")
            else -> Unit
        }
    }

    private fun switchToV120(reason: String) {
        handler.removeCallbacks(chineseProbeTimeoutRunnable)
        handler.removeCallbacks(chineseDataTimeoutRunnable)
        handler.removeCallbacks(authTimeoutRunnable)
        if (protocolMode != SibionicsConstants.ProtocolMode.V120) {
            protocolMode = SibionicsConstants.ProtocolMode.V120
            registry.saveProtocolMode(record.sensorId, SibionicsConstants.ProtocolMode.V120)
        }
        keyGroupIndex = 0
        listener.onStatus("switch-v120-$reason")
        phase = Phase.AUTHENTICATING
        sendAuthPacket()
    }

    /**
     * The V120 handshake answers once per state transition. A sensor that repeats DATA_REQUESTED
     * is saying the previous request never landed; answering every repetition with a fresh
     * request turns one lost write into an unbounded ~60 ms loop that jams the write queue
     * (hardware log 2026-11-22: 51 requests in 3.7 s). Only the transition writes; repeats are
     * logged and handed to the handshake timeout.
     */
    private fun handleHandshake(response: SibionicsProtocol.ResponseType) {
        when (response) {
            SibionicsProtocol.ResponseType.AUTH_ACCEPTED -> {
                if (phase != Phase.AUTHENTICATING) {
                    listener.onStatus("ignoring AUTH_ACCEPTED in $phase")
                    return
                }
                handler.removeCallbacks(authTimeoutRunnable)
                phase = Phase.ACTIVATING
                if (pendingResetCommand) {
                    // The reset takes the place of the activation. The transmitter starts again,
                    // and the next connection signs in and activates as usual.
                    writePendingReset()
                    return
                }
                listener.onStatus("Activating")
                write(SibionicsProtocol.buildActivationPacket(), "activation")
                scheduleHandshakeTimeout()
            }

            SibionicsProtocol.ResponseType.TIME_SYNC_NEEDED -> {
                if (phase != Phase.ACTIVATING) return
                write(SibionicsProtocol.buildTimeSyncPacket(), "time-sync")
                scheduleHandshakeTimeout()
            }

            SibionicsProtocol.ResponseType.DATA_REQUESTED -> {
                if (phase == Phase.REQUESTING_DATA || phase == Phase.STREAMING) {
                    listener.onStatus("repeated DATA_REQUESTED ignored")
                    return
                }
                handler.removeCallbacks(handshakeTimeoutRunnable)
                phase = Phase.REQUESTING_DATA
                listener.onStatus("Requesting data")
                dataRequestSentThisConnection = true
                write(SibionicsProtocol.buildDataRequestPacket(nextDataRequestIndex()), "data-request")
                scheduleHandshakeTimeout()
            }

            SibionicsProtocol.ResponseType.STREAMING_READY -> {
                // Streaming is push-driven in V120: the sensor sends pages on its own. Writing a
                // request here pokes a sensor that has not asked for one.
                if (phase == Phase.STREAMING) return
                handler.removeCallbacks(handshakeTimeoutRunnable)
                phase = Phase.STREAMING
                listener.onStatus("Streaming")
                if (protocolMode == SibionicsConstants.ProtocolMode.CHINESE) scheduleChinesePoll()
                scheduleStreamingTimeout()
            }
        }
    }

    private data class Sample(
        val index: Int,
        val eventMs: Long,
        val rawMmol: Float,
        val temperatureC: Float,
        val impedance: Float,
        val live: Boolean,
        val deviceTrend: SibionicsProtocol.Trend = SibionicsProtocol.Trend.NOT_DETERMINED,
    )

    private fun anchorsForSession(nowMs: Long): List<SibionicsCalibrationAnchor> {
        val sessionStartMs = startTimeMs
        if (sessionStartMs <= 0L) {
            anchorCacheStartMs = Long.MIN_VALUE
            anchorCache = emptyList()
            return emptyList()
        }
        if (sessionStartMs == anchorCacheStartMs && nowMs - anchorCacheAtMs < ANCHOR_CACHE_TTL_MS) {
            return anchorCache
        }
        return anchorSource.anchors(sessionStartMs).also {
            anchorCacheStartMs = sessionStartMs
            anchorCacheAtMs = nowMs
            anchorCache = it
        }
    }

    private fun emitEntries(samples: List<Sample>) {
        if (stopped) return
        if (emissionFloorMs > clock()) emissionFloorMs = clock()
        if (samples.isNotEmpty()) reconnectAttempts.set(0)
        if (restartDownloadPending) { listener.onStatus("drop-restart-download-pending"); return }
        if (!handleSessionRestart(samples)) return
        if (samples.isEmpty()) return
        val pageStart = samples.minOf { it.index }
        if (lastIndex > 0 && dataRequestSentThisConnection && pageStart > lastIndex) {
            // A data-request that never reached the sensor leaves it streaming from its own
            // cursor, so the page is ahead of what was asked for. The exact state behind the
            // cursor is untouched: drop the page and ask for the same index again.
            markUnrequestedPage(pageStart)
            listener.onStatus("drop-unrequested-${pageStart}-$lastIndex")
            noteUnrequestedPage()
            return
        }
        unrequestedPageConnections = 0
        // Every page is journal input, including pages behind the cursor: a backfill fetches
        // exactly those, and the journal de-duplicates by index.
        samples.forEach { sample ->
            if (sample.index <= 0 || sample.eventMs <= 0L || !sample.rawMmol.isFinite() || sample.rawMmol <= 0f) return@forEach
            journal.append(
                SibionicsSourceSample(
                    index = sample.index,
                    timestampMs = sample.eventMs,
                    rawMmol = sample.rawMmol,
                    temperatureC = sample.temperatureC,
                    impedance = sample.impedance,
                    variantId = record.variant.ordinal,
                ),
            )
        }
        val readings = ArrayList<EmittedReading>(samples.size)
        samples.forEach { sample ->
            if (sample.index <= 0 || sample.eventMs <= 0L || !sample.rawMmol.isFinite() || sample.rawMmol <= 0f) { listener.onStatus("drop-input-${sample.index}-${sample.eventMs}-${sample.rawMmol}"); return@forEach }
            if (sample.index < lastIndex) { listener.onStatus("drop-stale-${sample.index}-$lastIndex"); return@forEach }
            val emit = sample.eventMs >= emissionFloorMs
            if (!emit) listener.onStatus("drop-pre-start-${sample.index}")
            val noiseEstimate = noiseEstimator.observe(sample.eventMs, sample.rawMmol * SibionicsConstants.MGDL_PER_MMOLL)
            if (startTimeMs <= 0L && sample.live) {
                startTimeMs = sample.eventMs - sample.index * SibionicsConstants.READING_INTERVAL_MS
                registry.saveStartTimeMs(record.sensorId, startTimeMs)
                listener.onSessionStart(startTimeMs)
            }
            val stockMmol = if (sample.index <= 1) {
                algorithm.reset()
                algorithm.processStock(sample.rawMmol, sample.temperatureC, sample.index, SibionicsAlgorithmMode.LIVE)
            } else {
                algorithm.processStock(sample.rawMmol, sample.temperatureC, sample.index, SibionicsAlgorithmMode.LIVE)
            }
            val anchors = if (algorithm.calibrationEnabled()) anchorsForSession(clock()) else emptyList()
            val displayMmol = algorithm.processPreparedMeasurement(
                stockMmol = stockMmol,
                measurementMmol = algorithm.applyIntegratedCalibration(stockMmol, sample.eventMs, anchors),
                rawMmol = sample.rawMmol,
                temperatureC = sample.temperatureC,
                index = sample.index,
                impedance = sample.impedance,
                eventTimeMs = sample.eventMs,
                calibrationAnchors = anchors,
            )
            val glucoseMgdl = displayMmol * SibionicsConstants.MGDL_PER_MMOLL
            if (!SibionicsConstants.isValidAlgorithmGlucoseMgdl(glucoseMgdl)) { listener.onStatus("drop-glucose-$glucoseMgdl"); return@forEach }
            lastIndex = sample.index + 1
            if (sample.eventMs > lastSeenMs) lastSeenMs = sample.eventMs
            latestRateMgdlPerMin = SibionicsTrend.rateMgdlPerMin(
                previousTimeMs = latestReadingTimeMs,
                previousMgdl = latestGlucoseMgdl,
                timeMs = sample.eventMs,
                mgdl = glucoseMgdl,
            )
            latestReadingTimeMs = sample.eventMs
            latestGlucoseMgdl = glucoseMgdl
            val trendArrow = if (latestRateMgdlPerMin.isFinite()) {
                SibionicsTrend.arrowForRate(latestRateMgdlPerMin)
            } else {
                SibionicsTrend.arrowForDeviceTrend(sample.deviceTrend)
            }
            if (emit) {
                readings += EmittedReading(
                    sampleMs = sample.eventMs,
                    glucoseMgdl = glucoseMgdl,
                    rawMgdl = sample.rawMmol * SibionicsConstants.MGDL_PER_MMOLL,
                    temperatureC = sample.temperatureC,
                    impedance = sample.impedance,
                    index = sample.index,
                    live = sample.live,
                    uncertainty = algorithm.latestUncertaintyMmol()?.scaled(SibionicsConstants.MGDL_PER_MMOLL),
                    trendArrow = trendArrow,
                    noise = noiseEstimate?.level?.toDouble(),
                    noiseSigma = noiseEstimate?.sigmaMgdl?.toDouble(),
                )
            }
        }
        if (readings.isNotEmpty()) {
            val checkpointIndex = lastIndex
            val checkpointState = algorithm.snapshot()
            val rebuildPending = backfillRebuildPending
            val lastSampleMs = readings.maxOf { it.sampleMs }
            emissionFloorMs = minOf(maxOf(emissionFloorMs, lastSampleMs), clock())
            listener.onReadings(readings) {
                if (rebuildPending) {
                    registry.saveLastIndex(record.sensorId, checkpointIndex)
                } else {
                    registry.saveAlgorithmCheckpoint(record.sensorId, checkpointIndex, checkpointState)
                }
                registry.advanceEmissionFloorMs(record.sensorId, minOf(lastSampleMs, clock()))
            }
        }
        val hasLive = samples.any { it.live }
        if (hasLive) {
            refreshBatteryIfDue()
            runResetMaintenance(clock())
        }
        advanceJournalBackfill(hasLive)
    }

    /**
     * Where the next page should start. Normally the exact cursor; while the source journal is
     * being backfilled, every other connection fetches the journal gap instead so the live stream
     * is never starved for the length of the transfer.
     */
    internal fun nextDataRequestIndex(): Int {
        // The Chinese protocol serves history pages as readily as V120 does, so its poll alternates
        // journal-gap pages on backfill turns too; only the reconnect scheduling in
        // advanceJournalBackfill stays V120 (the Chinese poll keeps polling without one). Without
        // this, a Chinese session whose checkpoint could not be restored waits forever for a
        // journal that nothing ever fetches and runs cold.
        val gap = journalBackfillFromIndex
        val turn = journalBackfillTurn
        if (gap > 0) journalBackfillTurn = !turn
        val index = SibionicsSessionPolicy.dataRequestIndex(
            lastIndex = lastIndex,
            journalGapIndex = gap,
            backfillTurn = turn,
        )
        connectionRequestedBackfillPage = gap > 0 && index == gap && index < lastIndex
        return index
    }

    /**
     * Moves the journal gap forward after a batch. A live sample means this connection has served
     * its purpose, so the next page is worth a fresh one; a history-only page gets a short settle
     * window for the rest of the burst before the same happens.
     */
    private fun advanceJournalBackfill(hasLive: Boolean) {
        val gap = journalBackfillFromIndex
        if (gap < 0) return
        val next = journal.firstMissingIndex(gap, lastIndex)
        if (next == null) {
            journalBackfillFromIndex = -1
            journalBackfillTurn = false
            listener.onStatus("journal-backfill-complete-${lastIndex - 1}")
            if (backfillRebuildPending) {
                rebuildFromJournal(registry.loadAlgorithmSelection(record.sensorId), sensitivity())
            }
            return
        }
        journalBackfillFromIndex = next
        if (protocolMode != SibionicsConstants.ProtocolMode.V120) return
        if (hasLive) {
            reconnect(JOURNAL_BACKFILL_RECONNECT_DELAY_MS)
        } else if (connectionRequestedBackfillPage) {
            handler.removeCallbacks(backfillPageSettleRunnable)
            handler.postDelayed(backfillPageSettleRunnable, JOURNAL_BACKFILL_PAGE_SETTLE_MS)
        }
    }

    private fun scheduleReconnect() {
        if (stopped) return
        val attempts = reconnectAttempts.getAndUpdate { (it + 1).coerceAtMost(MAX_RECONNECT_SHIFT) }
        val delayMs = (RECONNECT_DELAY_MS shl attempts)
            .coerceAtMost(MAX_RECONNECT_DELAY_MS)
        reconnect(delayMs)
    }

    private fun reconnect(delayMs: Long) {
        if (stopped) return
        clearProtocolTimeouts()
        dataRequestSentThisConnection = false
        scheduleConnectCallbackTimeout(delayMs)
        resetBatterySession()
        transport.close()
        transport.connect(delayMs)
    }

    private val backfillPageSettleRunnable = Runnable {
        if (connectionRequestedBackfillPage && journalBackfillFromIndex > 0 && !stopped) {
            reconnect(0L)
        }
    }

    /**
     * Mirrors JugglucoNG's checkSessionRestart(): a transmitter reset restarts its index with the
     * old session's state still in place, so the stale gate would drop the new session forever.
     * Returns false when the proving page must be set aside and the session downloaded from idx=0.
     */
    private fun handleSessionRestart(samples: List<Sample>): Boolean {
        if (samples.isEmpty()) return true
        val sessionSamples = samples.map { SibionicsSessionPolicy.SessionSample(it.index, it.eventMs, it.live) }
        val restartedAtMs = SibionicsSessionPolicy.restartedSessionStartMs(
            samples = sessionSamples,
            knownStartMs = startTimeMs,
            knownCursor = lastIndex,
            lastSeenMs = lastSeenMs,
            isRehydrating = false,
            nowMs = clock(),
        ) ?: return true
        listener.onStatus("session-restart-$restartedAtMs")
        resetBatterySession()
        algorithm.reset()
        noiseEstimator.reset()
        journal.clear()
        lastIndex = 0
        lastSeenMs = 0L
        startTimeMs = 0L
        latestGlucoseMgdl = Float.NaN
        latestRateMgdlPerMin = Float.NaN
        latestReadingTimeMs = 0L
        autoResetScheduled = false
        autoResetNotBeforeMs = 0L
        journalBackfillFromIndex = -1
        journalBackfillTurn = false
        connectionRequestedBackfillPage = false
        backfillRebuildPending = false
        unrequestedPageConnections = 0
        unrequestedPageSeenThisConnection = false
        unrequestedPageCountedThisConnection = false
        registry.saveStartTimeMs(record.sensorId, 0L)
        registry.saveAlgorithmCheckpoint(record.sensorId, 0, algorithm.snapshot())
        registry.clearResetMaintenanceState(record.sensorId)
        listener.onResetSent()
        if (!SibionicsSessionPolicy.shouldDownloadRestartedSessionFromStart(sessionSamples)) return true
        restartDownloadPending = true
        handler.postDelayed(
            {
                if (!stopped) {
                    transport.close()
                    transport.connect(0)
                }
            },
            BACKLOG_RECONNECT_DELAY_MS,
        )
        return false
    }

    private fun markUnrequestedPage(index: Int) {
        if (!unrequestedPageSeenThisConnection) unrequestedPageFirstIndex = index
        unrequestedPageSeenThisConnection = true
    }

    /**
     * Called once per batch that served a page ahead of the requested index. The page itself was
     * dropped, so the link is re-requested shortly; only a sensor that keeps refusing the cursor
     * for [UNREQUESTED_PAGE_MAX_CONNECTIONS] consecutive connections justifies throwing the exact
     * state away and replaying the session from the first minute.
     */
    private fun noteUnrequestedPage() {
        if (!unrequestedPageSeenThisConnection || unrequestedPageCountedThisConnection) return
        unrequestedPageCountedThisConnection = true
        unrequestedPageConnections++
        if (SibionicsSessionPolicy.shouldAbandonExactStateForUnrequestedPages(
                consecutiveUnrequestedConnections = unrequestedPageConnections,
                maxAttempts = UNREQUESTED_PAGE_MAX_CONNECTIONS,
            )
        ) {
            unrequestedPageConnections = 0
            beginAlgorithmRehydration("sensor would not serve idx=$lastIndex")
            scheduleReRequest(RECONNECT_DELAY_MS)
            return
        }
        listener.onStatus(
            "unrequested-page-${unrequestedPageFirstIndex}-vs-$lastIndex-attempt-$unrequestedPageConnections",
        )
        scheduleReRequest(BACKLOG_RECONNECT_DELAY_MS)
    }

    private fun scheduleReRequest(delayMs: Long) {
        if (stopped) return
        handler.removeCallbacks(reRequestRunnable)
        handler.postDelayed(reRequestRunnable, delayMs)
    }

    private val reRequestRunnable = Runnable { reconnect(0L) }

    /**
     * Mirrors the reference rehydration: the exact state is reset and the sensor is asked for the
     * session from its first minute, so the core replays the whole sequence in order.
     */
    private fun beginAlgorithmRehydration(reason: String) {
        journalBackfillFromIndex = -1
        journalBackfillTurn = false
        connectionRequestedBackfillPage = false
        backfillRebuildPending = false
        unrequestedPageConnections = 0
        algorithm.reset()
        noiseEstimator.reset()
        lastIndex = 1
        registry.saveAlgorithmCheckpoint(record.sensorId, lastIndex, algorithm.snapshot())
        listener.onStatus("rehydrate-from-1-$reason")
    }

    private fun scheduleConnectCallbackTimeout(delayMs: Long) {
        handler.removeCallbacks(connectCallbackTimeoutRunnable)
        handler.postDelayed(
            connectCallbackTimeoutRunnable,
            SibionicsSessionPolicy.connectCallbackTimeoutDelayMs(delayMs, CONNECT_CALLBACK_TIMEOUT_MS),
        )
    }

    private fun scheduleSetupStageTimeout() {
        handler.removeCallbacks(setupStageTimeoutRunnable)
        handler.postDelayed(setupStageTimeoutRunnable, SETUP_STAGE_TIMEOUT_MS)
    }

    private fun scheduleAuthTimeout() {
        handler.removeCallbacks(authTimeoutRunnable)
        handler.postDelayed(authTimeoutRunnable, AUTH_TIMEOUT_MS)
    }

    private fun scheduleHandshakeTimeout() {
        handler.removeCallbacks(handshakeTimeoutRunnable)
        handler.postDelayed(handshakeTimeoutRunnable, HANDSHAKE_TIMEOUT_MS)
    }

    private fun scheduleChineseProbeTimeout() {
        handler.removeCallbacks(chineseProbeTimeoutRunnable)
        handler.postDelayed(chineseProbeTimeoutRunnable, CHINESE_PROBE_TIMEOUT_MS)
    }

    private fun scheduleChineseDataTimeout() {
        handler.removeCallbacks(chineseDataTimeoutRunnable)
        handler.postDelayed(chineseDataTimeoutRunnable, CHINESE_DATA_TIMEOUT_MS)
    }

    private fun scheduleChinesePoll(delayMs: Long = CHINESE_POLL_INTERVAL_MS) {
        handler.removeCallbacks(chinesePollRunnable)
        handler.postDelayed(chinesePollRunnable, delayMs)
    }

    private fun scheduleStreamingTimeout() {
        handler.removeCallbacks(streamingTimeoutRunnable)
        handler.postDelayed(streamingTimeoutRunnable, STREAMING_TIMEOUT_MS)
    }

    private fun clearProtocolTimeouts() {
        handler.removeCallbacks(connectCallbackTimeoutRunnable)
        handler.removeCallbacks(setupStageTimeoutRunnable)
        handler.removeCallbacks(authTimeoutRunnable)
        handler.removeCallbacks(handshakeTimeoutRunnable)
        handler.removeCallbacks(chineseProbeTimeoutRunnable)
        handler.removeCallbacks(chineseDataTimeoutRunnable)
        handler.removeCallbacks(chinesePollRunnable)
        handler.removeCallbacks(streamingTimeoutRunnable)
    }

    private val connectCallbackTimeoutRunnable = Runnable {
        if (!stopped && !transport.isConnected) {
            listener.onStatus("connect-callback-timeout")
            scheduleReconnect()
        }
    }

    private val setupStageTimeoutRunnable = Runnable {
        if (!stopped && transport.isConnected && phase == Phase.IDLE) {
            listener.onStatus("gatt-setup-timeout")
            reconnect(SETUP_STAGE_RETRY_DELAY_MS)
        }
    }

    /** The sensor never acknowledged the auth: walk the variant key groups, then re-link. */
    private val authTimeoutRunnable = Runnable {
        if (stopped || phase != Phase.AUTHENTICATING) return@Runnable
        val order = SibionicsVariantLock.keyOrder(record.variant)
        keyGroupIndex++
        if (keyGroupIndex >= order.size) {
            keyGroupIndex = 0
            listener.onStatus("Auth failed")
            reconnect(RECONNECT_DELAY_MS)
            return@Runnable
        }
        sendAuthPacket()
    }

    /** No ACK after activation, time sync or the data request: restart the handshake from auth. */
    private val handshakeTimeoutRunnable = Runnable {
        if (!stopped && (phase == Phase.ACTIVATING || phase == Phase.REQUESTING_DATA)) {
            listener.onStatus("Handshake timeout")
            sendAuthPacket()
        }
    }

    /** An unanswered probe is the Chinese firmware refusing AA55: assume V120 and authenticate. */
    private val chineseProbeTimeoutRunnable = Runnable {
        if (!stopped && phase == Phase.HANDSHAKE) switchToV120("Chinese probe timeout")
    }

    private val chineseDataTimeoutRunnable = Runnable {
        if (!stopped && protocolMode == SibionicsConstants.ProtocolMode.CHINESE) {
            writeChineseDataRequest()
            scheduleChineseDataTimeout()
        }
    }

    private val chinesePollRunnable = Runnable {
        if (stopped || protocolMode != SibionicsConstants.ProtocolMode.CHINESE) return@Runnable
        if (batteryPurpose != null) {
            scheduleChinesePoll(CHINESE_POLL_RETRY_DELAY_MS)
        } else {
            writeChineseDataRequest()
            scheduleChinesePoll()
        }
    }

    /** A link that stays up but stops delivering readings would otherwise never reconnect. */
    private val streamingTimeoutRunnable = Runnable {
        if (!stopped && phase == Phase.STREAMING && clock() - latestReadingTimeMs > STREAMING_TIMEOUT_MS) {
            listener.onStatus("Streaming timeout")
            reconnect(RECONNECT_DELAY_MS)
        }
    }

    companion object {
        const val RECONNECT_DELAY_MS = 8_000L
        const val BACKLOG_RECONNECT_DELAY_MS = 1_500L
        const val BATTERY_READ_TIMEOUT_MS = 3_000L
        const val BATTERY_PERIODIC_INTERVAL_MS = 6L * 60L * 60L * 1000L
        const val AUTO_RESET_BACKOFF_MS = 6L * 60L * 60L * 1000L
        const val RESET_RECONNECT_DELAY_MS = 10_000L
        const val CURRENT_FRESH_MS = 90_000L
        const val MAX_FUTURE_DRIFT_MS = 10L * 60L * 1000L
        const val JOURNAL_BACKFILL_RECONNECT_DELAY_MS = 1_000L
        const val JOURNAL_BACKFILL_PAGE_SETTLE_MS = 5_000L
        const val CONNECT_CALLBACK_TIMEOUT_MS = 20_000L
        const val SETUP_STAGE_TIMEOUT_MS = 15_000L
        const val SETUP_STAGE_RETRY_DELAY_MS = 500L
        const val AUTH_TIMEOUT_MS = 5_000L
        const val CHINESE_PROBE_TIMEOUT_MS = 5_000L
        const val CHINESE_DATA_TIMEOUT_MS = 30_000L
        const val HANDSHAKE_TIMEOUT_MS = 15_000L
        const val STREAMING_TIMEOUT_MS = 180_000L
        const val CHINESE_POLL_INTERVAL_MS = 60_000L
        const val CHINESE_POLL_RETRY_DELAY_MS = 1_000L
        const val UNREQUESTED_PAGE_MAX_CONNECTIONS = 8
        const val ANCHOR_CACHE_TTL_MS = 5L * 60L * 1000L
        const val MAX_RECONNECT_DELAY_MS = 5L * 60L * 1000L
        private const val MAX_RECONNECT_SHIFT = 6
        const val WORKER_JOIN_TIMEOUT_MS = 2_000L
        const val EXPIRY_CHECK_INTERVAL_MS = 60L * 60L * 1000L

        fun create(
            context: Context,
            record: SibionicsRegistry.SensorRecord,
            registry: SibionicsRegistry,
            listener: Listener,
            anchorSource: SibionicsCalibrationAnchorSource = SibionicsCalibrationAnchorSource.None,
        ): SibionicsBleManager {
            lateinit var manager: SibionicsBleManager
            val transport = SibionicsGattClient.create(context.applicationContext, record.sensorId, record.address, object : SibionicsGattClient.Listener {
                override fun onConnected() = Unit
                override fun onServicesReady() = Unit
                override fun onPacket(bytes: ByteArray) = Unit
                override fun onWriteResult(ok: Boolean) = Unit
                override fun onBattery(percent: Int?) = Unit
                override fun onDisconnected(status: Int) = Unit
            })
            manager = SibionicsBleManager(record, registry, transport, listener, context.filesDir, anchorSource)
            return manager
        }
    }
}
