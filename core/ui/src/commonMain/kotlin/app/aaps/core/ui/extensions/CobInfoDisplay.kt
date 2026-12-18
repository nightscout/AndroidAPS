package app.aaps.core.ui.extensions

import app.aaps.core.data.iob.CobInfo
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.utils.DecimalFormatter
import app.aaps.core.ui.CoreUiStrings
import kotlin.math.roundToInt

/**
 * Text for a [CobInfo] on screen.
 *
 * These build user visible text out of this module's strings, so they belong here. They used to sit
 * in `:core:objects`, which made a domain module depend on this one only to name a string.
 */
fun CobInfo.generateCOBString(decimalFormatter: DecimalFormatter): String {
    var cobStringResult = "--g"
    displayCob?.let { displayCob ->
        cobStringResult = decimalFormatter.to0Decimal(displayCob)
        if (futureCarbs > 0)
            cobStringResult += "(${decimalFormatter.to0Decimal(futureCarbs)})"
        cobStringResult += "g"
    }
    return cobStringResult
}

/** "16 g", or "16 g (50 g)" with carbs entered for a later time; null when COB is not known. */
fun CobInfo.displayText(rh: TextResolver): String? =
    displayCob?.let { displayCob ->
        val cob = rh.gs(InterfacesStrings.format_carbs, displayCob.toInt())
        val later = futureCarbs.roundToInt()
        if (later > 0) rh.gs(CoreUiStrings.cob_with_future_carbs, cob, rh.gs(InterfacesStrings.format_carbs, later)) else cob
    }
