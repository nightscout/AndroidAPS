package app.aaps.pump.dana

import app.aaps.core.data.pump.defs.BasalLimits
import app.aaps.core.data.pump.defs.DoseSteps
import app.aaps.core.data.pump.defs.ExtendedBolusLimits
import app.aaps.core.data.pump.defs.PumpLimits
import app.aaps.core.data.pump.defs.PumpModel
import app.aaps.core.data.pump.defs.PumpModelId
import app.aaps.core.data.pump.defs.TempBasalLimits
import app.aaps.core.data.ue.DriverLogSource
import app.aaps.core.data.ue.LogSource

/**
 * The Dana pumps. The name of an entry is the id of the pump in the saved treatments, so it never changes.
 *
 * They have the same limits. Only the lowest basal rate of the Korean DanaR is another one. The steps that the user has
 * set in the pump are not here: [DanaPump.applyReadSteps] puts them into the description.
 */
enum class DanaPumpModel(
    override val description: String,
    override val source: LogSource,
    lowestBasal: Double = 0.04
) : PumpModel {

    DANA_R("DanaR", DanaLogSources.DanaR),
    DANA_R_KOREAN("DanaR Korean", DanaLogSources.DanaRC, lowestBasal = 0.1),
    DANA_RV2("DanaRv2", DanaLogSources.DanaRv2),
    DANA_RS("DanaRS", DanaLogSources.DanaRS),

    // The old shared list had no log name for this one, so its entries have the name of the virtual pump.
    DANA_RS_KOREAN("DanaRSKorean", DriverLogSource("VirtualPump")),
    DANA_I("DanaI", DanaLogSources.DanaI),
    DANA_I2("DanaI2", DanaLogSources.DanaI2);

    override val id: PumpModelId get() = PumpModelId(name)

    override val limits: PumpLimits = PumpLimits(
        bolus = DoseSteps(0.05),
        extendedBolus = ExtendedBolusLimits(step = 0.05, min = 0.05, max = null, durationStep = 30, maxDuration = 8 * 60),
        tempBasal = TempBasalLimits.Percent(step = 10, max = 200, durationStep = 60, maxDuration = 24 * 60, takes15Minutes = true, takes30Minutes = true),
        basal = BasalLimits(steps = DoseSteps(0.01), min = lowestBasal, max = null, canSetProfile = true, takes30MinuteRates = false),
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
