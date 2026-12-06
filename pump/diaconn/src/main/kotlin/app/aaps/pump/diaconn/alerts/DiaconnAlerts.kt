package app.aaps.pump.diaconn.alerts

import app.aaps.core.data.configuration.Constants
import app.aaps.core.interfaces.alerts.Alert
import app.aaps.core.interfaces.alerts.AlertLifetime
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.alerts.Alerts
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.keys.interfaces.TextRef.Companion.withArgs
import app.aaps.pump.diaconn.DiaconnG8Pump
import app.aaps.pump.diaconn.R
import app.aaps.pump.diaconn.keys.DiaconnStringNonKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/**
 * How the Diaconn G8 driver tells the user what the pump sent, through [Alerts] (`_docs/PUMP_DESIGN.md`, section 2).
 *
 * AAPS reacts only to what the pump sends to the phone, as for the Dana pumps (decided 2026-12-01):
 * - A report the pump sends by itself (injection blocked, battery, insulin lack) is an [AlertLifetime.EVENT]
 *   ([report]): the user's answer ends it in AAPS. AAPS has no command to answer it on the pump, so it has no action,
 *   and AAPS does not guess from the link when the pump's alarm ends.
 * - A state that the driver finds in each status read (a large time difference, the daily limit near) is an
 *   [AlertLifetime.CONDITION] ([condition]): raised while the status shows it, resolved when it does not.
 *
 * When a state started is kept in [DiaconnStringNonKey.AlertsRaisedAt], with the pump's serial number, so the first
 * status after an app restart raises the same occurrence again, and a silence the user gave still holds.
 */
@SingleIn(AppScope::class)
@Inject
class DiaconnAlerts(
    private val alerts: Alerts,
    private val preferences: Preferences,
    private val diaconnG8Pump: DiaconnG8Pump,
    private val dateUtil: DateUtil,
    private val aapsLogger: AAPSLogger
) {

    /**
     * The pump sent a report of [kind] with its [grade] and [process], see [DiaconnAlertKind.effectOf]. The severity
     * comes from what the report does to dosing, not from the grade alone.
     */
    fun report(kind: DiaconnAlertKind, grade: Int, process: Int) {
        val effect = kind.effectOf(grade, process)
        aapsLogger.debug(LTag.PUMPCOMM, "Pump report: ${kind.name} grade $grade process $process: $effect")
        alerts.raise(
            Alert(
                kind = kind,
                key = kind.key,
                severity = effect.severity ?: AlertSeverity.CRITICAL,
                title = kind.title,
                text = reportText(kind),
                raisedAt = active(kind)?.raisedAt ?: dateUtil.now(),
                lifetime = AlertLifetime.EVENT
            )
        )
    }

    /** A state of [kind] in the pump's status: raised while [active], with [text], and resolved when not. */
    fun condition(kind: DiaconnAlertKind, active: Boolean, text: TextRef? = null) {
        if (!active) {
            if (active(kind) != null) {
                aapsLogger.debug(LTag.PUMPCOMM, "Pump state ended: ${kind.name}")
                alerts.resolve(DiaconnAlertKind.SOURCE, kind.key)
            }
            storeRaisedAt(kind, null)
            return
        }
        alerts.raise(
            Alert(
                kind = kind,
                key = kind.key,
                severity = kind.effects.single().severity ?: AlertSeverity.CRITICAL,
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
        condition(DiaconnAlertKind.DAILY_LIMIT_NEAR, near, TextRef.AndroidRes(R.string.diaconn_daily_total_of_max).withArgs(given, max))
    }

    /** The pump clock is off by more than AAPS sets by itself or has no real time, or it is right again. */
    fun timeDifference(large: Boolean) =
        condition(DiaconnAlertKind.TIME_DIFFERENCE, large, TextRef.AndroidRes(R.string.largetimediff))

    /** The driver stops: none of its alerts is left. The states come back with the first status after a start. */
    fun resolveAll() = alerts.resolveAll(DiaconnAlertKind.SOURCE)

    /** The pump was removed from AAPS, or another one paired: nothing of the old pump is left. */
    fun pumpRemoved() {
        resolveAll()
        preferences.put(DiaconnStringNonKey.AlertsRaisedAt, "")
    }

    private fun reportText(kind: DiaconnAlertKind): TextRef? = when (kind) {
        DiaconnAlertKind.BATTERY      -> TextRef.AndroidRes(R.string.needbatteryreplace)
        DiaconnAlertKind.INSULIN_LACK -> TextRef.AndroidRes(R.string.needinsullinreplace)
        else                          -> null
    }

    private fun active(kind: DiaconnAlertKind): Alert? =
        alerts.active.value.firstOrNull { it.source == DiaconnAlertKind.SOURCE && it.key == kind.key }

    /** The time of the active occurrence, else the stored one of this pump, else now, which is then stored. */
    private fun conditionRaisedAt(kind: DiaconnAlertKind): Long {
        active(kind)?.let { return it.raisedAt }
        storedRaisedAt()[kind.key]?.let { return it }
        return dateUtil.now().also { storeRaisedAt(kind, it) }
    }

    /** The serial number the stored times belong to. The status read asks for it first, before any state. */
    private fun serial(): String = diaconnG8Pump.serialNo.toString()

    /**
     * The stored start times of this pump's states. Written as `serial|key=time,key=time`: a value of another pump
     * (the pump changed while the app did not run) is not used.
     */
    private fun storedRaisedAt(): Map<String, Long> {
        val stored = preferences.get(DiaconnStringNonKey.AlertsRaisedAt)
        val serial = stored.substringBefore('|', missingDelimiterValue = "")
        if (serial.isEmpty() || serial != serial()) return emptyMap()
        return stored.substringAfter('|').split(',').mapNotNull { entry ->
            val key = entry.substringBefore('=')
            val time = entry.substringAfter('=', missingDelimiterValue = "").toLongOrNull()
            if (key.isEmpty() || time == null) null else key to time
        }.toMap()
    }

    private fun storeRaisedAt(kind: DiaconnAlertKind, raisedAt: Long?) {
        val current = storedRaisedAt()
        if (raisedAt == null && kind.key !in current) return
        val updated = if (raisedAt == null) current - kind.key else current + (kind.key to raisedAt)
        preferences.put(
            DiaconnStringNonKey.AlertsRaisedAt,
            if (updated.isEmpty()) "" else serial() + "|" + updated.entries.joinToString(",") { "${it.key}=${it.value}" }
        )
    }
}
