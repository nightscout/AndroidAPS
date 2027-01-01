package app.aaps.pump.tandem.common.alerts

import androidx.annotation.StringRes
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.tandem.R
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.AlarmStatusResponse.AlarmResponseType

/**
 * The alarms of the pump that AAPS knows: the [kind] of its alert, what the user has to do, and the pump's own alarms
 * that mean it. With an alarm the pump gives no insulin, or not as it should. See [TandemPumpAlert] for its alerts.
 */
enum class TandemPumpAlarm(val kind: TandemAlertKind, @StringRes val textId: Int, private vararg val causes: AlarmResponseType) {

    OCCLUSION(
        TandemAlertKind.OCCLUSION, R.string.tandem_pump_alarm_occlusion,
        AlarmResponseType.OCCLUSION_ALARM,
        AlarmResponseType.OCCLUSION_ALARM2
    ),
    NO_CARTRIDGE(
        TandemAlertKind.CARTRIDGE, R.string.tandem_pump_alarm_no_cartridge,
        AlarmResponseType.CARTRIDGE_REMOVED_ALARM,
        AlarmResponseType.NO_CARTRIDGE_DETECTED_ALARM
    ),
    EMPTY_CARTRIDGE(
        TandemAlertKind.CARTRIDGE, R.string.tandem_pump_alarm_empty_cartridge,
        AlarmResponseType.EMPTY_CARTRIDGE_ALARM
    ),
    CARTRIDGE_ISSUE(
        TandemAlertKind.CARTRIDGE, R.string.tandem_pump_alarm_cartridge_issue,
        AlarmResponseType.CARTRIDGE_ALARM_DELIVERY_NOT_STOPPED,
        AlarmResponseType.CARTRIDGE_ALARM_SPOOL_MOVE,
        AlarmResponseType.CARTRIDGE_ALARM_P2,
        AlarmResponseType.CARTRIDGE_ALARM_VENT_NOT_WORKING,
        AlarmResponseType.CARTRIDGE_ALARM_DELIVERY_REQUEST_FAIL,
        AlarmResponseType.CARTRIDGE_ALARM_LIQ_EX,
        AlarmResponseType.CARTRIDGE_ALARM_MOTOR_PICASSO,
        AlarmResponseType.CARTRIDGE_ALARM_MOTOR_CART_RANGE_LOW,
        AlarmResponseType.CARTRIDGE_ALARM_MOTOR_STALL,
        AlarmResponseType.CARTRIDGE_ALARM_MOTOR_VENT_STALL,
        AlarmResponseType.CARTRIDGE_ALARM_MOTOR_HALL_EFFECT_FAIL
    ),
    LOW_POWER(
        TandemAlertKind.BATTERY, R.string.tandem_pump_alarm_low_power,
        AlarmResponseType.BATTERY_SHUTDOWN_ALARM,
        AlarmResponseType.LIPO_INSUFF_POWER_ALARM
    ),
    ENVIRONMENT(
        TandemAlertKind.ENVIRONMENT, R.string.tandem_pump_alarm_environment_issue,
        AlarmResponseType.TEMPERATURE_ALARM,
        AlarmResponseType.TEMPERATURE_ALARM2,
        AlarmResponseType.TEMPERATURE_ALARM3,
        AlarmResponseType.ALTITUDE_ALARM,
        AlarmResponseType.ATMOSPHERIC_PRESSURE_OUT_OF_RANGE_ALARM
    ),
    DELIVERY_OFF(
        TandemAlertKind.DELIVERY_OFF, R.string.tandem_pump_alarm_delivery_off,
        AlarmResponseType.RESUME_PUMP_ALARM,
        AlarmResponseType.RESUME_PUMP_ALARM2
    ),
    AUTO_OFF(
        TandemAlertKind.AUTO_OFF, R.string.tandem_pump_alarm_auto_off,
        AlarmResponseType.AUTO_OFF_ALARM
    ),
    RESET(
        TandemAlertKind.PUMP_RESTART, R.string.tandem_pump_alarm_reset,
        AlarmResponseType.PUMP_RESET_ALARM,
        AlarmResponseType.AUXCPU_SYSTEM_RESET_ALARM
    );

    companion object {

        /**
         * What AAPS shows for the [alarms] the pump has now. An empty cartridge also stops the insulin, so "delivery is off"
         * would say the same again. An alarm that AAPS does not know rings too, with the pump's own name.
         */
        fun notices(alarms: Set<AlarmResponseType>): List<TandemPumpNotice> {
            val active = entries.filter { alarm -> alarm.causes.any { it in alarms } }
            val known = (if (EMPTY_CARTRIDGE in active) active - DELIVERY_OFF else active)
                .map { TandemPumpNotice(TandemPumpNotice.Report.ALARM, it.kind, it.name.lowercase(), TextRef.AndroidRes(it.textId)) }
            val other = alarms.filter { cause -> entries.none { cause in it.causes } }
                .map {
                    TandemPumpNotice(
                        TandemPumpNotice.Report.ALARM, TandemAlertKind.OTHER_ALARM, it.name.lowercase(),
                        TextRef.AndroidRes(R.string.tandem_pump_alarm_other, listOf(it.name))
                    )
                }
            return known + other
        }
    }
}
