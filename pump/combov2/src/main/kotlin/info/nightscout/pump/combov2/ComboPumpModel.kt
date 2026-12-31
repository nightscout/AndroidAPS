package info.nightscout.pump.combov2

import app.aaps.core.data.pump.defs.BasalLimits
import app.aaps.core.data.pump.defs.DoseStep
import app.aaps.core.data.pump.defs.DoseSteps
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
internal val ComboLogSource = DriverLogSource("Combo")

/** The Accu-Chek Combo. */
data object ComboPumpModel : PumpModel {

    override val id = PumpModelId("ACCU_CHEK_COMBO")
    override val description = "Accu-Chek Combo"
    override val source: LogSource = ComboLogSource

    override val limits = PumpLimits(
        bolus = DoseSteps(0.1),
        extendedBolus = null,
        tempBasal = TempBasalLimits.Percent(step = 10, max = 500, durationStep = 15, maxDuration = 12 * 60, takes15Minutes = true, takes30Minutes = true),
        // Below 0.05 U/h the Combo takes only 0 or 0.05, and the driver rounds 0.01 - 0.024 U/h to 0: no basal at all.
        basal = BasalLimits(
            steps = DoseSteps(
                0.01,
                listOf(
                    DoseStep(0.0, 1.0, 0.01),
                    DoseStep(1.0, 10.0, 0.05),
                    DoseStep(10.0, null, 0.1)
                )
            ),
            min = 0.05, max = null, canSetProfile = true, takes30MinuteRates = false
        ),
        maxReservoirReading = 50,
        isPatchPump = false,
        canRefill = true,
        isBatteryReplaceable = true,
        reportsBatteryLevel = false,
        readsDailyTotals = true,
        hasOwnUnreachableAlert = false,
        usesHardwareLink = false
    )
}

/** Puts the Combo into the list of the pumps that AAPS knows. */
@ContributesIntoSet(AppScope::class, binding = binding<PumpModelCatalogue>())
@Inject
class ComboPumpCatalogue : PumpModelCatalogue {

    override val models: List<PumpModel> = listOf(ComboPumpModel)
}
