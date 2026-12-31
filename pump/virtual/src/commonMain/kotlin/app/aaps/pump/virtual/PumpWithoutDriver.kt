package app.aaps.pump.virtual

import app.aaps.core.data.pump.defs.BasalLimits
import app.aaps.core.data.pump.defs.DoseStep
import app.aaps.core.data.pump.defs.DoseSteps
import app.aaps.core.data.pump.defs.ExtendedBolusLimits
import app.aaps.core.data.pump.defs.PumpLimits
import app.aaps.core.data.pump.defs.PumpModel
import app.aaps.core.data.pump.defs.PumpModelId
import app.aaps.core.data.pump.defs.TempBasalLimits
import app.aaps.core.data.ue.LogSource

private fun limits(
    bolusStep: Double,
    extendedBolus: ExtendedBolusLimits,
    tempBasal: TempBasalLimits,
    basal: BasalLimits,
    readsDailyTotals: Boolean = false
) = PumpLimits(
    bolus = DoseSteps(bolusStep),
    extendedBolus = extendedBolus,
    tempBasal = tempBasal,
    basal = basal,
    maxReservoirReading = 50,
    isPatchPump = false,
    canRefill = true,
    isBatteryReplaceable = true,
    reportsBatteryLevel = true,
    readsDailyTotals = readsDailyTotals,
    hasOwnUnreachableAlert = false,
    usesHardwareLink = false
)

private val AnimasLimits = limits(
    bolusStep = 0.05,
    extendedBolus = ExtendedBolusLimits(step = 0.05, min = 0.05, max = null, durationStep = 30, maxDuration = 12 * 60),
    tempBasal = TempBasalLimits.Percent(step = 10, max = 300, durationStep = 30, maxDuration = 24 * 60, takes15Minutes = false, takes30Minutes = true),
    basal = BasalLimits(steps = DoseSteps(0.0), min = 0.025, max = 5.0, canSetProfile = true, takes30MinuteRates = false)
)

private val TandemLimits = limits(
    bolusStep = 0.01,
    extendedBolus = ExtendedBolusLimits(step = 0.01, min = 0.4, max = null, durationStep = 15, maxDuration = 8 * 60),
    tempBasal = TempBasalLimits.Percent(step = 1, max = 250, durationStep = 15, maxDuration = 8 * 60, takes15Minutes = true, takes30Minutes = true),
    basal = BasalLimits(steps = DoseSteps(0.001), min = 0.1, max = null, canSetProfile = true, takes30MinuteRates = false)
)

/**
 * The pumps that no driver supports. The virtual pump can stand for each of them.
 *
 * The name of an entry is the id of the pump in the saved treatments, so it never changes. The list is internal, so that no
 * driver takes its pump from here. When a pump gets a driver, the driver defines it with the same id, and its entry here goes.
 */
internal enum class PumpWithoutDriver(override val description: String, override val limits: PumpLimits) : PumpModel {

