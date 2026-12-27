package app.aaps.plugins.sync.xdrip.extensions

import app.aaps.core.data.model.FD
import app.aaps.core.data.model.IDs
import app.aaps.shared.tests.TestBase
import com.ionspin.kotlin.bignum.decimal.BigDecimal
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** Covers the xdrip [FD] toJson: field mapping and the add-only nightscout id. */
class FoodExtensionTest : TestBase() {

    private fun food(ids: IDs = IDs()) = FD(
        name = "Apple", portion = 100.0, carbs = BigDecimal.parseString("10.6"), category = "Fruit",
        fat = BigDecimal.parseString("1.2"), protein = BigDecimal.parseString("2.5"), energy = 200, gi = 30, ids = ids
    )

    @Test
    fun mapsAllFields() {
        val json = food().toJson(isAdd = true)
        assertThat(json.getString("type")).isEqualTo("food")
        assertThat(json.getString("name")).isEqualTo("Apple")
        assertThat(json.toString()).contains("\"carbs\":10.6")
        assertThat(json.getDouble("portion")).isEqualTo(100.0)
        assertThat(json.getString("category")).isEqualTo("Fruit")
        assertThat(json.toString()).contains("\"fat\":1.2")
        assertThat(json.getString("unit")).isEqualTo("g")
    }

    @Test
    fun includesNightscoutIdOnAdd() {
        assertThat(food(IDs(nightscoutId = "N")).toJson(isAdd = true).getString("_id")).isEqualTo("N")
    }

    @Test
    fun omitsNightscoutIdWhenNotAdd() {
        assertThat(food(IDs(nightscoutId = "N")).toJson(isAdd = false).has("_id")).isFalse()
    }
}
