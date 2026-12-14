package app.aaps.plugins.dexcomg7

import app.aaps.core.interfaces.alerts.Alert
import app.aaps.core.interfaces.alerts.AlertLifetime
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.alerts.Alerts
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.plugins.dexcomg7.keys.DexcomOnePlusLongKey
import app.aaps.shared.tests.TestBase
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
class DexcomOnePlusAlertRaiserTest : TestBase() {

    @Mock lateinit var preferences: Preferences
    @Mock lateinit var dateUtil: DateUtil

    private val kept = mutableMapOf<DexcomOnePlusLongKey, Long>()
    private lateinit var alerts: FakeAlerts
    private lateinit var raiser: DexcomOnePlusAlertRaiser

    private val now = 1_000_000_000_000L
    private val minute = 60_000L
    private val hour = 60 * minute

    @BeforeEach
    fun setup() {
        DexcomOnePlusLongKey.entries.forEach { key -> whenever(preferences.get(key)).thenAnswer { kept[key] ?: 0L } }
        doAnswer { kept[it.getArgument(0)] = it.getArgument(1); null }.whenever(preferences).put(any<DexcomOnePlusLongKey>(), any<Long>())
        whenever(dateUtil.timeString(any<Long>())).thenReturn("14:05")
        whenever(dateUtil.dateAndTimeString(any<Long>())).thenReturn("29.10.2026 14:05")
        start()
    }

    /** The app starts: the alerts shown are gone, what is in the preferences stays. */
    private fun start() {
        alerts = FakeAlerts()
        raiser = DexcomOnePlusAlertRaiser({ alerts }, preferences, dateUtil)
    }

    private fun update(
        state: CgmSensorAlertState, at: Long = now, sensorAnswered: Boolean = true, preSoakReadyAtMs: Long? = null, preSoakStartedAtMs: Long = 0L
    ) = raiser.update(state, sensorAnswered, preSoakReadyAtMs, preSoakStartedAtMs, at)

    private fun shown() = alerts.active.value.map { it.kind }

    private fun answer(kind: DexcomOnePlusAlertKind) {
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
        assertThat(alert.kind).isEqualTo(DexcomOnePlusAlertKind.SENSOR_FAILED)
        assertThat(alert.severity).isEqualTo(AlertSeverity.CRITICAL)
        assertThat(alert.lifetime).isEqualTo(AlertLifetime.CONDITION)
        assertThat(alert.raisedAt).isEqualTo(now)
        assertThat(shown()).containsExactly(DexcomOnePlusAlertKind.SENSOR_FAILED)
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
    fun `a sensor that works again ends the failure and a later one is a new alert`() {
        update(CgmSensorAlertState.Failed(CgmSensorFailure.OTHER))
        update(CgmSensorAlertState.Ok, at = now + minute)
        assertThat(shown()).isEmpty()

        update(CgmSensorAlertState.Failed(CgmSensorFailure.OTHER), at = now + hour)
        assertThat(alerts.raised.last().raisedAt).isEqualTo(now + hour)
    }

    @Test
    fun `no usable value waits twenty minutes from its start`() {
        update(CgmSensorAlertState.SensorIssue(now), at = now + 19 * minute)
        assertThat(alerts.raised).isEmpty()

        update(CgmSensorAlertState.SensorIssue(now), at = now + 20 * minute)
        assertThat(alerts.raised.single().kind).isEqualTo(DexcomOnePlusAlertKind.SENSOR_ISSUE)
        assertThat(alerts.raised.single().raisedAt).isEqualTo(now)

        update(CgmSensorAlertState.Ok, at = now + 25 * minute)
        assertThat(shown()).isEmpty()
        assertThat(kept[DexcomOnePlusLongKey.SensorIssueSince]).isEqualTo(0L)
    }

    @Test
    fun `ending soon does not come back after the user answered it`() {
        val end = now + 10 * hour
        update(CgmSensorAlertState.Expiring(end))
        update(CgmSensorAlertState.Expiring(end), at = now + minute)
        val alert = alerts.raised.single()
        assertThat(alert.lifetime).isEqualTo(AlertLifetime.EVENT)
        assertThat(alert.severity).isEqualTo(AlertSeverity.WARNING)

        answer(DexcomOnePlusAlertKind.ENDING_SOON)
        update(CgmSensorAlertState.Expiring(end), at = now + 2 * minute)
        start()
        // The end moved a little: it is still the same sensor
        update(CgmSensorAlertState.Expiring(end + 5 * minute), at = now + 3 * minute)
        assertThat(shown()).isEmpty()

        // The next sensor
        update(CgmSensorAlertState.Expiring(end + 240 * hour), at = now + 240 * hour)
        assertThat(shown()).containsExactly(DexcomOnePlusAlertKind.ENDING_SOON)
    }

    @Test
    fun `ending soon comes again after a restart when nobody answered it`() {
        update(CgmSensorAlertState.Expiring(now + hour))
        start()
        update(CgmSensorAlertState.Expiring(now + hour), at = now + minute)

        assertThat(shown()).containsExactly(DexcomOnePlusAlertKind.ENDING_SOON)
    }

    @Test
    fun `the end replaces ending soon`() {
        val end = now + hour
        update(CgmSensorAlertState.Expiring(end))
        update(CgmSensorAlertState.Expired(end), at = end)

        assertThat(shown()).containsExactly(DexcomOnePlusAlertKind.SENSOR_ENDED)
        assertThat(alerts.raised.last().raisedAt).isEqualTo(end)
    }

    /** A pre-soak is started because the sensor ends, so both are true at the same time. */
    @Test
    fun `a ready pre-soak sensor is told also while the sensor in use ends`() {
        update(CgmSensorAlertState.Expiring(now + hour), preSoakReadyAtMs = now, preSoakStartedAtMs = now - 12 * hour)
        assertThat(shown()).containsExactly(DexcomOnePlusAlertKind.ENDING_SOON, DexcomOnePlusAlertKind.PRE_SOAK_READY)

        answer(DexcomOnePlusAlertKind.PRE_SOAK_READY)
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
        answer(DexcomOnePlusAlertKind.WARMUP_DONE)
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
        assertThat(kept[DexcomOnePlusLongKey.SensorFailedSince]).isEqualTo(0L)
    }

    @Test
    fun `a stopped plugin leaves no alert and the kept time stays`() {
        update(CgmSensorAlertState.Failed(CgmSensorFailure.SENSOR_ERROR))
        raiser.stop()

        assertThat(shown()).isEmpty()
        assertThat(kept[DexcomOnePlusLongKey.SensorFailedSince]).isEqualTo(now)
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
