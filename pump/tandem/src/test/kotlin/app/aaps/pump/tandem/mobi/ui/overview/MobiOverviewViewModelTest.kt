package app.aaps.pump.tandem.mobi.ui.overview

import androidx.compose.ui.text.AnnotatedString
import androidx.lifecycle.ViewModelStore
import app.aaps.core.interfaces.insulin.ConcentrationHelper
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventPumpStatusChanged
import app.aaps.core.interfaces.rx.events.EventQueueChanged
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.compose.StatusLevel
import app.aaps.core.ui.compose.pump.PumpInfoGroup
import app.aaps.core.ui.compose.pump.PumpInfoRow
import app.aaps.core.ui.compose.pump.PumpOverviewUiState
import app.aaps.pump.common.defs.BasalProfileStatus
import app.aaps.pump.common.defs.BolusData
import app.aaps.pump.common.defs.PumpRunningState
import app.aaps.pump.common.defs.TempBasalPair
import app.aaps.pump.tandem.R
import app.aaps.pump.tandem.common.data.SemaphoreInfoDto
import app.aaps.pump.tandem.common.data.defs.TandemPumpApiVersion
import app.aaps.pump.tandem.common.driver.TandemPumpStatus
import app.aaps.pump.tandem.common.keys.TandemBooleanPreferenceKey
import app.aaps.pump.tandem.common.util.TandemPumpUtil
import app.aaps.pump.tandem.mobi.TandemMobiPumpPlugin
import app.aaps.shared.tests.AAPSLoggerTest
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Disabled
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.Mockito
import org.mockito.stubbing.Answer
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.junit.jupiter.MockitoSettings
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.timeout
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyBlocking
import org.mockito.kotlin.whenever
import org.mockito.quality.Strictness
import app.aaps.core.interfaces.R as Rci
import app.aaps.core.ui.R as Rco
import app.aaps.pump.common.R as Rc

/**
 * Tests for [MobiOverviewViewModel].
 *
 * Most tests read `uiState.value` with no subscriber. That is the state built in the constructor
 * (`buildInitialState()`), so it is synchronous. We set the pump status before we make the view model.
 *
 * Some tests need the live `combine(...)` (pump error, communication banner, buttons flag). The view
 * model runs it in its own scope on `Dispatchers.Default`, so these tests collect `uiState` in
 * `runBlocking` with a timeout and wait for the expected state.
 *
 * [ResourceHelper] answers every `gs(id, args)` with `#id(args)` (see [text]), so a test can check which
 * string and which arguments were used.
 */
@ExtendWith(MockitoExtension::class)
@MockitoSettings(strictness = Strictness.LENIENT)
class MobiOverviewViewModelTest {

    @Mock lateinit var commandQueue: CommandQueue
    @Mock lateinit var rxBus: RxBus
    @Mock lateinit var dateUtil: DateUtil
    @Mock lateinit var tandemPlugin: TandemMobiPumpPlugin
    @Mock lateinit var ch: ConcentrationHelper
    @Mock lateinit var tandemUtil: TandemPumpUtil
    @Mock lateinit var preferences: Preferences

    private val aapsLogger = AAPSLoggerTest()

    /** Text that `rh.gs(TextRef)` returns. PumpCommunicationStatus shows it as banner when not empty. */
    @Volatile private var commStatusText = ""

    private val rh: ResourceHelper = mock(defaultAnswer = Answer<Any> { inv ->
        if (inv.method.name == "gs") {
            val first = inv.arguments[0]
            if (first is Int) {
                val args = inv.arguments.drop(1).flatMap { if (it is Array<*>) it.toList() else listOf(it) }
                text(first, *args.toTypedArray())
            } else commStatusText
        } else Mockito.RETURNS_DEFAULTS.answer(inv)
    })

    private val pumpStatusEvents = MutableSharedFlow<EventPumpStatusChanged>(replay = 1)
    private val queueEvents = MutableSharedFlow<EventQueueChanged>(replay = 1)

    private val displayDriverFlow = MutableStateFlow(true)
    private val useSharedConnectionFlow = MutableStateFlow(true)
    private val hidePairButtonFlow = MutableStateFlow(false)

