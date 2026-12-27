package app.aaps.plugins.sync.xdrip.extensions

import app.aaps.core.data.model.FD
import com.ionspin.kotlin.bignum.decimal.BigDecimal
import org.json.JSONObject

fun FD.toJson(isAdd: Boolean): JSONObject =
    JSONObject()
        .put("type", "food")
        .put("name", name)
        .put("category", category)
        .put("subcategory", subCategory)
        .put("unit", unit)
        .put("portion", portion)
        .put("carbs", carbs.toJsonNumber())
        .put("gi", gi)
        .put("energy", energy)
        .put("protein", protein.toJsonNumber())
        .put("fat", fat.toJsonNumber())
        .put("isValid", isValid)
        .also { if (isAdd && ids.nightscoutId != null) it.put("_id", ids.nightscoutId) }

private fun BigDecimal?.toJsonNumber(): Number? =
    this?.let { value ->
        object : Number() {
            private val doubleValue = value.toStringExpanded().toDouble()

            override fun toByte(): Byte = doubleValue.toInt().toByte()
            override fun toDouble(): Double = doubleValue
            override fun toFloat(): Float = doubleValue.toFloat()
            override fun toInt(): Int = doubleValue.toInt()
            override fun toLong(): Long = doubleValue.toLong()
            override fun toShort(): Short = doubleValue.toInt().toShort()
            override fun toString(): String = value.toStringExpanded()
        }
    }

