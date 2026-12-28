package app.aaps.plugins.dexcomg7.driver.session

import app.aaps.plugins.dexcomg7.driver.G7CalibrationOutcome
import app.aaps.plugins.dexcomg7.driver.G7GlucoseSample
import app.aaps.plugins.dexcomg7.driver.G7Log
import app.aaps.plugins.dexcomg7.driver.G7LogMarkers
import app.aaps.plugins.dexcomg7.driver.G7SentCalibration
import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import app.aaps.plugins.dexcomg7.driver.g7Sleep
import app.aaps.plugins.dexcomg7.driver.gatt.G7GattClient
import app.aaps.plugins.dexcomg7.driver.parse.G7CalibrateRx
import app.aaps.plugins.dexcomg7.driver.parse.G7CalibrateTx
import app.aaps.plugins.dexcomg7.driver.parse.G7CalibrationBoundsRx
import app.aaps.plugins.dexcomg7.driver.parse.G7CalibrationMapper
import app.aaps.plugins.dexcomg7.driver.parse.G7CalibrationState
import app.aaps.plugins.dexcomg7.driver.parse.G7EGlucoseTx
import app.aaps.plugins.dexcomg7.driver.parse.G7ExtendedVersionRx
import app.aaps.plugins.dexcomg7.driver.parse.G7GlucoseParser
import app.aaps.plugins.dexcomg7.driver.parse.G7SensorStart
import app.aaps.plugins.dexcomg7.driver.parse.G7SessionStartRx
import app.aaps.plugins.dexcomg7.driver.parse.G7SessionStartTx
import app.aaps.plugins.dexcomg7.driver.parse.G7SessionStopRx
import app.aaps.plugins.dexcomg7.driver.parse.G7TransmitterTimeRx
import app.aaps.plugins.dexcomg7.driver.warmup.G7WarmupClock
import kotlin.concurrent.Volatile
import kotlin.time.Clock

/**
 * Post-KEKS Control / EGV path aligned with Juggluco `getdatacmd` + xDrip Ob1 `doGetData` (G7).
 *
 * Sequence: enable Control **INDICATE** (NOTIFY fallback) → [G7EGlucoseTx] (`0x4e`) →
 * continuous EGV loop → optional BackFill (`0x59`) once dex time is known from EGV.
 * SessionStart (`0x26`) only reactively if EGV reports Stopped (never auto SessionStop).
 *
 * Do **not** write TransmitterTime (`0x24`) before/with the first `0x4e`: Juggluco never
 * sends `0x24` on ONE+/G7; Ob1 queues TimeTx *after* glucose. Dual/early `0x24` correlated
 * with peer GATT status=19 on Samsung.
 *
 * ⚠️ ASYNC IMPACT: Blocks the calling thread (intended: single bleExecutor).
 * [shouldContinue] must flip false and [G7GattClient.disconnect] must run
 * (typically from [G7BleSession.stop]) so [G7GattClient.awaitControlNotify]
 * unblocks. Do not call dosing / UI work from this loop; only invoke callbacks.
 *
 * Provenance: Juggluco DexGattCallback.getdatacmd + Ob1G5StateMachine.doGetData
 * `1e86d9a2a52577ed2c30fbf7b69d75fd56e6918f` (GPL-3.0).
 */
