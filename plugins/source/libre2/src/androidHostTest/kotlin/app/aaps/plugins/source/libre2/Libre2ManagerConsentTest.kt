package app.aaps.plugins.source.libre2

import app.aaps.core.data.model.GV
import app.aaps.core.interfaces.alerts.Alerts
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.plugins.source.libre2.alerts.Libre2AlertKind
import app.aaps.plugins.source.libre2.ble.Libre2ConnectionState
import app.aaps.plugins.source.libre2.emulator.EmulatedLibre2Algorithm
import app.aaps.plugins.source.libre2.emulator.EmulatedLibre2Reader
import app.aaps.plugins.source.libre2.emulator.EmulatedLibre2Tag
import app.aaps.plugins.source.libre2.emulator.Libre2Emulator
import app.aaps.plugins.source.libre2.keys.Libre2IntKey
import app.aaps.plugins.source.libre2.nfc.NfcScan
import app.aaps.plugins.source.libre2.platform.AndroidLibre2Files
import app.aaps.plugins.source.libre2.ports.Libre2Link
import app.aaps.plugins.source.libre2.ports.Libre2LinkFactory
import app.aaps.plugins.source.libre2.ports.Libre2SensorReader
import app.aaps.plugins.source.libre2.ports.Libre2Tag
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.timeout
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyBlocking
import java.io.File

/**
 * [Libre2Manager.scan] writes to a sensor only with the user's consent: no activation of a new sensor and no new
 * pairing without it. The real manager runs against the emulated sensor. The Bluetooth link is a stub, so only the
 * NFC part runs.
 */
class Libre2ManagerConsentTest {

    @TempDir lateinit var dir: File

    private val now = 1_800_000_000_000L
    private val emulator = Libre2Emulator(null) { now }.also { it.control.setAgeOfLastReading(0L) }   // it runs already

    private val persistenceLayer: PersistenceLayer = mock {
        onBlocking { getBgReadingsDataFromTimeToTime(any(), any(), any()) } doReturn emptyList()
        onBlocking { getLastGlucoseValue() } doReturn null
        onBlocking { insertCgmSourceData(any(), any(), any(), anyOrNull()) } doReturn PersistenceLayer.TransactionResult<GV>()
    }

    /** The links the manager made, newest last. */
    private val links = mutableListOf<Libre2Link>()

    /** A link that never connects: these tests are about NFC only. */
    private val linkFactory = Libre2LinkFactory {
        object : Libre2Link {
            override val state: StateFlow<Libre2ConnectionState> = MutableStateFlow(Libre2ConnectionState.IDLE)
            override val lastFrameTime: StateFlow<Long> = MutableStateFlow(0L)
            override fun connect(sensor: Libre2Sensor) = Unit
            override suspend fun close() = Unit
        }.also { links += it }
    }

    private var refusePairing = false

    /** The emulated reader. With [refusePairing] the sensor is read, but does not take the pairing, as a real one can. */
    private val reader = object : Libre2SensorReader {
        private val real = EmulatedLibre2Reader(emulator)
        override suspend fun scan(tag: Libre2Tag, enableStreaming: Boolean, allowActivation: Boolean, nowMillis: Long): NfcScan =
            real.scan(tag, enableStreaming, allowActivation, nowMillis).let {
                if (!refusePairing) it
                else NfcScan(it.uid, it.info, it.generation, it.family, it.activationCommand, it.warmupMinutes, it.wearMinutes, it.fram, it.activated, streaming = null, it.needsActivation)
            }
    }

    private val alerts = mock<Alerts>()

    private val manager by lazy {
        Libre2Manager(
            dateUtil = mock<DateUtil> { on { now() } doReturn now },
            preferences = mock<Preferences> { on { get(Libre2IntKey.ReadingInterval) } doReturn 1 },
            persistenceLayer = persistenceLayer,
            store = Libre2SensorStore(AndroidLibre2Files { dir }, mock<Config>()),
            alerts = alerts,
            reader = reader,
            linkFactory = linkFactory,
            algorithm = EmulatedLibre2Algorithm(emulator),
            bluetooth = { true }
        )
    }

