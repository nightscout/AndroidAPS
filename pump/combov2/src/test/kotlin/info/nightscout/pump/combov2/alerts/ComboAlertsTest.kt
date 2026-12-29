package info.nightscout.pump.combov2.alerts

import app.aaps.core.interfaces.alerts.AlertLifetime
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.shared.tests.RecordingAlerts
import com.google.common.truth.Truth.assertThat
import info.nightscout.comboctl.parser.AlertScreenContent
import info.nightscout.pump.combov2.R
import info.nightscout.pump.combov2.keys.ComboLongNonKey
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock

class ComboAlertsTest {

    private var now = START
    private var stored = 0L
    private val dateUtil: DateUtil = mock { on { now() } doAnswer { now } }
    private val preferences: Preferences = mock {
        on { get(ComboLongNonKey.WrongBasalProfileSince) } doAnswer { stored }
        on { put(eq(ComboLongNonKey.WrongBasalProfileSince), any<Long>()) } doAnswer { stored = it.getArgument(1) }
    }
    private var alerts = RecordingAlerts()
    private var sut = ComboAlerts(alerts, preferences, dateUtil, mock())

    /** The app restarts: the core has no alert left, the store is still there. */
    private fun restart() {
        alerts = RecordingAlerts()
        sut = ComboAlerts(alerts, preferences, dateUtil, mock())
    }

    private fun error(code: Int) = AlertScreenContent.Error(code, AlertScreenContent.AlertScreenState.ERROR_TEXT)

    @Test
    fun anOcclusionRingsAndNamesItsCode() {
        sut.pumpAlert(error(4))

        val alert = alerts.raised.single()
        assertThat(alert.kind).isEqualTo(ComboAlertKind.OCCLUSION)
        assertThat(alert.severity).isEqualTo(AlertSeverity.CRITICAL)
        assertThat(alert.lifetime).isEqualTo(AlertLifetime.EVENT)
        assertThat(alert.title).isEqualTo(TextRef.AndroidRes(R.string.combov2_error_4))
        assertThat(alert.text).isEqualTo(TextRef.AndroidRes(R.string.combov2_alert_confirm_on_pump, listOf("E4")))
        // The user confirms it on the pump: AAPS has nothing to run there
        assertThat(alert.action).isNull()
    }

    @Test
    fun anErrorWithAKnownMeaningHasItAsTitle() {
        sut.pumpAlert(error(6))
        assertThat(alerts.raised.last().title).isEqualTo(TextRef.AndroidRes(R.string.combov2_error_6))

        sut.pumpAlert(error(13))
        assertThat(alerts.raised.last().title).isEqualTo(ComboAlertKind.PUMP_ERROR.title)
    }

    /** The driver reads the status again 5 min after an error. While nobody has answered, it does not ring again. */
    @Test
    fun theSameErrorRingsAgainOnlyAfterAnAnswer() {
        sut.pumpAlert(error(4))
        now += FIVE_MINUTES
        sut.pumpAlert(error(4))
        assertThat(alerts.raised.map { it.raisedAt }).containsExactly(START, START)

        alerts.silence(ComboAlertKind.SOURCE, ComboAlertKind.OCCLUSION.key)
        sut.pumpAlert(error(4))
        assertThat(alerts.raised.last().raisedAt).isEqualTo(START + FIVE_MINUTES)
    }

    @Test
    fun anotherErrorOfTheSameKindIsAnAlertOfItsOwn() {
        sut.pumpAlert(error(6))
        sut.pumpAlert(error(8))

        assertThat(alerts.active.value).hasSize(2)
    }

    /** They shared one card, so the second one removed the first. */
    @Test
    fun aLowReservoirAndALowBatteryAreTwoAlerts() {
        sut.reservoirLow()
        sut.batteryLow()

        assertThat(alerts.activeKinds()).containsExactly(ComboAlertKind.LOW_RESERVOIR, ComboAlertKind.LOW_BATTERY)
        assertThat(alerts.raised.map { it.severity }.toSet()).containsExactly(AlertSeverity.WARNING)
    }

    @Test
    fun aWrongBasalProfileLastsUntilProfile1IsBack() {
        sut.activeBasalProfile(2)
        val alert = alerts.active.value.single()
        assertThat(alert.lifetime).isEqualTo(AlertLifetime.CONDITION)
        assertThat(alert.text).isEqualTo(TextRef.AndroidRes(R.string.combov2_incorrect_active_basal_profile, listOf(2)))

        sut.activeBasalProfile(1)

        assertThat(alerts.active.value).isEmpty()
        assertThat(stored).isEqualTo(0L)
    }

    /** Acceptance A4: the same occurrence comes back with its time, so a silence still holds. */
    @Test
    fun aWrongBasalProfileKeepsItsTimeOverARestart() {
        sut.activeBasalProfile(2)
        restart()
        now += FIVE_MINUTES

        sut.activeBasalProfile(2)

        assertThat(alerts.raised.single().raisedAt).isEqualTo(START)
    }

    @Test
    fun aRemovedPumpLeavesNothing() {
        sut.pumpAlert(error(4))
        sut.activeBasalProfile(3)

        sut.pumpRemoved()

        assertThat(alerts.active.value).isEmpty()
        assertThat(stored).isEqualTo(0L)
    }

    private companion object {

        const val START = 1_764_590_400_000L
        const val FIVE_MINUTES = 5 * 60 * 1000L
    }
}
