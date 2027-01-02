package app.aaps.pump.tandem.common.alerts

import app.aaps.core.interfaces.alerts.Alert
import app.aaps.core.interfaces.alerts.AlertLifetime
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.pump.tandem.R
import app.aaps.pump.tandem.common.keys.TandemStringNonPreferenceKey
import app.aaps.shared.tests.RecordingAlerts
import app.aaps.shared.tests.TestBase
import com.google.common.truth.Truth.assertThat
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.AlarmStatusResponse.AlarmResponseType
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.AlertStatusResponse.AlertResponseType
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.whenever

class TandemAlertsTest : TestBase() {

    @Mock lateinit var preferences: Preferences
    @Mock lateinit var dateUtil: DateUtil

    private var alerts = RecordingAlerts()
    private var stored = ""
    private var now = START

    private lateinit var sut: TandemAlerts

    @BeforeEach
    fun setup() {
        whenever(preferences.get(TandemStringNonPreferenceKey.AlertsRaisedAt)).thenAnswer { stored }
        doAnswer { stored = it.getArgument(1); null }.whenever(preferences).put(eq(TandemStringNonPreferenceKey.AlertsRaisedAt), any<String>())
        whenever(dateUtil.now()).thenAnswer { now }
        whenever(dateUtil.timeString(any<Long>())).thenReturn("10:30")
        sut = TandemAlerts(alerts, preferences, dateUtil, aapsLogger)
    }

    /** The app restarts: the core has no alert left, the store is still there. */
    private fun restart() {
        alerts = RecordingAlerts()
        sut = TandemAlerts(alerts, preferences, dateUtil, aapsLogger)
    }

    private fun active(key: String): Alert? = alerts.active.value.singleOrNull { it.key == key }
    private fun activeKeys(): List<String> = alerts.active.value.map { it.key }
    private fun text(id: Int, vararg args: Any?): TextRef = TextRef.AndroidRes(id, args.toList())

    private fun pumpAlarms(serial: Long, vararg alarms: AlarmResponseType) =
        sut.pumpReports(serial, TandemPumpNotice.Report.ALARM, TandemPumpAlarm.notices(alarms.toSet()))

    private fun pumpAlerts(serial: Long, vararg alerts: AlertResponseType) =
        sut.pumpReports(serial, TandemPumpNotice.Report.ALERT, TandemPumpAlert.notices(alerts.toSet()))

    private fun malfunction(serial: Long, code: String?) =
        sut.pumpReports(serial, TandemPumpNotice.Report.MALFUNCTION, listOfNotNull(code?.let { TandemPumpNotice.malfunction(it) }))

    // ---- what the pump reports ----------------------------------------------------------------------------------

    @Test
    fun `an alarm of the pump is a critical condition that says what to do`() {
        pumpAlarms(SERIAL, AlarmResponseType.OCCLUSION_ALARM)

        val alert = alerts.raised.single()
        assertThat(alert.kind).isEqualTo(TandemAlertKind.OCCLUSION)
        assertThat(alert.source).isEqualTo("tandem")
        assertThat(alert.severity).isEqualTo(AlertSeverity.CRITICAL)
        assertThat(alert.lifetime).isEqualTo(AlertLifetime.CONDITION)
        assertThat(alert.raisedAt).isEqualTo(START)
        assertThat(alert.title).isEqualTo(TandemAlertKind.OCCLUSION.title)
        assertThat(alert.text).isEqualTo(text(R.string.tandem_pump_alarm_occlusion))
    }

    /** The core rings a new occurrence (another time), and not the same one again. */
    @Test
    fun `an alarm that stays keeps its time at each read`() {
        pumpAlarms(SERIAL, AlarmResponseType.OCCLUSION_ALARM)
        now += 5 * MINUTE
        pumpAlarms(SERIAL, AlarmResponseType.OCCLUSION_ALARM)

        assertThat(alerts.raised.map { it.raisedAt }).containsExactly(START, START)
    }

