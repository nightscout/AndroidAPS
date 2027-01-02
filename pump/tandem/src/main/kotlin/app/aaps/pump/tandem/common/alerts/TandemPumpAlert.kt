package app.aaps.pump.tandem.common.alerts

import androidx.annotation.StringRes
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.tandem.R
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.AlertStatusResponse.AlertResponseType

/**
 * The alerts of the pump that AAPS knows: the [kind] of its alert, what the user has to do, and the pump's own alerts
 * that mean it. The pump calls them alerts, not alarms ([TandemPumpAlarm]), but some of them still affect dosing.
 */
enum class TandemPumpAlert(val kind: TandemAlertKind, @StringRes val textId: Int, private vararg val causes: AlertResponseType) {

    LOW_INSULIN(
        TandemAlertKind.LOW_INSULIN, R.string.tandem_pump_alert_low_insulin,
        AlertResponseType.LOW_INSULIN_ALERT,
        AlertResponseType.LOW_INSULIN_ALERT2
    ),
    LOW_BATTERY(
        TandemAlertKind.LOW_BATTERY, R.string.tandem_pump_alert_low_battery,
        AlertResponseType.LOW_POWER_ALERT,
        AlertResponseType.LOW_POWER_ALERT2,
        AlertResponseType.LIPO_SUPER_LOW_ALERT,
        AlertResponseType.LIPO_INSUFF_POWER_ALERT
    ),
    AUTO_OFF(
        TandemAlertKind.AUTO_OFF_SOON, R.string.tandem_pump_alert_auto_off,
        AlertResponseType.AUTO_OFF_ALERT
    ),
    RESTART(
        TandemAlertKind.PUMP_RESTART, R.string.tandem_pump_alert_restart,
        AlertResponseType.PUMP_REBOOTING_ALERT
    ),

    /** The pump stops the insulin for a cartridge change, and it stays off until the change is finished. */
    CHANGE_NOT_FINISHED(
        TandemAlertKind.CHANGE_NOT_FINISHED, R.string.tandem_pump_alert_change_not_finished,
        AlertResponseType.INCOMPLETE_CARTRIDGE_CHANGE_ALERT,
        AlertResponseType.INCOMPLETE_FILL_TUBING_ALERT,
        AlertResponseType.FILL_TUBING_STILL_IN_PROGRESS,
        AlertResponseType.INCOMPLETE_FILL_CANNULA_ALERT
    ),

    /** The pump's own loop changed the basal, so AAPS counts insulin that was not given. */
    PUMP_LOOP(
        TandemAlertKind.PUMP_LOOP, R.string.tandem_pump_alert_pump_loop,
        AlertResponseType.BASAL_IQ_ALERT,
        AlertResponseType.CONTROL_IQ_LOW
    ),
    MAX_BASAL(
        TandemAlertKind.MAX_BASAL, R.string.tandem_pump_alert_max_basal,
        AlertResponseType.MAX_BASAL_RATE_ALERT,
        AlertResponseType.MAX_BASAL_ALERT,
        AlertResponseType.USER_SET_MAX_BASAL_ALERT
    ),
    NOT_CHARGING(
        TandemAlertKind.NOT_CHARGING, R.string.tandem_pump_alert_not_charging,
        AlertResponseType.USB_CONNECTION_ALERT,
        AlertResponseType.POWER_SOURCE_ALERT
    ),
    BOLUS_NOT_STARTED(
        TandemAlertKind.BOLUS_NOT_STARTED, R.string.tandem_pump_alert_bolus_not_started,
        AlertResponseType.INCOMPLETE_BOLUS_ALERT,
        AlertResponseType.INCOMPLETE_TEMP_RATE_ALERT,
        AlertResponseType.QUICK_BOLUS_ALERT
    ),

    /** The loop lowers the basal often, so this is no more than information. */
    LOW_BASAL(
        TandemAlertKind.LOW_BASAL, R.string.tandem_pump_alert_low_basal,
        AlertResponseType.MIN_BASAL_ALERT,
        AlertResponseType.MIN_BASAL_ALERT2
    );

    companion object {

        /**
         * Not shown, because they say nothing about the pump for a user of AAPS: the pump's own CGM (AAPS has its own source of
         * glucose), a pairing that is done, a phone that was away (AAPS has an alarm of its own for that), and the pump's own
         * loop being off, as AAPS wants it.
         */
        val NOT_SHOWN: Set<AlertResponseType> = setOf(
            AlertResponseType.LOW_TRANSMITTER_ALERT,
            AlertResponseType.TRANSMITTER_ALERT,
            AlertResponseType.FSL2_SUPPORT_PACKAGE_ERROR_ALERT,
            AlertResponseType.SENSOR_EXPIRING_ALERT,
            AlertResponseType.DEVICE_CONNECTION_ERROR,
            AlertResponseType.CGM_GRAPH_REMOVED,
            AlertResponseType.INCOMPLETE_CALIBRATION,
            AlertResponseType.CALIBRATION_TIMEOUT,
            AlertResponseType.INVALID_TRANSMITTER_ID,
            AlertResponseType.TRANSMITTER_END_OF_LIFE,
            AlertResponseType.CGM_ERROR,
            AlertResponseType.CGM_ERROR2,
            AlertResponseType.CGM_ERROR3,
            AlertResponseType.CGM_INCOMPATIBLE_ALERT,
            AlertResponseType.TRANSMITTER_EXPIRING_ALERT,
            AlertResponseType.TRANSMITTER_EXPIRING_ALERT2,
            AlertResponseType.TRANSMITTER_EXPIRING_ALERT3,
            AlertResponseType.CGM_UNAVAILABLE,
            AlertResponseType.SENSOR_ALERT,
            AlertResponseType.DEVICE_PAIRED,
            AlertResponseType.CONTROLLER_CONNECTION_LOST_ALERT,
            AlertResponseType.FCL_AUTOMATION_OFF_ALERT
        )

        /** What AAPS shows for the [alerts] the pump has now. One that AAPS does not know is shown with the pump's own name. */
        fun notices(alerts: Set<AlertResponseType>): List<TandemPumpNotice> {
            val known = entries.filter { alert -> alert.causes.any { it in alerts } }
                .map { TandemPumpNotice(TandemPumpNotice.Report.ALERT, it.kind, it.name.lowercase(), TextRef.AndroidRes(it.textId)) }
            val other = alerts.filter { cause -> cause !in NOT_SHOWN && entries.none { cause in it.causes } }
                .map {
                    TandemPumpNotice(
                        TandemPumpNotice.Report.ALERT, TandemAlertKind.OTHER_ALERT, it.name.lowercase(),
                        TextRef.AndroidRes(R.string.tandem_pump_alert_other, listOf(it.name))
                    )
                }
            return known + other
        }
    }
}
