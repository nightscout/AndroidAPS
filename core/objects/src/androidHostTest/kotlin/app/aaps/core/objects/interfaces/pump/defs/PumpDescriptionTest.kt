package app.aaps.core.objects.interfaces.pump.defs

import app.aaps.core.data.pump.defs.PumpDescription
import app.aaps.core.data.pump.defs.SentPumpModel
import app.aaps.core.data.pump.defs.TempBasalLimits
import app.aaps.core.interfaces.pump.defs.fillFor
import app.aaps.shared.tests.TestPatchPump
import app.aaps.shared.tests.TestTubedPump
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class PumpDescriptionTest {

    private val withoutExtendedBolus = SentPumpModel(TestTubedPump).copy(limits = TestTubedPump.limits.copy(extendedBolus = null))

    @Test fun aPumpWithTempBasalsInPercent() {
        val limits = withoutExtendedBolus.limits
        val tempBasal = limits.tempBasal as TempBasalLimits.Percent
        with(PumpDescription().fillFor(withoutExtendedBolus)) {
            assertThat(pumpType).isEqualTo(withoutExtendedBolus)
            assertThat(bolusStep).isEqualTo(limits.bolus.step)
            assertThat(basalStep).isEqualTo(limits.basal.steps.step)
            assertThat(basalMinimumRate).isEqualTo(limits.basal.min)
            assertThat(isSetBasalProfileCapable).isEqualTo(limits.basal.canSetProfile)
            assertThat(isRefillingCapable).isEqualTo(limits.canRefill)
            assertThat(isExtendedBolusCapable).isFalse()
            assertThat(isTempBasalCapable).isTrue()
            assertThat(tempBasalStyle).isEqualTo(PumpDescription.PERCENT)
            assertThat(maxTempPercent).isEqualTo(tempBasal.max)
            assertThat(tempPercentStep).isEqualTo(tempBasal.step)
            assertThat(tempDurationStep).isEqualTo(tempBasal.durationStep)
            assertThat(tempMaxDuration).isEqualTo(tempBasal.maxDuration)
            assertThat(tempDurationStep15mAllowed).isEqualTo(tempBasal.takes15Minutes)
            assertThat(tempDurationStep30mAllowed).isEqualTo(tempBasal.takes30Minutes)
        }
    }

    @Test fun aPumpWithTempBasalsInUnitsAndExtendedBoluses() {
        val limits = TestPatchPump.limits
        val tempBasal = limits.tempBasal as TempBasalLimits.Absolute
        val extendedBolus = checkNotNull(limits.extendedBolus)
        with(PumpDescription().fillFor(TestPatchPump)) {
            assertThat(tempBasalStyle).isEqualTo(PumpDescription.ABSOLUTE)
            assertThat(maxTempAbsolute).isEqualTo(tempBasal.max)
            assertThat(tempAbsoluteStep).isEqualTo(tempBasal.step)
            assertThat(isExtendedBolusCapable).isTrue()
            assertThat(extendedBolusStep).isEqualTo(extendedBolus.step)
            assertThat(extendedBolusMinAmount).isEqualTo(extendedBolus.min)
            assertThat(extendedBolusDurationStep).isEqualTo(extendedBolus.durationStep.toDouble())
            assertThat(extendedBolusMaxDuration).isEqualTo(extendedBolus.maxDuration.toDouble())
        }
    }

    /** The loop still suggests rates for MDI, and the safety checks round and cap them by these values. */
    @Test fun withoutTempBasalsTheRatesAreStillRoundedAndCapped() {
        val withoutTempBasal = SentPumpModel(TestTubedPump).copy(limits = TestTubedPump.limits.copy(tempBasal = null))
        with(PumpDescription().fillFor(withoutTempBasal)) {
            assertThat(isTempBasalCapable).isFalse()
            assertThat(tempBasalStyle).isEqualTo(PumpDescription.ABSOLUTE)
            assertThat(tempAbsoluteStep).isEqualTo(1.0)
            assertThat(maxTempAbsolute).isEqualTo(500.0)
        }
    }

    @Test fun theMaxExtendedBolusComesFromThePumpModel() {
        assertThat(PumpDescription().fillFor(TestPatchPump).extendedBolusMaxAmount).isEqualTo(25.0)
        // A pump without a limit of its own.
        assertThat(PumpDescription().fillFor(TestTubedPump).extendedBolusMaxAmount).isEqualTo(Double.MAX_VALUE)
        assertThat(PumpDescription().fillFor(withoutExtendedBolus).extendedBolusMaxAmount).isEqualTo(Double.MAX_VALUE)
    }

    @Test fun cloneKeepsTheMaxExtendedBolus() {
        assertThat(PumpDescription().fillFor(TestPatchPump).clone().extendedBolusMaxAmount).isEqualTo(25.0)
    }
}
