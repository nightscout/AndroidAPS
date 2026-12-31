package app.aaps.core.interfaces.pump.defs

import app.aaps.core.data.pump.defs.PumpDescription
import app.aaps.core.data.pump.defs.PumpModel
import app.aaps.core.data.pump.defs.TempBasalLimits

fun PumpDescription.fillFor(model: PumpModel): PumpDescription {
    resetSettings()
    pumpType = model
    val limits = model.limits
    bolusStep = limits.bolus.step
    isExtendedBolusCapable = limits.extendedBolus != null
    limits.extendedBolus?.let {
        extendedBolusStep = it.step
        extendedBolusDurationStep = it.durationStep.toDouble()
        extendedBolusMaxDuration = it.maxDuration.toDouble()
        extendedBolusMinAmount = it.min
        extendedBolusMaxAmount = it.max ?: Double.MAX_VALUE
    }
    // Without temp basals (MDI) the loop still suggests rates, and the safety checks round and cap them by these values.
    val tempBasal = limits.tempBasal ?: TempBasalLimits.Absolute(step = 1.0, max = 500.0, durationStep = 15, maxDuration = 24 * 60, takes15Minutes = true, takes30Minutes = true)
    isTempBasalCapable = limits.tempBasal != null
    when (tempBasal) {
        is TempBasalLimits.Percent  -> {
            tempBasalStyle = PumpDescription.PERCENT
            maxTempPercent = tempBasal.max
            tempPercentStep = tempBasal.step
        }

        is TempBasalLimits.Absolute -> {
            tempBasalStyle = PumpDescription.ABSOLUTE
            maxTempAbsolute = tempBasal.max
            tempAbsoluteStep = tempBasal.step
        }
    }
    tempDurationStep = tempBasal.durationStep
    tempMaxDuration = tempBasal.maxDuration
    tempDurationStep15mAllowed = tempBasal.takes15Minutes
    tempDurationStep30mAllowed = tempBasal.takes30Minutes
    isSetBasalProfileCapable = limits.basal.canSetProfile
    basalStep = limits.basal.steps.step
    basalMinimumRate = limits.basal.min
    is30minBasalRatesCapable = limits.basal.takes30MinuteRates
    isRefillingCapable = limits.canRefill
    isBatteryReplaceable = limits.isBatteryReplaceable
    supportsTDDs = limits.readsDailyTotals
    hasCustomUnreachableAlertCheck = limits.hasOwnUnreachableAlert
    isPatchPump = limits.isPatchPump
    maxReservoirReading = limits.maxReservoirReading
    useHardwareLink = limits.usesHardwareLink
    return this
}
