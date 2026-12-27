package app.aaps.ui.compose.overview.statusLights

import androidx.lifecycle.viewModelScope
import app.aaps.core.data.model.TDD
import app.aaps.core.data.model.TE
import app.aaps.core.data.pump.defs.PumpDescription
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.nsclient.ProcessedDeviceStatusData
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.pump.PatchPump
import app.aaps.core.interfaces.pump.Pump
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpWithConcentration
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventConfigBuilderChange
import app.aaps.core.interfaces.rx.events.EventInitializationChanged
import app.aaps.core.interfaces.rx.events.EventNsClientStatusUpdated
import app.aaps.core.interfaces.source.BgSource
import app.aaps.core.interfaces.source.CgmSecondSensor
import app.aaps.core.interfaces.source.CgmSecondSensorSwitch
import app.aaps.core.interfaces.source.CgmSensorState
import app.aaps.core.interfaces.source.CgmWarmup
import app.aaps.core.interfaces.source.PromotionRejectReason
import app.aaps.core.interfaces.source.PromotionResult
import app.aaps.core.interfaces.stats.TddCalculator
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.DecimalFormatter
import app.aaps.core.interfaces.utils.TimeDiff
import app.aaps.core.keys.IntKey
import app.aaps.core.keys.IntNonKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.core.ui.compose.StatusLevel
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.MockitoAnnotations
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
internal class StatusViewModelTest {

    @Mock private lateinit var rh: ResourceHelper
    @Mock private lateinit var activePlugin: ActivePlugin
    @Mock private lateinit var profileFunction: ProfileFunction
    @Mock private lateinit var profileUtil: ProfileUtil
    @Mock private lateinit var config: Config
    @Mock private lateinit var persistenceLayer: PersistenceLayer
    @Mock private lateinit var dateUtil: DateUtil
    @Mock private lateinit var rxBus: RxBus
    @Mock private lateinit var preferences: Preferences
    @Mock private lateinit var tddCalculator: TddCalculator
    @Mock private lateinit var decimalFormatter: DecimalFormatter
    @Mock private lateinit var processedDeviceStatusData: ProcessedDeviceStatusData
    @Mock private lateinit var aapsLogger: AAPSLogger

    private val teChanges = MutableSharedFlow<List<TE>>()
    private val reservoir = MutableStateFlow(PumpInsulin(10.0))

    /** Refreshes that have started: each one reads the cannula change once. */
    private val started = AtomicInteger(0)

    /** Refreshes that have written the cannula usage, which is the last thing a refresh does. */
    private val finished = AtomicInteger(0)

    /** Every view model a test built, so [tearDown] can stop them. */
    private val viewModels = mutableListOf<StatusViewModel>()

    @BeforeEach
    fun setUp() {
        MockitoAnnotations.openMocks(this)
        Dispatchers.setMain(UnconfinedTestDispatcher())
        whenever(rxBus.toFlow(EventInitializationChanged::class)).thenReturn(emptyFlow())
        whenever(rxBus.toFlow(EventConfigBuilderChange::class)).thenReturn(emptyFlow())
        whenever(rxBus.toFlow(EventNsClientStatusUpdated::class)).thenReturn(emptyFlow())
        whenever(persistenceLayer.observeChanges(TE::class)).thenReturn(teChanges)
        whenever(persistenceLayer.databaseClearedFlow).thenReturn(emptyFlow())
    }

    /**
     * Stops every view model, and waits for it, before Main is reset. A refresh reads the database on the IO
     * dispatcher and comes back to Main, and the state flow runs on Main too. Work still on its way back when Main was
     * reset crashed there, outside any test, and the next runTest in this JVM failed with UncaughtExceptionsBeforeTest:
     * `ProfileEditorViewModelTest` on CI, 2026-11-26 and 2026-11-27 (this class runs two before it), and
     * `TempBasalViewModelTest` on 2026-12-02.
     */
    @AfterEach
    fun tearDown() {
        // A test that put Main on a virtual clock leaves nobody to run it, and the view models would never end.
        Dispatchers.setMain(UnconfinedTestDispatcher())
        runBlocking { withTimeout(20_000) { viewModels.forEach { it.viewModelScope.coroutineContext.job.cancelAndJoin() } } }
        Dispatchers.resetMain()
    }

    private fun newViewModel(textResolver: TextResolver = rh) = StatusViewModel(
        textResolver, activePlugin, profileFunction, profileUtil, config, persistenceLayer, dateUtil, rxBus, preferences,
        tddCalculator, decimalFormatter, processedDeviceStatusData, aapsLogger
    ).also { viewModels += it }

    @Test
    fun `default uiState has no status items and hidden actions`() {
        val state = newViewModel().uiState.value
        assertThat(state.sensorStatus).isNull()
        assertThat(state.insulinStatus).isNull()
        assertThat(state.showFill).isFalse()
        assertThat(state.showPumpBatteryChange).isFalse()
        assertThat(state.isPatchPump).isFalse()
    }