    private fun scan(consent: Libre2Consent?, tag: ByteArray = emulator.tagId()) = runBlocking { manager.scan(EmulatedLibre2Tag(tag), consent) }

    /** As the user does: a scan, the question, a yes, and a second scan with that yes. */
    private fun scanAndAgree(): Libre2ScanOutcome = when (val first = scan(consent = null)) {
        is Libre2ScanOutcome.NeedsConsent -> scan(first.consent)
        else                              -> first
    }

    private fun yesToAll(tag: ByteArray = emulator.tagId()) = Libre2Consent.forTag(tag, activate = true, pair = true)

    /**
     * Waits until the driver has stopped: resolving its alerts is the last thing it does. Without the wait it can still
     * write a file while JUnit deletes [dir], and the test fails. They can be resolved twice: when the job of the start runs
     * only after this stop, it stops the driver too.
     */
    @AfterEach
    fun stop() {
        manager.setActive(false)
        verify(alerts, timeout(5_000).atLeastOnce()).resolveAll(Libre2AlertKind.SOURCE)
    }

    @Test
    fun aNewSensorIsNotStartedOrPairedWithoutConsent() {
        emulator.newSensor()
        manager.setActive(true)

        val outcome = scan(consent = null) as Libre2ScanOutcome.NeedsConsent

        assertThat(outcome.activate).isTrue()
        assertThat(outcome.pair).isTrue()
        assertThat(emulator.control.state().insertedAtMs).isEqualTo(0L)
        assertThat(emulator.control.state().pairings).isEqualTo(0)
        assertThat(manager.sensors.value).isEmpty()
        verifyBlocking(persistenceLayer, never()) { insertCgmSourceData(any(), any(), any(), anyOrNull()) }
    }

    @Test
    fun aNewSensorIsStartedAndPairedWithConsent() {
        emulator.newSensor()
        manager.setActive(true)

        val outcome = scanAndAgree()

        assertThat(outcome).isInstanceOf(Libre2ScanOutcome.Success::class.java)
        outcome as Libre2ScanOutcome.Success
        assertThat(outcome.activated).isTrue()
        assertThat(outcome.streaming).isTrue()
        assertThat(emulator.control.state().pairings).isEqualTo(1)
        assertThat(manager.sensors.value.map { it.serial }).containsExactly(outcome.serial)
        assertThat(manager.sensors.value.single().streamingEnabled).isTrue()
    }

    @Test
    fun aPairingTheSensorDidNotTakeIsReportedAndCanBeTriedAgain() {
        manager.setActive(true)
        val asked = scan(consent = null) as Libre2ScanOutcome.NeedsConsent

        refusePairing = true
        val failed = scan(asked.consent) as Libre2ScanOutcome.Success
        assertThat(failed.pairingFailed).isTrue()
        assertThat(manager.sensors.value.single().streamingEnabled).isFalse()

        refusePairing = false
        val paired = scan(asked.consent) as Libre2ScanOutcome.Success
        assertThat(paired.pairingFailed).isFalse()
        assertThat(paired.streaming).isTrue()

        // A plain read of a paired sensor tries no pairing, so none has failed.
        assertThat((scan(consent = null) as Libre2ScanOutcome.Success).pairingFailed).isFalse()
    }

    @Test
    fun aRunningSensorIsNotPairedWithoutConsent() {
        manager.setActive(true)

        val outcome = scan(consent = null) as Libre2ScanOutcome.NeedsConsent

        assertThat(outcome.activate).isFalse()
        assertThat(outcome.pair).isTrue()
        assertThat(emulator.control.state().pairings).isEqualTo(0)
        assertThat(manager.sensors.value).isEmpty()
        verifyBlocking(persistenceLayer, never()) { insertCgmSourceData(any(), any(), any(), anyOrNull()) }
    }