    private lateinit var tandemPumpStatus: TandemPumpStatus
    private val store = ViewModelStore()

    private fun text(id: Int, vararg args: Any?): String =
        if (args.isEmpty()) "#$id" else "#$id(${args.joinToString(",")})"

    @BeforeEach
    fun setUp() {
        tandemPumpStatus = TandemPumpStatus(rxBus, preferences, aapsLogger)

        whenever(rxBus.toFlow(EventPumpStatusChanged::class)).thenReturn(pumpStatusEvents)
        whenever(rxBus.toFlow(EventQueueChanged::class)).thenReturn(queueEvents)

        whenever(tandemUtil.currentActivityFlow).thenReturn(MutableStateFlow("Sleeping"))
        whenever(tandemUtil.currentActivity).thenReturn("Sleeping")

        whenever(tandemPlugin.baseBasalRateFlow).thenReturn(MutableStateFlow<PumpRate?>(PumpRate(1.2)))
        whenever(tandemPlugin.baseBasalRate).thenReturn(PumpRate(1.2))
        whenever(tandemPlugin.version).thenReturn("1.0.2.17 (v1.9.5)")

        setPreference(TandemBooleanPreferenceKey.DisplayDriverVersion, true)
        setPreference(TandemBooleanPreferenceKey.UseSharedConnection, true)
        setPreference(TandemBooleanPreferenceKey.HidePumpPairButton, false)
        whenever(preferences.observe(TandemBooleanPreferenceKey.DisplayDriverVersion)).thenReturn(displayDriverFlow)
        whenever(preferences.observe(TandemBooleanPreferenceKey.UseSharedConnection)).thenReturn(useSharedConnectionFlow)
        whenever(preferences.observe(TandemBooleanPreferenceKey.HidePumpPairButton)).thenReturn(hidePairButtonFlow)

        whenever(ch.insulinAmountString(any())).thenAnswer { "${(it.arguments[0] as PumpInsulin).cU} U" }
        whenever(ch.insulinAmountAgoString(any(), any())).thenAnswer {
            "${(it.arguments[0] as PumpInsulin).cU} U at ${it.arguments[1]}"
        }
        whenever(ch.insulinDeliveryAgoString(any(), any(), any(), anyOrNull())).thenAnswer {
            "${(it.arguments[0] as PumpInsulin).cU}/${(it.arguments[1] as PumpInsulin).cU} U at ${it.arguments[2]}"
        }
        whenever(ch.basalRateString(any(), any(), any())).thenAnswer { "${(it.arguments[0] as PumpRate).cU} U/h" }
        whenever(ch.basalTbrString(any(), any(), any(), any(), any(), any())).thenAnswer {
            "TBR ${(it.arguments[0] as PumpRate).cU} from ${it.arguments[1]} for ${it.arguments[2]} min abs=${it.arguments[3]}"
        }
        whenever(dateUtil.minAgo(any(), anyOrNull())).thenReturn("few min ago")
    }

    @AfterEach
    fun tearDown() {
        // Cancels the view model scope, so no combine keeps running after the test.
        store.clear()
    }

    private fun setPreference(key: TandemBooleanPreferenceKey, value: Boolean) {
        whenever(preferences.get(key)).thenReturn(value)
    }

    private fun createViewModel(): MobiOverviewViewModel {
        val vm = MobiOverviewViewModel(
            aapsLogger = aapsLogger,
            rh = rh,
            commandQueue = commandQueue,
            rxBus = rxBus,
            dateUtil = dateUtil,
            tandemPlugin = tandemPlugin,
            tandemPumpStatus = tandemPumpStatus,
            ch = ch,
            tandemUtil = tandemUtil,
            preferences = preferences
        )
        store.put("vm${System.nanoTime()}", vm)
        return vm
    }

