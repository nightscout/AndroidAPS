package app.aaps.pump.tandem.common.comm.maint

import app.aaps.core.interfaces.notifications.AlarmSound
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationLevel
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.Event
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.tandem.common.events.EventPumpForceDisconnect
import app.aaps.pump.tandem.common.driver.TandemPumpStatus
import app.aaps.pump.tandem.common.keys.TandemLongNonPreferenceKey
import app.aaps.pump.tandem.common.keys.TandemStringPreferenceKey
import app.aaps.pump.tandem.common.util.TandemPumpUtil
import app.aaps.shared.tests.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.Mockito.mock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.junit.jupiter.MockitoSettings
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.anyVararg
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.atLeastOnce
import org.mockito.kotlin.eq
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.mockito.quality.Strictness

@OptIn(ExperimentalCoroutinesApi::class)
@ExtendWith(MockitoExtension::class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TandemPumpRemovalTest {

    @Mock lateinit var rxBus: RxBus
    @Mock lateinit var commandQueue: CommandQueue
    @Mock lateinit var pumpSync: PumpSync
    @Mock lateinit var preferences: Preferences
    @Mock lateinit var tandemPumpUtil: TandemPumpUtil
    @Mock lateinit var notificationManager: NotificationManager
    @Mock lateinit var rh: ResourceHelper
    @Mock lateinit var dateUtil: DateUtil

    private val aapsLogger = AAPSLoggerTest()
    private lateinit var pumpStatus: TandemPumpStatus
    private lateinit var dispatcher: TestDispatcher

    @BeforeEach
    fun setUp() {
        dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
        pumpStatus = TandemPumpStatus(rxBus, preferences, aapsLogger)
        pumpStatus.serialNumber = 1234567L
        whenever(preferences.get(TandemStringPreferenceKey.PumpAddress)).thenReturn(ADDRESS)
        whenever(dateUtil.now()).thenReturn(NOW)
        whenever(dateUtil.timeString(any<Long>())).thenReturn("10:30")
        whenever(rh.gs(any<Int>(), anyVararg<Any>())).thenReturn("not reached 10:30")
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun TestScope.removal() = TandemPumpRemoval(
        aapsLogger, rxBus, commandQueue, pumpSync, preferences, tandemPumpUtil, pumpStatus, notificationManager, rh, dateUtil, this
    )

    private fun pumpState(tbrEnd: Long?) = PumpSync.PumpState(
        temporaryBasal = tbrEnd?.let {
            PumpSync.PumpState.TemporaryBasal(
                timestamp = it - 30 * 60_000L, duration = 30 * 60_000L, rate = 150.0, isAbsolute = false,
                type = PumpSync.TemporaryBasalType.NORMAL, id = 1L, pumpId = 5L
            )
        },
        extendedBolus = null, bolus = null, profile = null, serialNumber = "1234567"
    )

    private fun enactResult(success: Boolean): PumpEnactResult {
        val result = mock(PumpEnactResult::class.java)
        whenever(result.success).thenReturn(success)
        whenever(result.comment).thenReturn(if (success) "" else "no answer")
        return result
    }

    private fun verifyNoWarning() {
        verify(notificationManager, never()).post(any(), any<String>(), any(), any<Int>(), anyOrNull(), any(), anyOrNull())
    }

    @Test
    fun `with no temp basal the pump is removed without a warning`() = runTest(dispatcher) {
        whenever(pumpSync.expectedPumpState()).thenReturn(pumpState(null))
        var done = false

        removal().removePump { done = true }
        advanceUntilIdle()

        assertThat(done).isTrue()
        verify(commandQueue, never()).cancelTempBasal(any(), any())
        val events = argumentCaptor<Event>()
        verify(rxBus).send(events.capture())
        assertThat(events.firstValue).isInstanceOf(EventPumpForceDisconnect::class.java)
        verify(tandemPumpUtil).removeAndroidBond(ADDRESS)
        verify(tandemPumpUtil).clearAllPairingData()
        verify(pumpSync).connectNewPump()
        verify(preferences).remove(TandemLongNonPreferenceKey.LastTbrId)
        assertThat(pumpStatus.serialNumber).isEqualTo(0L)
        verifyNoWarning()
    }

    @Test
    fun `a temp basal that already ended is not cancelled`() = runTest(dispatcher) {
        whenever(pumpSync.expectedPumpState()).thenReturn(pumpState(NOW - 1))
        var done = false

        removal().removePump { done = true }
        advanceUntilIdle()

        assertThat(done).isTrue()
        verify(commandQueue, never()).cancelTempBasal(any(), any())
        verifyNoWarning()
    }

    @Test
    fun `a running temp basal is cancelled first`() = runTest(dispatcher) {
        whenever(pumpSync.expectedPumpState()).thenReturn(pumpState(NOW + 10 * 60_000L))
        val ok = enactResult(true)
        whenever(commandQueue.cancelTempBasal(eq(true), any())).thenReturn(ok)
        var done = false

        removal().removePump { done = true }
        advanceUntilIdle()

        assertThat(done).isTrue()
        val order = inOrder(commandQueue, rxBus, tandemPumpUtil, pumpSync)
        order.verify(commandQueue).cancelTempBasal(eq(true), any())
        order.verify(rxBus).send(any())
        order.verify(tandemPumpUtil).removeAndroidBond(ADDRESS)
        order.verify(tandemPumpUtil).clearAllPairingData()
        order.verify(pumpSync).connectNewPump()
        verifyNoWarning()
    }

    @Test
    fun `a temp basal that could not be cancelled gives a warning with its end time`() = runTest(dispatcher) {
        val end = NOW + 10 * 60_000L
        whenever(pumpSync.expectedPumpState()).thenReturn(pumpState(end))
        val failed = enactResult(false)
        whenever(commandQueue.cancelTempBasal(eq(true), any())).thenReturn(failed)
        var done = false

        removal().removePump { done = true }
        advanceUntilIdle()

        assertThat(done).isTrue()
        verify(dateUtil, atLeastOnce()).timeString(end)
        verify(pumpSync).connectNewPump()
        verify(tandemPumpUtil).clearAllPairingData()
        verify(notificationManager).post(
            eq(NotificationId.PUMP_ERROR), eq("not reached 10:30"), eq(NotificationLevel.URGENT), any<Int>(), eq(AlarmSound.URGENT_ALARM), any(), anyOrNull()
        )
    }

    @Test
    fun `the removal waits for the disconnect before the bond is removed`() = runTest(dispatcher) {
        whenever(pumpSync.expectedPumpState()).thenReturn(pumpState(null))

        removal().removePump { }
        dispatcher.scheduler.runCurrent()

        verify(rxBus).send(any())
        verify(tandemPumpUtil, never()).removeAndroidBond(anyOrNull())

        advanceUntilIdle()
        verify(tandemPumpUtil).removeAndroidBond(ADDRESS)
    }

    companion object {

        private const val ADDRESS = "00:11:22:33:44:55"
        private const val NOW = 1_700_000_000_000L
    }
}
