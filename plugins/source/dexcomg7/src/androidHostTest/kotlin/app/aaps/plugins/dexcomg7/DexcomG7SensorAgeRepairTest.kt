package app.aaps.plugins.dexcomg7

import android.content.Context
import android.content.SharedPreferences
import app.aaps.core.data.model.GV
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.TE
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.pump.ble.EmulatedBleCentral
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.events.EventRefreshOverview
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.plugins.dexcomg7.driver.G7GlucoseSample
import app.aaps.plugins.dexcomg7.driver.G7WarmupState
import app.aaps.plugins.dexcomg7.driver.identity.G7SensorStore
import app.aaps.plugins.dexcomg7.keys.DexcomG7BooleanKey
import app.aaps.plugins.dexcomg7.keys.DexcomG7LongKey
import app.aaps.shared.tests.SharedPreferencesMock
import app.aaps.shared.tests.TestBase
import com.google.common.truth.Truth.assertThat
import java.lang.reflect.Field
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.after
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.clearInvocations
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.timeout
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The sensor start and its SENSOR_CHANGE, with no settings: the event is written once, when the
 * sensor has said when it started (no second one next to an existing one, and none at the tap that
 * is removed again), the start is never moved back to an earlier event, only
 * the plugin's own event is moved when the sensor reports its start, and a missing event is put
 * back once per session.
 *
 * And what a start does to the count of the readings: another sensor counts from the beginning.
 */
class DexcomG7SensorAgeRepairTest : TestBase() {

    @Mock lateinit var rh: ResourceHelper
    @Mock lateinit var preferences: Preferences
    @Mock lateinit var config: Config
    @Mock lateinit var context: Context
    @Mock lateinit var persistenceLayer: PersistenceLayer


    private val notificationManager: NotificationManager = mock()
    private val activePlugin: ActivePlugin = mock()
    private val prefs: SharedPreferences = SharedPreferencesMock()

    private lateinit var plugin: DexcomG7Plugin

    @BeforeEach
    fun setup() = runTest {
        rxBus = mock()
        setBuildField("MANUFACTURER", "Google")
        setBuildField("MODEL", "Pixel")
        whenever(context.applicationContext).thenReturn(context)
        whenever(context.getSharedPreferences(PRODUCTION_PREFS, Context.MODE_PRIVATE)).thenReturn(prefs)
        whenever(persistenceLayer.insertCgmSourceData(any(), any(), any(), anyOrNull())).thenAnswer { invocation ->
            val result = PersistenceLayer.TransactionResult<GV>()
            val stamp = invocation.arguments[3] as Long?
            if (stamp != null) {
                result.sensorInsertionsInserted.add(sensorChange(stamp))
            }
            result
        }
        whenever(persistenceLayer.getTherapyEventDataIncludingInvalidFromTime(any(), any()))
            .thenReturn(emptyList())
        whenever(persistenceLayer.getTherapyEventDataFromToTime(any(), any())).thenReturn(emptyList())
        plugin = DexcomG7Plugin(
            rh, aapsLogger, preferences, config, notificationManager, DexcomG7AndroidHost(context, config, { EmulatedBleCentral() }) { error("the log is not read here") }, persistenceLayer,
            activePlugin, rxBus, mock<DexcomG7AlertRaiser>(), mock<DexcomG7CertsLoader>(),
        )
        DexcomG7Ingest.reset()
    }

    /**
     * The bug: the event was written at the tap, sent to Nightscout, and removed seconds later when
     * the sensor reported its start. Nightscout kept the wrong one.
     */
    @Test
    fun `a start alone writes no sensor change`() = runTest {
        val auto = System.currentTimeMillis()

        plugin.onSensorSessionStarted(MAC, previousMac = null, startMs = auto)

        verify(persistenceLayer, after(500L).never()).insertCgmSourceData(any(), any(), any(), anyOrNull())
        assertThat(prefs.getLong(KEY_SESSION_START, 0L)).isEqualTo(auto)
    }

    /** Seen on a test phone on 2026-12-14: every live reading of the new sensor was refused as "already seen". */
    @Test
    fun `another sensor gets its readings although the old one counted higher`() = runTest {
        oldSensorCountedTo(53L)

        // A typed code: nothing but the address says that this is another sensor.
        plugin.onSensorSessionStarted(OTHER_MAC, previousMac = MAC)

        assertThat(DexcomG7Ingest.shouldAccept(G7GlucoseSample(mgdl = 120.0, timestampMs = READING_MS + 5 * MINUTE_MS, sequence = 2L))).isTrue()
        assertThat(G7SensorStore(context).loadLastIngestSequence()).isEqualTo(-1L)
    }

