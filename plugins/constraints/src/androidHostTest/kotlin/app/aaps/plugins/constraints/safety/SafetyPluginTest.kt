package app.aaps.plugins.constraints.safety

import app.aaps.core.data.model.RM
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.data.pump.defs.PumpDescription
import app.aaps.core.interfaces.aps.Loop
import app.aaps.core.interfaces.bgQualityCheck.BgQualityCheck
import app.aaps.core.interfaces.constraints.ConstraintsChecker
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.iob.GlucoseStatusProvider
import app.aaps.core.interfaces.profiling.Profiler
import app.aaps.core.interfaces.pump.PumpWithConcentration
import app.aaps.core.interfaces.pump.defs.fillFor
import app.aaps.core.interfaces.stats.TddCalculator
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.DoubleKey
import app.aaps.core.keys.IntKey
import app.aaps.core.keys.StringKey
import app.aaps.core.objects.constraints.ConstraintObject
import app.aaps.plugins.aps.openAPSAMA.DetermineBasalAMA
import app.aaps.plugins.aps.openAPSAMA.OpenAPSAMAPlugin
import app.aaps.plugins.aps.openAPSSMB.DetermineBasalSMB
import app.aaps.plugins.aps.openAPSSMB.GlucoseStatusCalculatorSMB
import app.aaps.plugins.aps.openAPSSMB.OpenAPSSMBPlugin
import app.aaps.plugins.constraints.ConstraintsStringsValues
import app.aaps.plugins.source.GlimpPlugin
import app.aaps.shared.tests.TestBaseWithProfile
import app.aaps.shared.tests.TestTubedPump
import app.aaps.shared.tests.generatedTextResolver
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class SafetyPluginTest : TestBaseWithProfile() {

    @Mock lateinit var constraintChecker: ConstraintsChecker
    @Mock lateinit var pumpWithConcentration: PumpWithConcentration
    @Mock lateinit var glimpPlugin: GlimpPlugin
    @Mock lateinit var profiler: Profiler
    @Mock lateinit var persistenceLayer: PersistenceLayer
    @Mock lateinit var glucoseStatusProvider: GlucoseStatusProvider
    @Mock lateinit var bgQualityCheck: BgQualityCheck
    @Mock lateinit var tddCalculator: TddCalculator
    @Mock lateinit var determineBasalAMA: DetermineBasalAMA
    @Mock lateinit var determineBasalSMB: DetermineBasalSMB
    @Mock lateinit var loop: Loop

    /**
     * Real English for every reason these plugins build, so the sentences asserted below are the ones the
     * user reads. `:shared:tests` cannot see this module, so the generated map is handed over here.
     */
    private val text = generatedTextResolver("constraints" to ConstraintsStringsValues::textOf)

    private lateinit var safetyPlugin: SafetyPlugin
    private lateinit var openAPSAMAPlugin: OpenAPSAMAPlugin
    private lateinit var openAPSSMBPlugin: OpenAPSSMBPlugin

    private val pumpDescription = PumpDescription()

    @BeforeEach
    fun prepare() {
        // Mock persistenceLayer for OpenAPSSMBPlugin.onStart()
        runTest {
            whenever(persistenceLayer.getApsResults(any(), any())).thenReturn(emptyList())
        }


        whenever(activePlugin.activePump).thenReturn(pumpWithConcentration)
        whenever(pumpWithConcentration.pumpDescription).thenReturn(pumpDescription)
        // The step is the interface default, read from the description above. A plain mock would answer 0.0.
        whenever(pumpWithConcentration.bolusStepSize(any())).thenCallRealMethod()
        whenever(config.APS).thenReturn(true)
        safetyPlugin = SafetyPlugin(aapsLogger, text, preferences, constraintChecker, activePlugin, hardLimits, config, persistenceLayer, dateUtil, notificationManager, decimalFormatter)
        openAPSSMBPlugin =
            OpenAPSSMBPlugin(
                aapsLogger, rxBus, constraintChecker, text, profileFunction, profileUtil, config, activePlugin, iobCobCalculator,
                hardLimits, preferences, dateUtil, processedTbrEbData, persistenceLayer, glucoseStatusProvider, tddCalculator, bgQualityCheck,
                notificationManager, determineBasalSMB, profiler, GlucoseStatusCalculatorSMB(aapsLogger, iobCobCalculator, dateUtil, decimalFormatter, deltaCalculator), { apsResultProvider() }, ch,
                fabricPrivacy, smbSwitch
            )
        openAPSAMAPlugin =
            OpenAPSAMAPlugin(
                aapsLogger, rxBus, constraintChecker, text, config, profileFunction, activePlugin, iobCobCalculator, processedTbrEbData,
                hardLimits, dateUtil, persistenceLayer, glucoseStatusProvider, preferences, determineBasalAMA,
                GlucoseStatusCalculatorSMB(aapsLogger, iobCobCalculator, dateUtil, decimalFormatter, deltaCalculator), { apsResultProvider() }, ch, fabricPrivacy, mock()
            )
    }

    @Test
    fun pumpDescriptionShouldLimitLoopInvocation() {
        pumpDescription.isTempBasalCapable = false
        val c = safetyPlugin.isLoopInvocationAllowed(ConstraintObject(true, aapsLogger))
        assertThat(c.getReasons()).isEqualTo("Safety: Pump is not temp basal capable")
        assertThat(c.value()).isFalse()
    }

    @Test
    fun disabledEngineeringModeShouldLimitClosedLoop() = runTest {
        whenever(loop.runningMode()).thenReturn(RM.Mode.CLOSED_LOOP)
        whenever(config.isEngineeringModeOrRelease()).thenReturn(false)
        val c = safetyPlugin.isClosedLoopAllowed(ConstraintObject(true, aapsLogger))
        assertThat(c.getReasons()).contains("Running dev version. Closed loop is disabled.")
        assertThat(c.value()).isFalse()
    }

    @Test
    fun notEnabledSMBInPreferencesDisablesSMB() = runTest {
        whenever(preferences.get(BooleanKey.ApsUseSmb)).thenReturn(false)
        whenever(constraintChecker.isClosedLoopAllowed(anyOrNull())).thenReturn(ConstraintObject(true, aapsLogger))
        val c = openAPSSMBPlugin.isSMBModeEnabled(ConstraintObject(true, aapsLogger))
        assertThat(c.getReasons()).contains("SMB disabled in preferences")
        assertThat(c.value()).isFalse()
    }

    /** #5817: the user chose open loop, and nothing forbids closed loop */
    @Test
    fun chosenOpenLoopPreventsSMB() = runTest {
        whenever(constraintChecker.isClosedLoopAllowed()).thenReturn(ConstraintObject(true, aapsLogger))
        whenever(persistenceLayer.getRunningModeActiveAt(any())).thenReturn(RM(timestamp = 0, mode = RM.Mode.OPEN_LOOP, duration = 0))
        val c = safetyPlugin.isSMBModeEnabled(ConstraintObject(true, aapsLogger))
        assertThat(c.getReasons()).contains("SMB not allowed in open loop mode")
        assertThat(c.value()).isFalse()
    }

    @Test
    fun closedLoopAndLgsAllowSMB() = runTest {
        whenever(constraintChecker.isClosedLoopAllowed()).thenReturn(ConstraintObject(true, aapsLogger))
        for (mode in listOf(RM.Mode.CLOSED_LOOP, RM.Mode.CLOSED_LOOP_LGS)) {
            whenever(persistenceLayer.getRunningModeActiveAt(any())).thenReturn(RM(timestamp = 0, mode = mode, duration = 0))
            assertThat(safetyPlugin.isSMBModeEnabled(ConstraintObject(true, aapsLogger)).value()).isTrue()
        }
    }

    /** Else the user could not change from open loop to closed loop */
    @Test
    fun chosenOpenLoopDoesNotForbidClosedLoop() = runTest {
        whenever(config.isEngineeringModeOrRelease()).thenReturn(true)
        whenever(pumpWithConcentration.isFakingTempsByExtendedBoluses).thenReturn(true)
        whenever(persistenceLayer.getRunningModeActiveAt(any())).thenReturn(RM(timestamp = 0, mode = RM.Mode.OPEN_LOOP, duration = 0))
        assertThat(safetyPlugin.isClosedLoopAllowed(ConstraintObject(true, aapsLogger)).value()).isTrue()
    }

    @Test
    fun forbiddenClosedLoopPreventsSMB() = runTest {
        whenever(preferences.get(BooleanKey.ApsUseSmb)).thenReturn(true)
        whenever(constraintChecker.isClosedLoopAllowed()).thenReturn(ConstraintObject(false, aapsLogger))
        val c = safetyPlugin.isSMBModeEnabled(ConstraintObject(true, aapsLogger))
        assertThat(c.getReasons()).contains("SMB not allowed in open loop mode")
        assertThat(c.value()).isFalse()
    }

    @Test
    fun bgSourceShouldPreventSMBAlways() = runTest {
        whenever(persistenceLayer.isAdvancedFilteringSupported()).thenReturn(false)
        val c = safetyPlugin.isAdvancedFilteringEnabled(ConstraintObject(true, aapsLogger))
        // A plain apostrophe. `strings.xml` writes it `\'` because AAPT needs the escape, and the old stub
        // repeated the escape into the expected value - so the test asserted text no user ever saw.
        assertThat(c.getReasons()).isEqualTo("Safety: SMB always and after carbs disabled because active BG source doesn't support advanced filtering")
        assertThat(c.value()).isFalse()
    }

    @Test
    fun basalRateShouldBeLimited() {
        whenever(preferences.get(DoubleKey.ApsMaxBasal)).thenReturn(1.0)
        whenever(preferences.get(DoubleKey.ApsMaxCurrentBasalMultiplier)).thenReturn(4.0)
        whenever(preferences.get(DoubleKey.ApsMaxDailyMultiplier)).thenReturn(3.0)
        whenever(preferences.get(StringKey.SafetyAge)).thenReturn("child")
        val c = ConstraintObject(Double.MAX_VALUE, aapsLogger)
        safetyPlugin.applyBasalConstraints(c, validProfile)
        assertThat(c.value()).isWithin(0.01).of(2.0)
        assertThat(c.getReasons()).isEqualTo(
            """
    Safety: Limiting max basal rate to 2.00 U/h because of hard limit
    """.trimIndent()
        )
        assertThat(c.getMostLimitedReasons()).isEqualTo("Safety: Limiting max basal rate to 2.00 U/h because of hard limit")
    }

    @Test
    fun doNotAllowNegativeBasalRate() {
        whenever(preferences.get(StringKey.SafetyAge)).thenReturn("child")
        val d = ConstraintObject(-0.5, aapsLogger)
        safetyPlugin.applyBasalConstraints(d, validProfile)
        assertThat(d.value()).isWithin(0.01).of(0.0)
        assertThat(d.getReasons()).isEqualTo(
            "Safety: Limiting max basal rate to 0.00 U/h because of it must be positive value"
        )
    }

    @Test
    fun percentBasalRateShouldBeLimited() {
        // No limit by default
        whenever(preferences.get(DoubleKey.ApsMaxBasal)).thenReturn(1.0)
        whenever(preferences.get(DoubleKey.ApsMaxCurrentBasalMultiplier)).thenReturn(4.0)
        whenever(preferences.get(DoubleKey.ApsMaxDailyMultiplier)).thenReturn(3.0)
        whenever(preferences.get(StringKey.SafetyAge)).thenReturn("child")
        val i = ConstraintObject(Int.MAX_VALUE, aapsLogger)
        safetyPlugin.applyBasalPercentConstraints(i, validProfile)
        assertThat(i.value()).isEqualTo(200)
        assertThat(i.getReasons()).isEqualTo(
            """
Safety: Percent rate 2147483647% recalculated to 21474836.47 U/h with current basal 1.00 U/h
Safety: Limiting max basal rate to 2.00 U/h because of hard limit
Safety: Limiting max percent rate to 200% because of pump limit
    """.trimIndent()
        )
        assertThat(i.getMostLimitedReasons()).isEqualTo(
            "Safety: Limiting max percent rate to 200% because of pump limit"
        )
    }

    @Test
    fun percentBasalShouldBeLimitedBySMB() {
        // No limit by default
        whenever(preferences.get(DoubleKey.ApsMaxBasal)).thenReturn(1.0)
        whenever(preferences.get(DoubleKey.ApsMaxCurrentBasalMultiplier)).thenReturn(4.0)
        whenever(preferences.get(DoubleKey.ApsMaxDailyMultiplier)).thenReturn(3.0)
        whenever(preferences.get(StringKey.SafetyAge)).thenReturn("child")
        runBlocking { openAPSSMBPlugin.setPluginEnabledDirectly(PluginType.APS, true) }
        val i = ConstraintObject(Double.MAX_VALUE, aapsLogger)
        openAPSSMBPlugin.applyBasalConstraints(i, validProfile)
        assertThat(i.value()).isWithin(0.01).of(1.0)
        assertThat(i.getReasons()).isEqualTo(
            """
            OpenAPSSMB: Limiting max basal rate to 1.00 U/h because of max value in preferences
            OpenAPSSMB: Limiting max basal rate to 4.00 U/h because of max basal multiplier
            OpenAPSSMB: Limiting max basal rate to 3.00 U/h because of max daily basal multiplier
            """.trimIndent()
        )
        assertThat(i.getMostLimitedReasons()).isEqualTo("OpenAPSSMB: Limiting max basal rate to 1.00 U/h because of max value in preferences")
    }

    @Test
    fun doNotAllowNegativePercentBasalRate() {
        whenever(preferences.get(StringKey.SafetyAge)).thenReturn("child")
        val i = ConstraintObject(-22, aapsLogger)
        safetyPlugin.applyBasalPercentConstraints(i, validProfile)
        assertThat(i.value()).isEqualTo(0)
        assertThat(i.getReasons()).isEqualTo(
            """
    Safety: Percent rate -22% recalculated to -0.22 U/h with current basal 1.00 U/h
    Safety: Limiting max basal rate to 0.00 U/h because of it must be positive value
    Safety: Limiting max percent rate to 0% because of pump limit
    """.trimIndent()
        )
        assertThat(i.getMostLimitedReasons()).isEqualTo("Safety: Limiting max percent rate to 0% because of pump limit")
    }

    @Test
    fun bolusAmountShouldBeLimited() {
        whenever(preferences.get(DoubleKey.SafetyMaxBolus)).thenReturn(3.0)
        whenever(preferences.get(StringKey.SafetyAge)).thenReturn("child")
        val d = safetyPlugin.applyBolusConstraints(ConstraintObject(Double.MAX_VALUE, aapsLogger))
        assertThat(d.value()).isWithin(0.01).of(3.0)
        assertThat(d.getReasons()).isEqualTo(
            """
    Safety: Limiting bolus to 3.0 U because of max value in preferences
    Safety: Limiting bolus to 5.0 U because of hard limit
    """.trimIndent()
        )
        assertThat(d.getMostLimitedReasons()).isEqualTo("Safety: Limiting bolus to 3.0 U because of max value in preferences")
    }

    @Test
    fun bolusIsFlooredToStepNotRoundedAboveLimit() {
        // Cap 2.27 U (not a multiple of the 0.1 bolus step): round-to-nearest would give 2.3 U,
        // exceeding the limit. Floor must give 2.2 U.
        whenever(preferences.get(DoubleKey.SafetyMaxBolus)).thenReturn(2.27)
        whenever(preferences.get(StringKey.SafetyAge)).thenReturn("child")
        val d = safetyPlugin.applyBolusConstraints(ConstraintObject(Double.MAX_VALUE, aapsLogger))
        assertThat(d.value()).isWithin(0.001).of(2.2)
    }

    @Test
    fun bolusIsFlooredToTheStepThePumpReported() {
        // #946: a Dana RS set to a 0.1 U step. The pump type says 0.05 U, the description says 0.1 U.
        whenever(preferences.get(DoubleKey.SafetyMaxBolus)).thenReturn(3.0)
        whenever(preferences.get(StringKey.SafetyAge)).thenReturn("child")
        pumpDescription.fillFor(TestTubedPump).bolusStep = 0.1
        val d = safetyPlugin.applyBolusConstraints(ConstraintObject(1.55, aapsLogger))
        assertThat(d.value()).isWithin(0.001).of(1.5)
    }

    @Test
    fun bolusIsFlooredToTheStepInInsulinUnits() {
        // A bolus is in insulin units, so the step comes from the active pump, which converts the pump's step:
        // U20 insulin on a 0.05 U pump steps by 0.01 U. On the step of the pump itself 1.23 would become 1.2,
        // and the wizard (which compares with 0.01) would call that rounding a constraint.
        whenever(preferences.get(DoubleKey.SafetyMaxBolus)).thenReturn(3.0)
        whenever(preferences.get(StringKey.SafetyAge)).thenReturn("child")
        // doReturn: the setup made bolusStepSize call the real method, which whenever() would run.
        doReturn(0.01).whenever(pumpWithConcentration).bolusStepSize(any())
        testPumpPlugin.pumpDescription = PumpDescription().fillFor(TestTubedPump)
        val d = safetyPlugin.applyBolusConstraints(ConstraintObject(1.23, aapsLogger))
        assertThat(d.value()).isWithin(0.001).of(1.23)
    }

    @Test
    fun percentRateIsLimitedByTheMaxPercentInTheDescription() {
        // The description is the truth, not the pump type behind it (GENERIC_AAPS allows 500 %).
        whenever(preferences.get(DoubleKey.ApsMaxBasal)).thenReturn(1.0)
        whenever(preferences.get(DoubleKey.ApsMaxCurrentBasalMultiplier)).thenReturn(4.0)
        whenever(preferences.get(DoubleKey.ApsMaxDailyMultiplier)).thenReturn(3.0)
        whenever(preferences.get(StringKey.SafetyAge)).thenReturn("child")
        pumpDescription.tempBasalStyle = PumpDescription.PERCENT
        pumpDescription.maxTempPercent = 150
        val i = ConstraintObject(Int.MAX_VALUE, aapsLogger)
        safetyPlugin.applyBasalPercentConstraints(i, validProfile)
        assertThat(i.value()).isEqualTo(150)
        // A percent limit, said in percent - it used to be "Limiting max basal rate to 150.00 U/h".
        assertThat(i.getMostLimitedReasons()).isEqualTo("Safety: Limiting max percent rate to 150% because of pump limit")
    }

    @Test
    fun extendedBolusIsFlooredToTheStepInTheDescription() {
        // The description of the active pump is in insulin units: a 0.1 U step at U200 is 0.2 here.
        // The pump type behind it (GENERIC_AAPS) says 0.05 U, which would give 1.55.
        whenever(preferences.get(DoubleKey.SafetyMaxBolus)).thenReturn(10.0)
        whenever(preferences.get(StringKey.SafetyAge)).thenReturn("adult")
        pumpDescription.extendedBolusStep = 0.2
        val d = safetyPlugin.applyExtendedBolusConstraints(ConstraintObject(1.55, aapsLogger))
        assertThat(d.value()).isWithin(0.001).of(1.4)
    }

    @Test
    fun extendedBolusIsLimitedByTheMaxInTheDescription() {
        whenever(preferences.get(DoubleKey.SafetyMaxBolus)).thenReturn(10.0)
        whenever(preferences.get(StringKey.SafetyAge)).thenReturn("adult")
        pumpDescription.extendedBolusStep = 0.1
        pumpDescription.extendedBolusMaxAmount = 2.0
        val d = safetyPlugin.applyExtendedBolusConstraints(ConstraintObject(3.0, aapsLogger))
        assertThat(d.value()).isWithin(0.001).of(2.0)
    }

    @Test
    fun extendedBolusStepWithAFloatTailDoesNotMakeTheMaxNegative() {
        // 0.05 * 0.2 (a 0.05 U step at U20) is 0.010000000000000002. Round used to overflow on it above about
        // 9.2 U, and the max extended bolus came out as -8.45 U.
        whenever(preferences.get(DoubleKey.SafetyMaxBolus)).thenReturn(10.0)
        whenever(preferences.get(StringKey.SafetyAge)).thenReturn("adult")
        pumpDescription.extendedBolusStep = 0.05 * 0.2
        val d = safetyPlugin.applyExtendedBolusConstraints(ConstraintObject(Double.MAX_VALUE, aapsLogger))
        assertThat(d.value()).isWithin(0.001).of(10.0)
    }

    @Test
    fun basalRateIsFlooredToStepNotRoundedAboveLimit() {
        // Hard limit 2.0 U/h with a 0.3 step: round-to-nearest would give 2.1 U/h, above the limit.
        // Floor must give 1.8 U/h.
        whenever(preferences.get(StringKey.SafetyAge)).thenReturn("child")
        pumpDescription.tempBasalStyle = PumpDescription.ABSOLUTE
        pumpDescription.tempAbsoluteStep = 0.3
        val c = ConstraintObject(Double.MAX_VALUE, aapsLogger)
        safetyPlugin.applyBasalConstraints(c, validProfile)
        assertThat(c.value()).isWithin(0.001).of(1.8)
    }

    @Test
    fun doNotAllowNegativeBolusAmount() {
        whenever(preferences.get(DoubleKey.SafetyMaxBolus)).thenReturn(3.0)
        whenever(preferences.get(StringKey.SafetyAge)).thenReturn("child")
        val d = safetyPlugin.applyBolusConstraints(ConstraintObject(-22.0, aapsLogger))
        assertThat(d.value()).isWithin(0.01).of(0.0)
        assertThat(d.getReasons()).isEqualTo("Safety: Limiting bolus to 0.0 U because of it must be positive value")
        assertThat(d.getMostLimitedReasons()).isEqualTo("Safety: Limiting bolus to 0.0 U because of it must be positive value")
    }

    @Test
    fun carbsAmountShouldBeLimited() {
        // No limit by default
        whenever(preferences.get(IntKey.SafetyMaxCarbs)).thenReturn(48)

        // Apply all limits
        val i = safetyPlugin.applyCarbsConstraints(ConstraintObject(Int.MAX_VALUE, aapsLogger))
        assertThat(i.value()).isEqualTo(48)
        assertThat(i.getReasons()).isEqualTo("Safety: Limiting carbs to 48 g because of max value in preferences")
    }

    @Test
    fun iobShouldBeLimited() = runTest {
        runBlocking { openAPSAMAPlugin.setPluginEnabledDirectly(PluginType.APS, true) }
        runBlocking { openAPSSMBPlugin.setPluginEnabledDirectly(PluginType.APS, true) }
        //whenever(openAPSSMBPlugin.isEnabled()).thenReturn(true)
        //whenever(openAPSAMAPlugin.isEnabled()).thenReturn(false)
        whenever(loop.runningMode()).thenReturn(RM.Mode.CLOSED_LOOP_LGS)
        whenever(preferences.get(DoubleKey.ApsAmaMaxIob)).thenReturn(1.5)
        whenever(preferences.get(DoubleKey.ApsSmbMaxIob)).thenReturn(3.0)
        whenever(preferences.get(StringKey.SafetyAge)).thenReturn("teenage")

        // Apply all limits
        var d = ConstraintObject(Double.MAX_VALUE, aapsLogger)
        val a = openAPSAMAPlugin.applyMaxIOBConstraints(d)
        assertThat(a.value()).isWithin(0.01).of(1.5)
        assertThat(d.getReasons()).isEqualTo("OpenAPSAMA: Limiting IOB to 1.5 U because of max value in preferences\nOpenAPSAMA: Limiting IOB to 5.0 U because of hard limit")
        assertThat(d.getMostLimitedReasons()).isEqualTo("OpenAPSAMA: Limiting IOB to 1.5 U because of max value in preferences")

        // Apply all limits
        d = ConstraintObject(Double.MAX_VALUE, aapsLogger)
        val s = openAPSSMBPlugin.applyMaxIOBConstraints(d)
        assertThat(s.value()).isWithin(0.01).of(3.0)
        assertThat(d.getReasons()).isEqualTo("OpenAPSSMB: Limiting IOB to 3.0 U because of max value in preferences\nOpenAPSSMB: Limiting IOB to 13.0 U because of hard limit")
        assertThat(d.getMostLimitedReasons()).isEqualTo("OpenAPSSMB: Limiting IOB to 3.0 U because of max value in preferences")
    }

}
