package app.aaps.ui.compose.foodManagement

import app.aaps.core.data.model.FD
import com.ionspin.kotlin.bignum.decimal.BigDecimal
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

internal class FoodCalculatorTest {

    private val calculator = FoodCalculator()

    @Test
    fun `adding foods uses unit defaults and does not add duplicates`() {
        val grams = FD(id = 1, name = "Rice", portion = 100.0, unit = "g", carbs = BigDecimal.parseString("12"))
        val pieces = FD(id = 2, name = "Apple", portion = 2.0, unit = "pcs", carbs = BigDecimal.parseString("12"))

        val firstEntries = calculator.addFood(emptyList(), grams)
        val entriesWithDuplicate = calculator.addFood(firstEntries, grams)
        val entries = calculator.addFood(entriesWithDuplicate, pieces)

        assertThat(firstEntries.single().quantityText).isEqualTo("0")
        assertThat(entriesWithDuplicate).isEqualTo(firstEntries)
        assertThat(entries).hasSize(2)
        assertThat(entries.last().quantityText).isEqualTo("1")
        assertThat(entries.last().rawCarbs.compareTo(BigDecimal.parseString("6"))).isEqualTo(0)
    }

    @Test
    fun `quantity changes update carbs and removal updates total`() {
        val food = FD(id = 1, name = "Rice", portion = 100.0, unit = "g", carbs = BigDecimal.parseString("12"))
        val entry = calculator.addFood(emptyList(), food).single()

        val updatedEntries = calculator.updateQuantity(listOf(entry), food.id, "50")
        val entriesAfterRemoval = calculator.removeFood(updatedEntries, food.id)

        assertThat(updatedEntries.single().quantityText).isEqualTo("50")
        assertThat(updatedEntries.single().rawCarbs.compareTo(BigDecimal.parseString("6"))).isEqualTo(0)
        assertThat(calculator.totalCarbs(updatedEntries)).isEqualTo(6)
        assertThat(entriesAfterRemoval).isEmpty()
        assertThat(calculator.totalCarbs(entriesAfterRemoval)).isEqualTo(0)
    }

    @Test
    fun `invalid quantities unsupported units and zero portions add no carbs`() {
        val supportedFood = FD(id = 1, name = "Rice", portion = 100.0, unit = "g", carbs = BigDecimal.parseString("12"))
        val zeroPortionFood = FD(id = 3, name = "Bread", portion = 0.0, unit = "g", carbs = BigDecimal.parseString("12"))

        assertThat(calculator.calculateCarbs(supportedFood, "not a number").compareTo(BigDecimal.fromInt(0))).isEqualTo(0)
        assertThat(calculator.calculateCarbs(supportedFood, "-1").compareTo(BigDecimal.fromInt(0))).isEqualTo(0)
        assertThat(calculator.calculateCarbs(zeroPortionFood, "100").compareTo(BigDecimal.fromInt(0))).isEqualTo(0)
    }

    @Test
    fun `total rounds once and notes keep each food amount`() {
        val entries = listOf(
            FoodCalculatorEntry(
                FD(id = 1, name = "One", portion = 1.0, unit = "g", carbs = BigDecimal.parseString("104")),
                quantityText = "1",
                rawCarbs = BigDecimal.parseString("10.4")
            ),
            FoodCalculatorEntry(
                FD(id = 2, name = "Two", portion = 1.0, unit = "g", carbs = BigDecimal.parseString("105")),
                quantityText = "1",
                rawCarbs = BigDecimal.parseString("10.5")
            )
        )

        assertThat(calculator.totalCarbs(entries)).isEqualTo(21)
        assertThat(calculator.wizardNotes(entries)).isEqualTo("One: 10.4 g\nTwo: 10.5 g")
        assertThat(FoodCalculator.formatCarbs(BigDecimal.parseString("10.0"))).isEqualTo("10")
        assertThat(FoodCalculator.formatCarbs(BigDecimal.parseString("10.55"))).isEqualTo("10.6")
    }

    @Test
    fun `decimal amounts keep exact precision through calculation`() {
        val food = FD(id = 1, name = "Pear", portion = 1.0, unit = "g", carbs = BigDecimal.parseString("0.3"))
        val result = calculator.calculateCarbs(food, "1")

        assertThat(result.toStringExpanded()).isEqualTo("0.3")
    }
}