    @Test
    fun `another sensor does not add readings beside those of the old one`() = runTest {
        oldSensorCountedTo(53L)

        plugin.onSensorSessionStarted(OTHER_MAC, previousMac = MAC)

        // Its first connection brings the last three hours, which have no number.
        assertThat(DexcomG7Ingest.shouldAccept(G7GlucoseSample(mgdl = 155.0, timestampMs = READING_MS + 30_000L))).isFalse()
    }

    @Test
    fun `the same sensor connected again does not count from the beginning`() = runTest {
        oldSensorCountedTo(53L)

        plugin.onSensorSessionStarted(MAC, previousMac = MAC)

        assertThat(DexcomG7Ingest.shouldAccept(G7GlucoseSample(mgdl = 120.0, timestampMs = READING_MS + 5 * MINUTE_MS, sequence = 53L))).isFalse()
        assertThat(DexcomG7Ingest.shouldAccept(G7GlucoseSample(mgdl = 120.0, timestampMs = READING_MS + 5 * MINUTE_MS, sequence = 54L))).isTrue()
        assertThat(G7SensorStore(context).loadLastIngestSequence()).isEqualTo(53L)
    }

    @Test
    fun `a sensor that was already running gets one sensor change at its own start`() = runTest {
        val auto = System.currentTimeMillis()
        val reported = auto - 70 * HOUR_MS
        plugin.onSensorSessionStarted(MAC, previousMac = null, startMs = auto)

        sensorReportsStart(reported)

        verify(persistenceLayer, timeout(2_000L)).insertCgmSourceData(any(), any(), any(), eq(reported))
        verify(persistenceLayer, never()).insertCgmSourceData(any(), any(), any(), eq(auto))
        verify(persistenceLayer, never()).invalidateTherapyEvent(any(), any(), any(), anyOrNull(), any())
        assertThat(prefs.getLong(KEY_SESSION_START, 0L)).isEqualTo(reported)
    }

    /** Found by the scenario tests on 2026-12-15: the repair ran while the event was being written, found none, and wrote a second one. */
    @Test
    fun `a reading stored while the sensor change is written does not add a second one`() = runTest {
        val reported = System.currentTimeMillis() - 70 * HOUR_MS
        val written = CopyOnWriteArrayList<Long>()
        val writing = CountDownLatch(1)
        val mayEnd = CountDownLatch(1)
        whenever(persistenceLayer.insertCgmSourceData(any(), any(), any(), anyOrNull())).thenAnswer { invocation ->
            val result = PersistenceLayer.TransactionResult<GV>()
            (invocation.arguments[3] as Long?)?.let { stamp ->
                written += stamp
                writing.countDown()
                mayEnd.await(5, TimeUnit.SECONDS)
                result.sensorInsertionsInserted.add(sensorChange(stamp))
            }
            result
        }
        plugin.onSensorSessionStarted(MAC, previousMac = null)
        plugin.onWarmup(G7WarmupState(phase = G7WarmupState.Phase.READY, sensorStartEpochMs = reported))
        assertThat(writing.await(5, TimeUnit.SECONDS)).isTrue()

        ingest(G7GlucoseSample(mgdl = 120.0, timestampMs = System.currentTimeMillis(), sequence = 5L))
        Thread.sleep(500)
        mayEnd.countDown()
        Thread.sleep(500)

        assertThat(written).containsExactly(reported)
    }

    @Test
    fun `a new sensor gets its sensor change at the moment it was applied, not at the tap`() = runTest {
        val auto = System.currentTimeMillis()
        val applied = auto - 2 * MINUTE_MS
        plugin.onSensorSessionStarted(MAC, previousMac = null, startMs = auto)

        sensorReportsStart(applied)

        verify(persistenceLayer, timeout(2_000L)).insertCgmSourceData(any(), any(), any(), eq(applied))
        verify(persistenceLayer, never()).insertCgmSourceData(any(), any(), any(), eq(auto))
        verify(preferences, timeout(2_000L)).put(DexcomG7LongKey.OwnSensorChangeAt, applied)
        assertThat(prefs.getLong(KEY_SESSION_START, 0L)).isEqualTo(applied)
    }

    @Test
    fun `a start the sensor reports wrong still gives a sensor change at the start time`() = runTest {
        val auto = System.currentTimeMillis()
        plugin.onSensorSessionStarted(MAC, previousMac = null, startMs = auto)

        // A start in the future cannot be right.
        sensorReportsStart(auto + 10 * HOUR_MS)

        verify(persistenceLayer, timeout(2_000L)).insertCgmSourceData(any(), any(), any(), eq(auto))
    }

