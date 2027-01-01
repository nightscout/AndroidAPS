package app.aaps.pump.tandem.common.alerts

import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.tandem.R
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.AlarmStatusResponse.AlarmResponseType
import org.junit.jupiter.api.Test

/** Acceptance T4 for the alarms of the pump: each one that pumpX2 knows has its kind and its text. */
class TandemPumpAlarmTest {

    private fun notices(vararg alarms: AlarmResponseType) = TandemPumpAlarm.notices(alarms.toSet())
    private fun shown(vararg alarms: AlarmResponseType) = notices(*alarms).map { it.name }

    @Test
    fun `no alarm shows nothing`() {
        assertThat(shown()).isEmpty()
    }

    @Test
    fun `every alarm of the pump rings, also one that AAPS does not know`() {
        AlarmResponseType.entries.forEach { alarm ->
            val notice = notices(alarm).single()
            assertWithMessage(alarm.name).that(notice.kind.levels).containsExactly(AlertSeverity.CRITICAL)
            assertWithMessage(alarm.name).that(notice.report).isEqualTo(TandemPumpNotice.Report.ALARM)
        }
    }

    @Test
    fun `an alarm that AAPS does not know has the name of the pump in its text`() {
        val notice = notices(AlarmResponseType.MOTOR_FAILURE_MODE_ALARM).single()

        assertThat(notice.kind).isEqualTo(TandemAlertKind.OTHER_ALARM)
        assertThat(notice.key).isEqualTo("alarm.motor_failure_mode_alarm")
        assertThat(notice.text).isEqualTo(TextRef.AndroidRes(R.string.tandem_pump_alarm_other, listOf("MOTOR_FAILURE_MODE_ALARM")))
    }

    @Test
    fun `a known alarm has its kind, its key and its text`() {
        val notice = notices(AlarmResponseType.OCCLUSION_ALARM).single()

        assertThat(notice.kind).isEqualTo(TandemAlertKind.OCCLUSION)
        assertThat(notice.key).isEqualTo("alarm.occlusion")
        assertThat(notice.text).isEqualTo(TextRef.AndroidRes(R.string.tandem_pump_alarm_occlusion))
    }

    @Test
    fun `each alarm of the pump`() {
        fun check(expected: TandemPumpAlarm, vararg alarms: AlarmResponseType) = alarms.forEach {
            assertWithMessage(it.name).that(shown(it)).containsExactly(expected.name.lowercase())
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
        check(TandemPumpAlarm.AUTO_OFF, AlarmResponseType.AUTO_OFF_ALARM)
        check(TandemPumpAlarm.RESET, AlarmResponseType.PUMP_RESET_ALARM, AlarmResponseType.AUXCPU_SYSTEM_RESET_ALARM)
    }

    @Test
    fun `an empty cartridge hides that the delivery is off`() {
        assertThat(shown(AlarmResponseType.EMPTY_CARTRIDGE_ALARM, AlarmResponseType.RESUME_PUMP_ALARM)).containsExactly("empty_cartridge")
    }

    @Test
    fun `different alarms are all shown`() {
        assertThat(shown(AlarmResponseType.OCCLUSION_ALARM, AlarmResponseType.BATTERY_SHUTDOWN_ALARM, AlarmResponseType.RESUME_PUMP_ALARM))
            .containsExactly("occlusion", "low_power", "delivery_off")
    }
}
