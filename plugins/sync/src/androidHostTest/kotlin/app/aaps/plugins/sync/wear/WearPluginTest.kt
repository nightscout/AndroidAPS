package app.aaps.plugins.sync.wear

import app.aaps.core.data.model.RM
import app.aaps.core.data.model.TT
import app.aaps.core.interfaces.aps.SmbSwitch
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.rx.events.EventAutosensCalculationFinished
import app.aaps.core.interfaces.rx.events.EventLoopUpdateGui
import app.aaps.core.interfaces.rx.events.EventNsClientStatusUpdated
import app.aaps.core.interfaces.rx.weardata.EventData
import app.aaps.core.interfaces.alerts.EatReminder
import app.aaps.core.interfaces.alerts.EatReminderState
import app.aaps.core.interfaces.scenes.SceneAutomationApi
import app.aaps.plugins.sync.tidepool.utils.RateLimit
import app.aaps.plugins.sync.wear.wearintegration.DataHandlerMobile
import app.aaps.plugins.sync.wear.wearintegration.DataLayerListenerServiceMobileHelper
import app.aaps.shared.tests.TestBaseWithProfile
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class WearPluginTest : TestBaseWithProfile() {

    @Mock lateinit var dataHandlerMobile: DataHandlerMobile
    @Mock lateinit var dataLayerListenerServiceMobileHelper: DataLayerListenerServiceMobileHelper
    @Mock lateinit var persistenceLayer: PersistenceLayer
    @Mock lateinit var scenes: SceneAutomationApi
    @Mock lateinit var eatReminder: EatReminder

    private lateinit var wearPlugin: WearPlugin
    private lateinit var rateLimit: RateLimit

    private val temporaryTargets = MutableSharedFlow<List<TT>>()
    private val runningModes = MutableSharedFlow<List<RM>>()
    private val eatReminderState = MutableStateFlow<EatReminderState?>(null)
    private val switchSource: SmbSwitch = mock()
    private val smbState = MutableStateFlow(SmbSwitch.State(isOn = true, sceneName = null))

    @BeforeEach fun prepare() {
        rateLimit = RateLimit(dateUtil)
        whenever(eatReminder.state).thenReturn(eatReminderState)
        whenever(switchSource.observe()).thenReturn(smbState)
        wearPlugin = WearPlugin(aapsLogger, rh, preferences, rxBus, context, dataHandlerMobile, dataLayerListenerServiceMobileHelper, config, BolusProgressData(ch, CoroutineScope(Dispatchers.Unconfined)), persistenceLayer, scenes, eatReminder, switchSource, mock(), dateUtil)
        whenever(persistenceLayer.observeChanges(TT::class)).thenReturn(temporaryTargets)
        whenever(persistenceLayer.observeChanges(RM::class)).thenReturn(runningModes)
    }

    /**
     * Collects [WearPlugin.resendRequests] in virtual time. The database flows send nothing at the start, as on a
     * phone: `observeChanges` has no value before the first change.
     */
    private fun TestScope.collectResends(): MutableList<String> {
        val reasons = mutableListOf<String>()
        val flow = wearPlugin.resendRequests(backgroundScope)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { flow.collect { reasons.add(it) } }
        runCurrent()
        return reasons
    }

    /**
     * An event sent right after the start, before anything reads the flow, is not lost: the sources are
     * subscribed when `resendRequests` is called. With `merge` they were subscribed only when read.
     */
    @Test
    fun `an event right after the start is not lost`() = runTest {
        val reasons = mutableListOf<String>()
        val flow = wearPlugin.resendRequests(backgroundScope)
        loopGui()

        backgroundScope.launch { flow.collect { reasons.add(it) } }
        advanceTimeBy(5.seconds)
        runCurrent()

        assertThat(reasons).containsExactly("EventLoopUpdateGui")
    }

    /** Sends [send] at [atSecond] seconds after the previous call's time. */
    private fun TestScope.at(atSecond: Double, send: () -> Unit) {
        advanceTimeBy((atSecond * 1000).toLong().milliseconds - testScheduler.currentTime.milliseconds)
        runCurrent()
        send()
    }

    private val autosens = { rxBus.send(EventAutosensCalculationFinished(triggeredByNewBG = true)) }
    private val loopGui = { rxBus.send(EventLoopUpdateGui()) }
    private val nsStatus = { rxBus.send(EventNsClientStatusUpdated()) }

    /**
     * The events of the BG cycle measured on a Pixel at 19:15 (seconds after 19:15:00). Each event
     * used to start a full resend: 10 events, 9 resends seen in the log. Now one per burst.
     */
    @Test
    fun `a BG cycle of events gives one resend per burst`() = runTest {
        val reasons = collectResends()

        at(10.0, autosens); at(11.0, autosens)                   // calculation, twice
        at(24.0, loopGui)                                         // loop result
        at(29.0, nsStatus)                                        // NS
        at(49.0, loopGui); at(50.0, loopGui); at(50.2, autosens)  // a new TBR: history change, calculation, loop
        at(51.0, autosens); at(51.3, loopGui)
        at(55.0, nsStatus)
        advanceTimeBy(10.seconds)
        runCurrent()

        // The reason of the last event of each burst
        assertThat(reasons).containsExactly(
            "EventAutosensCalculationFinished", "EventLoopUpdateGui", "EventNsClientStatusUpdated", "EventLoopUpdateGui", "EventNsClientStatusUpdated"
        ).inOrder()
    }

    /** A single event waits the debounce time, not longer. */
    @Test
    fun `one event is resent after the debounce time`() = runTest {
        val reasons = collectResends()

        loopGui()
        advanceTimeBy(WearPlugin.RESEND_DEBOUNCE - 100.milliseconds)
        runCurrent()
        assertThat(reasons).isEmpty()
        advanceTimeBy(200.milliseconds)
        runCurrent()
        assertThat(reasons).containsExactly("EventLoopUpdateGui")
    }

    /**
     * The temporary target and running mode changes go through the same debounce, so a TT that also
     * makes the loop run gives one resend.
     */
    @Test
    fun `database changes share the debounce`() = runTest {
        val reasons = collectResends()
        advanceTimeBy(10.seconds)
        runCurrent()
        assertThat(reasons).isEmpty()

        temporaryTargets.emit(emptyList())
        advanceTimeBy(500.milliseconds)
        runningModes.emit(emptyList())
        advanceTimeBy(500.milliseconds)
        loopGui()
        advanceTimeBy(5.seconds)
        runCurrent()

        assertThat(reasons).containsExactly("EventLoopUpdateGui")
    }

    /**
     * The database flows have no value at the start. With drop(1) the first real change after the app started
     * was dropped, and the watch got it with the next loop run only: the running mode picker and the temp target
     * picker showed the state from before the change.
     */
    @Test
    fun `the first temp target change after the start is resent`() = runTest {
        val reasons = collectResends()

        temporaryTargets.emit(emptyList())
        advanceTimeBy(5.seconds)
        runCurrent()

        assertThat(reasons).containsExactly("TempTargetChange")
    }

    @Test
    fun `the first running mode change after the start is resent`() = runTest {
        val reasons = collectResends()

        runningModes.emit(emptyList())
        advanceTimeBy(5.seconds)
        runCurrent()

        assertThat(reasons).containsExactly("RunningModeChange")
    }

    /**
     * On an AAPSClient phone a row of the master can have a time after the clock of this phone. The status that
     * is built at once does not have the row yet, so the change is resent a second time when that time is over.
     */
    @Test
    fun `on a client a running mode from after the clock is resent again`() = runTest {
        whenever(config.AAPSCLIENT).thenReturn(true)
        val reasons = collectResends()

        runningModes.emit(listOf(RM(timestamp = now + 3_000L, mode = RM.Mode.OPEN_LOOP, duration = 0)))
        advanceTimeBy(WearPlugin.RESEND_DEBOUNCE + 100.milliseconds)
        runCurrent()
        assertThat(reasons).containsExactly("RunningModeChange")

        // The second one comes 3 s + 0.5 s after the first, then waits the debounce time
        advanceTimeBy(5.seconds)
        runCurrent()
        assertThat(reasons).containsExactly("RunningModeChange", "RunningModeChange")
    }

    @Test
    fun `on the master a running mode is resent once`() = runTest {
        val reasons = collectResends()

        runningModes.emit(listOf(RM(timestamp = now + 3_000L, mode = RM.Mode.OPEN_LOOP, duration = 0)))
        advanceTimeBy(10.seconds)
        runCurrent()

        assertThat(reasons).containsExactly("RunningModeChange")
    }

    /** The SMB mark of the overview watchface follows the switch, and nothing else sends when only that changes. */
    @Test
    fun `a change of the SMB switch is resent, its first value and another scene with the same switch are not`() = runTest {
        val reasons = collectResends()
        advanceTimeBy(5.seconds)
        runCurrent()
        assertThat(reasons).isEmpty()

        smbState.value = SmbSwitch.State(isOn = true, sceneName = "Sport")
        advanceTimeBy(5.seconds)
        runCurrent()
        assertThat(reasons).isEmpty()

        smbState.value = SmbSwitch.State(isOn = false, sceneName = "Sport")
        advanceTimeBy(5.seconds)
        runCurrent()
        assertThat(reasons).containsExactly("SmbSwitchChange")
    }

    @Test
    fun `a change of the eat reminder is resent at once, its first value is not a change`() = runTest {
        val reasons = collectResends()
        advanceTimeBy(10.seconds)
        runCurrent()
        assertThat(reasons).isEmpty()

        eatReminderState.value = EatReminderState(startedAt = 1_000L, endsAt = 901_000L, durationMs = 900_000L)
        advanceTimeBy(5.seconds)
        runCurrent()

        assertThat(reasons).containsExactly("EatReminderChange")
    }

    private fun bg(dataset: Int) = EventData.SingleBg(dataset = dataset, timeStamp = 1_000L, sgvString = "110", sgv = 110.0, high = 180.0, low = 70.0)

    private fun status(dataset: Int) = EventData.Status(
        dataset = dataset, externalStatus = "st", iobSum = "1", iobDetail = "2", cob = "3", currentBasal = "4",
        battery = "5", rigBattery = "6", openApsStatus = 7L, bgi = "8", batteryLevel = 9,
        tempTarget = "t", tempTargetLevel = 1, reservoirString = "r", reservoir = 11.0, reservoirLevel = 0
    )

    @Test
    fun `the data of this client goes out with the number of this client`() {
        val sentBg = WearPlugin.payloadForBroadcast(bg(dataset = 0), client = 1) as EventData.SingleBg
        assertThat(sentBg.dataset).isEqualTo(1)
        assertThat(sentBg.sgvString).isEqualTo("110")

        val sentStatus = WearPlugin.payloadForBroadcast(status(dataset = 0), client = 2) as EventData.Status
        assertThat(sentStatus.dataset).isEqualTo(2)
        assertThat(sentStatus.iobSum).isEqualTo("1")
    }

    // Issue #5887: AAPSClient got the data of AAPSClient2 through the receiver and sent it out again as its own.
    // AAPS then showed the person of AAPSClient2 in the place of the person of AAPSClient on its watch.
    @Test
    fun `the data of another client does not go out again`() {
        assertThat(WearPlugin.payloadForBroadcast(bg(dataset = 2), client = 1)).isNull()
        assertThat(WearPlugin.payloadForBroadcast(status(dataset = 2), client = 1)).isNull()
        assertThat(WearPlugin.payloadForBroadcast(bg(dataset = 3), client = 1)).isNull()
    }

    @Test
    fun `the data of this client is not changed by the broadcast`() {
        val own = bg(dataset = 0)

        WearPlugin.payloadForBroadcast(own, client = 1)

        // The same object goes to the watch of this app, where it is the data of the first person
        assertThat(own.dataset).isEqualTo(0)
    }

    @Test
    fun `data without a dataset goes out as it is`() {
        val ping = EventData.ActionPing(1_000L)

        assertThat(WearPlugin.payloadForBroadcast(ping, client = 1)).isSameInstanceAs(ping)
    }
}