    @Test
    fun `a sensor that reports no start gets its sensor change with the first reading`() = runTest {
        val auto = System.currentTimeMillis()
        plugin.onSensorSessionStarted(MAC, previousMac = null, startMs = auto)

        ingest(G7GlucoseSample(mgdl = 110.0, timestampMs = auto + 30 * MINUTE_MS, sequence = 1L))

        verify(persistenceLayer, timeout(2_000L)).insertCgmSourceData(any(), any(), any(), eq(auto))
    }

    /**
     * The bug the anchor had: a sensor replaced less than a day after the previous one was dated at
     * the previous sensor's event. The start is now the start, whatever came before.
     */
    @Test
    fun `a start is never moved back to the previous sensor's change`() = runTest {
        val auto = System.currentTimeMillis()
        whenever(persistenceLayer.getLastTherapyRecordUpToNow(TE.Type.SENSOR_CHANGE)).thenReturn(sensorChange(auto - 10 * HOUR_MS))
        plugin.onSensorSessionStarted(MAC, previousMac = null, startMs = auto)

        sensorReportsStart(auto)

        verify(persistenceLayer, timeout(2_000L)).insertCgmSourceData(any(), any(), any(), eq(auto))
        assertThat(prefs.getLong(KEY_SESSION_START, 0L)).isEqualTo(auto)
    }

    @Test
    fun `a sensor change already logged near the start is kept and not doubled`() = runTest {
        val auto = System.currentTimeMillis()
        whenever(persistenceLayer.getTherapyEventDataFromToTime(any(), any())).thenReturn(listOf(sensorChange(auto - 10 * MINUTE_MS)))
        plugin.onSensorSessionStarted(MAC, previousMac = null, startMs = auto)

        sensorReportsStart(auto)

        verify(persistenceLayer, after(500L).never()).insertCgmSourceData(any(), any(), any(), anyOrNull())
        assertThat(prefs.getLong(KEY_SESSION_START, 0L)).isEqualTo(auto)
    }

    @Test
    fun `the first reading keeps the reading time even with an earlier sensor change`() = runTest {
        val auto = System.currentTimeMillis()
        whenever(persistenceLayer.getLastTherapyRecordUpToNow(TE.Type.SENSOR_CHANGE)).thenReturn(sensorChange(auto - 2 * HOUR_MS))
        val sample = G7GlucoseSample(mgdl = 110.0, timestampMs = auto, sequence = 1L)

        ingest(sample)

        verify(persistenceLayer, timeout(2_000L)).insertCgmSourceData(any(), any(), any(), eq(null))
        assertThat(awaitSessionStart()).isEqualTo(auto)
    }

    @Test
    fun `no sensor change setting is shown or read any more`() {
        val items = plugin.getPreferenceScreenContent().items
        assertThat(items).doesNotContain(BooleanKey.BgSourceCreateSensorChange)
        assertThat(DexcomG7BooleanKey.entries.map { it.key }).containsNoneOf(
            "dexcom_g7_repair_missing_sensor_change",
            "dexcom_g7_correct_sensor_start",
            "dexcom_g7_anchor_session_to_manual_sensor_change",
        )
    }

    @Test
    fun `the sensor's own start replaces the plugin's own sensor change`() = runTest {
        val old = System.currentTimeMillis() - 2 * HOUR_MS
        val reported = old - 30 * MINUTE_MS
        whenever(preferences.get(DexcomG7LongKey.OwnSensorChangeAt)).thenReturn(old)
        val own = sensorChange(old)
        whenever(persistenceLayer.getTherapyEventDataFromToTime(any(), any())).thenReturn(listOf(own)).thenReturn(emptyList())

        plugin.moveToReportedStart(old, reported)

        verify(persistenceLayer).invalidateTherapyEvent(eq(own.id), any(), any(), anyOrNull(), any())
        verify(persistenceLayer, timeout(2_000L)).insertCgmSourceData(any(), any(), any(), eq(reported))
    }

    /** A sensor change logged by hand or synced from Nightscout is never removed by the plugin. */
    @Test
    fun `the sensor's own start never removes a sensor change the plugin did not write`() = runTest {
        val old = System.currentTimeMillis() - 2 * HOUR_MS
        val reported = old - 30 * MINUTE_MS
        // The plugin's own event was at another time: the one near the old start is the user's.
        whenever(preferences.get(DexcomG7LongKey.OwnSensorChangeAt)).thenReturn(old - 5 * MINUTE_MS)
        whenever(persistenceLayer.getTherapyEventDataFromToTime(any(), any())).thenReturn(listOf(sensorChange(old)))

        plugin.moveToReportedStart(old, reported)

        verify(persistenceLayer, never()).invalidateTherapyEvent(any(), any(), any(), anyOrNull(), any())
    }

