package app.aaps.plugins.dexcomg7.driver.session

import app.aaps.plugins.dexcomg7.driver.G7GlucoseSample
import app.aaps.plugins.dexcomg7.driver.G7Log
import app.aaps.plugins.dexcomg7.driver.G7LogMarkers
import app.aaps.plugins.dexcomg7.driver.g7Sleep
import app.aaps.plugins.dexcomg7.driver.gatt.G7GattClient
import app.aaps.plugins.dexcomg7.driver.parse.G7BackFillControlRx
import app.aaps.plugins.dexcomg7.driver.parse.G7BackFillStream
import app.aaps.plugins.dexcomg7.driver.parse.G7BackFillTx
import kotlin.time.Clock

/**
 * Short history pull after session up — G7/ONE+ BackFillTxMessage2 path.
 *
 * Sequence: enable ProbablyBackfill notify → write Control 0x59 window →
 * collect stream → decode → [onGlucose].
 *
 * ⚠️ ASYNC IMPACT: Blocks bleExecutor (Control + backfill awaits). [shouldContinue]
 * false / GATT disconnect must unblock both queues.
 *
 * Provenance: Ob1G5StateMachine.backFillIfNeeded / monitorBackFill / BackFillStream
 * at pin `1e86d9a2a52577ed2c30fbf7b69d75fd56e6918f` (GPL-3.0).
 */
