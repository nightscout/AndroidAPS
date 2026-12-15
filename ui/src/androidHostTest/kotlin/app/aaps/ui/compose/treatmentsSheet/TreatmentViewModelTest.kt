package app.aaps.ui.compose.treatmentsSheet

import app.aaps.core.data.iob.InMemoryGlucoseValue
import app.aaps.core.interfaces.aps.AutosensDataStore
import app.aaps.core.interfaces.aps.Loop
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.InitProgress
import app.aaps.core.interfaces.constraints.ConstraintsChecker
import app.aaps.core.interfaces.iob.IobCobCalculator
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.pump.PumpWithConcentration
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventRefreshOverview
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.objects.constraints.ConstraintObject
import app.aaps.core.objects.wizard.QuickWizard
import app.aaps.core.objects.wizard.QuickWizardEntry
import app.aaps.core.objects.wizard.QuickWizardMode
import app.aaps.core.ui.CoreUiStrings
import app.aaps.ui.compose.navigation.ElementAvailability
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.MockitoAnnotations
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class)
internal class TreatmentViewModelTest {

    @Mock private lateinit var rh: ResourceHelper
    @Mock private lateinit var preferences: Preferences
    @Mock private lateinit var activePlugin: ActivePlugin
    @Mock private lateinit var config: Config
    @Mock private lateinit var profileFunction: ProfileFunction
    @Mock private lateinit var loop: Loop
    @Mock private lateinit var iobCobCalculator: IobCobCalculator
    @Mock private lateinit var constraintChecker: ConstraintsChecker
    @Mock private lateinit var quickWizard: QuickWizard
    @Mock private lateinit var rxBus: RxBus
    @Mock private lateinit var aapsLogger: AAPSLogger
    @Mock private lateinit var elementAvailability: ElementAvailability

    private lateinit var sut: TreatmentViewModel
    private val dispatcher = StandardTestDispatcher()
    private val initProgress = MutableStateFlow(InitProgress())

    @BeforeEach
    fun setUp() {
        MockitoAnnotations.openMocks(this)
        // StandardTestDispatcher defers the init{}-launched refreshState() coroutine (no advanceUntilIdle),
        // so construction stays clean and we assert the default uiState. The cold flow chains built in
        // setupEventListeners() (merge of preferences.observe(...).drop(1) + quickWizard.changes +
        // rxBus.toFlow(...)) are evaluated synchronously, so each source flow must be non-null.
        Dispatchers.setMain(dispatcher)
        whenever(preferences.observe(BooleanKey.OverviewShowCgmButton)).thenReturn(MutableStateFlow(false))
        whenever(preferences.observe(BooleanKey.OverviewShowCalibrationButton)).thenReturn(MutableStateFlow(false))
        whenever(preferences.observe(BooleanKey.OverviewShowTreatmentButton)).thenReturn(MutableStateFlow(false))
        whenever(preferences.observe(BooleanKey.OverviewShowInsulinButton)).thenReturn(MutableStateFlow(false))
        whenever(preferences.observe(BooleanKey.OverviewShowCarbsButton)).thenReturn(MutableStateFlow(false))
        whenever(preferences.observe(BooleanKey.OverviewShowWizardButton)).thenReturn(MutableStateFlow(false))
        whenever(preferences.observe(BooleanKey.GeneralSimpleMode)).thenReturn(MutableStateFlow(false))
        whenever(preferences.observe(StringNonKey.MasterCalibrationMode)).thenReturn(MutableStateFlow(""))
        whenever(quickWizard.changes).thenReturn(MutableStateFlow(0))
        whenever(rxBus.toFlow(EventRefreshOverview::class)).thenReturn(emptyFlow())
        // App init as a real flow, with appInitialized derived from it like the real Config does.
        whenever(config.initProgressFlow).thenReturn(initProgress)
        whenever(config.appInitialized).thenAnswer { initProgress.value.done && !initProgress.value.reconfiguring }
        sut = TreatmentViewModel(
            rh, preferences, activePlugin, config, profileFunction, loop, iobCobCalculator,
            constraintChecker, quickWizard, rxBus, aapsLogger, elementAvailability
        )
    }

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `default uiState exposes the data-class defaults before refreshState runs`() {
        val state = sut.uiState.value
        assertThat(state.showTreatment).isTrue()
        assertThat(state.showInsulin).isTrue()
        assertThat(state.showCarbs).isTrue()
        assertThat(state.showCalculator).isTrue()
        assertThat(state.showCgm).isFalse()
        assertThat(state.showCalibration).isFalse()
        assertThat(state.cgmIcon).isNull()
        assertThat(state.showSettingsIcon).isFalse()
        assertThat(state.quickWizardItems).isEmpty()
    }

