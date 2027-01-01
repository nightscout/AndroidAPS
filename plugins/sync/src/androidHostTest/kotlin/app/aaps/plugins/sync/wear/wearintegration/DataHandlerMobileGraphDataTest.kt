package app.aaps.plugins.sync.wear.wearintegration

import app.aaps.core.data.iob.InMemoryGlucoseValue
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.aps.AutosensDataStore
import app.aaps.core.interfaces.aps.Loop
import app.aaps.core.interfaces.automation.Automation
import app.aaps.core.interfaces.bolus.BatchExecutor
import app.aaps.core.interfaces.bolus.MasterActionExecutor
import app.aaps.core.interfaces.bolus.WizardExecutor
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.maintenance.ImportExportPrefs
import app.aaps.core.interfaces.nsclient.ProcessedDeviceStatusData
import app.aaps.core.interfaces.pump.PumpStatusProvider
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.receivers.ReceiverStatusStore
import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.interfaces.ui.UiInteraction
import app.aaps.core.interfaces.utils.TrendCalculator
import app.aaps.core.keys.UnitDoubleKey
import app.aaps.core.objects.runningMode.RunningModeGuard
import app.aaps.core.objects.wizard.QuickWizard
import app.aaps.shared.tests.TestBaseWithProfile
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/**
 * [DataHandlerMobile.buildGraphData]: the watch gets only the BG history it can draw (issue #5241).
 *
 * The bucketed table holds 24 h plus the longest DIA; every watch surface draws at most 6 h. The whole
 * table went out on every resend, about one per BG, so the cut is what this locks in.
 *
 * A graph point has only what the watch draws. The BG text that the watch prints is in the single BG of
 * [DataHandlerMobile.getSingleBG]. The last tests lock in that this text comes from the known unit, mg/dL
 * (issue #5911).
 */
class DataHandlerMobileGraphDataTest : TestBaseWithProfile() {

    @Mock private lateinit var loop: Loop
    @Mock private lateinit var processedDeviceStatusData: ProcessedDeviceStatusData
    @Mock private lateinit var receiverStatusStore: ReceiverStatusStore
    @Mock private lateinit var quickWizard: QuickWizard
    @Mock private lateinit var trendCalculator: TrendCalculator
    @Mock private lateinit var commandQueue: CommandQueue
    @Mock private lateinit var uiInteraction: UiInteraction
    @Mock private lateinit var persistenceLayer: PersistenceLayer
    @Mock private lateinit var importExportPrefs: ImportExportPrefs
    @Mock private lateinit var pumpStatusProvider: PumpStatusProvider
    @Mock private lateinit var runningModeGuard: RunningModeGuard
    @Mock private lateinit var masterActionExecutor: MasterActionExecutor
    @Mock private lateinit var batchExecutor: BatchExecutor
    @Mock private lateinit var wizardExecutor: WizardExecutor
    @Mock private lateinit var automation: Automation
    private lateinit var sut: DataHandlerMobile
    private val ads = mock<AutosensDataStore>()

    @BeforeEach fun prepare() {
        sut = DataHandlerMobile(
            context, rxBus, aapsLogger, rh, preferences, config,
            iobCobCalculator, processedTbrEbData, smbGlucoseStatusProvider, profileFunction, profileUtil,
            loop, processedDeviceStatusData, receiverStatusStore, quickWizard, trendCalculator, dateUtil,
            constraintsChecker, activePlugin, commandQueue, fabricPrivacy, uiInteraction,
            persistenceLayer, importExportPrefs, decimalFormatter, pumpStatusProvider,
            ch, runningModeGuard, masterActionExecutor, batchExecutor, wizardExecutor,
            automation = automation, scenes = mock(), sceneActions = mock(), sceneCardSource = mock(), activeSceneSync = mock(),
            sceneChainResolver = mock(), sensitivityOverview = mock(), eatReminder = mock(), clientControlDispatcher = mock(),
            insulinNowProvider = mock(), overviewDataCache = mock(), smbSwitch = mock(), profileRepository = mock()
        )
        whenever(iobCobCalculator.ads).thenReturn(ads)
        whenever(profileFunction.getUnits()).thenReturn(GlucoseUnit.MGDL)
    }

