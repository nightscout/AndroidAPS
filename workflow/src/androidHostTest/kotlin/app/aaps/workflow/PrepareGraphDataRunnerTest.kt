package app.aaps.workflow

import androidx.collection.LongSparseArray
import app.aaps.core.data.iob.InMemoryGlucoseValue
import app.aaps.core.data.model.CA
import app.aaps.core.data.model.GV
import app.aaps.core.data.model.SourceSensor
import app.aaps.core.data.model.TrendArrow
import app.aaps.core.data.time.SystemTimeZone
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.aps.AutosensData
import app.aaps.core.interfaces.aps.AutosensDataStore
import app.aaps.core.interfaces.aps.IobTotal
import app.aaps.core.interfaces.aps.Sensitivity
import app.aaps.core.interfaces.concurrent.AapsLock
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.iob.IobCobCalculator
import app.aaps.core.interfaces.overview.OverviewData
import app.aaps.core.interfaces.overview.graph.ActivityGraphData
import app.aaps.core.interfaces.overview.graph.BgDataPoint
import app.aaps.core.interfaces.overview.graph.BgiGraphData
import app.aaps.core.interfaces.overview.graph.OverviewDataCache
import app.aaps.core.interfaces.overview.graph.TimeRange
import app.aaps.core.interfaces.overview.liveGraphWindowEnd
import app.aaps.core.interfaces.profiling.Profiler
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventBucketedDataCreated
import app.aaps.core.interfaces.utils.MidnightTime
import app.aaps.core.interfaces.workflow.CalculationSignalsEmitter
import app.aaps.core.interfaces.workflow.CalculationWorkflow.ProgressData
import app.aaps.core.objects.workflow.WorkOutcome
import app.aaps.shared.tests.TestBaseWithProfile
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import kotlin.test.assertIs
import kotlin.time.Instant

class PrepareGraphDataRunnerTest : TestBaseWithProfile() {

    @Mock lateinit var workflowChainData: WorkflowChainData
    @Mock lateinit var persistenceLayer: PersistenceLayer
    @Mock lateinit var profiler: Profiler
    @Mock lateinit var mockedRxBus: RxBus
    @Mock lateinit var sensitivity: Sensitivity
    @Mock lateinit var dataAds: AutosensDataStore
    @Mock lateinit var dataIobCob: IobCobCalculator
    @Mock lateinit var cache: OverviewDataCache
    @Mock lateinit var overviewData: OverviewData
    @Mock lateinit var signals: CalculationSignalsEmitter

    private val autosensDataProvider = { mock<AutosensData>() }

    private fun runner() =
        PrepareGraphDataRunner(
            aapsLogger, workflowChainData, dateUtil, mockedRxBus, persistenceLayer,
            activePlugin, profileFunction, profileUtil, preferences, profiler, decimalFormatter,
            fabricPrivacy, TestScope(), autosensDataProvider
        )

    // The runner asks this between phases; nothing in these tests stops a run part way.
    private suspend fun run() = runner().run(job = "main", generation = 1L, isStopped = { false })

    private fun buildData(bgDataReload: Boolean, emitFinalProgress: Boolean, liveWindow: Boolean = false, window: OverviewData = overviewData) =
        PrepareGraphData(
            iobCobCalculator = dataIobCob,
            overviewData = window,
            cache = cache,
            signals = signals,
            reason = "test",
            end = 0L,
            bgDataReload = bgDataReload,
            limitDataToOldestAvailable = false,
            triggeredByNewBG = false,
            emitFinalProgress = emitFinalProgress,
            liveWindow = liveWindow
        )

    private class Window(override var toTime: Long, override var fromTime: Long, override var endTime: Long) : OverviewData

    @BeforeEach
    fun setup() {
        whenever(dataIobCob.ads).thenReturn(dataAds)
        whenever(dataAds.clone()).thenReturn(dataAds)
        whenever(dataAds.dataLock).thenReturn(AapsLock())
        whenever(dataAds.getBucketedDataTableCopy()).thenReturn(null)
        // Mockito returns empty (not null) for collection getters; force null so smooth/oref short-circuit.
        whenever(dataAds.bucketedData).thenReturn(null)
        whenever(cache.timeRangeFlow).thenReturn(MutableStateFlow(null))
        whenever(activePlugin.activeSensitivity).thenReturn(sensitivity)
        whenever(sensitivity.isOref1).thenReturn(false)
    }

