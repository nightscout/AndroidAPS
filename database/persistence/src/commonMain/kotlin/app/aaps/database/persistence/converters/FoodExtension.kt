package app.aaps.database.persistence.converters

import app.aaps.core.data.model.FD
import app.aaps.database.entities.Food

fun Food.fromDb(): FD =
    FD(
        id = this.id,
        version = this.version,
        dateCreated = this.dateCreated,
        isValid = this.isValid,
        referenceId = this.referenceId,
        name = this.name,
        brand = this.brand,
        category = this.category,
        subCategory = this.subCategory,
        portion = this.portion,
        carbs = this.carbs,
        sugars = this.sugars,
        fat = this.fat,
        protein = this.protein,
        energy = this.energy,
        energyKcal = this.energyKcal,
        barcode = this.barcode,
        unit = this.unit,
        gi = this.gi,
        ids = this.interfaceIDs.fromDb()
    )

fun FD.toDb(): Food =
    Food(
        id = this.id,
        version = this.version,
        dateCreated = this.dateCreated,
        isValid = this.isValid,
        referenceId = this.referenceId,
        name = this.name,
        brand = this.brand,
        category = this.category,
        subCategory = this.subCategory,
        portion = this.portion,
        carbs = this.carbs,
        sugars = this.sugars,
        fat = this.fat,
        protein = this.protein,
        energy = this.energy,
        energyKcal = this.energyKcal,
        barcode = this.barcode,
        unit = this.unit,
        gi = this.gi,
        interfaceIDs_backing = this.ids.toDb()
    )
