package app.aaps.core.objects.interfaces.pump.defs

import app.aaps.core.data.pump.defs.PumpDescription
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.data.pump.defs.TempBasalLimits
import app.aaps.core.interfaces.pump.defs.fillFor
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class PumpDescriptionTest {

    @Test fun aPumpWithTempBasalsInPercent() {
        val limits = PumpType.ACCU_CHEK_COMBO.limits
        val tempBasal = limits.tempBasal as TempBasalLimits.Percent
        with(PumpDescription().fillFor(PumpType.ACCU_CHEK_COMBO)) {
            assertThat(pumpType).isEqualTo(PumpType.ACCU_CHEK_COMBO)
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
        val limits = PumpType.EOFLOW_EOPATCH2.limits
        val tempBasal = limits.tempBasal as TempBasalLimits.Absolute
        val extendedBolus = checkNotNull(limits.extendedBolus)
        with(PumpDescription().fillFor(PumpType.EOFLOW_EOPATCH2)) {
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
        assertThat(PumpType.MDI.limits.tempBasal).isNull()
        with(PumpDescription().fillFor(PumpType.MDI)) {
            assertThat(isTempBasalCapable).isFalse()
            assertThat(tempBasalStyle).isEqualTo(PumpDescription.ABSOLUTE)
            assertThat(tempAbsoluteStep).isEqualTo(1.0)
            assertThat(maxTempAbsolute).isEqualTo(500.0)
        }
    }

    @Test fun theMaxExtendedBolusComesFromThePumpType() {
        assertThat(PumpDescription().fillFor(PumpType.EOFLOW_EOPATCH2).extendedBolusMaxAmount).isEqualTo(25.0)
        // A pump type without a limit of its own.
        assertThat(PumpDescription().fillFor(PumpType.ACCU_CHEK_COMBO).extendedBolusMaxAmount).isEqualTo(Double.MAX_VALUE)
    }

    @Test fun cloneKeepsTheMaxExtendedBolus() {
        assertThat(PumpDescription().fillFor(PumpType.EOFLOW_EOPATCH2).clone().extendedBolusMaxAmount).isEqualTo(25.0)
    }
}