    private suspend fun stubSuspendCalls() {
        // Profile invalid → the oref autosens loop short-circuits; that algorithm has its own tests.
        whenever(profileFunction.isProfileValid(any())).thenReturn(false)
        whenever(profileFunction.getProfile(any())).thenReturn(null)
        whenever(dataAds.getLastAutosensData(any(), any(), any())).thenReturn(null)
        whenever(persistenceLayer.getBgReadingsDataFromTimeToTime(any(), any(), any())).thenReturn(emptyList())
        whenever(persistenceLayer.getVariableSensitivities(any(), any())).thenReturn(emptyList())
        whenever(persistenceLayer.getLoopSensitivities(any(), any())).thenReturn(emptyList())
        whenever(persistenceLayer.getTemporaryTargetActiveAt(any())).thenReturn(null)
        whenever(dataIobCob.calculateIobArrayForSMB(any(), any(), any(), any())).thenReturn(emptyArray())
        whenever(dataIobCob.iobArrayToString(any())).thenReturn("")
    }

    private fun carbsAt(vararg timestamps: Long) = timestamps.map { CA(timestamp = it, amount = 10.0, duration = 0) }

    @Test
    fun `a bucket takes the carbs of its own five minutes`() {
        val bgTime = T.mins(60).msecs()
        val all = carbsAt(
            bgTime - T.mins(5).msecs(),          // the previous bucket's boundary - not this one
            bgTime - T.mins(5).msecs() + 1,      // first millisecond of this bucket
            bgTime - T.mins(2).msecs(),          // plainly inside
            bgTime,                              // this bucket's own boundary
            bgTime + 1                           // already the next bucket
        )

        val picked = runner().carbsForBucket(all, bgTime).map { it.timestamp }

        assertThat(picked).containsExactly(
            bgTime - T.mins(5).msecs() + 1,
            bgTime - T.mins(2).msecs(),
            bgTime
        ).inOrder()
    }

    @Test
    fun `neighbouring buckets never both count the same carb`() {
        // The #4596 property, and the reason for the +1. Walk a carb across a whole bucket, one second at
        // a time, and no position may be claimed by both buckets - nor, on the shared boundary, by the
        // wrong one.
        val bgTime = T.mins(60).msecs()
        val previous = bgTime - T.mins(5).msecs()
        for (offset in 0..300) {
            val carb = carbsAt(previous + offset * 1000L)
            val inPrevious = runner().carbsForBucket(carb, previous).size
            val inCurrent = runner().carbsForBucket(carb, bgTime).size
            assertThat(inPrevious + inCurrent).isEqualTo(1)
        }
    }

    @Test
    fun `an empty span yields nothing`() {
        assertThat(runner().carbsForBucket(emptyList(), T.mins(60).msecs())).isEmpty()
    }

    private fun autosensRow(time: Long, avgDeviation: Double): AutosensData = mock<AutosensData>().also {
        whenever(it.time).thenReturn(time)
        whenever(it.avgDeviation).thenReturn(avgDeviation)
    }

    private fun tableOf(vararg rows: AutosensData) = LongSparseArray<AutosensData>().also { table -> rows.forEach { table.put(it.time, it) } }

    /**
     * Crashlytics: a gap, a reading below 39 or a reading without a profile leaves fewer than 11 rows in the
     * last hour. The read went past the end of the table, the IOB and COB pass failed and the loop did not run.
     */
    @Test
    fun `the deviation slopes read only the rows of the last hour that are there`() {
        val bgTime = T.hours(10).msecs()
        val table = tableOf(
            autosensRow(bgTime - T.mins(60).msecs(), 0.0), // the hour-ago row, not read
            // then a gap, and only 3 of the 11 rows of the hour
            autosensRow(bgTime - T.mins(15).msecs(), 2.0),
            autosensRow(bgTime - T.mins(10).msecs(), -1.0),
            autosensRow(bgTime - T.mins(5).msecs(), 1.0)
        )

        val slopes = runner().deviationSlopes(table, hourAgoIndex = 0, avgDeviation = 0.0, bgTime = bgTime)

        // The highest deviation is 2.0, 15 minutes ago: 2.0 down to 0.0 in 3 steps of 5 minutes
        assertThat(slopes.fromMaxDeviation).isWithin(1e-9).of(-2.0 / 3)
        // The lowest is -1.0, 10 minutes ago: up to 0.0 in 2 steps
        assertThat(slopes.fromMinDeviation).isWithin(1e-9).of(0.5)
    }

