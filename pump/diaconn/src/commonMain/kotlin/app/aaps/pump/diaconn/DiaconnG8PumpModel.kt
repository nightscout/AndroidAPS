package app.aaps.pump.diaconn

import app.aaps.core.data.pump.defs.BasalLimits
import app.aaps.core.data.pump.defs.DoseSteps
import app.aaps.core.data.pump.defs.ExtendedBolusLimits
import app.aaps.core.data.pump.defs.PumpLimits
import app.aaps.core.data.pump.defs.PumpModel
import app.aaps.core.data.pump.defs.PumpModelId
import app.aaps.core.data.pump.defs.TempBasalLimits
import app.aaps.core.data.ue.DriverLogSource
import app.aaps.core.data.ue.LogSource

/** The name of this driver in the user log. */
internal val DiaconnG8LogSource = DriverLogSource("DiaconnG8")

/** The Diaconn G8. */
data object DiaconnG8PumpModel : PumpModel {

    override val id = PumpModelId("DIACONN_G8")
    override val description = "Diaconn G8"
    override val source: LogSource = DiaconnG8LogSource

    override val limits = PumpLimits(
        bolus = DoseSteps(0.01),
        extendedBolus = ExtendedBolusLimits(step = 0.05, min = 0.05, max = null, durationStep = 10, maxDuration = 5 * 60),
        tempBasal = TempBasalLimits.Absolute(step = 0.01, max = 15.0, durationStep = 30, maxDuration = 24 * 60, takes15Minutes = false, takes30Minutes = true),
        basal = BasalLimits(steps = DoseSteps(0.01), min = 0.05, max = 3.0, canSetProfile = true, takes30MinuteRates = false),
        maxReservoirReading = 50,
        isPatchPump = false,
        canRefill = true,
        isBatteryReplaceable = true,
        reportsBatteryLevel = true,
        readsDailyTotals = true,
        hasOwnUnreachableAlert = false,
        usesHardwareLink = false
    )
}
