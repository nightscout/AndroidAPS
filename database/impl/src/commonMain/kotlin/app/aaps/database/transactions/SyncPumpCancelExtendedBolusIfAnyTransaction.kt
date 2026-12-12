package app.aaps.database.transactions

import app.aaps.database.entities.ExtendedBolus
import app.aaps.database.entities.embedments.InterfaceIDs
import app.aaps.database.entities.interfaces.end

/**
 * Ends the running extended bolus. [endPumpId] is the id of the pump's stop record, or null when AAPS ends it at a
 * pump change: the pump did not stop it, so the entry keeps no end id, and a start record of the same pump can put back
 * its length and insulin.
 */
class SyncPumpCancelExtendedBolusIfAnyTransaction(
    private val timestamp: Long, private val endPumpId: Long?, private val pumpType: InterfaceIDs.PumpType, private val pumpSerial: String
) : Transaction<SyncPumpCancelExtendedBolusIfAnyTransaction.TransactionResult>() {

    override suspend fun run(): TransactionResult {
        val result = TransactionResult()
        val existing = endPumpId?.let { database.extendedBolusDao.findByPumpEndIds(it, pumpType, pumpSerial) }
        if (existing != null) // assume EB has been cut already
            return result
        val running = database.extendedBolusDao.getExtendedBolusActiveAt(timestamp)
        if (running != null && running.interfaceIDs.endId == null) { // do not allow overwrite if cut by end event
            val pctRun = (timestamp - running.timestamp) / running.duration.toDouble()
            running.amount *= pctRun
            running.end = timestamp
            running.interfaceIDs.endId = endPumpId
            database.extendedBolusDao.updateExistingEntry(running)
            result.updated.add(running)
        }
        return result
    }

    class TransactionResult {

        val updated = mutableListOf<ExtendedBolus>()
    }
}