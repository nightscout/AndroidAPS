package app.aaps.plugins.sync.nsclientV3.extensions

import app.aaps.core.data.model.FD
import app.aaps.core.data.model.IDs
import app.aaps.core.nssdk.localmodel.food.NSFood
import app.aaps.core.nssdk.mapper.convertToRemoteAndBack
import app.aaps.plugins.sync.extensions.contentEqualsTo
import com.ionspin.kotlin.bignum.decimal.BigDecimal
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

internal class FoodExtensionKtTest {

    @Test
    fun toFood() {
        val food = FD(
            isValid = true,
            name = "name",
            category = "category",
            subCategory = "subcategory",
            portion = 2.0,
            carbs = BigDecimal.parseString("20.3"),
            sugars = BigDecimal.parseString("5.2"),
            fat = BigDecimal.parseString("21.4"),
            protein = BigDecimal.parseString("22.5"),
            energy = 23,
            unit = "g",
            gi = 25,
            ids = IDs(
                nightscoutId = "nightscoutId"
            )
        )

        val food2 = (food.toNSFood().convertToRemoteAndBack() as NSFood).toFood()
        assertThat(food.contentEqualsTo(food2)).isTrue()
        assertThat(food.ids.contentEqualsTo(food2.ids)).isTrue()
    }

    /** The Nightscout food editor, and a change from AAPS, write "" for no category. */
    @Test
    fun anEmptyCategoryIsNoCategory() {
        val food = NSFood(
            date = 0L,
            identifier = "f1",
            isValid = true,
            name = "AAA",
            category = "",
            subCategory = " ",
            portion = 10.0,
            carbs = BigDecimal.fromInt(5),
            unit = "g"
        ).toFood()

        assertThat(food.category).isNull()
        assertThat(food.subCategory).isNull()
    }
}