    CELLNOVO(
        "Cellnovo",
        limits(
            bolusStep = 0.05,
            extendedBolus = ExtendedBolusLimits(step = 0.05, min = 1.0, max = null, durationStep = 30, maxDuration = 24 * 60),
            tempBasal = TempBasalLimits.Percent(step = 5, max = 200, durationStep = 30, maxDuration = 24 * 60, takes15Minutes = false, takes30Minutes = true),
            basal = BasalLimits(steps = DoseSteps(0.05), min = 0.05, max = null, canSetProfile = true, takes30MinuteRates = false)
        )
    ),
    ACCU_CHEK_SPIRIT(
        "Accu-Chek Spirit",
        limits(
            bolusStep = 0.1,
            extendedBolus = ExtendedBolusLimits(step = 0.1, min = 0.1, max = null, durationStep = 15, maxDuration = 12 * 60),
            tempBasal = TempBasalLimits.Percent(step = 10, max = 500, durationStep = 15, maxDuration = 12 * 60, takes15Minutes = true, takes30Minutes = true),
            basal = BasalLimits(steps = DoseSteps(0.1), min = 0.01, max = null, canSetProfile = true, takes30MinuteRates = false)
        )
    ),
    ACCU_CHEK_SOLO(
        "Accu-Chek Solo",
        limits(
            bolusStep = 0.01,
            extendedBolus = ExtendedBolusLimits(step = 0.01, min = 0.05, max = null, durationStep = 15, maxDuration = 24 * 60),
            tempBasal = TempBasalLimits.Percent(step = 10, max = 250, durationStep = 15, maxDuration = 24 * 60, takes15Minutes = true, takes30Minutes = true),
            basal = BasalLimits(
                steps = DoseSteps(0.01, listOf(DoseStep(0.0, 2.0, 0.05), DoseStep(2.0, 5.0, 0.1), DoseStep(5.0, 10.0, 0.2), DoseStep(10.0, null, 0.5))),
                min = 0.02, max = null, canSetProfile = true, takes30MinuteRates = true
            )
        )
    ),
    ANIMAS_VIBE("Animas Vibe", AnimasLimits),
    ANIMAS_PING("Animas Ping", AnimasLimits),
    MEDTRONIC_640G(
        "Medtronic 640G",
        limits(
            bolusStep = 0.025,
            extendedBolus = ExtendedBolusLimits(step = 0.05, min = 0.05, max = null, durationStep = 30, maxDuration = 8 * 60),
            tempBasal = TempBasalLimits.Absolute(step = 0.05, max = 35.0, durationStep = 30, maxDuration = 24 * 60, takes15Minutes = false, takes30Minutes = true),
            basal = BasalLimits(
                steps = DoseSteps(0.025, listOf(DoseStep(0.0, 1.0, 0.025), DoseStep(1.0, 10.0, 0.05), DoseStep(10.0, null, 0.1))),
                min = 0.025, max = null, canSetProfile = true, takes30MinuteRates = false
            )
        )
    ),
    TANDEM_T_SLIM("Tandem t:slim", TandemLimits),
    TANDEM_T_FLEX("Tandem t:flex", TandemLimits),
    TANDEM_T_SLIM_G4("Tandem t:slim G4", TandemLimits),
    TANDEM_T_SLIM_X2("Tandem t:slim X2", TandemLimits),
    YPSOPUMP(
        "YpsoPump",
        limits(
            bolusStep = 0.1,
            extendedBolus = ExtendedBolusLimits(step = 0.1, min = 0.1, max = null, durationStep = 15, maxDuration = 12 * 60),
            tempBasal = TempBasalLimits.Percent(step = 1, max = 500, durationStep = 15, maxDuration = 24 * 60, takes15Minutes = true, takes30Minutes = true),
            basal = BasalLimits(
                steps = DoseSteps(0.01, listOf(DoseStep(0.0, 1.0, 0.01), DoseStep(1.0, 2.0, 0.02), DoseStep(2.0, 15.0, 0.1), DoseStep(15.0, 40.0, 0.5))),
                min = 0.02, max = 40.0, canSetProfile = true, takes30MinuteRates = false
            ),
            readsDailyTotals = true
        )
    ),

    /** No pump: the user gives the insulin with a pen. */
    MDI(
        "MDI",
        PumpLimits(
            bolus = DoseSteps(0.5),
            extendedBolus = null,
            tempBasal = null,
            basal = BasalLimits(steps = DoseSteps(1.0), min = 0.01, max = null, canSetProfile = false, takes30MinuteRates = false),
            maxReservoirReading = 50,
            isPatchPump = false,
            canRefill = false,
            isBatteryReplaceable = false,
            reportsBatteryLevel = true,
            readsDailyTotals = false,
            hasOwnUnreachableAlert = false,
            usesHardwareLink = false
        )
    );

    override val id: PumpModelId get() = PumpModelId(name)

    override val source: LogSource get() = VirtualPumpLogSource
}
