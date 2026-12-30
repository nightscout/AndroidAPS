package info.nightscout.pump.combov2.alerts

import app.aaps.core.interfaces.alerts.Alert
import app.aaps.core.interfaces.alerts.AlertLifetime
import app.aaps.core.interfaces.alerts.Alerts
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import info.nightscout.comboctl.parser.AlertScreenContent
import info.nightscout.pump.combov2.R
import info.nightscout.pump.combov2.keys.ComboLongNonKey

/**
 * How the Combo driver tells the user what is wrong with the pump, through [Alerts] (`_docs/PUMP_DESIGN.md`, section 2).
 *
 * - What the pump shows on its alert screen, and what the driver found in it (an unknown temp basal or bolus), is an
 *   [AlertLifetime.EVENT]: the user's answer ends it in AAPS. The user confirms an error on the pump separately, so
 *   there is no action.
 * - A wrong active basal profile is an [AlertLifetime.CONDITION]: raised while the pump runs it.
 */
@SingleIn(AppScope::class)
@Inject
class ComboAlerts(
    private val alerts: Alerts,
    private val preferences: Preferences,
    private val dateUtil: DateUtil,
    private val aapsLogger: AAPSLogger
) {

    /** The pump shows [alert], and the driver does not confirm it by itself. */
    fun pumpAlert(alert: AlertScreenContent) {
        val kind = ComboAlertKind.of(alert)
        val code = when (alert) {
            is AlertScreenContent.Warning -> "W${alert.code}"
            is AlertScreenContent.Error   -> "E${alert.code}"
            is AlertScreenContent.None    -> null
        }
        event(
            kind = kind,
            // Two codes of one kind are two alerts: while E6 is not answered, E8 must still ring
            key = if (code != null && kind in KINDS_OF_MANY_CODES) "${kind.key}.$code" else kind.key,
            title = description(alert) ?: kind.title,
            text = if (code == null) TextRef.AndroidRes(R.string.combov2_unrecognized_alert)
            else TextRef.AndroidRes(R.string.combov2_alert_confirm_on_pump, listOf(code))
        )
    }

    /** The pump showed W1, and the driver confirmed it on the pump. */
    fun reservoirLow() = event(ComboAlertKind.LOW_RESERVOIR)

    /** The pump showed W2, and the driver confirmed it on the pump. */
    fun batteryLow() = event(ComboAlertKind.LOW_BATTERY)

    /** The pump ran a temp basal that AAPS did not set, and the driver stopped it. */
    fun unknownTempBasal(percentage: Int, remainingDuration: String) =
        event(
            ComboAlertKind.UNKNOWN_TEMP_BASAL,
            text = TextRef.AndroidRes(R.string.combov2_unknown_tbr_detected, listOf(percentage, remainingDuration))
        )

    /** The bolus was given, and the pump history also had boluses that AAPS did not know about. */
    fun otherBolusesFound() =
        event(ComboAlertKind.UNKNOWN_BOLUS, text = TextRef.AndroidRes(R.string.combov2_bolus_given_other_boluses_found))

    /** The pump runs basal profile [number]. AAPS writes only profile 1. */
    fun activeBasalProfile(number: Int) {
        val kind = ComboAlertKind.WRONG_BASAL_PROFILE
        if (number == 1) {
            if (active(kind.key) != null) alerts.resolve(ComboAlertKind.SOURCE, kind.key)
            if (preferences.get(ComboLongNonKey.WrongBasalProfileSince) != 0L) preferences.put(ComboLongNonKey.WrongBasalProfileSince, 0L)
            return
        }
        // The start is stored, so an app restart raises the same occurrence again and a silence still holds
        val since = preferences.get(ComboLongNonKey.WrongBasalProfileSince).takeIf { it != 0L }
            ?: dateUtil.now().also { preferences.put(ComboLongNonKey.WrongBasalProfileSince, it) }
        alerts.raise(
            Alert(
                kind = kind,
                key = kind.key,
                severity = kind.severity,
                title = kind.title,
                text = TextRef.AndroidRes(R.string.combov2_incorrect_active_basal_profile, listOf(number)),
                raisedAt = since,
                lifetime = AlertLifetime.CONDITION
            )
        )
    }

    /** The driver stops: none of its alerts is left. */
    fun resolveAll() = alerts.resolveAll(ComboAlertKind.SOURCE)

    /** The pump was removed from AAPS: nothing of it is left. */
    fun pumpRemoved() {
        resolveAll()
        preferences.put(ComboLongNonKey.WrongBasalProfileSince, 0L)
    }

    /** The same event again while the user has not answered it is the same occurrence, which does not ring again. */
    private fun event(kind: ComboAlertKind, key: String = kind.key, title: TextRef = kind.title, text: TextRef? = null) {
        aapsLogger.debug(LTag.PUMP, "Pump alert: $key")
        alerts.raise(
            Alert(
                kind = kind,
                key = key,
                severity = kind.severity,
                title = title,
                text = text,
                raisedAt = active(key)?.raisedAt ?: dateUtil.now(),
                lifetime = AlertLifetime.EVENT
            )
        )
    }

    private fun active(key: String): Alert? =
        alerts.active.value.firstOrNull { it.source == ComboAlertKind.SOURCE && it.key == key }

    /** What the code of [alert] means, when it is known and not the title of its kind already. */
    private fun description(alert: AlertScreenContent): TextRef? = when (alert) {
        is AlertScreenContent.Warning -> when (alert.code) {
            4    -> R.string.combov2_warning_4
            10   -> R.string.combov2_warning_10
            else -> null
        }

        is AlertScreenContent.Error   -> when (alert.code) {
            5    -> R.string.combov2_error_5
            6    -> R.string.combov2_error_6
            7    -> R.string.combov2_error_7
            8    -> R.string.combov2_error_8
            9    -> R.string.combov2_error_9
            10   -> R.string.combov2_error_10
            11   -> R.string.combov2_error_11
            else -> null
        }

        is AlertScreenContent.None    -> null
    }?.let { TextRef.AndroidRes(it) }

    private companion object {

        val KINDS_OF_MANY_CODES = setOf(ComboAlertKind.PUMP_ERROR, ComboAlertKind.PUMP_WARNING)
    }
}
