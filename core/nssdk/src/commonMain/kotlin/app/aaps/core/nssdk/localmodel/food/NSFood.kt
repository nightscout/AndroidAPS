package app.aaps.core.nssdk.localmodel.food

import app.aaps.core.nssdk.localmodel.entry.NsUnits
import app.aaps.core.nssdk.remotemodel.FoodDecimalSerializer
import com.ionspin.kotlin.bignum.decimal.BigDecimal
import kotlinx.serialization.Serializable

@Serializable
data class NSFood(
    val date: Long,
    val device: String? = null,
    val identifier: String?,
    val units: NsUnits? = null,
    val srvModified: Long? = null,
    val srvCreated: Long? = null,
    val subject: String? = null,
    var isReadOnly: Boolean = false,
    val isValid: Boolean,
    var app: String? = null,
    var name: String,
    var brand: String? = null,
    var category: String? = null,
    var subCategory: String? = null,
    // Example:
    // name="juice" portion=250 units="ml" carbs=12
    // means 250ml of juice has 12g of carbs

    var portion: Double, // common portion in "units"
    @Serializable(with = FoodDecimalSerializer::class)
    var carbs: BigDecimal, // in grams
    @Serializable(with = FoodDecimalSerializer::class)
    var sugars: BigDecimal? = null, // in grams
    @Serializable(with = FoodDecimalSerializer::class)
    var fat: BigDecimal? = null, // in grams
    @Serializable(with = FoodDecimalSerializer::class)
    var protein: BigDecimal? = null, // in grams
    var energy: Int? = null, // in kJ
    var energyKcal: Int? = null, // in kcal
    var barcode: String? = null,
    var unit: String = "g",
    var gi: Int? = null // not used yet
)
