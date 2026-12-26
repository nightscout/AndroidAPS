package app.aaps.plugins.dexcomg7

import app.aaps.core.interfaces.alerts.Alert
import app.aaps.core.interfaces.alerts.AlertAction
import app.aaps.core.interfaces.alerts.AlertLifetime
import app.aaps.core.interfaces.alerts.Alerts
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.keys.interfaces.TextRef.Companion.withArgs
import app.aaps.core.ui.CoreUiStrings
import app.aaps.plugins.dexcomg7.driver.session.G7BondRepairState
import app.aaps.plugins.dexcomg7.keys.DexcomG7LongKey
import dev.zacsweers.metro.Inject
import kotlin.math.abs

/**
 * Raises and ends the alerts of the sensor ([DexcomG7AlertKind]) from its state ([CgmSensorAlertState]).
 *
 * [update] and [phoneLink] are called about every minute and after each event of the driver, always with the state of
 * now. Two sorts:
 * - Failed, ended and "no usable value" last as long as the state does ([AlertLifetime.CONDITION]). The time they
 *   began is kept in [DexcomG7LongKey], so after an app restart it is the same alert, and a silence still holds.
 * - The others are messages that end when the user answers them ([AlertLifetime.EVENT]). What was answered is kept, so
 *   the message does not come back a minute later. One that was not answered comes again after an app restart.
 *
 * Not thread safe on its own: the plugin calls it under one lock.
 */
