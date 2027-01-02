package app.aaps.core.nssdk.mapper

import app.aaps.core.nssdk.localmodel.food.NSFood
import app.aaps.core.nssdk.nsSdkJson
import app.aaps.core.nssdk.remotemodel.RemoteFood
import app.aaps.core.nssdk.remotemodel.nsDecimal
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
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
                category = category,
                subCategory = subcategory,
                portion = portion,
                carbs = carbs,
                fat = fat,
                protein = protein,
                energy = energy,
                gi = gi,
                fiber = fiber,
                sugars = sugars,
                barcode = barcode,
                note = note,
                image = image
            )

        else   -> return null
    }
}

/**
 * The fields of a food change: only the values a user edits. Nightscout refuses a change of `date`, `app` and
 * its other fixed fields, see `NightscoutApi.updateFood`. A value that was removed is sent as null, because a
 * missing field keeps the old value. No category is "", as the Nightscout food editor writes it.
 */
internal fun NSFood.toFoodChanges(): JsonObject = buildJsonObject {
    put("name", name)
    put("category", category.orEmpty())
    put("subcategory", subCategory.orEmpty())
    put("unit", unit)
    put("portion", portion)
    // Same form as a new food: a whole value stays a whole number, so older AAPS versions can read it.
    put("carbs", nsDecimal(carbs))
    put("fat", fat?.let { nsDecimal(it) } ?: JsonNull)
    put("protein", protein?.let { nsDecimal(it) } ?: JsonNull)
    put("energy", energy?.let { nsDecimal(it) } ?: JsonNull)
    put("gi", gi)
    put("fiber", fiber?.let { nsDecimal(it) } ?: JsonNull)
    put("sugars", sugars?.let { nsDecimal(it) } ?: JsonNull)
    put("barcode", barcode)
    put("note", note)
    put("image", image)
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
        category = category,
        subcategory = subCategory,
        portion = portion,
        carbs = carbs,
        fat = fat,
        protein = protein,
        energy = energy,
        gi = gi,
        fiber = fiber,
        sugars = sugars,
        barcode = barcode,
        note = note,
        image = image
    )