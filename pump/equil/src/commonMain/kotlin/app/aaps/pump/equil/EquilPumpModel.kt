package app.aaps.pump.equil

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
internal val EquilLogSource = DriverLogSource("Equil")

/** The Equil patch pump. */
data object EquilPumpModel : PumpModel {

    override val id = PumpModelId("EQUIL")
    override val description = "Equil"
    override val source: LogSource = EquilLogSource

    override val limits = PumpLimits(
        bolus = DoseSteps(0.05),
        extendedBolus = ExtendedBolusLimits(step = 0.05, min = 0.05, max = null, durationStep = 30, maxDuration = 5 * 60),
        tempBasal = TempBasalLimits.Absolute(step = 0.05, max = 35.0, durationStep = 30, maxDuration = 24 * 60, takes15Minutes = false, takes30Minutes = true),
        basal = BasalLimits(steps = DoseSteps(0.01), min = 0.05, max = 3.0, canSetProfile = true, takes30MinuteRates = false),
        maxReservoirReading = 200,
        isPatchPump = true,
        // Users asked for Prime/Fill. The pump can be detached from the base plate, so the prime can go into the air.
        // It is a PRIMING bolus and adds no IOB, so a prime while the pump is attached is insulin the loop does not see.
        canRefill = true,
        // The wizard fits the charged battery.
        isBatteryReplaceable = false,
        reportsBatteryLevel = true,
        // The driver cannot read daily totals from the pump (loadTDDs always failed), so AAPS counts them itself.
        readsDailyTotals = false,
        hasOwnUnreachableAlert = false,
        usesHardwareLink = true
    )
}