    /** One bucket per 5 min from now back [hours] hours, newest first like the real table. */
    private fun bucketedTable(hours: Long): MutableList<InMemoryGlucoseValue> {
        val now = dateUtil.now()
        val step = T.mins(5).msecs()
        return (0 until T.hours(hours).msecs() / step).map { i ->
            InMemoryGlucoseValue(timestamp = now - i * step, value = 100.0 + i)
        }.toMutableList()
    }

    // The table is built BEFORE the stubbing line: bucketedTable() reads the dateUtil spy, and a spy
    // call inside whenever(...).thenReturn(...) is an "unfinished stubbing" to Mockito.
    @Test fun `graph data holds only the last 6 h of a 34 h table`() = runTest {
        val table = bucketedTable(hours = 34)
        whenever(ads.getBucketedDataTableCopy()).thenReturn(table)

        val graph = sut.buildGraphData()!!

        val oldest = dateUtil.now() - T.hours(6).msecs()
        assertThat(graph.entries).isNotEmpty()
        assertThat(graph.entries.all { it.timeStamp >= oldest }).isTrue()
        // 6 h of 5 min buckets, give or take the bucket on the boundary
        assertThat(graph.entries.size).isAtMost(6 * 12 + 1)
        assertThat(graph.entries.size).isAtLeast(6 * 12 - 1)
    }

    @Test fun `a table shorter than 6 h goes out whole`() = runTest {
        val table = bucketedTable(hours = 2)
        whenever(ads.getBucketedDataTableCopy()).thenReturn(table)

        val graph = sut.buildGraphData()!!

        assertThat(graph.entries.size).isEqualTo(2 * 12)
    }

    @Test fun `no bucketed table means no graph message`() = runTest {
        whenever(ads.getBucketedDataTableCopy()).thenReturn(null)

        assertThat(sut.buildGraphData()).isNull()
    }

    /** Low line 70 and high line 180 mg/dL, as the overview of the phone has them. */
    private fun stubLines() {
        whenever(preferences.get(UnitDoubleKey.OverviewLowMark)).thenReturn(70.0)
        whenever(preferences.get(UnitDoubleKey.OverviewHighMark)).thenReturn(180.0)
    }

    /** The graph for readings of [values] mg/dL, 5 min apart, newest first, the newest at [now]. */
    private suspend fun graphOf(vararg values: Double, now: Long = dateUtil.now()): EventData.GraphData {
        val table = values.mapIndexed { i, value -> InMemoryGlucoseValue(timestamp = now - i * T.mins(5).msecs(), value = value) }.toMutableList()
        whenever(ads.getBucketedDataTableCopy()).thenReturn(table)
        return sut.buildGraphData()!!
    }

    // The watch draws a point from these five values. The level gives the colour.
    @Test fun `a graph point has the time, the value, its level and the two lines`() = runTest {
        stubLines()
        val now = dateUtil.now()

        val (high, inRange, low) = graphOf(200.0, 100.0, 60.0, now = now).entries

        assertThat(high.timeStamp).isEqualTo(now)
        assertThat(high.sgv).isEqualTo(200.0)
        assertThat(high.sgvLevel).isEqualTo(1L)
        assertThat(high.high).isEqualTo(180.0)
        assertThat(high.low).isEqualTo(70.0)
        assertThat(inRange.timeStamp).isEqualTo(now - T.mins(5).msecs())
        assertThat(inRange.sgvLevel).isEqualTo(0L)
        assertThat(low.sgv).isEqualTo(60.0)
        assertThat(low.sgvLevel).isEqualTo(-1L)
    }

