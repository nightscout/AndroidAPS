package app.aaps.pump.tandem.common.comm.ui

import androidx.arch.core.executor.ArchTaskExecutor
import androidx.arch.core.executor.TaskExecutor
import app.aaps.core.interfaces.notifications.AlarmSound
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationLevel
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.ui.UiInteraction
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.tandem.common.defs.PumpRunningState
import app.aaps.pump.tandem.common.comm.TandemPumpCommunicationManager
import app.aaps.pump.tandem.common.comm.data.CommunicationListener
import app.aaps.pump.tandem.common.comm.history.HistoryRetriever
import app.aaps.pump.tandem.common.driver.TandemPumpStatus
import app.aaps.pump.tandem.common.keys.TandemIntNonPreferenceKey
import app.aaps.shared.tests.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import com.jwoglom.pumpx2.pump.TandemError
import com.jwoglom.pumpx2.pump.messages.Message
import com.jwoglom.pumpx2.pump.messages.request.control.SetPumpAlertSnoozeRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.LoadStatusRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.PumpGlobalsRequest
import com.jwoglom.pumpx2.pump.messages.request.currentStatus.TempRateRequest
import com.jwoglom.pumpx2.pump.messages.response.control.DismissNotificationResponse
import com.jwoglom.pumpx2.pump.messages.response.control.EnterChangeCartridgeModeResponse
import com.jwoglom.pumpx2.pump.messages.response.control.EnterFillTubingModeResponse
import com.jwoglom.pumpx2.pump.messages.response.control.ExitChangeCartridgeModeResponse
import com.jwoglom.pumpx2.pump.messages.response.control.ExitFillTubingModeResponse
import com.jwoglom.pumpx2.pump.messages.response.control.ResumePumpingResponse
import com.jwoglom.pumpx2.pump.messages.response.control.SetModesResponse
import com.jwoglom.pumpx2.pump.messages.response.control.SetPumpAlertSnoozeResponse
import com.jwoglom.pumpx2.pump.messages.response.control.SetPumpSoundsResponse
import com.jwoglom.pumpx2.pump.messages.response.control.SetTempRateResponse
import com.jwoglom.pumpx2.pump.messages.response.control.StopTempRateResponse
import com.jwoglom.pumpx2.pump.messages.response.control.SuspendPumpingResponse
import com.jwoglom.pumpx2.pump.messages.response.controlStream.DetectingCartridgeStateStreamResponse
import com.jwoglom.pumpx2.pump.messages.response.controlStream.EnterChangeCartridgeModeStateStreamResponse
import com.jwoglom.pumpx2.pump.messages.response.controlStream.ExitFillTubingModeStateStreamResponse
import com.jwoglom.pumpx2.pump.messages.response.controlStream.FillCannulaStateStreamResponse
import com.jwoglom.pumpx2.pump.messages.response.controlStream.FillTubingStateStreamResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.AlertStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.ApiVersionResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HistoryLogResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HistoryLogStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.HomeScreenMirrorResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.InsulinStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.LoadStatusResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.PumpGlobalsResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.PumpVersionResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.TempRateResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.TimeSinceResetResponse
import com.jwoglom.pumpx2.pump.messages.response.historyLog.HistoryLogStreamResponse
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.Mockito.mockingDetails
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.junit.jupiter.MockitoSettings
import org.mockito.kotlin.any
import org.mockito.kotlin.argThat
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.mockito.quality.Strictness
import java.math.BigInteger

/**
 * Tests for [TandemUICommunication]: how it sends commands and where it puts the answers of the pump.
 *
 * The data store holds LiveData. A LiveData write checks that it runs on the main thread. A plain JVM test has no
 * main looper, so we tell [ArchTaskExecutor] that every thread is the main thread.
 */