    /**
     * Every screen collects the state with collectAsStateWithLifecycle, so with the app in the background
     * nobody collects. Then nothing may run: no database reads, no cannula usage, no minute ticker (#5246).
     */
    @Test
    fun `nothing is refreshed while no screen shows the status lights`() = runBlocking<Unit> {
        givenStatusData()
        newViewModel()

        teChanges.emit(emptyList())
        reservoir.value = PumpInsulin(20.0)
        delay(QUIET_MS)

        assertThat(started.get()).isEqualTo(0)
    }

    @Test
    fun `a screen that starts showing the status lights gets one refresh`() = runBlocking<Unit> {
        givenStatusData()
        val viewModel = newViewModel()

        val screen = show(viewModel)
        awaitValue(finished, 1)
        delay(QUIET_MS)

        assertThat(started.get()).isEqualTo(1)
        assertThat(viewModel.uiState.value.cannulaStatus?.level).isEqualTo(USAGE_TEXT)
        screen.cancelAndJoin()
    }

    /**
     * Reservoir and battery are the only pump values the status lights show. A new value refreshes, the
     * same value does not. Pump status events are not used any more: they came many times per
     * connection with nothing changed.
     */
    @Test
    fun `a new reservoir level refreshes, the same level does not`() = runBlocking<Unit> {
        givenStatusData()
        val viewModel = newViewModel()
        val screen = show(viewModel)
        awaitValue(finished, 1)

        reservoir.value = PumpInsulin(10.0)
        delay(QUIET_MS)
        assertThat(started.get()).isEqualTo(1)

        reservoir.value = PumpInsulin(9.5)
        assertThat(awaitValue(finished, 2)).isEqualTo(2)
        screen.cancelAndJoin()
    }

    /**
     * Triggers can come close together. Each refresh used to start its own cannula usage calculation and
     * none was cancelled, so they piled up on the database. Only one may run at a time: a newer refresh
     * cancels the older one.
     */
    @Test
    fun `a new refresh cancels the cannula usage calculation still running`() = runBlocking<Unit> {
        givenStatusData()
        val running = AtomicInteger(0)
        val tddDone = AtomicInteger(0)
        val gate = CompletableDeferred<Unit>()
        whenever(tddCalculator.calculateIntervalWithCachedDays(any(), any(), any())).doSuspendableAnswer {
            running.incrementAndGet()
            try {
                gate.await()
                // Before `running` drops: the test reads this as soon as `running` is 0. Seen on CI as 0 when it came after.
                tddDone.incrementAndGet()
            } finally {
                running.decrementAndGet()
            }
            TDD(timestamp = 0, totalAmount = 12.0)
        }
        val viewModel = newViewModel()
        val screen = show(viewModel)
        assertThat(awaitValue(running, 1)).isEqualTo(1)

        // Three therapy event changes while the calculation is still running. Each must end the one before.
        repeat(3) {
            val before = started.get()
            teChanges.emit(emptyList())
            awaitMore(started, before)
            assertThat(awaitValue(running, 1)).isEqualTo(1)
        }

        gate.complete(Unit)
        assertThat(awaitValue(running, 0)).isEqualTo(0)
        assertThat(tddDone.get()).isEqualTo(1)

        // The last refresh writes the usage once it is back on Main. `running` drops inside the IO hop, before that.
        awaitValue(finished, 1)
        screen.cancelAndJoin()
    }

    // ---- CGM warm-up and second sensor rows ----

    @Test
    fun `a source that reports neither warm-up nor a second sensor gets no extra row`() {
        whenever(activePlugin.activeBgSource).thenReturn(PlainBgSource())
        val viewModel = newViewModel(NameText)

        assertThat(viewModel.buildWarmUpStatus()).isNull()
        assertThat(viewModel.buildSecondSensorStatus()).isNull()
        assertThat(viewModel.canPromoteSecondSensor()).isFalse()
        viewModel.refreshCgmRows()
        assertThat(viewModel.uiState.value).isEqualTo(StatusUiState())
    }

    @Test
    fun `warm-up row counts down to the end time`() {
        val source = givenCgmSource()
        source.warmup(endsAtMs = NOW + 23 * MINUTE_MS, totalMs = 30 * MINUTE_MS)

        val item = newViewModel(NameText).buildWarmUpStatus()

        assertThat(item).isNotNull()
        assertThat(item!!.label).isEqualTo("overview_cgm_warmup_label")
        assertThat(item.age).isEqualTo("format_mins(23)")
        // 7 of the 30 minutes are done.
        assertThat(item.agePercent).isWithin(0.001f).of(7f / 30f)
    }

    @Test
    fun `warm-up row has no bar when the whole length is not known`() {
        val source = givenCgmSource()
        source.warmup(endsAtMs = NOW + 12 * MINUTE_MS, totalMs = null)

        val item = newViewModel(NameText).buildWarmUpStatus()

        assertThat(item!!.age).isEqualTo("format_mins(12)")
        assertThat(item.agePercent).isEqualTo(-1f)
    }

