package app.aaps.plugins.source.libre2

import app.aaps.core.data.model.GV
import app.aaps.core.data.model.SourceSensor
import app.aaps.core.data.model.TrendArrow
import app.aaps.core.interfaces.alerts.Alerts
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.plugins.source.libre2.alerts.Libre2AlertKind
import app.aaps.plugins.source.libre2.ble.Libre2ConnectionState
import app.aaps.plugins.source.libre2.decoding.Libre2Result
import app.aaps.plugins.source.libre2.emulator.EmulatedLibre2Algorithm
import app.aaps.plugins.source.libre2.emulator.EmulatedLibre2Format
import app.aaps.plugins.source.libre2.emulator.EmulatedLibre2Reader
import app.aaps.plugins.source.libre2.emulator.EmulatedLibre2Tag
import app.aaps.plugins.source.libre2.emulator.Libre2Emulator
import app.aaps.plugins.source.libre2.keys.Libre2IntKey
import app.aaps.plugins.source.libre2.nfc.NfcScan
import app.aaps.plugins.source.libre2.platform.AndroidLibre2Files
import app.aaps.plugins.source.libre2.ports.Libre2Algorithm
import app.aaps.plugins.source.libre2.ports.Libre2HealthExport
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
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.timeout
import org.mockito.kotlin.verify
import java.io.File
import java.io.IOException

/** What the real [Libre2Manager] stores: scans and frames of the emulated sensor, and a database that is a list. */
class Libre2ManagerStoringTest {

    @TempDir lateinit var dir: File

    @Volatile private var now = 1_800_000_000_000L
    private val minute = 60_000L
    private val emulator = Libre2Emulator(null) { now }.also { it.control.setAgeOfLastReading(0L) }

    private val stored = mutableListOf<GV>()
    private val sensorChanges = mutableListOf<Long>()
    @Volatile private var databaseFails = false
    @Volatile private var failedWrites = 0
    @Volatile private var decodingFails = false
    @Volatile private var bluetoothOn = true

    /** The last minute of the sensor, null while it runs. After it, each scan gives the records of this minute again. */
    @Volatile private var lastMinute: Int? = null

    private val persistenceLayer: PersistenceLayer = mock {
        onBlocking { getBgReadingsDataFromTimeToTime(any(), any(), any()) } doAnswer { call ->
            val range = call.getArgument<Long>(0)..call.getArgument<Long>(1)
            stored.filter { it.timestamp in range }
        }
        onBlocking { getLastGlucoseValue() } doAnswer { stored.maxByOrNull { it.timestamp } }
        onBlocking { insertCgmSourceData(any(), any(), any(), anyOrNull()) } doAnswer { call ->
            if (databaseFails) {
                failedWrites++
                throw IOException("test")
            }
            stored += call.getArgument<List<GV>>(1)
            call.getArgument<Long?>(3)?.takeIf { it !in sensorChanges }?.let { sensorChanges += it }
            PersistenceLayer.TransactionResult<GV>()
        }
    }

    private val linkFactory = Libre2LinkFactory {
        object : Libre2Link {
            override val state: StateFlow<Libre2ConnectionState> = MutableStateFlow(Libre2ConnectionState.IDLE)
            override val lastFrameTime: StateFlow<Long> = MutableStateFlow(0L)
            override fun connect(sensor: Libre2Sensor) = Unit
            override suspend fun close() = Unit
        }
    }

    private val algorithm = object : Libre2Algorithm {
        private val real = EmulatedLibre2Algorithm(emulator)
        override fun processScan(info: ByteArray, fram: ByteArray, state: ByteArray?, nowMillis: Long, knownStart: Int): Libre2Result? {
            val result = (if (decodingFails) null else real.processScan(info, fram, state, nowMillis, knownStart)) ?: return null
            val last = lastMinute ?: return result
            return with(result) {
                Libre2Result(status, start, minute, glucose, quality, rateHundredths, rateQuality, trend, history, this.state, emulator.sensorMinute() - last)
            }
        }

        override fun processStream(uid: ByteArray, info: ByteArray, frame: ByteArray, state: ByteArray?, nowMillis: Long, plaintext: Boolean): Libre2Result? =
            if (decodingFails) null else real.processStream(uid, info, frame, state, nowMillis, plaintext)

        override fun streamingUnlockPayload(uid: ByteArray, info: ByteArray, enableCode: Int, count: Int): ByteArray =
            real.streamingUnlockPayload(uid, info, enableCode, count)
    }

    private val reader = object : Libre2SensorReader {
        private val real = EmulatedLibre2Reader(emulator)
        override suspend fun scan(tag: Libre2Tag, enableStreaming: Boolean, allowActivation: Boolean, nowMillis: Long): NfcScan {
            val scan = real.scan(tag, enableStreaming, allowActivation, nowMillis)
            val last = lastMinute ?: return scan
            val fram = EmulatedLibre2Format.fram(scan.uid, last, ENDED)
            return with(scan) { NfcScan(uid, info, generation, family, activationCommand, warmupMinutes, wearMinutes, fram, activated, streaming = null) }
        }
    }