    @Test
    fun aSensorThisPhoneIsPairedWithIsReadWithoutConsentAndNotPairedAgain() {
        manager.setActive(true)
        assertThat(scanAndAgree()).isInstanceOf(Libre2ScanOutcome.Success::class.java)
        assertThat(emulator.control.state().pairings).isEqualTo(1)

        // The link is not up (the stub never connects), but the pairing is this phone's: only read the sensor.
        val outcome = scan(consent = null)

        assertThat(outcome).isInstanceOf(Libre2ScanOutcome.Success::class.java)
        assertThat((outcome as Libre2ScanOutcome.Success).streaming).isFalse()
        assertThat(emulator.control.state().pairings).isEqualTo(1)
    }

    @Test
    fun aSensorWhosePairingWasLostIsNotPairedAgainWithoutConsent() {
        manager.setActive(true)
        scanAndAgree()
        // Another phone or app took the sensor: the link reports the lost pairing.
        val sensor = manager.sensors.value.single()
        manager.onPairingLost(links.last(), sensor)
        runBlocking { withTimeout(5_000) { while (manager.sensors.value.single().streamingEnabled) delay(10) } }

        val outcome = scan(consent = null)

        assertThat(outcome).isInstanceOf(Libre2ScanOutcome.NeedsConsent::class.java)
        outcome as Libre2ScanOutcome.NeedsConsent
        assertThat(outcome.serial).isEqualTo(sensor.serial)
        assertThat(outcome.activate).isFalse()
        assertThat(outcome.pair).isTrue()
        assertThat(emulator.control.state().pairings).isEqualTo(1)
    }

    @Test
    fun noScanWhileLibre2IsNotTheBgSource() {
        emulator.newSensor()

        assertThat(scan(yesToAll())).isEqualTo(Libre2ScanOutcome.Failure(Libre2ScanFailure.NOT_ACTIVE))
        assertThat(emulator.control.state().insertedAtMs).isEqualTo(0L)
        assertThat(emulator.control.state().pairings).isEqualTo(0)
    }

    @Test
    fun anotherTagIsNotALibre() {
        manager.setActive(true)

        assertThat(scan(yesToAll(ByteArray(8)), tag = ByteArray(8))).isEqualTo(Libre2ScanOutcome.Failure(Libre2ScanFailure.NOT_LIBRE))
        assertThat(emulator.control.state().pairings).isEqualTo(0)
    }

    @Test
    fun aYesForOneSensorDoesNotStartOrPairAnother() {
        emulator.newSensor()
        manager.setActive(true)
        val asked = scan(consent = null) as Libre2ScanOutcome.NeedsConsent

        // The user says yes, but then holds the phone to another new sensor.
        emulator.newSensor()
        val outcome = scan(asked.consent)

        assertThat(outcome).isInstanceOf(Libre2ScanOutcome.NeedsConsent::class.java)
        assertThat((outcome as Libre2ScanOutcome.NeedsConsent).serial).isNotEqualTo(asked.serial)
        assertThat(emulator.control.state().insertedAtMs).isEqualTo(0L)
        assertThat(emulator.control.state().pairings).isEqualTo(0)
        assertThat(manager.sensors.value).isEmpty()
    }

    @Test
    fun aYesToPairDoesNotStartANewSensor() {
        emulator.newSensor()
        manager.setActive(true)

        val outcome = scan(Libre2Consent.forTag(emulator.tagId(), activate = false, pair = true))

        assertThat(outcome).isInstanceOf(Libre2ScanOutcome.NeedsConsent::class.java)
        assertThat((outcome as Libre2ScanOutcome.NeedsConsent).activate).isTrue()
        assertThat(emulator.control.state().insertedAtMs).isEqualTo(0L)
        assertThat(emulator.control.state().pairings).isEqualTo(0)
    }
}
