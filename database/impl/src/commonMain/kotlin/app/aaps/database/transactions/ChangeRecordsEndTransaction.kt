package app.aaps.database.transactions

import app.aaps.database.entities.ProfileSwitch
import app.aaps.database.entities.RunningMode
import app.aaps.database.entities.TemporaryTarget
import app.aaps.database.entities.TherapyEvent
import app.aaps.database.entities.interfaces.DBEntryWithTimeAndDuration
import app.aaps.database.entities.interfaces.TraceableDBEntry
import app.aaps.database.entities.interfaces.end

/**
 * Moves the end of a running scene's records to [newEnd], earlier or later, in one transaction, so its temp target,
 * profile switch, running mode and therapy event end together. Only the end moves and no record is added: for the
 * profile switch the pump is not set again.
 *
 * A record is left alone when it is missing, not valid, a historic copy, without an end, already over at [now], or
 * starting at or after [newEnd].
 */
class ChangeRecordsEndTransaction(
    private val temporaryTargetId: Long?,
    private val profileSwitchId: Long?,
    private val runningModeId: Long?,
    private val therapyEventId: Long?,
    private val newEnd: Long,
    private val now: Long
) : Transaction<ChangeRecordsEndTransaction.TransactionResult>() {

    override suspend fun run(): TransactionResult {
        val result = TransactionResult()
        temporaryTargetId?.let { database.temporaryTargetDao.findById(it) }?.takeIf { it.endCanMove() }?.let {
            it.end = newEnd
            database.temporaryTargetDao.updateExistingEntry(it)
            result.temporaryTargets.add(it)
        }
        profileSwitchId?.let { database.profileSwitchDao.findById(it) }?.takeIf { it.endCanMove() }?.let {
            it.end = newEnd
            database.profileSwitchDao.updateExistingEntry(it)
            result.profileSwitches.add(it)
        }
        runningModeId?.let { database.runningModeDao.findById(it) }?.takeIf { it.endCanMove() }?.let {
            it.end = newEnd
            database.runningModeDao.updateExistingEntry(it)
            result.runningModes.add(it)
        }
        therapyEventId?.let { database.therapyEventDao.findById(it) }?.takeIf { it.endCanMove() }?.let {
            it.end = newEnd
            database.therapyEventDao.updateExistingEntry(it)
            result.therapyEvents.add(it)
        }
        return result
    }

    // 0 and Long.MAX_VALUE both mean "no end": a scene without an end keeps none
    private fun <T> T.endCanMove(): Boolean where T : TraceableDBEntry, T : DBEntryWithTimeAndDuration =
        isValid && referenceId == null && duration > 0 && duration < Long.MAX_VALUE && timestamp + duration > now && timestamp < newEnd

    class TransactionResult {

        val temporaryTargets = mutableListOf<TemporaryTarget>()
        val profileSwitches = mutableListOf<ProfileSwitch>()
        val runningModes = mutableListOf<RunningMode>()
        val therapyEvents = mutableListOf<TherapyEvent>()
    }
}
