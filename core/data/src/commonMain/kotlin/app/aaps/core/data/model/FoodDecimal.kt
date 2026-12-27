package app.aaps.core.data.model

import com.ionspin.kotlin.bignum.decimal.BigDecimal

fun String.toFoodDecimalOrNull(): BigDecimal? {
    val text = trim()
    if (!FOOD_DECIMAL_PATTERN.matches(text)) return null
    return BigDecimal.parseString(text)
}

fun BigDecimal?.numericallyEquals(other: BigDecimal?): Boolean =
    when {
        this == null -> other == null
        other == null -> false
        else -> compareTo(other) == 0
    }

private val FOOD_DECIMAL_PATTERN = Regex("""[+-]?(?:\d+(?:\.\d*)?|\.\d+)(?:[eE][+-]?\d+)?""")
