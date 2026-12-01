package app.aaps.pump.dana.alerts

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
import app.aaps.pump.dana.DanaPump
import app.aaps.pump.dana.R
import app.aaps.pump.dana.keys.DanaStringNonKey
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

class DanaAlertsTest : TestBase() {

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
    @Mock lateinit var danaPump: DanaPump
    @Mock lateinit var dateUtil: DateUtil

    private var alerts = RecordingAlerts()
    private var stored = ""
    private var now = START

    private lateinit var sut: DanaAlerts

    @BeforeEach
    fun setup() {
        whenever(preferences.get(DanaStringNonKey.AlertsRaisedAt)).thenAnswer { stored }
        doAnswer { stored = it.getArgument(1); null }.whenever(preferences).put(eq(DanaStringNonKey.AlertsRaisedAt), any<String>())
        whenever(danaPump.serialNumber).thenReturn(SERIAL)
        whenever(dateUtil.now()).thenAnswer { now }
        sut = DanaAlerts(alerts, preferences, danaPump, dateUtil, aapsLogger)
    }

    /** The app restarts: the core has no alert left, the store is still there. */
    private fun restart() {
        alerts = RecordingAlerts()
        sut = DanaAlerts(alerts, preferences, danaPump, dateUtil, aapsLogger)
    }

    // ---- alarms -------------------------------------------------------------------------------------------------

    @Test
    fun anAlarmIsAnEventOfItsKindWithNoAction() {
        sut.alarm(DanaAlertKind.OCCLUSION)

        val alert = alerts.raised.single()
        assertThat(alert.kind).isEqualTo(DanaAlertKind.OCCLUSION)
        assertThat(alert.source).isEqualTo(DanaAlertKind.SOURCE)
        assertThat(alert.severity).isEqualTo(AlertSeverity.CRITICAL)
        assertThat(alert.lifetime).isEqualTo(AlertLifetime.EVENT)
        assertThat(alert.raisedAt).isEqualTo(START)
        // The pump's alarm is confirmed on the pump: AAPS has nothing to run there
        assertThat(alert.action).isNull()
        assertThat(alert.text).isEqualTo(TextRef.AndroidRes(R.string.dana_alarm_confirm_on_pump))
    }

    @Test
    fun aPumpErrorNamesItsCode() {
        sut.alarm(DanaAlertKind.PUMP_ERROR, errorCode = 2)

        assertThat(alerts.raised.single().text).isEqualTo(TextRef.AndroidRes(R.string.dana_alarm_error_code, listOf(2)))
    }

    /** A Dana-i2 refuses each connection with its alarm: while the user has not answered, it is the same occurrence. */
    @Test
    fun theSameAlarmAgainBeforeTheAnswerDoesNotRingAgain() {
        sut.alarm(DanaAlertKind.OCCLUSION)
        now += FIVE_MINUTES

        sut.alarm(DanaAlertKind.OCCLUSION)

        assertThat(alerts.raised.map { it.raisedAt }).containsExactly(START, START)
    }

    @Test
    fun afterTheAnswerTheNextAlarmIsANewOne() {
        sut.alarm(DanaAlertKind.OCCLUSION)
        alerts.silence(DanaAlertKind.SOURCE, DanaAlertKind.OCCLUSION.key)
        now += FIVE_MINUTES

        sut.alarm(DanaAlertKind.OCCLUSION)

        assertThat(alerts.raised.last().raisedAt).isEqualTo(START + FIVE_MINUTES)
    }

    // ---- states -------------------------------------------------------------------------------------------------

    @Test
    fun aStateIsAConditionWhileThePumpReportsIt() {
        sut.condition(DanaAlertKind.BOLUS_BLOCK, active = true)
        assertThat(alerts.active.value.single().lifetime).isEqualTo(AlertLifetime.CONDITION)

        sut.condition(DanaAlertKind.BOLUS_BLOCK, active = false)

        assertThat(alerts.active.value).isEmpty()
        assertThat(alerts.resolved).containsExactly(DanaAlertKind.BOLUS_BLOCK.key)
        assertThat(stored).isEmpty()
    }

    @Test
    fun aStateThatIsNotThereResolvesNothing() {
        sut.condition(DanaAlertKind.BOLUS_BLOCK, active = false)

        assertThat(alerts.resolved).isEmpty()
    }