class G7BackfillSession(
    private val gatt: G7GattClient,
    private val onGlucose: (G7GlucoseSample) -> Unit = {},
    private val onError: (String, Boolean) -> Unit = { _, _ -> },
) {

    /**
     * @param currentDexTimeSeconds from TransmitterTime (required > 0)
     * @return number of samples delivered
     */
    fun runOnce(
        currentDexTimeSeconds: Int,
        shouldContinue: () -> Boolean,
        lookbackMs: Long = DEFAULT_LOOKBACK_MS,
    ): Int {
        if (!gatt.isConnected() || !shouldContinue()) return 0
        if (currentDexTimeSeconds < 1) {
            G7Log.w(
                "${G7LogMarkers.SESSION}: backfill skipped — no dexTime",
            )
            return 0
        }

        val lookbackSec = (lookbackMs / 1000L).toInt().coerceAtLeast(1)
        val endDex = currentDexTimeSeconds
        val startDex = (currentDexTimeSeconds - lookbackSec).coerceAtLeast(1)
        if (startDex >= endDex) {
            G7Log.w(
                "${G7LogMarkers.SESSION}: backfill skipped — empty window",
            )
            return 0
        }

        try {
            gatt.enableBackfillNotifications()
        } catch (t: Throwable) {
            val msg = t.message ?: "G7_BACKFILL_CCCD_FAILED"
            G7Log.e("${G7LogMarkers.ERROR}: $msg", t)
            onError(msg, false)
            return 0
        }
        if (!g7Sleep(CCCD_SETTLE_MS)) return 0

        val tx = G7BackFillTx.build(startDex, endDex)
        try {
            gatt.writeControl(tx)
            G7Log.i(
                "${G7LogMarkers.SESSION}: wrote BackFillTx2 opcode=0x59 " +
                    "start=$startDex end=$endDex",
            )
        } catch (t: Throwable) {
            val msg = t.message ?: "G7_BACKFILL_WRITE_FAILED"
            G7Log.e("${G7LogMarkers.ERROR}: $msg", t)
            onError(msg, false)
            return 0
        }

        // Optional Control ACK (same opcode 0x59).
        val ack = gatt.awaitControlNotify(ACK_TIMEOUT_MS)
        if (ack != null && G7BackFillControlRx.isAck(ack)) {
            G7Log.d("${G7LogMarkers.SESSION}: BackFillControlRx ACK")
        } else if (ack != null) {
            G7Log.d(
                "${G7LogMarkers.SESSION}: backfill Control notify non-ACK op=0x" +
                    (ack[0].toInt() and 0xff).toString(16),
            )
        }

        val stream = G7BackFillStream()
        val deadline = Clock.System.now().toEpochMilliseconds() + COLLECT_TIMEOUT_MS
        var lastPacketMs = 0L
        // What went wrong while collecting, if anything. Thrown again only after the records already
        // received are delivered: a failure must not throw away readings we have in hand.
        var collectFailure: Throwable? = null
        try {
            while (shouldContinue() && gatt.isConnected() && Clock.System.now().toEpochMilliseconds() < deadline) {
                val wait = if (stream.hasData()) QUIET_TIMEOUT_MS else 1_000L
                val packet = gatt.awaitBackfillNotify(wait)
                // Kept before the stop check: a packet that arrived just as the link dropped is a
                // real record, and it used to be thrown away here.
                if (packet != null) {
                    stream.pushG7(packet)
                    lastPacketMs = Clock.System.now().toEpochMilliseconds()
                    G7Log.d(
                        "${G7LogMarkers.SESSION}: backfill chunk ${packet.size}b total=${stream.byteCount()}",
                    )
                }
                if (!shouldContinue()) break
                if (packet == null &&
                    stream.hasData() && lastPacketMs > 0L &&
                    Clock.System.now().toEpochMilliseconds() - lastPacketMs >= QUIET_TIMEOUT_MS
                ) {
                    break
                }
            }
        } catch (t: Throwable) {
            collectFailure = t
        }
        // The link dropped in the middle of the backfill. The sensor does not always get to the end
        // of it, but every packet that arrived before the drop is already in the client's queue, in
        // front of its disconnect marker. Take those too, so they are stored now and not only at
        // the next connection. PR 5397 flushes its backfill buffer on disconnect for the same reason.
        if (!gatt.isConnected()) {
            val drained = drainAfterLinkDrop(stream)
            if (drained > 0) {
                G7Log.i(
                    "${G7LogMarkers.SESSION}: backfill link dropped, kept $drained queued packet(s), " +
                        "total=${stream.byteCount()}b",
                )
            }
        }

        val nowMs = Clock.System.now().toEpochMilliseconds()
        val samples = stream.decode(currentDexTimeSeconds, nowMs)
        for (sample in samples) {
            G7Log.d(
                "${G7LogMarkers.BG}: backfill mgdl=${sample.mgdl} ts=${sample.timestampMs}",
            )
            onGlucose(sample)
        }
        G7Log.i(
            "${G7LogMarkers.SESSION}: backfill done samples=${samples.size} bytes=${stream.byteCount()}",
        )
        collectFailure?.let { throw it }
        return samples.size
    }

    /**
     * Reads what is still queued after the link dropped, without waiting for anything new: the
     * queue ends with the client's disconnect marker, which reads as null.
     *
     * @return the number of packets taken.
     */
    private fun drainAfterLinkDrop(stream: G7BackFillStream): Int {
        var taken = 0
        while (taken < MAX_DRAIN_PACKETS) {
            val packet = try {
                gatt.awaitBackfillNotify(DRAIN_POLL_MS)
            } catch (_: Throwable) {
                null
            } ?: break
            stream.pushG7(packet)
            taken++
        }
        return taken
    }

    companion object {
        const val CCCD_SETTLE_MS: Long = 200L
        const val ACK_TIMEOUT_MS: Long = 5_000L
        const val COLLECT_TIMEOUT_MS: Long = 15_000L
        const val QUIET_TIMEOUT_MS: Long = 3_000L

        /** The drain after a link drop only reads what is queued, so it waits next to nothing. */
        const val DRAIN_POLL_MS: Long = 1L

        /** The GATT client queues at most 64 backfill packets, so this is never the limit in practice. */
        const val MAX_DRAIN_PACKETS: Int = 64
        /** Short window (Ob1 G5 default 3 h; G7 allows 24 h). */
        const val DEFAULT_LOOKBACK_MS: Long = 3L * 60L * 60L * 1000L
    }
}
