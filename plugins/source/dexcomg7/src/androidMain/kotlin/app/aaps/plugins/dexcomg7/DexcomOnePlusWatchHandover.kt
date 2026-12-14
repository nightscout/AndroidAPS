package app.aaps.plugins.dexcomg7

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.plugins.dexcomg7.keys.DexcomOnePlusBooleanKey
import app.aaps.plugins.dexcomoneplus.OnePlusDisplaySlot
import app.aaps.plugins.dexcomoneplus.OnePlusGlucoseSample
import app.aaps.plugins.dexcomoneplus.identity.OnePlusStoredSession
import app.aaps.plugins.dexcomoneplus.pairing.OnePlusPairingCerts
import app.aaps.plugins.dexcomoneplus.session.OnePlusAuthRefusals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlin.concurrent.Volatile
import kotlin.time.Clock

/**
 * How a phone sends direct-to-watch messages to its watch.
 *
 * On Android that is the Wear OS data layer. A host without a watch link returns no transport, and
 * the feature is then not offered at all.
 */
fun interface DexcomOnePlusWatchTransport {

    fun send(message: EventData.CgmWatchDirect)
}

/** What the watch last said about its own sensor connection, and when. */
data class DexcomOnePlusWatchReport(val status: EventData.CgmWatchStatus, val receivedAtMs: Long)

/**
 * Direct-to-watch, phone side. When it is on, the watch gets the pairing code and the address of the
 * PRODUCTION sensor and connects to it itself, in the sensor's watch slot. The phone's own link is
 * not touched, and the phone stays the master:
 *
 * - only the production sensor is handed over, never the pre-soak one;
 * - after a promotion the new production sensor is sent again ([resend]);
 * - turning the switch off, or a production sensor that is gone or changed, sends an inactive
 *   message, so the watch lets the old sensor go;
 * - it is offered only while this phone holds the phone slot of the sensor (it has a key for it).
 *
 * Messages to the watch can be lost (out of range, watch app restarting), so the wanted state is
 * sent again whenever the watch asks for data, and whenever the watch reports a state that does not
 * match it, at most once a minute.
 *
 * The watch's readings come back here only when the user lets the loop use them
 * ([DexcomOnePlusBooleanKey.WatchReadingsToLoop]). Each one is checked
 * ([DexcomOnePlusIngest.mayFeedLoopFromWatch]) before it goes to [onWatchReadings].
 *
 * Behaviour follows `G7WatchHandover` in nightscout/AndroidAPS pull request 5397 by t1dude.
 *
 * @param transport null on a phone without a watch link, which makes every call here a no-op.
 * @param productionSession reads the production slot's stored sensor, live, on every call.
 * @param productionRefusals reads the production slot's refusals in a row, live, on every call.
 * @param pairingCerts reads the phone's certificates for a first pairing, live, on every call.
 * @param wearPluginEnabled whether the Wear plugin is on. Without it no message reaches a watch, so
 *   the feature is not offered (see [isOffered]).
 * @param onWatchReadings gets the watch's readings that passed the checks, for the loop.
 */