    @Test
    fun `the deviation slopes read no more than 11 rows`() {
        val bgTime = T.hours(10).msecs()
        // The hour-ago row and 12 rows after it, one minute apart. Only the 12th has a deviation.
        val rows = (0..12).map { autosensRow(bgTime - T.mins(13L - it).msecs(), if (it == 12) 3.0 else 0.0) }
        val table = tableOf(*rows.toTypedArray())

        val slopes = runner().deviationSlopes(table, hourAgoIndex = 0, avgDeviation = 0.0, bgTime = bgTime)

        // Read, the 12th row would give a slope of -15 from the highest deviation
        assertThat(slopes.fromMaxDeviation).isWithin(1e-9).of(0.0)
        assertThat(slopes.fromMinDeviation).isWithin(1e-9).of(0.0)
    }

    @Test
    fun `the deviation slopes have their default values when the hour-ago row is the last one`() {
        val bgTime = T.hours(10).msecs()
        val table = tableOf(autosensRow(bgTime - T.mins(60).msecs(), 0.0))

        assertThat(runner().deviationSlopes(table, hourAgoIndex = 0, avgDeviation = 1.0, bgTime = bgTime))
            .isEqualTo(PrepareGraphDataRunner.DeviationSlopes())
    }

    @Test
    fun `missing or stale chain data returns failure`() = runTest {
        whenever(workflowChainData.prepareFor(any(), any())).thenReturn(null)

        assertIs<WorkOutcome.Failure>(run())
    }

    @Test
    fun `full run traverses all phases and emits progress`() = runTest {
        stubSuspendCalls()
        whenever(workflowChainData.prepareFor(any(), any())).thenReturn(buildData(bgDataReload = false, emitFinalProgress = true))

        val result = run()

        assertIs<WorkOutcome.Success>(result)
        verify(signals).emitProgress(eq(ProgressData.DRAW_BG), any())
        verify(signals).emitProgress(eq(ProgressData.DRAW_IOB), any())
        verify(signals).emitProgress(eq(ProgressData.DRAW_FINAL), any())
    }

    /**
     * #5662: the loop runs only after a prepare phase that succeeded, and it needs nothing the graph steps
     * write. An error in a graph step must cost the graph, not the loop run for this glucose reading.
     */
    @Test
    fun `an error in a graph step does not fail the phase`() = runTest {
        stubSuspendCalls()
        val error = IllegalStateException("broken readings")
        whenever(persistenceLayer.getBgReadingsDataFromTimeToTime(any(), any(), any())).thenThrow(error)
        whenever(workflowChainData.prepareFor(any(), any())).thenReturn(buildData(bgDataReload = false, emitFinalProgress = true))

        val result = run()

        assertIs<WorkOutcome.Success>(result)
        // The steps after it still ran
        verify(cache).updateIobGraph(any())
        verify(signals).emitProgress(eq(ProgressData.DRAW_FINAL), any())
        verify(fabricPrivacy).logException(error)
    }

    @Test
    fun `an error in the IOB graph step does not fail the phase`() = runTest {
        stubSuspendCalls()
        val error = IllegalStateException("broken prediction")
        whenever(dataIobCob.calculateIobArrayForSMB(any(), any(), any(), any())).thenThrow(error)
        whenever(workflowChainData.prepareFor(any(), any())).thenReturn(buildData(bgDataReload = false, emitFinalProgress = true))

        val result = run()

        assertIs<WorkOutcome.Success>(result)
        verify(signals).emitProgress(eq(ProgressData.DRAW_FINAL), any())
        verify(fabricPrivacy).logException(error)
    }

    /** The loop needs the IOB and COB pass, so an error there must still fail the phase, and the loop must not run. */
    @Test
    fun `an error in the IOB and COB pass still fails the phase`() = runTest {
        stubSuspendCalls()
        val error = IllegalStateException("broken IOB")
        whenever(profileFunction.isProfileValid(any())).thenThrow(error)
        whenever(workflowChainData.prepareFor(any(), any())).thenReturn(buildData(bgDataReload = false, emitFinalProgress = true))

        val thrown = runCatching { run() }.exceptionOrNull()

        assertThat(thrown).isSameInstanceAs(error)
        // Reported by the executor, which turns the throw into a failed phase
        verify(fabricPrivacy, never()).logException(any())
    }