    @Test
    fun `warm-up minutes are rounded up and never read 0 while warming`() {
        val source = givenCgmSource()
        val viewModel = newViewModel(NameText)

        source.warmup(endsAtMs = NOW + 22 * MINUTE_MS + 1_000L)
        assertThat(viewModel.buildWarmUpStatus()!!.age).isEqualTo("format_mins(23)")

        // The end time has passed but the sensor still says warming: no "0 min", it waits.
        source.warmup(endsAtMs = NOW - 1_000L)
        assertThat(viewModel.buildWarmUpStatus()!!.age).isEqualTo("overview_cgm_warmup_waiting")

        source.warmup(endsAtMs = null)
        assertThat(viewModel.buildWarmUpStatus()!!.age).isEqualTo("overview_cgm_warmup_waiting")
    }

    // ---- sensor issue row ----

    @Test
    fun `a sensor that sends no usable value shows a row with the time it began`() {
        val source = givenCgmSource()
        whenever(dateUtil.timeString(NOW - 7 * MINUTE_MS)).thenReturn("14:05")
        source.sensorState.value = CgmSensorState(problemSinceMs = NOW - 7 * MINUTE_MS)
        val viewModel = newViewModel(NameText)

        val item = viewModel.buildSensorProblemStatus()!!

        assertThat(item.label).isEqualTo("overview_cgm_problem_label")
        assertThat(item.age).isEqualTo("overview_cgm_problem_since(14:05)")
        assertThat(item.ageStatus).isEqualTo(StatusLevel.WARNING)
        // It takes the place of the warm-up row
        viewModel.refreshCgmRows()
        assertThat(viewModel.uiState.value.warmUpStatus).isEqualTo(item)
    }

    @Test
    fun `the sensor issue row goes away when the sensor reads again`() {
        val source = givenCgmSource()
        whenever(dateUtil.timeString(any<Long>())).thenReturn("14:05")
        source.sensorState.value = CgmSensorState(problemSinceMs = NOW)
        val viewModel = newViewModel(NameText)
        viewModel.refreshCgmRows()
        assertThat(viewModel.uiState.value.warmUpStatus).isNotNull()

        source.sensorState.value = CgmSensorState()
        viewModel.refreshCgmRows()

        assertThat(viewModel.uiState.value.warmUpStatus).isNull()
    }

    @Test
    fun `a source that reports no sensor problem gets no sensor issue row`() {
        val source = givenCgmSource()
        source.warmup(endsAtMs = NOW + MINUTE_MS)

        assertThat(newViewModel(NameText).buildSensorProblemStatus()).isNull()
    }

    @Test
    fun `a warm-up the source only remembers is shown until its end and not longer`() {
        val source = givenCgmSource()
        val viewModel = newViewModel(NameText)

        // The source connects again during the warm-up. It still knows the end, so the row stays.
        source.warmup(endsAtMs = NOW + 10 * MINUTE_MS, saidBySensor = false)
        assertThat(viewModel.buildWarmUpStatus()!!.age).isEqualTo("format_mins(10)")

        // No sensor said "still warming", so there is nothing to wait for after the end.
        source.warmup(endsAtMs = NOW, saidBySensor = false)
        assertThat(viewModel.buildWarmUpStatus()).isNull()
        source.warmup(endsAtMs = null, saidBySensor = false)
        assertThat(viewModel.buildWarmUpStatus()).isNull()
    }

    @Test
    fun `warm-up row disappears once the warm-up is over`() {
        val source = givenCgmSource()
        val viewModel = newViewModel(NameText)
        source.warmup(endsAtMs = NOW + MINUTE_MS)
        viewModel.refreshCgmRows()
        assertThat(viewModel.uiState.value.warmUpStatus).isNotNull()

        // The source reports nothing any more once the sensor is ready.
        source.sensorState.value = CgmSensorState()
        viewModel.refreshCgmRows()
        assertThat(viewModel.uiState.value.warmUpStatus).isNull()
    }

    @Test
    fun `second sensor row is absent while no second sensor is staged`() {
        givenCgmSource()

        assertThat(newViewModel(NameText).buildSecondSensorStatus()).isNull()
    }

    @Test
    fun `second sensor in warm-up says so and shows its readings`() {
        val source = givenCgmSource()
        source.second(CgmSecondSensor.Phase.WARMUP, readings = 0)

        val item = newViewModel(NameText).buildSecondSensorStatus()!!

        assertThat(item.label).isEqualTo("overview_second_sensor_label")
        assertThat(item.age).isEqualTo("overview_second_sensor_warmup")
        assertThat(item.level).isEqualTo("overview_second_sensor_readings(0)")
        assertThat(item.agePercent).isEqualTo(-1f)
    }