    /** Acceptance A4: after a restart the same occurrence comes back with its time, so a silence still holds. */
    @Test
    fun aStateKeepsItsTimeOverARestart() {
        sut.condition(DanaAlertKind.BOLUS_BLOCK, active = true)
        restart()
        now += FIVE_MINUTES

        sut.condition(DanaAlertKind.BOLUS_BLOCK, active = true)

        assertThat(alerts.raised.single().raisedAt).isEqualTo(START)
    }

    @Test
    fun theTimeOfAnotherPumpIsNotUsed() {
        sut.condition(DanaAlertKind.BOLUS_BLOCK, active = true)
        restart()
        whenever(danaPump.serialNumber).thenReturn("ANOTHER0001")
        now += FIVE_MINUTES

        sut.condition(DanaAlertKind.BOLUS_BLOCK, active = true)

        assertThat(alerts.raised.single().raisedAt).isEqualTo(START + FIVE_MINUTES)
    }

    @Test
    fun aStateThatEndedStartsAgainWithANewTime() {
        sut.condition(DanaAlertKind.TIME_DIFFERENCE, active = true)
        sut.condition(DanaAlertKind.TIME_DIFFERENCE, active = false)
        now += FIVE_MINUTES

        sut.condition(DanaAlertKind.TIME_DIFFERENCE, active = true)

        assertThat(alerts.raised.last().raisedAt).isEqualTo(START + FIVE_MINUTES)
    }

    @Test
    fun twoStatesAreKeptApart() {
        sut.condition(DanaAlertKind.BOLUS_BLOCK, active = true)
        now += FIVE_MINUTES
        sut.condition(DanaAlertKind.TIME_DIFFERENCE, active = true)
        sut.condition(DanaAlertKind.BOLUS_BLOCK, active = false)
        restart()

        sut.condition(DanaAlertKind.TIME_DIFFERENCE, active = true)

        assertThat(alerts.raised.single().raisedAt).isEqualTo(START + FIVE_MINUTES)
    }

    // ---- the daily limit ----------------------------------------------------------------------------------------

    @Test
    fun theDailyLimitIsNearAt95Percent() {
        sut.dailyTotal(given = 23.0, max = 25)
        assertThat(alerts.active.value).isEmpty()

        sut.dailyTotal(given = 23.8, max = 25)

        val alert = alerts.active.value.single()
        assertThat(alert.kind).isEqualTo(DanaAlertKind.DAILY_LIMIT_NEAR)
        assertThat(alert.severity).isEqualTo(AlertSeverity.WARNING)
        assertThat(alert.text).isEqualTo(TextRef.AndroidRes(R.string.dana_daily_total_of_max, listOf(23.8, 25)))
    }

    /** It was a card every 30 minutes; a condition rings once and shows the newest total. */
    @Test
    fun theDailyLimitRingsOnceAndEndsWithTheNewDay() {
        sut.dailyTotal(given = 23.8, max = 25)
        now += FIVE_MINUTES
        sut.dailyTotal(given = 24.2, max = 25)

        assertThat(alerts.raised.map { it.raisedAt }.toSet()).containsExactly(START)
        assertThat(alerts.active.value.single().text).isEqualTo(TextRef.AndroidRes(R.string.dana_daily_total_of_max, listOf(24.2, 25)))

        sut.dailyTotal(given = 0.0, max = 25)

        assertThat(alerts.active.value).isEmpty()
    }

    // ---- the end ------------------------------------------------------------------------------------------------

    /** Acceptance A6: the driver stops. The states come back with the first status after a start, with their time. */
    @Test
    fun aStopEndsEveryAlertButKeepsTheTimes() {
        sut.alarm(DanaAlertKind.OCCLUSION)
        sut.condition(DanaAlertKind.BOLUS_BLOCK, active = true)

        sut.resolveAll()

        assertThat(alerts.active.value).isEmpty()
        assertThat(stored).isNotEmpty()
    }

    @Test
    fun aRemovedPumpLeavesNothing() {
        sut.alarm(DanaAlertKind.OCCLUSION)
        sut.condition(DanaAlertKind.BOLUS_BLOCK, active = true)

        sut.pumpRemoved()

        assertThat(alerts.active.value).isEmpty()
        assertThat(stored).isEmpty()
    }

    private companion object {

        const val SERIAL = "CFL00001TJ"
        const val START = 1_764_590_400_000L
        const val FIVE_MINUTES = 5 * 60 * 1000L
    }
}
