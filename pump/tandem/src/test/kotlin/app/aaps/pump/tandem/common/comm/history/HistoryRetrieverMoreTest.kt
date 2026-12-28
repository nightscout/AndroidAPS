package app.aaps.pump.tandem.common.comm.history

import android.content.Context
import androidx.arch.core.executor.ArchTaskExecutor
import androidx.arch.core.executor.TaskExecutor
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.ui.UiInteraction
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.tandem.common.comm.TandemPumpCommunicationManager
import app.aaps.pump.tandem.common.comm.ui.TandemUICommunication
import app.aaps.pump.tandem.common.data.history.HistoryRange
import app.aaps.pump.tandem.common.data.history.HistorySummaryDto
import app.aaps.pump.tandem.common.database.data.DbDataHandler
import app.aaps.pump.tandem.common.driver.TandemPumpStatus
import app.aaps.pump.tandem.common.driver.connector.TandemPumpConnector
import app.aaps.pump.tandem.common.keys.TandemStringNonPreferenceKey
import app.aaps.pump.tandem.common.util.TandemPumpUtil
import app.aaps.shared.tests.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import com.google.gson.Gson
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.helpers.Dates
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.HistoryLogRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.HistoryLogStatusRequest
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HistoryLogStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusCompletedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.HistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.HistoryLogStreamResponse
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.Mockito.mockingDetails
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.junit.jupiter.MockitoSettings
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.mockito.quality.Strictness

/**
 * More tests for [HistoryRetriever], for the parts that `HistoryRetrieverTest` does not reach: the whole download
 * loop, the stream answers, the history limit and the post processing of new history.
 *
 * [TandemPumpUtil.sleepSeconds] is a mock. The test uses each call of it as one step of the pump: it gives the next
 * answer to the [TandemUICommunication] that the download made. The real answers of pumpX2 are used.
 */
@ExtendWith(MockitoExtension::class)
@MockitoSettings(strictness = Strictness.LENIENT)
class HistoryRetrieverMoreTest {

    @Mock lateinit var rxBus: RxBus
    @Mock lateinit var tandemPumpUtil: TandemPumpUtil
    @Mock lateinit var preferences: Preferences
    @Mock lateinit var dbDataHandler: DbDataHandler
    @Mock lateinit var context: Context
    @Mock lateinit var tandemPumpConnector: TandemPumpConnector
    @Mock lateinit var communicationManager: TandemPumpCommunicationManager
    @Mock lateinit var uiInteraction: UiInteraction
    @Mock lateinit var notificationManager: NotificationManager
    @Mock lateinit var historyPostProcessor: HistoryPostProcessor
    @Mock lateinit var communication: TandemUICommunication

    private val aapsLogger = AAPSLoggerTest()
    private val gson = Gson()
    private lateinit var pumpStatus: TandemPumpStatus
    private lateinit var sut: HistoryRetriever

    /** The answers of the pump, one for each call of sleepSeconds. */
    private val pumpAnswers = ArrayDeque<Message>()
    private var summaryStore = ""

    @BeforeEach
    fun setUp() {
        ArchTaskExecutor.getInstance().setDelegate(object : TaskExecutor() {
            override fun executeOnDiskIO(runnable: Runnable) = runnable.run()
            override fun postToMainThread(runnable: Runnable) = runnable.run()
            override fun isMainThread(): Boolean = true
        })

        pumpStatus = TandemPumpStatus(rxBus, preferences, aapsLogger)
        pumpStatus.serialNumber = 1234567L

        pumpAnswers.clear()
        summaryStore = ""
        whenever(tandemPumpUtil.gsonRegular).thenReturn(gson)
        whenever(preferences.get(TandemStringNonPreferenceKey.HistorySummaryData)).thenAnswer { summaryStore }
        doAnswer { summaryStore = it.getArgument(1); null }
            .whenever(preferences).put(eq(TandemStringNonPreferenceKey.HistorySummaryData), any<String>())

        whenever(tandemPumpConnector.getCommunicationManager()).thenReturn(communicationManager)
        whenever(communicationManager.isPumpFullyConnected()).thenReturn(true)

        sut = HistoryRetriever(
            pumpStatus = pumpStatus,
            tandemPumpConnector = tandemPumpConnector,
            aapsLogger = aapsLogger,
            pumpUtil = tandemPumpUtil,
            preferences = preferences,
            rxBus = rxBus,
            context = context,
            dbDataHandler = dbDataHandler,
            uiInteraction = uiInteraction,
            notificationManager = notificationManager,
            historyPostProcessor = historyPostProcessor
        )

        // Each sleep of the download loop is one step of the pump
        doAnswer {
            pumpAnswers.removeFirstOrNull()?.let { sut.communication.onReceiveMessage(it) }
            null
        }.whenever(tandemPumpUtil).sleepSeconds(any())
    }

