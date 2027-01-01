package app.aaps.implementation.pump

import app.aaps.core.data.model.BS
import app.aaps.core.data.model.ICfg
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.data.pump.defs.DoseStep
import app.aaps.core.data.pump.defs.DoseSteps
import app.aaps.core.data.pump.defs.PumpDescription
import app.aaps.core.data.pump.defs.SentPumpModel
import app.aaps.core.interfaces.constraints.Constraint
import app.aaps.core.interfaces.constraints.ConstraintsChecker
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.profile.EffectiveProfile
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.Pump
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.PumpProfile
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.defs.fillFor
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.objects.constraints.ConstraintObject
import app.aaps.implementation.ImplementationStrings
import app.aaps.shared.tests.TestBase
import app.aaps.shared.tests.TestTubedPump
import com.google.common.truth.Truth.assertThat
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.argThat
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class PumpWithConcentrationImplTest : TestBase() {

    @Mock lateinit var activePlugin: ActivePlugin
    @Mock lateinit var profileFunction: ProfileFunction
    @Mock lateinit var constraintsChecker: ConstraintsChecker
    @Mock lateinit var pump: Pump
    @Mock lateinit var pumpEnactResult: PumpEnactResult
    @Mock lateinit var effectiveProfile: EffectiveProfile
    @Mock lateinit var pumpProfile: PumpProfile

    private lateinit var sut: PumpWithConcentrationImpl

    @BeforeEach
    fun setup() {
        whenever(activePlugin.activePumpInternal).thenReturn(pump)
        // A suspend function on a mock answers null, even for Boolean. Tests of a pending change stub true.
        runBlocking { whenever(profileFunction.isConcentrationChangePending()).thenReturn(false) }
        // The concentration boundary floors the converted cU to the pump's native step, so the driver needs a
        // pumpDescription. The pumpDescription-scaling tests below re-stub this with their own description.
        whenever(pump.pumpDescription).thenReturn(PumpDescription().fillFor(TestTubedPump))
        // The driver's step is the interface default, which reads the description above. A plain mock would
        // answer 0.0 and floor every bolus to nothing.
        whenever(pump.bolusStepSize(any())).thenCallRealMethod()
        // Feature-2 last-resort guard queries the overall max; default to no effective cap.
        whenever(constraintsChecker.getMaxBolusAllowed()).thenReturn(ConstraintObject(Double.MAX_VALUE, aapsLogger))
        whenever(constraintsChecker.getMaxExtendedBolusAllowed()).thenReturn(ConstraintObject(Double.MAX_VALUE, aapsLogger))
        sut = PumpWithConcentrationImpl(aapsLogger, activePlugin, profileFunction, constraintsChecker, { pumpEnactResult })
    }

    private suspend fun setupConcentration(concentration: Double) {
        whenever(profileFunction.runningICfg).thenReturn(MutableStateFlow(ICfg("Test", 0L, 0L, concentration)))
        whenever(profileFunction.getProfile()).thenReturn(effectiveProfile)
    }

    private fun setupU100() {
        whenever(profileFunction.runningICfg).thenReturn(MutableStateFlow(ICfg("Test", 0L, 0L, 1.0)))
    }

    // Nothing in force (pre-first-profile-switch): the identity, so the driver receives exactly the requested
    // amount rather than one scaled by an insulin the user never chose.
    @Test
    fun `deliverTreatment with no insulin in force passes the amount through unscaled`() = runBlocking<Unit> {
        whenever(profileFunction.runningICfg).thenReturn(MutableStateFlow(null))
        val dbi = DetailedBolusInfo().apply { insulin = 5.0; bolusType = BS.Type.NORMAL }
        whenever(pump.deliverTreatment(any())).thenReturn(pumpEnactResult)

        sut.deliverTreatment(dbi)

        verify(pump).deliverTreatment(argThat { insulin == 5.0 })
    }

    // --- a concentration change the pump has not written yet (#5486) ---

    /** U100 to U200, the write has failed: the new insulin is in the pump, and the factor is still the old one. */
    private suspend fun setupConcentrationChangePending() {
        setupConcentration(1.0)
        whenever(profileFunction.isConcentrationChangePending()).thenReturn(true)
        whenever(pumpEnactResult.success(any())).thenReturn(pumpEnactResult)
        whenever(pumpEnactResult.enacted(any())).thenReturn(pumpEnactResult)
        whenever(pumpEnactResult.comment(any<TextRef>())).thenReturn(pumpEnactResult)
    }

    private fun verifyRefused() {
        verify(pumpEnactResult).success(false)
        verify(pumpEnactResult).enacted(false)
        verify(pumpEnactResult).comment(ImplementationStrings.concentration_change_pending)
    }

    @Test
    fun `a bolus is refused while a concentration change is pending`() = runBlocking<Unit> {
        setupConcentrationChangePending()

        sut.deliverTreatment(DetailedBolusInfo().apply { insulin = 1.0; bolusType = BS.Type.NORMAL })

        verify(pump, never()).deliverTreatment(any())
        verifyRefused()
    }

    /** A prime is in pump units: the factor does not touch it, and it is part of changing the insulin. */
    @Test
    fun `a prime still goes to the pump while a concentration change is pending`() = runBlocking<Unit> {
        setupConcentrationChangePending()
        whenever(pump.deliverTreatment(any())).thenReturn(pumpEnactResult)

        sut.deliverTreatment(DetailedBolusInfo().apply { insulin = 5.0; bolusType = BS.Type.PRIMING })

        verify(pump).deliverTreatment(argThat { insulin == 5.0 })
    }

    @Test
    fun `an absolute TBR is refused while a concentration change is pending`() = runBlocking<Unit> {
        setupConcentrationChangePending()

        sut.setTempBasalAbsolute(1.0, 30, false, PumpSync.TemporaryBasalType.NORMAL)

        verify(pump, never()).setTempBasalAbsolute(any(), any(), any(), any())
        verifyRefused()
    }

    @Test
    fun `a percent TBR is refused while a concentration change is pending`() = runBlocking<Unit> {
        setupConcentrationChangePending()

        sut.setTempBasalPercent(150, 30, false, PumpSync.TemporaryBasalType.NORMAL)

        verify(pump, never()).setTempBasalPercent(any(), any(), any(), any())
        verifyRefused()
    }

    @Test
    fun `an extended bolus is refused while a concentration change is pending`() = runBlocking<Unit> {
        setupConcentrationChangePending()

        sut.setExtendedBolus(1.0, 30)

        verify(pump, never()).setExtendedBolus(any(), any())
        verifyRefused()
    }

    /** Stopping insulin is always allowed. */
    @Test
    fun `cancelling a TBR still works while a concentration change is pending`() = runBlocking<Unit> {
        setupConcentrationChangePending()
        whenever(pump.cancelTempBasal(any())).thenReturn(pumpEnactResult)

        sut.cancelTempBasal(true)

        verify(pump).cancelTempBasal(true)
    }

    // --- the bolus step (#946) ---

    /** A Dana RS set to 0.1 U in its doctor menu. Its pump type says 0.05 U, so 1.55 U went to the pump and was refused. */
    private fun pumpReportingStep(step: Double) {
        whenever(pump.pumpDescription).thenReturn(PumpDescription().fillFor(TestTubedPump).also { it.bolusStep = step })
    }

    @Test
    fun `deliverTreatment floors to the step the pump reports`() = runBlocking<Unit> {
        setupU100()
        pumpReportingStep(0.1)
        whenever(pump.deliverTreatment(any())).thenReturn(pumpEnactResult)

        sut.deliverTreatment(DetailedBolusInfo().apply { insulin = 1.55 })

        verify(pump).deliverTreatment(argThat { abs(insulin - 1.5) < 1e-9 })
    }

    /**
     * #2454: still in pump units. The running profile is the old one when a new profile has just been set, so the
     * caller converts with the concentration of the profile it set, not the one this class reads.
     */
    @Test
    fun `deliveredBasal is passed on in pump units`() = runBlocking<Unit> {
        setupConcentration(2.0)
        whenever(pump.deliveredBasal()).thenReturn(listOf(Profile.ProfileValue(0, 0.5)))

        assertThat(sut.deliveredBasal()).containsExactly(Profile.ProfileValue(0, 0.5))
    }

    @Test
    fun `bolusStepSize converts the pump's step to insulin units`() = runBlocking<Unit> {
        setupConcentration(2.0)
        pumpReportingStep(0.1)

        // 0.1 cU of U200 insulin is 0.2 IU
        assertThat(sut.bolusStepSize(3.0)).isWithin(1e-9).of(0.2)
    }

    /**
     * A pump with a step per amount: the amount is converted to pump units BEFORE the table is read.
     * The interface default, reading the already scaled description, would read the table with insulin units.
     */
    @Test
    fun `bolusStepSize reads the step table with the amount in pump units`() = runBlocking<Unit> {
        setupConcentration(2.0)
        val steps = DoseSteps(0.05, listOf(DoseStep(0.0, 2.0, 0.05), DoseStep(2.0, 5.0, 0.1), DoseStep(5.0, 10.0, 0.2), DoseStep(10.0, null, 0.5)))
        val model = SentPumpModel(TestTubedPump).copy(limits = TestTubedPump.limits.copy(bolus = steps))
        whenever(pump.pumpDescription).thenReturn(PumpDescription().fillFor(model))

        // The table: 0.05 below 2, 0.1 below 5, 0.2 below 10, then 0.5. The amounts are picked so that the
        // amount in insulin units would land in another band than the amount in pump units.
        // 3.0 IU is 1.5 cU: 0.05 cU, which is 0.1 IU (read with 3.0 the table says 0.1, so 0.2 IU)
        assertThat(sut.bolusStepSize(3.0)).isEqualTo(0.1)
        // 12.0 IU is 6 cU: 0.2 cU, which is 0.4 IU (read with 12.0 the table says 0.5, so 1.0 IU)
        assertThat(sut.bolusStepSize(12.0)).isEqualTo(0.4)
        // Without the conversion back the step would stay in pump units: 1.0 IU is 0.5 cU, 0.05 cU is 0.1 IU
        assertThat(sut.bolusStepSize(1.0)).isEqualTo(0.1)
    }

    /** 0.05 * 0.2 is 0.010000000000000002. A step with that tail made Round overflow into a negative dose. */
    @Test
    fun `steps in insulin units carry no float tail`() = runBlocking<Unit> {
        setupConcentration(0.2)
        whenever(pump.pumpDescription).thenReturn(PumpDescription().fillFor(TestTubedPump))

        assertThat(sut.bolusStepSize(1.0)).isEqualTo(0.01)
        assertThat(sut.pumpDescription.bolusStep).isEqualTo(0.01)
        assertThat(sut.pumpDescription.extendedBolusStep).isEqualTo(0.01)
    }

    // --- deliverTreatment tests ---

    @Test
    fun `deliverTreatment with U100 passes insulin unchanged`() = runBlocking<Unit> {
        setupU100()
        val dbi = DetailedBolusInfo().apply { insulin = 5.0 }
        whenever(pump.deliverTreatment(any())).thenReturn(pumpEnactResult)

        sut.deliverTreatment(dbi)

        verify(pump).deliverTreatment(argThat { insulin == 5.0 })
    }

    @Test
    fun `deliverTreatment with U200 halves insulin for normal bolus`() = runBlocking<Unit> {
        setupConcentration(2.0)
        val dbi = DetailedBolusInfo().apply { insulin = 6.0; bolusType = BS.Type.NORMAL }
        whenever(pump.deliverTreatment(any())).thenReturn(pumpEnactResult)

        sut.deliverTreatment(dbi)

        verify(pump).deliverTreatment(argThat { insulin == 3.0 })
    }

    @Test
    fun `deliverTreatment with U200 does not modify priming bolus`() = runBlocking<Unit> {
        setupConcentration(2.0)
        val dbi = DetailedBolusInfo().apply { insulin = 4.0; bolusType = BS.Type.PRIMING }
        whenever(pump.deliverTreatment(any())).thenReturn(pumpEnactResult)

        sut.deliverTreatment(dbi)

        verify(pump).deliverTreatment(argThat { insulin == 4.0 })
    }

    @Test
    fun `deliverTreatment with U50 doubles insulin for normal bolus`() = runBlocking<Unit> {
        setupConcentration(0.5)
        val dbi = DetailedBolusInfo().apply { insulin = 2.0; bolusType = BS.Type.NORMAL }
        whenever(pump.deliverTreatment(any())).thenReturn(pumpEnactResult)

        sut.deliverTreatment(dbi)

        verify(pump).deliverTreatment(argThat { insulin == 4.0 })
    }

    @Test
    fun `deliverTreatment with U200 skips pump when bolus floors to zero`() = runBlocking<Unit> {
        setupConcentration(2.0)
        // 0.05 IU / 2.0 = 0.025 cU -> below DANA_RS bolus step -> floors to 0.0 cU
        val dbi = DetailedBolusInfo().apply { insulin = 0.05; bolusType = BS.Type.SMB }
        whenever(pumpEnactResult.success(any())).thenReturn(pumpEnactResult)
        whenever(pumpEnactResult.enacted(any())).thenReturn(pumpEnactResult)
        whenever(pumpEnactResult.bolusDelivered(any())).thenReturn(pumpEnactResult)

        val result = sut.deliverTreatment(dbi)

        verify(pump, never()).deliverTreatment(any())
        assertThat(result).isSameInstanceAs(pumpEnactResult)
        verify(pumpEnactResult).success(true)
        verify(pumpEnactResult).enacted(false)
        verify(pumpEnactResult).bolusDelivered(0.0)
    }

    @Test
    fun `deliverTreatment with zero priming bolus still calls pump`() = runBlocking<Unit> {
        setupConcentration(2.0)
        val dbi = DetailedBolusInfo().apply { insulin = 0.0; bolusType = BS.Type.PRIMING }
        whenever(pump.deliverTreatment(any())).thenReturn(pumpEnactResult)

        sut.deliverTreatment(dbi)

        verify(pump).deliverTreatment(any())
    }

    // --- bolusDelivered comes back in IU (#5191) ---

    /** What a driver answers: the amount in its own units, the units it was handed. */
    private fun driverDelivered(cU: Double): PumpEnactResult =
        PumpEnactResultObject(mock<TextResolver>()).success(true).enacted(true).bolusDelivered(cU)

    @Test
    fun `deliverTreatment converts bolusDelivered back to IU for U200`() = runBlocking<Unit> {
        setupConcentration(2.0)
        val dbi = DetailedBolusInfo().apply { insulin = 1.0; bolusType = BS.Type.NORMAL }
        whenever(pump.deliverTreatment(any())).thenReturn(driverDelivered(0.5))

        // The SMS reply and Nightscout read this. Half of it was what a caregiver used to see.
        assertThat(sut.deliverTreatment(dbi).bolusDelivered).isEqualTo(1.0)
    }

    @Test
    fun `deliverTreatment converts bolusDelivered back to IU for U50`() = runBlocking<Unit> {
        setupConcentration(0.5)
        val dbi = DetailedBolusInfo().apply { insulin = 1.0; bolusType = BS.Type.SMB }
        whenever(pump.deliverTreatment(any())).thenReturn(driverDelivered(2.0))

        assertThat(sut.deliverTreatment(dbi).bolusDelivered).isEqualTo(1.0)
    }

    @Test
    fun `deliverTreatment reports a partly delivered bolus in IU`() = runBlocking<Unit> {
        // Stopped by the user: 3.0 cU asked, 1.2 cU given.
        setupConcentration(2.0)
        val dbi = DetailedBolusInfo().apply { insulin = 6.0; bolusType = BS.Type.NORMAL }
        whenever(pump.deliverTreatment(any())).thenReturn(driverDelivered(1.2))

        assertThat(sut.deliverTreatment(dbi).bolusDelivered).isWithin(1e-9).of(2.4)
    }

    @Test
    fun `deliverTreatment leaves bolusDelivered unchanged for U100`() = runBlocking<Unit> {
        setupU100()
        val dbi = DetailedBolusInfo().apply { insulin = 1.5; bolusType = BS.Type.NORMAL }
        whenever(pump.deliverTreatment(any())).thenReturn(driverDelivered(1.5))

        assertThat(sut.deliverTreatment(dbi).bolusDelivered).isEqualTo(1.5)
    }

    @Test
    fun `deliverTreatment leaves bolusDelivered of a priming bolus unchanged`() = runBlocking<Unit> {
        // Priming goes in without conversion, so it must come back without one too.
        setupConcentration(2.0)
        val dbi = DetailedBolusInfo().apply { insulin = 4.0; bolusType = BS.Type.PRIMING }
        whenever(pump.deliverTreatment(any())).thenReturn(driverDelivered(4.0))

        assertThat(sut.deliverTreatment(dbi).bolusDelivered).isEqualTo(4.0)
    }

    @Test
    fun `setExtendedBolus converts bolusDelivered back to IU for U200`() = runBlocking<Unit> {
        setupConcentration(2.0)
        whenever(pump.setExtendedBolus(any(), any())).thenReturn(driverDelivered(2.0))

        assertThat(sut.setExtendedBolus(4.0, 60).bolusDelivered).isEqualTo(4.0)
    }

    // --- setTempBasalAbsolute tests ---

    @Test
    fun `setTempBasalAbsolute with U200 halves rate sent to pump`() = runBlocking<Unit> {
        setupConcentration(2.0)
        val constraintResult: Constraint<Double> = mock()
        whenever(constraintResult.value()).thenReturn(4.0)
        whenever(constraintsChecker.applyBasalConstraints(any(), eq(effectiveProfile))).thenReturn(constraintResult)
        whenever(pump.setTempBasalAbsolute(any(), any(), any(), any())).thenReturn(pumpEnactResult)

        sut.setTempBasalAbsolute(4.0, 30, false, PumpSync.TemporaryBasalType.NORMAL)

        // 4.0 / 2.0 = 2.0 sent to the actual pump
        verify(pump).setTempBasalAbsolute(eq(2.0), eq(30), eq(false), eq(PumpSync.TemporaryBasalType.NORMAL))
    }

    @Test
    fun `setTempBasalAbsolute with U100 passes rate unchanged`() = runBlocking<Unit> {
        setupU100()
        whenever(profileFunction.getProfile()).thenReturn(effectiveProfile)
        val constraintResult: Constraint<Double> = mock()
        whenever(constraintResult.value()).thenReturn(1.5)
        whenever(constraintsChecker.applyBasalConstraints(any(), eq(effectiveProfile))).thenReturn(constraintResult)
        whenever(pump.setTempBasalAbsolute(any(), any(), any(), any())).thenReturn(pumpEnactResult)

        sut.setTempBasalAbsolute(1.5, 60, true, PumpSync.TemporaryBasalType.NORMAL)

        verify(pump).setTempBasalAbsolute(eq(1.5), eq(60), eq(true), eq(PumpSync.TemporaryBasalType.NORMAL))
    }

    // --- setExtendedBolus tests ---

    @Test
    fun `setExtendedBolus with U200 halves insulin`() = runBlocking<Unit> {
        setupConcentration(2.0)
        whenever(pump.setExtendedBolus(any(), any())).thenReturn(pumpEnactResult)

        sut.setExtendedBolus(4.0, 60)

        verify(pump).setExtendedBolus(eq(2.0), eq(60))
    }

    @Test
    fun `setExtendedBolus with U100 passes insulin unchanged`() = runBlocking<Unit> {
        setupU100()
        whenever(pump.setExtendedBolus(any(), any())).thenReturn(pumpEnactResult)

        sut.setExtendedBolus(4.0, 60)

        verify(pump).setExtendedBolus(eq(4.0), eq(60))
    }

    @Test
    fun `setExtendedBolus with U50 doubles insulin`() = runBlocking<Unit> {
        setupConcentration(0.5)
        whenever(pump.setExtendedBolus(any(), any())).thenReturn(pumpEnactResult)

        sut.setExtendedBolus(2.0, 30)

        // 2.0 / 0.5 = 4.0
        verify(pump).setExtendedBolus(eq(4.0), eq(30))
    }

    // --- pumpDescription tests ---

    @Test
    fun `pumpDescription scales values for U200`() = runBlocking<Unit> {
        setupConcentration(2.0)
        val desc = PumpDescription().apply {
            bolusStep = 0.1
            extendedBolusStep = 0.1
            maxTempAbsolute = 10.0
            tempAbsoluteStep = 0.05
            basalStep = 0.01
            basalMinimumRate = 0.05
            basalMaximumRate = 5.0
            maxReservoirReading = 300
        }
        whenever(pump.pumpDescription).thenReturn(desc)

        val result = sut.pumpDescription

        assertThat(result.bolusStep).isEqualTo(0.2)
        assertThat(result.extendedBolusStep).isEqualTo(0.2)
        assertThat(result.maxTempAbsolute).isEqualTo(20.0)
        assertThat(result.tempAbsoluteStep).isEqualTo(0.1)
        assertThat(result.basalStep).isEqualTo(0.02)
        assertThat(result.basalMinimumRate).isEqualTo(0.1)
        assertThat(result.basalMaximumRate).isEqualTo(10.0)
        assertThat(result.maxReservoirReading).isEqualTo(600)
    }

    @Test
    fun `pumpDescription scales the max extended bolus and keeps no limit as no limit`() = runBlocking<Unit> {
        setupConcentration(2.0)
        whenever(pump.pumpDescription).thenReturn(PumpDescription().apply { extendedBolusMaxAmount = 25.0 })
        assertThat(sut.pumpDescription.extendedBolusMaxAmount).isEqualTo(50.0)

        whenever(pump.pumpDescription).thenReturn(PumpDescription())
        assertThat(sut.pumpDescription.extendedBolusMaxAmount).isEqualTo(Double.MAX_VALUE)
    }

    @Test
    fun `pumpDescription returns original for U100`() {
        setupU100()
        val desc = PumpDescription().apply {
            bolusStep = 0.1
            basalStep = 0.01
        }
        whenever(pump.pumpDescription).thenReturn(desc)

        val result = sut.pumpDescription

        assertThat(result.bolusStep).isEqualTo(0.1)
        assertThat(result.basalStep).isEqualTo(0.01)
        // Should be the same object, not a clone
        assertThat(result).isSameInstanceAs(desc)
    }

    @Test
    fun `pumpDescription scales for U50`() = runBlocking<Unit> {
        setupConcentration(0.5)
        val desc = PumpDescription().apply {
            bolusStep = 0.1
            basalStep = 0.01
            basalMinimumRate = 0.05
            basalMaximumRate = 5.0
            maxReservoirReading = 300
        }
        whenever(pump.pumpDescription).thenReturn(desc)

        val result = sut.pumpDescription

        assertThat(result.bolusStep).isEqualTo(0.05)
        assertThat(result.basalStep).isEqualTo(0.005)
        assertThat(result.basalMinimumRate).isEqualTo(0.025)
        assertThat(result.basalMaximumRate).isEqualTo(2.5)
        assertThat(result.maxReservoirReading).isEqualTo(150)
    }

    // --- setNewBasalProfile tests ---

    @Test
    fun `setNewBasalProfile converts EffectiveProfile to PumpProfile`() = runBlocking<Unit> {
        whenever(effectiveProfile.toPump()).thenReturn(pumpProfile)
        whenever(pump.setNewBasalProfile(pumpProfile)).thenReturn(pumpEnactResult)

        sut.setNewBasalProfile(effectiveProfile)

        verify(effectiveProfile).toPump()
        verify(pump).setNewBasalProfile(pumpProfile)
    }

    // --- isThisProfileSet tests ---

    @Test
    fun `isThisProfileSet converts EffectiveProfile to PumpProfile`() = runTest {
        whenever(effectiveProfile.toPump()).thenReturn(pumpProfile)
        whenever(pump.isThisProfileSet(pumpProfile)).thenReturn(true)

        val result = sut.isThisProfileSet(effectiveProfile)

        assertThat(result).isTrue()
        verify(effectiveProfile).toPump()
        verify(pump).isThisProfileSet(pumpProfile)
    }

    // --- selectedActivePump test ---

    @Test
    fun `selectedActivePump returns internal pump`() {
        assertThat(sut.selectedActivePump()).isSameInstanceAs(pump)
    }

    // --- no profile running ---

    @Test
    fun `setTempBasalAbsolute throws when no profile running`() = runBlocking<Unit> {
        setupConcentration(2.0)
        whenever(profileFunction.getProfile()).thenReturn(null)

        try {
            sut.setTempBasalAbsolute(1.0, 30, false, PumpSync.TemporaryBasalType.NORMAL)
            assertThat(false).isTrue() // should not reach here
        } catch (e: IllegalStateException) {
            assertThat(e.message).isEqualTo("No profile running")
        }
    }

    // --- a driver that failed to start ---

    /**
     * A driver whose own `isInitialized()` is delegated to [pump], so it keeps answering what the hardware
     * state says while [PluginBase.lastStartFailed] is set. That is the real shape: `DanaRSPlugin` reads
     * `danaPump.lastConnection`, `OmnipodDashPumpPlugin` reads `podStateManager.isPodRunning`, and neither
     * is reset by `onStop`.
     */
    private class FailingPumpPlugin(
        aapsLogger: AAPSLogger,
        rh: TextResolver,
        notificationManager: NotificationManager,
        delegate: Pump
    ) : PluginBase(PluginDescription().mainType(PluginType.PUMP), aapsLogger, rh, notificationManager), Pump by delegate {

        override suspend fun onStart() {
            throw IllegalStateException("driver did not come up")
        }
    }

    @Test
    fun `a pump driver whose start failed is reported as not initialized`() = runBlocking {
        val failing = FailingPumpPlugin(aapsLogger, mock<TextResolver>(), mock<NotificationManager>(), pump)
        whenever(pump.isInitialized()).thenReturn(true)
        whenever(activePlugin.activePumpInternal).thenReturn(failing)

        // Same driver, same device state, before and after: only the failed start differs.
        assertThat(sut.isInitialized()).isTrue()

        failing.setPluginEnabledAwaiting(PluginType.PUMP, true)

        assertThat(failing.isInitialized()).isTrue()   // the driver still says yes, as it would after a restart
        assertThat(sut.isInitialized()).isFalse()      // ...and the dosing gates are told no
    }
}