    @Test
    fun `an alarm that the pump does not report any more ends, the others stay`() {
        pumpAlarms(SERIAL, AlarmResponseType.OCCLUSION_ALARM, AlarmResponseType.BATTERY_SHUTDOWN_ALARM)
        pumpAlarms(SERIAL, AlarmResponseType.BATTERY_SHUTDOWN_ALARM)
        assertThat(activeKeys()).containsExactly("alarm.low_power")

        pumpAlarms(SERIAL)
        assertThat(activeKeys()).isEmpty()
        assertThat(stored).isEmpty()
    }

    @Test
    fun `an alarm that comes back is a new occurrence`() {
        pumpAlarms(SERIAL, AlarmResponseType.OCCLUSION_ALARM)
        pumpAlarms(SERIAL)
        now += 5 * MINUTE
        pumpAlarms(SERIAL, AlarmResponseType.OCCLUSION_ALARM)

        assertThat(active("alarm.occlusion")?.raisedAt).isEqualTo(START + 5 * MINUTE)
    }

    /** All are of the kind "cartridge". An empty one after a removed one is new, so it must ring. */
    @Test
    fun `each cartridge alarm is an occurrence of its own`() {
        pumpAlarms(SERIAL, AlarmResponseType.CARTRIDGE_REMOVED_ALARM)
        now += 5 * MINUTE
        pumpAlarms(SERIAL, AlarmResponseType.EMPTY_CARTRIDGE_ALARM)

        assertThat(activeKeys()).containsExactly("alarm.empty_cartridge")
        assertThat(active("alarm.empty_cartridge")?.kind).isEqualTo(TandemAlertKind.CARTRIDGE)
        assertThat(active("alarm.empty_cartridge")?.raisedAt).isEqualTo(START + 5 * MINUTE)
    }

    @Test
    fun `after an app restart the alarm is the same occurrence`() {
        pumpAlarms(SERIAL, AlarmResponseType.OCCLUSION_ALARM)
        restart()
        now += 5 * MINUTE
        pumpAlarms(SERIAL, AlarmResponseType.OCCLUSION_ALARM)

        assertThat(alerts.raised.single().raisedAt).isEqualTo(START)
    }

    @Test
    fun `the alarm of another pump is a new occurrence`() {
        pumpAlarms(SERIAL, AlarmResponseType.OCCLUSION_ALARM)
        restart()
        now += 5 * MINUTE
        pumpAlarms(OTHER_SERIAL, AlarmResponseType.OCCLUSION_ALARM)

        assertThat(alerts.raised.single().raisedAt).isEqualTo(START + 5 * MINUTE)
    }

    @Test
    fun `times that cannot be read are not used`() {
        stored = "$SERIAL|alarm.occlusion=abc,=5,low_power"
        pumpAlarms(SERIAL, AlarmResponseType.OCCLUSION_ALARM)

        assertThat(alerts.raised.single().raisedAt).isEqualTo(START)
    }

    @Test
    fun `little insulin is a warning that lasts until the pump drops it`() {
        pumpAlerts(SERIAL, AlertResponseType.LOW_INSULIN_ALERT)

        val alert = alerts.raised.single()
        assertThat(alert.kind).isEqualTo(TandemAlertKind.LOW_INSULIN)
        assertThat(alert.severity).isEqualTo(AlertSeverity.WARNING)
        assertThat(alert.lifetime).isEqualTo(AlertLifetime.CONDITION)
        assertThat(alert.text).isEqualTo(text(R.string.tandem_pump_alert_low_insulin))

        pumpAlerts(SERIAL)
        assertThat(activeKeys()).isEmpty()
        assertThat(stored).isEmpty()
    }

    /** Each list is read by itself, and one may be read when another is not. */
    @Test
    fun `an empty list ends only what it has reported`() {
        pumpAlarms(SERIAL, AlarmResponseType.OCCLUSION_ALARM)
        pumpAlerts(SERIAL, AlertResponseType.LOW_INSULIN_ALERT)
        malfunction(SERIAL, "12-0x2071")

        pumpAlerts(SERIAL)
        assertThat(activeKeys()).containsExactly("alarm.occlusion", "malfunction.12-0x2071")
        pumpAlarms(SERIAL)
        assertThat(activeKeys()).containsExactly("malfunction.12-0x2071")
        malfunction(SERIAL, null)
        assertThat(activeKeys()).isEmpty()
    }

