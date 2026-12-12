package app.aaps.pump.equil.alerts

import app.aaps.core.data.time.T
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.alerts.Alert
import app.aaps.core.interfaces.alerts.AlertLifetime
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.alerts.Alerts
import app.aaps.core.interfaces.alerts.DosingEffect
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.keys.interfaces.TextRef.Companion.withArgs
import app.aaps.pump.equil.R
import app.aaps.pump.equil.keys.EquilStringKey
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/**
 * How the Equil driver tells the user what the pump reported, through [Alerts] (`_docs/PUMP_DESIGN.md`, sections 2 and
 * 4).
 *
 * - An alarm in the pump log is an [AlertLifetime.EVENT] ([pumpLog]): the user's answer ends it in AAPS. The pump has no
 *   command to clear it, so it has no action. Each record is read once, so each alarm comes once.
 * - A low battery or a low reservoir, from the levels the pump sends, is an [AlertLifetime.CONDITION] ([battery],
 *   [reservoir]), until the reservoir is changed ([reservoirChanged]).
 *
 * When a level was first reached is kept in [EquilStringKey.AlertsRaisedAt], with the pump's serial number, so the first
 * reading after an app restart raises the same occurrence again, and a silence the user gave still holds.
 */
@SingleIn(AppScope::class)
@Inject
class EquilAlerts(
    private val alerts: Alerts,
    private val preferences: Preferences,
    private val rh: ResourceHelper,
    private val dateUtil: DateUtil,
    private val aapsLogger: AAPSLogger
) {

    /**
     * A pump log record that is an alarm ([EquilAlertKind.alarmOf]), logged by the pump at [eventTime].
     *
     * The pump's time is the occurrence: another record of the same kind is a new one and rings, the same record read
     * again is the same one. An alarm read more than [ALARM_SOUND_MAX_AGE_MINUTES] after it happened (AAPS was off or
     * out of range) is information only: it must not ring as if it had just happened.
     */
    fun pumpLog(alarm: PumpLogAlarm, eventTime: Long) {
        val late = isLate(eventTime)
        val severity = if (late) AlertSeverity.INFO else alarm.effect.severity ?: AlertSeverity.CRITICAL
        aapsLogger.debug(LTag.PUMPCOMM, "Pump log alarm: ${alarm.kind.name} ${alarm.effect}" + if (late) ", read late: $severity" else "")
        alerts.raise(
            Alert(
                kind = alarm.kind,
                key = alarm.kind.key,
                severity = severity,
                title = alarm.kind.title,
                text = alarm.text,
                raisedAt = eventTime,
                lifetime = AlertLifetime.EVENT
            )
        )
    }

    /** Whether a pump log alarm the pump logged at [eventTime] is read too late to ring, see [pumpLog]. */
    fun isLate(eventTime: Long): Boolean = dateUtil.now() - eventTime >= T.mins(ALARM_SOUND_MAX_AGE_MINUTES).msecs()

    /** AAPS counts less for a bolus now, as the pump log showed, and [text] says how much. Information only. */
    fun bolusCorrected(text: TextRef) {
        val kind = EquilAlertKind.BOLUS_CORRECTED
        alerts.raise(
            Alert(
                kind = kind,
                key = kind.key,
                severity = AlertSeverity.INFO,
                title = kind.title,
                text = text,
                raisedAt = dateUtil.now(),
                lifetime = AlertLifetime.EVENT
            )
        )
    }

    /** The battery level of the pump [serial], [percent], see [level]. */
    fun battery(percent: Int, serial: String) =
        level(
            EquilAlertKind.BATTERY, BATTERY_STEPS.lastOrNull { percent <= it }, serial,
            effectOf = { DosingEffect.SOON },
            textOf = { TextRef.AndroidRes(R.string.equil_low_battery_level).withArgs(percent) }
        )

    /**
     * The insulin left in the pump [serial], [units], see [level]. While the pump does not give insulin ([running] false:
     * stopped, or the reservoir is being changed), its reading says nothing new, and only a step reached before is raised
     * again.
     */
    fun reservoir(units: Int, running: Boolean, serial: String) =
        level(
            EquilAlertKind.RESERVOIR, if (running) RESERVOIR_STEPS.lastOrNull { units <= it } else null, serial,
            effectOf = { step -> if (step == 0) DosingEffect.NOW else DosingEffect.SOON },
            textOf = { step ->
                if (step == 0) TextRef.AndroidRes(R.string.equil_reservoir_empty)
                else TextRef.AndroidRes(R.string.equil_low_insulin_level).withArgs(rh.gs(InterfacesStrings.format_insulin_units, units.toDouble()))
            }
        )

    /** A new reservoir, and maybe a new battery: the low levels end. A level still low is raised again as a new one. */
    fun reservoirChanged() {
        alerts.active.value
            .filter { it.source == EquilAlertKind.SOURCE && it.lifetime == AlertLifetime.CONDITION }
            .forEach { alerts.resolve(EquilAlertKind.SOURCE, it.key) }
        preferences.put(EquilStringKey.AlertsRaisedAt, "")
    }

    /** The driver stops: none of its alerts is left. The levels come back with the first reading after a start. */
    fun resolveAll() = alerts.resolveAll(EquilAlertKind.SOURCE)

    /** The pump was removed from AAPS: nothing of it is left. */
    fun pumpRemoved() {
        resolveAll()
        preferences.put(EquilStringKey.AlertsRaisedAt, "")
    }

    /**
     * A level of [kind] that the pump [serial] sent: [newStep] is the lowest step the reading is at or below (lower is
     * worse), or null. One alert per kind, for the lowest step reached. A lower step ends the one before and is a new
     * occurrence, which rings. The battery and the reservoir do not fill up by themselves: a higher reading before the
     * next reservoir change keeps the step reached, as the old alarms rang once per step.
     */
    private fun level(kind: EquilAlertKind, newStep: Int?, serial: String, effectOf: (Int) -> DosingEffect, textOf: (Int) -> TextRef) {
        val prefix = kind.key + "_"
        val stored = storedRaisedAt(serial)
        val reachedKey = stored.keys.firstOrNull { it.startsWith(prefix) }
        val step = listOfNotNull(reachedKey?.removePrefix(prefix)?.toIntOrNull(), newStep).minOrNull() ?: return
        val key = prefix + step
        if (reachedKey != null && reachedKey != key) alerts.resolve(EquilAlertKind.SOURCE, reachedKey)
        val raisedAt = stored[key] ?: dateUtil.now()
        if (key != reachedKey) {
            aapsLogger.debug(LTag.PUMPCOMM, "Pump level: ${kind.name} at or below $step")
            store(serial, stored.filterKeys { !it.startsWith(prefix) } + (key to raisedAt))
        }
        alerts.raise(
            Alert(
                kind = kind,
                key = key,
                severity = effectOf(step).severity ?: AlertSeverity.CRITICAL,
                title = kind.title,
                text = textOf(step),
                raisedAt = raisedAt,
                lifetime = AlertLifetime.CONDITION
            )
        )
    }

    /**
     * The stored start times of the pump [serial]'s levels. Written as `serial|key=time,key=time`: a value of another
     * pump is not used.
     */
    private fun storedRaisedAt(serial: String): Map<String, Long> {
        val stored = preferences.get(EquilStringKey.AlertsRaisedAt)
        val storedSerial = stored.substringBefore('|', missingDelimiterValue = "")
        if (storedSerial.isEmpty() || storedSerial != serial) return emptyMap()
        return stored.substringAfter('|').split(',').mapNotNull { entry ->
            val key = entry.substringBefore('=')
            val time = entry.substringAfter('=', missingDelimiterValue = "").toLongOrNull()
            if (key.isEmpty() || time == null) null else key to time
        }.toMap()
    }

    private fun store(serial: String, raisedAt: Map<String, Long>) =
        preferences.put(
            EquilStringKey.AlertsRaisedAt,
            if (raisedAt.isEmpty()) "" else serial + "|" + raisedAt.entries.joinToString(",") { "${it.key}=${it.value}" }
        )

    companion object {

        /** A pump alarm read later than this after it happened is information only. */
        const val ALARM_SOUND_MAX_AGE_MINUTES = 30L

        /** The battery steps in percent, each one an alert when the level is at or below it. */
        private val BATTERY_STEPS = listOf(10, 4)

        /** The reservoir steps in units, each one an alert when the level is at or below it. 0 is empty. */
        private val RESERVOIR_STEPS = listOf(10, 5, 2, 0)
    }
}
