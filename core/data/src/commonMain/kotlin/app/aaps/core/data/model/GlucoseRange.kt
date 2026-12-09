package app.aaps.core.data.model

import app.aaps.core.data.configuration.Constants

/**
 * A glucose range - a difference between two glucose values, not a glucose value - stored as one
 * number whose size says its unit:
 * - 0 means off,
 * - a value below [MMOL_LIMIT] is mmol/L,
 * - a value from [MMOL_LIMIT] up is mg/dL.
 *
 * This is how `openapsama_smb_delivery_ratio_bg_range` has always been stored and read, also by the
 * AutoISF reference `determine-basal.js` and by every released AAPS. The setting is synced between
 * master and clients, so the stored form stays as it is: a master and a client of different versions
 * then still read the same number the same way. Only the screen converts.
 *
 * Do not use the detection for glucose values here (`ProfileUtil.convertToMgdlDetect`, where below
 * 36 is mmol/L). A range of 30 mg/dL is a normal value, and that rule reads it as 30 mmol/L.
 */
object GlucoseRange {

    /** A stored value below this is mmol/L, a value from this up is mg/dL. */
    const val MMOL_LIMIT = 10.0

    /** The stored value in mg/dL. */
    fun toMgdl(stored: Double): Double =
        if (stored < MMOL_LIMIT) stored * Constants.MMOLL_TO_MGDL else stored

    /** The stored value in [units], to show it. */
    fun toUnits(stored: Double, units: GlucoseUnit): Double = when (units) {
        GlucoseUnit.MGDL -> toMgdl(stored)
        GlucoseUnit.MMOL -> if (stored < MMOL_LIMIT) stored else stored * Constants.MGDL_TO_MMOLL
    }

    /**
     * The number to store for [value] in [units]. It keeps the user's unit where the size of the number
     * says that unit. Where it does not, the value is stored in the other unit, so it is read back as
     * exactly what the user chose:
     * - 10 mmol/L or more would be read as mg/dL, so it is stored in mg/dL,
     * - a mg/dL value below 10 would be read as mmol/L, so it is stored in mmol/L.
     */
    fun fromUnits(value: Double, units: GlucoseUnit): Double = when {
        value <= 0.0                                     -> 0.0
        units == GlucoseUnit.MMOL && value >= MMOL_LIMIT -> value * Constants.MMOLL_TO_MGDL
        units == GlucoseUnit.MGDL && value < MMOL_LIMIT  -> value * Constants.MGDL_TO_MMOLL
        else                                             -> value
    }
}
