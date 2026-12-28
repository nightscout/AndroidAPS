package app.aaps.plugins.dexcomg7

import app.aaps.core.interfaces.alerts.Alert
import app.aaps.core.interfaces.alerts.AlertAction
import app.aaps.core.interfaces.alerts.AlertLifetime
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.alerts.Alerts
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.plugins.dexcomg7.driver.session.G7BondRepairState
import app.aaps.plugins.dexcomg7.keys.DexcomG7LongKey
import app.aaps.shared.tests.TestBase
import app.aaps.shared.tests.generatedTextResolver
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/** What the user is told of the sensor, from its state, minute after minute. */
class DexcomG7AlertRaiserTest : TestBase() {

    @Mock lateinit var preferences: Preferences
    @Mock lateinit var dateUtil: DateUtil

    private val kept = mutableMapOf<DexcomG7LongKey, Long>()
    private lateinit var alerts: FakeAlerts
    private lateinit var raiser: DexcomG7AlertRaiser

    /** The real English texts, so a test can read an alert as the user does. */
    private lateinit var text: TextResolver

    private val now = 1_000_000_000_000L
    private val minute = 60_000L
    private val hour = 60 * minute

    @BeforeEach
    fun setup() {
        DexcomG7LongKey.entries.forEach { key -> whenever(preferences.get(key)).thenAnswer { kept[key] ?: 0L } }
        doAnswer { kept[it.getArgument(0)] = it.getArgument(1); null }.whenever(preferences).put(any<DexcomG7LongKey>(), any<Long>())
        whenever(dateUtil.timeString(any<Long>())).thenReturn("14:05")
        whenever(dateUtil.dateAndTimeString(any<Long>())).thenReturn("29.10.2026 14:05")
        start()
    }

    /** The app starts: the alerts shown are gone, what is in the preferences stays. */
    private fun start() {
        alerts = FakeAlerts()
        text = generatedTextResolver("dexcomG7" to DexcomG7StringsValues::textOf)
        raiser = DexcomG7AlertRaiser({ alerts }, preferences, dateUtil, text)
    }

    private fun update(
        state: CgmSensorAlertState, at: Long = now, sensorAnswered: Boolean = true, preSoakReadyAtMs: Long? = null, preSoakStartedAtMs: Long = 0L,
        switchToPreSoak: AlertAction? = null,
    ) = raiser.update(state, sensorAnswered, preSoakReadyAtMs, preSoakStartedAtMs, at, switchToPreSoak)

    private val switchToPreSoak = AlertAction(DexcomG7Strings.dexcom_g7_alert_action_switch_to_presoak) { true }

    private fun phoneLink(bond: G7BondRepairState, feed: DexcomG7Feed, at: Long = now, watchOnlySinceMs: Long? = null) =
        raiser.phoneLink(bond, DexcomG7FeedState(feed, watchOnlySinceMs), at)

    private fun shown() = alerts.active.value.map { it.kind }

    private fun answer(kind: DexcomG7AlertKind) {
        val alert = alerts.active.value.single { it.kind == kind }
        alerts.resolve(alert.source, alert.key)
        alert.onAnswered?.invoke()
    }

    @Test
    fun `a sensor that works says nothing`() {
        update(CgmSensorAlertState.Ok)

        assertThat(alerts.raised).isEmpty()
        assertThat(kept).isEmpty()
    }

    @Test
    fun `a failed sensor rings once and keeps its time`() {
        update(CgmSensorAlertState.Failed(CgmSensorFailure.SENSOR_ERROR))
        update(CgmSensorAlertState.Failed(CgmSensorFailure.SENSOR_ERROR), at = now + minute)
        // The link closes between two rounds
        update(CgmSensorAlertState.SignalLost(now), at = now + 2 * minute)

        val alert = alerts.raised.single()
        assertThat(alert.kind).isEqualTo(DexcomG7AlertKind.SENSOR_FAILED)
        assertThat(alert.severity).isEqualTo(AlertSeverity.CRITICAL)
        assertThat(alert.lifetime).isEqualTo(AlertLifetime.CONDITION)
        assertThat(alert.raisedAt).isEqualTo(now)
        assertThat(shown()).containsExactly(DexcomG7AlertKind.SENSOR_FAILED)
    }

