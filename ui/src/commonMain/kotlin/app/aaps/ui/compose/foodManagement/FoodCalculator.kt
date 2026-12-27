package app.aaps.ui.compose.foodManagement

import androidx.compose.runtime.Immutable
import app.aaps.core.data.model.FD
import app.aaps.core.data.model.toFoodDecimalOrNull
import com.ionspin.kotlin.bignum.decimal.BigDecimal
import com.ionspin.kotlin.bignum.decimal.RoundingMode

@Immutable
data class FoodCalculatorEntry(
    val food: FD,
    val quantityText: String,
    val rawCarbs: BigDecimal,
)

class FoodCalculator {

    fun addFood(entries: List<FoodCalculatorEntry>, food: FD): List<FoodCalculatorEntry> =
        if (entries.any { it.food.id == food.id }) entries else entries + newEntry(food)

    fun updateQuantity(
        entries: List<FoodCalculatorEntry>,
        foodId: Long,
        quantity: String,
    ): List<FoodCalculatorEntry> =
        entries.map { entry ->
            if (entry.food.id == foodId) {
                entry.copy(
                    quantityText = quantity,
                    rawCarbs = calculateCarbs(entry.food, quantity)
                )
            } else {
                entry
            }
        }

    fun removeFood(entries: List<FoodCalculatorEntry>, foodId: Long): List<FoodCalculatorEntry> =
        entries.filterNot { it.food.id == foodId }

    fun calculateCarbs(food: FD, quantityText: String): BigDecimal {
        val quantity = quantityText.toFoodDecimalOrNull() ?: return BigDecimal.fromInt(0)
        val unit = food.unit.trim().lowercase()
        if (unit != "g" && unit != "pcs" || quantity.compareTo(BigDecimal.fromInt(0)) < 0 || food.portion <= 0.0) {
            return BigDecimal.fromInt(0)
        }
        val portion = food.portion.toString().toFoodDecimalOrNull() ?: return BigDecimal.fromInt(0)
        return (quantity * food.carbs).divide(portion)
    }

    fun totalCarbs(entries: List<FoodCalculatorEntry>): Int {
        val sum = entries.fold(BigDecimal.fromInt(0)) { total, entry -> total + entry.rawCarbs }
        if (sum.compareTo(BigDecimal.fromInt(0)) <= 0) return 0
        return sum.roundToDigitPositionAfterDecimalPoint(0, RoundingMode.ROUND_HALF_CEILING).toStringExpanded().toInt()
    }

    fun wizardNotes(entries: List<FoodCalculatorEntry>): String =
        entries.joinToString("\n") { entry ->
            "${entry.food.name}: ${formatCarbs(entry.rawCarbs)} g"
        }

    private fun newEntry(food: FD): FoodCalculatorEntry {
        val quantityText = if (food.unit.trim().lowercase() == "pcs") "1" else "0"
        return FoodCalculatorEntry(
            food = food,
            quantityText = quantityText,
            rawCarbs = calculateCarbs(food, quantityText)
        )
    }

    companion object {

        fun formatCarbs(value: BigDecimal): String =
            value.roundToDigitPositionAfterDecimalPoint(1, RoundingMode.ROUND_HALF_CEILING).toStringExpanded().removeSuffix(".0")
    }
}
