package app.aaps.pump.omnipod.omnipod5.history

import app.aaps.pump.omnipod.common.definition.OmnipodCommandType
import app.aaps.pump.omnipod.common.history.data.BasalValuesRecord
import app.aaps.pump.omnipod.common.history.data.BolusRecord
import app.aaps.pump.omnipod.common.history.data.HistoryRecord
import app.aaps.pump.omnipod.common.history.data.InitialResult
import app.aaps.pump.omnipod.common.history.data.ResolvedResult
import app.aaps.pump.omnipod.common.history.data.TempBasalRecord
import app.aaps.pump.omnipod.omnipod5.history.database.HistoryRecordDao
import app.aaps.pump.omnipod.omnipod5.history.database.HistoryRecordEntity
import app.aaps.pump.omnipod.omnipod5.util.nowMillis
import dev.zacsweers.metro.Inject

@Inject
class O5History(
    private val dao: HistoryRecordDao,
    private val mapper: HistoryMapper
) {

    suspend fun recordSuccess(
        commandType: OmnipodCommandType,
        date: Long = nowMillis(),
        bolusRecord: BolusRecord? = null,
        tempBasalRecord: TempBasalRecord? = null,
        basalProfileRecord: BasalValuesRecord? = null,
        totalAmountDelivered: Double? = null,
        initialResult: InitialResult = InitialResult.SENT,
        resolvedResult: ResolvedResult? = ResolvedResult.SUCCESS,
        resolvedAt: Long? = nowMillis()
    ) {
        createRecord(
            commandType = commandType,
            date = date,
            bolusRecord = bolusRecord,
            tempBasalRecord = tempBasalRecord,
            basalProfileRecord = basalProfileRecord,
            totalAmountDelivered = totalAmountDelivered,
            initialResult = initialResult,
            resolvedResult = resolvedResult,
            resolvedAt = resolvedAt
        )
    }

    suspend fun recordFailure(commandType: OmnipodCommandType, date: Long = nowMillis()) {
        createRecord(
            commandType = commandType,
            date = date,
            initialResult = InitialResult.FAILURE_SENDING,
            resolvedResult = ResolvedResult.FAILURE,
            resolvedAt = nowMillis()
        )
    }

    suspend fun createRecord(
        commandType: OmnipodCommandType,
        date: Long = nowMillis(),
        initialResult: InitialResult = InitialResult.SENT,
        bolusRecord: BolusRecord? = null,
        tempBasalRecord: TempBasalRecord? = null,
        basalProfileRecord: BasalValuesRecord? = null,
        totalAmountDelivered: Double? = null,
        resolvedResult: ResolvedResult? = null,
        resolvedAt: Long? = null
    ): Long = dao.save(
        HistoryRecordEntity(
            createdAt = nowMillis(),
            date = date,
            commandType = commandType,
            initialResult = initialResult,
            tempBasalRecord = tempBasalRecord,
            bolusRecord = bolusRecord,
            basalProfileRecord = basalProfileRecord,
            totalAmountDelivered = totalAmountDelivered,
            resolvedResult = resolvedResult,
            resolvedAt = resolvedAt
        )
    )

    suspend fun markSuccess(id: Long) {
        dao.markResolved(id, ResolvedResult.SUCCESS, nowMillis())
    }

    suspend fun markFailure(id: Long) {
        dao.markResolved(id, ResolvedResult.FAILURE, nowMillis())
    }

    suspend fun markSent(id: Long) {
        dao.setInitialResult(id, InitialResult.SENT)
    }

    suspend fun markSendingFailure(id: Long) {
        dao.setInitialResult(id, InitialResult.FAILURE_SENDING)
    }

    suspend fun setTotalAmountDelivered(id: Long, amount: Double?) {
        dao.setTotalAmountDelivered(id, amount)
    }

    suspend fun getRecordsAfter(time: Long): List<HistoryRecord> =
        dao.allSince(time).map(mapper::toDomain)
}
