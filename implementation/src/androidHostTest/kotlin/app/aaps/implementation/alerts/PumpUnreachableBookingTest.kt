package app.aaps.implementation.alerts

import app.aaps.core.data.model.RM
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.alerts.Alert
import app.aaps.core.interfaces.alerts.AlertLifetime
import app.aaps.core.interfaces.alerts.AlertSeverity
import app.aaps.core.interfaces.alerts.Alerts
import app.aaps.core.interfaces.alerts.CoreAlert
import app.aaps.core.interfaces.aps.Loop
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.InitProgress
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.pump.Pump
import app.aaps.core.interfaces.pump.PumpWithConcentration
import app.aaps.core.interfaces.pump.VirtualPump
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventPumpStatusChanged
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.IntKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef.Companion.withArgs
import app.aaps.shared.tests.TestBase
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.clearInvocations
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/** The pump unreachable alarm that an iPhone rings by itself while AAPS does not run. */
@OptIn(ExperimentalCoroutinesApi::class)
class PumpUnreachableBookingTest : TestBase() {

    private val minute = 60_000L
    private var now = 1_000_000_000L

    private val preferences: Preferences = mock()
    private val activePlugin: ActivePlugin = mock()
    private val persistenceLayer: PersistenceLayer = mock()
    private val loop: Loop = mock()
    private val config: Config = mock()
    private val dateUtil: DateUtil = mock()
    private val bus: RxBus = mock()
    private val alerts: Alerts = mock()
    private val pump: PumpWithConcentration = mock()

    private val lastContact = MutableStateFlow(now - 2 * minute)
    private val active = MutableStateFlow<List<Alert>>(emptyList())
    private val pumpStatus = MutableSharedFlow<EventPumpStatusChanged>()
    private val runningModes = MutableSharedFlow<List<RM>>()
    private val isWanted = MutableStateFlow(true)
    private val threshold = MutableStateFlow(30)

    @BeforeEach
    fun setUp() = runTest {
        whenever(dateUtil.now()).thenAnswer { now }
        whenever(dateUtil.timeString(any<Long>())).thenAnswer { "time ${it.arguments[0]}" }
        whenever(preferences.get(BooleanKey.AlertPumpUnreachable)).thenAnswer { isWanted.value }
        whenever(preferences.get(IntKey.AlertsPumpUnreachableThreshold)).thenAnswer { threshold.value }
        whenever(preferences.observe(BooleanKey.AlertPumpUnreachable)).thenReturn(isWanted)
        whenever(preferences.observe(IntKey.AlertsPumpUnreachableThreshold)).thenReturn(threshold)
        whenever(activePlugin.activePump).thenReturn(pump)
        whenever(pump.selectedActivePump()).thenReturn(mock<Pump>())
        whenever(pump.lastDataTime).thenReturn(lastContact)
        whenever(loop.runningMode()).thenReturn(RM.Mode.CLOSED_LOOP)
        whenever(config.APS).thenReturn(true)
        whenever(config.initProgressFlow).thenReturn(MutableStateFlow(InitProgress(done = true)))
        whenever(bus.toFlow(EventPumpStatusChanged::class)).thenReturn(pumpStatus)
        whenever(persistenceLayer.observeChanges(RM::class)).thenReturn(runningModes)
        whenever(alerts.active).thenReturn(active)
        whenever(alerts.schedule(any(), any())).thenReturn(true)
    }

    private fun booking(scope: CoroutineScope = mock()) =
        PumpUnreachableBooking(aapsLogger, preferences, activePlugin, persistenceLayer, loop, config, dateUtil, bus, alerts, scope)

    private fun verifyBooked(at: Long) = verify(alerts).schedule(any(), eq(at))
    private fun verifyNothingBooked() = verify(alerts, never()).schedule(any(), any())
    private fun verifyTakenBack() = verify(alerts).unschedule(CoreAlert.PUMP_UNREACHABLE.source, CoreAlert.PUMP_UNREACHABLE.key)

    @Test
    fun `the alarm is booked at the last contact plus the threshold and says since when`() = runTest {
        booking().update()

        val alert = argumentCaptor<Alert>()
        verify(alerts).schedule(alert.capture(), eq(now + 28 * minute))
        assertThat(alert.firstValue.kind).isEqualTo(CoreAlert.PUMP_UNREACHABLE)
        assertThat(alert.firstValue.key).isEqualTo(CoreAlert.PUMP_UNREACHABLE.key)
        assertThat(alert.firstValue.severity).isEqualTo(AlertSeverity.CRITICAL)
        assertThat(alert.firstValue.lifetime).isEqualTo(AlertLifetime.CONDITION)
        assertThat(alert.firstValue.text).isEqualTo(InterfacesStrings.alert_pump_unreachable_text.withArgs("time ${lastContact.value}"))
    }

