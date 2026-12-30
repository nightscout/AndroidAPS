package app.aaps.pump.insight

import app.aaps.core.data.pump.defs.BasalLimits
import app.aaps.core.data.pump.defs.DoseStep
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
internal val InsightLogSource = DriverLogSource("Insight")

/** The Accu-Chek Insight. */
data object InsightPumpModel : PumpModel {

    override val id = PumpModelId("ACCU_CHEK_INSIGHT")
    override val description = "Accu-Chek Insight"
    override val source: LogSource = InsightLogSource

    override val limits = PumpLimits(
        bolus = DoseSteps(0.01),
        extendedBolus = ExtendedBolusLimits(step = 0.01, min = 0.05, max = null, durationStep = 15, maxDuration = 24 * 60),
        tempBasal = TempBasalLimits.Percent(step = 10, max = 250, durationStep = 15, maxDuration = 24 * 60, takes15Minutes = true, takes30Minutes = true),
        basal = BasalLimits(
            steps = DoseSteps(
                0.01,
                listOf(
                    DoseStep(0.0, 5.0, 0.01),
                    DoseStep(5.0, null, 0.1)
                )
            ),
            min = 0.02, max = null, canSetProfile = true, takes30MinuteRates = true
        ),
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

/** Puts the Insight into the list of the pumps that AAPS knows. */
@ContributesIntoSet(AppScope::class, binding = binding<PumpModelCatalogue>())
@Inject
class InsightPumpCatalogue : PumpModelCatalogue {

    override val models: List<PumpModel> = listOf(InsightPumpModel)
}