class G7EgvSession(
    private val gatt: G7GattClient,
    private val onWarmup: (G7WarmupState) -> Unit = {},
    private val onGlucose: (G7GlucoseSample) -> Unit = {},
    private val onError: (String, Boolean) -> Unit = { _, _ -> },
    /**
     * When true, allow SessionStartTx (0x26) if EGV reports Stopped / SensorStopped.
     * Never auto SessionStop. Dex time for Start comes from EGV session age when available.
     */
    private val requestNewSensorStart: Boolean = false,
    /**
     * Fingersticks waiting to be handed to the sensor's own algorithm, or null when this session may
     * not calibrate at all. A null queue here never builds opcode 0x34.
     */
    private val calibrationQueue: G7CalibrationQueue? = null,
    /** What the sensor answered to a calibration (0x34 echo, or 0x35), so a refusal can reach the user. */
    private val onCalibrationResult: (G7CalibrateRx?) -> Unit = {},
    /**
     * The sensor's calibration state (0x32) read right after, and whether it holds the value just
     * sent. That is how a lost answer is resolved without sending the value a second time.
     */
    private val onCalibrationState: (G7CalibrationBoundsRx, Boolean) -> Unit = { _, _ -> },
    /**
     * The checks of [G7CalibrationGate], run again right before a waiting value is written:
     * minutes or hours may have passed since the user confirmed it. Gets the value, its time and
     * now; returns why it must not go out, or null. The driver answers from its own warm-up phase
     * and last reading. The default refuses, so a session that was given a queue but no check
     * never writes.
     */
    private val calibrationSendCheck: (Int, Long, Long) -> G7CalibrationGate.Refusal? = { _, _, _ ->
        G7CalibrationGate.Refusal.NOT_READY
    },
    /** A waiting value was dropped before anything was written, and why. The sensor never saw it. */
    private val onCalibrationNotSent: (G7CalibrationOutcome.NotSent.Reason) -> Unit = {},
    /**
     * Called right before a value is written, with the glucose, the time of the blood and that time
     * on the sensor's clock, so the driver can keep what was sent.
     */
    private val onCalibrationWrite: (Int, Long, Int) -> Unit = { _, _, _ -> },
    /**
     * The value whose calibration state (0x32) should be read again now, or null. The sensor says
     * "in progress" right after it takes a value, so the state is asked again in the next
     * connections until it says it is done. The driver counts the try when it hands the value out,
     * which caps the reads also for a sensor that stays silent.
     */
    private val takeCalibrationToFollow: () -> G7SentCalibration? = { null },
    /**
     * True when the session length of this sensor is still unknown and may be asked (0x52). The
     * driver answers from the slot store, which also caps the number of tries per sensor.
     */
    private val askSensorInfo: () -> Boolean = { false },
    /** Called right before 0x52 is written, so the driver can count the try. */
    private val onSensorInfoAsked: () -> Unit = {},
    /** The sensor's own session and warm-up length (0x52 answer). */
    private val onSensorInfo: (G7ExtendedVersionRx) -> Unit = {},
    /**
     * A reading showed a warm-up only a 15-day sensor has, see [G7ExtendedVersionRx.fromWarmup].
     * The driver keeps it when the sensor has not given its own answer.
     */
    private val onLongWarmup: (G7ExtendedVersionRx) -> Unit = {},
    /** Warm-up length of this sensor: from its 0x52 answer once known, else the default. */
    private val warmupMs: () -> Long = { G7WarmupClock.DEFAULT_WARMUP_MS },
) {

    @Volatile
    private var sessionStartAttempted = false

    /** Last transmitter time (seconds). Filled from EGV session age / TimeRx / SessionStartRx. */
    @Volatile
    private var lastDexTimeSeconds: Int = 0

    /**
     * Wall clock when [lastDexTimeSeconds] was read. The transmitter clock is only ever known as
     * "this value, at that moment", and a calibration carries the time of the BLOOD, so both ages
     * have to be taken off it.
     */
    @Volatile
    private var lastDexTimeAtMs: Long = 0L

    @Volatile
    private var backfillAttempted = false

    /** A glucose message of the warm-up as it was reported: when it came, and the warm-up length used for it. */
    private class WarmupReport(val egv: G7GlucoseParser.ParsedEgv, val atMs: Long, val warmupMs: Long)

    /** The last glucose message, or null when the sensor was not in its warm-up then. */
    @Volatile
    private var warmupReport: WarmupReport? = null

    /** 0x52 is asked at most once per connection. */
    @Volatile
    private var sensorInfoAsked = false

    /** The calibration state of an earlier value is read again at most once per connection. */
    @Volatile
    private var calibrationFollowed = false

    /** Fingerstick already reported as "waiting for the transmitter clock", so it is said once. */
    @Volatile
    private var waitingForDexTimeAtMs: Long = 0L

    /**
     * Continuous Control/EGV loop until [shouldContinue] is false or GATT drops.
     *
     * @param notifyTimeoutMs per-wait for Control indication (Ob1 uses ~10s)
     * @param rewriteIntervalMs re-issue EGlucoseTx after idle
     * @throws IllegalStateException when the EGV request fails [MAX_FAILED_EGV_WRITES] times in a row: the link is gone
     */
    fun run(
        shouldContinue: () -> Boolean,
        notifyTimeoutMs: Long = DEFAULT_NOTIFY_TIMEOUT_MS,
        rewriteIntervalMs: Long = DEFAULT_REWRITE_INTERVAL_MS,
    ) {
        if (!gatt.isConnected()) {
            G7Log.e("${G7LogMarkers.ERROR}: EGV GATT not connected")
            onError("G7_EGV_NOT_CONNECTED", false)
            return
        }

        // Control is INDICATE on ONE+/G7. xDrip (same libkeks stack) does setupIndication(Control)
        // then writes 0x4E; we previously enabled NOTIFY → transmitter accepted the request but
        // could not deliver the EGV indication and terminated the link (peer status 19). Juggluco
        // uses NOTIFY, but that is its native stack — libkeks/xDrip is our reference here.
        gatt.enableControlIndications()
        // Ob1 speakSlowly() — give CCCD write time before Control write.
        if (!g7Sleep(CCCD_SETTLE_MS)) return

        // When Bluetooth on the phone goes off, Android may not report that the link is down: the
        // client stays "connected" and every write fails. The loop then asked again every 10 s and
        // never reconnected, also after Bluetooth was on again: no reading until AAPS was restarted
        // (S10+, 2026-12-22, 143 failed writes in 24 min). So some failed writes in a row end the
        // cycle as a failure, and the session closes the link and connects again.
        var failedWrites = 0
        fun requestEgv(short: Boolean) {
            if (writeEgvRequest(preferShort = short)) {
                failedWrites = 0
                return
            }
            failedWrites++
            if (failedWrites >= MAX_FAILED_EGV_WRITES) {
                throw IllegalStateException("G7_GATT: Control write failed $failedWrites times in a row, the link is gone")
            }
        }

        // Juggluco getdatacmd / Ob1 doGetData (G7): Control CCCD → 0x4E only.
        var lastWriteMs = 0L
        requestEgv(short = true)
        lastWriteMs = Clock.System.now().toEpochMilliseconds()

        var preferShort = true
        var consecutiveTimeouts = 0
        var triedIndicateFallback = false

        while (shouldContinue() && gatt.isConnected()) {
            val now = Clock.System.now().toEpochMilliseconds()
            // Between two Control exchanges is the only safe moment: the loop owns the
            // characteristic, and nothing else is waiting for an indication right now.
            if (sendPendingCalibration(shouldContinue)) {
                lastWriteMs = Clock.System.now().toEpochMilliseconds()
                continue
            }
            if (now - lastWriteMs >= rewriteIntervalMs) {
                requestEgv(short = preferShort)
                lastWriteMs = now
            }
            val packet = gatt.awaitControlNotify(notifyTimeoutMs)
            if (!shouldContinue()) break
            if (packet == null) {
                consecutiveTimeouts++
                G7Log.d(
                    "${G7LogMarkers.SESSION}: Control notify timeout ${notifyTimeoutMs}ms " +
                        "n=$consecutiveTimeouts — re-request EGV",
                )
                // After a few short-form misses, try CRC form once (Ob1 length 3).
                if (consecutiveTimeouts >= 2) preferShort = false
                // Silent NOTIFY accept but no traffic → Ob1 INDICATE.
                if (consecutiveTimeouts >= 2 && !triedIndicateFallback) {
                    triedIndicateFallback = true
                    try {
                        G7Log.w(
                            "${G7LogMarkers.SESSION}: Control quiet after INDICATE — try NOTIFY",
                        )
                        gatt.enableControlNotifications()
                        g7Sleep(CCCD_SETTLE_MS)
                    } catch (t: Throwable) {
                        G7Log.w(
                            "${G7LogMarkers.SESSION}: Control INDICATE fallback failed: ${t.message}",
                        )
                    }
                }
                // After prolonged silence with new-sensor request: try SessionStart once (no 0x24).
                if (consecutiveTimeouts >= 3 &&
                    requestNewSensorStart &&
                    !sessionStartAttempted &&
                    gatt.isConnected()
                ) {
                    performSessionStart(reason = "egv_timeout_new_start", shouldContinue = shouldContinue)
                    requestEgv(short = preferShort)
                    lastWriteMs = Clock.System.now().toEpochMilliseconds()
                    continue
                }
                requestEgv(short = preferShort)
                lastWriteMs = Clock.System.now().toEpochMilliseconds()
                continue
            }
            consecutiveTimeouts = 0
            preferShort = true
            handleControlPacket(packet, shouldContinue)
        }
        G7Log.i("${G7LogMarkers.SESSION}: Control/EGV loop exit")
    }

    /**
     * Finite initial poll (useful for tests / one-shot). Prefer [run] after auth in production path.
     *
     * @return true if at least one Control EGV packet was seen or warm-up reported healthy.
     */
    fun runInitialPoll(maxRounds: Int = 6, stepTimeoutMs: Long = 20_000L): Boolean {
        if (!gatt.isConnected()) {
            G7Log.e("${G7LogMarkers.ERROR}: EGV GATT not connected")
            return false
        }
        // Control is INDICATE on ONE+/G7 (xDrip libkeks reference); NOTIFY made the peer drop.
        gatt.enableControlIndications()
        if (!g7Sleep(CCCD_SETTLE_MS)) return false
        // Juggluco/xDrip GET_DATA: 0x4E first (same as [run]).
        writeEgvRequest(preferShort = true)
        var gotPacket = false
        var deliveredGlucose = false
        for (round in 0 until maxRounds) {
            val preferShort = round % 2 == 0
            if (round > 0) writeEgvRequest(preferShort = preferShort)
            val packet = gatt.awaitControlNotify(stepTimeoutMs) ?: continue
            gotPacket = true
            if (G7SessionStartRx.parse(packet) != null) continue
            if (G7SessionStopRx.parse(packet) != null) continue
            if (G7TransmitterTimeRx.parse(packet) != null) continue
            val parsed = G7GlucoseParser.parseControlPacket(packet) ?: continue
            val warmup = G7CalibrationMapper.toWarmupState(
                state = parsed.calibration,
                sessionAgeSeconds = parsed.sessionAgeSeconds,
                warmupMs = warmupMs(),
                stateCode = parsed.stateCode,
            )
            onWarmup(warmup)
            val sample = parsed.sample
            if (parsed.usable && sample != null) {
                onGlucose(sample)
                deliveredGlucose = true
                break
            }
            if (warmup.phase == G7WarmupState.Phase.WARMING) return true
            if (warmup.phase == G7WarmupState.Phase.FAILED) return false
        }
        return deliveredGlucose || gotPacket
    }

    /**
     * Hand the waiting fingerstick to the sensor, and wait for what it says about it.
     *
     * Returns true when a calibration was actually written, so the caller re-arms its own EGV
     * request: the exchange has used the Control characteristic in the middle of the cycle.
     *
     * The checks of [G7CalibrationGate] run again here ([calibrationSendCheck]): the sensor may
     * have gone back to warm-up, the last reading may be old, or glucose may now change fast. A
     * value that fails them, or is too old or out of range, is dropped before any write and
     * reported as [G7CalibrationOutcome.NotSent]: it is never kept for later, because an old
     * value sent to a sensor that lines it up with its own history is worse than no calibration.
     * Only a value that was written can end as "unknown".
     */
    private fun sendPendingCalibration(shouldContinue: () -> Boolean): Boolean {
        val queue = calibrationQueue ?: return false
        val waiting = queue.peek() ?: return false
        val now = Clock.System.now().toEpochMilliseconds()
        if (dropIfNotAllowed(queue, waiting, now)) return false
        val dexTime = G7CalibrationQueue.dexTimeForBlood(
            bloodAtMs = waiting.bloodAtMs,
            nowMs = now,
            lastDexTimeSeconds = lastDexTimeSeconds,
            lastDexTimeAtMs = lastDexTimeAtMs,
        )
        if (dexTime == null) {
            if (waiting.bloodAtMs != waitingForDexTimeAtMs) {
                waitingForDexTimeAtMs = waiting.bloodAtMs
                G7Log.i("${G7LogMarkers.SESSION}: calibration waiting — transmitter time unknown")
            }
            return false
        }
        // Taken only if it is still the value that was checked: a sensor change may have cleared it.
        if (!queue.take(waiting)) return false
        val pending = waiting
        val packet = G7CalibrateTx.build(pending.glucoseMgdl, dexTime)
        if (packet == null) {
            reportNotSent(G7CalibrationOutcome.NotSent.Reason.OUT_OF_RANGE)
            return false
        }
        // The state read right after is for this value. An earlier one is not followed any more.
        calibrationFollowed = true
        onCalibrationWrite(pending.glucoseMgdl, pending.bloodAtMs, dexTime)
        try {
            gatt.writeControl(packet)
            G7Log.i(
                "${G7LogMarkers.SESSION}: wrote CalibrateTx opcode=0x34 " +
                    "glucose=${pending.glucoseMgdl} dexTime=$dexTime",
            )
        } catch (t: Throwable) {
            // The write may have reached the sensor before it failed, so this is "unknown", not "not sent".
            G7Log.e("${G7LogMarkers.ERROR}: calibration write failed: ${t.message}", t)
            onCalibrationResult(null)
            return false
        }
        awaitCalibrationReply(shouldContinue)
        readCalibrationState(pending.glucoseMgdl, dexTime, shouldContinue)
        return true
    }

    /** Why [pending] must not be written now, or null when it may. */
    private fun notAllowed(pending: G7CalibrationQueue.Pending, nowMs: Long): G7CalibrationOutcome.NotSent.Reason? {
        if (G7CalibrationQueue.isTooOld(pending.bloodAtMs, nowMs)) return G7CalibrationOutcome.NotSent.Reason.TOO_OLD
        val refusal = calibrationSendCheck(pending.glucoseMgdl, pending.bloodAtMs, nowMs) ?: return null
        return G7CalibrationOutcome.NotSent.Reason.of(refusal)
    }

    /** Takes [waiting] out of the queue and reports it as not sent when it must not go out now. */
    private fun dropIfNotAllowed(queue: G7CalibrationQueue, waiting: G7CalibrationQueue.Pending, nowMs: Long): Boolean {
        val reason = notAllowed(waiting, nowMs) ?: return false
        if (queue.take(waiting)) reportNotSent(reason)
        return true
    }

    private fun reportNotSent(reason: G7CalibrationOutcome.NotSent.Reason) {
        G7Log.w("${G7LogMarkers.SESSION}: calibration dropped before the write — $reason")
        onCalibrationNotSent(reason)
    }

    /**
     * Read the calibration state again for a value the sensor took in an earlier connection and
     * was still working in. Once per connection, after the reading and before the backfill, like a
     * waiting value: the sensor ends the connection right after the backfill.
     */
    private fun followCalibration(shouldContinue: () -> Boolean) {
        if (calibrationFollowed) return
        calibrationFollowed = true
        val sent = takeCalibrationToFollow() ?: return
        readCalibrationState(sent.glucoseMgdl, sent.dexTimeSeconds, shouldContinue)
    }

    /**
     * Ask the sensor for its calibration state (0x32) and report it.
     *
     * Never sends the value again, whatever comes back: a sensor keeps every calibration it takes,
     * so a second copy cannot be undone. A sensor that does not answer changes nothing.
     */
    private fun readCalibrationState(sentGlucoseMgdl: Int, sentDexTimeSeconds: Int, shouldContinue: () -> Boolean) {
        if (!shouldContinue() || !gatt.isConnected()) return
        try {
            gatt.writeControl(G7CalibrationBoundsRx.request())
        } catch (t: Throwable) {
            G7Log.w("${G7LogMarkers.SESSION}: calibration state request failed: ${t.message}")
            return
        }
        for (attempt in 0 until CALIBRATION_REPLY_ROUNDS) {
            if (!shouldContinue() || !gatt.isConnected()) return
            val packet = gatt.awaitControlNotify(CALIBRATION_REPLY_TIMEOUT_MS) ?: break
            val bounds = G7CalibrationBoundsRx.parse(packet)
            if (bounds == null) {
                handleControlPacket(packet, shouldContinue)
                continue
            }
            val matches = bounds.matches(sentGlucoseMgdl, sentDexTimeSeconds)
            G7Log.i(
                "${G7LogMarkers.SESSION}: calibration state last=${bounds.lastGlucoseMgdl} " +
                    "at=${bounds.lastCalibrationTimeSeconds} processing=${bounds.processing} " +
                    "permitted=${bounds.calibrationsPermitted} matchesSent=$matches",
            )
            onCalibrationState(bounds, matches)
            return
        }
        G7Log.i("${G7LogMarkers.SESSION}: no calibration state answer")
    }

    /**
     * Wait for the answer (0x34 echo, or 0x35), letting anything else through on the way.
     *
     * The sensor may well send a glucose packet before it answers, and dropping it here would lose a
     * reading, so every other packet keeps going through the normal handling.
     */
    private fun awaitCalibrationReply(shouldContinue: () -> Boolean) {
        for (attempt in 0 until CALIBRATION_REPLY_ROUNDS) {
            if (!shouldContinue() || !gatt.isConnected()) break
            val reply = gatt.awaitControlNotify(CALIBRATION_REPLY_TIMEOUT_MS) ?: break
            val parsed = G7CalibrateRx.parse(reply)
            if (parsed == null) {
                handleControlPacket(reply, shouldContinue)
                continue
            }
            G7Log.i(
                "${G7LogMarkers.SESSION}: CalibrateRx form=${parsed.form} result=0x${parsed.result.toString(16)} " +
                    "accepted=${parsed.accepted()} msg=${parsed.message()}",
            )
            onCalibrationResult(parsed)
            return
        }
        G7Log.w("${G7LogMarkers.SESSION}: no CalibrateRx — the sensor did not answer the calibration")
        onCalibrationResult(null)
    }

    private fun applyTransmitterTime(rx: G7TransmitterTimeRx) {
        lastDexTimeSeconds = rx.currentTimeSeconds
        lastDexTimeAtMs = Clock.System.now().toEpochMilliseconds()
        val age = rx.sessionAgeSeconds()
        G7Log.d(
            "${G7LogMarkers.SESSION}: TransmitterTimeRx current=${rx.currentTimeSeconds} " +
                "sessionStart=${rx.sessionStartTimeSeconds} inProgress=${rx.sessionInProgress()} " +
                "ageSec=$age status=0x${rx.statusByte.toString(16)}",
        )
        if (rx.sessionInProgress()) {
            val startMs = rx.realSessionStartEpochMs()
            if (startMs != null) {
                val warmup = G7WarmupClock.warmingFromStart(
                    startEpochMs = startMs,
                    durationMs = warmupMs(),
                    nowMs = Clock.System.now().toEpochMilliseconds(),
                    message = "tx_time_session",
                )
                onWarmup(warmup)
            }
        }
    }

    private fun performSessionStart(reason: String, shouldContinue: () -> Boolean) {
        if (sessionStartAttempted) return
        sessionStartAttempted = true
        if (!gatt.isConnected() || !shouldContinue()) return
        // A new sensor session starts with a warm-up: a value confirmed before it does not belong to it.
        if (calibrationQueue?.take() != null) reportNotSent(G7CalibrationOutcome.NotSent.Reason.SENSOR_CHANGED)

        val payload = G7SessionStartTx.build(
            dexTimeSeconds = lastDexTimeSeconds,
            startTimeEpochMs = Clock.System.now().toEpochMilliseconds(),
        )
        try {
            gatt.writeControl(payload)
            G7Log.i(
                "${G7LogMarkers.SESSION}: wrote SessionStartTx opcode=0x26 " +
                    "dexTime=$lastDexTimeSeconds reason=$reason",
            )
        } catch (t: Throwable) {
            val msg = t.message ?: "G7_SESSION_START_WRITE_FAILED"
            G7Log.e("${G7LogMarkers.ERROR}: $msg", t)
            onError(msg, false)
            return
        }

        val packet = gatt.awaitControlNotify(SESSION_START_TIMEOUT_MS)
        if (packet == null) {
            G7Log.w(
                "${G7LogMarkers.SESSION}: SessionStartRx timeout — continuing EGV",
            )
            return
        }

        val rx = G7SessionStartRx.parse(packet)
        if (rx == null) {
            // Could be an EGV that arrived first — process it and continue.
            G7Log.i(
                "${G7LogMarkers.SESSION}: SessionStart await got non-0x27; handling as Control",
            )
            handleControlPacket(packet, shouldContinue)
            return
        }

        if (rx.transmitterTime != 0 && rx.transmitterTime != G7SessionStartRx.INVALID_TIME) {
            lastDexTimeSeconds = rx.transmitterTime
            lastDexTimeAtMs = Clock.System.now().toEpochMilliseconds()
        }

        when {
            rx.isOkay() -> G7Log.i(
                "${G7LogMarkers.SESSION}: SessionStartRx OK info=${rx.info} msg=${rx.message()} " +
                    "sessionStart=${rx.sessionStartTime} txTime=${rx.transmitterTime}",
            )
            rx.isAlreadyStarted() -> G7Log.i(
                "${G7LogMarkers.SESSION}: SessionStartRx already started — continuing EGV",
            )
            rx.isFubar() -> {
                G7Log.e(
                    "${G7LogMarkers.ERROR}: SessionStartRx fubar ${rx.message()}",
                )
                onError("G7_SESSION_START_FUBAR: ${rx.message()}", false)
            }
            else -> G7Log.w(
                "${G7LogMarkers.SESSION}: SessionStartRx status=${rx.status} info=${rx.info} " +
                    "msg=${rx.message()} — continuing EGV",
            )
        }
    }

    private fun performBackfill(shouldContinue: () -> Boolean) {
        if (!shouldContinue() || !gatt.isConnected()) return
        try {
            G7BackfillSession(
                gatt = gatt,
                onGlucose = onGlucose,
                onError = onError,
            ).runOnce(
                currentDexTimeSeconds = lastDexTimeSeconds,
                shouldContinue = shouldContinue,
            )
        } catch (t: Throwable) {
            val msg = t.message ?: "G7_BACKFILL_FAILED"
            G7Log.e("${G7LogMarkers.ERROR}: $msg", t)
            onError(msg, false)
        }
    }

    /** Writes the EGV request; false when the write failed. */
    private fun writeEgvRequest(preferShort: Boolean): Boolean {
        val payload = if (preferShort) {
            G7EGlucoseTx.requestShort()
        } else {
            G7EGlucoseTx.requestWithCrc()
        }
        return try {
            gatt.writeControl(payload)
            G7Log.d(
                "${G7LogMarkers.SESSION}: wrote EGlucoseTx short=$preferShort " +
                    "opcode=0x${(G7EGlucoseTx.OPCODE.toInt() and 0xff).toString(16)}",
            )
            true
        } catch (t: Throwable) {
            val msg = t.message ?: "G7_CONTROL_WRITE_FAILED"
            G7Log.e("${G7LogMarkers.ERROR}: $msg", t)
            onError(msg, false)
            false
        }
    }

    private fun handleControlPacket(packet: ByteArray, shouldContinue: () -> Boolean) {
        G7TransmitterTimeRx.parse(packet)?.let { rx ->
            applyTransmitterTime(rx)
            return
        }

        // A late answer to 0x52 is still good.
        G7ExtendedVersionRx.parse(packet)?.let { info ->
            reportSensorInfo(info)
            return
        }

        G7SessionStopRx.parse(packet)?.let { rx ->
            G7Log.d(
                "${G7LogMarkers.SESSION}: late SessionStopRx status=${rx.status} ok=${rx.isOkay()}",
            )
            if (rx.transmitterTime != 0) {
                lastDexTimeSeconds = rx.transmitterTime
                lastDexTimeAtMs = Clock.System.now().toEpochMilliseconds()
            }
            return
        }

        G7SessionStartRx.parse(packet)?.let { rx ->
            G7Log.d(
                "${G7LogMarkers.SESSION}: late SessionStartRx info=${rx.info} msg=${rx.message()}",
            )
            if (rx.transmitterTime != 0 && rx.transmitterTime != G7SessionStartRx.INVALID_TIME) {
                lastDexTimeSeconds = rx.transmitterTime
                lastDexTimeAtMs = Clock.System.now().toEpochMilliseconds()
            }
            return
        }

        val parsed = G7GlucoseParser.parseControlPacket(packet)
        if (parsed == null) {
            val op = if (packet.isNotEmpty()) packet[0].toInt() and 0xff else -1
            G7Log.d(
                "${G7LogMarkers.SESSION}: Control packet ignored opcode=0x${op.toString(16)} len=${packet.size}",
            )
            return
        }

        if (parsed.calibration == G7CalibrationState.Stopped ||
            parsed.calibration == G7CalibrationState.SensorStopped
        ) {
            if (requestNewSensorStart && !sessionStartAttempted && shouldContinue()) {
                performSessionStart(
                    reason = "calibration=${parsed.calibration.name}",
                    shouldContinue = shouldContinue,
                )
            }
        }

        parsed.sessionAgeSeconds?.takeIf { it > 0 }?.let { age ->
            lastDexTimeSeconds = age
            lastDexTimeAtMs = Clock.System.now().toEpochMilliseconds()
        }

        reportSensorState(parsed, atMs = Clock.System.now().toEpochMilliseconds())

        val sample = parsed.sample
        if (parsed.usable && sample != null) {
            G7Log.d(
                "${G7LogMarkers.BG}: mgdl=${sample.mgdl} ts=${sample.timestampMs} " +
                    "cal=${parsed.calibration.name} op=0x${parsed.opcode.toString(16)} flags=${flagsHex(parsed)}",
            )
            onGlucose(sample)
            // A waiting fingerstick goes out now, before the backfill: this message has just given
            // the transmitter clock, and the sensor ends the connection right after the backfill.
            // Sent after it, the write met a link that was already closing and the value was lost.
            sendPendingCalibration(shouldContinue)
            followCalibration(shouldContinue)
            // Before the backfill: the sensor closes the link about 3 s after it and did not answer
            // 0x52 in that time (field log 2026-12-16, a 15-day sensor kept as a 10-day one).
            maybeAskSensorInfo(shouldContinue)
            maybeBackfillAfterEgv(shouldContinue)
        } else {
            G7Log.d(
                "${G7LogMarkers.WARMUP}: egv cal=${parsed.calibration.name} state=${stateHex(parsed)} usable=false " +
                    "displayOnly=${parsed.glucoseIsDisplayOnly} flags=${flagsHex(parsed)} " +
                    "age=${parsed.ageSeconds} sessionAge=${parsed.sessionAgeSeconds}",
            )
            // A warming sensor has no backfill to send and keeps the link open: a good time to ask.
            // Only then: no calibration can wait for its answer during the warm-up.
            if (parsed.calibration.warmingUp()) {
                maybeAskSensorInfo(shouldContinue)
                // After the ask, so a real answer comes first. The driver keeps the guess only when there is none.
                G7ExtendedVersionRx.fromWarmup(parsed.opcode, parsed.calibration, parsed.sessionAgeSeconds)?.let {
                    onLongWarmup(it)
                    repeatWarmupIfLengthChanged()
                }
            }
        }
    }

    /** Tells what the glucose message [egv] says about the sensor. [atMs] is the time the message came. */
    private fun reportSensorState(egv: G7GlucoseParser.ParsedEgv, atMs: Long) {
        val length = warmupMs()
        warmupReport = if (egv.calibration.inWarmup()) WarmupReport(egv, atMs, length) else null
        onWarmup(
            G7CalibrationMapper.toWarmupState(
                state = egv.calibration,
                nowMs = atMs,
                sessionAgeSeconds = egv.sessionAgeSeconds,
                warmupMs = length,
                stateCode = egv.stateCode,
            ).copy(sensorStartEpochMs = G7SensorStart.fromEgv(egv.opcode, egv.sessionAgeSeconds, atMs))
        )
    }

    /**
     * The sensor says how long it warms up only after its first message, which was reported with the default length. The
     * next message comes five minutes later, and the end of the warm-up was wrong until then. So the same message is
     * reported again, with the time it came, when the length is another one.
     */
    private fun repeatWarmupIfLengthChanged() {
        warmupReport?.takeIf { it.warmupMs != warmupMs() }?.let { reportSensorState(it.egv, it.atMs) }
    }

    /** The state byte as sent, so a state without a name can be read out of a log. */
    private fun stateHex(parsed: G7GlucoseParser.ParsedEgv): String =
        parsed.stateCode?.let { "0x" + it.toString(16).padStart(2, '0') } ?: "-"

    private fun flagsHex(parsed: G7GlucoseParser.ParsedEgv): String =
        parsed.flags?.let { "0x" + it.toString(16).padStart(2, '0') } ?: "-"

    /** Juggluco askbackfill after first glucose when dex time is known. */
    private fun maybeBackfillAfterEgv(shouldContinue: () -> Boolean) {
        if (backfillAttempted) return
        if (lastDexTimeSeconds < 1) return
        backfillAttempted = true
        performBackfill(shouldContinue)
    }

    /**
     * Ask the sensor how long its session and its warm-up last (0x52), once per connection, after a
     * reading: then the link is known to work and the reading is safe. A good reading asks before
     * the backfill, a warm-up reading asks at once.
     *
     * A G7 15-day sensor lasts 15 days, not 10, so without this its end and its expiry alarm come
     * 5 days early. A sensor that does not answer changes nothing; the driver caps the tries per
     * sensor, so a sensor that does not like the request is not asked on every connection.
     * Every other packet that arrives meanwhile keeps going through the normal handling.
     */
    private fun maybeAskSensorInfo(shouldContinue: () -> Boolean) {
        if (sensorInfoAsked) return
        if (!askSensorInfo()) return
        sensorInfoAsked = true
        if (!shouldContinue() || !gatt.isConnected()) return
        onSensorInfoAsked()
        try {
            gatt.writeControl(G7ExtendedVersionRx.request())
            G7Log.i("${G7LogMarkers.SESSION}: wrote ExtendedVersionTx opcode=0x52")
        } catch (t: Throwable) {
            G7Log.w("${G7LogMarkers.SESSION}: sensor info request failed: ${t.message}")
            return
        }
        for (attempt in 0 until CALIBRATION_REPLY_ROUNDS) {
            if (!shouldContinue() || !gatt.isConnected()) return
            val packet = gatt.awaitControlNotify(SENSOR_INFO_REPLY_TIMEOUT_MS) ?: break
            val info = G7ExtendedVersionRx.parse(packet)
            if (info == null) {
                handleControlPacket(packet, shouldContinue)
                continue
            }
            reportSensorInfo(info)
            return
        }
        G7Log.i("${G7LogMarkers.SESSION}: no sensor info answer")
    }

    private fun reportSensorInfo(info: G7ExtendedVersionRx) {
        G7Log.i(
            "${G7LogMarkers.SESSION}: sensor info sessionLength=${info.sessionLengthSeconds}s " +
                "warmup=${info.warmupSeconds}s",
        )
        onSensorInfo(info)
        repeatWarmupIfLengthChanged()
    }

    companion object {
        const val CCCD_SETTLE_MS: Long = 200L

        /**
         * EGV requests that fail in a row before the link counts as gone. One can fail while the stack is
         * busy; three in a row (about 20 s with the 10 s notify wait) is no busy stack.
         */
        const val MAX_FAILED_EGV_WRITES: Int = 3
        const val DEFAULT_NOTIFY_TIMEOUT_MS: Long = 10_000L
        const val DEFAULT_REWRITE_INTERVAL_MS: Long = 5 * 60_000L
        const val SESSION_START_TIMEOUT_MS: Long = 15_000L
        const val SESSION_STOP_TIMEOUT_MS: Long = 15_000L
        /** xDrip `SessionStopTxMessage.postExecuteGuardTime`. */
        const val SESSION_STOP_GUARD_MS: Long = 1_000L

        /** Per-wait for the calibration answer, and for the calibration state. */
        const val CALIBRATION_REPLY_TIMEOUT_MS: Long = 10_000L

        /** How many packets may arrive before the answer — a glucose packet often comes first. */
        const val CALIBRATION_REPLY_ROUNDS: Int = 3

        /**
         * Per-wait for the 0x52 answer. It comes before the backfill, so a sensor that does not answer must not
         * keep the link until the sensor closes it. A real 15-day sensor answered at once (2026-12-16).
         */
        const val SENSOR_INFO_REPLY_TIMEOUT_MS: Long = 2_000L
    }
}
