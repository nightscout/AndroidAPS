package app.aaps.plugins.source.libre2

import app.aaps.core.interfaces.alerts.Alert
import app.aaps.core.interfaces.alerts.AlertLifetime
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.alerts.Alerts
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.plugins.source.libre2.alerts.Libre2AlertKind
import app.aaps.plugins.source.libre2.ble.Libre2ConnectionState
import app.aaps.plugins.source.libre2.decoding.SENSOR_EPOCH_SECONDS
import app.aaps.plugins.source.libre2.emulator.EmulatedLibre2Algorithm
import app.aaps.plugins.source.libre2.emulator.EmulatedLibre2Reader
import app.aaps.plugins.source.libre2.emulator.Libre2Emulator
import app.aaps.plugins.source.libre2.keys.Libre2IntKey
import app.aaps.plugins.source.libre2.platform.AndroidLibre2Files
import app.aaps.plugins.source.libre2.ports.Libre2Link
import app.aaps.plugins.source.libre2.ports.Libre2LinkFactory
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockito.kotlin.any
import org.mockito.kotlin.atLeastOnce
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.mockingDetails
import org.mockito.kotlin.timeout
import org.mockito.kotlin.verify
import java.io.File

/** Alerts that the real [Libre2Manager] raises over an app restart. */
class Libre2ManagerAlertTest {

    @TempDir lateinit var dir: File

    private val now = 1_800_000_000_000L
    private val emulator = Libre2Emulator(null) { now }.also { it.control.setAgeOfLastReading(0L) }   // it runs already

    private val linkFactory = Libre2LinkFactory {
        object : Libre2Link {
            override val state: StateFlow<Libre2ConnectionState> = MutableStateFlow(Libre2ConnectionState.IDLE)
            override val lastFrameTime: StateFlow<Long> = MutableStateFlow(0L)
            override fun connect(sensor: Libre2Sensor) = Unit
            override suspend fun close() = Unit
        }
    }

    private fun store() = Libre2SensorStore(AndroidLibre2Files { dir }, mock<Config>())

    /** A new manager on the same files, as after an app start. */
    private fun manager(alerts: Alerts) = Libre2Manager(
        dateUtil = mock<DateUtil> { on { now() } doReturn now },
        preferences = mock<Preferences> { on { get(Libre2IntKey.ReadingInterval) } doReturn 1 },
        persistenceLayer = mock<PersistenceLayer>(),
        store = store(),
        alerts = alerts,
        reader = EmulatedLibre2Reader(emulator),
        linkFactory = linkFactory,
        algorithm = EmulatedLibre2Algorithm(emulator),
        bluetooth = { true }
    )

    /** A paired sensor that ends in 30 minutes. */
    private fun endingSoon() = sensor(minutesLeft = 30)

    private fun sensor(minutesLeft: Int): Libre2Sensor {
        val wear = 14 * 24 * 60
        return Libre2Sensor(
            uid = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8), info = byteArrayOf(9, 8, 7, 6, 5, 4), generation = 1, serial = "0M0001",
            start = (now / 1000 - SENSOR_EPOCH_SECONDS) - (wear * 60L - minutesLeft * 60L), wearMinutes = wear,
            address = "00:11:22:33:44:55", sensorState = 3
        )
    }

    private fun raisedAlerts(alerts: Alerts): List<Alert> =
        mockingDetails(alerts).invocations.filter { it.method.name == "raise" }.map { it.arguments[0] as Alert }

    /** The "ends soon" alerts raised on [alerts], also none. */
    private fun endingAlerts(alerts: Alerts): List<Alert> = raisedAlerts(alerts).filter { it.kind == Libre2AlertKind.SENSOR_ENDING }

    /** The one alert after an app start, for a sensor whose wear time was over 2 hours ago. */
    private fun alertPastTheWearTime(lastGood: Long): Alert {
        store().save(sensor(minutesLeft = -120))
        store().saveLinks(Libre2Links(storing = "0M0001", lastGood = mapOf("0M0001" to lastGood)))
        val alerts = mock<Alerts>()
        manager(alerts).apply {
            setActive(true)
            verify(alerts, timeout(5_000).atLeastOnce()).raise(any())
            setActive(false)
        }
        Thread.sleep(200)
        return raisedAlerts(alerts).single()
    }

    /** The driver still reads the sensor, so the alert must not say that there are no values. */
    @Test
    fun pastTheWearTimeItWarnsWhileValuesCome() {
        val alert = alertPastTheWearTime(lastGood = now - 60_000L)
        assertThat(alert.kind).isEqualTo(Libre2AlertKind.SENSOR_OVERTIME)
        assertThat(alert.severity).isEqualTo(AlertSeverity.WARNING)
        assertThat(alert.lifetime).isEqualTo(AlertLifetime.CONDITION)
        assertThat(alert.raisedAt).isEqualTo(now - 120 * 60_000L)
    }

    @Test
    fun pastTheWearTimeItIsCriticalWhenTheValuesHaveStopped() {
        val alert = alertPastTheWearTime(lastGood = now - 60 * 60_000L)
        assertThat(alert.kind).isEqualTo(Libre2AlertKind.SENSOR_ENDED)
        assertThat(alert.severity).isEqualTo(AlertSeverity.CRITICAL)
        assertThat(alert.raisedAt).isEqualTo(now - 60 * 60_000L + Libre2StoringSensor.SWITCH_AFTER_MS)
    }

    @Test
    fun theEndingAlertIsRaisedOneTimeAlsoOverARestart() {
        store().save(endingSoon())

        val firstRun = mock<Alerts>()
        manager(firstRun).apply {
            setActive(true)
            verify(firstRun, timeout(5_000).atLeastOnce()).raise(any())
            setActive(false)
        }
        Thread.sleep(200)
        assertThat(endingAlerts(firstRun)).hasSize(1)

        // The app starts again in the last hour of the sensor. The core forgot the silenced alert.
        val secondRun = mock<Alerts>()
        manager(secondRun).apply {
            setActive(true)
            Thread.sleep(500)
            setActive(false)
        }
        Thread.sleep(200)
        assertThat(endingAlerts(secondRun)).isEmpty()
    }
}