    private val alerts = mock<Alerts>()

    private val exported = mutableListOf<Libre2Reading>()
    private val healthExport = object : Libre2HealthExport {
        override fun isAvailable() = true
        override fun askPermission() = true
        override suspend fun write(readings: List<Libre2Reading>) {
            exported += readings
        }
    }

    private val manager by lazy {
        Libre2Manager(
            dateUtil = mock<DateUtil> { on { now() } doAnswer { now } },
            preferences = mock<Preferences> { on { get(Libre2IntKey.ReadingInterval) } doReturn 1 },
            persistenceLayer = persistenceLayer,
            store = Libre2SensorStore(AndroidLibre2Files { dir }, mock<Config>()),
            alerts = alerts,
            reader = reader,
            linkFactory = linkFactory,
            algorithm = algorithm,
            bluetooth = { bluetoothOn },
            healthExport = healthExport
        ).also { it.setActive(true) }
    }

    private fun scan(consent: Boolean = true): Libre2ScanOutcome = runBlocking {
        val tag = emulator.tagId()
        manager.scan(EmulatedLibre2Tag(tag), if (consent) Libre2Consent.forTag(tag, activate = true, pair = true) else null)
    }

    private fun await(what: () -> Boolean) = runBlocking { withTimeout(5_000) { while (!what()) delay(5) } }

    /** The frame of the minute that is over now. */
    private fun frame() {
        val sensor = manager.sensors.value.single { it.uid.contentEquals(emulator.tagId()) }
        manager.onFrame(sensor, EmulatedLibre2Format.frame(sensor.uid, emulator.sensorMinute()), plaintext = false)
    }

    /** The next minute with a good value. Waits until it is handled, as the clock of the test must not run ahead of it. */
    private fun nextFrame() {
        now += minute
        frame()
        await { manager.storingState.value.lastGood.containsValue(now) }
    }

    private fun started() = emulator.timeOfMinute(0)

    /**
     * Waits until the driver has stopped: resolving its alerts is the last thing it does. Without the wait it can still
     * write a file while JUnit deletes [dir], and the test fails.
     */
    @AfterEach
    fun stop() {
        manager.setActive(false)
        verify(alerts, timeout(5_000)).resolveAll(Libre2AlertKind.SOURCE)
    }

    @Test
    fun aScanAndItsFramesAreStoredOnce() {
        scan()
        val scanned = emulator.sensorMinute()
        assertThat(stored).hasSize(32)
        // The quarter hours that were too new for the scan: a later frame has them.
        val tooNew = (1 until scanned).filter { it % 15 == 0 && it > Libre2Emulator.historyOfScan(scanned).last() }
        val expected = stored.map { emulatorMinute(it) } + (scanned + 1..scanned + 20) +
            tooNew.filter { it <= Libre2Emulator.historyOfFrame(scanned + 20).last() }

        repeat(20) { nextFrame() }
        assertThat(stored.map { emulatorMinute(it) }).containsExactlyElementsIn(expected)
        scan()
        assertThat(stored.map { emulatorMinute(it) }).containsExactlyElementsIn(expected)
        assertThat(sensorChanges).containsExactly(started())
    }

    /** Health Connect gets the same values as the database, and none that could not be saved. */
    @Test
    fun theStoredValuesAreExported() {
        databaseFails = true
        scan()
        assertThat(failedWrites).isEqualTo(1)
        assertThat(exported).isEmpty()

        databaseFails = false
        scan()
        assertThat(exported).isNotEmpty()
        assertThat(exported.map { it.timestamp to it.mgdl.toDouble() }).containsExactlyElementsIn(stored.map { it.timestamp to it.value })
    }

    /** The values of the source before Libre 2 stay alone in their time. */
    @Test
    fun theHistoryDoesNotMixWithAnotherSource() {
        val other = now - 60 * minute
        stored += GV(timestamp = other, raw = null, value = 150.0, trendArrow = TrendArrow.FLAT, noise = null, sourceSensor = SourceSensor.UNKNOWN)
        scan()
        val libre = stored.filter { it.sourceSensor == SourceSensor.LIBRE_2 }
        assertThat(libre).isNotEmpty()
        assertThat(libre.minOf { it.timestamp }).isGreaterThan(other)
    }

    /** Also when the user changed to another source and back: this sensor stored before, so it does not take over. */
    @Test
    fun theHistoryDoesNotMixAfterAChangeOfTheSourceAndBack() {
        scan()
        now += 5 * 60 * minute
        val other = now - 60 * minute
        stored += GV(timestamp = other, raw = null, value = 150.0, trendArrow = TrendArrow.FLAT, noise = null, sourceSensor = SourceSensor.UNKNOWN)
        val before = stored.toSet()
        scan()
        val new = stored - before
        assertThat(new.size).isAtLeast(2)
        assertThat(new.minOf { it.timestamp }).isGreaterThan(other)
    }

