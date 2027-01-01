package app.aaps.pump.medtrum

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
internal val MedtrumLogSource = DriverLogSource("Medtrum")

/**
 * The Medtrum patch pumps. The name of an entry is the id of the pump in the saved treatments, so it never changes.
 *
 * [maxRate] is the highest basal rate, also of a temporary one, in U/h.
 */
enum class MedtrumPumpModel(
    override val description: String,
    maxRate: Double,
    maxReservoirReading: Int,
    override val source: LogSource = MedtrumLogSource
) : PumpModel {

    MEDTRUM_NANO("Medtrum Nano", maxRate = 25.0, maxReservoirReading = 200),
    MEDTRUM_300U("Medtrum 300U", maxRate = 30.0, maxReservoirReading = 300),

    // A patch that this driver does not know: the limits of the Nano.
    // The old shared list had no log name for this one, so its entries have the name of the virtual pump.
    MEDTRUM_UNTESTED("Medtrum untested", maxRate = 25.0, maxReservoirReading = 200, source = DriverLogSource("VirtualPump"));

    override val id: PumpModelId get() = PumpModelId(name)

    override val limits: PumpLimits = PumpLimits(
        bolus = DoseSteps(0.05),
        // The patch can give an extended bolus, but the driver does not (yet).
        extendedBolus = null,
        tempBasal = TempBasalLimits.Absolute(step = 0.05, max = maxRate, durationStep = 30, maxDuration = 12 * 60, takes15Minutes = false, takes30Minutes = true),
        basal = BasalLimits(steps = DoseSteps(0.05), min = 0.05, max = maxRate, canSetProfile = true, takes30MinuteRates = true),
        maxReservoirReading = maxReservoirReading,
        isPatchPump = true,
        canRefill = false,
        isBatteryReplaceable = false,
        reportsBatteryLevel = true,
        readsDailyTotals = true,
        hasOwnUnreachableAlert = false,
        usesHardwareLink = false
    )
}

/** Puts the Medtrum pumps into the list of the pumps that AAPS knows. */
@ContributesIntoSet(AppScope::class, binding = binding<PumpModelCatalogue>())
@Inject
class MedtrumPumpCatalogue : PumpModelCatalogue {

    override val models: List<PumpModel> = MedtrumPumpModel.entries
}
