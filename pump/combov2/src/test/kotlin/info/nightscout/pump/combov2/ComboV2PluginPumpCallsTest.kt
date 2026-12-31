package info.nightscout.pump.combov2

import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.TextRef
import com.google.common.truth.Truth.assertThat
import info.nightscout.comboctl.main.BasalProfile
import info.nightscout.comboctl.main.Pump
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.anyVararg
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyBlocking
import org.mockito.kotlin.whenever
import kotlin.time.Instant

/** What the driver asks of the library, and what it takes from it. */
class ComboV2PluginPumpCallsTest {

    private val bolusProgressData: BolusProgressData = mock()
    private val result: PumpEnactResult = mock()
    private val dateUtil: DateUtil = mock()
    private val notificationManager: NotificationManager = mock()
    private val pump: Pump = mock {
        on { bolusDeliveryProgressFlow } doReturn MutableStateFlow(mock())
        on { lastBolusFlow } doReturn MutableStateFlow(null)
    }
    private lateinit var plugin: ComboV2Plugin

    @BeforeEach
    fun setUp() {
        val rh: ResourceHelper = mock {
            on { gs(any<Int>()) } doReturn "text"
            on { gs(any<Int>(), anyVararg()) } doReturn "text"
            on { gs(any<TextRef>()) } doReturn "text"
            on { gs(R.string.combov2_bolus_cancelled) } doReturn CANCELLED
        }
        plugin = ComboV2Plugin(
            aapsLogger = mock(),
            rh = rh,
            preferences = mock(),
            commandQueue = mock(),
            context = mock(),
            rxBus = mock(),
            sp = mock(),
            pumpSync = mock(),
            dateUtil = dateUtil,
            notificationManager = notificationManager,
            config = mock(),
            pumpEnactResultProvider = { result },
            bolusProgressData = bolusProgressData,
            concentrationHelper = mock(),
            comboAlerts = mock()
        )
        plugin.pump = pump
    }

    private fun bolus() = DetailedBolusInfo().apply { insulin = 1.0 }

    /** Stop was pressed while the bolus waited for the connection, so there was no bolus job to cancel yet. */
    @Test
    fun aStopBeforeTheDeliveryGivesNoBolus() = runBlocking<Unit> {
        whenever(bolusProgressData.isStopPressed).thenReturn(true)

        withTimeout(10_000) { plugin.deliverTreatment(bolus()) }

        verifyBlocking(pump, never()) { deliverBolus(any(), any(), any(), any()) }
        verify(result).comment = CANCELLED
        verify(result).enacted = false
        verify(result).bolusDelivered = 0.0
    }

    @Test
    fun aStopDuringTheDeliveryCancelsIt() = runBlocking<Unit> {
        val started = CompletableDeferred<Unit>()
        whenever(pump.deliverBolus(any(), any(), any(), any())).doSuspendableAnswer {
            started.complete(Unit)
            awaitCancellation()
        }

        withTimeout(10_000) {
            val delivery = launch(Dispatchers.Default) { plugin.deliverTreatment(bolus()) }
            started.await()
            launch(Dispatchers.IO) { plugin.stopBolusDelivering() }.join()
            delivery.join()
        }

        verify(result).comment = CANCELLED
    }

    /** The library needs it to know if the bolus was decided before an unknown bolus was found (#5632). */
    @Test
    fun thePumpIsToldWhenTheBolusWasAskedFor() = runBlocking<Unit> {
        whenever(dateUtil.now()).thenReturn(1_000_000L)

        withTimeout(10_000) { plugin.deliverTreatment(bolus().apply { timestamp = 940_000L }) }
        verifyBlocking(pump) { deliverBolus(any(), any(), eq(Instant.fromEpochMilliseconds(940_000L)), any()) }

        withTimeout(10_000) { plugin.deliverTreatment(bolus().apply { timestamp = 9_000_000L }) }
        verifyBlocking(pump) { deliverBolus(any(), any(), eq(Instant.fromEpochMilliseconds(1_000_000L)), any()) }
    }