    /** A scan in the warm-up of the next sensor must not make it the storing one. */
    @Test
    fun aSensorInItsWarmUpDoesNotTakeOver() {
        scan()
        val first = manager.storingState.value.serial
        manager.removeSensor(checkNotNull(first))
        await { manager.sensors.value.isEmpty() }
        emulator.newSensor()
        now += minute
        scan()
        assertThat(manager.storingState.value.serial).isEqualTo(first)
        assertThat(sensorChanges).hasSize(1)

        now += 61 * minute
        frame()
        await { sensorChanges.size == 2 }
        assertThat(sensorChanges.last()).isEqualTo(started())
        await { manager.storingState.value.serial != first }
    }

    @Test
    fun aFailedWriteLosesNothingOfTheTakeover() {
        databaseFails = true
        scan()
        assertThat(manager.storingState.value.serial).isNull()
        nextFrame()
        assertThat(failedWrites).isEqualTo(2)

        databaseFails = false
        nextFrame()
        assertThat(sensorChanges).containsExactly(started())
        assertThat(manager.storingState.value.serial).isNotNull()
        assertThat(stored).isNotEmpty()
    }

    /** The user deleted a value. Its history point comes with later frames, and must not bring it back. */
    @Test
    fun aDeletedValueDoesNotComeBack() {
        scan()
        repeat(20) { nextFrame() }
        val quarter = (stored.size - 20 until stored.size).first { emulatorMinute(stored[it]) % 15 == 0 }
        val time = stored[quarter].timestamp
        stored.removeAll { it.timestamp in time - 5 * minute..time + 5 * minute }
        val left = stored.size
        repeat(20) { nextFrame() }
        assertThat(stored).hasSize(left + 20)
    }

    /** After a gap a frame brings the newest quarter hour, and a scan all of them. The minutes between stay missing. */
    @Test
    fun aGapGetsItsQuarterHours() {
        scan()
        repeat(3) { nextFrame() }
        val gapStart = now
        now += 90 * minute
        nextFrame()
        val gapEnd = now
        fun inGap() = stored.filter { it.timestamp in gapStart + minute..gapEnd - minute }.map { emulatorMinute(it) }
        assertThat(inGap()).hasSize(1)

        scan()
        assertThat(inGap().size).isAtLeast(4)
        assertThat(inGap().all { it % 15 == 0 }).isTrue()
        assertThat(inGap()).containsNoDuplicates()
    }

    /** An ended sensor gives its last value in each scan. The loop must not get that old value as a new one. */
    @Test
    fun aScanAfterTheEndStoresNoOldValueAsNew() {
        scan()
        repeat(3) { nextFrame() }
        val before = stored.toList()
        val lastGood = manager.storingState.value.lastGood
        lastMinute = emulator.sensorMinute()

        repeat(2) {
            now += 3 * 60 * minute
            scan()
        }
        assertThat(stored).containsExactlyElementsIn(before)
        assertThat(manager.storingState.value.lastGood).isEqualTo(lastGood)
    }

    /** The link was lost before the end. The scan fills the gap, and the last value has the time of the last minute. */
    @Test
    fun theLastValueOfAnEndedSensorHasItsOwnTime() {
        scan()
        now += 60 * minute
        val end = now
        lastMinute = emulator.sensorMinute()
        now += 3 * 60 * minute
        scan()
        assertThat(stored.maxOf { it.timestamp }).isEqualTo(end)
        assertThat(stored.map { emulatorMinute(it) }).containsNoDuplicates()

        // The user deleted it. The next scan does not bring it back.
        stored.removeAll { it.timestamp == end }
        val left = stored.toList()
        scan()
        assertThat(stored).containsExactlyElementsIn(left)
    }

    private fun emulatorMinute(value: GV): Int = ((value.timestamp - started()) / minute).toInt()

    @Test
    fun framesThatCannotBeDecodedAreASensorError() {
        scan()
        decodingFails = true
        repeat(3) {
            now += minute
            frame()
        }
        await { manager.sensors.value.single().errorSince > 0 }
    }

    @Test
    fun aScanThatCannotBeDecodedHasFailed() {
        scan()
        decodingFails = true
        assertThat(scan(consent = false)).isEqualTo(Libre2ScanOutcome.Failure(Libre2ScanFailure.UNDECODED))
    }

    /** The link has no frame for a long time: the sensor may have lost the pairing, so the user can pair it again. */
    @Test
    fun aSensorWhoseLinkDoesNotWorkCanBePairedAgain() {
        scan()
        now += 14 * minute
        assertThat(scan(consent = false)).isInstanceOf(Libre2ScanOutcome.Success::class.java)
        now += 2 * minute
        // Not while Bluetooth is off: a new pairing does not help, and the scan still reads the sensor.
        bluetoothOn = false
        assertThat(scan(consent = false)).isInstanceOf(Libre2ScanOutcome.Success::class.java)
        bluetoothOn = true
        val asked = scan(consent = false) as Libre2ScanOutcome.NeedsConsent
        assertThat(asked.pair).isTrue()
        assertThat(asked.activate).isFalse()
        assertThat((scan() as Libre2ScanOutcome.Success).streaming).isTrue()
    }

    private companion object {

        /** The sensor state after the last minute. */
        const val ENDED = 4
    }
}
