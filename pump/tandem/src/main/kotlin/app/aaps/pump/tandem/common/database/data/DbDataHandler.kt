package app.aaps.pump.tandem.common.database.data

import app.aaps.core.interfaces.di.ApplicationScope
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.common.defs.PumpHistoryEntryGroup
import app.aaps.pump.common.driver.history.PumpHistoryPeriod
import app.aaps.pump.tandem.common.comm.qe.QualifyingEventHandler
import app.aaps.pump.tandem.common.data.defs.QualifyingEventsRange
import app.aaps.pump.tandem.common.database.TandemPumpDatabase
import app.aaps.pump.tandem.common.database.cleanup.PumpDbCleanup
import app.aaps.pump.tandem.common.database.data.defs.DatabaseQueryParameters
import app.aaps.pump.tandem.common.database.data.dto.TandemHistoryRecordDto
import app.aaps.pump.tandem.common.database.data.entity.TandemHistoryRecordEntity
import app.aaps.pump.tandem.common.database.data.entity.TandemQualifyingEventEntity
import app.aaps.pump.tandem.common.database.data.entity.TandemSiteChangeEntity
import app.aaps.pump.tandem.common.driver.TandemPumpStatus
import app.aaps.pump.tandem.common.keys.TandemStringPreferenceKey
import com.jwoglom.pumpx2.pump.messages.response.historyLog.HistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.UnknownHistoryLog
import dev.zacsweers.metro.AppScope
import java.util.GregorianCalendar
import java.util.stream.Collectors
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