    // The watch reads the texts and the delta numbers from the single BG only. On each of the 72 points they were
    // two thirds of the message. A value at its default is not in the JSON.
    @Test fun `a graph point has no texts and the message does not carry them`() = runTest {
        stubLines()

        val graph = graphOf(200.0, 100.0)

        val unset = EventData.SingleBg(dataset = 0, timeStamp = 0, sgv = 0.0, high = 0.0, low = 0.0)
        graph.entries.forEach { point ->
            assertThat(point.sgvString).isEqualTo(unset.sgvString)
            assertThat(point.glucoseUnits).isEqualTo(unset.glucoseUnits)
            assertThat(point.slopeArrow).isEqualTo(unset.slopeArrow)
            assertThat(point.delta).isEqualTo(unset.delta)
            assertThat(point.deltaDetailed).isEqualTo(unset.deltaDetailed)
            assertThat(point.avgDelta).isEqualTo(unset.avgDelta)
            assertThat(point.avgDeltaDetailed).isEqualTo(unset.avgDeltaDetailed)
            assertThat(point.deltaMgdl).isNull()
            assertThat(point.avgDeltaMgdl).isNull()
        }
        val json = graph.serialize()
        listOf("sgvString", "glucoseUnits", "slopeArrow", "delta", "avgDelta", "deltaMgdl").forEach { assertThat(json).doesNotContain(it) }
    }

    // What the watch gets: the message goes out as JSON and the watch reads it with EventData.deserialize.
    @Test fun `the watch reads back each drawn value of a graph point`() = runTest {
        stubLines()
        val sent = graphOf(200.0, 100.0, 60.0)

        val read = EventData.deserialize(sent.serialize()) as EventData.GraphData

        assertThat(read.entries).hasSize(3)
        sent.entries.zip(read.entries).forEach { (out, back) ->
            assertThat(back.timeStamp).isEqualTo(out.timeStamp)
            assertThat(back.sgv).isEqualTo(out.sgv)
            assertThat(back.sgvLevel).isEqualTo(out.sgvLevel)
            assertThat(back.high).isEqualTo(out.high)
            assertThat(back.low).isEqualTo(out.low)
        }
    }

    // With the texts a point was about 270 bytes in the message (measured in a phone log). Without them the 72
    // points of this test are 5551 bytes, 77 for each point. The limit is well above the new size and well below
    // the old one, so texts that come back on the points fail the test.
    @Test fun `a graph of 6 h is less than 130 bytes for each point`() = runTest {
        stubLines()
        val table = bucketedTable(hours = 6)
        whenever(ads.getBucketedDataTableCopy()).thenReturn(table)

        val graph = sut.buildGraphData()!!

        assertThat(graph.serialize().toByteArray().size).isLessThan(graph.entries.size * 130)
    }

    /** The single BG the watch gets for a reading that the calibration moved from [sensor] to [calibrated], both in mg/dL. */
    private fun entryOf(sensor: Double, calibrated: Double): EventData.SingleBg =
        sut.getSingleBG(InMemoryGlucoseValue(timestamp = dateUtil.now(), value = sensor, calibrated = calibrated))

    // Issue #5911: the BG text was made with a function that takes a value below 36 as mmol/L. A calibrated
    // reading can be below 36 mg/dL, and the watch then showed 30 mg/dL as 540.
    @Test fun `a calibrated reading of 30 mg per dl goes to the watch as 30`() = runTest {
        val entry = entryOf(sensor = 45.0, calibrated = 30.0)

        assertThat(entry.sgvString).isEqualTo("30")
        assertThat(entry.sgv).isEqualTo(30.0)
        assertThat(entry.glucoseUnits).isEqualTo(GlucoseUnit.MGDL.asText)
    }

    @Test fun `a calibrated reading of 30 mg per dl goes to the watch as 1_7 when the app shows mmol per l`() = runTest {
        whenever(profileFunction.getUnits()).thenReturn(GlucoseUnit.MMOL)

        val entry = entryOf(sensor = 45.0, calibrated = 30.0)

        assertThat(entry.sgvString.replace(",", ".")).isEqualTo("1.7")
        assertThat(entry.glucoseUnits).isEqualTo(GlucoseUnit.MMOL.asText)
    }

    @Test fun `a reading in the usual range has the same text as before`() = runTest {
        assertThat(entryOf(sensor = 180.0, calibrated = 180.0).sgvString).isEqualTo("180")

        whenever(profileFunction.getUnits()).thenReturn(GlucoseUnit.MMOL)

        assertThat(entryOf(sensor = 180.0, calibrated = 180.0).sgvString.replace(",", ".")).isEqualTo("10.0")
    }
}
