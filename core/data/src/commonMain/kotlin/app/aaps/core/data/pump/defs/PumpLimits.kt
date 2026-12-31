package app.aaps.core.data.pump.defs

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * What a pump can do, and the steps and limits it takes. All amounts are in units of the pump.
 *
 * Null means that the pump does not have the ability, or not the limit. There are no default values, so that the compiler
 * names what the definition of a new pump forgot. A driver that reads better values from the pump changes them in its
 * [PumpDescription], not here.
 */
@Serializable
data class PumpLimits(
    val bolus: DoseSteps,
    val extendedBolus: ExtendedBolusLimits?,
    val tempBasal: TempBasalLimits?,
    val basal: BasalLimits,
    /** The pump shows a fuller reservoir as this much. */
    val maxReservoirReading: Int,
    val isPatchPump: Boolean,
    /** The user can fill the tube or prime the pump from AAPS. */
    val canRefill: Boolean,
    /** The user changes a battery, so AAPS counts its age. */
    val isBatteryReplaceable: Boolean,
    /** False when the level is no real one, or nothing to show. */
    val reportsBatteryLevel: Boolean,
    /** AAPS can read the daily totals from the pump. */
    val readsDailyTotals: Boolean,
    /** The driver decides itself when an unreachable pump is an alarm. */
    val hasOwnUnreachableAlert: Boolean,
    /** The overview shows a battery for this pump although it is a patch pump. */
    val usesHardwareLink: Boolean
)

/**
 * The step of a dose: [step], or for some pumps another one for each range of the amount.
 */
@Serializable
data class DoseSteps(val step: Double, val byAmount: List<DoseStep> = emptyList()) {

    /** The step for [amount], or null when the pump has only one. */
    fun stepByAmount(amount: Double): Double? =
        if (byAmount.isEmpty()) null else (byAmount.firstOrNull { it.from <= amount && (it.to == null || amount < it.to) } ?: byAmount.last()).step

    fun stepAt(amount: Double): Double = stepByAmount(amount) ?: step
}

/** From [from], and below [to]. Null means that the range has no end. */
@Serializable
data class DoseStep(val from: Double, val to: Double?, val step: Double)

/** Durations are in minutes. */
@Serializable
data class ExtendedBolusLimits(
    val step: Double,
    val min: Double,
    val max: Double?,
    val durationStep: Int,
    val maxDuration: Int
)

/** Durations are in minutes. */
@Serializable
sealed interface TempBasalLimits {

    val durationStep: Int
    val maxDuration: Int

    /** The pump takes 15 minutes, also when its [durationStep] is longer. */
    val takes15Minutes: Boolean

    /** The pump takes 30 minutes, also when its [durationStep] is longer. */
    val takes30Minutes: Boolean

    /** In percent of the basal rate. */
    @Serializable
    @SerialName("percent")
    data class Percent(
        val step: Int,
        val max: Int,
        override val durationStep: Int,
        override val maxDuration: Int,
        override val takes15Minutes: Boolean,
        override val takes30Minutes: Boolean
    ) : TempBasalLimits

    /** In U/h. */
    @Serializable
    @SerialName("absolute")
    data class Absolute(
        val step: Double,
        val max: Double,
        override val durationStep: Int,
        override val maxDuration: Int,
        override val takes15Minutes: Boolean,
        override val takes30Minutes: Boolean
    ) : TempBasalLimits
}

/** In U/h. */
@Serializable
data class BasalLimits(
    val steps: DoseSteps,
    val min: Double,
    val max: Double?,
    /** AAPS can write the basal profile to the pump. */
    val canSetProfile: Boolean,
    /** The profile can change each 30 minutes, and not only each hour. */
    val takes30MinuteRates: Boolean
)
