package app.aaps.pump.omnipod.dash.history

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.pump.omnipod.common.bledriver.pod.definition.PodConstants.Companion.POD_PULSE_BOLUS_UNITS
import app.aaps.pump.omnipod.common.bledriver.pod.state.CommandConfirmationDenied
import app.aaps.pump.omnipod.common.bledriver.pod.state.CommandConfirmationSuccess
import app.aaps.pump.omnipod.common.bledriver.pod.state.CommandSendingFailure
import app.aaps.pump.omnipod.common.bledriver.pod.state.CommandSendingNotConfirmed
import app.aaps.pump.omnipod.common.bledriver.pod.state.NoActiveCommand
import app.aaps.pump.omnipod.common.bledriver.pod.state.OmnipodDashPodStateManager
import app.aaps.pump.omnipod.common.definition.OmnipodCommandType
import app.aaps.pump.omnipod.common.definition.OmnipodCommandType.SET_BOLUS
import app.aaps.pump.omnipod.common.definition.OmnipodCommandType.SET_TEMPORARY_BASAL
import app.aaps.pump.omnipod.common.history.data.BasalValuesRecord
import app.aaps.pump.omnipod.common.history.data.BolusRecord
import app.aaps.pump.omnipod.common.history.data.HistoryRecord
import app.aaps.pump.omnipod.common.history.data.InitialResult
import app.aaps.pump.omnipod.common.history.data.ResolvedResult
import app.aaps.pump.omnipod.common.history.data.TempBasalRecord
import app.aaps.pump.omnipod.dash.history.database.DashBolusRecord
import app.aaps.pump.omnipod.dash.history.database.HistoryRecordDao
import app.aaps.pump.omnipod.dash.history.database.HistoryRecordEntity
import app.aaps.pump.omnipod.dash.history.mapper.HistoryMapper
import dev.zacsweers.metro.Inject
import kotlin.time.Clock

@Inject
class DashHistory(
    private val dao: HistoryRecordDao,
    private val historyMapper: HistoryMapper,
    private val logger: AAPSLogger
) {

    private fun currentTimeMillis(): Long = Clock.System.now().toEpochMilliseconds()

    private suspend fun markSuccess(id: Long) = dao.markResolved(
        id,
        ResolvedResult.SUCCESS,
        currentTimeMillis()
    )

    private suspend fun markFailure(id: Long) = dao.markResolved(
        id,
        ResolvedResult.FAILURE,
        currentTimeMillis()
    )

    suspend fun getById(id: Long): HistoryRecord {
        val entry = dao.byId(id)
            ?: throw IllegalArgumentException("history entry [$id] not found")
        return historyMapper.entityToDomain(entry)
    }

    suspend fun createRecord(
        commandType: OmnipodCommandType,
        date: Long = currentTimeMillis(),
        initialResult: InitialResult = InitialResult.NOT_SENT,
        tempBasalRecord: TempBasalRecord? = null,
        bolusRecord: BolusRecord? = null,
        basalProfileRecord: BasalValuesRecord? = null,
        totalAmountDeliveredRecord: Double? = null,
        resolveResult: ResolvedResult? = null,
        resolvedAt: Long? = null
    ): Long {
        var id: Long = 0
        if (dao.first() == null) {
            id = currentTimeMillis()
        }
        when {
            commandType == SET_BOLUS && bolusRecord == null               ->
                throw IllegalArgumentException("bolusRecord missing on SET_BOLUS")

            commandType == SET_TEMPORARY_BASAL && tempBasalRecord == null ->
                throw IllegalArgumentException("tempBasalRecord missing on SET_TEMPORARY_BASAL")
        }
        return dao.save(
            HistoryRecordEntity(
                id = id,
                date = date,
                createdAt = currentTimeMillis(),
                commandType = commandType,
                tempBasalRecord = tempBasalRecord,
                bolusRecord = bolusRecord?.let(DashBolusRecord::fromDomain),
                basalProfileRecord = basalProfileRecord,
                totalAmountDelivered = totalAmountDeliveredRecord,
                initialResult = initialResult,
                resolvedResult = resolveResult,
                resolvedAt = resolvedAt
            )
        )
    }

    suspend fun getRecords(): List<HistoryRecord> =
        dao.all().map(historyMapper::entityToDomain)

    suspend fun getRecordsAfter(time: Long): List<HistoryRecord> =
        dao.allSince(time).map(historyMapper::entityToDomain)

    suspend fun updateFromState(podState: OmnipodDashPodStateManager) {
        val historyId = podState.activeCommand?.historyId
        if (historyId == null) {
            logger.error(LTag.PUMP, "HistoryId not found to for updating from state")
            return
        }
        // Both are read before the first write, as before.
        val totalAmountDelivered = podState.pulsesDelivered?.times(POD_PULSE_BOLUS_UNITS)
        val confirmation = podState.getCommandConfirmationFromState()

        dao.setTotalAmountDelivered(historyId, totalAmountDelivered)
        when (confirmation) {
            CommandSendingFailure      ->
                dao.setInitialResult(historyId, InitialResult.FAILURE_SENDING)

            CommandSendingNotConfirmed ->
                dao.setInitialResult(historyId, InitialResult.SENT)

            CommandConfirmationDenied  ->
                markFailure(historyId)

            CommandConfirmationSuccess -> {
                dao.setInitialResult(historyId, InitialResult.SENT)
                markSuccess(historyId)
            }

            NoActiveCommand            -> Unit
        }
    }
}