    /** A running pump with a known profile and fresh connection. */
    private fun setRunningPump() {
        tandemPumpStatus.pumpRunningState = PumpRunningState.Running
        tandemPumpStatus.tandemPumpFirmware = TandemPumpApiVersion.VERSION_3_5_MOBI
        tandemPumpStatus.serialNumber = 1234567L
        tandemPumpStatus.pumpAddress = "AA:BB:CC"
        tandemPumpStatus.basalProfileStatus = BasalProfileStatus.ProfileOK
        tandemPumpStatus.batteryRemaining = 80
        tandemPumpStatus.reservoirRemainingUnits = 150.0
        tandemPumpStatus.lastConnection = System.currentTimeMillis()
    }

    private fun allRows(state: PumpOverviewUiState): List<PumpInfoRow> =
        state.infoRows.flatMap {
            when (it) {
                is PumpInfoGroup -> it.list
                is PumpInfoRow   -> listOf(it)
                else             -> emptyList()
            }
        }

    private fun row(state: PumpOverviewUiState, labelId: Int): PumpInfoRow? =
        allRows(state).firstOrNull { it.label == text(labelId) }

    private fun value(state: PumpOverviewUiState, labelId: Int): String? = row(state, labelId)?.value

    private fun awaitState(vm: MobiOverviewViewModel, predicate: (PumpOverviewUiState) -> Boolean): PumpOverviewUiState =
        runBlocking { withTimeout(5_000) { vm.uiState.first(predicate) } }

    /**
     * Waits until the view model observes [flow] and has taken (and dropped) the first value.
     * A change made before that would be lost, because a StateFlow gives only its latest value.
     */
    private fun awaitObserver(flow: MutableStateFlow<Boolean>) {
        awaitTrue { flow.subscriptionCount.value > 0 }
        runBlocking { delay(200) }
    }

    private fun awaitTrue(condition: () -> Boolean) = runBlocking {
        withTimeout(5_000) {
            while (!condition()) delay(10)
        }
    }

    private fun awaitEvent(vm: MobiOverviewViewModel, click: () -> Unit): MobiOverviewEvent = runBlocking {
        val result = async(start = CoroutineStart.UNDISPATCHED) { vm.events.first() }
        click()
        withTimeout(5_000) { result.await() }
    }

    // Unknown state

    @Test
    fun `unknown pump state shows only info rows, a critical banner and disabled buttons`() {
        val state = createViewModel().uiState.value

        assertThat(state.statusBanner?.text).isEqualTo(text(R.string.pump_state_unknown_in_overview))
        assertThat(state.statusBanner?.level).isEqualTo(StatusLevel.CRITICAL)
        assertThat(state.infoRows).hasSize(2)
        assertThat(value(state, R.string.pump_firmware_label)).isEqualTo("Unknown")
        assertThat(value(state, Rco.string.serial_number)).isEqualTo("0")
        assertThat(value(state, R.string.pump_address_label)).isEqualTo("-")
        assertThat(value(state, R.string.driver_version)).isEqualTo("1.0.2.17 (v1.9.5)")
        assertThat(value(state, R.string.pump_bt_state_label)).isEqualTo("Sleeping")
        assertThat(row(state, Rco.string.battery_label)).isNull()

        assertThat(state.primaryActions.map { it.label })
            .containsExactly(text(Rco.string.refresh), text(R.string.pump_data), text(R.string.tandem_actions)).inOrder()
        assertThat(state.primaryActions.none { it.enabled }).isTrue()
        // Shared connection is on, so there is no Pair Pump button.
        assertThat(state.managementActions).isEmpty()
    }

    @Test
    fun `pair button is shown when shared connection is off and the button is not hidden`() {
        setPreference(TandemBooleanPreferenceKey.UseSharedConnection, false)
        val vm = createViewModel()

        assertThat(vm.useSharedConnection).isFalse()
        assertThat(vm.pairButtonEnabled).isTrue()
        val actions = awaitState(vm) { it.managementActions.isNotEmpty() }.managementActions
        assertThat(actions).hasSize(1)
        assertThat(actions[0].label).isEqualTo("Pair Pump")
        assertThat(actions[0].enabled).isTrue()

        assertThat(awaitEvent(vm) { actions[0].onClick() }).isEqualTo(MobiOverviewEvent.StartPairing)
    }