    /** The user changed the profile on the pump. AAPS kept the one it had written, and counted that one. */
    @Test
    fun theProfileReadFromThePumpReplacesTheKnownOne() {
        val changedOnThePump = BasalProfile(List(24) { 900 })
        plugin.activeBasalProfile = BasalProfile(List(24) { 500 })
        whenever(pump.currentBasalProfile).thenReturn(changedOnThePump)

        plugin.takeBasalProfileFrom(pump)

        assertThat(plugin.activeBasalProfile).isEqualTo(changedOnThePump)
        assertThat(plugin.baseBasalRate.cU).isWithin(1e-9).of(0.9)
    }

    @Test
    fun aProfileThatThePumpDoesNotKnowChangesNothing() {
        val known = BasalProfile(List(24) { 500 })
        plugin.activeBasalProfile = known
        whenever(pump.currentBasalProfile).thenReturn(null)

        plugin.takeBasalProfileFrom(pump)

        assertThat(plugin.activeBasalProfile).isEqualTo(known)
    }

    /** Max basal 2.00 U/h with a base rate of 0.85 U/h: 240 % would run 2.04 U/h (#5725). */
    @Test
    fun theAbsoluteRateOfTheLoopIsNeverExceededOnThePump() = runBlocking<Unit> {
        plugin.activeBasalProfile = BasalProfile(List(24) { 850 })
        whenever(pump.setTbr(any(), any(), any(), any())).thenReturn(Pump.SetTbrOutcome.SET_NORMAL_TBR)

        withTimeout(10_000) { plugin.setTempBasalAbsolute(2.0, 30, enforceNew = true, tbrType = PumpSync.TemporaryBasalType.NORMAL) }

        verifyBlocking(pump) { setTbr(eq(230), eq(30), any(), any()) }
    }

    @Test
    fun aBusyBluetoothGivesAHint() {
        plugin.handlePumpEvent(Pump.Event.BluetoothBusy)

        verify(notificationManager).post(eq(NotificationId.COMBO_BLUETOOTH_BUSY), eq(TextRef.AndroidRes(R.string.combov2_bluetooth_busy)), any(), any(), any(), any(), anyOrNull(), any(), anyOrNull())
    }

    /** The card stayed after the user had started the pump again, until somebody closed it. */
    @Test
    fun theSuspendedCardGoesAwayWhenThePumpRunsAgain() {
        plugin.setDriverState(ComboV2Plugin.DriverState.Suspended)
        plugin.setDriverState(ComboV2Plugin.DriverState.Disconnected)
        plugin.setDriverState(ComboV2Plugin.DriverState.Connecting)
        plugin.setDriverState(ComboV2Plugin.DriverState.CheckingPump)
        verify(notificationManager, never()).dismiss(NotificationId.PUMP_SUSPENDED)

        plugin.setDriverState(ComboV2Plugin.DriverState.Ready)

        verify(notificationManager).dismiss(NotificationId.PUMP_SUSPENDED)
    }

    private fun loseTheIdleLink() {
        whenever(pump.stateFlow).thenReturn(MutableStateFlow(Pump.State.Error(message = "Packet receiver failed asynchronously")))
        plugin.setDriverState(ComboV2Plugin.DriverState.Ready)
        plugin.setDriverState(ComboV2Plugin.DriverState.Error)
    }

    /**
     * The pump closes the link when somebody presses a button on it. The queue had nothing to send then and does not call
     * disconnect() without a link, so the driver refused each connect until the connection timeout of the queue.
     */
    @Test
    fun aConnectAfterALostIdleLinkCleansUpTheOldConnection() {
        loseTheIdleLink()

        plugin.connect("test")

        verifyBlocking(pump) { disconnect() }
        assertThat(plugin.pump).isNull()
        assertThat(plugin.driverStateFlow.value).isEqualTo(ComboV2Plugin.DriverState.Disconnected)
    }

    /** A failed connection attempt cleans up in its own job. The queue must not wait for that job, it could wait for ever. */
    @Test
    fun aConnectLeavesAFailedConnectionToItsOwnJob() {
        loseTheIdleLink()
        plugin.connectionSetupJob = Job()

        plugin.connect("test")

        verifyBlocking(pump, never()) { disconnect() }
        assertThat(plugin.driverStateFlow.value).isEqualTo(ComboV2Plugin.DriverState.Error)
    }

    private companion object {

        const val CANCELLED = "cancelled"
    }
}
