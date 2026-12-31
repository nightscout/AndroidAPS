package app.aaps.pump.carelevo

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
internal val CarelevoLogSource = DriverLogSource("Carelevo")

/** The Carelevo patch pump. */
data object CarelevoPumpModel : PumpModel {

    override val id = PumpModelId("CAREMEDI_CARELEVO")
    override val description = "Carelevo"
    override val source: LogSource = CarelevoLogSource

    override val limits = PumpLimits(
        bolus = DoseSteps(0.05),
        extendedBolus = ExtendedBolusLimits(step = 0.05, min = 0.05, max = 25.0, durationStep = 30, maxDuration = 8 * 60),
        tempBasal = TempBasalLimits.Absolute(step = 0.05, max = 15.0, durationStep = 30, maxDuration = 12 * 60, takes15Minutes = false, takes30Minutes = true),
        basal = BasalLimits(steps = DoseSteps(0.05), min = 0.05, max = 15.0, canSetProfile = true, takes30MinuteRates = true),
        maxReservoirReading = 300,
        isPatchPump = true,
        canRefill = false,
        isBatteryReplaceable = false,
        reportsBatteryLevel = true,
        readsDailyTotals = false,
        hasOwnUnreachableAlert = false,
        usesHardwareLink = false
    )
}
