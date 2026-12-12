package app.aaps.ui.compose.overview.chips

import androidx.compose.runtime.Immutable

/**
 * What the overview chips show.
 *
 * Kept in their own file rather than beside `ChipsViewModel`: these are plain values with no Android
 * in them, and every composable and preview that reads them can then be shared code.
 */
@Immutable
data class IobUiState(
    val text: String = "",
    val iobTotal: Double = 0.0
)

/**
 * @param text the COB value with its unit, e.g. "12 g", without the carbs for later
 * @param futureCarbs the carbs entered for a later time, in g, not counted in COB yet; 0 when there are none
 * @param carbsReq the carbs the loop asks for, in g; 0 when none are asked for
 * @param slowAbsorption carbs absorbed slower than the minimum rate for a large part of the last hour, so COB
 *   may be too high (`slowAbsorptionWarning`); only while there is COB
 */
@Immutable
data class CobUiState(
    val text: String = "",
    val futureCarbs: Int = 0,
    val carbsReq: Int = 0,
    val cobValue: Double = 0.0,
    val slowAbsorption: Boolean = false
)

/**
 * @param dialogText the numbers for the chip's dialog, one per line
 * @param ratio the last autosens ratio, 1.0 when unknown: the chip's words come from it
 * @param isVariableIsf the algorithm uses a variable ISF (Dynamic ISF): the dialog says it changes with BG
 */
@Immutable
data class SensitivityUiState(
    val dialogText: String = "",
    val ratio: Double = 1.0,
    val isEnabled: Boolean = true,
    val hasData: Boolean = false,
    val isVariableIsf: Boolean = false
)