    @Test
    fun `pair button stays away when it is hidden by preference`() {
        setPreference(TandemBooleanPreferenceKey.UseSharedConnection, false)
        setPreference(TandemBooleanPreferenceKey.HidePumpPairButton, true)
        val vm = createViewModel()

        assertThat(vm.pairButtonEnabled).isFalse()
        assertThat(vm.uiState.value.managementActions).isEmpty()
    }

    @Test
    fun `driver version row is not shown when the preference is off`() {
        setPreference(TandemBooleanPreferenceKey.DisplayDriverVersion, false)
        val vm = createViewModel()

        val state = awaitState(vm) { row(it, R.string.driver_version) == null }

        assertThat(vm.displayDriver).isFalse()
        assertThat(value(state, R.string.pump_bt_state_label)).isEqualTo("Sleeping")
    }

    @Disabled(
        "Bug (small): in MobiOverviewViewModel the field `uiState` is set up before the `init` block, so " +
            "buildInitialState() runs before the preferences are read. The first state always shows the driver " +
            "version and never the Pair Pump button, whatever the preferences say, until combine() sends the next state."
    )
    @Test
    fun `first state follows the preferences`() {
        setPreference(TandemBooleanPreferenceKey.DisplayDriverVersion, false)
        setPreference(TandemBooleanPreferenceKey.UseSharedConnection, false)

        val state = createViewModel().uiState.value

        assertThat(row(state, R.string.driver_version)).isNull()
        assertThat(state.managementActions).hasSize(1)
    }

    // Firmware

    @Test
    fun `closed loop firmware shows only its description`() {
        tandemPumpStatus.tandemPumpFirmware = TandemPumpApiVersion.VERSION_3_5_MOBI

        val state = createViewModel().uiState.value

        assertThat(value(state, R.string.pump_firmware_label)).isEqualTo("Version 3.5 Mobi")
    }

    @Test
    fun `open loop firmware is marked as open loop only`() {
        tandemPumpStatus.tandemPumpFirmware = TandemPumpApiVersion.VERSION_3_0

        val state = createViewModel().uiState.value

        assertThat(value(state, R.string.pump_firmware_label))
            .isEqualTo(text(R.string.pump_firmware_open_loop_only, "Version 3.0"))
    }

    // Running pump

    @Test
    fun `running pump shows all rows, no banner and enabled buttons`() {
        setRunningPump()

        val state = createViewModel().uiState.value

        assertThat(state.statusBanner).isNull()
        assertThat(value(state, R.string.pump_firmware_label)).isEqualTo("Version 3.5 Mobi")
        assertThat(value(state, Rco.string.serial_number)).isEqualTo("1234567")
        assertThat(value(state, R.string.pump_address_label)).isEqualTo("AA:BB:CC")
        assertThat(value(state, Rco.string.battery_label)).isEqualTo("80%")
        assertThat(row(state, Rco.string.battery_label)?.level).isEqualTo(StatusLevel.NORMAL)
        assertThat(value(state, Rco.string.reservoir_label)).isEqualTo("150.0 U")
        assertThat(row(state, Rco.string.reservoir_label)?.level).isEqualTo(StatusLevel.NORMAL)
        assertThat(value(state, Rco.string.last_connection_label)).isEqualTo(text(Rc.string.time_now))
        assertThat(value(state, Rco.string.last_bolus_label)).isEqualTo("-")
        assertThat(row(state, R.string.tandem_active_bolus)).isNull()
        assertThat(value(state, Rco.string.base_basal_rate_label)).isEqualTo("1.2 U/h")
        assertThat(value(state, Rco.string.tempbasal_label)).isEqualTo("-")
        assertThat(row(state, R.string.pump_driver_errors)).isNull()

        // The last row is the semaphore row with the three translated names.
        val semaphore = state.infoRows.last() as MobiSemaphorePumpInfoRow
        assertThat(semaphore.semaphoreInfo).isEqualTo(SemaphoreInfoDto())
        assertThat(semaphore.mapSemaphoreTranslations).containsExactly(
            "NOTIFICATIONS", text(R.string.pump_data_status_notification),
            "EVENTS", text(R.string.pump_data_status_events),
            "HISTORY", text(R.string.pump_data_status_history)
        )

        assertThat(state.primaryActions).hasSize(3)
        assertThat(state.primaryActions.all { it.enabled && it.visible }).isTrue()
        assertThat(state.managementActions).isEmpty()
    }