    @Test
    fun `each contact moves the alarm, a try without contact does not book it again`() = runTest {
        val sut = booking()
        sut.update()
        now += 5 * minute
        sut.update()
        verify(alerts, times(1)).schedule(any(), any())

        lastContact.value = now
        sut.update()

        verifyBooked(now + 30 * minute)
    }

    /** Booked again it would ring at each try, and taken back it would go from the lock screen while the pump is still away. */
    @Test
    fun `once its time has come the alarm is left alone`() = runTest {
        lastContact.value = now - 30 * minute

        booking().update()

        verifyNothingBooked()
        verify(alerts, never()).unschedule(any(), any())
        verify(alerts, never()).resolve(any(), any())
    }

    /** The regular check ends the alarm only when it has asked the pump itself. A command of the loop must end it too. */
    @Test
    fun `a new contact ends an alarm that rings`() = runTest {
        active.value = listOf(CoreAlert.PUMP_UNREACHABLE.alert(AlertLifetime.CONDITION, null, now - minute))

        booking().update()

        verify(alerts).resolve(CoreAlert.PUMP_UNREACHABLE.source, CoreAlert.PUMP_UNREACHABLE.key)
    }

    @Test
    fun `nothing is booked while the user has the alarm turned off`() = runTest {
        isWanted.value = false
        booking().update()
        verifyNothingBooked()
        verifyTakenBack()
    }

    @Test
    fun `nothing is booked while the user has the pump disconnected`() = runTest {
        whenever(loop.runningMode()).thenReturn(RM.Mode.DISCONNECTED_PUMP)
        booking().update()
        verifyNothingBooked()
        verifyTakenBack()
    }

    /** It needs no contact, so on a sleeping phone it would ring for nothing. */
    @Test
    fun `nothing is booked for the virtual pump`() = runTest {
        whenever(pump.selectedActivePump()).thenReturn(mock<Pump>(extraInterfaces = arrayOf(VirtualPump::class)))
        booking().update()
        verifyNothingBooked()
        verifyTakenBack()
    }

    @Test
    fun `nothing is booked without a pod or before the first contact`() = runTest {
        lastContact.value = 0
        booking().update()
        verifyNothingBooked()
        verifyTakenBack()
    }

    @Test
    fun `a contact in the future counts as now, after the clock was set back`() = runTest {
        lastContact.value = now + 600 * minute
        booking().update()
        verifyBooked(now + 30 * minute)
    }

    @Test
    fun `an alarm that the phone could not book is tried again`() = runTest {
        whenever(alerts.schedule(any(), any())).thenReturn(false)
        val sut = booking()
        sut.update()
        sut.update()
        verify(alerts, times(2)).schedule(any(), any())
    }

    @Test
    fun `the end of a pump run, a new running mode and the settings all update it`() = runTest(UnconfinedTestDispatcher()) {
        booking(backgroundScope).start()
        verifyBooked(now + 28 * minute)

        lastContact.value = now
        pumpStatus.emit(EventPumpStatusChanged(EventPumpStatusChanged.Status.CONNECTED))
        verify(alerts, never()).schedule(any(), eq(now + 30 * minute))
        pumpStatus.emit(EventPumpStatusChanged(EventPumpStatusChanged.Status.DISCONNECTED))
        verifyBooked(now + 30 * minute)

        threshold.value = 60
        verifyBooked(now + 60 * minute)

        whenever(loop.runningMode()).thenReturn(RM.Mode.DISCONNECTED_PUMP)
        runningModes.emit(emptyList())
        verifyTakenBack()

        clearInvocations(alerts)
        whenever(loop.runningMode()).thenReturn(RM.Mode.CLOSED_LOOP)
        runningModes.emit(emptyList())
        verifyBooked(now + 60 * minute)

        isWanted.value = false
        verifyTakenBack()
    }

    @Test
    fun `one update that fails does not end the others`() = runTest(UnconfinedTestDispatcher()) {
        var databaseFails = true
        whenever(loop.runningMode()).thenAnswer { if (databaseFails) throw IllegalStateException("database") else RM.Mode.CLOSED_LOOP }
        booking(backgroundScope).start()
        verifyNothingBooked()

        databaseFails = false
        pumpStatus.emit(EventPumpStatusChanged(EventPumpStatusChanged.Status.DISCONNECTED))
        verifyBooked(now + 28 * minute)
    }

    /** A client does not talk to the pump: the alarm is the master's. */
    @Test
    fun `a client books nothing`() = runTest(UnconfinedTestDispatcher()) {
        whenever(config.APS).thenReturn(false)
        booking(backgroundScope).start()
        verifyNothingBooked()
    }
}