@ExtendWith(MockitoExtension::class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TandemUICommunicationTest {

    @Mock lateinit var rxBus: RxBus
    @Mock lateinit var preferences: Preferences
    @Mock lateinit var uiInteraction: UiInteraction
    @Mock lateinit var notificationManager: NotificationManager
    @Mock lateinit var communicationManager: TandemPumpCommunicationManager
    @Mock lateinit var historyRetriever: HistoryRetriever

    private val aapsLogger = AAPSLoggerTest()
    private lateinit var dataStore: TandemUIDataStore
    private lateinit var pumpStatus: TandemPumpStatus
    private lateinit var sut: TandemUICommunication

    @BeforeEach
    fun setUp() {
        ArchTaskExecutor.getInstance().setDelegate(object : TaskExecutor() {
            override fun executeOnDiskIO(runnable: Runnable) = runnable.run()
            override fun postToMainThread(runnable: Runnable) = runnable.run()
            override fun isMainThread(): Boolean = true
        })

        dataStore = TandemUIDataStore()
        pumpStatus = TandemPumpStatus(rxBus, preferences, aapsLogger)
        whenever(communicationManager.isPumpFullyConnected()).thenReturn(true)

        sut = TandemUICommunication(dataStore, pumpStatus, preferences, aapsLogger, uiInteraction, notificationManager)
    }

    @AfterEach
    fun tearDown() {
        ArchTaskExecutor.getInstance().setDelegate(null)
    }

    private fun connect() {
        sut.tandemPumpCommunicationManager = communicationManager
    }

    /** The ids of all notifications that were posted. */
    private fun postedNotifications(): List<NotificationId> =
        mockingDetails(notificationManager).invocations
            .filter { it.method.name == "post" }
            .map { it.arguments[0] as NotificationId }

    private fun postedLevels(): List<NotificationLevel> =
        mockingDetails(notificationManager).invocations
            .filter { it.method.name == "post" }
            .mapNotNull { it.arguments[2] as? NotificationLevel }

    private fun postedSounds(): List<AlarmSound> =
        mockingDetails(notificationManager).invocations
            .filter { it.method.name == "post" }
            .mapNotNull { it.arguments[4] as? AlarmSound }

    // sendCommand

    @Test
    fun `a command is not sent when there is no communication manager`() {
        assertThat(sut.sendCommand(TempRateRequest())).isFalse()
    }

    @Test
    fun `a command is sent and the listener is bound to this instance`() {
        connect()
        val request = TempRateRequest()

        assertThat(sut.sendCommand(request)).isTrue()

        verify(communicationManager).communicationListener = sut
        verify(communicationManager).sendCommandWithListener(request)
    }

    @Test
    fun `a command replaces a listener that another instance left behind`() {
        connect()
        whenever(communicationManager.communicationListener).thenReturn(mock<CommunicationListener>())

        assertThat(sut.sendCommand(TempRateRequest())).isTrue()

        verify(communicationManager).communicationListener = sut
    }

    @Test
    fun `a command is not sent while the pump is not fully connected`() {
        connect()
        whenever(communicationManager.isPumpFullyConnected()).thenReturn(false)

        assertThat(sut.sendCommand(TempRateRequest())).isFalse()

        verify(communicationManager, never()).sendCommandWithListener(any())
    }

    @Test
    fun `a second alert snooze request is refused while the first is waiting for its answer`() {
        connect()

        assertThat(sut.sendCommand(SetPumpAlertSnoozeRequest(true, 30))).isTrue()
        assertThat(sut.sendCommand(SetPumpAlertSnoozeRequest(true, 60))).isFalse()

        verify(communicationManager).sendCommandWithListener(argThat { this is SetPumpAlertSnoozeRequest && snoozeDurationMins == 30 })
        verify(communicationManager, never()).sendCommandWithListener(argThat { this is SetPumpAlertSnoozeRequest && snoozeDurationMins == 60 })
    }

    @Test
    fun `setting the communication manager to null removes this listener from the old manager`() {
        connect()

        sut.tandemPumpCommunicationManager = null

        verify(communicationManager).communicationListener = null
        assertThat(sut.tandemPumpCommunicationManager).isNull()
    }

    // onReceiveMessage: general

    @Test
    fun `each message is counted and kept as the last message`() {
        val message = ApiVersionResponse(3, 5)

        sut.onReceiveMessage(message)
        sut.onReceiveMessage(TimeSinceResetResponse(100, 200))

        assertThat(sut.messageCount).isEqualTo(2)
        assertThat(dataStore.pumpLastMessageTimestamp.value).isNotNull()
        assertThat(dataStore.debugLastReceivedMessage.value).isInstanceOf(TimeSinceResetResponse::class.java)
        assertThat(dataStore.timeSinceResetResponse.value).isNotNull()
    }

    @Test
    fun `a notification response is added to the notification bundle`() {
        dataStore.notificationBundle.value = null

        sut.onReceiveMessage(AlertStatusResponse(BigInteger.ONE))

        assertThat(dataStore.notificationBundle.value).isNotNull()
        assertThat(dataStore.notificationBundle.value!!.lastUpdatedTimes).containsKey(AlertStatusResponse::class.java)
    }

    // Running state

    @Test
    fun `a home screen mirror with the suspend icon sets the pump to suspended`() {
        sut.onReceiveMessage(mirror(HomeScreenMirrorResponse.BasalStatusIcon.SUSPEND))

        assertThat(dataStore.pumpRunningState.value).isEqualTo(PumpRunningState.Suspended)
        assertThat(pumpStatus.pumpRunningState).isEqualTo(PumpRunningState.Suspended)
        assertThat(dataStore.mirrorBasalStatus.value).isEqualTo(HomeScreenMirrorResponse.BasalStatusIcon.SUSPEND)
        assertThat(pumpStatus.pumpStatusMirror).isNotNull()
        assertThat(pumpStatus.pumpStatusMirror!!.basalStatusIcon).isEqualTo(HomeScreenMirrorResponse.BasalStatusIcon.SUSPEND)
    }

    @Test
    fun `a home screen mirror with a temp rate icon sets the pump to running`() {
        sut.onReceiveMessage(mirror(HomeScreenMirrorResponse.BasalStatusIcon.TEMP_RATE))

        assertThat(dataStore.pumpRunningState.value).isEqualTo(PumpRunningState.Running)
        assertThat(pumpStatus.pumpRunningState).isEqualTo(PumpRunningState.Running)
    }

    @Test
    fun `an accepted resume sets the pump to running and keeps the result`() {
        sut.onReceiveMessage(ResumePumpingResponse(0))

        assertThat(dataStore.pumpRunningState.value).isEqualTo(PumpRunningState.Running)
        assertThat(pumpStatus.pumpRunningState).isEqualTo(PumpRunningState.Running)
        assertThat(dataStore.resumePumpingResult.value!!.isOk).isTrue()
        assertThat(dataStore.resumePumpingResult.value!!.status).isEqualTo(0)
        assertThat(postedNotifications()).isEmpty()
    }

    @Test
    fun `a refused resume keeps the result and shows an error`() {
        pumpStatus.pumpRunningState = PumpRunningState.Suspended

        sut.onReceiveMessage(ResumePumpingResponse(1))

        assertThat(pumpStatus.pumpRunningState).isEqualTo(PumpRunningState.Suspended)
        assertThat(dataStore.resumePumpingResult.value!!.isOk).isFalse()
        assertThat(dataStore.resumePumpingResult.value!!.status).isEqualTo(1)
        assertThat(postedNotifications()).containsExactly(NotificationId.TANDEM_PUMP_MESSAGE_ERROR)
        assertThat(postedLevels()).containsExactly(NotificationLevel.URGENT)
        assertThat(postedSounds()).containsExactly(AlarmSound.URGENT_ALARM)
    }

    @Test
    fun `an accepted suspend sets the pump to suspended`() {
        sut.onReceiveMessage(SuspendPumpingResponse(0))

        assertThat(dataStore.pumpRunningState.value).isEqualTo(PumpRunningState.Suspended)
        assertThat(pumpStatus.pumpRunningState).isEqualTo(PumpRunningState.Suspended)
    }

    @Test
    fun `a refused suspend shows an error and does not change the state`() {
        pumpStatus.pumpRunningState = PumpRunningState.Running

        sut.onReceiveMessage(SuspendPumpingResponse(1))

        assertThat(pumpStatus.pumpRunningState).isEqualTo(PumpRunningState.Running)
        assertThat(postedNotifications()).containsExactly(NotificationId.TANDEM_PUMP_MESSAGE_ERROR)
    }

    // TBR

    @Test
    fun `a temp rate answer is kept in the data store`() {
        val response = TempRateResponse(true, 150, 1000, 30 * 60_000L)

        sut.onReceiveMessage(response)

        assertThat(dataStore.tempRateActive.value).isTrue()
        assertThat(dataStore.tempRateDetails.value).isSameInstanceAs(response)
    }

    @Test
    fun `an accepted set temp rate asks for the temp rate again`() {
        connect()

        sut.onReceiveMessage(SetTempRateResponse(0, 12))

        verify(communicationManager).sendCommandWithListener(argThat { this is TempRateRequest })
        assertThat(postedNotifications()).isEmpty()
    }

    @Test
    fun `a refused set temp rate shows an error and sends nothing`() {
        connect()

        sut.onReceiveMessage(SetTempRateResponse(1, 12))

        verify(communicationManager, never()).sendCommandWithListener(any())
        assertThat(postedNotifications()).containsExactly(NotificationId.TANDEM_PUMP_MESSAGE_ERROR)
    }

    @Test
    fun `an accepted stop temp rate is kept for the UI`() {
        val response = StopTempRateResponse(0, 12)

        sut.onReceiveMessage(response)

        assertThat(dataStore.stopTempRateResponse.value).isSameInstanceAs(response)
    }

    @Test
    fun `a refused stop temp rate is not kept and shows an error`() {
        sut.onReceiveMessage(StopTempRateResponse(1, 12))

        assertThat(dataStore.stopTempRateResponse.value).isNull()
        assertThat(postedNotifications()).containsExactly(NotificationId.TANDEM_PUMP_MESSAGE_ERROR)
    }

    // Cartridge and tubing

    @Test
    fun `the stream answers of the cartridge workflow are kept in the data store`() {
        sut.onReceiveMessage(EnterChangeCartridgeModeStateStreamResponse(2))
        sut.onReceiveMessage(DetectingCartridgeStateStreamResponse(50))
        sut.onReceiveMessage(FillTubingStateStreamResponse())
        sut.onReceiveMessage(ExitFillTubingModeStateStreamResponse(1))
        sut.onReceiveMessage(FillCannulaStateStreamResponse(1))
        sut.onReceiveMessage(InsulinStatusResponse(120, 0, 20))

        assertThat(dataStore.enterChangeCartridgeState.value).isNotNull()
        assertThat(dataStore.detectingCartridgeState.value!!.percentComplete).isEqualTo(50)
        assertThat(dataStore.fillTubingState.value).isNotNull()
        assertThat(dataStore.exitFillTubingState.value).isNotNull()
        assertThat(dataStore.fillCannulaState.value).isNotNull()
        assertThat(dataStore.insulinStatus.value!!.currentInsulinAmount).isEqualTo(120)
    }

    @Test
    fun `a load status in change cartridge sets the change cartridge mode`() {
        sut.onReceiveMessage(LoadStatusResponse(true, LoadStatusResponse.LoadState.CHANGE_CARTRIDGE, 0))

        assertThat(dataStore.loadStatus.value).isNotNull()
        assertThat(dataStore.inChangeCartridgeMode.value).isTrue()
        assertThat(dataStore.inFillTubingMode.value).isFalse()
    }

    @Test
    fun `a load status in prime tubing sets the fill tubing mode`() {
        dataStore.inChangeCartridgeMode.value = true

        sut.onReceiveMessage(LoadStatusResponse(true, LoadStatusResponse.LoadState.PRIME_TUBING, 0))

        assertThat(dataStore.inChangeCartridgeMode.value).isFalse()
        assertThat(dataStore.inFillTubingMode.value).isTrue()
    }

    @Test
    fun `a load status that is not active clears both modes`() {
        dataStore.inChangeCartridgeMode.value = true
        dataStore.inFillTubingMode.value = true

        sut.onReceiveMessage(LoadStatusResponse(false, LoadStatusResponse.LoadState.CHANGE_CARTRIDGE, 0))

        assertThat(dataStore.inChangeCartridgeMode.value).isFalse()
        assertThat(dataStore.inFillTubingMode.value).isFalse()
    }

    @Test
    fun `accepted enter and exit answers set and clear the cartridge and tubing modes`() {
        sut.onReceiveMessage(EnterChangeCartridgeModeResponse(0))
        assertThat(dataStore.inChangeCartridgeMode.value).isTrue()

        sut.onReceiveMessage(ExitChangeCartridgeModeResponse(0))
        assertThat(dataStore.inChangeCartridgeMode.value).isFalse()

        sut.onReceiveMessage(EnterFillTubingModeResponse(0))
        assertThat(dataStore.inFillTubingMode.value).isTrue()

        sut.onReceiveMessage(ExitFillTubingModeResponse(0))
        assertThat(dataStore.inFillTubingMode.value).isFalse()

        assertThat(postedNotifications()).isEmpty()
    }

    @Test
    fun `each refused enter or exit answer shows an error and asks for the load status`() {
        connect()

        sut.onReceiveMessage(EnterChangeCartridgeModeResponse(1))
        sut.onReceiveMessage(ExitChangeCartridgeModeResponse(1))
        sut.onReceiveMessage(EnterFillTubingModeResponse(1))
        sut.onReceiveMessage(ExitFillTubingModeResponse(1))

        assertThat(postedNotifications()).hasSize(4)
        val loadStatusRequests = mockingDetails(communicationManager).invocations
            .filter { it.method.name == "sendCommandWithListener" && it.arguments[0] is LoadStatusRequest }
        assertThat(loadStatusRequests).hasSize(4)
        assertThat(dataStore.inChangeCartridgeMode.value).isNull()
        assertThat(dataStore.inFillTubingMode.value).isNull()
    }

    // Sounds and snooze

    @Test
    fun `pump globals are kept in the data store`() {
        val response = PumpGlobalsResponse(0, 1, 2, 0, 0, 1, 1, 1, 1, 1, 1, 1)

        sut.onReceiveMessage(response)

        assertThat(dataStore.pumpGlobalResponse.value).isSameInstanceAs(response)
    }

    @Test
    fun `accepted pump sounds ask for the pump globals again`() {
        connect()

        sut.onReceiveMessage(SetPumpSoundsResponse(0))

        assertThat(dataStore.setPumpSoundsResponse.value).isNotNull()
        verify(communicationManager).sendCommandWithListener(argThat { this is PumpGlobalsRequest })
    }

    @Test
    fun `refused pump sounds show an error and send nothing`() {
        connect()

        sut.onReceiveMessage(SetPumpSoundsResponse(1))

        assertThat(dataStore.setPumpSoundsResponse.value).isNotNull()
        verify(communicationManager, never()).sendCommandWithListener(any())
        assertThat(postedNotifications()).containsExactly(NotificationId.TANDEM_PUMP_MESSAGE_ERROR)
    }

    @Test
    fun `an accepted snooze stores the snooze minutes and frees the next request`() {
        connect()
        sut.sendCommand(SetPumpAlertSnoozeRequest(true, 45))

        sut.onReceiveMessage(SetPumpAlertSnoozeResponse(0))

        verify(preferences).put(TandemIntNonPreferenceKey.AlertSnooze, 45)
        assertThat(sut.setPumpAlertSnoozeRequest).isNull()
        assertThat(dataStore.setPumpAlertSnoozeResponse.value).isNotNull()
        assertThat(sut.sendCommand(SetPumpAlertSnoozeRequest(true, 60))).isTrue()
    }

    @Test
    fun `an accepted snooze that switches snooze off stores 0 minutes`() {
        connect()
        sut.sendCommand(SetPumpAlertSnoozeRequest(false, 45))

        sut.onReceiveMessage(SetPumpAlertSnoozeResponse(0))

        verify(preferences).put(TandemIntNonPreferenceKey.AlertSnooze, 0)
    }

    @Test
    fun `a refused snooze stores nothing, shows an error and frees the next request`() {
        connect()
        sut.sendCommand(SetPumpAlertSnoozeRequest(true, 45))

        sut.onReceiveMessage(SetPumpAlertSnoozeResponse(1))

        verify(preferences, never()).put(any<TandemIntNonPreferenceKey>(), any<Int>())
        assertThat(sut.setPumpAlertSnoozeRequest).isNull()
        assertThat(postedNotifications()).containsExactly(NotificationId.TANDEM_PUMP_MESSAGE_ERROR)
    }

    @Test
    fun `a snooze answer with no request waiting stores nothing`() {
        sut.onReceiveMessage(SetPumpAlertSnoozeResponse(0))

        verify(preferences, never()).put(any<TandemIntNonPreferenceKey>(), any<Int>())
        assertThat(dataStore.setPumpAlertSnoozeResponse.value).isNotNull()
    }

    // History

    @Test
    fun `history answers go to the history retriever`() {
        sut.historyRetriever = historyRetriever
        val status = HistoryLogStatusResponse(10, 0, 9)
        val log = HistoryLogResponse(0, 1)
        val stream = HistoryLogStreamResponse(0, 1, emptyList())

        sut.onReceiveMessage(status)
        sut.onReceiveMessage(log)
        sut.onReceiveMessage(stream)

        assertThat(dataStore.historyLogStatus.value).isSameInstanceAs(status)
        verify(historyRetriever).receivedStatus(status)
        verify(historyRetriever).receivedLogResponse(log)
        verify(historyRetriever).receivedLogStreamResponse(stream)
    }

    @Test
    fun `history answers are dropped when there is no history retriever`() {
        val status = HistoryLogStatusResponse(10, 0, 9)

        sut.onReceiveMessage(status)
        sut.onReceiveMessage(HistoryLogResponse(0, 1))
        sut.onReceiveMessage(HistoryLogStreamResponse(0, 1, emptyList()))

        assertThat(dataStore.historyLogStatus.value).isSameInstanceAs(status)
        assertThat(sut.messageCount).isEqualTo(3)
    }

    // Other answers

    @Test
    fun `a dismiss notification answer shows no error`() {
        sut.onReceiveMessage(DismissNotificationResponse(1))

        assertThat(postedNotifications()).isEmpty()
    }

    @Test
    fun `a refused answer of a type with no handling shows an error`() {
        sut.onReceiveMessage(SetModesResponse(SetModesResponse.buildCargo(1)))

        assertThat(postedNotifications()).containsExactly(NotificationId.TANDEM_PUMP_MESSAGE_ERROR)
    }

    @Test
    fun `an accepted answer of a type with no handling shows no error`() {
        sut.onReceiveMessage(SetModesResponse(SetModesResponse.buildCargo(0)))
        sut.onReceiveMessage(mock<Message>())

        assertThat(postedNotifications()).isEmpty()
    }

    // TandemUIDataStore

    @Test
    fun `the backend writer of the data store posts each value to the UI state`() {
        val writer: TandemUiStateWriter = dataStore
        val apiVersion = ApiVersionResponse(3, 5)
        val pumpVersion = PumpVersionResponse()

        writer.postPumpRunningState(PumpRunningState.Suspended)
        writer.postPumpConnected(true)
        writer.postApiVersionResponse(apiVersion)
        writer.postPumpVersionResponse(pumpVersion)
        writer.postDebugLastTandemError(TandemError.NOTIFICATION_STATE_FAILED)

        val state: TandemUiState = dataStore
        assertThat(state.pumpRunningState.value).isEqualTo(PumpRunningState.Suspended)
        assertThat(state.pumpConnected.value).isTrue()
        assertThat(dataStore.apiVersionResponse.value).isSameInstanceAs(apiVersion)
        assertThat(dataStore.pumpVersionResponse.value).isSameInstanceAs(pumpVersion)
        assertThat(dataStore.debugLastTandemError.value).isEqualTo(TandemError.NOTIFICATION_STATE_FAILED)
    }

    private fun mirror(basalIcon: HomeScreenMirrorResponse.BasalStatusIcon) =
        HomeScreenMirrorResponse(0, 0, 0, 0, 0, basalIcon.id(), 0, false, false)
}
