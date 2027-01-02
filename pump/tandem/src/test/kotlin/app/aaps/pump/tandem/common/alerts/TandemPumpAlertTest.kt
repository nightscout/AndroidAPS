package app.aaps.pump.tandem.common.alerts

import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.tandem.R
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.AlertStatusResponse.AlertResponseType
import org.junit.jupiter.api.Test

/** Acceptance T4 for the alerts of the pump: each one that pumpX2 knows has its kind, or is not shown on purpose. */
class TandemPumpAlertTest {

    private fun notices(vararg alerts: AlertResponseType) = TandemPumpAlert.notices(alerts.toSet())

    @Test
    fun `every alert of the pump is shown once, except the ones that are left out on purpose`() {
        AlertResponseType.entries.forEach { alert ->
            val expected = if (alert in TandemPumpAlert.NOT_SHOWN) 0 else 1
            assertWithMessage(alert.name).that(notices(alert)).hasSize(expected)
        }
    }

    @Test
    fun `each alert has the kind that fits what the user must do`() {
        fun check(expected: TandemAlertKind, vararg alerts: AlertResponseType) = alerts.forEach {
            assertWithMessage(it.name).that(notices(it).map { notice -> notice.kind }).containsExactly(expected)
        }
        check(TandemAlertKind.LOW_INSULIN, AlertResponseType.LOW_INSULIN_ALERT, AlertResponseType.LOW_INSULIN_ALERT2)
        check(
            TandemAlertKind.LOW_BATTERY,
            AlertResponseType.LOW_POWER_ALERT, AlertResponseType.LOW_POWER_ALERT2, AlertResponseType.LIPO_SUPER_LOW_ALERT, AlertResponseType.LIPO_INSUFF_POWER_ALERT
        )
        check(TandemAlertKind.AUTO_OFF_SOON, AlertResponseType.AUTO_OFF_ALERT)
        check(TandemAlertKind.PUMP_RESTART, AlertResponseType.PUMP_REBOOTING_ALERT)
        check(
            TandemAlertKind.CHANGE_NOT_FINISHED,
            AlertResponseType.INCOMPLETE_CARTRIDGE_CHANGE_ALERT, AlertResponseType.INCOMPLETE_FILL_TUBING_ALERT,
            AlertResponseType.FILL_TUBING_STILL_IN_PROGRESS, AlertResponseType.INCOMPLETE_FILL_CANNULA_ALERT
        )
        check(TandemAlertKind.PUMP_LOOP, AlertResponseType.BASAL_IQ_ALERT, AlertResponseType.CONTROL_IQ_LOW)
        check(TandemAlertKind.MAX_BASAL, AlertResponseType.MAX_BASAL_RATE_ALERT, AlertResponseType.MAX_BASAL_ALERT, AlertResponseType.USER_SET_MAX_BASAL_ALERT)
        check(TandemAlertKind.NOT_CHARGING, AlertResponseType.USB_CONNECTION_ALERT, AlertResponseType.POWER_SOURCE_ALERT)
        check(
            TandemAlertKind.BOLUS_NOT_STARTED,
            AlertResponseType.INCOMPLETE_BOLUS_ALERT, AlertResponseType.INCOMPLETE_TEMP_RATE_ALERT, AlertResponseType.QUICK_BOLUS_ALERT
        )
        check(TandemAlertKind.LOW_BASAL, AlertResponseType.MIN_BASAL_ALERT, AlertResponseType.MIN_BASAL_ALERT2)
        check(TandemAlertKind.OTHER_ALERT, AlertResponseType.DATA_ERROR_ALERT, AlertResponseType.BUTTON_ALERT, AlertResponseType.BLE_HW_ERROR_ALERT)
    }

    /** AAPS has its own source of glucose, so the pump's CGM says nothing to the user. */
    @Test
    fun `an alert about the pump's own CGM is not shown`() {
        assertThat(notices(AlertResponseType.LOW_TRANSMITTER_ALERT, AlertResponseType.SENSOR_ALERT, AlertResponseType.CGM_ERROR)).isEmpty()
    }

    @Test
    fun `an alert that AAPS does not know has the name of the pump in its text`() {
        val notice = notices(AlertResponseType.DATA_ERROR_ALERT).single()

        assertThat(notice.key).isEqualTo("alert.data_error_alert")
        assertThat(notice.text).isEqualTo(TextRef.AndroidRes(R.string.tandem_pump_alert_other, listOf("DATA_ERROR_ALERT")))
    }

    @Test
    fun `two alerts that mean the same are one, others are each shown`() {
        assertThat(
            notices(AlertResponseType.LOW_INSULIN_ALERT, AlertResponseType.LOW_INSULIN_ALERT2, AlertResponseType.LOW_POWER_ALERT).map { it.key }
        ).containsExactly("alert.low_insulin", "alert.low_battery")
    }

    @Test
    fun `a malfunction rings with the code that the support asks for`() {
        val notice = TandemPumpNotice.malfunction("12-0x2071")

        assertThat(notice.kind).isEqualTo(TandemAlertKind.MALFUNCTION)
        assertThat(notice.key).isEqualTo("malfunction.12-0x2071")
        assertThat(notice.text).isEqualTo(TextRef.AndroidRes(R.string.tandem_pump_malfunction, listOf("12-0x2071")))
    }
}
