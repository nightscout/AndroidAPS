package app.aaps.core.data.model

/**
 * What kind of meal the carbs of a bolus wizard entry are. The type splits the entered grams into
 * carbs eaten now and extended carbs (eCarbs) that start later and are spread over some hours.
 *
 * Bread is the plain case: all carbs now, no eCarbs. Cake and pizza move part of the carbs to
 * eCarbs, because fat and protein slow the rise. Pizza has its own split for fast insulin
 * (see [isFastInsulin]): it peaks early, so less is given now and more goes to eCarbs.
 */
enum class CarbsType(private val normal: CarbsSplit, private val fast: CarbsSplit = normal) {

    BREAD(CarbsSplit(carbsPercent = 100, eCarbsPercent = 0, eCarbsDelayMinutes = 0, eCarbsDurationHours = 0)),
    CAKE(CarbsSplit(carbsPercent = 90, eCarbsPercent = 20, eCarbsDelayMinutes = 60, eCarbsDurationHours = 2)),
    PIZZA(
        normal = CarbsSplit(carbsPercent = 80, eCarbsPercent = 35, eCarbsDelayMinutes = 60, eCarbsDurationHours = 3),
        fast = CarbsSplit(carbsPercent = 25, eCarbsPercent = 90, eCarbsDelayMinutes = 60, eCarbsDurationHours = 4)
    );

    /** The split to use, [fastInsulin] from [isFastInsulin]. */
    fun split(fastInsulin: Boolean): CarbsSplit = if (fastInsulin) fast else normal

    companion object {

        /** Fiasp (ultra-rapid, 55 min) and Lyumjev (45 min) peak at or before this. Novorapid and Humalog peak at 75. */
        const val FAST_INSULIN_MAX_PEAK_MINUTES = 55

        /** True when the insulin peaks at [peakMinutes] or earlier. Unknown insulin (null) counts as normal. */
        fun isFastInsulin(peakMinutes: Int?): Boolean = peakMinutes != null && peakMinutes <= FAST_INSULIN_MAX_PEAK_MINUTES
    }
}

/** How a [CarbsType] splits the grams. Carbs now and eCarbs may add up to more than 100 %, on purpose. */
data class CarbsSplit(
    val carbsPercent: Int,
    val eCarbsPercent: Int,
    val eCarbsDelayMinutes: Int,
    val eCarbsDurationHours: Int
) {

    /** The part of [totalCarbs] that is eaten now and goes into the calculation. */
    fun carbsNow(totalCarbs: Int): Int = totalCarbs * carbsPercent / 100

    /** The part of [totalCarbs] that is entered as eCarbs, 0 for bread. */
    fun eCarbs(totalCarbs: Int): Int = totalCarbs * eCarbsPercent / 100
}