    @Test
    fun `settling second sensor shows whole hours left, rounded up, from the time the source publishes`() {
        val source = givenCgmSource()
        val viewModel = newViewModel(NameText)
        fun settling(remainingMs: Long) =
            source.second(CgmSecondSensor.Phase.SETTLING, readings = 12, startedAtMs = NOW - 4 * HOUR_MS, readyAtMs = NOW + remainingMs)

        // 8 h 5 min left reads 9 h: the wait is not over until it is over.
        settling(8 * HOUR_MS + 5 * MINUTE_MS)
        val item = viewModel.buildSecondSensorStatus()!!
        assertThat(item.age).isEqualTo("overview_second_sensor_ready_in(units_format_hours(9))")
        assertThat(item.level).isEqualTo("overview_second_sensor_readings(12)")
        assertThat(item.agePercent).isWithin(0.001f).of(4f / (4f + 8f + 5f / 60f))

        settling(8 * HOUR_MS)
        assertThat(viewModel.buildSecondSensorStatus()!!.age).isEqualTo("overview_second_sensor_ready_in(units_format_hours(8))")

        // One minute left still reads 1 h, never 0 h.
        settling(MINUTE_MS)
        assertThat(viewModel.buildSecondSensorStatus()!!.age).isEqualTo("overview_second_sensor_ready_in(units_format_hours(1))")

        // A different rule in the source gives a different time here: this screen has no copy of it.
        settling(20 * HOUR_MS)
        assertThat(viewModel.buildSecondSensorStatus()!!.age).isEqualTo("overview_second_sensor_ready_in(units_format_hours(20))")
    }

    @Test
    fun `settling second sensor with no time left waits for readings and does not say ready`() {
        val source = givenCgmSource()
        val viewModel = newViewModel(NameText)

        // The time is over, or the source has no such time.
        for (readyAtMs in listOf(NOW, null)) {
            source.second(CgmSecondSensor.Phase.SETTLING, readyAtMs = readyAtMs)
            assertThat(viewModel.buildSecondSensorStatus()!!.age).isEqualTo("overview_second_sensor_waiting_readings")
            assertThat(viewModel.canPromoteSecondSensor()).isFalse()
        }
    }

    @Test
    fun `a second sensor whose readings the source does not count shows no number`() {
        val source = givenCgmSource()
        source.second(CgmSecondSensor.Phase.SETTLING, readings = null)

        assertThat(newViewModel(NameText).buildSecondSensorStatus()!!.level).isNull()
    }

    /** The user can compare it with the glucose in use. The count says less, so it is shown only before the first value. */
    @Test
    fun `second sensor shows its last value with the time of it`() {
        val source = givenCgmSource()
        whenever(profileUtil.fromMgdlToStringWithUnits(101.0)).thenReturn("5.6 mmol/L")
        whenever(dateUtil.timeString(NOW - 5 * MINUTE_MS)).thenReturn("14:05")
        source.second(CgmSecondSensor.Phase.SETTLING, readings = 12)
        source.sensorState.update { it.copy(secondSensor = it.secondSensor?.copy(lastValueMgdl = 101.0, lastValueAtMs = NOW - 5 * MINUTE_MS)) }

        assertThat(newViewModel(NameText).buildSecondSensorStatus()!!.level).isEqualTo("overview_second_sensor_last_value(5.6 mmol/L,14:05)")
    }

    /** "14:05" of yesterday would look like five minutes ago at 14:10. */
    @Test
    fun `a time of half a day ago or more is shown with its date`() {
        val source = givenCgmSource()
        val old = NOW - 12 * 60 * MINUTE_MS
        whenever(profileUtil.fromMgdlToStringWithUnits(101.0)).thenReturn("5.6 mmol/L")
        whenever(dateUtil.timeString(any<Long>())).thenReturn("14:05")
        whenever(dateUtil.dateAndTimeString(old)).thenReturn("26.12.26 14:05")
        source.second(CgmSecondSensor.Phase.SETTLING, readings = 12)
        val viewModel = newViewModel(NameText)

        for ((at, text) in listOf(old + 1 to "14:05", old to "26.12.26 14:05")) {
            source.sensorState.update { it.copy(problemSinceMs = at, secondSensor = it.secondSensor?.copy(lastValueMgdl = 101.0, lastValueAtMs = at)) }
            assertThat(viewModel.buildSecondSensorStatus()!!.level).isEqualTo("overview_second_sensor_last_value(5.6 mmol/L,$text)")
            assertThat(viewModel.buildSensorProblemStatus()!!.age).isEqualTo("overview_cgm_problem_since($text)")
        }
    }

    @Test
    fun `the closed row says only that there is a second sensor and when it is ready`() {
        val source = givenCgmSource()
        val viewModel = newViewModel(NameText)

        for (phase in CgmSecondSensor.Phase.entries) {
            source.second(phase)
            assertThat(viewModel.buildSecondSensorStatus()!!.compactText)
                .isEqualTo(if (phase == CgmSecondSensor.Phase.READY) "overview_second_sensor_short_ready" else "overview_second_sensor_short")
        }
    }

    /** The BG source of a client is Nightscout: it shows the sensor of the master and cannot switch to it. */
    @Test
    fun `a client shows the second sensor of the master and has no button`() {
        val sensor = CgmSecondSensor(CgmSecondSensor.Phase.READY, switchedByUser = true)
        val source = object : BgSource {
            override val sensorState = MutableStateFlow(CgmSensorState(secondSensor = sensor))
        }
        whenever(activePlugin.activeBgSource).thenReturn(source)
        whenever(dateUtil.now()).thenReturn(NOW)
        val viewModel = newViewModel(NameText)

        viewModel.refreshCgmRows()

        assertThat(viewModel.uiState.value.secondSensorStatus!!.age).isEqualTo("overview_second_sensor_ready")
        assertThat(viewModel.uiState.value.canPromoteSecondSensor).isFalse()
    }

