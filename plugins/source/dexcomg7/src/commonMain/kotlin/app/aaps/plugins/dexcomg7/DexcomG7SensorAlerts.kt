package app.aaps.plugins.dexcomg7

import app.aaps.core.interfaces.source.CgmSecondSensor
import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import app.aaps.plugins.dexcomg7.driver.parse.G7CalibrationState

/**
 * What the ONE+ / G7 driver says, turned into the state of the sensor for its alerts
 * ([CgmSensorAlertState], raised by [DexcomG7AlertRaiser]).
 *
 * The plugin hands every driver event to it ([onWarmup], [onReading], [onStaging]); the times of the
 * changes are kept here, so the state names its episode with a time that does not move (the start of
 * a lost link, the moment warm-up ended). [state] then applies [CgmSensorAlertRules].
 *
 * What the driver tells:
 * - `FAILED` with the calibration state of the sensor as message: a state the sensor calls failed
 *   (`G7CalibrationState.sensorFailed`) is a sensor error; a session that is over
 *   (`G7CalibrationState.sessionOver`) is an end the sensor reports (expired after the usable
 *   time, else ended early). `FAILED` for any other reason (no pairing, refused) is a failure.
 * - `RECONNECTING`: the link is lost, since the first event of that phase.
 * - A phase of the link (`PAIRING`, `CONNECTING`, `RECONNECTING`) that carries the last state byte
 *   of the sensor: that state still holds. A failed sensor stays failed and a problem stays a
 *   problem between two rounds, and it is then not a lost link.
 * - `WARMING` with a calibration state that is not a warm-up
 *   (`G7CalibrationState.reportsProblem`: noise, a calibration request, a temporary problem,
 *   an unknown state): the sensor sends, but no usable value. A sensor issue.
 * - `READY` after a `WARMING` that was a warm-up: warm-up done. Phases of the link between them do
 *   not change this.
 *
 * Not thread safe on its own: the plugin calls it under one lock.
 */
internal class DexcomG7SensorAlerts {

    private var phase: G7WarmupState.Phase = G7WarmupState.Phase.IDLE
    private var failure: CgmSensorFailure? = null
    private var endedBySensor = false
    private var linkLostSinceMs: Long? = null
    private var issueSinceMs: Long? = null

    /** The sensor reports a problem, so no reading is expected and silence is not a lost signal. */
    private var sensorExplainsSilence = false
    private var warmupDoneAtMs: Long? = null
    private var lastReadingAtMs: Long? = null

    /** The pre-soak sensor is ready since then, null when there is none or it is not ready. */
    var secondSensorReadyAtMs: Long? = null
        private set

    /** The sensor in use has said something since [onStart]: a state of its own, or a reading. */
    var sensorAnswered = false
        private set
    private var lastWatchReadingAtMs: Long? = null
    private var watchOnlySinceMs: Long? = null

    /** When the plugin started, for [DexcomG7Feed.STARTING]. */
    private var startedAtMs: Long? = null

    /** The plugin started: until the first reading, [feed] says so instead of "no recent glucose". */
    fun onStart(nowMs: Long) {
        startedAtMs = nowMs
        sensorAnswered = false
    }

    /**
     * The sensor is in its warm-up: the last WARMING was a warm-up, not a sensor issue. A phase of the
     * link does not change it. The G7 closes the link after each round, so the driver reports
     * RECONNECTING and PAIRING between the last WARMING and the first READY.
     */
    private var warmingUp = false

    fun onWarmup(state: G7WarmupState, nowMs: Long) {
        phase = state.phase
        // Between two radio windows the driver line is about the link, and the driver keeps the
        // last state byte the sensor sent. That state holds until the sensor sends another one:
        // without it a failed sensor was "failed" for a few seconds every five minutes, and an
        // episode that short never reaches the delay of its alarm.
        val calibration = G7CalibrationState.of(state)
        val linkPhase = state.phase in LINK_PHASES
        if (calibration != null || state.phase in SENSOR_PHASES) sensorAnswered = true
        failure = null
        endedBySensor = false
        if (state.phase == G7WarmupState.Phase.FAILED || linkPhase) {
            when {
                calibration?.sensorFailed() == true       -> failure = CgmSensorFailure.SENSOR_ERROR
                calibration?.sessionOver() == true        -> endedBySensor = true
                state.phase == G7WarmupState.Phase.FAILED -> failure = CgmSensorFailure.OTHER
            }
        }
        val issue = (state.phase == G7WarmupState.Phase.WARMING || linkPhase) && calibration?.reportsProblem() == true
        // A sensor that says why it sends no value has not lost its signal: the closed link is the
        // normal gap between two rounds, and "signal lost" would hide what the sensor reports.
        sensorExplainsSilence = issue
        linkLostSinceMs =
            if (state.phase == G7WarmupState.Phase.RECONNECTING && !issue) linkLostSinceMs ?: nowMs else null
        issueSinceMs = if (issue) issueSinceMs ?: nowMs else null
        if (state.phase == G7WarmupState.Phase.READY && warmingUp) warmupDoneAtMs = nowMs
        if (state.phase == G7WarmupState.Phase.WARMING && !issue) warmupDoneAtMs = null
        warmingUp = when {
            issue                                      -> false
            state.phase == G7WarmupState.Phase.WARMING -> true
            linkPhase                                  -> warmingUp
            else                                       -> false
        }
    }

