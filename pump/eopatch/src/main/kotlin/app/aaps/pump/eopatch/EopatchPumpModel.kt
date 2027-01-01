package app.aaps.pump.eopatch

import app.aaps.core.data.pump.defs.BasalLimits
import app.aaps.core.data.pump.defs.DoseSteps
import app.aaps.core.data.pump.defs.ExtendedBolusLimits
import app.aaps.core.data.pump.defs.PumpLimits
import app.aaps.core.data.pump.defs.PumpModel
import app.aaps.core.data.pump.defs.PumpModelId
import app.aaps.core.data.pump.defs.TempBasalLimits
import app.aaps.core.data.ue.DriverLogSource
import app.aaps.core.data.ue.LogSource
import app.aaps.core.interfaces.pump.defs.PumpModelCatalogue
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding

/** The name of this driver in the user log. */
internal val EOPatch2LogSource = DriverLogSource("EOPatch2")

/** The Eoflow Eopatch2 patch pump. */
data object EopatchPumpModel : PumpModel {

    override val id = PumpModelId("EOFLOW_EOPATCH2")
    override val description = "Eoflow Eopatch2"
    override val source: LogSource = EOPatch2LogSource

    override val limits = PumpLimits(
        bolus = DoseSteps(0.05),
        extendedBolus = ExtendedBolusLimits(step = 0.05, min = 0.05, max = 25.0, durationStep = 30, maxDuration = 8 * 60),
        tempBasal = TempBasalLimits.Absolute(step = 0.05, max = 15.0, durationStep = 30, maxDuration = 12 * 60, takes15Minutes = false, takes30Minutes = true),
        basal = BasalLimits(steps = DoseSteps(0.05), min = 0.05, max = 15.0, canSetProfile = true, takes30MinuteRates = true),
        maxReservoirReading = 50,
        isPatchPump = true,
        canRefill = false,
        isBatteryReplaceable = false,
        reportsBatteryLevel = true,
        readsDailyTotals = false,
        hasOwnUnreachableAlert = false,
        usesHardwareLink = false
    )
}

/** Puts the EOPatch into the list of the pumps that AAPS knows. */
@ContributesIntoSet(AppScope::class, binding = binding<PumpModelCatalogue>())
@Inject
class EopatchPumpCatalogue : PumpModelCatalogue {

    override val models: List<PumpModel> = listOf(EopatchPumpModel)
}
