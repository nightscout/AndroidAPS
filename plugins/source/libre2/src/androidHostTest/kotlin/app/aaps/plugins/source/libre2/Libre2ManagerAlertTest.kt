package app.aaps.plugins.source.libre2

import app.aaps.core.data.model.GV
import app.aaps.core.interfaces.alerts.Alert
import app.aaps.core.interfaces.alerts.AlertLifetime
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.alerts.Alerts
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.source.emulator.EmulatedCgmAlarm
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.plugins.source.libre2.alerts.Libre2AlertKind
import app.aaps.plugins.source.libre2.ble.Libre2ConnectionState
import app.aaps.plugins.source.libre2.decoding.SENSOR_EPOCH_SECONDS
import app.aaps.plugins.source.libre2.emulator.EmulatedLibre2Algorithm
import app.aaps.plugins.source.libre2.emulator.EmulatedLibre2Reader
import app.aaps.plugins.source.libre2.emulator.EmulatedLibre2Tag
import app.aaps.plugins.source.libre2.emulator.Libre2Emulator
import app.aaps.plugins.source.libre2.keys.Libre2IntKey
import app.aaps.plugins.source.libre2.nfc.NfcScan
import app.aaps.plugins.source.libre2.platform.AndroidLibre2Files
import app.aaps.plugins.source.libre2.ports.Libre2HealthExport
import app.aaps.plugins.source.libre2.ports.Libre2Link
import app.aaps.plugins.source.libre2.ports.Libre2LinkFactory
import app.aaps.plugins.source.libre2.ports.Libre2SensorReader
import app.aaps.plugins.source.libre2.ports.Libre2Tag
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.atLeastOnce
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.mockingDetails
import org.mockito.kotlin.timeout
import org.mockito.kotlin.verify
import java.io.File

/** Alerts that the real [Libre2Manager] raises over an app restart. */
class Libre2ManagerAlertTest {

    @TempDir lateinit var dir: File

    private var now = 1_800_000_000_000L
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
    private fun manager(
        alerts: Alerts,
        reader: Libre2SensorReader = EmulatedLibre2Reader(emulator),
        persistenceLayer: PersistenceLayer = mock()
    ) = Libre2Manager(
        dateUtil = mock<DateUtil> { on { now() } doReturn now },
        preferences = mock<Preferences> { on { get(Libre2IntKey.ReadingInterval) } doReturn 1 },
        persistenceLayer = persistenceLayer,
        store = store(),
        alerts = alerts,
        reader = reader,
        linkFactory = linkFactory,
        algorithm = EmulatedLibre2Algorithm(emulator),
        bluetooth = { true },
        healthExport = mock<Libre2HealthExport>()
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
    private fun alertPastTheWearTime(lastGood: Long): Alert = alertAfterAnAppStart(sensor(minutesLeft = -120), lastGood)

    private fun alertAfterAnAppStart(sensor: Libre2Sensor, lastGood: Long): Alert {
        store().save(sensor)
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

    /** The core writes the key and the text of an alert into the log, and users share logs. */
    @Test
    fun noAlertHasTheFullSerial() {
        val running = sensor(minutesLeft = 3 * 24 * 60)
        val alerts = listOf(
            alertAfterAnAppStart(endingSoon(), lastGood = now),
            alertPastTheWearTime(lastGood = now),
            alertPastTheWearTime(lastGood = now - 60 * 60_000L),
            alertAfterAnAppStart(running.copy(errorSince = now), lastGood = now),
            alertAfterAnAppStart(running.copy(address = null, pairingLostAt = now), lastGood = now)
        )
        assertThat(alerts.map { it.kind.id }).containsExactlyElementsIn(Libre2AlertKind.all.map { it.id })
        alerts.forEach {
            assertThat(it.key).doesNotContain("0M0001")
            assertThat(it.text.toString()).doesNotContain("0M0001")
            assertThat(it.text.toString()).contains("***001")
        }
    }

    private fun kindsOfTheFirstScanPastTheWearTime(): List<String> = kindsOfTheFirstScan(minutesPastTheWearTime = 120)

    /** The kinds of the alerts of the first scan with AAPS of a sensor that another app started. */
    private fun kindsOfTheFirstScan(minutesPastTheWearTime: Int): List<String> {
        val reader = object : Libre2SensorReader {
            private val real = EmulatedLibre2Reader(emulator)
            override suspend fun scan(tag: Libre2Tag, enableStreaming: Boolean, allowActivation: Boolean, nowMillis: Long): NfcScan =
                with(real.scan(tag, enableStreaming, allowActivation, nowMillis)) {
                    NfcScan(uid, info, generation, family, activationCommand, warmupMinutes, emulator.sensorMinute() - minutesPastTheWearTime, fram, activated, streaming)
                }
        }
        val slowDatabase = mock<PersistenceLayer> {
            onBlocking { getBgReadingsDataFromTimeToTime(any(), any(), any()) } doReturn emptyList()
            onBlocking { insertCgmSourceData(any(), any(), any(), anyOrNull()) } doAnswer {
                Thread.sleep(300)
                PersistenceLayer.TransactionResult<GV>()
            }
        }
        val alerts = mock<Alerts>()
        manager(alerts, reader, slowDatabase).apply {
            setActive(true)
            Thread.sleep(200)   // the alerts are watched before the scan
            val tag = emulator.tagId()
            val outcome = runBlocking { scan(EmulatedLibre2Tag(tag), Libre2Consent.forTag(tag, activate = true, pair = true)) }
            assertThat((outcome as Libre2ScanOutcome.Success).streaming).isTrue()
            if (minutesPastTheWearTime >= 0) verify(alerts, timeout(5_000).atLeastOnce()).raise(any())
            Thread.sleep(200)
            setActive(false)
        }
        Thread.sleep(200)
        return raisedAlerts(alerts).map { it.kind.id }
    }

    /** The scan gives a good value, so the sensor has not ended, also not while the values of the scan are being stored. */
    @Test
    fun theFirstScanPastTheWearTimeDoesNotSayThatTheSensorHasEnded() {
        assertThat(kindsOfTheFirstScanPastTheWearTime()).containsExactly(Libre2AlertKind.SENSOR_OVERTIME.id)
    }

    /**
     * The first scan can have no usable value, and the first one then comes over Bluetooth some minutes later. The sensor is
     * paired and says that it runs, so it has not ended.
     */
    @Test
    fun aSensorPairedPastTheWearTimeHasNotEndedBeforeItsFirstValue() {
        emulator.control.raise(EmulatedCgmAlarm.SENSOR_PROBLEM)   // from the next minute on
        now += 60_000L
        assertThat(kindsOfTheFirstScanPastTheWearTime()).containsExactly(Libre2AlertKind.SENSOR_OVERTIME.id)
    }

    /** The same scan in the middle of the wear time: the frames that come next show whether the sensor has a problem. */
    @Test
    fun aFirstScanWithoutAValueIsNoSensorError() {
        emulator.control.raise(EmulatedCgmAlarm.SENSOR_PROBLEM)   // from the next minute on
        now += 60_000L
        assertThat(kindsOfTheFirstScan(minutesPastTheWearTime = -3 * 24 * 60)).isEmpty()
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
