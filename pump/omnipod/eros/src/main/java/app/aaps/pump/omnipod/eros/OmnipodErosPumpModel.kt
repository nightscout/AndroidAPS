package app.aaps.pump.omnipod.eros

import app.aaps.core.data.pump.defs.BasalLimits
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
internal val OmnipodErosLogSource = DriverLogSource("OmnipodEros")

/** The Omnipod Eros. */
data object OmnipodErosPumpModel : PumpModel {

    override val id = PumpModelId("OMNIPOD_EROS")
    override val description = "Omnipod Eros"
    override val source: LogSource = OmnipodErosLogSource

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
        hasOwnUnreachableAlert = true,
        usesHardwareLink = true
    )
}

/** Puts the Omnipod Eros into the list of the pumps that AAPS knows. */
@ContributesIntoSet(AppScope::class, binding = binding<PumpModelCatalogue>())
@Inject
class OmnipodErosPumpCatalogue : PumpModelCatalogue {

    override val models: List<PumpModel> = listOf(OmnipodErosPumpModel)
}
