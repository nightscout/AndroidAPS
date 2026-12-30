package app.aaps.database.transactions

import app.aaps.database.entities.TemporaryBasal
import app.aaps.database.entities.embedments.InterfaceIDs
import app.aaps.database.entities.interfaces.end

/**
 * Ends the running temporary basal. [endPumpId] is the id of the pump's stop record, or null when AAPS ends it at a
 * pump change: the pump did not stop it, so the entry keeps no end id, and a start record of the same pump can put back
 * its length.
 */
class SyncPumpCancelTemporaryBasalIfAnyTransaction(
    private val timestamp: Long, private val endPumpId: Long?, private val pumpType: InterfaceIDs.PumpType, private val pumpSerial: String
) : Transaction<SyncPumpCancelTemporaryBasalIfAnyTransaction.TransactionResult>() {

    override suspend fun run(): TransactionResult {
        val result = TransactionResult()
        val existing = endPumpId?.let { database.temporaryBasalDao.findByPumpEndIds(it, pumpType, pumpSerial) }
        if (existing != null) // assume TBR has been cut already
            return result
        val running = database.temporaryBasalDao.getTemporaryBasalActiveAt(timestamp)
        if (running != null && running.interfaceIDs.endId == null) { // do not allow overwrite if cut by end event
            val old = running.copy()
            if (running.timestamp != timestamp) running.end = timestamp // prevent zero duration
            else running.duration = 1
            running.interfaceIDs.endId = endPumpId
            database.temporaryBasalDao.updateExistingEntry(running)
            result.updated.add(Pair(old, running))
        }
        return result
    }

    class TransactionResult {

        val updated = mutableListOf<Pair<TemporaryBasal, TemporaryBasal>>()
    }
}