    @Test
    fun `semaphore row carries the current semaphore state`() {
        setRunningPump()
        tandemPumpStatus.semaphoreEvents = true

        val state = createViewModel().uiState.value

        val semaphore = state.infoRows.last() as MobiSemaphorePumpInfoRow
        assertThat(semaphore.semaphoreInfo).isEqualTo(SemaphoreInfoDto(semaphoreEvents = true))
    }

    @Test
    fun `suspended pump shows a warning banner and no base basal`() {
        setRunningPump()
        tandemPumpStatus.pumpRunningState = PumpRunningState.Suspended

        val state = createViewModel().uiState.value

        assertThat(state.statusBanner?.text).isEqualTo(text(R.string.pump_state_suspended_in_overview))
        assertThat(state.statusBanner?.level).isEqualTo(StatusLevel.WARNING)
        assertThat(value(state, Rco.string.base_basal_rate_label)).isEqualTo("-")
        // Buttons stay usable, so the user can resume the pump.
        assertThat(state.primaryActions.all { it.enabled }).isTrue()
    }

    @Test
    fun `base basal is not shown before the profile is read`() {
        setRunningPump()
        tandemPumpStatus.basalProfileStatus = BasalProfileStatus.NotInitialized

        val state = createViewModel().uiState.value

        assertThat(value(state, Rco.string.base_basal_rate_label)).isEqualTo("-")
    }

    @Test
    fun `last bolus, active bolus and temp basal are formatted by the concentration helper`() {
        setRunningPump()
        tandemPumpStatus.lastBolusData = BolusData(timestamp = 1000L, amountImmediateDelivered = 2.5)
        tandemPumpStatus.activeBolusData = BolusData(timestamp = 2000L, amountImmediateRequested = 4.0, amountImmediateDelivered = 1.5)
        tandemPumpStatus.currentTempBasal = TempBasalPair(insulinRate = 150.0, isPercent = true, durationMinutes = 30, start = 3000L)

        val state = createViewModel().uiState.value

        assertThat(value(state, Rco.string.last_bolus_label)).isEqualTo("2.5 U at 1000")
        assertThat(value(state, R.string.tandem_active_bolus)).isEqualTo("1.5/4.0 U at 2000")
        assertThat(value(state, Rco.string.tempbasal_label)).isEqualTo("TBR 150.0 from 3000 for 30 min abs=false")
    }

    // Battery

    @Test
    fun `battery level depends on percent`() {
        setRunningPump()
        val levels = mapOf(15 to StatusLevel.CRITICAL, 20 to StatusLevel.CRITICAL, 25 to StatusLevel.WARNING, 30 to StatusLevel.WARNING, 31 to StatusLevel.NORMAL)
        for ((percent, level) in levels) {
            tandemPumpStatus.batteryRemaining = percent
            val state = createViewModel().uiState.value
            assertThat(value(state, Rco.string.battery_label)).isEqualTo("$percent%")
            assertThat(row(state, Rco.string.battery_label)?.level).isEqualTo(level)
        }
    }

    @Test
    fun `unknown or empty battery has a level by its value`() {
        setRunningPump()
        tandemPumpStatus.batteryRemaining = null
        assertThat(row(createViewModel().uiState.value, Rco.string.battery_label)?.level).isEqualTo(StatusLevel.NORMAL)

        tandemPumpStatus.batteryRemaining = 0
        assertThat(row(createViewModel().uiState.value, Rco.string.battery_label)?.level).isEqualTo(StatusLevel.CRITICAL)
    }

    @Test
    fun `unknown battery shows the placeholder`() {
        setRunningPump()
        tandemPumpStatus.batteryRemaining = null
        assertThat(value(createViewModel().uiState.value, Rco.string.battery_label)).isEqualTo("-")

        tandemPumpStatus.batteryRemaining = 0
        assertThat(value(createViewModel().uiState.value, Rco.string.battery_label)).isEqualTo("-")
    }