@SingleIn(AppScope::class)
@Inject
class DbDataHandler(
    val tandemHistoryConverter: TandemHistoryConverter,
    var tandemPumpDatabase: TandemPumpDatabase,
    val rxBus: RxBus,
    val aapsLogger: AAPSLogger,
    val pumpStatus: TandemPumpStatus,
    @ApplicationScope private val appScope: CoroutineScope,
    val preferences: Preferences,
    val qualifyingEventHandler: QualifyingEventHandler

) {

    companion object {
        val TAG = LTag.PUMPCOMM

        const val TEMP_RATE_ACTIVATED_TYPE_ID = 2
        const val PUMPING_SUSPENDED_TYPE_ID = 11
        const val PUMPING_RESUMED_TYPE_ID = 12
    }

    /** Runs [work] without waiting for it. An error is logged and does not reach the caller. */
    private fun inBackground(failMessage: String, work: suspend () -> Unit) {
        appScope.launch {
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                aapsLogger.error(TAG, "$failMessage: ${e.message}", e)
            }
        }
    }


    /** Deletes the old records, one time in each app start. The driver start calls it, so only a Tandem user has this file. */
    fun deleteOldRecords() = inBackground("Tandem Database Cleanup failed") { PumpDbCleanup.runOnce(tandemPumpDatabase) }


    fun addHistoryLogs(listOfHistoryEntries: MutableCollection<HistoryLog>, debugHistoryDownload: Boolean = false) {

        val logPrefix =  if (debugHistoryDownload) "HST: " else ""

        aapsLogger.debug(TAG, "${logPrefix}Received entries: ${listOfHistoryEntries.size}")

        val entities = listOfHistoryEntries.stream()
            .map { item -> tandemHistoryConverter.getTandemHistoryRecordEntity(item) }
            .collect(Collectors.toList())

        aapsLogger.debug(TAG, "${logPrefix}Mapped entities: ${entities.size}")

        inBackground("HST: Failed to insert TandemHistoryRecordEntity") {
            tandemPumpDatabase.historyRecordDao().saveAll(entities)
            aapsLogger.debug(TAG, "HST: Inserted TandemHistoryRecordEntity/HistoryLog: ${entities.size} ")
        }
    }


    fun addQualifyingEventRecords(
        listOfEvents: List<TandemQualifyingEventEntity>
    ) {
        inBackground("Failed to insert QualifyingEvents") {
            tandemPumpDatabase.qualifyingEventsDao().saveAll(listOfEvents)
            aapsLogger.debug(TAG, "Inserted QualifyingEvents: ${listOfEvents.size} ")
        }
    }


    fun addSiteChange(
        tandemSiteChangeEntity: TandemSiteChangeEntity
    ) {
        inBackground("Failed to insert SiteChange") {
            tandemPumpDatabase.siteChangeDao().save(tandemSiteChangeEntity)
            aapsLogger.debug(TAG, "Inserted SiteChange Record")
        }
    }


    fun updateSiteChangeWithStoredTrue(siteChangeRecord: TandemSiteChangeEntity) {
        inBackground("Failed to update SiteChange[id=${siteChangeRecord.id}]") {
            tandemPumpDatabase.siteChangeDao().updateSiteChangeWithStoredInEventTrue(siteChangeRecord.id)
            aapsLogger.debug(TAG, "Updated SiteChange Record [id=${siteChangeRecord.id}]")
        }
    }


    suspend fun getUnassignedSiteChanges() : List<TandemSiteChangeEntity> {
        return tandemPumpDatabase.siteChangeDao()
            .allNotStoredWithSerialBlocking(pumpStatus.serialNumber)
    }

    fun getLatestHistorySequenceIds(limit: Int): Set<Long> = runBlocking {
        tandemPumpDatabase.historyRecordDao()
            .getLatestSequenceIdsBlocking(pumpStatus.serialNumber.toInt(), limit)
            .toSet()
    }

    fun getMaxHistorySequenceId(): Long? = runBlocking {
        tandemPumpDatabase.historyRecordDao()
            .getMaxSequenceIdBlocking(pumpStatus.serialNumber.toInt())
    }

    suspend fun getTbrStartRecord(temporalBasalId: Int): TandemHistoryRecordEntity? {
        val list =  tandemPumpDatabase.historyRecordDao().findHistoryRecordsBySubIdBlocking(
            pumpSerial = pumpStatus.serialNumber.toInt(),
            entitySubId = temporalBasalId,
            typeIds = listOf(TEMP_RATE_ACTIVATED_TYPE_ID))

        // sorted by sequence number: the newest start with this id (an id can come again after it reached its max)
        return list.lastOrNull()
    }

    suspend fun getPreviousSuspendResumeRecord(
        sequenceId: Long
    ): TandemHistoryRecordEntity? {
        return tandemPumpDatabase.historyRecordDao()
            .findPreviousHistoryRecordBlocking(
                pumpSerial = pumpStatus.serialNumber.toInt(),
                sequenceId = sequenceId,
                typeIds = listOf(
                    PUMPING_SUSPENDED_TYPE_ID,
                    PUMPING_RESUMED_TYPE_ID
                )
            )
    }

    fun getCurrentQEItemsBlocking(): List<TandemQualifyingEventEntity> {

        val qeRange = QualifyingEventsRange.valueOf(preferences.get(TandemStringPreferenceKey.QualifyingEventsRangePref))

        aapsLogger.info(TAG, "Get Current QualifyingEvents Items with range: ${qeRange.name}")

        var itemLimit = 0

        var qeItems = if (qeRange==QualifyingEventsRange.LAST_15_ITEMS) {
            itemLimit = 15
            runBlocking { tandemPumpDatabase.qualifyingEventsDao().getLast30ItemsWithSerialBlocking(pumpStatus.serialNumber.toInt()) }
        } else {
            val gcNow = GregorianCalendar()
            when (qeRange) {
                QualifyingEventsRange.LAST_3_HOURS  -> gcNow.add(GregorianCalendar.HOUR_OF_DAY, -3)
                QualifyingEventsRange.LAST_6_HOURS  -> gcNow.add(GregorianCalendar.HOUR_OF_DAY, -6)
                QualifyingEventsRange.LAST_12_HOURS -> gcNow.add(GregorianCalendar.HOUR_OF_DAY, -12)
                QualifyingEventsRange.LAST_24_HOURS -> gcNow.add(GregorianCalendar.HOUR_OF_DAY, -24)
                //QualifyingEventsRange.LAST_15_ITEMS -> { }
            }
            runBlocking { tandemPumpDatabase.qualifyingEventsDao().allSinceWithSerialBlocking(pumpStatus.serialNumber.toInt(), gcNow.timeInMillis) }
        }

        qeItems = qualifyingEventHandler.filterQualifyingEventsAndLimit(qeItems, itemLimit)

        return qeItems
    }


    fun getHistoryRecords(queryParameters: DatabaseQueryParameters): List<TandemHistoryRecordDto> {

        var gc = GregorianCalendar()

        when(queryParameters.historyTime) {
            PumpHistoryPeriod.TODAY         -> {
                gc = GregorianCalendar(gc.get(GregorianCalendar.YEAR),
                                       gc.get(GregorianCalendar.MONTH),
                                       gc.get(GregorianCalendar.DAY_OF_MONTH),
                                       0, 0)
            }
            PumpHistoryPeriod.LAST_HOUR     -> {
                gc.add(GregorianCalendar.HOUR_OF_DAY, -1)
            }
            null,
            PumpHistoryPeriod.LAST_3_HOURS  -> {
                gc.add(GregorianCalendar.HOUR_OF_DAY, -3)
            }
            PumpHistoryPeriod.LAST_6_HOURS  -> {
                gc.add(GregorianCalendar.HOUR_OF_DAY, -6)
            }
            PumpHistoryPeriod.LAST_12_HOURS -> {
                gc.add(GregorianCalendar.HOUR_OF_DAY, -12)
            }
            PumpHistoryPeriod.LAST_24_HOURS -> {
                gc.add(GregorianCalendar.DAY_OF_YEAR, -1)
            }
            PumpHistoryPeriod.LAST_2_DAYS   -> {
                gc.add(GregorianCalendar.DAY_OF_YEAR, -2)
            }
            PumpHistoryPeriod.LAST_4_DAYS   -> {
                gc.add(GregorianCalendar.DAY_OF_YEAR, -4)
            }
            PumpHistoryPeriod.LAST_WEEK     -> {
                gc.add(GregorianCalendar.WEEK_OF_YEAR, -1)
            }
            PumpHistoryPeriod.LAST_MONTH    -> {
                gc.add(GregorianCalendar.MONTH, -1)
            }
            PumpHistoryPeriod.ALL           -> {
                gc.add(GregorianCalendar.DAY_OF_YEAR, -144)
            }
        }

        aapsLogger.error(TAG, "HST: Get History (serial=${pumpStatus.serialNumber.toInt()}, since=${gc.timeInMillis}")

        val entities = runBlocking {
            tandemPumpDatabase.historyRecordDao()
                .allSinceWithSerialBlocking(pumpStatus.serialNumber.toInt(), gc.timeInMillis)
        }

        aapsLogger.error(TAG, "HST: Get Entities: ${entities.size}")

        val listOut = mutableListOf<TandemHistoryRecordDto>()

        val targetGroup = queryParameters.groupType!!

        tandemHistoryConverter.prepareForConversion()

        for (entity in entities) {
            val historyRecordDto = tandemHistoryConverter.getHistoryRecordDto(entity)

            if (isIncludedGroup(historyRecordDto, targetGroup)) {
                listOut.add(historyRecordDto)
            }
        }

        aapsLogger.error(TAG, "HST: List Out: ${listOut.size}")

        return listOut.toList()
    }


    private fun isIncludedGroup(historyRecordDto: TandemHistoryRecordDto,
                                targetGroup: PumpHistoryEntryGroup): Boolean {
        return if (targetGroup==PumpHistoryEntryGroup.All)
            true
        else if (targetGroup== PumpHistoryEntryGroup.AllNoUnknowns) {
            historyRecordDto.historyLog !is UnknownHistoryLog
        } else {
            historyRecordDto.group == targetGroup
        }
    }


    fun databaseStatistics() {

        aapsLogger.error(LTag.PUMPCOMM, "\n" +
            "Database Statistics - Tandem Database\n" +
            "======================================\n")

        inBackground("Failed to read the database statistics") {
            aapsLogger.error(LTag.PUMPCOMM, " Qualifying Events - ${tandemPumpDatabase.qualifyingEventsDao().getEventsCount()}")
            aapsLogger.error(LTag.PUMPCOMM, " History Records - ${tandemPumpDatabase.historyRecordDao().getHistoryCount()}")
        }
    }


}
