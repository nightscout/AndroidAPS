package app.aaps.pump.tandem.mobi.ui

import androidx.arch.core.executor.ArchTaskExecutor
import androidx.arch.core.executor.TaskExecutor
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.ui.UiInteraction
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.common.defs.PumpHistoryEntryGroup
import app.aaps.pump.tandem.common.comm.TandemPumpCommunicationManager
import app.aaps.pump.tandem.common.data.defs.RefreshData
import app.aaps.pump.tandem.common.database.data.DbDataHandler
import app.aaps.pump.tandem.common.database.data.defs.DatabaseQueryParameters
import app.aaps.pump.tandem.common.database.data.defs.DatabaseTarget
import app.aaps.pump.tandem.common.database.data.dto.TandemHistoryRecordDto
import app.aaps.pump.tandem.common.database.data.entity.TandemQualifyingEventEntity
import app.aaps.pump.tandem.common.driver.TandemPumpStatus
import app.aaps.pump.tandem.common.driver.connector.TandemPumpConnector
import app.aaps.pump.tandem.common.driver.tandemUiDataStore
import app.aaps.pump.tandem.common.events.EventTBRCancelled
import app.aaps.pump.tandem.common.keys.TandemLongNonPreferenceKey
import app.aaps.pump.tandem.common.util.TandemPumpUtil
import app.aaps.shared.tests.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import com.google.gson.Gson
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.response.control.StopTempRateResponse
import com.jwoglom.pumpx2.pump.messages.response.historyLog.HistoryLog
import com.jwoglom.pumpx2.pump.messages.response.qualifyingEvent.QualifyingEvent
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.junit.jupiter.MockitoSettings
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.mockito.quality.Strictness
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Tests for [TandemUiController].
 *
 * The controller writes to the global `tandemUiDataStore`, which holds LiveData. A LiveData write
 * checks that it runs on the main thread. A plain JVM test has no main looper, so we tell
 * [ArchTaskExecutor] that every thread is the main thread.
 */
