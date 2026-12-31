package app.aaps.pump.medtronic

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
internal val MedtronicLogSource = DriverLogSource("Medtronic")

// The old shared list had no log name for some models, so their entries have the name of the virtual pump.
private val OldLogSource = DriverLogSource("VirtualPump")

private val OldBasal = BasalLimits(steps = DoseSteps(0.05), min = 0.05, max = null, canSetProfile = true, takes30MinuteRates = false)
private val FineBasal = BasalLimits(
    steps = DoseSteps(
        0.025,
        listOf(
            DoseStep(0.0, 1.0, 0.025),
            DoseStep(1.0, 10.0, 0.05),
            DoseStep(10.0, null, 0.1)
        )
    ),
    min = 0.025, max = null, canSetProfile = true, takes30MinuteRates = false
)

/**
 * The Medtronic pumps of this driver. The name of an entry is the id of the pump in the saved treatments, so it never
 * changes.
 */
enum class MedtronicPumpModel(
    override val description: String,
    override val source: LogSource,
    bolusStep: Double,
    basal: BasalLimits
) : PumpModel {

    MEDTRONIC_512_712("Medtronic 512/712", MedtronicLogSource, bolusStep = 0.1, basal = OldBasal),
    MEDTRONIC_515_715("Medtronic 515/715", OldLogSource, bolusStep = 0.1, basal = OldBasal),
    MEDTRONIC_522_722("Medtronic 522/722", OldLogSource, bolusStep = 0.1, basal = OldBasal),
    MEDTRONIC_523_723_REVEL("Medtronic 523/723 (Revel)", MedtronicLogSource, bolusStep = 0.05, basal = FineBasal),
    MEDTRONIC_554_754_VEO("Medtronic 554/754 (Veo)", OldLogSource, bolusStep = 0.05, basal = FineBasal);

    override val id: PumpModelId get() = PumpModelId(name)

    override val limits: PumpLimits = PumpLimits(
        bolus = DoseSteps(bolusStep),
        extendedBolus = null,
        tempBasal = TempBasalLimits.Absolute(step = 0.05, max = 35.0, durationStep = 30, maxDuration = 24 * 60, takes15Minutes = false, takes30Minutes = true),
        basal = basal,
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

/** Puts the Medtronic pumps into the list of the pumps that AAPS knows. */
@ContributesIntoSet(AppScope::class, binding = binding<PumpModelCatalogue>())
@Inject
class MedtronicPumpCatalogue : PumpModelCatalogue {

    override val models: List<PumpModel> = MedtronicPumpModel.entries
}
