package app.aaps.pump.medtrum.alerts

import app.aaps.core.interfaces.alerts.Alert
import app.aaps.core.interfaces.alerts.AlertAction
import app.aaps.core.interfaces.alerts.AlertLifetime
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.alerts.Alerts
import app.aaps.core.interfaces.alerts.DosingEffect
import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.concurrent.withLock
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.medtrum.MedtrumStrings
import app.aaps.pump.medtrum.comm.enums.AlarmState
import app.aaps.pump.medtrum.extension.label
import app.aaps.pump.medtrum.keys.MedtrumStringNonKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/**
 * How the Medtrum driver tells the user what the patch reports, through [Alerts] (`_docs/PUMP_DESIGN.md`, sections 2 and
 * 4).
 *
 * What the patch holds is an [AlertLifetime.CONDITION]: its state and its warnings are in each status it sends, so [update]
 * raises what is there and resolves what is gone. A record the patch refused is an [AlertLifetime.EVENT]: the user's answer
 * ends it.
 *
 * When a condition started is kept in [MedtrumStringNonKey.AlertsRaisedAt], with the serial number of the base. After an app
 * restart the same occurrence is raised again, and a silence the user gave still holds (acceptance A4).
 */
@SingleIn(AppScope::class)
@Inject
class MedtrumAlerts(
    private val alerts: Alerts,
    private val preferences: Preferences,
    private val dateUtil: DateUtil,
    private val aapsLogger: AAPSLogger
) {

    private val lock = AapsLock()

    /**
     * Raises the [alarms] of the patch on the base [serial], and resolves the ones that are over. [resetAlarms] clears an
     * hourly or daily maximum on the patch and starts the insulin again. It is the action of the "suspended" alert, and it
     * returns whether the patch did it.
     *
     * [expiryReminderDue]: the hour of the user's expiry warning has passed. The patch gives its own warning later, and that
     * one takes the place of the reminder.
     */
    fun update(serial: Long, alarms: Set<AlarmState>, expiryReminderDue: Boolean, resetAlarms: suspend () -> Boolean) {
        lock.withLock {
            AlarmState.entries.forEach { alarm ->
                val cause = MedtrumAlertKind.causeOf(alarm) ?: return@forEach
                if (alarm in alarms)
                    raise(
                        serial, cause.kind, alarm.key, cause.effect, alarm.text,
                        AlertAction(MedtrumStrings.reset_alarms_label, resetAlarms).takeIf { cause.kind == MedtrumAlertKind.SUSPENDED }
                    )
                else end(serial, alarm.key)
            }
            if (expiryReminderDue && AlarmState.PUMP_EXPIRES_SOON !in alarms && AlarmState.EXPIRED !in alarms)
                raise(serial, MedtrumAlertKind.EXPIRATION, EXPIRY_REMINDER, DosingEffect.SOON, AlarmState.PUMP_EXPIRES_SOON.text, action = null)
            else end(serial, EXPIRY_REMINDER)
        }
    }

    /** The primed patch on the base [serial] started again by itself, or this is over: another patch is on the base. */
    fun patchRestarted(serial: Long, active: Boolean) = condition(serial, MedtrumAlertKind.PATCH_RESTARTED, MedtrumStrings.patch_reset_after_primed_error, active)

    /** AAPS could not set the time zone of the patch, or it did it now. */
    fun timeNotSet(serial: Long, active: Boolean) = condition(serial, MedtrumAlertKind.TIME_NOT_SET, MedtrumStrings.pump_time_update_failed, active)

    private fun condition(serial: Long, kind: MedtrumAlertKind, text: TextRef, active: Boolean) =
        lock.withLock { if (active) raise(serial, kind, kind.key, DosingEffect.NOW, text, action = null) else end(serial, kind.key) }

    /** The patch refused its record. Each record of a patch rings once, also when the driver asks for it again. */
    fun recordSkipped(patchId: Long, sequence: Int) {
        val kind = MedtrumAlertKind.RECORD_SKIPPED
        val record = "$patchId/$sequence"
        lock.withLock {
            if (record == lastSkippedRecord) return
            lastSkippedRecord = record
        }
        alerts.raise(
            Alert(
                kind = kind,
                key = kind.key,
                severity = DosingEffect.NOW.severity ?: AlertSeverity.CRITICAL,
                title = kind.title,
                text = MedtrumStrings.pump_sync_error,
                raisedAt = dateUtil.now(),
                lifetime = AlertLifetime.EVENT
            )
        )
    }

    // Under the lock.
    private var lastSkippedRecord: String? = null

    /** The driver stops: none of its alerts is left. The conditions come back with the stored state at the next start. */
    fun resolveAll() = alerts.resolveAll(MedtrumAlertKind.SOURCE)

    /** The patch was taken off or the base was unpaired: nothing of it is left. */
    fun patchRemoved() {
        lock.withLock {
            alerts.resolveAll(MedtrumAlertKind.SOURCE)
            preferences.put(MedtrumStringNonKey.AlertsRaisedAt, "")
        }
    }

    // Caller holds the lock.
    private fun raise(serial: Long, kind: MedtrumAlertKind, key: String, effect: DosingEffect, text: TextRef?, action: AlertAction?) {
        val stored = storedRaisedAt(serial)
        val raisedAt = stored[key] ?: dateUtil.now().also {
            aapsLogger.debug(LTag.PUMP, "Patch alert: $key")
            store(serial, stored + (key to it))
        }
        alerts.raise(
            Alert(
                kind = kind,
                key = key,
                severity = effect.severity ?: AlertSeverity.CRITICAL,
                title = kind.title,
                text = text,
                raisedAt = raisedAt,
                action = action,
                lifetime = AlertLifetime.CONDITION
            )
        )
    }

    // Caller holds the lock.
    private fun end(serial: Long, key: String) {
        if (alerts.active.value.any { it.source == MedtrumAlertKind.SOURCE && it.key == key }) {
            aapsLogger.debug(LTag.PUMP, "Patch alert ended: $key")
            alerts.resolve(MedtrumAlertKind.SOURCE, key)
        }
        val stored = storedRaisedAt(serial)
        if (key in stored) store(serial, stored - key)
    }

    /** The stored start times. Written as `serial|key=time,key=time`: the times of another base are not used. */
    private fun storedRaisedAt(serial: Long): Map<String, Long> {
        val stored = preferences.get(MedtrumStringNonKey.AlertsRaisedAt)
        if (stored.substringBefore('|', missingDelimiterValue = "") != serial.toString()) return emptyMap()
        return stored.substringAfter('|').split(',').mapNotNull { entry ->
            val key = entry.substringBefore('=')
            val time = entry.substringAfter('=', missingDelimiterValue = "").toLongOrNull()
            if (key.isEmpty() || time == null) null else key to time
        }.toMap()
    }

    private fun store(serial: Long, raisedAt: Map<String, Long>) =
        preferences.put(
            MedtrumStringNonKey.AlertsRaisedAt,
            if (raisedAt.isEmpty()) "" else "$serial|" + raisedAt.entries.joinToString(",") { "${it.key}=${it.value}" }
        )

    private companion object {

        const val EXPIRY_REMINDER = "expiry_reminder"
    }
}

/** The key of its alert: each alarm is an occurrence of its own, so "empty" rings after "low". */
private val AlarmState.key: String get() = name.lowercase()

/** The text under the title of its alert: what happened, and what the user has to do when the title says the first. */
private val AlarmState.text: TextRef
    get() = when (this) {
        AlarmState.PUMP_LOW_BATTERY     -> MedtrumStrings.low_battery_no_bolus
        AlarmState.HOURLY_MAX_SUSPENDED -> MedtrumStrings.pump_is_suspended_hour_max
        AlarmState.DAILY_MAX_SUSPENDED  -> MedtrumStrings.pump_is_suspended_day_max
        AlarmState.OCCLUSION,
        AlarmState.PATCH_FAULT,
        AlarmState.PATCH_FAULT2,
        AlarmState.BASE_FAULT           -> MedtrumStrings.alert_patch_stopped
        else                            -> label
    }
