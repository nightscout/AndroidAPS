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
        brand = brand,
        category = category?.ifBlank { null },
        subCategory = subCategory?.ifBlank { null },
        portion = portion,
        carbs = carbs,
        sugars = sugars,
        fat = fat,
        protein = protein,
        energy = energy,
        energyKcal = energyKcal,
        barcode = barcode,
        unit = unit,
        gi = gi,
        ids = IDs(nightscoutId = identifier)
    )

fun FD.toNSFood(): NSFood =
    NSFood(
        date = Clock.System.now().toEpochMilliseconds(),
        isValid = isValid,
        name = name,
        brand = brand,
        category = category,
        subCategory = subCategory,
        portion = portion,
        carbs = carbs,
        sugars = sugars,
        fat = fat,
        protein = protein,
        energy = energy,
        energyKcal = energyKcal,
        barcode = barcode,
        unit = unit,
        gi = gi,
        identifier = ids.nightscoutId,
    )