    /** The same time, or a silence the user gave it would be lost and it would ring again. */
    @Test
    fun `after an app restart the failure is the same alert`() {
        update(CgmSensorAlertState.Failed(CgmSensorFailure.SENSOR_ERROR))
        start()
        // The sensor was not heard yet, so this is "nothing known", not "no problem"
        update(CgmSensorAlertState.Ok, at = now + hour, sensorAnswered = false)
        update(CgmSensorAlertState.Failed(CgmSensorFailure.SENSOR_ERROR), at = now + hour + minute)

        assertThat(alerts.raised.single().raisedAt).isEqualTo(now)
    }

    @Test
    fun `a failed or ended sensor offers the switch to the pre-soak sensor`() {
        update(CgmSensorAlertState.Failed(CgmSensorFailure.SENSOR_ERROR), switchToPreSoak = switchToPreSoak)
        assertThat(alerts.active.value.single().action).isSameInstanceAs(switchToPreSoak)

        update(CgmSensorAlertState.Expired(now), at = now + minute, switchToPreSoak = switchToPreSoak)
        val ended = alerts.active.value.single()
        assertThat(ended.kind).isEqualTo(DexcomG7AlertKind.SENSOR_ENDED)
        assertThat(ended.action).isSameInstanceAs(switchToPreSoak)
    }

    /** The same time keeps it the same alert: only its button changes, a silence the user gave it still holds. */
    @Test
    fun `a pre-soak sensor started after the failure adds the button to the same alert`() {
        update(CgmSensorAlertState.Failed(CgmSensorFailure.SENSOR_ERROR))
        assertThat(alerts.active.value.single().action).isNull()

        update(CgmSensorAlertState.Failed(CgmSensorFailure.SENSOR_ERROR), at = now + minute, switchToPreSoak = switchToPreSoak)
        val alert = alerts.active.value.single()
        assertThat(alert.action).isSameInstanceAs(switchToPreSoak)
        assertThat(alert.raisedAt).isEqualTo(now)

        // Raised again only when the button changes, not every minute.
        update(CgmSensorAlertState.Failed(CgmSensorFailure.SENSOR_ERROR), at = now + 2 * minute, switchToPreSoak = switchToPreSoak)
        assertThat(alerts.raised).hasSize(2)
    }

    @Test
    fun `an automatic switch after a failed sensor says why it switched`() {
        raiser.switchedByItself(delayHours = 12, sensorInUseOut = true, nowMs = now)

        assertThat(alerts.active.value.single().text).isEqualTo(DexcomG7Strings.staging_auto_promote_done_sensor_out)
    }

    /** The hours were a text reference inside a text reference, and the alert showed the name of a class. */
    @Test
    fun `an automatic switch after the pre-soak time says the hours`() {
        raiser.switchedByItself(delayHours = 12, sensorInUseOut = false, nowMs = now)

        assertThat(text.gs(checkNotNull(alerts.active.value.single().text)))
            .isEqualTo("The pre-soak sensor now feeds the loop. Automatic switch after 12 h.")
    }

    @Test
    fun `a sensor that works again ends the failure and a later one is a new alert`() {
        update(CgmSensorAlertState.Failed(CgmSensorFailure.OTHER))
        update(CgmSensorAlertState.Ok, at = now + minute)
        assertThat(shown()).isEmpty()

        update(CgmSensorAlertState.Failed(CgmSensorFailure.OTHER), at = now + hour)
        assertThat(alerts.raised.last().raisedAt).isEqualTo(now + hour)
    }

    @Test
    fun `no usable value waits fifteen minutes from its start`() {
        update(CgmSensorAlertState.SensorIssue(now), at = now + 14 * minute)
        assertThat(alerts.raised).isEmpty()

        update(CgmSensorAlertState.SensorIssue(now), at = now + 15 * minute)
        assertThat(alerts.raised.single().kind).isEqualTo(DexcomG7AlertKind.SENSOR_ISSUE)
        assertThat(alerts.raised.single().raisedAt).isEqualTo(now)

        update(CgmSensorAlertState.Ok, at = now + 25 * minute)
        assertThat(shown()).isEmpty()
        assertThat(kept[DexcomG7LongKey.SensorIssueSince]).isEqualTo(0L)
    }

