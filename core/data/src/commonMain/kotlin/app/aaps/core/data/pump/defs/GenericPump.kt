package app.aaps.core.data.pump.defs

import app.aaps.core.data.ue.DriverLogSource
import app.aaps.core.data.ue.LogSource

/**
 * Stands for a pump that AAPS does not know: before a driver knows its model, and on a client when the master has a pump
 * that is not in this build. It is also the first choice of the virtual pump.
 */
data object GenericPump : PumpModel {

    override val id = PumpModelId("GENERIC_AAPS")
    override val description = "Generic AAPS"
    override val source: LogSource = DriverLogSource("VirtualPump")

    override val limits = PumpLimits(
        bolus = DoseSteps(0.1),
        extendedBolus = ExtendedBolusLimits(step = 0.05, min = 0.05, max = null, durationStep = 30, maxDuration = 8 * 60),
        tempBasal = TempBasalLimits.Percent(step = 10, max = 500, durationStep = 30, maxDuration = 24 * 60, takes15Minutes = true, takes30Minutes = true),
        basal = BasalLimits(steps = DoseSteps(0.01), min = 0.01, max = null, canSetProfile = true, takes30MinuteRates = false),
        maxReservoirReading = 50,
        isPatchPump = false,
        canRefill = true,
        isBatteryReplaceable = true,
        reportsBatteryLevel = true,
        readsDailyTotals = false,
        hasOwnUnreachableAlert = false,
        usesHardwareLink = false
    )
}
