package app.aaps.shared.tests

import app.aaps.core.data.pump.defs.BasalLimits
import app.aaps.core.data.pump.defs.DoseSteps
import app.aaps.core.data.pump.defs.ExtendedBolusLimits
import app.aaps.core.data.pump.defs.PumpLimits
import app.aaps.core.data.pump.defs.PumpModel
import app.aaps.core.data.pump.defs.PumpModelId
import app.aaps.core.data.pump.defs.TempBasalLimits
import app.aaps.core.data.ue.DriverLogSource
import app.aaps.core.data.ue.LogSource

/** A pump with a tube for the tests of shared code: temp basals in percent and extended boluses. No driver has it. */
data object TestTubedPump : PumpModel {

    override val id = PumpModelId("TEST_TUBED")
    override val description = "Tubed test pump"
    override val source: LogSource = DriverLogSource("TestTubed")

    override val limits = PumpLimits(
        bolus = DoseSteps(0.05),
        extendedBolus = ExtendedBolusLimits(step = 0.05, min = 0.05, max = null, durationStep = 30, maxDuration = 8 * 60),
        tempBasal = TempBasalLimits.Percent(step = 10, max = 200, durationStep = 60, maxDuration = 24 * 60, takes15Minutes = true, takes30Minutes = true),
        basal = BasalLimits(steps = DoseSteps(0.01), min = 0.04, max = null, canSetProfile = true, takes30MinuteRates = false),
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

/** A patch pump for the tests of shared code: temp basals in U/h, extended boluses with a limit, and no battery level. No driver has it. */
data object TestPatchPump : PumpModel {

    override val id = PumpModelId("TEST_PATCH")
    override val description = "Patch test pump"
    override val source: LogSource = DriverLogSource("TestPatch")

    override val limits = PumpLimits(
        bolus = DoseSteps(0.05),
        extendedBolus = ExtendedBolusLimits(step = 0.05, min = 0.05, max = 25.0, durationStep = 30, maxDuration = 8 * 60),
        tempBasal = TempBasalLimits.Absolute(step = 0.05, max = 15.0, durationStep = 30, maxDuration = 12 * 60, takes15Minutes = false, takes30Minutes = true),
        basal = BasalLimits(steps = DoseSteps(0.05), min = 0.05, max = 15.0, canSetProfile = true, takes30MinuteRates = true),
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