    /**
     * Before app init completes, activeAPS is null and a profile read now keeps that null. A wizard
     * calculation with it crashed at start ("APS not defined"), even though the wizard item checked
     * appInitialized, because the profile was read before that check. So nothing may be read yet, and
     * the items must be built as soon as init completes, not at some later refresh.
     */
    @Test
    fun `quick wizard waits for app init and is built as soon as it completes`() = runBlocking<Unit> {
        val entry = mock<QuickWizardEntry>()
        whenever(entry.isActive()).thenReturn(true)
        whenever(entry.guid()).thenReturn("lunch")
        whenever(entry.buttonText()).thenReturn("Lunch")
        whenever(entry.mode()).thenReturn(QuickWizardMode.WIZARD)
        whenever(quickWizard.list()).thenReturn(arrayListOf(entry))
        // After init the item is built: with no BG yet it is disabled with that reason.
        whenever(iobCobCalculator.ads).thenReturn(mock())
        whenever(activePlugin.activePump).thenReturn(mock())
        whenever(rh.gs(CoreUiStrings.wizard_no_actual_bg)).thenReturn("No actual BG")

        dispatcher.scheduler.advanceUntilIdle()
        assertThat(sut.uiState.value.quickWizardItems).isEmpty()
        verify(profileFunction, never()).getProfile()

        initProgress.value = InitProgress(done = true)
        dispatcher.scheduler.advanceUntilIdle()

        val item = sut.uiState.value.quickWizardItems.single()
        assertThat(item.guid).isEqualTo("lunch")
        assertThat(item.disabledReason).isEqualTo("No actual BG")
        verify(profileFunction).getProfile()
    }

    // ---- an INSULIN QuickWizard is disabled only when a constraint cut the dose ----

    /**
     * The step is asked of the active pump, in insulin units: U20 insulin on a 0.05 U pump steps by 0.01 U.
     * SafetyPlugin rounds to the same step, so a dose only rounded by it is not a constraint.
     */
    private fun givenInsulinQuickWizard(insulin: Double, afterConstraints: Double) {
        val entry = mock<QuickWizardEntry>()
        whenever(entry.isActive()).thenReturn(true)
        whenever(entry.guid()).thenReturn("bolus")
        whenever(entry.buttonText()).thenReturn("Bolus")
        whenever(entry.mode()).thenReturn(QuickWizardMode.INSULIN)
        whenever(entry.insulin()).thenReturn(insulin)
        whenever(quickWizard.list()).thenReturn(arrayListOf(entry))
        whenever(iobCobCalculator.ads).thenReturn(mock())
        val pump = mock<PumpWithConcentration>()
        whenever(pump.isInitialized()).thenReturn(true)
        whenever(pump.bolusStepSize(any())).thenReturn(0.01)
        whenever(activePlugin.activePump).thenReturn(pump)
        whenever(constraintChecker.applyBolusConstraints(any())).thenReturn(ConstraintObject(afterConstraints, aapsLogger))
        initProgress.value = InitProgress(done = true)
        dispatcher.scheduler.advanceUntilIdle()
    }

    @Test
    fun `an insulin quick wizard rounded to the pump step is enabled`() = runBlocking<Unit> {
        givenInsulinQuickWizard(insulin = 1.235, afterConstraints = 1.23)

        assertThat(sut.uiState.value.quickWizardItems.single().isEnabled).isTrue()
    }

    @Test
    fun `an insulin quick wizard cut by a constraint is disabled`() = runBlocking<Unit> {
        givenInsulinQuickWizard(insulin = 1.235, afterConstraints = 1.0)

        assertThat(sut.uiState.value.quickWizardItems.single().isEnabled).isFalse()
    }

    // ---- the calibration row ----

    /** Calibration is available and a reading is there. What is left is the gate of the row itself. */
    private fun givenCalibrationIsAvailable() {
        val ads = mock<AutosensDataStore>()
        whenever(ads.actualBg()).thenReturn(mock<InMemoryGlucoseValue>())
        whenever(iobCobCalculator.ads).thenReturn(ads)
        whenever(elementAvailability.isAvailable(ElementType.CALIBRATION)).thenReturn(true)
    }

    /**
     * The "show calibration button" setting is not shown on a client. So a master whose source takes calibrations (the
     * Dexcom G7 driver) opens the row there, or the user could never reach it.
     */
    @Test
    fun `on a client the calibration row shows when the master's source takes calibrations`() {
        givenCalibrationIsAvailable()
        whenever(elementAvailability.isCalibrationByMasterSource()).thenReturn(true)

        dispatcher.scheduler.advanceUntilIdle()

        assertThat(sut.uiState.value.showCalibration).isTrue()
    }

    @Test
    fun `the calibration row stays hidden when only the setting could open it and it is off`() {
        givenCalibrationIsAvailable()

        dispatcher.scheduler.advanceUntilIdle()

        assertThat(sut.uiState.value.showCalibration).isFalse()
    }

    @Test
    fun `the calibration row shows with the setting on`() {
        givenCalibrationIsAvailable()
        whenever(preferences.get(BooleanKey.OverviewShowCalibrationButton)).thenReturn(true)

        dispatcher.scheduler.advanceUntilIdle()

        assertThat(sut.uiState.value.showCalibration).isTrue()
    }
}