    @Test
    fun `another malfunction takes the place of the one before and is a new occurrence`() {
        malfunction(SERIAL, "12-0x2071")
        now += 5 * MINUTE
        malfunction(SERIAL, "9-0x2000")

        assertThat(activeKeys()).containsExactly("malfunction.9-0x2000")
        assertThat(active("malfunction.9-0x2000")?.severity).isEqualTo(AlertSeverity.CRITICAL)
        assertThat(active("malfunction.9-0x2000")?.raisedAt).isEqualTo(START + 5 * MINUTE)
    }

    /** Also an alarm with a name that this app version does not know: its time must not stay in the settings. */
    @Test
    fun `an alarm that ended while the app was off leaves no time`() {
        pumpAlarms(SERIAL, AlarmResponseType.OCCLUSION_ALARM, AlarmResponseType.MOTOR_FAILURE_MODE_ALARM)
        restart()
        pumpAlarms(SERIAL)

        assertThat(stored).isEmpty()
    }

    // ---- pairing code and pump clock ----------------------------------------------------------------------------

    @Test
    fun `a pairing code that is not valid lasts until the pump is paired`() {
        sut.pairingNotValid(SERIAL)
        now += MINUTE
        sut.pairingNotValid(SERIAL)

        assertThat(active("pairing")?.severity).isEqualTo(AlertSeverity.CRITICAL)
        assertThat(active("pairing")?.lifetime).isEqualTo(AlertLifetime.CONDITION)
        assertThat(active("pairing")?.raisedAt).isEqualTo(START)

        sut.pairingDone()
        assertThat(activeKeys()).isEmpty()
        assertThat(stored).isEmpty()
    }

    @Test
    fun `no alarm of the pump does not end the pairing alert`() {
        sut.pairingNotValid(SERIAL)
        pumpAlarms(SERIAL)

        assertThat(activeKeys()).containsExactly("pairing")
    }

    @Test
    fun `a wrong pump clock lasts until it is right`() {
        sut.timeDifference(SERIAL, limit = 60, seconds = 120)

        assertThat(active("time_difference")?.severity).isEqualTo(AlertSeverity.WARNING)
        assertThat(active("time_difference")?.lifetime).isEqualTo(AlertLifetime.CONDITION)
        assertThat(active("time_difference")?.text).isEqualTo(text(R.string.pump_time_difference_too_big, 60, 120))

        sut.timeRight()
        assertThat(activeKeys()).isEmpty()
    }

    // ---- what happened once -------------------------------------------------------------------------------------

    @Test
    fun `each event has its severity and its text, and the answer ends it`() {
        fun check(kind: TandemAlertKind, severity: AlertSeverity, text: TextRef?, raise: () -> Unit) {
            raise()
            val alert = active(kind.key)
            assertThat(alert?.kind).isEqualTo(kind)
            assertThat(alert?.severity).isEqualTo(severity)
            assertThat(alert?.lifetime).isEqualTo(AlertLifetime.EVENT)
            assertThat(alert?.text).isEqualTo(text)
            alerts.dismiss(TandemAlertKind.SOURCE, kind.key)
            assertThat(activeKeys()).isEmpty()
        }
        check(TandemAlertKind.BOLUS_NOT_CONFIRMED, AlertSeverity.CRITICAL, text(R.string.tandem_notification_bolus_not_confirmed)) { sut.bolusNotConfirmed() }
        check(TandemAlertKind.BOLUS_NOT_STOPPED, AlertSeverity.CRITICAL, text(R.string.tandem_bolus_not_stopped, 2.0, 2.5)) { sut.bolusNotStopped(2.0, 2.5) }
        check(TandemAlertKind.TEMP_BASAL_MAY_RUN, AlertSeverity.CRITICAL, text(R.string.tandem_removed_not_reached, "10:30")) { sut.tempBasalMayRun("10:30") }
        check(TandemAlertKind.PROFILE, AlertSeverity.WARNING, text(R.string.tandem_error_profile_only_16_segments)) { sut.profileTooLong() }
        check(TandemAlertKind.COMMAND_FAILED, AlertSeverity.WARNING, text(R.string.tandem_alert_command_failed_text, "X")) { sut.commandFailed("X") }
        check(TandemAlertKind.SETTINGS_NOT_CHANGED, AlertSeverity.WARNING, text(R.string.tandem_notification_pump_settings_failed_to_change, "A, B")) { sut.settingsNotChanged("A, B") }
        check(TandemAlertKind.SITE_REMINDER, AlertSeverity.WARNING, text(R.string.tandem_notification_site_reminder)) { sut.siteReminder() }
        check(TandemAlertKind.SETTINGS_CHANGED, AlertSeverity.INFO, text(R.string.tandem_notification_pump_settings_changed, "A")) { sut.settingsChanged("A") }
        check(TandemAlertKind.TIME_UPDATED, AlertSeverity.INFO, null) { sut.timeUpdated() }
        assertThat(stored).isEmpty()
    }

