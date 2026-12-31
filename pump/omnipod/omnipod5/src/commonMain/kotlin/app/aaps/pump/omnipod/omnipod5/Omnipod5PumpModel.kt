package app.aaps.pump.omnipod.omnipod5

import app.aaps.core.data.pump.defs.BasalLimits
import app.aaps.core.data.pump.defs.DoseSteps
import app.aaps.core.data.pump.defs.PumpLimits
import app.aaps.core.data.pump.defs.PumpModel
import app.aaps.core.data.pump.defs.PumpModelId
import app.aaps.core.data.pump.defs.TempBasalLimits
import app.aaps.core.data.ue.DriverLogSource
import app.aaps.core.data.ue.LogSource

/** The name of this driver in the user log. */
internal val Omnipod5LogSource = DriverLogSource("Omnipod5")

/** The Omnipod 5, as a manual pod: AAPS never starts the automated mode of the pod. */
data object Omnipod5PumpModel : PumpModel {

    override val id = PumpModelId("OMNIPOD_5")
    override val description = "Omnipod 5"
    override val source: LogSource = Omnipod5LogSource

    override val limits = PumpLimits(
        bolus = DoseSteps(0.05),
        extendedBolus = null,
        tempBasal = TempBasalLimits.Absolute(step = 0.05, max = 30.0, durationStep = 30, maxDuration = 12 * 60, takes15Minutes = false, takes30Minutes = true),
        basal = BasalLimits(steps = DoseSteps(0.05), min = 0.05, max = null, canSetProfile = true, takes30MinuteRates = true),
        maxReservoirReading = 50,
        isPatchPump = true,
        canRefill = false,
        isBatteryReplaceable = false,
        reportsBatteryLevel = false,
        readsDailyTotals = false,
        hasOwnUnreachableAlert = false,
        usesHardwareLink = false
    )
}