    @AfterEach
    fun tearDown() {
        ArchTaskExecutor.getInstance().setDelegate(null)
    }

    /** Pump time in seconds since 1 January 2008, [minutesAgo] before now. */
    private fun pumpTime(minutesAgo: Long): Long =
        System.currentTimeMillis() / 1000 - Dates.JANUARY_1_2008_UNIX_EPOCH - minutesAgo * 60

    private fun bolusLogs(sequences: LongRange, minutesAgo: Long): List<HistoryLog> =
        sequences.map { BolusCompletedHistoryLog(pumpTime(minutesAgo), it, 3, it.toInt(), 0f, 1f, 1f) }

    private fun stream(logs: List<HistoryLog>) = HistoryLogStreamResponse(logs.size, 1, logs.map { it.cargo })

    private fun setPrivateField(name: String, value: Any?) {
        val field = HistoryRetriever::class.java.getDeclaredField(name)
        field.isAccessible = true
        field.set(sut, value)
    }

    private fun savedSummary(): HistorySummaryDto = gson.fromJson(summaryStore, HistorySummaryDto::class.java)

    private fun sentRequests(): List<Message> =
        mockingDetails(communicationManager).invocations
            .filter { it.method.name == "sendCommandWithListener" }
            .map { it.arguments[0] as Message }

    // Whole download

    @Test
    fun `a first download reads the newest records, stores them and post processes them`() {
        val logs = bolusLogs(0L..4L, minutesAgo = 30)
        pumpAnswers.add(HistoryLogStatusResponse(5, 0, 4))
        pumpAnswers.add(stream(logs))

        val result = sut.downloadHistory()

        assertThat(result).isTrue()
        val requests = sentRequests()
        assertThat(requests[0]).isInstanceOf(HistoryLogStatusRequest::class.java)
        val logRequest = requests[1] as HistoryLogRequest
        // The pump sends the records that END at the number asked for (seen on a real Mobi, 2026-12-21)
        assertThat(logRequest.startLog).isEqualTo(4L)
        assertThat(logRequest.numberOfLogs).isEqualTo(5)

        val stored = argumentCaptor<MutableCollection<HistoryLog>>()
        verify(dbDataHandler).addHistoryLogs(stored.capture(), eq(true))
        assertThat(stored.firstValue.map { it.sequenceNum }).containsExactly(0L, 1L, 2L, 3L, 4L)

        val processed = argumentCaptor<MutableCollection<HistoryLog>>()
        runBlocking { verify(historyPostProcessor).postProcessHistory(processed.capture()) }
        assertThat(processed.firstValue.map { it.sequenceNum }).containsExactly(0L, 1L, 2L, 3L, 4L)

        assertThat(pumpStatus.semaphoreHistory).isTrue()
        assertThat(savedSummary().lastRecord).isEqualTo(4L)
        assertThat(savedSummary().activeProcessing).isEmpty()
        // The listener is taken away from the communication manager at the end
        verify(communicationManager).communicationListener = null
        verify(tandemPumpUtil).historyProgress = null
    }

    @Test
    fun `a download with no new records and no missed ranges reads no records`() {
        summaryStore = gson.toJson(HistorySummaryDto(1234567, 0, 0, 100))
        pumpAnswers.add(HistoryLogStatusResponse(101, 0, 100))

        val result = sut.downloadHistory()

        assertThat(result).isTrue()
        assertThat(sentRequests().filterIsInstance<HistoryLogRequest>()).isEmpty()
        runBlocking { verify(historyPostProcessor, never()).postProcessHistory(any()) }
        assertThat(pumpStatus.semaphoreHistory).isFalse()
    }

    @Test
    fun `records older than the history limit end the download and clear the missed ranges`() {
        // downloadHistory sets the limit with android.icu.util.GregorianCalendar, which does not work in a JVM test.
        // So this test calls the steps of the download one by one and sets the limit (44 days ago) itself.
        sut.communication = communication
        setPrivateField("historySummaryDto", HistorySummaryDto(1234567, 0, 0, 100, arrayListOf(HistoryRange(0, 50))))
        setPrivateField("maxDateTimeInSec", pumpTime(minutesAgo = 44L * 24 * 60).toInt())
        sut.receivedStatus(HistoryLogStatusResponse(106, 0, 105))
        val newLogs = bolusLogs(101L..105L, minutesAgo = 10)
        val oldLogs = bolusLogs(0L..50L, minutesAgo = 60L * 24 * 60)

        sut.receivedLogStreamResponse(stream(newLogs))
        sut.receivedLogStreamResponse(stream(oldLogs))

        // The old records are not stored
        val stored = argumentCaptor<MutableCollection<HistoryLog>>()
        verify(dbDataHandler, times(2)).addHistoryLogs(stored.capture(), eq(true))
        assertThat(stored.firstValue).hasSize(5)
        assertThat(stored.secondValue).isEmpty()

        // Only the new history is post processed
        val processed = argumentCaptor<MutableCollection<HistoryLog>>()
        runBlocking { verify(historyPostProcessor).postProcessHistory(processed.capture()) }
        assertThat(processed.firstValue.map { it.sequenceNum }).containsExactly(101L, 102L, 103L, 104L, 105L)

        val summary = savedSummary()
        assertThat(summary.lastRecord).isEqualTo(105L)
        assertThat(summary.modifiedStartRecord).isEqualTo(0L)
        assertThat(summary.missedRanges).isEmpty()
        assertThat(summary.activeProcessing).isEmpty()
    }