    @Test
    fun `another bolus that is not confirmed rings again`() {
        sut.bolusNotConfirmed()
        now += MINUTE
        sut.bolusNotConfirmed()

        assertThat(alerts.raised.map { it.raisedAt }).containsExactly(START, START + MINUTE).inOrder()
    }

    /** AAPS sends a profile that failed again and again. */
    @Test
    fun `a profile that is too long is told once until the user answers`() {
        sut.profileTooLong()
        now += 5 * MINUTE
        sut.profileTooLong()
        assertThat(alerts.raised).hasSize(1)

        alerts.dismiss(TandemAlertKind.SOURCE, "profile")
        sut.profileTooLong()
        assertThat(alerts.raised).hasSize(2)
    }

    // ---- the end of alerts --------------------------------------------------------------------------------------

    @Test
    fun `old information ends by itself, what the user must see does not`() {
        sut.timeUpdated()
        sut.siteReminder()
        sut.bolusNotConfirmed()
        now += TandemAlerts.INFO_SHOWN_MINUTES * MINUTE - 1
        sut.settingsChanged("A")
        sut.endOldInfo()
        assertThat(activeKeys()).containsExactly("time_updated", "site_reminder", "bolus_not_confirmed", "settings_changed")

        now += 1
        sut.endOldInfo()
        assertThat(activeKeys()).containsExactly("site_reminder", "bolus_not_confirmed", "settings_changed")
    }

    /** The pump still holds it, so only the pump ends it. */
    @Test
    fun `information that the pump holds does not end by itself`() {
        pumpAlerts(SERIAL, AlertResponseType.MIN_BASAL_ALERT)
        assertThat(alerts.raised.single().severity).isEqualTo(AlertSeverity.INFO)
        now += TandemAlerts.INFO_SHOWN_MINUTES * MINUTE
        sut.endOldInfo()

        assertThat(activeKeys()).containsExactly("alert.low_basal")
    }

    @Test
    fun `a stop ends all alerts and keeps the times`() {
        pumpAlarms(SERIAL, AlarmResponseType.OCCLUSION_ALARM)
        sut.siteReminder()
        sut.resolveAll()
        assertThat(activeKeys()).isEmpty()

        now += 5 * MINUTE
        pumpAlarms(SERIAL, AlarmResponseType.OCCLUSION_ALARM)
        assertThat(active("alarm.occlusion")?.raisedAt).isEqualTo(START)
    }

    @Test
    fun `a removed pump leaves no alert and no time`() {
        pumpAlarms(SERIAL, AlarmResponseType.OCCLUSION_ALARM)
        sut.pairingNotValid(SERIAL)
        sut.pumpRemoved()

        assertThat(activeKeys()).isEmpty()
        assertThat(stored).isEmpty()
    }

    private companion object {

        const val START = 1_700_000_000_000L
        const val MINUTE = 60_000L
        const val SERIAL = 1234567L
        const val OTHER_SERIAL = 7654321L
    }
}