    /**
     * The prepare pass runs before the one that knows the horizon, so it has to leave the horizon
     * alone. When it wrote `endTime = toTime` instead, the future activity stopped at the next full
     * hour while the axis went on to the newest prediction.
     *
     * `updateTimeRange` writes through to the flow on purpose: the pass reads the range back when it
     * builds the IOB and activity series, so a collapsed end has to be able to reach that read, or
     * this test would pass with the bug in place.
     */
    @Test
    fun `the prepare pass keeps the horizon and the future activity reaches it`() = runTest {
        stubSuspendCalls()
        val toTime = now + T.mins(30).msecs()
        val horizon = toTime + T.hours(4).msecs()
        whenever(overviewData.toTime).thenReturn(toTime)
        // As the post phase of the previous run left it.
        val timeRange = MutableStateFlow<TimeRange?>(TimeRange(fromTime = toTime - T.hours(24).msecs(), toTime = toTime, endTime = horizon))
        whenever(cache.timeRangeFlow).thenReturn(timeRange)
        whenever(cache.updateTimeRange(any())).then { timeRange.value = it.arguments[0] as TimeRange? }
        whenever(profileFunction.getProfile(any<Long>())).thenReturn(effectiveProfile)
        whenever(dataIobCob.calculateFromTreatmentsAndTemps(any(), any())).thenAnswer { IobTotal(it.arguments[0] as Long, activity = 0.01) }
        whenever(dataIobCob.calculateAbsoluteIobFromBaseBasals(any())).thenAnswer { IobTotal(it.arguments[0] as Long) }
        whenever(workflowChainData.prepareFor(anyOrNull(), any())).thenReturn(buildData(bgDataReload = false, emitFinalProgress = false))

        run()

        assertThat(timeRange.value?.endTime).isEqualTo(horizon)
        val activity = argumentCaptor<ActivityGraphData>()
        verify(cache).updateActivityGraph(activity.capture())
        assertThat(activity.lastValue.activityPrediction.last().timestamp).isGreaterThan(toTime)
        assertThat(activity.lastValue.activityPrediction.last().timestamp).isAtMost(horizon)
    }

    /**
     * Runs the prepare pass with a window that ends 30 minutes after now and a horizon 4 hours after that. The
     * insulin activity is 0.01 at every time, and there is no autosens data.
     *
     * @return the horizon
     */
    private suspend fun runToTheHorizon(loopResults: List<PersistenceLayer.LoopSensitivity>): Long {
        stubSuspendCalls()
        whenever(persistenceLayer.getLoopSensitivities(any(), any())).thenReturn(loopResults)
        val toTime = now + T.mins(30).msecs()
        val horizon = toTime + T.hours(4).msecs()
        whenever(overviewData.toTime).thenReturn(toTime)
        whenever(cache.timeRangeFlow).thenReturn(MutableStateFlow<TimeRange?>(TimeRange(fromTime = toTime - T.hours(24).msecs(), toTime = toTime, endTime = horizon)))
        whenever(profileFunction.getProfile(any<Long>())).thenReturn(effectiveProfile)
        whenever(dataIobCob.calculateFromTreatmentsAndTemps(any(), any())).thenAnswer { IobTotal(it.arguments[0] as Long, activity = 0.01) }
        whenever(dataIobCob.calculateAbsoluteIobFromBaseBasals(any())).thenAnswer { IobTotal(it.arguments[0] as Long) }
        whenever(workflowChainData.prepareFor(anyOrNull(), any())).thenReturn(buildData(bgDataReload = false, emitFinalProgress = false))
        run()
        return horizon
    }

    private fun capturedBgi(): BgiGraphData {
        val bgi = argumentCaptor<BgiGraphData>()
        verify(cache).updateBgiGraph(bgi.capture())
        return bgi.lastValue
    }

    /** #5304: the graph built the future BGI only where autosens data exists, and a future time never has any. */
    @Test
    fun `the future BGI reaches the horizon with the profile ISF`() = runTest {
        val horizon = runToTheHorizon(loopResults = emptyList())

        val future = capturedBgi().bgiPrediction
        assertThat(future.first().timestamp).isGreaterThan(now)
        assertThat(future.last().timestamp).isGreaterThan(horizon - T.mins(5).msecs())
        for (point in future) {
            val profileIsf = effectiveProfile.getIsfMgdlTimeFromMidnight(MidnightTime.secondsFromMidnight(point.timestamp, SystemTimeZone.current()))
            assertThat(point.value).isWithin(1e-9).of(0.01 * profileIsf * 5.0)
        }
    }

