package app.aaps.core.data.pump.defs

import app.aaps.core.data.ue.DriverLogSource
import app.aaps.core.data.ue.LogSource
import app.aaps.core.data.ue.Sources
import kotlinx.serialization.Serializable

@Suppress("unused")
/**
 * Description of pump capabilities
 */
@Serializable
enum class PumpType(
    override val description: String,
    private val bolusSize: Double = 0.0,
    private val specialBolusSize: DoseStepSize? = null,
    private val extendedBolusSettings: DoseSettings? = null,
    private val pumpTempBasalType: PumpTempBasalType? = null,
    private val tbrSettings: DoseSettings? = null,
    private val specialBasalDurations: Array<Capability> = arrayOf(Capability.BasalRate_Duration15minAllowed, Capability.BasalRate_Duration30minAllowed),
    private val baseBasalMinValue: Double = 0.01,
    private val baseBasalMaxValue: Double? = null,
    private val baseBasalStep: Double = 1.0,
    private val baseBasalSpecialSteps: DoseStepSize? = null,
    private val pumpCapability: PumpCapability? = null,
    private val hasCustomUnreachableAlertCheck: Boolean = false,
    private val isPatchPump: Boolean = false,
    private val maxReservoirReading: Int = 50,
    private val supportBatteryLevel: Boolean = true,
    private val useHardwareLink: Boolean = false,
    override val source: LogSource = DriverLogSource("VirtualPump"),
    private val parent: PumpType? = null
) : PumpModel {

    GENERIC_AAPS(
        description = "Generic AAPS",
        bolusSize = 0.1,
        specialBolusSize = null,
        extendedBolusSettings = DoseSettings(0.05, 30, 8 * 60, 0.05),
        pumpTempBasalType = PumpTempBasalType.Percent,
        tbrSettings = DoseSettings(10.0, 30, 24 * 60, 0.0, 500.0),
        specialBasalDurations = arrayOf(Capability.BasalRate_Duration15minAllowed, Capability.BasalRate_Duration30minAllowed),
        baseBasalMinValue = 0.01,
        baseBasalStep = 0.01,
        baseBasalSpecialSteps = null,
        pumpCapability = PumpCapability.VirtualPumpCapabilities
    ),

    CELLNOVO(
        description = "Cellnovo",
        bolusSize = 0.05,
        specialBolusSize = null,
        extendedBolusSettings = DoseSettings(0.05, 30, 24 * 60, 1.0),
        pumpTempBasalType = PumpTempBasalType.Percent,
        tbrSettings = DoseSettings(5.0, 30, 24 * 60, 0.0, 200.0),
        specialBasalDurations = arrayOf(Capability.BasalRate_Duration30minAllowed),
        baseBasalMinValue = 0.05,
        baseBasalStep = 0.05,
        baseBasalSpecialSteps = null,
        pumpCapability = PumpCapability.VirtualPumpCapabilities
    ),

    ACCU_CHEK_COMBO(
        description = "Accu-Chek Combo",
        bolusSize = 0.1,
        specialBolusSize = null,
        extendedBolusSettings = DoseSettings(0.1, 15, 12 * 60, 0.1),
        pumpTempBasalType = PumpTempBasalType.Percent,
        tbrSettings = DoseSettings(10.0, 15, 12 * 60, 0.0, 500.0),
        specialBasalDurations = arrayOf(Capability.BasalRate_Duration15minAllowed, Capability.BasalRate_Duration30minAllowed),
        // Below 0.05 U/h the Combo takes only 0 or 0.05, and the driver rounds 0.01 - 0.024 U/h to 0: no basal at all.
        baseBasalMinValue = 0.05,
        baseBasalStep = 0.01,
        baseBasalSpecialSteps = DoseStepSize.ComboBasal,
        pumpCapability = PumpCapability.ComboCapabilities,
        source = DriverLogSource("Combo"),
        supportBatteryLevel = false
    ),
    ACCU_CHEK_SPIRIT(
        description = "Accu-Chek Spirit",
        bolusSize = 0.1,
        specialBolusSize = null,
        extendedBolusSettings = DoseSettings(0.1, 15, 12 * 60, 0.1),
        pumpTempBasalType = PumpTempBasalType.Percent,
        tbrSettings = DoseSettings(10.0, 15, 12 * 60, 0.0, 500.0),
        specialBasalDurations = arrayOf(Capability.BasalRate_Duration15minAllowed, Capability.BasalRate_Duration30minAllowed),
        baseBasalMinValue = 0.01,
        baseBasalStep = 0.1,
        baseBasalSpecialSteps = null,
        pumpCapability = PumpCapability.VirtualPumpCapabilities
    ),
    ACCU_CHEK_INSIGHT_VIRTUAL(
        description = "Accu-Chek Insight",
        bolusSize = 0.05,
        specialBolusSize = DoseStepSize.InsightBolus,
        extendedBolusSettings = DoseSettings(0.05, 15, 24 * 60, 0.05),
        pumpTempBasalType = PumpTempBasalType.Percent,
        tbrSettings = DoseSettings(10.0, 15, 24 * 60, 0.0, 250.0),
        specialBasalDurations = arrayOf(Capability.BasalRate_Duration15minAllowed, Capability.BasalRate_Duration30minAllowed),
        baseBasalMinValue = 0.02,
        baseBasalStep = 0.01,
        baseBasalSpecialSteps = null,
        pumpCapability = PumpCapability.InsightCapabilities
    ),
    ACCU_CHEK_INSIGHT(
        description = "Accu-Chek Insight",
        bolusSize = 0.01,
        specialBolusSize = null,
        extendedBolusSettings = DoseSettings(0.01, 15, 24 * 60, 0.05),
        pumpTempBasalType = PumpTempBasalType.Percent,
        tbrSettings = DoseSettings(10.0, 15, 24 * 60, 0.0, 250.0),
        specialBasalDurations = arrayOf(Capability.BasalRate_Duration15minAllowed, Capability.BasalRate_Duration30minAllowed),
        baseBasalMinValue = 0.02,
        baseBasalMaxValue = null,
        baseBasalStep = 0.01,
        baseBasalSpecialSteps = DoseStepSize.InsightBasal,
        pumpCapability = PumpCapability.InsightCapabilities,
        source = DriverLogSource("Insight")
    ),
    ACCU_CHEK_SOLO(
        description = "Accu-Chek Solo",
        bolusSize = 0.01,
        specialBolusSize = null,
        extendedBolusSettings = DoseSettings(0.01, 15, 24 * 60, 0.05),
        pumpTempBasalType = PumpTempBasalType.Percent,
        tbrSettings = DoseSettings(10.0, 15, 24 * 60, 0.0, 250.0),
        specialBasalDurations = arrayOf(Capability.BasalRate_Duration15minAllowed, Capability.BasalRate_Duration30minAllowed),
        baseBasalMinValue = 0.02,
        baseBasalMaxValue = null,
        baseBasalStep = 0.01,
        baseBasalSpecialSteps = DoseStepSize.InsightBolus,
        pumpCapability = PumpCapability.InsightCapabilities
    ),

    ANIMAS_VIBE(
        description = "Animas Vibe",
        bolusSize = 0.05,
        specialBolusSize = null,
        extendedBolusSettings = DoseSettings(0.05, 30, 12 * 60, 0.05),
        pumpTempBasalType = PumpTempBasalType.Percent,
        tbrSettings = DoseSettings(10.0, 30, 24 * 60, 0.0, 300.0),
        specialBasalDurations = arrayOf(Capability.BasalRate_Duration30minAllowed),
        baseBasalMinValue = 0.025,
        baseBasalMaxValue = 5.0,
        baseBasalStep = 0.0,
        baseBasalSpecialSteps = null,
        pumpCapability = PumpCapability.VirtualPumpCapabilities
    ),
    ANIMAS_PING(description = "Animas Ping", parent = ANIMAS_VIBE),
    DANA_R(
        description = "DanaR",
        bolusSize = 0.05,
        specialBolusSize = null,
        extendedBolusSettings = DoseSettings(0.05, 30, 8 * 60, 0.05),
        pumpTempBasalType = PumpTempBasalType.Percent,
        tbrSettings = DoseSettings(10.0, 60, 24 * 60, 0.0, 200.0),
        specialBasalDurations = arrayOf(Capability.BasalRate_Duration15minAllowed, Capability.BasalRate_Duration30minAllowed),
        baseBasalMinValue = 0.04,
        baseBasalStep = 0.01,
        baseBasalSpecialSteps = null,
        pumpCapability = PumpCapability.DanaCapabilities,
        source = DriverLogSource("DanaR")
    ),
    DANA_R_KOREAN(
        description = "DanaR Korean",
        bolusSize = 0.05,
        specialBolusSize = null,
        extendedBolusSettings = DoseSettings(0.05, 30, 8 * 60, 0.05),
        pumpTempBasalType = PumpTempBasalType.Percent,
        tbrSettings = DoseSettings(10.0, 60, 24 * 60, 0.0, 200.0),
        specialBasalDurations = arrayOf(Capability.BasalRate_Duration15minAllowed, Capability.BasalRate_Duration30minAllowed),
        baseBasalMinValue = 0.1,
        baseBasalStep = 0.01,
        baseBasalSpecialSteps = null,
        pumpCapability = PumpCapability.DanaCapabilities,
        source = DriverLogSource("DanaRC")
    ),
    DANA_RS(
        description = "DanaRS",
        bolusSize = 0.05,
        specialBolusSize = null,
        extendedBolusSettings = DoseSettings(0.05, 30, 8 * 60, 0.05),
        pumpTempBasalType = PumpTempBasalType.Percent,
        tbrSettings = DoseSettings(10.0, 60, 24 * 60, 0.0, 200.0),
        specialBasalDurations = arrayOf(Capability.BasalRate_Duration15minAllowed, Capability.BasalRate_Duration30minAllowed),
        baseBasalMinValue = 0.04,
        baseBasalStep = 0.01,
        baseBasalSpecialSteps = null,
        pumpCapability = PumpCapability.DanaWithHistoryCapabilities,
        source = DriverLogSource("DanaRS")
    ),
    DANA_RS_KOREAN(description = "DanaRSKorean", parent = DANA_RS),
    DANA_I(description = "DanaI", parent = DANA_RS, source = DriverLogSource("DanaI")),
    DANA_I2(description = "DanaI2", parent = DANA_RS, source = DriverLogSource("DanaI2")),
    DANA_RV2(description = "DanaRv2", parent = DANA_RS, source = DriverLogSource("DanaRv2")),
    OMNIPOD_EROS(
        description = "Omnipod Eros",
        bolusSize = 0.05,
        specialBolusSize = null,
        extendedBolusSettings = DoseSettings(0.05, 30, 8 * 60, 0.05),
        pumpTempBasalType = PumpTempBasalType.Absolute,
        tbrSettings = DoseSettings(0.05, 30, 12 * 60, 0.0, 30.0),
        specialBasalDurations = arrayOf(Capability.BasalRate_Duration30minAllowed),
        baseBasalMinValue = 0.05,
        baseBasalMaxValue = null,
        baseBasalStep = 0.05,
        baseBasalSpecialSteps = null,
        pumpCapability = PumpCapability.OmnipodCapabilities,
        hasCustomUnreachableAlertCheck = true,
        isPatchPump = true,
        maxReservoirReading = 50,
        useHardwareLink = true,
        supportBatteryLevel = false,
        source = DriverLogSource("OmnipodEros")
    ),
    OMNIPOD_DASH(
        description = "Omnipod Dash",
        bolusSize = 0.05,
        specialBolusSize = null,
        extendedBolusSettings = DoseSettings(0.05, 30, 8 * 60, 0.05),
        pumpTempBasalType = PumpTempBasalType.Absolute,
        tbrSettings = DoseSettings(0.05, 30, 12 * 60, 0.0, 30.0),
        specialBasalDurations = arrayOf(Capability.BasalRate_Duration30minAllowed),
        baseBasalMinValue = 0.05,
        baseBasalMaxValue = null,
        baseBasalStep = 0.05,
        baseBasalSpecialSteps = null,
        isPatchPump = true,
        maxReservoirReading = 50,
        pumpCapability = PumpCapability.OmnipodCapabilities,
        hasCustomUnreachableAlertCheck = false,
        supportBatteryLevel = false,
        source = DriverLogSource("OmnipodDash")
    ),
    OMNIPOD_5(
        description = "Omnipod 5",
        bolusSize = 0.05,
        specialBolusSize = null,
        extendedBolusSettings = DoseSettings(0.05, 30, 8 * 60, 0.05),
        pumpTempBasalType = PumpTempBasalType.Absolute,
        tbrSettings = DoseSettings(0.05, 30, 12 * 60, 0.0, 30.0),
        specialBasalDurations = arrayOf(Capability.BasalRate_Duration30minAllowed),
        baseBasalMinValue = 0.05,
        baseBasalMaxValue = null,
        baseBasalStep = 0.05,
        baseBasalSpecialSteps = null,
        isPatchPump = true,
        maxReservoirReading = 50,
        pumpCapability = PumpCapability.OmnipodCapabilities,
        hasCustomUnreachableAlertCheck = false,
        supportBatteryLevel = false,
        source = DriverLogSource("Omnipod5")
    ),
    MEDTRONIC_512_712(
        description = "Medtronic 512/712",
        bolusSize = 0.1,
        specialBolusSize = null,
        extendedBolusSettings = DoseSettings(0.05, 30, 8 * 60, 0.05),
        pumpTempBasalType = PumpTempBasalType.Absolute,
        tbrSettings = DoseSettings(0.05, 30, 24 * 60, 0.0, 35.0),
        specialBasalDurations = arrayOf(Capability.BasalRate_Duration30minAllowed),
        baseBasalMinValue = 0.05,
        baseBasalStep = 0.05,
        baseBasalSpecialSteps = null,
        pumpCapability = PumpCapability.MedtronicCapabilities,
        source = DriverLogSource("Medtronic")
    ),
    MEDTRONIC_515_715(
        description = "Medtronic 515/715",
        parent = MEDTRONIC_512_712
    ),
    MEDTRONIC_522_722(
        description = "Medtronic 522/722",
        parent = MEDTRONIC_512_712
    ),
    MEDTRONIC_523_723_REVEL(
        description = "Medtronic 523/723 (Revel)",
        bolusSize = 0.05,
        specialBolusSize = null,
        extendedBolusSettings = DoseSettings(0.05, 30, 8 * 60, 0.05),
        pumpTempBasalType = PumpTempBasalType.Absolute,
        tbrSettings = DoseSettings(0.05, 30, 24 * 60, 0.0, 35.0),
        specialBasalDurations = arrayOf(Capability.BasalRate_Duration30minAllowed),
        baseBasalMinValue = 0.025,
        baseBasalStep = 0.025,
        baseBasalSpecialSteps = DoseStepSize.MedtronicVeoBasal,
        pumpCapability = PumpCapability.MedtronicCapabilities,
        source = DriverLogSource("Medtronic")
    ),
    MEDTRONIC_554_754_VEO(description = "Medtronic 554/754 (Veo)", parent = MEDTRONIC_523_723_REVEL),
    MEDTRONIC_640G(
        description = "Medtronic 640G",
        bolusSize = 0.025,
        specialBolusSize = null,
        extendedBolusSettings = DoseSettings(0.05, 30, 8 * 60, 0.05),
        pumpTempBasalType = PumpTempBasalType.Absolute,
        tbrSettings = DoseSettings(0.05, 30, 24 * 60, 0.0, 35.0),
        specialBasalDurations = arrayOf(Capability.BasalRate_Duration30minAllowed),
        baseBasalMinValue = 0.025,
        baseBasalStep = 0.025,
        baseBasalSpecialSteps = DoseStepSize.MedtronicVeoBasal,
        pumpCapability = PumpCapability.VirtualPumpCapabilities
    ),

    TANDEM_T_SLIM(
        description = "Tandem t:slim",
        bolusSize = 0.01,
        specialBolusSize = null,
        extendedBolusSettings = DoseSettings(0.01, 15, 8 * 60, 0.4),
        pumpTempBasalType = PumpTempBasalType.Percent,
        tbrSettings = DoseSettings(1.0, 15, 8 * 60, 0.0, 250.0),
        specialBasalDurations = arrayOf(Capability.BasalRate_Duration15minAllowed, Capability.BasalRate_Duration30minAllowed),
        baseBasalMinValue = 0.1,
        baseBasalStep = 0.001,
        baseBasalSpecialSteps = null,
        pumpCapability = PumpCapability.VirtualPumpCapabilities
    ),
    TANDEM_T_FLEX(description = "Tandem t:flex", parent = TANDEM_T_SLIM),
    TANDEM_T_SLIM_G4(description = "Tandem t:slim G4", parent = TANDEM_T_SLIM),
    TANDEM_T_SLIM_X2(description = "Tandem t:slim X2", parent = TANDEM_T_SLIM),

    YPSOPUMP(
        description = "YpsoPump",
        bolusSize = 0.1,
        specialBolusSize = null,
        extendedBolusSettings = DoseSettings(0.1, 15, 12 * 60, 0.1),
        pumpTempBasalType = PumpTempBasalType.Percent,
        tbrSettings = DoseSettings(1.0, 15, 24 * 60, 0.0, 500.0),
        specialBasalDurations = arrayOf(Capability.BasalRate_Duration15minAllowed, Capability.BasalRate_Duration30minAllowed),
        baseBasalMinValue = 0.02,
        baseBasalMaxValue = 40.0,
        baseBasalStep = 0.01,
        baseBasalSpecialSteps = DoseStepSize.YpsopumpBasal,
        pumpCapability = PumpCapability.YpsomedCapabilities
    ),
    MDI(
        description = "MDI",
        bolusSize = 0.5,
        tbrSettings = DoseSettings(1.0, 15, 24 * 60, 0.0, 500.0),
        extendedBolusSettings = DoseSettings(0.1, 15, 12 * 60, 0.1),
        pumpCapability = PumpCapability.MDI
    ),

    // Not real pump. Used for User as a source
    USER(
        description = "USER",
        tbrSettings = DoseSettings(1.0, 15, 24 * 60, 0.0, 500.0),
        extendedBolusSettings = DoseSettings(0.1, 15, 12 * 60, 0.1),
        pumpCapability = PumpCapability.MDI,
        source = Sources.MDI
    ),

    // Not real, cached value
    CACHE(
        description = "CACHE",
        parent = USER
    ),

    //Diaconn Pump
    DIACONN_G8(
        description = "Diaconn G8",
        bolusSize = 0.01,
        specialBolusSize = null,
        extendedBolusSettings = DoseSettings(0.05, 10, 5 * 60, 0.05),
        pumpTempBasalType = PumpTempBasalType.Absolute,
        tbrSettings = DoseSettings(0.01, 30, 24 * 60, 0.0, 15.0),
        specialBasalDurations = arrayOf(Capability.BasalRate_Duration30minAllowed),
        baseBasalMinValue = 0.05,
        baseBasalMaxValue = 3.0,
        baseBasalStep = 0.01,
        baseBasalSpecialSteps = null,
        pumpCapability = PumpCapability.DiaconnCapabilities,
        source = DriverLogSource("DiaconnG8")
    ),

    //EOPatch Pump
    EOFLOW_EOPATCH2(
        description = "Eoflow Eopatch2",
        bolusSize = 0.05,
        specialBolusSize = null,
        extendedBolusSettings = DoseSettings(0.05, 30, 8 * 60, 0.05, 25.0),
        pumpTempBasalType = PumpTempBasalType.Absolute,
        tbrSettings = DoseSettings(0.05, 30, 12 * 60, 0.0, 15.0),
        specialBasalDurations = arrayOf(Capability.BasalRate_Duration30minAllowed),
        baseBasalMinValue = 0.05,
        baseBasalMaxValue = 15.0,
        baseBasalStep = 0.05,
        baseBasalSpecialSteps = null,
        pumpCapability = PumpCapability.EopatchCapabilities,
        isPatchPump = true,
        maxReservoirReading = 50,
        source = DriverLogSource("EOPatch2")
    ),

    //Medtrum Nano Pump
    MEDTRUM_NANO(
        description = "Medtrum Nano",
        bolusSize = 0.05,
        specialBolusSize = null,
        extendedBolusSettings = DoseSettings(0.05, 30, 8 * 60, 0.05, 30.0),
        pumpTempBasalType = PumpTempBasalType.Absolute,
        tbrSettings = DoseSettings(0.05, 30, 12 * 60, 0.0, 25.0),
        specialBasalDurations = arrayOf(Capability.BasalRate_Duration30minAllowed),
        baseBasalMinValue = 0.05,
        baseBasalMaxValue = 25.0,
        baseBasalStep = 0.05,
        baseBasalSpecialSteps = null,
        pumpCapability = PumpCapability.MedtrumCapabilities,
        isPatchPump = true,
        maxReservoirReading = 200,
        source = DriverLogSource("Medtrum")
    ),
    MEDTRUM_300U(
        description = "Medtrum 300U",
        bolusSize = 0.05,
        specialBolusSize = null,
        extendedBolusSettings = DoseSettings(0.05, 30, 8 * 60, 0.05, 30.0),
        pumpTempBasalType = PumpTempBasalType.Absolute,
        tbrSettings = DoseSettings(0.05, 30, 12 * 60, 0.0, 30.0),
        specialBasalDurations = arrayOf(Capability.BasalRate_Duration30minAllowed),
        baseBasalMinValue = 0.05,
        baseBasalMaxValue = 30.0,
        baseBasalStep = 0.05,
        baseBasalSpecialSteps = null,
        pumpCapability = PumpCapability.MedtrumCapabilities,
        isPatchPump = true,
        maxReservoirReading = 300,
        source = DriverLogSource("Medtrum")
    ),
    MEDTRUM_UNTESTED(
        description = "Medtrum untested",
        parent = MEDTRUM_NANO
    ),

    CAREMEDI_CARELEVO(
        description = "Carelevo",
        bolusSize = 0.05,
        specialBolusSize = null,
        extendedBolusSettings = DoseSettings(0.05, 30, 8 * 60, 0.05, 25.0),
        pumpTempBasalType = PumpTempBasalType.Absolute,
        tbrSettings = DoseSettings(0.05, 30, 12 * 60, 0.0, 15.0),
        specialBasalDurations = arrayOf(Capability.BasalRate_Duration30minAllowed),
        baseBasalMinValue = 0.05,
        baseBasalMaxValue = 15.0,
        baseBasalStep = 0.05,
        baseBasalSpecialSteps = null,
        pumpCapability = PumpCapability.CarelevoCapabilities,
        isPatchPump = true,
        maxReservoirReading = 300,
        source = DriverLogSource("Carelevo")
    ),
    EQUIL(
        description = "Equil",
        bolusSize = 0.05,
        specialBolusSize = null,
        extendedBolusSettings = DoseSettings(0.05, 30, 5 * 60, 0.05),
        pumpTempBasalType = PumpTempBasalType.Absolute,
        tbrSettings = DoseSettings(0.05, 30, 24 * 60, 0.0, 35.0),
        specialBasalDurations = arrayOf(Capability.BasalRate_Duration30minAllowed),
        baseBasalMinValue = 0.05,
        baseBasalMaxValue = 3.0,
        baseBasalStep = 0.01,
        baseBasalSpecialSteps = null,
        pumpCapability = PumpCapability.EquilCapabilities,
        isPatchPump = true,
        maxReservoirReading = 200,
        source = DriverLogSource("Equil"),
        useHardwareLink = true,
    );

    override val id: PumpModelId get() = PumpModelId(name)

    override val limits: PumpLimits by lazy {
        val capability = checkNotNull(parent?.pumpCapability ?: pumpCapability)
        PumpLimits(
            bolus = DoseSteps(parent?.bolusSize ?: bolusSize, (parent?.specialBolusSize ?: specialBolusSize)?.steps.orEmpty()),
            extendedBolus = extendedBolusLimits().takeIf { capability.hasCapability(Capability.ExtendedBolus) },
            tempBasal = tempBasalLimits().takeIf { capability.hasCapability(Capability.TempBasal) },
            basal = BasalLimits(
                steps = DoseSteps(parent?.baseBasalStep ?: baseBasalStep, (parent?.baseBasalSpecialSteps ?: baseBasalSpecialSteps)?.steps.orEmpty()),
                min = parent?.baseBasalMinValue ?: baseBasalMinValue,
                max = parent?.baseBasalMaxValue ?: baseBasalMaxValue,
                canSetProfile = capability.hasCapability(Capability.BasalProfileSet),
                takes30MinuteRates = capability.hasCapability(Capability.BasalRate30min)
            ),
            maxReservoirReading = parent?.maxReservoirReading ?: maxReservoirReading,
            isPatchPump = parent?.isPatchPump ?: isPatchPump,
            canRefill = capability.hasCapability(Capability.Refill),
            isBatteryReplaceable = capability.hasCapability(Capability.ReplaceBattery),
            reportsBatteryLevel = supportBatteryLevel,
            readsDailyTotals = capability.hasCapability(Capability.TDD),
            hasOwnUnreachableAlert = hasCustomUnreachableAlertCheck,
            usesHardwareLink = useHardwareLink
        )
    }

    private fun extendedBolusLimits(): ExtendedBolusLimits? = (parent?.extendedBolusSettings ?: extendedBolusSettings)?.run {
        ExtendedBolusLimits(step = step, min = minDose, max = maxDose.takeIf { it < Double.MAX_VALUE }, durationStep = durationStep, maxDuration = maxDuration)
    }

    private fun tempBasalLimits(): TempBasalLimits? = (parent?.tbrSettings ?: tbrSettings)?.run {
        val durations = parent?.specialBasalDurations ?: specialBasalDurations
        val takes15 = Capability.BasalRate_Duration15minAllowed in durations
        val takes30 = Capability.BasalRate_Duration30minAllowed in durations
        when (parent?.pumpTempBasalType ?: pumpTempBasalType) {
            PumpTempBasalType.Percent  -> TempBasalLimits.Percent(step.toInt(), maxDose.toInt(), durationStep, maxDuration, takes15, takes30)
            PumpTempBasalType.Absolute -> TempBasalLimits.Absolute(step, maxDose, durationStep, maxDuration, takes15, takes30)
            null                       -> null
        }
    }

    companion object {

        /**
         * Types that only tag records, a user entry or a cached value. They are not pumps, so a list of pumps
         * does not offer them and [getByDescription] does not return them.
         */
        val RECORD_TAGS: Set<PumpType> = setOf(USER, CACHE)

        /**
         * The pump type with this description. ACCU_CHEK_INSIGHT and ACCU_CHEK_INSIGHT_VIRTUAL (the old
         * database type) are both "Accu-Chek Insight", so the one the real driver uses wins: a client of an
         * Insight master must step like the pump, not by the table of the old type. A description of one of
         * the [RECORD_TAGS] gives GENERIC_AAPS, the same as an unknown one.
         */
        fun getByDescription(desc: String): PumpType =
            entries.firstOrNull { it.description == desc && it != ACCU_CHEK_INSIGHT_VIRTUAL && it !in RECORD_TAGS } ?: GENERIC_AAPS

        fun fromString(name: String?) = entries.firstOrNull { it.name == name }
    }
}