@Inject
class DexcomG7AlertRaiser(
    // A provider: the alert core reaches the plugins, and a plugin uses this class
    private val alerts: () -> Alerts,
    private val preferences: Preferences,
    private val dateUtil: DateUtil,
    private val rh: TextResolver
) {

    /** The warm-up whose message the user has answered. In memory: a warm-up is not reported again after a restart. */
    private var warmupDoneAnswered = 0L

    /** Since when the phone's link is broken and no reading comes, 0 when not. In memory: the driver finds it anew after a restart. */
    private var linkBrokenSinceMs = 0L

    /**
     * @param sensorAnswered the sensor has said something since the plugin started, or there is no sensor. Until then
     *   "nothing to report" only means that nothing is known yet, and the kept times stay.
     * @param preSoakReadyAtMs the pre-soak sensor is ready since then, null when there is none or it is not ready.
     * @param preSoakStartedAtMs when the pre-soak sensor was applied. It names that sensor, also after a restart.
     * @param switchToPreSoak the switch to the pre-soak sensor, null when there is none to switch to. It is the button
     *   of the "Sensor failed" and "Sensor ended" alerts: the sensor in use gives no reading any more.
     */
    internal fun update(
        state: CgmSensorAlertState,
        sensorAnswered: Boolean,
        preSoakReadyAtMs: Long?,
        preSoakStartedAtMs: Long,
        nowMs: Long,
        switchToPreSoak: AlertAction? = null,
    ) {
        when (state) {
            is CgmSensorAlertState.Failed      -> {
                forget(DexcomG7LongKey.SensorIssueSince)
                resolve(DexcomG7AlertKind.SENSOR_ENDED, DexcomG7AlertKind.SENSOR_ISSUE, DexcomG7AlertKind.ENDING_SOON, DexcomG7AlertKind.WARMUP_DONE)
                raise(
                    DexcomG7AlertKind.SENSOR_FAILED, failedText(state.reason),
                    raisedAt = since(DexcomG7LongKey.SensorFailedSince, nowMs), lifetime = AlertLifetime.CONDITION,
                    action = switchToPreSoak
                )
            }

            is CgmSensorAlertState.Expired     -> {
                forget(DexcomG7LongKey.SensorFailedSince)
                forget(DexcomG7LongKey.SensorIssueSince)
                resolve(DexcomG7AlertKind.SENSOR_FAILED, DexcomG7AlertKind.SENSOR_ISSUE, DexcomG7AlertKind.ENDING_SOON, DexcomG7AlertKind.WARMUP_DONE)
                raise(
                    DexcomG7AlertKind.SENSOR_ENDED, DexcomG7Strings.dexcom_g7_alert_ended_text.withArgs(dateUtil.dateAndTimeString(state.atEpochMs)),
                    raisedAt = state.atEpochMs, lifetime = AlertLifetime.CONDITION,
                    action = switchToPreSoak
                )
            }

            is CgmSensorAlertState.SensorIssue -> {
                forget(DexcomG7LongKey.SensorFailedSince)
                resolve(DexcomG7AlertKind.SENSOR_FAILED, DexcomG7AlertKind.SENSOR_ENDED)
                val since = since(DexcomG7LongKey.SensorIssueSince, state.sinceEpochMs)
                if (nowMs - since >= ISSUE_DELAY_MS)
                    raise(
                        DexcomG7AlertKind.SENSOR_ISSUE, DexcomG7Strings.dexcom_g7_alert_issue_text.withArgs(dateUtil.timeString(since)),
                        raisedAt = since, lifetime = AlertLifetime.CONDITION
                    )
            }

            // Without a link nothing new is known of the sensor, so nothing is raised and nothing ends. The
            // missed-readings alarm of AAPS is the one for a lost signal.
            is CgmSensorAlertState.SignalLost  -> Unit

            is CgmSensorAlertState.Expiring    -> {
                noProblem(sensorAnswered)
                // Not "the same number": the end moves a little when the sensor reports its own start
                if (abs(state.endsAtEpochMs - preferences.get(DexcomG7LongKey.EndingSoonAnsweredFor)) > SAME_END_MS)
                    raiseEvent(
                        DexcomG7AlertKind.ENDING_SOON, DexcomG7Strings.dexcom_g7_alert_ending_soon_text.withArgs(dateUtil.dateAndTimeString(state.endsAtEpochMs)),
                        raisedAt = state.endsAtEpochMs - ENDING_SOON_LEAD_MS
                    ) { preferences.put(DexcomG7LongKey.EndingSoonAnsweredFor, state.endsAtEpochMs) }
            }

            is CgmSensorAlertState.WarmupDone  -> {
                noProblem(sensorAnswered)
                resolve(DexcomG7AlertKind.ENDING_SOON)
                if (warmupDoneAnswered != state.atEpochMs && nowMs - state.atEpochMs < WARMUP_DONE_SHOWN_MS)
                    raiseEvent(
                        DexcomG7AlertKind.WARMUP_DONE, DexcomG7Strings.dexcom_g7_alert_warmup_done_text.withArgs(dateUtil.timeString(state.atEpochMs)),
                        raisedAt = state.atEpochMs
                    ) { warmupDoneAnswered = state.atEpochMs }
            }

            CgmSensorAlertState.Ok             -> {
                noProblem(sensorAnswered)
                resolve(DexcomG7AlertKind.ENDING_SOON)
            }
        }
        preSoak(preSoakReadyAtMs, preSoakStartedAtMs)
    }

    /**
     * The phone's own link to the sensor. While the watch sends readings the loop runs, so there is only a card, also
     * when the link is broken. A broken link rings when no reading comes from either side.
     *
     * @param bond where a stale pairing of the phone and its repair stand
     */
    internal fun phoneLink(bond: G7BondRepairState, feed: DexcomG7FeedState, nowMs: Long) {
        val broken = bond == G7BondRepairState.BROKEN
        val watchOnlySinceMs = feed.watchOnlySinceMs.takeIf { feed.feed == DexcomG7Feed.WATCH_ONLY }
        if (watchOnlySinceMs == null) resolve(DexcomG7AlertKind.WATCH_ONLY)
        else raise(
            DexcomG7AlertKind.WATCH_ONLY,
            if (broken) DexcomG7Strings.dexcom_g7_bond_broken_text
            else DexcomG7Strings.dexcom_g7_alert_watch_only_text.withArgs(dateUtil.timeString(watchOnlySinceMs)),
            raisedAt = watchOnlySinceMs, lifetime = AlertLifetime.CONDITION
        )
        if (!broken || watchOnlySinceMs != null) {
            linkBrokenSinceMs = 0L
            resolve(DexcomG7AlertKind.LINK_BROKEN)
        } else if (linkBrokenSinceMs != 0L || feed.feed == DexcomG7Feed.NONE) {
            if (linkBrokenSinceMs == 0L) linkBrokenSinceMs = nowMs
            raise(
                DexcomG7AlertKind.LINK_BROKEN, DexcomG7Strings.dexcom_g7_bond_broken_text,
                raisedAt = linkBrokenSinceMs, lifetime = AlertLifetime.CONDITION
            )
        }
    }

    /** The pre-soak sensor is the sensor in use now, but a step after the switch failed. [text] says what to do. */
    internal fun switchNotComplete(text: TextRef, nowMs: Long) =
        raise(DexcomG7AlertKind.SWITCH_NOT_COMPLETE, text, raisedAt = nowMs, lifetime = AlertLifetime.EVENT)

    /**
     * The automatic switch made the pre-soak sensor the sensor in use: [delayHours] after it was applied, or at once
     * because the sensor in use had failed or ended ([sensorInUseOut]).
     *
     * The hours are made into text here ("12 h"). A [TextRef] as an argument of another [TextRef] is not resolved: the
     * alert then shows the name of the class in place of the hours.
     */
    internal fun switchedByItself(delayHours: Int, sensorInUseOut: Boolean, nowMs: Long) =
        raise(
            DexcomG7AlertKind.SWITCHED,
            if (sensorInUseOut) DexcomG7Strings.staging_auto_promote_done_sensor_out
            else DexcomG7Strings.staging_auto_promote_done.withArgs(rh.gs(CoreUiStrings.units_format_hours, delayHours)),
            raisedAt = nowMs, lifetime = AlertLifetime.EVENT
        )

    /** Another sensor is in use: what was kept of the old one is forgotten, and its alerts end. */
    internal fun newSensor() {
        forget(DexcomG7LongKey.SensorFailedSince)
        forget(DexcomG7LongKey.SensorIssueSince)
        resolve(
            DexcomG7AlertKind.SENSOR_FAILED, DexcomG7AlertKind.SENSOR_ENDED, DexcomG7AlertKind.SENSOR_ISSUE,
            DexcomG7AlertKind.SWITCH_NOT_COMPLETE, DexcomG7AlertKind.ENDING_SOON, DexcomG7AlertKind.WARMUP_DONE
        )
    }

    /** The plugin stopped: nothing could end its alerts any more. The kept times stay for the next start. */
    internal fun stop() {
        linkBrokenSinceMs = 0L
        alerts().resolveAll(DexcomG7AlertKind.SOURCE)
    }

    private fun preSoak(readyAtMs: Long?, startedAtMs: Long) {
        if (readyAtMs == null) resolve(DexcomG7AlertKind.PRE_SOAK_READY)
        else if (preferences.get(DexcomG7LongKey.PreSoakReadyAnsweredFor) != startedAtMs)
            raiseEvent(
                DexcomG7AlertKind.PRE_SOAK_READY, DexcomG7Strings.dexcom_g7_alert_pre_soak_ready_text.withArgs(dateUtil.timeString(readyAtMs)),
                raisedAt = readyAtMs
            ) { preferences.put(DexcomG7LongKey.PreSoakReadyAnsweredFor, startedAtMs) }
    }

    private fun failedText(reason: CgmSensorFailure): TextRef = when (reason) {
        CgmSensorFailure.SENSOR_ERROR -> DexcomG7Strings.dexcom_g7_alert_failed_error_text
        CgmSensorFailure.ENDED_EARLY  -> DexcomG7Strings.dexcom_g7_alert_failed_early_text
        CgmSensorFailure.OTHER        -> DexcomG7Strings.dexcom_g7_alert_failed_other_text
    }

    /** The sensor in use has no problem: the alerts of one end. */
    private fun noProblem(sensorAnswered: Boolean) {
        resolve(DexcomG7AlertKind.SENSOR_FAILED, DexcomG7AlertKind.SENSOR_ENDED, DexcomG7AlertKind.SENSOR_ISSUE)
        if (!sensorAnswered) return
        forget(DexcomG7LongKey.SensorFailedSince)
        forget(DexcomG7LongKey.SensorIssueSince)
    }

    /** The kept start of a problem, or [startMs], which is kept from now on. */
    private fun since(key: DexcomG7LongKey, startMs: Long): Long =
        preferences.get(key).takeIf { it > 0L } ?: startMs.also { preferences.put(key, it) }

    private fun forget(key: DexcomG7LongKey) {
        if (preferences.get(key) != 0L) preferences.put(key, 0L)
    }

    /** Raises a message once: while it is shown nothing changes, and [onAnswered] notes that the user has seen it. */
    private fun raiseEvent(kind: DexcomG7AlertKind, text: TextRef, raisedAt: Long, onAnswered: () -> Unit) {
        if (shown(kind) == null) raise(kind, text, raisedAt, AlertLifetime.EVENT, onAnswered = onAnswered)
    }

    private fun raise(
        kind: DexcomG7AlertKind,
        text: TextRef,
        raisedAt: Long,
        lifetime: AlertLifetime,
        action: AlertAction? = null,
        onAnswered: (() -> Unit)? = null,
    ) {
        val severity = kind.effect.severity ?: return
        // The same time keeps it the same alert: raised again only to change its text or its button, it does not ring again.
        if (shown(kind)?.let { it.raisedAt == raisedAt && it.text == text && it.action === action } == true) return
        alerts().raise(
            Alert(
                kind = kind, key = kind.name, severity = severity, title = kind.title, text = text,
                raisedAt = raisedAt, action = action, lifetime = lifetime, onAnswered = onAnswered
            )
        )
    }

    private fun resolve(vararg kinds: DexcomG7AlertKind) =
        kinds.forEach { if (shown(it) != null) alerts().resolve(DexcomG7AlertKind.SOURCE, it.name) }

    private fun shown(kind: DexcomG7AlertKind): Alert? =
        alerts().active.value.firstOrNull { it.source == DexcomG7AlertKind.SOURCE && it.key == kind.name }

    companion object {

        private const val MINUTE_MS = 60_000L

        /** "Ending soon" comes this long before the end. */
        const val ENDING_SOON_LEAD_MS = 12L * 60L * MINUTE_MS

        /**
         * No usable value often passes by itself within some readings, so the alert waits this long. 15 minutes: 20 was a
         * long time with no glucose and no alert, 10 is only two missed readings (PR #5815, 2026-12-24).
         */
        const val ISSUE_DELAY_MS = 15L * MINUTE_MS

        /** "Warm-up done" is news for this long only. */
        private const val WARMUP_DONE_SHOWN_MS = 30L * MINUTE_MS

        /** Two ends this close are the end of one sensor. */
        private const val SAME_END_MS = 60L * MINUTE_MS
    }
}
