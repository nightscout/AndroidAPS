package app.aaps.pump.tandem.common.alerts

import app.aaps.core.data.time.T
import app.aaps.core.interfaces.alerts.Alert
import app.aaps.core.interfaces.alerts.AlertLifetime
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.alerts.Alerts
import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.concurrent.withLock
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.tandem.R
import app.aaps.pump.tandem.common.keys.TandemStringNonPreferenceKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/**
 * How the Tandem driver tells the user about its pump, through [Alerts] (`_docs/PUMP_DESIGN.md`, sections 2 and 4).
 *
 * - What lasts is an [AlertLifetime.CONDITION], and the driver ends it: what the pump itself reports ([pumpReports]), a pairing
 *   code that is not valid any more ([pairingNotValid]) and a pump clock that is wrong ([timeDifference]).
 * - What happened once is an [AlertLifetime.EVENT]: the user's answer ends it. One for information only also ends by itself
 *   ([endOldInfo]).
 *
 * When a condition began is kept in [TandemStringNonPreferenceKey.AlertsRaisedAt], with the pump's serial number. So the
 * first read after an app restart raises the same occurrence again, and a silence the user gave still holds.
 */
@SingleIn(AppScope::class)
@Inject
class TandemAlerts(
    private val alerts: Alerts,
    private val preferences: Preferences,
    private val dateUtil: DateUtil,
    private val aapsLogger: AAPSLogger
) {

    private val lock = AapsLock()

    /**
     * The pump [serial] has [notices] in its list [report] now: raises them and ends the ones of that list that are over. Call it
     * only when the list was read: a list that is not known ends nothing.
     */
    fun pumpReports(serial: Long, report: TandemPumpNotice.Report, notices: List<TandemPumpNotice>) = lock.withLock {
        val now = notices.map { it.key }
        (activeKeys() + storedRaisedAt(serial).keys)
            .filter { it.startsWith(report.keyPrefix) && it !in now }
            .forEach { end(it) }
        notices.forEach { begin(serial, it.kind, it.key, it.text) }
    }

    /** The pump [serial] refused the pairing code, so AAPS cannot reach it. It lasts until [pairingDone] or [pumpRemoved]. */
    fun pairingNotValid(serial: Long) = condition(serial, TandemAlertKind.PAIRING, text(R.string.tandem_notification_wrong_pairing_code))

    fun pairingDone() = lock.withLock { end(TandemAlertKind.PAIRING.key) }

    /** The clock of the pump [serial] is [seconds] off, more than [limit], and AAPS does not set it. It lasts until [timeRight]. */
    fun timeDifference(serial: Long, limit: Int, seconds: Int) =
        condition(serial, TandemAlertKind.TIME_DIFFERENCE, text(R.string.pump_time_difference_too_big, limit, seconds))

    fun timeRight() = lock.withLock { end(TandemAlertKind.TIME_DIFFERENCE.key) }

    /** AAPS set the pump clock. */
    fun timeUpdated() = event(TandemAlertKind.TIME_UPDATED, text = null)

    /** The pump did not say what it gave of the last bolus. AAPS counts all of it. */
    fun bolusNotConfirmed() = event(TandemAlertKind.BOLUS_NOT_CONFIRMED, text(R.string.tandem_notification_bolus_not_confirmed))

    /** The user stopped the bolus, but the pump gave [given] U of [requested] U. */
    fun bolusNotStopped(given: Double, requested: Double) =
        event(TandemAlertKind.BOLUS_NOT_STOPPED, text(R.string.tandem_bolus_not_stopped, given, requested))

    /** The removed pump was not reached. Its temp basal may run until [end], a time as text. */
    fun tempBasalMayRun(end: String) = event(TandemAlertKind.TEMP_BASAL_MAY_RUN, text(R.string.tandem_removed_not_reached, end))

    /** The profile has more parts than the pump can take. AAPS sends it again and again, but the user is told once. */
    fun profileTooLong() {
        if (!isActive(TandemAlertKind.PROFILE.key)) event(TandemAlertKind.PROFILE, text(R.string.tandem_error_profile_only_16_segments))
    }

    /** The pump answered the [command], the name of its message, with an error. */
    fun commandFailed(command: String) = event(TandemAlertKind.COMMAND_FAILED, text(R.string.tandem_alert_command_failed_text, command))

    fun siteReminder() = event(TandemAlertKind.SITE_REMINDER, text(R.string.tandem_notification_site_reminder))

    /** AAPS changed these [settings] on the pump. */
    fun settingsChanged(settings: String) = event(TandemAlertKind.SETTINGS_CHANGED, text(R.string.tandem_notification_pump_settings_changed, settings))

    /** AAPS could not change these [settings] on the pump. */
    fun settingsNotChanged(settings: String) =
        event(TandemAlertKind.SETTINGS_NOT_CHANGED, text(R.string.tandem_notification_pump_settings_failed_to_change, settings))

    /** Ends what happened once, is for information only and was shown for [INFO_SHOWN_MINUTES]. */
    fun endOldInfo() {
        val shownSince = dateUtil.now() - T.mins(INFO_SHOWN_MINUTES).msecs()
        alerts.active.value
            .filter { it.source == TandemAlertKind.SOURCE && it.severity == AlertSeverity.INFO && it.lifetime == AlertLifetime.EVENT && it.raisedAt <= shownSince }
            .forEach { alerts.resolve(it.source, it.key) }
    }

    /** The driver stops: none of its alerts is left. What lasts comes back with the first read after a start. */
    fun resolveAll() = alerts.resolveAll(TandemAlertKind.SOURCE)

    /** The pump was removed from AAPS: nothing of it is left. */
    fun pumpRemoved() = lock.withLock {
        alerts.resolveAll(TandemAlertKind.SOURCE)
        preferences.put(TandemStringNonPreferenceKey.AlertsRaisedAt, "")
    }

    private fun text(id: Int, vararg args: Any?): TextRef = TextRef.AndroidRes(id, args.toList())

    private fun event(kind: TandemAlertKind, text: TextRef?) = raise(kind, kind.key, text, dateUtil.now(), AlertLifetime.EVENT)

    private fun condition(serial: Long, kind: TandemAlertKind, text: TextRef) = lock.withLock { begin(serial, kind, kind.key, text) }

    private fun activeKeys(): Set<String> = alerts.active.value.filter { it.source == TandemAlertKind.SOURCE }.map { it.key }.toSet()

    private fun isActive(key: String): Boolean = key in activeKeys()

    // Caller holds the lock.
    private fun begin(serial: Long, kind: TandemAlertKind, key: String, text: TextRef) {
        val stored = storedRaisedAt(serial)
        val raisedAt = stored[key] ?: dateUtil.now().also { store(serial, stored + (key to it)) }
        raise(kind, key, text, raisedAt, AlertLifetime.CONDITION)
    }

    // Caller holds the lock.
    private fun end(key: String) {
        if (isActive(key)) {
            aapsLogger.info(LTag.PUMP, "Alert ended: $key")
            alerts.resolve(TandemAlertKind.SOURCE, key)
        }
        val serial = storedSerial() ?: return
        val stored = storedRaisedAt(serial)
        if (key in stored) store(serial, stored - key)
    }

    private fun raise(kind: TandemAlertKind, key: String, text: TextRef?, raisedAt: Long, lifetime: AlertLifetime) {
        aapsLogger.info(LTag.PUMP, "Alert: $key, since ${dateUtil.timeString(raisedAt)}")
        alerts.raise(
            Alert(
                kind = kind,
                key = key,
                severity = kind.effect.severity ?: AlertSeverity.CRITICAL,
                title = kind.title,
                text = text,
                raisedAt = raisedAt,
                lifetime = lifetime
            )
        )
    }

    /** The pump whose start times are stored, or null when none are. */
    private fun storedSerial(): Long? =
        preferences.get(TandemStringNonPreferenceKey.AlertsRaisedAt).substringBefore('|', missingDelimiterValue = "").toLongOrNull()

    /** The stored start times. Written as `serial|key=time,key=time`: the times of another pump are not used. */
    private fun storedRaisedAt(serial: Long): Map<String, Long> {
        if (storedSerial() != serial) return emptyMap()
        return preferences.get(TandemStringNonPreferenceKey.AlertsRaisedAt).substringAfter('|').split(',').mapNotNull { entry ->
            val key = entry.substringBefore('=')
            val time = entry.substringAfter('=', missingDelimiterValue = "").toLongOrNull()
            if (key.isEmpty() || time == null) null else key to time
        }.toMap()
    }

    private fun store(serial: Long, raisedAt: Map<String, Long>) =
        preferences.put(
            TandemStringNonPreferenceKey.AlertsRaisedAt,
            if (raisedAt.isEmpty()) "" else "$serial|" + raisedAt.entries.joinToString(",") { "${it.key}=${it.value}" }
        )

    companion object {

        /** How long an alert that is for information only stays when the user does not close it. */
        const val INFO_SHOWN_MINUTES = 60L
    }
}
