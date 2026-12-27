package app.aaps.core.nssdk.mapper

import app.aaps.core.nssdk.localmodel.food.NSFood
import app.aaps.core.nssdk.nsSdkJson
import app.aaps.core.nssdk.remotemodel.RemoteFood
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonUnquotedLiteral
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Convert to [RemoteFood] and back to [NSFood]
 * testing purpose only
 *
 * @return treatment after double conversion
 */
fun NSFood.convertToRemoteAndBack(): NSFood? =
    toRemoteFood().toNSFood()

fun String.toNSFood(): NSFood? =
    nsSdkJson.decodeFromString(RemoteFood.serializer(), this).toNSFood()

internal fun RemoteFood.toNSFood(): NSFood? {
    when (type) {
        "food" ->
            return NSFood(
                date = date ?: 0L,
                device = device,
                identifier = identifier,
                unit = unit ?: "g",
                srvModified = srvModified,
                srvCreated = srvCreated,
                subject = subject,
                isReadOnly = isReadOnly == true,
                isValid = isValid != false,
                name = name,
                brand = brand,
                category = category,
                subCategory = subcategory,
                portion = portion,
                carbs = carbs,
                sugars = sugars,
                fat = fat,
                protein = protein,
                energy = energy,
                energyKcal = energyKcal,
                barcode = barcode,
                gi = gi
            )

        else   -> return null
    }
}

/**
 * The fields of a food change: only the values a user edits. Nightscout refuses a change of `date`, `app` and
 * its other fixed fields, see `NightscoutApi.updateFood`. A value that was removed is sent as null, because a
 * missing field keeps the old value. No category is "", as the Nightscout food editor writes it.
 */
@OptIn(ExperimentalSerializationApi::class)
internal fun NSFood.toFoodChanges(): JsonObject = buildJsonObject {
    put("name", name)
    put("brand", brand)
    put("category", category.orEmpty())
    put("subcategory", subCategory.orEmpty())
    put("unit", unit)
    put("portion", portion)
    put("carbs", JsonUnquotedLiteral(carbs.toStringExpanded()))
    put("sugars", sugars?.let { JsonUnquotedLiteral(it.toStringExpanded()) } ?: JsonNull)
    put("fat", fat?.let { JsonUnquotedLiteral(it.toStringExpanded()) } ?: JsonNull)
    put("protein", protein?.let { JsonUnquotedLiteral(it.toStringExpanded()) } ?: JsonNull)
    put("energy", energy)
    put("energyKcal", energyKcal)
    put("barcode", barcode)
    put("gi", gi)
}

internal fun NSFood.toRemoteFood(): RemoteFood =
    RemoteFood(
        type = "food",
        date = date,
        device = device,
        identifier = identifier,
        unit = unit,
        srvModified = srvModified,
        srvCreated = srvCreated,
        subject = subject,
        isReadOnly = isReadOnly,
        isValid = isValid,
        name = name,
        brand = brand,
        category = category,
        subcategory = subCategory,
        portion = portion,
        carbs = carbs,
        sugars = sugars,
        fat = fat,
        protein = protein,
        energy = energy,
        energyKcal = energyKcal,
        barcode = barcode,
        gi = gi
    )