    @Test
    fun `ready second sensor is marked normal, drops the countdown and offers the switch`() {
        val source = givenCgmSource()
        source.second(CgmSecondSensor.Phase.READY, readings = 72, startedAtMs = NOW - 13 * HOUR_MS, readyAtMs = NOW - HOUR_MS)
        val viewModel = newViewModel(NameText)

        viewModel.refreshCgmRows()

        val state = viewModel.uiState.value
        assertThat(state.secondSensorStatus!!.age).isEqualTo("overview_second_sensor_ready")
        assertThat(state.secondSensorStatus.ageStatus).isEqualTo(StatusLevel.NORMAL)
        assertThat(state.secondSensorStatus.agePercent).isEqualTo(-1f)
        assertThat(state.secondSensorStatus.level).isEqualTo("overview_second_sensor_readings(72)")
        assertThat(state.canPromoteSecondSensor).isTrue()
    }

    @Test
    fun `the switch is offered only once the second sensor is ready`() {
        val source = givenCgmSource()
        val viewModel = newViewModel(NameText)

        for (phase in CgmSecondSensor.Phase.entries) {
            source.second(phase)
            viewModel.refreshCgmRows()
            assertThat(viewModel.canPromoteSecondSensor()).isEqualTo(phase == CgmSecondSensor.Phase.READY)
            assertThat(viewModel.uiState.value.canPromoteSecondSensor).isEqualTo(phase == CgmSecondSensor.Phase.READY)
        }
    }

    /** Libre 2: the source takes the second sensor into use by itself when the sensor in use ends. */
    @Test
    fun `a second sensor that the user does not switch to has a row and no button`() {
        val source = givenCgmSource()
        val viewModel = newViewModel(NameText)

        for (phase in CgmSecondSensor.Phase.entries) {
            source.second(phase, switchedByUser = false)
            viewModel.refreshCgmRows()
            assertThat(viewModel.uiState.value.secondSensorStatus).isNotNull()
            assertThat(viewModel.uiState.value.canPromoteSecondSensor).isFalse()
        }
        assertThat(viewModel.uiState.value.secondSensorStatus!!.age).isEqualTo("overview_second_sensor_ready_auto")
        assertThat(viewModel.uiState.value.secondSensorStatus!!.ageStatus).isEqualTo(StatusLevel.NORMAL)
    }

    @Test
    fun `a source with only a warm-up never offers the switch`() {
        val source = givenCgmSource()
        source.warmup(endsAtMs = NOW + MINUTE_MS)
        val viewModel = newViewModel(NameText)

        viewModel.refreshCgmRows()

        assertThat(viewModel.uiState.value.warmUpStatus).isNotNull()
        assertThat(viewModel.uiState.value.secondSensorStatus).isNull()
        assertThat(viewModel.uiState.value.canPromoteSecondSensor).isFalse()
    }

    @Test
    fun `every switch result has its own wording`() {
        val viewModel = newViewModel(NameText)
        val results = listOf(
            PromotionResult.Ok,
            PromotionResult.OkFollowUpFailed(productionIdentityPresent = true),
            PromotionResult.OkFollowUpFailed(productionIdentityPresent = false)
        ) + PromotionRejectReason.entries.map { PromotionResult.Rejected(it) }

        val messages = results.map { viewModel.promotionMessage(it) }

        // One text per result: a user who is refused, or whose switch only half worked, must know why.
        assertThat(messages).containsNoDuplicates()
        assertThat(messages).hasSize(8)
        assertThat(viewModel.promotionMessage(PromotionResult.Ok)).isEqualTo("overview_second_sensor_switch_ok")
    }

    @Test
    fun `the switch asks the source for a normal switch, never an early one, and shows the result`() = runBlocking<Unit> {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val source = givenCgmSource()
        source.second(CgmSecondSensor.Phase.READY)
        source.result = PromotionResult.Rejected(PromotionRejectReason.STAGING_NO_RECENT_GLUCOSE)
        val viewModel = newViewModel(NameText)

        viewModel.promoteSecondSensor()
        val message = withTimeoutOrNull(20_000) {
            while (viewModel.uiState.value.promotionMessage == null) delay(10)
            viewModel.uiState.value.promotionMessage
        }

        assertThat(message).isEqualTo("overview_second_sensor_switch_refused_no_recent_reading")
        assertThat(source.calls).containsExactly(false)
        viewModel.clearPromotionMessage()
        assertThat(viewModel.uiState.value.promotionMessage).isNull()
    }

    @Test
    fun `a switch that throws tells the user to check which sensor is in use`() = runBlocking<Unit> {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val source = givenCgmSource()
        source.second(CgmSecondSensor.Phase.READY)
        source.failure = IllegalStateException("boom")
        val viewModel = newViewModel(NameText)

        viewModel.promoteSecondSensor()
        val message = withTimeoutOrNull(20_000) {
            while (viewModel.uiState.value.promotionMessage == null) delay(10)
            viewModel.uiState.value.promotionMessage
        }

        assertThat(message).isEqualTo("overview_second_sensor_switch_error")
    }