    // Stream answers

    @Test
    fun `records that come in two stream answers are joined into one chunk`() {
        sut.communication = communication
        sut.receivedStatus(HistoryLogStatusResponse(5, 0, 4))
        val logs = bolusLogs(0L..4L, minutesAgo = 30)

        sut.receivedLogStreamResponse(stream(logs.subList(0, 2)))

        verify(dbDataHandler, never()).addHistoryLogs(any(), any())
        assertThat(sut.progressCurrentChunk).isEqualTo(2)
        verify(tandemPumpUtil).historyProgress = "(2/5)"

        sut.receivedLogStreamResponse(stream(logs.subList(2, 5)))

        val stored = argumentCaptor<MutableCollection<HistoryLog>>()
        verify(dbDataHandler).addHistoryLogs(stored.capture(), eq(true))
        assertThat(stored.firstValue).hasSize(5)
        assertThat(sut.progressPreviousChunksItems).isEqualTo(5)
        assertThat(sut.progressCurrentChunk).isEqualTo(0)
    }

    @Test
    fun `a silent download stores the records but does not show the progress`() {
        sut.communication = communication
        sut.silentDownload = true
        sut.receivedStatus(HistoryLogStatusResponse(5, 0, 4))
        val logs = bolusLogs(0L..4L, minutesAgo = 30)

        sut.receivedLogStreamResponse(stream(logs.subList(0, 2)))
        sut.receivedLogStreamResponse(stream(logs.subList(2, 5)))

        verify(tandemPumpUtil, never()).historyProgress = anyOrNull()
        verify(dbDataHandler).addHistoryLogs(any(), eq(true))
        runBlocking { verify(historyPostProcessor).postProcessHistory(any()) }
    }

    @Test
    fun `the first and the last record of a chunk complete it even with records missing`() {
        sut.communication = communication
        sut.receivedStatus(HistoryLogStatusResponse(5, 0, 4))
        val logs = bolusLogs(0L..4L, minutesAgo = 30)

        sut.receivedLogStreamResponse(stream(listOf(logs[0], logs[4])))

        // The chunk is stored and the missing records 1 to 3 are asked for again
        verify(dbDataHandler).addHistoryLogs(any(), eq(true))
        val requests = argumentCaptor<Message>()
        verify(communication, times(2)).sendCommand(requests.capture())
        val again = requests.secondValue as HistoryLogRequest
        // Asked from the newest missing record back: 3, 2, 1
        assertThat(again.startLog).isEqualTo(3L)
        assertThat(again.numberOfLogs).isEqualTo(3)
    }

    @Test
    fun `records outside the chunk do not count for it`() {
        // Before 2026-12-21 the driver asked from the oldest record of a chunk, and the pump sent the records that
        // end there. The map then had as many records as the chunk wanted, but the wrong ones, and the chunk was
        // taken as complete. Records that are not in the chunk are now dropped.
        sut.communication = communication
        sut.receivedStatus(HistoryLogStatusResponse(5, 0, 4))
        val logs = bolusLogs(0L..4L, minutesAgo = 30)
        val outside = bolusLogs(5L..7L, minutesAgo = 20)

        sut.receivedLogStreamResponse(stream(listOf(logs[1], logs[2]) + outside))

        verify(dbDataHandler, never()).addHistoryLogs(any(), any())
        assertThat(sut.progressCurrentChunk).isEqualTo(2)
    }

    @Test
    fun `new records that come on the second try are post processed`() {
        sut.communication = communication
        sut.receivedStatus(HistoryLogStatusResponse(5, 0, 4))
        val logs = bolusLogs(0L..4L, minutesAgo = 30)

        sut.receivedLogStreamResponse(stream(listOf(logs[0], logs[4])))
        sut.receivedLogStreamResponse(stream(logs.subList(1, 4)))

        val processed = argumentCaptor<MutableCollection<HistoryLog>>()
        runBlocking { verify(historyPostProcessor).postProcessHistory(processed.capture()) }
        assertThat(processed.firstValue.map { it.sequenceNum }).containsExactly(0L, 1L, 2L, 3L, 4L)
    }
}