@ExtendWith(MockitoExtension::class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TandemUiControllerTest {

    @Mock lateinit var rxBus: RxBus
    @Mock lateinit var tandemPumpUtil: TandemPumpUtil
    @Mock lateinit var preferences: Preferences
    @Mock lateinit var uiInteraction: UiInteraction
    @Mock lateinit var dbDataHandler: DbDataHandler
    @Mock lateinit var notificationManager: NotificationManager
    @Mock lateinit var tandemPumpConnector: TandemPumpConnector
    @Mock lateinit var config: Config
    @Mock lateinit var communicationManager: TandemPumpCommunicationManager

    private val aapsLogger = AAPSLoggerTest()
    private lateinit var tandemPumpStatus: TandemPumpStatus
    private lateinit var sut: TandemUiController

    private val ds = tandemUiDataStore

    @BeforeEach
    fun setUp() {
        ArchTaskExecutor.getInstance().setDelegate(object : TaskExecutor() {
            override fun executeOnDiskIO(runnable: Runnable) = runnable.run()
            override fun postToMainThread(runnable: Runnable) = runnable.run()
            override fun isMainThread(): Boolean = true
        })

        // The data store is global. Reset what the tests use.
        ds.pumpConnected.value = false
        ds.stopTempRateResponse.value = null
        ds.reminderDateTime.value = null
        ds.reminderDateTimeUpdated.value = false
        ds.dataQE.value = mutableListOf()
        ds.dataQELoaded.value = false
        ds.dataHistory.value = mutableListOf()
        ds.dataHistoryLoaded.value = false

        tandemPumpStatus = TandemPumpStatus(rxBus, preferences, aapsLogger)
        whenever(tandemPumpUtil.gson).thenReturn(Gson())
        whenever(tandemPumpConnector.getCommunicationManager()).thenReturn(communicationManager)
        whenever(communicationManager.isPumpFullyConnected()).thenReturn(true)

        sut = TandemUiController(
            aapsLogger = aapsLogger,
            rxBus = rxBus,
            tandemPumpStatus = tandemPumpStatus,
            tandemPumpUtil = tandemPumpUtil,
            preferences = preferences,
            uiInteraction = uiInteraction,
            dbDataHandler = dbDataHandler,
            notificationManager = notificationManager,
            tandemPumpConnector = tandemPumpConnector,
            config = config
        )
    }

    @AfterEach
    fun tearDown() {
        ArchTaskExecutor.getInstance().setDelegate(null)
    }

    // sendPumpCommands

    @Test
    fun `sendPumpCommands does nothing when the pump is not connected`() {
        ds.pumpConnected.value = false

        assertThat(sut.sendPumpCommands(listOf(mock<Message>()))).isFalse()

        verify(tandemPumpConnector, never()).getCommunicationManager()
        verify(communicationManager, never()).sendCommandWithListener(any())
    }

    @Test
    fun `sendPumpCommands returns false for an empty list`() {
        ds.pumpConnected.value = true

        assertThat(sut.sendPumpCommands(emptyList())).isFalse()

        verify(tandemPumpConnector, never()).getCommunicationManager()
    }

    @Test
    fun `sendPumpCommands creates the communication once and sends every message`() {
        ds.pumpConnected.value = true
        val first = mock<Message>()
        val second = mock<Message>()

        assertThat(sut.sendPumpCommands(listOf(first, second))).isTrue()

        verify(communicationManager).sendCommandWithListener(first)
        verify(communicationManager).sendCommandWithListener(second)
        assertThat(sut.tandemUICommunication.tandemPumpCommunicationManager).isSameInstanceAs(communicationManager)

        // A second call uses the same communication object and does not ask the connector again.
        val created = sut.tandemUICommunication
        assertThat(sut.sendPumpCommands(listOf(first))).isTrue()
        assertThat(sut.tandemUICommunication).isSameInstanceAs(created)
        verify(tandemPumpConnector, times(1)).getCommunicationManager()
        verify(communicationManager, times(2)).sendCommandWithListener(first)
    }

    @Test
    fun `sendPumpCommands gets the communication manager again after dispose`() {
        ds.pumpConnected.value = true
        val msg = mock<Message>()
        sut.sendPumpCommands(listOf(msg))
        sut.disposeTandemUiCommunication(TandemUiController.AdditionalConfigurationScreens.Data)
        assertThat(sut.tandemUICommunication.tandemPumpCommunicationManager).isNull()

        assertThat(sut.sendPumpCommands(listOf(msg))).isTrue()

        assertThat(sut.tandemUICommunication.tandemPumpCommunicationManager).isSameInstanceAs(communicationManager)
        verify(tandemPumpConnector, times(2)).getCommunicationManager()
        verify(communicationManager, times(2)).sendCommandWithListener(msg)
    }

    // disposeTandemUiCommunication

    @Test
    fun `dispose of Actions sends the collected refresh actions and clears them`() {
        sut.createTandemUiCommunication()
        sut.refreshMainAppData(RefreshData.START_ACTIONS)
        sut.refreshMainAppData(RefreshData.PUMP_SITE_CHANGED)
        sut.refreshMainAppData(RefreshData.PUMP_STATE_CHANGED)
        assertThat(tandemPumpStatus.preventQueueExecution).isTrue()

        sut.disposeTandemUiCommunication(TandemUiController.AdditionalConfigurationScreens.Actions)

        val captor = argumentCaptor<List<RefreshData>>()
        verify(tandemPumpUtil).refreshPumpStatus(captor.capture())
        assertThat(captor.firstValue).containsExactly(RefreshData.PUMP_SITE_CHANGED, RefreshData.PUMP_STATE_CHANGED)
        assertThat(sut.setOfActions).isEmpty()
        assertThat(tandemPumpStatus.preventQueueExecution).isFalse()
        assertThat(sut.tandemUICommunication.tandemPumpCommunicationManager).isNull()
    }

    @Test
    fun `dispose of Data releases the latch and sends no refresh`() {
        sut.createTandemUiCommunication()
        sut.refreshMainAppData(RefreshData.START_DATA)
        assertThat(tandemPumpStatus.preventQueueExecution).isTrue()

        sut.disposeTandemUiCommunication(TandemUiController.AdditionalConfigurationScreens.Data)

        verify(tandemPumpUtil, never()).refreshPumpStatus(any())
        assertThat(tandemPumpStatus.preventQueueExecution).isFalse()
        assertThat(sut.tandemUICommunication.tandemPumpCommunicationManager).isNull()
    }

    // refreshMainAppData

    @Test
    fun `semaphore refresh clears the matching semaphore only`() {
        tandemPumpStatus.semaphoreHistory = true
        tandemPumpStatus.semaphoreEvents = true
        tandemPumpStatus.semaphoreNotifications = true

        sut.refreshMainAppData(RefreshData.SEMAPHORE_HISTORY)
        assertThat(tandemPumpStatus.semaphoreHistory).isFalse()
        assertThat(tandemPumpStatus.semaphoreEvents).isTrue()
        assertThat(tandemPumpStatus.semaphoreNotifications).isTrue()

        sut.refreshMainAppData(RefreshData.SEMAPHORE_EVENTS)
        assertThat(tandemPumpStatus.semaphoreEvents).isFalse()
        assertThat(tandemPumpStatus.semaphoreNotifications).isTrue()

        sut.refreshMainAppData(RefreshData.SEMAPHORE_NOTIFICATIONS)
        assertThat(tandemPumpStatus.semaphoreNotifications).isFalse()
        assertThat(tandemPumpStatus.semaphoreInfo.semaphoreNotifications).isFalse()
    }

    @Test
    fun `site, cannula and state changes are collected once each`() {
        sut.refreshMainAppData(RefreshData.PUMP_SITE_CHANGED)
        sut.refreshMainAppData(RefreshData.PUMP_CANNULA_CHANGED)
        sut.refreshMainAppData(RefreshData.PUMP_STATE_CHANGED)
        sut.refreshMainAppData(RefreshData.PUMP_SITE_CHANGED)

        assertThat(sut.setOfActions).containsExactly(
            RefreshData.PUMP_SITE_CHANGED, RefreshData.PUMP_CANNULA_CHANGED, RefreshData.PUMP_STATE_CHANGED
        )
    }

    @Test
    fun `TBR stopped sends EventTBRCancelled once and clears the response`() {
        val response = mock<StopTempRateResponse>()
        ds.stopTempRateResponse.value = response

        sut.refreshMainAppData(RefreshData.TBR_STOPPED)

        val captor = argumentCaptor<EventTBRCancelled>()
        verify(rxBus).send(captor.capture())
        assertThat(captor.firstValue.stopTempRateResponse).isSameInstanceAs(response)
        assertThat(ds.stopTempRateResponse.value).isNull()

        // No response any more: nothing more is sent.
        sut.refreshMainAppData(RefreshData.TBR_STOPPED)
        verify(rxBus, times(1)).send(any())
    }

    @Test
    fun `reminder changed saves the new time in status and preferences`() {
        ds.reminderDateTimeUpdated.value = true
        ds.reminderDateTime.value = 1_700_000_000_000L

        sut.refreshMainAppData(RefreshData.REMINDER_CHANGED)

        assertThat(tandemPumpStatus.tandemSiteReminder).isEqualTo(1_700_000_000_000L)
        verify(preferences).put(TandemLongNonPreferenceKey.SiteReminderDateTime, 1_700_000_000_000L)
    }

    @Test
    fun `reminder changed with no time clears the status and saves nothing`() {
        tandemPumpStatus.tandemSiteReminder = 5L
        ds.reminderDateTimeUpdated.value = true
        ds.reminderDateTime.value = null

        sut.refreshMainAppData(RefreshData.REMINDER_CHANGED)

        assertThat(tandemPumpStatus.tandemSiteReminder).isNull()
        verify(preferences, never()).put(any<TandemLongNonPreferenceKey>(), any<Long>())
    }

    @Test
    fun `reminder not updated changes nothing`() {
        tandemPumpStatus.tandemSiteReminder = 5L
        ds.reminderDateTimeUpdated.value = false
        ds.reminderDateTime.value = 10L

        sut.refreshMainAppData(RefreshData.REMINDER_CHANGED)

        assertThat(tandemPumpStatus.tandemSiteReminder).isEqualTo(5L)
        verify(preferences, never()).put(any<TandemLongNonPreferenceKey>(), any<Long>())
    }

    @Test
    fun `start actions latches the queue and copies the reminder to the UI`() {
        tandemPumpStatus.tandemSiteReminder = 123L

        sut.refreshMainAppData(RefreshData.START_ACTIONS)

        assertThat(tandemPumpStatus.preventQueueExecution).isTrue()
        assertThat(ds.reminderDateTime.value).isEqualTo(123L)
    }

    @Test
    fun `start data latches the queue`() {
        sut.refreshMainAppData(RefreshData.START_DATA)

        assertThat(tandemPumpStatus.preventQueueExecution).isTrue()
    }

    @Test
    fun `pump alarms refresh changes nothing`() {
        sut.refreshMainAppData(RefreshData.PUMP_ALARMS)

        assertThat(sut.setOfActions).isEmpty()
        assertThat(tandemPumpStatus.preventQueueExecution).isFalse()
        verify(rxBus, never()).send(any())
    }

    // refreshDatabase

    @Test
    fun `refreshDatabase for qualifying events fills the UI list`() {
        val time = 1_700_000_000_000L
        whenever(dbDataHandler.getCurrentQEItemsBlocking()).thenReturn(
            listOf(
                TandemQualifyingEventEntity(pumpSerial = 1, dateTime = time, name = "ALARM", description = "alarm 5"),
                TandemQualifyingEventEntity(pumpSerial = 1, dateTime = time + 1000, name = "BATTERY", description = null)
            )
        )
        val oldList = ds.dataQE.value!!

        sut.refreshDatabase(DatabaseTarget.QUALIFYING_EVENTS, DatabaseQueryParameters())

        // A new list object: Compose shows no change inside the list that it already has.
        val uiList = ds.dataQE.value!!
        assertThat(uiList).isNotSameInstanceAs(oldList)
        assertThat(uiList).hasSize(2)
        assertThat(uiList[0].name).isEqualTo(QualifyingEvent.ALARM)
        assertThat(uiList[0].description).isEqualTo("alarm 5")
        assertThat(uiList[0].dateTime).isEqualTo(LocalDateTime.ofInstant(Instant.ofEpochMilli(time), ZoneId.systemDefault()))
        assertThat(uiList[1].name).isEqualTo(QualifyingEvent.BATTERY)
        assertThat(uiList[1].description).isEqualTo("")
        assertThat(ds.dataQELoaded.value).isTrue()
    }

    @Test
    fun `refreshDatabase for qualifying events replaces the old items`() {
        whenever(dbDataHandler.getCurrentQEItemsBlocking()).thenReturn(
            listOf(TandemQualifyingEventEntity(pumpSerial = 1, dateTime = 1L, name = "ALARM"))
        )
        sut.refreshDatabase(DatabaseTarget.QUALIFYING_EVENTS, DatabaseQueryParameters())
        whenever(dbDataHandler.getCurrentQEItemsBlocking()).thenReturn(emptyList())

        sut.refreshDatabase(DatabaseTarget.QUALIFYING_EVENTS, DatabaseQueryParameters())

        assertThat(ds.dataQE.value).isEmpty()
    }

    @Test
    fun `refreshDatabase for history fills the UI list with the query result`() {
        val params = DatabaseQueryParameters(groupType = PumpHistoryEntryGroup.Bolus)
        val record = TandemHistoryRecordDto(
            sequenceId = 7L, pumpTime = 1000L, name = "Bolus", group = PumpHistoryEntryGroup.Bolus,
            historyLog = mock<HistoryLog>()
        )
        whenever(dbDataHandler.getHistoryRecords(params)).thenReturn(listOf(record))
        val oldList = mutableListOf(record.copy(sequenceId = 1L))
        ds.dataHistory.value = oldList

        sut.refreshDatabase(DatabaseTarget.PUMP_HISTORY, params)

        assertThat(ds.dataHistory.value).isNotSameInstanceAs(oldList)
        assertThat(ds.dataHistory.value).containsExactly(record)
        assertThat(ds.dataHistoryLoaded.value).isTrue()
        verify(dbDataHandler).getHistoryRecords(params)
    }
}
