package app.aaps.pump.diaconn.alerts

import app.aaps.core.interfaces.alerts.Alert
import app.aaps.core.interfaces.alerts.AlertChoice
import app.aaps.core.interfaces.alerts.AlertKind
import app.aaps.core.interfaces.alerts.AlertLifetime
import app.aaps.core.interfaces.alerts.AlertSetting
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.alerts.AlertSound
import app.aaps.core.interfaces.alerts.Alerts
import app.aaps.core.interfaces.alerts.SharedSilence
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.keys.interfaces.TextRef.Companion.withArgs
import app.aaps.pump.diaconn.DiaconnG8Pump
import app.aaps.pump.diaconn.R
import app.aaps.pump.diaconn.keys.DiaconnStringNonKey
import app.aaps.shared.tests.TestBase
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.whenever

class DiaconnAlertsTest : TestBase() {

    /** Keeps what was raised and resolved, as the core would. */
    private class RecordingAlerts : Alerts {

        private val _active = MutableStateFlow<List<Alert>>(emptyList())
        override val active: StateFlow<List<Alert>> = _active
        override val sounding: Alert? get() = _active.value.lastOrNull()
        override val choices: StateFlow<Map<String, AlertChoice>> = MutableStateFlow(emptyMap())
        override fun setChoice(setting: AlertSetting, choice: AlertChoice) {}
        override fun clearChoice(kind: AlertKind) {}
        override val pauses: StateFlow<Map<String, Long>> = MutableStateFlow(emptyMap())
        override fun pause(kinds: Collection<AlertKind>, until: Long) {}
        override fun resume(kinds: Collection<AlertKind>) {}
        override val sounds: StateFlow<Map<String, AlertSound>> = MutableStateFlow(emptyMap())
        override fun setSound(setting: AlertSetting, sound: AlertSound?) {}
        override fun test(kind: AlertKind, severity: AlertSeverity, vibrate: Boolean): Boolean = true
        override fun silenceEverywhere(source: String, key: String, minutes: Int) {}
        override fun canSilenceEverywhere(alert: Alert): Boolean = false
        override fun applySharedSilence(silence: SharedSilence) {}
        override fun silencedUntil(source: String, key: String): Long = 0L
        val raised = mutableListOf<Alert>()
        val resolved = mutableListOf<String>()

        override fun raise(alert: Alert) {
            raised += alert
            _active.value = _active.value.filterNot { it.source == alert.source && it.key == alert.key } + alert
        }

        override fun resolve(source: String, key: String) {
            resolved += key
            _active.value = _active.value.filterNot { it.source == source && it.key == key }
        }

        override fun resolveAll(source: String) {
            _active.value.filter { it.source == source }.forEach { resolve(source, it.key) }
        }

        /** The user answered: an event ends, as in the core. */
        override fun silence(source: String, key: String, minutes: Int?) {
            _active.value = _active.value.filterNot { it.source == source && it.key == key && it.lifetime == AlertLifetime.EVENT }
        }

        override fun snooze(source: String, key: String, minutes: Int) {}
        override fun schedule(alert: Alert, at: Long): Boolean = true
        override fun unschedule(source: String, key: String) {}
        override fun act(source: String, key: String) {}
    }

    @Mock lateinit var preferences: Preferences
    @Mock lateinit var diaconnG8Pump: DiaconnG8Pump
    @Mock lateinit var dateUtil: DateUtil

    private var alerts = RecordingAlerts()
    private var stored = ""
    private var now = START

    private lateinit var sut: DiaconnAlerts

    @BeforeEach
    fun setup() {
        whenever(preferences.get(DiaconnStringNonKey.AlertsRaisedAt)).thenAnswer { stored }
        doAnswer { stored = it.getArgument(1); null }.whenever(preferences).put(eq(DiaconnStringNonKey.AlertsRaisedAt), any<String>())
        whenever(diaconnG8Pump.serialNo).thenReturn(SERIAL)
        whenever(dateUtil.now()).thenAnswer { now }
        sut = DiaconnAlerts(alerts, preferences, diaconnG8Pump, dateUtil, aapsLogger)
    }