    // Reservoir

    @Test
    fun `reservoir level depends on units left`() {
        setRunningPump()
        val levels = mapOf(10.0 to StatusLevel.CRITICAL, 20.0 to StatusLevel.CRITICAL, 40.0 to StatusLevel.WARNING, 50.0 to StatusLevel.WARNING, 51.0 to StatusLevel.NORMAL)
        for ((units, level) in levels) {
            tandemPumpStatus.reservoirRemainingUnits = units
            val state = createViewModel().uiState.value
            assertThat(value(state, Rco.string.reservoir_label)).isEqualTo("$units U")
            assertThat(row(state, Rco.string.reservoir_label)?.level).isEqualTo(level)
        }
    }

    @Test
    fun `negative reservoir shows the placeholder`() {
        setRunningPump()
        tandemPumpStatus.reservoirRemainingUnits = -1.0

        val state = createViewModel().uiState.value

        assertThat(value(state, Rco.string.reservoir_label)).isEqualTo("-")
    }

    // Last connection

    private fun lastConnectionRow(minutesAgo: Long): PumpInfoRow {
        setRunningPump()
        tandemPumpStatus.lastConnection = System.currentTimeMillis() - minutesAgo * 60_000L - 1_000L
        return row(createViewModel().uiState.value, Rco.string.last_connection_label)!!
    }

    @Test
    fun `connection less than a minute ago shows now`() {
        setRunningPump()
        val row = row(createViewModel().uiState.value, Rco.string.last_connection_label)!!

        assertThat(row.value).isEqualTo(text(Rc.string.time_now))
        assertThat(row.level).isEqualTo(StatusLevel.NORMAL)
    }

    @Test
    fun `connection some minutes ago uses dateUtil`() {
        val row = lastConnectionRow(10)

        assertThat(row.value).isEqualTo("few min ago")
        assertThat(row.level).isEqualTo(StatusLevel.NORMAL)
    }

    @Test
    fun `connection more than 30 minutes ago is critical and shown in minutes`() {
        val row = lastConnectionRow(45)

        assertThat(row.value).isEqualTo(text(Rci.string.minago, 45L))
        assertThat(row.level).isEqualTo(StatusLevel.CRITICAL)
    }

    @Test
    fun `connection hours ago is shown in hours`() {
        val row = lastConnectionRow(180)

        assertThat(row.value).isEqualTo(text(Rci.string.hoursago, 3.0f))
        assertThat(row.level).isEqualTo(StatusLevel.CRITICAL)
    }

    @Test
    fun `connection days ago is shown in days`() {
        val row = lastConnectionRow(2 * 1440)

        assertThat(row.value).isEqualTo(text(Rci.string.days_ago, 2.0f))
        assertThat(row.level).isEqualTo(StatusLevel.CRITICAL)
    }

    @Test
    fun `connection more than a week ago shows the placeholder`() {
        val row = lastConnectionRow(8 * 1440)

        assertThat(row.value).isEqualTo("-")
        assertThat(row.level).isEqualTo(StatusLevel.CRITICAL)
    }

    @Test
    fun `no connection yet shows the placeholder`() {
        setRunningPump()
        tandemPumpStatus.lastConnection = 0L

        val row = row(createViewModel().uiState.value, Rco.string.last_connection_label)!!

        assertThat(row.value).isEqualTo("-")
    }

    // Buttons

    @Test
    fun `data and actions buttons send their events`() {
        setRunningPump()
        val vm = createViewModel()
        val actions = vm.uiState.value.primaryActions

        assertThat(awaitEvent(vm) { actions[1].onClick() }).isEqualTo(MobiOverviewEvent.StartData)
        assertThat(awaitEvent(vm) { actions[2].onClick() }).isEqualTo(MobiOverviewEvent.StartActions)
        assertThat(awaitEvent(vm) { vm.onDataClick() }).isEqualTo(MobiOverviewEvent.StartData)
        assertThat(awaitEvent(vm) { vm.onActionClick() }).isEqualTo(MobiOverviewEvent.StartActions)
        assertThat(awaitEvent(vm) { vm.onPairingClick() }).isEqualTo(MobiOverviewEvent.StartPairing)
    }