    @Test
    fun `a sensor whose therapy event is missing gets its age put back once`() = runTest {
        val startedAt = System.currentTimeMillis() - 26 * HOUR_MS
        G7SensorStore(context).startSessionForSensor("AA:BB:CC:DD:EE:10", startedAt, null)
        whenever(persistenceLayer.getLastTherapyRecordUpToNow(TE.Type.SENSOR_CHANGE))
            .thenReturn(sensorChange(System.currentTimeMillis() - 13 * 24 * HOUR_MS))

        refreshLifecycle()

        verify(persistenceLayer, timeout(2_000L)).insertCgmSourceData(any(), any(), any(), eq(startedAt))
        verify(rxBus, timeout(2_000L)).send(any<EventRefreshOverview>())

        clearInvocations(persistenceLayer, rxBus)
        refreshLifecycle()

        verify(persistenceLayer, after(500L).never())
            .insertCgmSourceData(any(), any(), any(), anyOrNull())
        verify(rxBus, never()).send(any<EventRefreshOverview>())
    }

    @Test
    fun `an age that already matches is left alone`() = runTest {
        val startedAt = System.currentTimeMillis() - 26 * HOUR_MS
        G7SensorStore(context).startSessionForSensor("AA:BB:CC:DD:EE:12", startedAt, null)
        whenever(persistenceLayer.getLastTherapyRecordUpToNow(TE.Type.SENSOR_CHANGE)).thenReturn(sensorChange(startedAt))

        refreshLifecycle()

        verify(persistenceLayer, after(500L).never())
            .insertCgmSourceData(any(), any(), any(), anyOrNull())
        verify(rxBus, never()).send(any<EventRefreshOverview>())
    }

    private fun setBuildField(name: String, value: String) {
        val field = android.os.Build::class.java.getDeclaredField(name)
        val unsafeClass = Class.forName("sun.misc.Unsafe")
        val unsafeField = unsafeClass.getDeclaredField("theUnsafe")
        unsafeField.isAccessible = true
        val unsafe = unsafeField.get(null)
        val base = unsafeClass.getMethod("staticFieldBase", Field::class.java).invoke(unsafe, field)
        val offset = unsafeClass.getMethod("staticFieldOffset", Field::class.java).invoke(unsafe, field) as Long
        unsafeClass.getMethod("putObject", Any::class.java, java.lang.Long.TYPE, Any::class.java)
            .invoke(unsafe, base, offset, value)
    }

    private fun refreshLifecycle() {
        DexcomG7Plugin::class.java.getDeclaredMethod("refreshProductionLifecycle")
            .apply { isAccessible = true }
            .invoke(plugin)
    }

    /** What a glucose message of the sensor does: it carries the time since the sensor was started. */
    /** [MAC] is in use, its last reading had this number, and the app was started again since. */
    private fun oldSensorCountedTo(sequence: Long) {
        plugin.onSensorSessionStarted(MAC, previousMac = null)
        G7SensorStore(context).saveLastIngest(sequence, READING_MS)
        DexcomG7Ingest.seed(sequence, listOf(READING_MS))
    }

    private fun sensorReportsStart(reportedStartMs: Long) {
        DexcomG7Plugin::class.java.getDeclaredMethod("adoptSensorReportedStart", java.lang.Long.TYPE)
            .apply { isAccessible = true }
            .invoke(plugin, reportedStartMs)
    }

    private fun awaitSessionStart(): Long {
        val deadline = System.currentTimeMillis() + 2_000L
        var stored = prefs.getLong(KEY_SESSION_START, 0L)
        while (stored == 0L && System.currentTimeMillis() < deadline) {
            Thread.sleep(20)
            stored = prefs.getLong(KEY_SESSION_START, 0L)
        }
        return stored
    }

    private fun ingest(sample: G7GlucoseSample) {
        val store = G7SensorStore(context)
        DexcomG7Plugin::class.java.getDeclaredMethod(
            "ingestToLoop",
            G7GlucoseSample::class.java,
            G7SensorStore::class.java,
        ).apply { isAccessible = true }.invoke(plugin, sample, store)
    }

    private fun sensorChange(timestamp: Long): TE = TE(
        id = 11L,
        timestamp = timestamp,
        type = TE.Type.SENSOR_CHANGE,
        glucoseUnit = GlucoseUnit.MGDL,
    )

    companion object {
        private const val HOUR_MS = 60L * 60L * 1000L
        private const val MINUTE_MS = 60L * 1000L
        private const val MAC = "AA:BB:CC:DD:EE:01"
        private const val OTHER_MAC = "AA:BB:CC:DD:EE:02"

        /** When the old sensor sent its last reading. */
        private const val READING_MS = 10_000_000L
        private const val PRODUCTION_PREFS = "dexcom_oneplus_sensor"
        private const val KEY_SESSION_START = "session_start_ms"
    }
}