    /**
     * The 10 s tick runs while the card is shown. For a source with no warm-up and no second sensor
     * it must not change anything. Virtual time, and a bounded window: the ticker re-arms itself,
     * so it never goes idle.
     */
    @Test
    fun `the cgm tick leaves the state alone for a source with neither row`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val reads = AtomicInteger(0)
        val plain = PlainBgSource()
        whenever(activePlugin.activeBgSource).thenAnswer { reads.incrementAndGet(); plain }
        givenFullRefreshNeverEnds()
        val viewModel = newViewModel(NameText)
        val emitted = mutableListOf<StatusUiState>()
        backgroundScope.launch { viewModel.uiState.collect { emitted += it } }
        runCurrent()
        val before = viewModel.uiState.value
        val readsBefore = reads.get()

        // Four more ticks (10, 20, 30, 40 s), and still before the 60 s full refresh.
        advanceTimeBy(4 * CGM_TICK_MS)
        runCurrent()

        assertThat(reads.get() - readsBefore).isAtLeast(4)
        assertThat(viewModel.uiState.value).isSameInstanceAs(before)
        assertThat(emitted).containsExactly(StatusUiState())
    }

    @Test
    fun `a warm-up row goes away on the next tick once the source stops reporting it`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val source = givenCgmSource()
        givenFullRefreshNeverEnds()
        source.warmup(endsAtMs = NOW + 10 * MINUTE_MS)
        val viewModel = newViewModel(NameText)
        backgroundScope.launch { viewModel.uiState.collect { } }
        runCurrent()
        assertThat(viewModel.uiState.value.warmUpStatus).isNotNull()

        source.sensorState.value = CgmSensorState()
        advanceTimeBy(CGM_TICK_MS)
        runCurrent()

        assertThat(viewModel.uiState.value.warmUpStatus).isNull()
    }

    @Test
    fun `a second tap while the switch is running does not start another switch`() = runBlocking<Unit> {
        // Not Unconfined: the first switch must really be waiting when the second tap comes.
        val scheduler = TestCoroutineScheduler()
        Dispatchers.setMain(StandardTestDispatcher(scheduler))
        val source = givenCgmSource()
        source.second(CgmSecondSensor.Phase.READY)
        val gate = CompletableDeferred<Unit>()
        source.gate = gate
        val viewModel = newViewModel(NameText)

        viewModel.promoteSecondSensor()
        scheduler.runCurrent()
        withTimeout(20_000) { while (synchronized(source.calls) { source.calls.size } < 1) delay(10) }
        viewModel.promoteSecondSensor()
        scheduler.runCurrent()
        gate.complete(Unit)
        val message = withTimeoutOrNull(20_000) {
            while (viewModel.uiState.value.promotionMessage == null) {
                scheduler.runCurrent()
                delay(10)
            }
            viewModel.uiState.value.promotionMessage
        }

        assertThat(message).isEqualTo("overview_second_sensor_switch_ok")
        assertThat(source.calls).containsExactly(false)
    }

    @Test
    fun `after a successful switch the second sensor row and its button are gone`() = runBlocking<Unit> {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val source = givenCgmSource()
        source.second(CgmSecondSensor.Phase.READY, readings = 72)
        val viewModel = newViewModel(NameText)
        viewModel.refreshCgmRows()
        assertThat(viewModel.uiState.value.secondSensorStatus).isNotNull()
        assertThat(viewModel.uiState.value.canPromoteSecondSensor).isTrue()

        viewModel.promoteSecondSensor()
        val message = withTimeoutOrNull(20_000) {
            while (viewModel.uiState.value.promotionMessage == null) delay(10)
            viewModel.uiState.value.promotionMessage
        }

        assertThat(message).isEqualTo("overview_second_sensor_switch_ok")
        assertThat(viewModel.uiState.value.secondSensorStatus).isNull()
        assertThat(viewModel.uiState.value.canPromoteSecondSensor).isFalse()
    }

    /**
     * The full refresh reads the pump, then the database. Here that read never returns, so the full
     * refresh never writes the state, and only the CGM tick can change it.
     */
    private suspend fun givenFullRefreshNeverEnds() {
        val pump = mock<PumpWithConcentration>()
        whenever(activePlugin.activePump).thenReturn(pump)
        whenever(pump.pumpDescription).thenReturn(PumpDescription())
        whenever(pump.batteryLevel).thenReturn(MutableStateFlow<Int?>(null))
        whenever(pump.reservoirLevel).thenReturn(reservoir)
        whenever(persistenceLayer.getLastTherapyRecordUpToNow(any())).doSuspendableAnswer { awaitCancellation() }
    }

    private fun givenCgmSource(): FakeCgmSource {
        val source = FakeCgmSource()
        whenever(activePlugin.activeBgSource).thenReturn(source)
        whenever(dateUtil.now()).thenReturn(NOW)
        return source
    }

    /** Gives each string its resource name, and the arguments in brackets, so a test reads what was chosen. */
    private object NameText : TextResolver {

        override fun gs(ref: TextRef): String = (ref as TextRef.Named).name
        override fun gs(ref: TextRef, vararg args: Any?): String = gs(ref) + args.joinToString(",", "(", ")")
        override fun gsNotLocalised(ref: TextRef): String = gs(ref)
    }

    private class PlainBgSource : BgSource {

        override val sensorBatteryLevel = -1
    }

    /** A CGM driver that tells about its sensors and can switch to the second one. */
    private class FakeCgmSource : BgSource, CgmSecondSensorSwitch {

        override val sensorBatteryLevel = -1
        override val sensorState = MutableStateFlow(CgmSensorState())

        fun warmup(endsAtMs: Long?, totalMs: Long? = null, saidBySensor: Boolean = true) {
            sensorState.value = CgmSensorState(warmup = CgmWarmup(endsAtMs, totalMs, saidBySensor))
        }

        fun second(
            phase: CgmSecondSensor.Phase,
            readings: Int? = null,
            startedAtMs: Long? = null,
            readyAtMs: Long? = null,
            switchedByUser: Boolean = true,
        ) {
            sensorState.value = CgmSensorState(
                secondSensor = CgmSecondSensor(phase, startedAtMs = startedAtMs, readyAtMs = readyAtMs, readings = readings, switchedByUser = switchedByUser)
            )
        }

        var result: PromotionResult = PromotionResult.Ok
        var failure: Exception? = null
        val calls = mutableListOf<Boolean>()

        /** When set, the switch waits here, so a test can tap again while it is still running. */
        var gate: CompletableDeferred<Unit>? = null

        override suspend fun promoteStagingToProduction(allowEarly: Boolean): PromotionResult {
            synchronized(calls) { calls.add(allowEarly) }
            gate?.await()
            failure?.let { throw it }
            // Like the real source: after a switch there is no second sensor any more.
            if (result == PromotionResult.Ok) sensorState.value = CgmSensorState()
            return result
        }
    }

    /** A CGM source that knows its sensor's lifetime sets the sensor age limits: a 365 sensor is orange in its last month. */
    @Test
    fun `a known sensor lifetime sets the sensor age limits`() = runBlocking<Unit> {
        givenStatusData()
        givenSensorAgeHours(340 * 24)
        whenever(preferences.get(IntNonKey.SensorLifetimeHours)).thenReturn(365 * 24)
        val viewModel = newViewModel()
        val screen = show(viewModel)
        awaitValue(finished, 1)

        assertThat(viewModel.uiState.value.sensorStatus?.ageStatus).isEqualTo(StatusLevel.WARNING)
        assertThat(viewModel.uiState.value.sensorStatus?.agePercent).isWithin(0.001f).of(340f / 365f)
        screen.cancelAndJoin()
    }

    /** With no lifetime known, the limits set in the preferences apply. */
    @Test
    fun `without a sensor lifetime the limits of the preferences apply`() = runBlocking<Unit> {
        givenStatusData()
        givenSensorAgeHours(228)
        whenever(preferences.get(IntKey.OverviewSageWarning)).thenReturn(216)
        whenever(preferences.get(IntKey.OverviewSageCritical)).thenReturn(240)
        val viewModel = newViewModel()
        val screen = show(viewModel)
        awaitValue(finished, 1)

        assertThat(viewModel.uiState.value.sensorStatus?.ageStatus).isEqualTo(StatusLevel.WARNING)
        screen.cancelAndJoin()
    }

    private suspend fun givenSensorAgeHours(hours: Long) {
        val sensorChange = mock<TE>()
        whenever(sensorChange.timestamp).thenReturn(SENSOR_TIME)
        whenever(persistenceLayer.getLastTherapyRecordUpToNow(TE.Type.SENSOR_CHANGE)).thenReturn(sensorChange)
        whenever(dateUtil.now()).thenReturn(SENSOR_TIME + hours * 60 * 60 * 1000L)
    }

    /**
     * The master sends its patch pump's limit with a display override when the reservoir is above what the
     * pump can measure. The client shows it with a "+", as the master does, not as a measured 50 U (#5572).
     */
    @Test
    fun `AAPSClient shows a reservoir above the master's measuring range with a plus`() = runBlocking<Unit> {
        givenStatusData()
        whenever(config.AAPSCLIENT).thenReturn(true)
        whenever(processedDeviceStatusData.pumpData).thenReturn(ProcessedDeviceStatusData.PumpData().apply {
            reservoir = 50.0
            reservoirDisplayOverride = "50+ U"
        })
        // doReturn: whenever(...) would call to0Decimal here, and that call counts as a finished refresh
        doReturn("50").whenever(decimalFormatter).to0Decimal(50.0)
        whenever(rh.gs(eq(CoreUiStrings.value_with_unit), eq("50+"), any())).thenReturn("50+ U")
        val viewModel = newViewModel()

        val screen = show(viewModel)
        awaitValue(finished, 1)

        assertThat(viewModel.uiState.value.insulinStatus?.level).isEqualTo("50+ U")
        screen.cancelAndJoin()
    }

    /** The Patch row's Change starts the driver's own change, when the driver has one. */
    @Test
    fun `the patch row offers the change of a driver that opens its own`() = runBlocking<Unit> {
        givenStatusData()
        whenever(activePlugin.activePumpInternal).thenReturn(mock<Pump>(extraInterfaces = arrayOf(PatchPump::class)))
        val viewModel = newViewModel()

        val screen = show(viewModel)
        awaitValue(finished, 1)

        assertThat(viewModel.uiState.value.showPatchChange).isTrue()
        screen.cancelAndJoin()
    }

    @Test
    fun `a tubed pump has no patch change`() = runBlocking<Unit> {
        givenStatusData()
        whenever(activePlugin.activePumpInternal).thenReturn(mock<Pump>())
        val viewModel = newViewModel()

        val screen = show(viewModel)
        awaitValue(finished, 1)

        assertThat(viewModel.uiState.value.showPatchChange).isFalse()
        screen.cancelAndJoin()
    }

    /** The pump is on the master's phone, so a client cannot open its change. */
    @Test
    fun `a client has no patch change`() = runBlocking<Unit> {
        givenStatusData()
        whenever(config.AAPSCLIENT).thenReturn(true)
        whenever(processedDeviceStatusData.pumpData).thenReturn(ProcessedDeviceStatusData.PumpData())
        whenever(activePlugin.activePumpInternal).thenReturn(mock<Pump>(extraInterfaces = arrayOf(PatchPump::class)))
        val viewModel = newViewModel()

        val screen = show(viewModel)
        awaitValue(finished, 1)

        assertThat(viewModel.uiState.value.showPatchChange).isFalse()
        screen.cancelAndJoin()
    }

    /** Collects the state the way a screen does. */
    private fun CoroutineScope.show(viewModel: StatusViewModel): Job =
        launch(Dispatchers.Unconfined) { viewModel.uiState.collect { } }

    private suspend fun awaitMore(counter: AtomicInteger, than: Int) =
        withTimeout(5_000) { while (counter.get() <= than) delay(10) }

    /**
     * Waits for [counter] to reach [value] and returns what it has then.
     *
     * These waits are real time, not virtual: the test polls a counter that a coroutine on another
     * dispatcher increments. The timeout is only a ceiling, so a generous one costs nothing when the
     * machine is idle and stops the test failing on a busy one - at 2 s it began failing inside the
     * full module suite while still passing on its own, which says nothing about the behaviour under
     * test and everything about how much else was running.
     */
    private suspend fun awaitValue(counter: AtomicInteger, value: Int): Int =
        withTimeoutOrNull(20_000) { while (counter.get() != value) delay(10); counter.get() } ?: counter.get()

    /** Enough for a whole refresh: a cannula change to count from, no profile, no pump battery. */
    private suspend fun givenStatusData() {
        val pump = mock<PumpWithConcentration>()
        whenever(activePlugin.activePump).thenReturn(pump)
        whenever(pump.pumpDescription).thenReturn(PumpDescription())
        whenever(pump.batteryLevel).thenReturn(MutableStateFlow<Int?>(null))
        whenever(pump.reservoirLevel).thenReturn(reservoir)
        val bgSource = mock<BgSource>()
        whenever(activePlugin.activeBgSource).thenReturn(bgSource)
        whenever(bgSource.sensorBatteryLevel).thenReturn(-1)
        whenever(bgSource.sensorState).thenReturn(CgmSensorState.NONE)
        whenever(rh.gs(any<TextRef>())).thenReturn("text")
        whenever(dateUtil.computeDiff(any(), any())).thenReturn(TimeDiff(1, 2, 0, 0, 0, 0, 0))
        val cannulaChange = mock<TE>()
        whenever(cannulaChange.timestamp).thenReturn(1_000L)
        whenever(persistenceLayer.getLastTherapyRecordUpToNow(any())).thenReturn(null)
        whenever(persistenceLayer.getLastTherapyRecordUpToNow(TE.Type.CANNULA_CHANGE)).doSuspendableAnswer {
            started.incrementAndGet()
            cannulaChange
        }
        whenever(tddCalculator.calculateIntervalWithCachedDays(any(), any(), any())).thenReturn(TDD(timestamp = 0, totalAmount = 12.0))
        // Only the cannula usage is formatted here (no profile, so no reservoir level), and it is the last
        // step of a refresh, so this marks the moment a refresh has finished.
        whenever(decimalFormatter.to0Decimal(any<Double>())).thenAnswer {
            finished.incrementAndGet()
            "12"
        }
        whenever(rh.gs(eq(CoreUiStrings.value_with_unit), any(), any())).thenReturn(USAGE_TEXT)
    }

    private companion object {

        const val USAGE_TEXT = "12 U"

        /** When the sensor was inserted */
        const val SENSOR_TIME = 1_000_000_000L

        /** How long a test waits to be sure that something did NOT happen. */
        const val QUIET_MS = 300L

        const val MINUTE_MS = 60_000L
        const val HOUR_MS = 60 * MINUTE_MS

        /** Same period as the CGM tick in [StatusViewModel]. */
        const val CGM_TICK_MS = 10_000L
        const val NOW = 1_700_000_000_000L
    }
}
