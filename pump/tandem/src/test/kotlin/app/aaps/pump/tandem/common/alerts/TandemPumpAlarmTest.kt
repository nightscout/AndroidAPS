package app.aaps.pump.tandem.common.alerts

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.AlarmStatusResponse.AlarmResponseType
import org.junit.jupiter.api.Test

class TandemPumpAlarmTest {

    private fun shown(vararg alarms: AlarmResponseType) = TandemPumpAlarm.of(alarms.toSet())

    @Test
    fun `no alarm shows nothing`() {
        assertThat(shown()).isEmpty()
    }

    @Test
    fun `an alarm that is not shown yet shows nothing`() {
        assertThat(shown(AlarmResponseType.AUTO_OFF_ALARM)).isEmpty()
    }

    @Test
    fun `each alarm of the pump`() {
        fun check(expected: TandemPumpAlarm, vararg alarms: AlarmResponseType) = alarms.forEach {
            assertWithMessage(it.name).that(shown(it)).containsExactly(expected)
        }
        check(TandemPumpAlarm.OCCLUSION, AlarmResponseType.OCCLUSION_ALARM, AlarmResponseType.OCCLUSION_ALARM2)
        check(TandemPumpAlarm.NO_CARTRIDGE, AlarmResponseType.CARTRIDGE_REMOVED_ALARM, AlarmResponseType.NO_CARTRIDGE_DETECTED_ALARM)
        check(TandemPumpAlarm.EMPTY_CARTRIDGE, AlarmResponseType.EMPTY_CARTRIDGE_ALARM)
        check(
            TandemPumpAlarm.CARTRIDGE_ISSUE,
            AlarmResponseType.CARTRIDGE_ALARM_DELIVERY_NOT_STOPPED, AlarmResponseType.CARTRIDGE_ALARM_SPOOL_MOVE, AlarmResponseType.CARTRIDGE_ALARM_P2,
            AlarmResponseType.CARTRIDGE_ALARM_VENT_NOT_WORKING, AlarmResponseType.CARTRIDGE_ALARM_DELIVERY_REQUEST_FAIL,
            AlarmResponseType.CARTRIDGE_ALARM_LIQ_EX, AlarmResponseType.CARTRIDGE_ALARM_MOTOR_PICASSO,
            AlarmResponseType.CARTRIDGE_ALARM_MOTOR_CART_RANGE_LOW, AlarmResponseType.CARTRIDGE_ALARM_MOTOR_STALL,
            AlarmResponseType.CARTRIDGE_ALARM_MOTOR_VENT_STALL, AlarmResponseType.CARTRIDGE_ALARM_MOTOR_HALL_EFFECT_FAIL
        )
        check(TandemPumpAlarm.LOW_POWER, AlarmResponseType.BATTERY_SHUTDOWN_ALARM, AlarmResponseType.LIPO_INSUFF_POWER_ALARM)
        check(
            TandemPumpAlarm.ENVIRONMENT,
            AlarmResponseType.TEMPERATURE_ALARM, AlarmResponseType.TEMPERATURE_ALARM2, AlarmResponseType.TEMPERATURE_ALARM3,
            AlarmResponseType.ALTITUDE_ALARM, AlarmResponseType.ATMOSPHERIC_PRESSURE_OUT_OF_RANGE_ALARM
        )
        check(TandemPumpAlarm.DELIVERY_OFF, AlarmResponseType.RESUME_PUMP_ALARM, AlarmResponseType.RESUME_PUMP_ALARM2)
    }

    @Test
    fun `an empty cartridge hides that the delivery is off`() {
        assertThat(shown(AlarmResponseType.EMPTY_CARTRIDGE_ALARM, AlarmResponseType.RESUME_PUMP_ALARM)).containsExactly(TandemPumpAlarm.EMPTY_CARTRIDGE)
    }

    @Test
    fun `different alarms are all shown`() {
        assertThat(shown(AlarmResponseType.OCCLUSION_ALARM, AlarmResponseType.BATTERY_SHUTDOWN_ALARM, AlarmResponseType.RESUME_PUMP_ALARM))
            .containsExactly(TandemPumpAlarm.OCCLUSION, TandemPumpAlarm.LOW_POWER, TandemPumpAlarm.DELIVERY_OFF)
    }
}