    @Test
    fun `ending soon does not come back after the user answered it`() {
        val end = now + 10 * hour
        update(CgmSensorAlertState.Expiring(end))
        update(CgmSensorAlertState.Expiring(end), at = now + minute)
        val alert = alerts.raised.single()
        assertThat(alert.lifetime).isEqualTo(AlertLifetime.EVENT)
        assertThat(alert.severity).isEqualTo(AlertSeverity.WARNING)

        answer(DexcomG7AlertKind.ENDING_SOON)
        update(CgmSensorAlertState.Expiring(end), at = now + 2 * minute)
        start()
        // The end moved a little: it is still the same sensor
        update(CgmSensorAlertState.Expiring(end + 5 * minute), at = now + 3 * minute)
        assertThat(shown()).isEmpty()

        // The next sensor
        update(CgmSensorAlertState.Expiring(end + 240 * hour), at = now + 240 * hour)
        assertThat(shown()).containsExactly(DexcomG7AlertKind.ENDING_SOON)
    }

    @Test
    fun `ending soon comes again after a restart when nobody answered it`() {
        update(CgmSensorAlertState.Expiring(now + hour))
        start()
        update(CgmSensorAlertState.Expiring(now + hour), at = now + minute)

        assertThat(shown()).containsExactly(DexcomG7AlertKind.ENDING_SOON)
    }

    @Test
    fun `the end replaces ending soon`() {
        val end = now + hour
        update(CgmSensorAlertState.Expiring(end))
        update(CgmSensorAlertState.Expired(end), at = end)

        assertThat(shown()).containsExactly(DexcomG7AlertKind.SENSOR_ENDED)
        assertThat(alerts.raised.last().raisedAt).isEqualTo(end)
    }

    /** A pre-soak is started because the sensor ends, so both are true at the same time. */
    @Test
    fun `a ready pre-soak sensor is told also while the sensor in use ends`() {
        update(CgmSensorAlertState.Expiring(now + hour), preSoakReadyAtMs = now, preSoakStartedAtMs = now - 12 * hour)
        assertThat(shown()).containsExactly(DexcomG7AlertKind.ENDING_SOON, DexcomG7AlertKind.PRE_SOAK_READY)

        answer(DexcomG7AlertKind.PRE_SOAK_READY)
        start()
        update(CgmSensorAlertState.Ok, at = now + minute, preSoakReadyAtMs = now + minute, preSoakStartedAtMs = now - 12 * hour)
        assertThat(shown()).isEmpty()
    }

    @Test
    fun `a pre-soak sensor that is gone is not ready any more`() {
        update(CgmSensorAlertState.Ok, preSoakReadyAtMs = now, preSoakStartedAtMs = now - 12 * hour)
        update(CgmSensorAlertState.Ok, at = now + minute)

        assertThat(shown()).isEmpty()
    }

    @Test
    fun `warm-up done is told once and only while it is news`() {
        update(CgmSensorAlertState.WarmupDone(now), at = now + minute)
        assertThat(alerts.raised.single().severity).isEqualTo(AlertSeverity.INFO)
        answer(DexcomG7AlertKind.WARMUP_DONE)
        update(CgmSensorAlertState.WarmupDone(now), at = now + 2 * minute)
        assertThat(shown()).isEmpty()

        update(CgmSensorAlertState.WarmupDone(now + hour), at = now + 2 * hour)
        assertThat(shown()).isEmpty()
    }

    @Test
    fun `another sensor ends the alerts of the old one`() {
        update(CgmSensorAlertState.Failed(CgmSensorFailure.ENDED_EARLY))
        raiser.newSensor()

        assertThat(shown()).isEmpty()
        assertThat(kept[DexcomG7LongKey.SensorFailedSince]).isEqualTo(0L)
    }

    @Test
    fun `a broken link rings until the repair starts, once no reading comes`() {
        // The last reading of the phone is still fresh
        phoneLink(G7BondRepairState.BROKEN, DexcomG7Feed.PHONE)
        assertThat(alerts.raised).isEmpty()

        phoneLink(G7BondRepairState.BROKEN, DexcomG7Feed.NONE, at = now + minute)
        phoneLink(G7BondRepairState.BROKEN, DexcomG7Feed.NONE, at = now + 2 * minute)
        val alert = alerts.raised.single()
        assertThat(alert.kind).isEqualTo(DexcomG7AlertKind.LINK_BROKEN)
        assertThat(alert.severity).isEqualTo(AlertSeverity.CRITICAL)
        assertThat(alert.lifetime).isEqualTo(AlertLifetime.CONDITION)
        assertThat(alert.raisedAt).isEqualTo(now + minute)

        phoneLink(G7BondRepairState.REPAIRING, DexcomG7Feed.NONE, at = now + 3 * minute)
        assertThat(shown()).isEmpty()
    }

