package app.aaps.core.interfaces.pump.defs

import app.aaps.core.data.pump.defs.PumpModel
import app.aaps.core.data.pump.defs.TempBasalLimits
import app.aaps.core.interfaces.utils.Round
import kotlin.math.min

fun PumpModel.determineCorrectBolusSize(bolusAmount: Double): Double =
    Round.roundTo(bolusAmount, limits.bolus.stepAt(bolusAmount))

/** The rate of a profile or a temp basal in the steps of the pump, and not above its highest temp basal. */
fun PumpModel.determineCorrectBasalSize(basalAmount: Double): Double {
    val max = when (val tempBasal = limits.tempBasal) {
        is TempBasalLimits.Percent  -> tempBasal.max.toDouble()
        is TempBasalLimits.Absolute -> tempBasal.max
        null                        -> Double.MAX_VALUE
    }
    return Round.roundTo(min(basalAmount, max), limits.basal.steps.stepAt(basalAmount))
}