    /** With dynamic ISF the past BGI uses the average of the stored loop results, so the future part uses it too. */
    @Test
    fun `the future BGI uses the ISF for carbs of now`() = runTest {
        val loopResults = listOf(
            PersistenceLayer.LoopSensitivity(now - T.mins(10).msecs(), 80.0),
            PersistenceLayer.LoopSensitivity(now - T.mins(5).msecs(), 120.0)
        )

        runToTheHorizon(loopResults)

        val future = capturedBgi().bgiPrediction
        assertThat(future).isNotEmpty()
        // The average of 80 and 120 mg/dL.
        for (point in future) assertThat(point.value).isWithin(1e-9).of(0.01 * 100.0 * 5.0)
    }

    /**
     * #5614: the first run after the clock passed the window of the run before drew with that old window, so the
     * newest reading was missing from the graph until the next one. The post pass, which moved the window on, runs
     * only after the readings are picked.
     */
    @Test
    fun `a live run moves the window on before it picks the readings`() = runTest {
        stubSuspendCalls()
        val reading = now - T.mins(1).msecs()
        // The window of a run more than an hour ago, as its post pass left it
        val oldToTime = now - T.mins(30).msecs()
        val window = Window(toTime = oldToTime, fromTime = oldToTime - T.hours(24).msecs(), endTime = oldToTime)
        val gv = GV(timestamp = reading, value = 150.0, raw = null, noise = null, trendArrow = TrendArrow.FLAT, sourceSensor = SourceSensor.UNKNOWN)
        whenever(persistenceLayer.getBgReadingsDataFromTimeToTime(any(), any(), any())).thenReturn(listOf(gv))
        whenever(dataAds.getBucketedDataTableCopy()).thenReturn(mutableListOf(InMemoryGlucoseValue(timestamp = reading, value = 150.0)))
        whenever(workflowChainData.prepareFor(any(), any())).thenReturn(buildData(bgDataReload = false, emitFinalProgress = false, liveWindow = true, window = window))

        run()

        assertThat(window.toTime).isEqualTo(liveGraphWindowEnd(Instant.fromEpochMilliseconds(now), SystemTimeZone.current()))
        val readings = argumentCaptor<List<BgDataPoint>>()
        verify(cache).updateBgReadings(readings.capture())
        assertThat(readings.lastValue.map { it.timestamp }).containsExactly(reading)
        val bucketed = argumentCaptor<List<BgDataPoint>>()
        verify(cache).updateBucketedData(bucketed.capture())
        assertThat(bucketed.lastValue.map { it.timestamp }).containsExactly(reading)
    }

    /** The history browser sets its own window, a day in the past: a run must leave it there. */
    @Test
    fun `a history run keeps its own window`() = runTest {
        stubSuspendCalls()
        val dayBefore = now - T.days(1).msecs()
        val window = Window(toTime = dayBefore, fromTime = dayBefore - T.hours(24).msecs(), endTime = dayBefore)
        whenever(workflowChainData.prepareFor(any(), any())).thenReturn(buildData(bgDataReload = false, emitFinalProgress = true, liveWindow = false, window = window))

        run()

        assertThat(window.toTime).isEqualTo(dayBefore)
        assertThat(window.fromTime).isEqualTo(dayBefore - T.hours(24).msecs())
        assertThat(window.endTime).isEqualTo(dayBefore)
    }

    @Test
    fun `bg data reload phase loads, smooths and signals bucketed data`() = runTest {
        stubSuspendCalls()
        val gv = mock<GV>()
        whenever(gv.timestamp).thenReturn(-60_000L)
        whenever(gv.utcOffset).thenReturn(19_800_000L)
        whenever(persistenceLayer.getBgReadingsDataFromTimeToTime(any(), any(), any())).thenReturn(listOf(gv))
        whenever(workflowChainData.prepareFor(any(), any())).thenReturn(buildData(bgDataReload = true, emitFinalProgress = false))

        val result = run()

        assertIs<WorkOutcome.Success>(result)
        verify(mockedRxBus).send(any<EventBucketedDataCreated>())
        // The cached IOB is kept for a new BG, only old entries are dropped
        verify(dataIobCob).bgDataReloaded()
        verify(dataIobCob, never()).clearCache()
        val readings = argumentCaptor<List<BgDataPoint>>()
        verify(cache).updateBgReadings(readings.capture())
        assertThat(readings.lastValue.single().utcOffset).isEqualTo(gv.utcOffset)
        // Terminal-only progress not emitted when emitFinalProgress = false
        verify(signals, never()).emitProgress(eq(ProgressData.DRAW_FINAL), any())
    }
}