class DexcomOnePlusWatchHandover(
    private val preferences: Preferences,
    private val rxBus: RxBus,
    private val aapsLogger: AAPSLogger,
    private val transport: DexcomOnePlusWatchTransport?,
    private val productionSession: () -> OnePlusStoredSession?,
    private val productionRefusals: () -> OnePlusAuthRefusals = { OnePlusAuthRefusals() },
    private val pairingCerts: () -> OnePlusPairingCerts? = { null },
    private val wearPluginEnabled: () -> Boolean = { true },
    private val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val onWatchReadings: (List<OnePlusGlucoseSample>) -> Unit = {},
) {

    private var job: Job? = null

    @Volatile private var lastSent: EventData.CgmWatchDirect? = null

    @Volatile private var lastCorrectionAtMs = 0L

    @Volatile private var lastLoggedWatchReadingAt = 0L

    private val _report = MutableStateFlow<DexcomOnePlusWatchReport?>(null)

    /** The watch's last report, for the Status screen. Null until the watch has said anything. */
    val report: StateFlow<DexcomOnePlusWatchReport?> = _report.asStateFlow()

    /** False on a phone with no watch link. Nothing is ever sent then. */
    val isSupported: Boolean get() = transport != null

    /**
     * Whether the setting and the Status row are shown: a watch link exists and the Wear plugin is on.
     * Read on every call, so turning the Wear plugin on or off shows or hides them at once.
     */
    val isOffered: Boolean get() = isSupported && wearPluginEnabled()

    val isEnabled: Boolean get() = preferences.get(DexcomOnePlusBooleanKey.WatchDirect)

    /** True when the watch sends its readings back and the loop may use them. */
    val readingsToLoop: Boolean get() = preferences.get(DexcomOnePlusBooleanKey.WatchReadingsToLoop)

    /** True when the production sensor can be handed to the watch right now. */
    fun isAvailable(): Boolean = DexcomOnePlusWatchDirectRules.isAvailable(DexcomOnePlusWatchDirectRules.sensorOf(productionSession(), productionRefusals()))

    fun start(scope: CoroutineScope) {
        if (transport == null) return
        job?.cancel()
        job = scope.launch {
            launch { rxBus.toFlow(EventData.CgmWatchStatus::class).collect { onStatus(it) } }
            launch { rxBus.toFlow(EventData.CgmWatchReadings::class).collect { onReadings(it) } }
            // The watch app (re)started, or a watch connected: it may have missed the last message.
            launch { rxBus.toFlow(EventData.ActionResendData::class).collect { resend("watch asked for data") } }
            // The switch, from the Status screen or the settings
            launch { preferences.observe(DexcomOnePlusBooleanKey.WatchDirect).drop(1).collect { resend(if (it) "turned on" else "turned off") } }
            launch {
                preferences.observe(DexcomOnePlusBooleanKey.WatchReadingsToLoop).drop(1)
                    .collect { resend(if (it) "loop uses watch readings" else "loop does not use watch readings") }
            }
            resend("start")
        }
    }

    /**
     * The plugin stops. The watch lets the sensor go: with the plugin off the phone no longer
     * follows the sensor, and the watch must not keep a sensor the phone has stopped caring about.
     */
    fun stop() {
        job?.cancel()
        job = null
        if (transport != null && lastSent?.active == true) send(EventData.CgmWatchDirect(active = false), "plugin stopped")
    }

    /** Sends the wanted state only when it changed: a new sensor, a new key, a sensor gone. */
    fun refresh(reason: String) {
        if (transport == null) return
        val wanted = wanted()
        if (DexcomOnePlusWatchDirectRules.changed(lastSent, wanted)) send(wanted, reason)
    }

    /** Sends the wanted state, also when it did not change (a promotion, a watch that asked). */
    fun resend(reason: String) {
        if (transport == null) return
        send(wanted(), reason)
    }

    private fun wanted(): EventData.CgmWatchDirect =
        DexcomOnePlusWatchDirectRules.wanted(
            isEnabled,
            DexcomOnePlusWatchDirectRules.sensorOf(productionSession(), productionRefusals()),
            readingsToLoop,
            // Read only while the watch is wanted: with the feature off the certificates are not touched
            if (isEnabled) pairingCerts()?.encode() else null,
        )

    private fun send(message: EventData.CgmWatchDirect, reason: String) {
        val link = transport ?: return
        lastSent = message
        // The message's own toString never prints the pairing code or the certificates.
        aapsLogger.info(LTag.BGSOURCE, "DEXCOM_ONEPLUS_WATCH: send ${if (message.active) "on" else "off"} ($reason) $message")
        link.send(message)
    }

    private fun onStatus(status: EventData.CgmWatchStatus) {
        val now = nowMs()
        val previous = _report.value?.status
        _report.value = DexcomOnePlusWatchReport(status, now)
        if (previous?.state != status.state) aapsLogger.info(LTag.BGSOURCE, "DEXCOM_ONEPLUS_WATCH: watch reports ${status.state}")
        // One line per reading the watch took from the sensor itself. A reading the watch missed never
        // shows here, also when the sensor's backfill brings it later: only the newest time is reported.
        // The backfill copy of a reading can be a few seconds newer than the live one: not a new reading.
        val readingAt = status.latestReadingAt
        if (readingAt != null && readingAt - lastLoggedWatchReadingAt > SAME_WATCH_READING_MS) {
            lastLoggedWatchReadingAt = readingAt
            aapsLogger.info(LTag.BGSOURCE, "DEXCOM_ONEPLUS_WATCH: watch read the sensor ts=$readingAt ageS=${(now - readingAt) / 1000}")
        }
        if (DexcomOnePlusWatchDirectRules.shouldCorrect(wanted(), status, lastCorrectionAtMs, now)) {
            lastCorrectionAtMs = now
            resend("watch is out of step")
        }
    }

    /**
     * Readings the watch took itself. Only the ones that pass [DexcomOnePlusIngest.mayFeedLoopFromWatch]
     * go on: the setting is on now (not only when the watch was asked), and they are of the sensor
     * this phone follows. None goes on when the watch's clock does not agree with the phone's
     * ([DexcomOnePlusIngest.watchClockAgrees]).
     */
    private fun onReadings(message: EventData.CgmWatchReadings) {
        val wanted = wanted()
        val now = nowMs()
        if (!DexcomOnePlusIngest.watchClockAgrees(message.sentAt, now)) {
            aapsLogger.warn(LTag.BGSOURCE, "DEXCOM_ONEPLUS_WATCH: ${message.readings.size} readings refused, watch clock sentAt=${message.sentAt} phone=$now")
            return
        }
        val accepted = message.readings.filter {
            DexcomOnePlusIngest.mayFeedLoopFromWatch(wanted.active && wanted.sendReadings, message.address, wanted.address, it.mgdl, it.timestamp, now)
        }
        aapsLogger.info(LTag.BGSOURCE, "DEXCOM_ONEPLUS_WATCH: ${message.readings.size} readings from the watch, ${accepted.size} may feed the loop")
        if (accepted.isEmpty()) return
        onWatchReadings(accepted.map { OnePlusGlucoseSample(it.mgdl, it.timestamp, it.slopeMgdlPerMin, sequence = null, displaySlot = OnePlusDisplaySlot.WATCH) })
    }

    private companion object {

        /** Two reading times from the watch that are closer than this are the same reading. */
        const val SAME_WATCH_READING_MS = 60_000L
    }
}
