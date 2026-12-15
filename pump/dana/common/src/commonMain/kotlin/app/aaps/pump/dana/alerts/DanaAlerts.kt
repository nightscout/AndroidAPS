package app.aaps.pump.dana.alerts

import app.aaps.core.data.configuration.Constants
import app.aaps.core.interfaces.alerts.Alert
import app.aaps.core.interfaces.alerts.AlertLifetime
import app.aaps.core.interfaces.alerts.Alerts
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.keys.interfaces.TextRef.Companion.withArgs
import app.aaps.pump.dana.DanaPump
import app.aaps.pump.dana.DanaStrings
import app.aaps.pump.dana.keys.DanaStringNonKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/**
 * How every Dana driver tells the user what the pump sent, through [Alerts] (`_docs/PUMP_DESIGN.md`, section 2).
 *
 * AAPS reacts only to what the pump sends to the phone, and the user confirms an alarm on the pump separately (decided
 * 2026-12-01). So:
 * - An alarm the pump sends is an [AlertLifetime.EVENT] ([alarm]): the user's answer ends it in AAPS. AAPS cannot
 *   confirm it on the pump, so it has no action, and AAPS does not guess from the link when the pump's alarm ends.
 * - A state the pump reports with each status (bolus block, a large time difference, the daily limit near) is an
 *   [AlertLifetime.CONDITION] ([condition]): raised while the status shows it, resolved when it does not.
 *
 * When a state started is kept in [DanaStringNonKey.AlertsRaisedAt], with the pump's serial number, so the first
 * status after an app restart raises the same occurrence again, and a silence the user gave still holds.
 */
@SingleIn(AppScope::class)
@Inject
class DanaAlerts(
    private val alerts: Alerts,
    private val preferences: Preferences,
    private val danaPump: DanaPump,
    private val dateUtil: DateUtil,
    private val aapsLogger: AAPSLogger
) {

    /**
     * The pump sent an alarm of [kind]. [errorCode] is the number of a pump error, shown in the text.
     *
     * The pump sends the same alarm again while the user has not answered it (a Dana-i2 refuses each connection with
     * it): that is the same occurrence, which does not ring again. Once answered, the next one rings.
     */
    fun alarm(kind: DanaAlertKind, errorCode: Int? = null) {
        aapsLogger.debug(LTag.PUMPCOMM, "Pump alarm: ${kind.name}" + (errorCode?.let { " (code $it)" } ?: ""))
        alerts.raise(
            Alert(
                kind = kind,
                key = kind.key,
                severity = kind.severity,
                title = kind.title,
                text = errorCode?.let { DanaStrings.dana_alarm_error_code.withArgs(it) }
                    ?: DanaStrings.dana_alarm_confirm_on_pump,
                raisedAt = active(kind)?.raisedAt ?: dateUtil.now(),
                lifetime = AlertLifetime.EVENT
            )
        )
    }

    /** A state of [kind] in the pump's status: raised while [active], with [text], and resolved when not. */
    fun condition(kind: DanaAlertKind, active: Boolean, text: TextRef? = null) {
        if (!active) {
            if (active(kind) != null) {
                aapsLogger.debug(LTag.PUMPCOMM, "Pump state ended: ${kind.name}")
                alerts.resolve(DanaAlertKind.SOURCE, kind.key)
            }
            storeRaisedAt(kind, null)
            return
        }
        alerts.raise(
            Alert(
                kind = kind,
                key = kind.key,
                severity = kind.severity,
                title = kind.title,
                text = text,
                raisedAt = conditionRaisedAt(kind),
                lifetime = AlertLifetime.CONDITION
            )
        )
    }

    /** The insulin given today, [given] units, is near the most the pump gives in one day, [max] units. */
    fun dailyTotal(given: Double, max: Int) {
        val near = given > max * Constants.DAILY_RESERVOIR_LIMIT_WARNING
        if (near) aapsLogger.debug(LTag.PUMPCOMM, "Approaching daily limit: $given/$max")
        condition(DanaAlertKind.DAILY_LIMIT_NEAR, near, DanaStrings.dana_daily_total_of_max.withArgs(given, max))
    }

    /** The pump clock is off by more than AAPS sets by itself, or it is right again. */
    fun timeDifference(large: Boolean) =
        condition(DanaAlertKind.TIME_DIFFERENCE, large, DanaStrings.largetimediff)

    /** The driver stops: none of its alerts is left. The states come back with the first status after a start. */
    fun resolveAll() = alerts.resolveAll(DanaAlertKind.SOURCE)

    /** The pump was removed from AAPS, or another one paired: nothing of the old pump is left. */
    fun pumpRemoved() {
        resolveAll()
        preferences.put(DanaStringNonKey.AlertsRaisedAt, "")
    }

    private fun active(kind: DanaAlertKind): Alert? =
        alerts.active.value.firstOrNull { it.source == DanaAlertKind.SOURCE && it.key == kind.key }

    /** The time of the active occurrence, else the stored one of this pump, else now, which is then stored. */
    private fun conditionRaisedAt(kind: DanaAlertKind): Long {
        active(kind)?.let { return it.raisedAt }
        storedRaisedAt()[kind.key]?.let { return it }
        return dateUtil.now().also { storeRaisedAt(kind, it) }
    }

    /**
     * The stored start times of this pump's states. Written as `serial|key=time,key=time`: a value of another pump
     * (the pump changed while the app did not run) is not used.
     */
    private fun storedRaisedAt(): Map<String, Long> {
        val stored = preferences.get(DanaStringNonKey.AlertsRaisedAt)
        val serial = stored.substringBefore('|', missingDelimiterValue = "")
        if (serial.isEmpty() || serial != danaPump.serialNumber) return emptyMap()
        return stored.substringAfter('|').split(',').mapNotNull { entry ->
            val key = entry.substringBefore('=')
            val time = entry.substringAfter('=', missingDelimiterValue = "").toLongOrNull()
            if (key.isEmpty() || time == null) null else key to time
        }.toMap()
    }

    private fun storeRaisedAt(kind: DanaAlertKind, raisedAt: Long?) {
        val current = storedRaisedAt()
        if (raisedAt == null && kind.key !in current) return
        val updated = if (raisedAt == null) current - kind.key else current + (kind.key to raisedAt)
        preferences.put(
            DanaStringNonKey.AlertsRaisedAt,
            if (updated.isEmpty()) "" else danaPump.serialNumber + "|" + updated.entries.joinToString(",") { "${it.key}=${it.value}" }
        )
    }
}
