package app.aaps.pump.tandem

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
internal val TandemLogSource = DriverLogSource("Tandem")

/** The Tandem Mobi. */
data object TandemMobiPumpModel : PumpModel {

    override val id = PumpModelId("TANDEM_MOBI_BT")
    override val description = "Tandem Mobi"
    override val source: LogSource = TandemLogSource

    override val limits = PumpLimits(
        bolus = DoseSteps(0.01),
        // The driver does not give extended boluses.
        extendedBolus = null,
        tempBasal = TempBasalLimits.Percent(step = 5, max = 250, durationStep = 15, maxDuration = 72 * 60, takes15Minutes = true, takes30Minutes = true),
        basal = BasalLimits(
            // The pump takes no rate between 0 and 0.1 U/h.
            steps = DoseSteps(
                0.001,
                listOf(
                    DoseStep(0.0, 0.1, 0.1),
                    DoseStep(0.1, null, 0.001)
                )
            ),
            min = 0.1, max = null, canSetProfile = true, takes30MinuteRates = true
        ),
        maxReservoirReading = 50,
        isPatchPump = false,
        canRefill = true,
        isBatteryReplaceable = false,
        reportsBatteryLevel = true,
        readsDailyTotals = false,
        hasOwnUnreachableAlert = false,
        usesHardwareLink = false
    )
}

/** Puts the Tandem Mobi into the list of the pumps that AAPS knows. */
@ContributesIntoSet(AppScope::class, binding = binding<PumpModelCatalogue>())
@Inject
class TandemPumpCatalogue : PumpModelCatalogue {

    override val models: List<PumpModel> = listOf(TandemMobiPumpModel)
}