    /** A usable reading of the production sensor arrived, taken at [timestampMs]. */
    fun onReading(timestampMs: Long) {
        if (timestampMs > (lastReadingAtMs ?: Long.MIN_VALUE)) lastReadingAtMs = timestampMs
        sensorAnswered = true
        issueSinceMs = null
        sensorExplainsSilence = false
    }

    /**
     * A reading the watch took itself and sent to the phone, taken at [timestampMs]. Also when the
     * phone had it already: it shows that the watch still hears the sensor.
     */
    fun onWatchReading(timestampMs: Long) {
        if (timestampMs > (lastWatchReadingAtMs ?: Long.MIN_VALUE)) lastWatchReadingAtMs = timestampMs
    }

    /** Where the glucose comes from now, see [DexcomG7Feed]. Keeps the start of a watch-only time. */
    fun feed(nowMs: Long): DexcomG7FeedState {
        val feed = DexcomG7Feed.of(lastReadingAtMs, lastWatchReadingAtMs, nowMs, startedAtMs)
        watchOnlySinceMs = if (feed == DexcomG7Feed.WATCH_ONLY) watchOnlySinceMs ?: lastReadingAtMs ?: nowMs else null
        return DexcomG7FeedState(feed, watchOnlySinceMs)
    }

    /** The phase of the pre-soak sensor now, or null when there is none. */
    fun onSecondSensor(phase: CgmSecondSensor.Phase?, nowMs: Long) {
        secondSensorReadyAtMs = if (phase == CgmSecondSensor.Phase.READY) secondSensorReadyAtMs ?: nowMs else null
    }

    /** A new sensor in the production slot: what was known of the old one is forgotten. */
    fun onNewSensor() {
        failure = null
        endedBySensor = false
        linkLostSinceMs = null
        issueSinceMs = null
        sensorExplainsSilence = false
        warmupDoneAtMs = null
        lastReadingAtMs = null
        lastWatchReadingAtMs = null
        watchOnlySinceMs = null
        warmingUp = false
    }

    /**
     * While the watch sends readings, glucose still reaches the loop: no signal loss is reported, there is a
     * card that says so ([DexcomG7AlertKind.WATCH_ONLY]). When the watch stops too, the signal loss starts
     * at the last reading of either side, so it has the weight a phone-only loss had before.
     */
    fun state(
        running: Boolean,
        sensorStored: Boolean,
        expiresAtMs: Long?,
        nowMs: Long,
        expiringLeadMs: Long,
    ): CgmSensorAlertState {
        val watchCovers = DexcomG7Feed.isFresh(lastWatchReadingAtMs, nowMs)
        val watchAt = lastWatchReadingAtMs
        val linkLost = when {
            watchCovers -> null
            watchAt == null -> linkLostSinceMs
            else -> linkLostSinceMs?.let { maxOf(it, watchAt) }
        }
        val lastReading = when {
            watchCovers -> null
            watchAt == null -> lastReadingAtMs
            else -> maxOf(lastReadingAtMs ?: watchAt, watchAt)
        }
        return map(running, sensorStored, expiresAtMs, nowMs, expiringLeadMs, linkLost, lastReading)
    }

    private fun map(
        running: Boolean,
        sensorStored: Boolean,
        expiresAtMs: Long?,
        nowMs: Long,
        expiringLeadMs: Long,
        linkLost: Long?,
        lastReading: Long?,
    ): CgmSensorAlertState = CgmSensorAlertRules.map(
        CgmSensorAlertRules.Input(
            stopped = !running,
            sensorStored = sensorStored,
            failure = failure,
            endedBySensor = endedBySensor,
            expiresAtMs = expiresAtMs,
            linkLostSinceMs = linkLost,
            lastReadingAtMs = lastReading,
            readingExpected = phase !in SILENCE_EXPECTED && !sensorExplainsSilence,
            issueSinceMs = issueSinceMs,
            warmupDoneAtMs = warmupDoneAtMs,
            expiringLeadMs = expiringLeadMs,
            nowMs = nowMs,
        )
    )

    companion object {

        /** Phases in which no reading comes on purpose, so silence is not a lost signal. */
        private val SILENCE_EXPECTED = setOf(G7WarmupState.Phase.WARMING, G7WarmupState.Phase.PAIRING)

        /** Phases that end what was known before: the sensor answered, or the driver gave up. */
        private val SENSOR_PHASES = setOf(G7WarmupState.Phase.WARMING, G7WarmupState.Phase.READY, G7WarmupState.Phase.FAILED)

        /** Phases in which the phone works on the link, and the sensor says nothing new. */
        private val LINK_PHASES = setOf(
            G7WarmupState.Phase.PAIRING,
            G7WarmupState.Phase.CONNECTING,
            G7WarmupState.Phase.RECONNECTING,
        )
    }
}