    /** The app restarts: the core has no alert left, the store is still there. */
    private fun restart() {
        alerts = RecordingAlerts()
        sut = DiaconnAlerts(alerts, preferences, diaconnG8Pump, dateUtil, aapsLogger)
    }

    // ---- reports ------------------------------------------------------------------------------------------------

    @Test
    fun anInjectionBlockIsACriticalEventWithNoAction() {
        sut.report(DiaconnAlertKind.INJECTION_BLOCKED, grade = 3, process = 2)

        val alert = alerts.raised.single()
        assertThat(alert.kind).isEqualTo(DiaconnAlertKind.INJECTION_BLOCKED)
        assertThat(alert.source).isEqualTo(DiaconnAlertKind.SOURCE)
        assertThat(alert.severity).isEqualTo(AlertSeverity.CRITICAL)
        assertThat(alert.lifetime).isEqualTo(AlertLifetime.EVENT)
        assertThat(alert.raisedAt).isEqualTo(START)
        // AAPS has no command to answer the alarm on the pump
        assertThat(alert.action).isNull()
    }

    @Test
    fun aLowBatteryIsAWarningThatSaysWhatToDo() {
        sut.report(DiaconnAlertKind.BATTERY, grade = 2, process = 1)

        val alert = alerts.raised.single()
        assertThat(alert.severity).isEqualTo(AlertSeverity.WARNING)
        assertThat(alert.lifetime).isEqualTo(AlertLifetime.EVENT)
        assertThat(alert.text).isEqualTo(TextRef.AndroidRes(R.string.needbatteryreplace))
    }

    @Test
    fun lowInsulinIsAWarningThatSaysWhatToDo() {
        sut.report(DiaconnAlertKind.INSULIN_LACK, grade = 2, process = 1)

        val alert = alerts.raised.single()
        assertThat(alert.severity).isEqualTo(AlertSeverity.WARNING)
        assertThat(alert.text).isEqualTo(TextRef.AndroidRes(R.string.needinsullinreplace))
    }

    @Test
    fun aReportOfAPumpThatStoppedIsCritical() {
        sut.report(DiaconnAlertKind.INSULIN_LACK, grade = 3, process = DiaconnAlertKind.PROCESS_STOP)

        assertThat(alerts.raised.single().severity).isEqualTo(AlertSeverity.CRITICAL)
    }

    /** While the user has not answered, the same report again is the same occurrence: it does not ring again. */
    @Test
    fun theSameReportAgainBeforeTheAnswerDoesNotRingAgain() {
        sut.report(DiaconnAlertKind.INJECTION_BLOCKED, grade = 3, process = 2)
        now += FIVE_MINUTES

        sut.report(DiaconnAlertKind.INJECTION_BLOCKED, grade = 3, process = 2)

        assertThat(alerts.raised.map { it.raisedAt }).containsExactly(START, START)
    }

    @Test
    fun afterTheAnswerTheNextReportIsANewOne() {
        sut.report(DiaconnAlertKind.INJECTION_BLOCKED, grade = 3, process = 2)
        alerts.silence(DiaconnAlertKind.SOURCE, DiaconnAlertKind.INJECTION_BLOCKED.key)
        now += FIVE_MINUTES

        sut.report(DiaconnAlertKind.INJECTION_BLOCKED, grade = 3, process = 2)

        assertThat(alerts.raised.last().raisedAt).isEqualTo(START + FIVE_MINUTES)
    }

    // ---- states -------------------------------------------------------------------------------------------------

    @Test
    fun aLargeTimeDifferenceIsAConditionUntilTheClockIsRight() {
        sut.timeDifference(large = true)
        val alert = alerts.active.value.single()
        assertThat(alert.kind).isEqualTo(DiaconnAlertKind.TIME_DIFFERENCE)
        assertThat(alert.lifetime).isEqualTo(AlertLifetime.CONDITION)
        assertThat(alert.severity).isEqualTo(AlertSeverity.CRITICAL)
        assertThat(alert.text).isEqualTo(TextRef.AndroidRes(R.string.largetimediff))

        sut.timeDifference(large = false)

        assertThat(alerts.active.value).isEmpty()
        assertThat(alerts.resolved).containsExactly(DiaconnAlertKind.TIME_DIFFERENCE.key)
        assertThat(stored).isEmpty()
    }

