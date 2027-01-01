package app.aaps.pump.tandem.common.alerts

import androidx.annotation.StringRes
import app.aaps.pump.tandem.R
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.AlarmStatusResponse.AlarmResponseType

/**
 * The alarms of the pump that AAPS shows: the [kind] of its alert, what the user has to do, and the pump's own alarms
 * that mean it. Each is an occurrence of its own, so "empty cartridge" rings after "cartridge removed".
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
    );

    /** The key of its alert, and of its start time in the settings. */
    val key: String get() = name.lowercase()

    companion object {

        /**
         * What AAPS shows for the alarms the pump has now. Some alarms of the pump are not shown yet. An empty cartridge
         * also stops the insulin, so "delivery is off" would say the same again.
         */
        fun of(alarms: Set<AlarmResponseType>): Set<TandemPumpAlarm> {
            val shown = entries.filter { alarm -> alarm.causes.any { it in alarms } }.toSet()
            return if (EMPTY_CARTRIDGE in shown) shown - DELIVERY_OFF else shown
        }
    }
}