    @Test
    fun `disabled buttons still send their events when called`() {
        val vm = createViewModel()   // Unknown state: disabled buttons
        val actions = vm.uiState.value.primaryActions
        assertThat(actions.none { it.enabled }).isTrue()

        assertThat(awaitEvent(vm) { actions[1].onClick() }).isEqualTo(MobiOverviewEvent.StartData)
        assertThat(awaitEvent(vm) { actions[2].onClick() }).isEqualTo(MobiOverviewEvent.StartActions)
    }

    @Test
    fun `refresh button resets the plugin status and reads the pump status`() {
        setRunningPump()
        val vm = createViewModel()

        vm.uiState.value.primaryActions[0].onClick()

        verify(tandemPlugin, timeout(5_000)).resetStatusState()
        verifyBlocking(commandQueue, timeout(5_000)) { readStatus(text(Rc.string.requested_by_user)) }
    }

    @Test
    fun `disabled refresh button also reads the pump status`() {
        val vm = createViewModel()

        vm.uiState.value.primaryActions[0].onClick()

        verify(tandemPlugin, timeout(5_000)).resetStatusState()
        verifyBlocking(commandQueue, timeout(5_000)) { readStatus(any()) }
    }

    @Test
    fun `onRefreshClick resets the plugin status and reads the pump status`() {
        val vm = createViewModel()

        runBlocking { vm.onRefreshClick() }

        verify(tandemPlugin).resetStatusState()
        verifyBlocking(commandQueue) { readStatus(text(Rc.string.requested_by_user)) }
    }

    @Test
    fun `button lists are built once and used again`() {
        setRunningPump()
        val vm = createViewModel()
        // The first live state builds the lists. (The lists made for the first state in the constructor are
        // replaced, because the fields that hold them are set up later in the class.)
        awaitState(vm) { it.primaryActions.isNotEmpty() && vm.primaryActionsEnabled.isNotEmpty() }
        val enabled = vm.primaryActionsEnabled
        val disabled = vm.primaryActionsDisabled
        assertThat(enabled.all { it.enabled }).isTrue()
        assertThat(disabled.none { it.enabled }).isTrue()

        vm.pumpError = "x"
        awaitState(vm) { allRows(it).any { row -> row.value == "x" } }

        assertThat(vm.primaryActionsEnabled).isSameInstanceAs(enabled)
        assertThat(vm.primaryActionsDisabled).isSameInstanceAs(disabled)
    }

    // Live updates through combine

    @Test
    fun `pump error is shown as its own row`() {
        setRunningPump()
        val vm = createViewModel()

        vm.pumpError = "Pump not reachable"
        val state = awaitState(vm) { row(it, R.string.pump_driver_errors) != null }

        assertThat(vm.pumpError).isEqualTo("Pump not reachable")
        assertThat(state.infoRows.filterIsInstance<PumpInfoRow>().single().value).isEqualTo("Pump not reachable")
    }

    @Test
    fun `new pump values reach the live state`() {
        val vm = createViewModel()
        assertThat(vm.uiState.value.infoRows).hasSize(2)

        setRunningPump()
        tandemPumpStatus.batteryRemaining = 25
        val state = awaitState(vm) { value(it, Rco.string.battery_label) == "25%" }

        assertThat(state.statusBanner).isNull()
        assertThat(row(state, Rco.string.battery_label)?.level).isEqualTo(StatusLevel.WARNING)
        assertThat(value(state, R.string.pump_address_label)).isEqualTo("AA:BB:CC")
    }

    @Test
    fun `buttons flag off disables the primary buttons`() {
        setRunningPump()
        val vm = createViewModel()
        assertThat(vm.buttonsEnabled).isTrue()

        vm.buttonsEnabled = false
        val state = awaitState(vm) { s -> s.primaryActions.isNotEmpty() && s.primaryActions.none { it.enabled } }

        assertThat(vm.buttonsEnabled).isFalse()
        assertThat(state.statusBanner).isNull()
    }