    @Test
    fun aStateThatIsNotThereResolvesNothing() {
        sut.timeDifference(large = false)

        assertThat(alerts.resolved).isEmpty()
    }

    /** Acceptance A4: after a restart the same occurrence comes back with its time, so a silence still holds. */
    @Test
    fun aStateKeepsItsTimeOverARestart() {
        sut.timeDifference(large = true)
        restart()
        now += FIVE_MINUTES

        sut.timeDifference(large = true)

        assertThat(alerts.raised.single().raisedAt).isEqualTo(START)
    }

    @Test
    fun theTimeOfAnotherPumpIsNotUsed() {
        sut.timeDifference(large = true)
        restart()
        whenever(diaconnG8Pump.serialNo).thenReturn(ANOTHER_SERIAL)
        now += FIVE_MINUTES

        sut.timeDifference(large = true)

        assertThat(alerts.raised.single().raisedAt).isEqualTo(START + FIVE_MINUTES)
    }

    @Test
    fun twoStatesAreKeptApart() {
        sut.timeDifference(large = true)
        now += FIVE_MINUTES
        sut.dailyTotal(given = 47.6, max = 50)
        sut.timeDifference(large = false)
        restart()

        sut.dailyTotal(given = 47.6, max = 50)

        assertThat(alerts.raised.single().raisedAt).isEqualTo(START + FIVE_MINUTES)
    }

    // ---- the daily limit ----------------------------------------------------------------------------------------

    @Test
    fun theDailyLimitIsNearAt95Percent() {
        sut.dailyTotal(given = 47.0, max = 50)
        assertThat(alerts.active.value).isEmpty()

        sut.dailyTotal(given = 47.6, max = 50)

        val alert = alerts.active.value.single()
        assertThat(alert.kind).isEqualTo(DiaconnAlertKind.DAILY_LIMIT_NEAR)
        assertThat(alert.severity).isEqualTo(AlertSeverity.WARNING)
        assertThat(alert.text).isEqualTo(TextRef.AndroidRes(R.string.diaconn_daily_total_of_max).withArgs(47.6, 50))
    }

    /** It was a card every 30 minutes; a condition rings once and shows the newest total. */
    @Test
    fun theDailyLimitRingsOnceAndEndsWithTheNewDay() {
        sut.dailyTotal(given = 47.6, max = 50)
        now += FIVE_MINUTES
        sut.dailyTotal(given = 48.2, max = 50)

        assertThat(alerts.raised.map { it.raisedAt }.toSet()).containsExactly(START)
        assertThat(alerts.active.value.single().text).isEqualTo(TextRef.AndroidRes(R.string.diaconn_daily_total_of_max).withArgs(48.2, 50))

        sut.dailyTotal(given = 0.0, max = 50)

        assertThat(alerts.active.value).isEmpty()
    }

    // ---- the end ------------------------------------------------------------------------------------------------

    /** Acceptance A6: the driver stops. The states come back with the first status after a start, with their time. */
    @Test
    fun aStopEndsEveryAlertButKeepsTheTimes() {
        sut.report(DiaconnAlertKind.INJECTION_BLOCKED, grade = 3, process = 2)
        sut.timeDifference(large = true)

        sut.resolveAll()

        assertThat(alerts.active.value).isEmpty()
        assertThat(stored).isNotEmpty()
    }

    @Test
    fun aRemovedPumpLeavesNothing() {
        sut.report(DiaconnAlertKind.INJECTION_BLOCKED, grade = 3, process = 2)
        sut.timeDifference(large = true)

        sut.pumpRemoved()

        assertThat(alerts.active.value).isEmpty()
        assertThat(stored).isEmpty()
    }

    private companion object {

        const val SERIAL = 12345
        const val ANOTHER_SERIAL = 12346
        const val START = 1_764_590_400_000L
        const val FIVE_MINUTES = 5 * 60 * 1000L
    }
}
