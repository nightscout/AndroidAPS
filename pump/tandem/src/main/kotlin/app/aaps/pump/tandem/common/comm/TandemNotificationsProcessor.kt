package app.aaps.pump.tandem.common.comm

import app.aaps.pump.tandem.common.data.defs.TandemNotificationType
import app.aaps.pump.tandem.common.util.TandemPumpUtil
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.AlarmStatusResponse.AlarmResponseType
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

@SingleIn(AppScope::class)
@Inject
class TandemNotificationsProcessor(
    val tandemPumpUtil: TandemPumpUtil
) {


    fun processAlarms(alarms: MutableSet<AlarmResponseType>) {

        val alarmNotifications = HashSet<TandemNotificationType>()

        for (alarm in alarms) {

            when (alarm) {

                AlarmResponseType.OCCLUSION_ALARM,
                AlarmResponseType.OCCLUSION_ALARM2                        -> {
                    alarmNotifications.add(TandemNotificationType.TandemPumpAlarmOcclusion)
                }

                AlarmResponseType.CARTRIDGE_REMOVED_ALARM,
                AlarmResponseType.NO_CARTRIDGE_DETECTED_ALARM             -> {
                    alarmNotifications.add(TandemNotificationType.TandemPumpAlarmNoCartridge)
                }

                AlarmResponseType.EMPTY_CARTRIDGE_ALARM                   -> {
                    alarmNotifications.add(TandemNotificationType.TandemPumpAlarmEmptyCartridge)
                }

                AlarmResponseType.RESUME_PUMP_ALARM,
                AlarmResponseType.RESUME_PUMP_ALARM2                      -> {
                    alarmNotifications.add(TandemNotificationType.TandemPumpAlarmInsulinDeliveryOff)
                }


                AlarmResponseType.BATTERY_SHUTDOWN_ALARM,
                AlarmResponseType.LIPO_INSUFF_POWER_ALARM                 -> {
                    alarmNotifications.add(TandemNotificationType.TandemPumpAlarmLowPower)
                }


                AlarmResponseType.TEMPERATURE_ALARM,
                AlarmResponseType.TEMPERATURE_ALARM2,
                AlarmResponseType.ALTITUDE_ALARM,
                AlarmResponseType.ATMOSPHERIC_PRESSURE_OUT_OF_RANGE_ALARM,
                AlarmResponseType.TEMPERATURE_ALARM3                      -> {
                    alarmNotifications.add(TandemNotificationType.TandemPumpAlarmEnvironmentIssue)
                }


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
                AlarmResponseType.CARTRIDGE_ALARM_MOTOR_HALL_EFFECT_FAIL  -> {
                    alarmNotifications.add(TandemNotificationType.TandemPumpAlarmCartridgeIssue)
                }

                else                                                      -> {
                    // some alarms are ignored for now
                }

            }

        }

        if (alarmNotifications.isNotEmpty()) {
            if (alarmNotifications.contains(TandemNotificationType.TandemPumpAlarmEmptyCartridge) &&
                    alarmNotifications.contains(TandemNotificationType.TandemPumpAlarmInsulinDeliveryOff)) {
                alarmNotifications.remove(TandemNotificationType.TandemPumpAlarmInsulinDeliveryOff)
            }

            for (alarmNotification in alarmNotifications) {
                tandemPumpUtil.sendNotification(alarmNotification)
            }
        }

    }



}