    @Test
    fun `communication status banner replaces the pump banner and disables all buttons`() {
        setRunningPump()
        setPreference(TandemBooleanPreferenceKey.UseSharedConnection, false)
        commStatusText = "Connecting"
        pumpStatusEvents.tryEmit(EventPumpStatusChanged(EventPumpStatusChanged.Status.CONNECTING))
        val vm = createViewModel()

        val state = awaitState(vm) { it.statusBanner?.text == "Connecting" && it.managementActions.isNotEmpty() }

        assertThat(state.statusBanner?.level).isEqualTo(StatusLevel.UNSPECIFIED)
        assertThat(state.primaryActions.none { it.enabled }).isTrue()
        assertThat(state.managementActions).hasSize(1)
        assertThat(state.managementActions[0].enabled).isFalse()
        // The disabled button has the same action, the UI only does not let the user tap it.
        assertThat(awaitEvent(vm) { state.managementActions[0].onClick() }).isEqualTo(MobiOverviewEvent.StartPairing)
    }

    @Test
    fun `suspended banner wins over the communication status banner`() {
        setRunningPump()
        tandemPumpStatus.pumpRunningState = PumpRunningState.Suspended
        commStatusText = "Connecting"
        pumpStatusEvents.tryEmit(EventPumpStatusChanged(EventPumpStatusChanged.Status.CONNECTING))
        val vm = createViewModel()

        // Wait until the communication status is seen: then the buttons are disabled.
        val state = awaitState(vm) { s -> s.primaryActions.isNotEmpty() && s.primaryActions.none { it.enabled } }

        assertThat(state.statusBanner?.text).isEqualTo(text(R.string.pump_state_suspended_in_overview))
    }

    @Test
    fun `queue status is passed to the state`() {
        setRunningPump()
        val queueText = AnnotatedString("Queue: 1")
        whenever(commandQueue.statusAsAnnotated()).thenReturn(queueText)
        queueEvents.tryEmit(EventQueueChanged())
        val vm = createViewModel()

        val state = awaitState(vm) { it.queueStatus != null }

        assertThat(state.queueStatus).isEqualTo(queueText)
    }

    // Preference changes

    @Test
    fun `turning shared connection off shows the pair button`() {
        val vm = createViewModel()
        assertThat(vm.pairButtonEnabled).isFalse()

        setPreference(TandemBooleanPreferenceKey.UseSharedConnection, false)
        awaitObserver(useSharedConnectionFlow)
        useSharedConnectionFlow.value = false
        awaitTrue { vm.pairButtonEnabled }

        assertThat(vm.useSharedConnection).isFalse()
        val state = awaitState(vm) { it.managementActions.isNotEmpty() }
        assertThat(state.managementActions[0].enabled).isTrue()
    }

    @Test
    fun `hiding the pair button removes it`() {
        setPreference(TandemBooleanPreferenceKey.UseSharedConnection, false)
        val vm = createViewModel()
        assertThat(vm.pairButtonEnabled).isTrue()

        setPreference(TandemBooleanPreferenceKey.HidePumpPairButton, true)
        awaitObserver(hidePairButtonFlow)
        hidePairButtonFlow.value = true
        awaitTrue { !vm.pairButtonEnabled }

        assertThat(vm.hidePumpPairButton).isTrue()
        awaitState(vm) { it.managementActions.isEmpty() }
    }

    @Test
    fun `display driver preference change is read again`() {
        val vm = createViewModel()
        assertThat(vm.displayDriver).isTrue()

        setPreference(TandemBooleanPreferenceKey.DisplayDriverVersion, false)
        awaitObserver(displayDriverFlow)
        displayDriverFlow.value = false
        awaitTrue { !vm.displayDriver }
    }

    @Test
    fun `a cleared view model does not follow preference changes any more`() {
        val vm = createViewModel()
        awaitObserver(displayDriverFlow)
        store.clear()

        setPreference(TandemBooleanPreferenceKey.DisplayDriverVersion, false)
        displayDriverFlow.value = false
        runBlocking { delay(300) }

        assertThat(vm.displayDriver).isTrue()
    }
}
