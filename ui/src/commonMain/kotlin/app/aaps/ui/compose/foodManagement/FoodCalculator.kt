package app.aaps.ui.compose.foodManagement

import androidx.compose.runtime.Immutable
import app.aaps.core.data.model.FD
import kotlin.math.floor

@Immutable
data class FoodCalculatorEntry(
    val food: FD,
    val quantityText: String,
    val rawCarbs: Double,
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

    fun calculateCarbs(food: FD, quantityText: String): Double {
        val quantity = quantityText.toDoubleOrNull() ?: return 0.0
        if (quantity < 0.0 || food.portion <= 0.0) return 0.0
        return (quantity * food.carbs / food.portion)
    }

    fun totalCarbs(entries: List<FoodCalculatorEntry>): Int {
        val sum = entries.sumOf { it.rawCarbs }
        if (sum <= 0.0) return 0
        return floor(sum + 0.5).toInt()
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

        fun formatCarbs(value: Double): String {
            val tenths = floor(value * 10.0 + 0.5).toLong()
            val whole = tenths / 10
            val fraction = tenths % 10
            return if (fraction == 0L) whole.toString() else "$whole.$fraction"
        }
    }
}
