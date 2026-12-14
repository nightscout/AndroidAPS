package app.aaps.plugins.dexcomg7

import app.aaps.core.interfaces.alerts.Alert
import app.aaps.core.interfaces.alerts.AlertLifetime
import app.aaps.core.interfaces.alerts.Alerts
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.keys.interfaces.TextRef.Companion.withArgs
import app.aaps.core.ui.CoreUiStrings
import app.aaps.plugins.dexcomg7.keys.DexcomOnePlusLongKey
import dev.zacsweers.metro.Inject
import kotlin.math.abs

/**
 * Raises and ends the alerts of the sensor ([DexcomOnePlusAlertKind]) from its state ([CgmSensorAlertState]).
 *
 * [update] is called about every minute and after each event of the driver, always with the state of now. Two sorts:
 * - Failed, ended and "no usable value" last as long as the state does ([AlertLifetime.CONDITION]). The time they
 *   began is kept in [DexcomOnePlusLongKey], so after an app restart it is the same alert, and a silence still holds.
 * - The others are messages that end when the user answers them ([AlertLifetime.EVENT]). What was answered is kept, so
 *   the message does not come back a minute later. One that was not answered comes again after an app restart.
 *
 * Not thread safe on its own: the plugin calls it under one lock.
 */
@Inject
class DexcomOnePlusAlertRaiser(
    // A provider: the alert core reaches the plugins, and a plugin uses this class
    private val alerts: () -> Alerts,
    private val preferences: Preferences,
    private val dateUtil: DateUtil
) {

    /** The warm-up whose message the user has answered. In memory: a warm-up is not reported again after a restart. */
    private var warmupDoneAnswered = 0L

    /**
     * @param sensorAnswered the sensor has said something since the plugin started, or there is no sensor. Until then
     *   "nothing to report" only means that nothing is known yet, and the kept times stay.
     * @param preSoakReadyAtMs the pre-soak sensor is ready since then, null when there is none or it is not ready.
     * @param preSoakStartedAtMs when the pre-soak sensor was applied. It names that sensor, also after a restart.
     */
    internal fun update(state: CgmSensorAlertState, sensorAnswered: Boolean, preSoakReadyAtMs: Long?, preSoakStartedAtMs: Long, nowMs: Long) {
        when (state) {
            is CgmSensorAlertState.Failed      -> {
                forget(DexcomOnePlusLongKey.SensorIssueSince)
                resolve(DexcomOnePlusAlertKind.SENSOR_ENDED, DexcomOnePlusAlertKind.SENSOR_ISSUE, DexcomOnePlusAlertKind.ENDING_SOON, DexcomOnePlusAlertKind.WARMUP_DONE)
                raise(
                    DexcomOnePlusAlertKind.SENSOR_FAILED, failedText(state.reason),
                    raisedAt = since(DexcomOnePlusLongKey.SensorFailedSince, nowMs), lifetime = AlertLifetime.CONDITION
                )
            }

            is CgmSensorAlertState.Expired     -> {
                forget(DexcomOnePlusLongKey.SensorFailedSince)
                forget(DexcomOnePlusLongKey.SensorIssueSince)
                resolve(DexcomOnePlusAlertKind.SENSOR_FAILED, DexcomOnePlusAlertKind.SENSOR_ISSUE, DexcomOnePlusAlertKind.ENDING_SOON, DexcomOnePlusAlertKind.WARMUP_DONE)
                raise(
                    DexcomOnePlusAlertKind.SENSOR_ENDED, DexcomG7Strings.dexcom_oneplus_alert_ended_text.withArgs(dateUtil.dateAndTimeString(state.atEpochMs)),
                    raisedAt = state.atEpochMs, lifetime = AlertLifetime.CONDITION
                )
            }

            is CgmSensorAlertState.SensorIssue -> {
                forget(DexcomOnePlusLongKey.SensorFailedSince)
                resolve(DexcomOnePlusAlertKind.SENSOR_FAILED, DexcomOnePlusAlertKind.SENSOR_ENDED)
                val since = since(DexcomOnePlusLongKey.SensorIssueSince, state.sinceEpochMs)
                if (nowMs - since >= ISSUE_DELAY_MS)
                    raise(
                        DexcomOnePlusAlertKind.SENSOR_ISSUE, DexcomG7Strings.dexcom_oneplus_alert_issue_text.withArgs(dateUtil.timeString(since)),
                        raisedAt = since, lifetime = AlertLifetime.CONDITION
                    )
            }

            // Without a link nothing new is known of the sensor, so nothing is raised and nothing ends. The
            // missed-readings alarm of AAPS is the one for a lost signal.
            is CgmSensorAlertState.SignalLost  -> Unit

            is CgmSensorAlertState.Expiring    -> {
                noProblem(sensorAnswered)
                // Not "the same number": the end moves a little when the sensor reports its own start
                if (abs(state.endsAtEpochMs - preferences.get(DexcomOnePlusLongKey.EndingSoonAnsweredFor)) > SAME_END_MS)
                    raiseEvent(
                        DexcomOnePlusAlertKind.ENDING_SOON, DexcomG7Strings.dexcom_oneplus_alert_ending_soon_text.withArgs(dateUtil.dateAndTimeString(state.endsAtEpochMs)),
                        raisedAt = state.endsAtEpochMs - ENDING_SOON_LEAD_MS
                    ) { preferences.put(DexcomOnePlusLongKey.EndingSoonAnsweredFor, state.endsAtEpochMs) }
            }

            is CgmSensorAlertState.WarmupDone  -> {
                noProblem(sensorAnswered)
                resolve(DexcomOnePlusAlertKind.ENDING_SOON)
                if (warmupDoneAnswered != state.atEpochMs && nowMs - state.atEpochMs < WARMUP_DONE_SHOWN_MS)
                    raiseEvent(
                        DexcomOnePlusAlertKind.WARMUP_DONE, DexcomG7Strings.dexcom_oneplus_alert_warmup_done_text.withArgs(dateUtil.timeString(state.atEpochMs)),
                        raisedAt = state.atEpochMs
                    ) { warmupDoneAnswered = state.atEpochMs }
            }

            CgmSensorAlertState.Ok             -> {
                noProblem(sensorAnswered)
                resolve(DexcomOnePlusAlertKind.ENDING_SOON)
            }
        }
        preSoak(preSoakReadyAtMs, preSoakStartedAtMs)
    }

    /** The automatic switch made the pre-soak sensor the sensor in use, [delayHours] after it was applied. */
    internal fun switchedByItself(delayHours: Int, nowMs: Long) =
        raise(
            DexcomOnePlusAlertKind.SWITCHED,
            DexcomG7Strings.staging_auto_promote_done.withArgs(CoreUiStrings.units_format_hours.withArgs(delayHours)),
            raisedAt = nowMs, lifetime = AlertLifetime.EVENT
        )

    /** Another sensor is in use: what was kept of the old one is forgotten, and its alerts end. */
    internal fun newSensor() {
        forget(DexcomOnePlusLongKey.SensorFailedSince)
        forget(DexcomOnePlusLongKey.SensorIssueSince)
        resolve(
            DexcomOnePlusAlertKind.SENSOR_FAILED, DexcomOnePlusAlertKind.SENSOR_ENDED, DexcomOnePlusAlertKind.SENSOR_ISSUE,
            DexcomOnePlusAlertKind.ENDING_SOON, DexcomOnePlusAlertKind.WARMUP_DONE
        )
    }

    /** The plugin stopped: nothing could end its alerts any more. The kept times stay for the next start. */
    internal fun stop() = alerts().resolveAll(DexcomOnePlusAlertKind.SOURCE)

    private fun preSoak(readyAtMs: Long?, startedAtMs: Long) {
        if (readyAtMs == null) resolve(DexcomOnePlusAlertKind.PRE_SOAK_READY)
        else if (preferences.get(DexcomOnePlusLongKey.PreSoakReadyAnsweredFor) != startedAtMs)
            raiseEvent(
                DexcomOnePlusAlertKind.PRE_SOAK_READY, DexcomG7Strings.dexcom_oneplus_alert_pre_soak_ready_text.withArgs(dateUtil.timeString(readyAtMs)),
                raisedAt = readyAtMs
            ) { preferences.put(DexcomOnePlusLongKey.PreSoakReadyAnsweredFor, startedAtMs) }
    }

    private fun failedText(reason: CgmSensorFailure): TextRef = when (reason) {
        CgmSensorFailure.SENSOR_ERROR -> DexcomG7Strings.dexcom_oneplus_alert_failed_error_text
        CgmSensorFailure.ENDED_EARLY  -> DexcomG7Strings.dexcom_oneplus_alert_failed_early_text
        CgmSensorFailure.OTHER        -> DexcomG7Strings.dexcom_oneplus_alert_failed_other_text
    }

    /** The sensor in use has no problem: the alerts of one end. */
    private fun noProblem(sensorAnswered: Boolean) {
        resolve(DexcomOnePlusAlertKind.SENSOR_FAILED, DexcomOnePlusAlertKind.SENSOR_ENDED, DexcomOnePlusAlertKind.SENSOR_ISSUE)
        if (!sensorAnswered) return
        forget(DexcomOnePlusLongKey.SensorFailedSince)
        forget(DexcomOnePlusLongKey.SensorIssueSince)
    }

    /** The kept start of a problem, or [startMs], which is kept from now on. */
    private fun since(key: DexcomOnePlusLongKey, startMs: Long): Long =
        preferences.get(key).takeIf { it > 0L } ?: startMs.also { preferences.put(key, it) }

    private fun forget(key: DexcomOnePlusLongKey) {
        if (preferences.get(key) != 0L) preferences.put(key, 0L)
    }

    /** Raises a message once: while it is shown nothing changes, and [onAnswered] notes that the user has seen it. */
    private fun raiseEvent(kind: DexcomOnePlusAlertKind, text: TextRef, raisedAt: Long, onAnswered: () -> Unit) {
        if (shown(kind) == null) raise(kind, text, raisedAt, AlertLifetime.EVENT, onAnswered)
    }

    private fun raise(kind: DexcomOnePlusAlertKind, text: TextRef, raisedAt: Long, lifetime: AlertLifetime, onAnswered: (() -> Unit)? = null) {
        val severity = kind.effect.severity ?: return
        if (shown(kind)?.let { it.raisedAt == raisedAt && it.text == text } == true) return
        alerts().raise(
            Alert(
                kind = kind, key = kind.name, severity = severity, title = kind.title, text = text,
                raisedAt = raisedAt, lifetime = lifetime, onAnswered = onAnswered
            )
        )
    }

    private fun resolve(vararg kinds: DexcomOnePlusAlertKind) =
        kinds.forEach { if (shown(it) != null) alerts().resolve(DexcomOnePlusAlertKind.SOURCE, it.name) }

    private fun shown(kind: DexcomOnePlusAlertKind): Alert? =
        alerts().active.value.firstOrNull { it.source == DexcomOnePlusAlertKind.SOURCE && it.key == kind.name }

    companion object {

        private const val MINUTE_MS = 60_000L

        /** "Ending soon" comes this long before the end. */
        const val ENDING_SOON_LEAD_MS = 12L * 60L * MINUTE_MS

        /** No usable value often passes by itself within some readings, so the alert waits this long. */
        const val ISSUE_DELAY_MS = 20L * MINUTE_MS

        /** "Warm-up done" is news for this long only. */
        private const val WARMUP_DONE_SHOWN_MS = 30L * MINUTE_MS

        /** Two ends this close are the end of one sensor. */
        private const val SAME_END_MS = 60L * MINUTE_MS
    }
}