    /** A new time, so it rings also when the user silenced the first one. */
    @Test
    fun `a repair that did not help is a new alert`() {
        phoneLink(G7BondRepairState.BROKEN, DexcomG7Feed.NONE)
        phoneLink(G7BondRepairState.REPAIRING, DexcomG7Feed.NONE, at = now + minute)
        phoneLink(G7BondRepairState.BROKEN, DexcomG7Feed.NONE, at = now + hour)

        assertThat(alerts.raised.last().raisedAt).isEqualTo(now + hour)
    }

    @Test
    fun `while the loop runs on the watch there is a card, also with a broken link`() {
        phoneLink(G7BondRepairState.NONE, DexcomG7Feed.WATCH_ONLY, at = now + minute, watchOnlySinceMs = now)
        phoneLink(G7BondRepairState.NONE, DexcomG7Feed.WATCH_ONLY, at = now + 2 * minute, watchOnlySinceMs = now)
        val card = alerts.raised.single()
        assertThat(card.kind).isEqualTo(DexcomG7AlertKind.WATCH_ONLY)
        assertThat(card.severity).isEqualTo(AlertSeverity.INFO)
        assertThat(card.raisedAt).isEqualTo(now)

        phoneLink(G7BondRepairState.BROKEN, DexcomG7Feed.WATCH_ONLY, at = now + 3 * minute, watchOnlySinceMs = now)
        assertThat(shown()).containsExactly(DexcomG7AlertKind.WATCH_ONLY)
        assertThat(alerts.active.value.single().text).isEqualTo(DexcomG7Strings.dexcom_g7_bond_broken_text)

        // The watch stops too: now nothing reaches the loop
        phoneLink(G7BondRepairState.BROKEN, DexcomG7Feed.NONE, at = now + 4 * minute)
        assertThat(shown()).containsExactly(DexcomG7AlertKind.LINK_BROKEN)
    }

    @Test
    fun `the phone hears the sensor again and the card goes`() {
        phoneLink(G7BondRepairState.NONE, DexcomG7Feed.WATCH_ONLY, watchOnlySinceMs = now)
        phoneLink(G7BondRepairState.NONE, DexcomG7Feed.PHONE, at = now + minute)

        assertThat(shown()).isEmpty()
    }

    @Test
    fun `a switch that is not complete rings until it is answered, or until another sensor is in use`() {
        raiser.switchNotComplete(DexcomG7Strings.dexcom_g7_staging_promote_follow_up_failed, now)
        val alert = alerts.raised.single()
        assertThat(alert.kind).isEqualTo(DexcomG7AlertKind.SWITCH_NOT_COMPLETE)
        assertThat(alert.severity).isEqualTo(AlertSeverity.CRITICAL)
        assertThat(alert.lifetime).isEqualTo(AlertLifetime.EVENT)
        update(CgmSensorAlertState.Ok, at = now + minute)
        assertThat(shown()).containsExactly(DexcomG7AlertKind.SWITCH_NOT_COMPLETE)

        raiser.newSensor()
        assertThat(shown()).isEmpty()
    }

    @Test
    fun `a stopped plugin leaves no alert and the kept time stays`() {
        update(CgmSensorAlertState.Failed(CgmSensorFailure.SENSOR_ERROR))
        raiser.stop()

        assertThat(shown()).isEmpty()
        assertThat(kept[DexcomG7LongKey.SensorFailedSince]).isEqualTo(now)
    }

    /** Keeps what was raised, as the core would. */
    private class FakeAlerts : Alerts by mock<Alerts>() {

        override val active = MutableStateFlow<List<Alert>>(emptyList())
        val raised = mutableListOf<Alert>()

        override fun raise(alert: Alert) {
            raised += alert
            active.value = active.value.filterNot { it.key == alert.key } + alert
        }

        override fun resolve(source: String, key: String) {
            active.value = active.value.filterNot { it.source == source && it.key == key }
        }

        override fun resolveAll(source: String) {
            active.value = active.value.filterNot { it.source == source }
        }
    }
}
