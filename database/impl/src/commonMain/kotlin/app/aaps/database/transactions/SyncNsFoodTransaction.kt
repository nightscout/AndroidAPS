package app.aaps.database.transactions

import app.aaps.database.entities.Food

/**
 * Sync the Foods from NS
 *
 * A food with an unknown Nightscout id can be the echo of a food that this phone uploaded: Nightscout sends the echo
 * when it stores the food, and that can come before the upload stores the new id here. So a stored valid food that has
 * no Nightscout id yet and has the same content takes the id, and no second food is added.
 */
class SyncNsFoodTransaction(private val foods: List<Food>) : Transaction<SyncNsFoodTransaction.TransactionResult>() {

    override suspend fun run(): TransactionResult {
        val result = TransactionResult()

        for (food in foods) {
            val current: Food? =
                food.interfaceIDs.nightscoutId?.let {
                    database.foodDao.findByNSId(it)
                }

            if (current != null) {
                // nsId exists, update if different
                if (!current.contentEqualsTo(food)) {
                    if (food.isValid && current.isValid) result.updated.add(current)
                    else if (!food.isValid && current.isValid) result.invalidated.add(current)
                    current.copyFrom(food)
                    database.foodDao.updateExistingEntry(current)
                }
                continue
            }
            // not known nsId: the echo of an upload that has no id here yet, or a new food
            val uploaded = food.interfaceIDs.nightscoutId?.let { findUploadedWithoutId(food) }
            if (uploaded != null) {
                uploaded.interfaceIDs.nightscoutId = food.interfaceIDs.nightscoutId
                database.foodDao.updateExistingEntry(uploaded)
                result.updatedNsId.add(uploaded)
            } else {
                database.foodDao.insertNewEntry(food)
                result.inserted.add(food)
            }
        }
        return result

    }

    private suspend fun findUploadedWithoutId(food: Food): Food? =
        database.foodDao.getFoodData().firstOrNull { it.interfaceIDs.nightscoutId == null && it.contentEqualsTo(food) }

    class TransactionResult {

        val updated = mutableListOf<Food>()
        val inserted = mutableListOf<Food>()
        val invalidated = mutableListOf<Food>()
        val updatedNsId = mutableListOf<Food>()
    }
}