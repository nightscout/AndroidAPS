package app.aaps.pump.tandem.mobi.ui.data

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.resources.TextRefIdRegistry
import app.aaps.pump.common.PumpCommonStringIds
import app.aaps.pump.common.defs.PumpHistoryEntryGroup
import app.aaps.pump.common.defs.PumpTypeGroupConfig
import app.aaps.pump.common.driver.history.PumpHistoryPeriod
import app.aaps.pump.tandem.common.database.data.DbDataHandler
import app.aaps.pump.tandem.common.database.data.dto.TandemHistoryRecordDto
import app.aaps.pump.tandem.common.database.data.entity.TandemQualifyingEventEntity
import app.aaps.pump.tandem.common.driver.tandemUiDataStore
import app.aaps.pump.tandem.common.util.TandemPumpUtil
import app.aaps.pump.tandem.mobi.ui.TandemUiController
import app.aaps.shared.tests.AAPSLoggerTest
import com.google.gson.Gson
import com.jwoglom.pumpx2.pump.messages.response.historyLog.HistoryLog
import com.jwoglom.pumpx2.pump.messages.response.qualifyingEvent.QualifyingEvent
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import app.aaps.pump.common.R as Rpc

/**
 * The pump history and the qualifying events, with the real [TandemUiController] that loads them: each visit and each
 * choice of a filter shows what was loaded for it. They once showed the list of the visit before, because the same list
 * object was filled again and Compose saw no change.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class DataListScreensTest {

    @get:Rule
    val compose = createComposeRule()

    private val rh: ResourceHelper = mock()
    private val dbDataHandler: DbDataHandler = mock()
    private val tandemPumpUtil: TandemPumpUtil = mock()
    private val aapsLogger: AAPSLogger = AAPSLoggerTest()
    private val ds = tandemUiDataStore
    private lateinit var controller: TandemUiController
    private lateinit var context: Context

    private var shown by mutableStateOf(true)

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        TextRefIdRegistry.register("pumpCommon") { name -> PumpCommonStringIds.idOf(name) }
        whenever(rh.gs(any<Int>())).thenAnswer { context.getString(it.arguments[0] as Int) }
        PumpHistoryEntryGroup.filterByGroupConfig(PumpTypeGroupConfig.tMobi)
        PumpHistoryPeriod.doTranslation(rh)
        whenever(tandemPumpUtil.gson).thenReturn(Gson())
        // The data store is global.
        ds.dataHistory.value = mutableListOf()
        ds.dataHistoryLoaded.value = false
        ds.dataQE.value = mutableListOf()
        ds.dataQELoaded.value = false
        controller = TandemUiController(
            aapsLogger = aapsLogger, rxBus = mock(), tandemPumpStatus = mock(), tandemPumpUtil = tandemPumpUtil, preferences = mock(),
            uiInteraction = mock(), dbDataHandler = dbDataHandler, notificationManager = mock(), tandemPumpConnector = mock(), config = mock()
        )
    }

    private fun record(id: Long, name: String, group: PumpHistoryEntryGroup) =
        TandemHistoryRecordDto(sequenceId = id, pumpTime = 1_700_000_000_000L + id, name = name, group = group, historyLog = mock<HistoryLog>())

    private fun setContent(screen: @Composable () -> Unit) {
        compose.setContent { MaterialTheme { if (shown) screen() } }
    }

    private fun leaveAndComeBack() {
        shown = false
        compose.waitForIdle()
        shown = true
        compose.waitForIdle()
    }

    private fun awaitText(text: String) =
        compose.waitUntil(WAIT_MS) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    @Composable
    private fun HistoryScreen() =
        History(aapsLogger = aapsLogger, refreshDatabase = controller::refreshDatabase, refreshMainAppData = {}, resourceHelper = rh)

    @Test
    fun `the second visit of the history shows a record that came in between`() {
        val start = record(1, "PumpingResumed", PumpHistoryEntryGroup.Basal)
        whenever(dbDataHandler.getHistoryRecords(any())).thenReturn(listOf(start))
        setContent { HistoryScreen() }
        awaitText("PumpingResumed")

        whenever(dbDataHandler.getHistoryRecords(any())).thenReturn(listOf(record(2, "BolusCompleted", PumpHistoryEntryGroup.Bolus), start))
        leaveAndComeBack()

        awaitText("BolusCompleted")
        compose.onAllNodesWithText("PumpingResumed").assertCountEquals(1)
    }

    @Test
    fun `the choice of a group shows the records of that group`() {
        val start = record(1, "PumpingResumed", PumpHistoryEntryGroup.Basal)
        val bolus = record(2, "BolusCompleted", PumpHistoryEntryGroup.Bolus)
        whenever(dbDataHandler.getHistoryRecords(any())).thenReturn(listOf(bolus, start))
        setContent { HistoryScreen() }
        awaitText("PumpingResumed")

        whenever(dbDataHandler.getHistoryRecords(any())).thenReturn(listOf(bolus))
        compose.onNodeWithText(context.getString(Rpc.string.history_group_all_no_unknowns)).performClick()
        awaitText(context.getString(Rpc.string.history_group_bolus))
        compose.onNodeWithText(context.getString(Rpc.string.history_group_bolus)).performClick()

        compose.waitUntil(WAIT_MS) { compose.onAllNodesWithText("PumpingResumed").fetchSemanticsNodes().isEmpty() }
        awaitText("BolusCompleted")
    }

    @Test
    fun `the second visit of the qualifying events shows an event that came in between`() {
        val first = TandemQualifyingEventEntity(pumpSerial = 1, dateTime = 1_700_000_000_000L, name = QualifyingEvent.BATTERY.name)
        whenever(dbDataHandler.getCurrentQEItemsBlocking()).thenReturn(listOf(first))
        setContent { QualifyingEvents(aapsLogger = aapsLogger, refreshDatabase = controller::refreshDatabase, refreshMainAppData = {}) }
        awaitText(QualifyingEvent.BATTERY.name)

        whenever(dbDataHandler.getCurrentQEItemsBlocking())
            .thenReturn(listOf(TandemQualifyingEventEntity(pumpSerial = 1, dateTime = 1_700_000_001_000L, name = QualifyingEvent.ALARM.name), first))
        leaveAndComeBack()

        awaitText(QualifyingEvent.ALARM.name)
    }

    private companion object {

        const val WAIT_MS = 5_000L
    }
}
