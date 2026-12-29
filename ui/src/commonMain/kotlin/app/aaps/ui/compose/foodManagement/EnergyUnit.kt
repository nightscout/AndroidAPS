package app.aaps.ui.compose.foodManagement

import app.aaps.core.data.configuration.Constants
import kotlin.math.roundToInt

/**
 * The unit in which the user reads and types the energy of a food. A food always keeps its energy in
 * kJ, as Nightscout does: kcal is only a way to show and type it.
 */
enum class EnergyUnit {

    KJ, KCAL;

    /** [kj] in this unit. */
    fun fromKj(kj: Double): Double = if (this == KCAL) kj / Constants.KJ_PER_KCAL else kj

    /** [value], typed in this unit, in kJ. */
    fun toKj(value: Double): Double = if (this == KCAL) value * Constants.KJ_PER_KCAL else value

    /** [kj] as typed in the editor in this unit: a whole number, or empty when not known. */
    fun format(kj: Double?): String = kj?.let { fromKj(it).roundToInt().toString() }.orEmpty()

    /** The text after the value. Not translated: kJ and kcal are the same in every language. */
    val symbol: String get() = if (this == KCAL) "kcal" else "kJ"
}
