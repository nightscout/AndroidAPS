package app.aaps.plugins.sync.nsclientV3.extensions

import app.aaps.core.data.model.FD
import app.aaps.core.data.model.IDs
import app.aaps.core.nssdk.localmodel.food.NSFood
import kotlin.time.Clock

/** An empty category is no category: the Nightscout food editor writes "" for none, and so does a change from AAPS. */
fun NSFood.toFood(): FD =
    FD(
        isValid = isValid,
        name = name,
        category = category?.ifBlank { null },
        subCategory = subCategory?.ifBlank { null },
        portion = portion,
        carbs = carbs,
        fat = fat,
        protein = protein,
        energy = energy,
        unit = unit,
        gi = gi,
        barcode = barcode?.ifBlank { null },
        image = image?.ifBlank { null },
        note = note?.ifBlank { null },
        fiber = fiber,
        sugars = sugars,
        ids = IDs(nightscoutId = identifier)
    )

fun FD.toNSFood(): NSFood =
    NSFood(
        date = Clock.System.now().toEpochMilliseconds(),
        isValid = isValid,
        name = name,
        category = category,
        subCategory = subCategory,
        portion = portion,
        carbs = carbs,
        fat = fat,
        protein = protein,
        energy = energy,
        unit = unit,
        gi = gi,
        barcode = barcode,
        image = image,
        note = note,
        fiber = fiber,
        sugars = sugars,
        identifier = ids.nightscoutId,
    )
