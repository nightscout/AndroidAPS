package app.aaps.pump.omnipod.common.util

import app.aaps.core.data.format.NumberFormat

/**
 * [value] with [digits] decimals, for the log, as `"%.Nf".format` wrote it. With [signed], a value that is not negative
 * gets a plus sign, as `%+.Nf` gave it.
 */
fun logDecimals(value: Double, digits: Int, signed: Boolean = false): String {
    val text = NumberFormat(minFractionDigits = digits).format(value)
    return if (signed && !text.startsWith('-')) "+$text" else text
}
