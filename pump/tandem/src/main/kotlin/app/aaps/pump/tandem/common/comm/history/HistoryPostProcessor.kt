package app.aaps.pump.tandem.common.comm.history

import app.aaps.core.data.model.TE
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.pump.tandem.common.database.data.DbDataHandler
import app.aaps.pump.tandem.common.database.data.entity.TandemHistoryRecordEntity
import app.aaps.pump.tandem.common.database.data.entity.TandemSiteChangeEntity
import app.aaps.pump.tandem.common.driver.TandemPumpStatus
import app.aaps.pump.tandem.common.util.TandemPumpUtil
import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.jwoglom.pumpx2.pump.messages.response.historyLog.BolusCompletedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.CannulaFilledHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.CartridgeFilledHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.HistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.PumpingResumedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.PumpingSuspendedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.TempRateActivatedHistoryLog
import com.jwoglom.pumpx2.pump.messages.response.historyLog.TempRateCompletedHistoryLog
import dev.zacsweers.metro.AppScope
import kotlinx.coroutines.runBlocking
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

import kotlin.math.abs

@SingleIn(AppScope::class)
@Inject
class HistoryPostProcessor(
    val pumpStatus: TandemPumpStatus,
    val aapsLogger: AAPSLogger,
    val pumpSync: PumpSync,
    val persistenceLayer: PersistenceLayer,
    val dbDataHandler: DbDataHandler,
    val tandemPumpUtil: TandemPumpUtil
) {

    var historyPrefix = ""

    companion object {
        val TAG = LTag.PUMPCOMM
    }


    fun setupHistoryPostProcessor(debugHistory: Boolean) {
        historyPrefix = if (debugHistory) "HST: " else ""
    }


    fun postProcessHistory(historyLogs: MutableCollection<HistoryLog>) {

        val sortedLogs = historyLogs.sortedBy { it.sequenceNum }

        // TODO temporary
        sortedLogs.zipWithNext().forEach { (previous, current) ->
            val difference = current.sequenceNum - previous.sequenceNum

            if (difference > 1) {
                aapsLogger.error(TAG,
                    "Missing ${difference - 1} entries between " +
                        "${previous.sequenceNum} and ${current.sequenceNum}"
                )
            }
        }

        //val json = gson.toJson(sortedLogs.map { toDebugJson(it) })

        //aapsLogger.error(TAG, "postProcessHistory: ${json}")

        val suspendResumeList: MutableList<HistoryLog> = mutableListOf()
        val tbrMap: MutableMap<Int, Pair<HistoryLog?, HistoryLog?>> = mutableMapOf()

        for (historyLog in sortedLogs) {

            when(historyLog) {

                is CannulaFilledHistoryLog -> {

                    aapsLogger.debug(TAG, "${historyPrefix}PostProcess - NS Cannula Change -> CannulaFilledHistoryLog")

                    runBlocking {

                        val listSiteChanges = dbDataHandler.getUnassignedSiteChanges()
                        val timestamp = historyLog.pumpTimeSecInstant.toEpochMilli()
                        val siteChangeRecord = findSiteChangeNearestToHistory(timestamp, listSiteChanges)

                        aapsLogger.debug(TAG, "debug: TimeStamp Of History Log: ${historyLog.pumpTimeSecInstant}" )

                        pumpSync.insertTherapyEventIfNewWithTimestamp(
                            timestamp = timestamp,
                            type = TE.Type.CANNULA_CHANGE,
                            note = null,
                            pumpId = historyLog.sequenceNum,
                            pumpType = pumpStatus.pumpType,
                            pumpSerial = pumpStatus.serialNumber.toString()
                        )

                        if (siteChangeRecord!=null) {

                            aapsLogger.debug(TAG, "Site change Record found: $siteChangeRecord")

                            val location = siteChangeRecord.siteLocation?.let {
                                runCatching { TE.Location.valueOf(it) }.getOrNull()
                            }

                            val arrow = siteChangeRecord.siteArrow?.let {
                                runCatching { TE.Arrow.valueOf(it) }.getOrNull()
                            }

                            val therapyEventDataFromTimeList = persistenceLayer.getTherapyEventDataFromTime(
                                timestamp = timestamp,
                                type = TE.Type.CANNULA_CHANGE,
                                ascending = true
                            )

                            val te = therapyEventDataFromTimeList.firstOrNull()

                            if (te == null) {
                                // The site change stays unassigned, so a later history read can try again.
                                aapsLogger.warn(TAG, "No Therapy Event found for Cannula Change at $timestamp, site location not stored now.")
                            } else {
                                aapsLogger.debug(TAG, "Found Theraphy Event and updating it: $te")

                                persistenceLayer.insertOrUpdateTherapyEvent(te.copy(location = location, arrow = arrow))

                                dbDataHandler.updateSiteChangeWithStoredTrue(siteChangeRecord)
                            }
                        }
                    }
                }

                is CartridgeFilledHistoryLog -> {

                    aapsLogger.debug(TAG, "${historyPrefix}PostProcess - NS Insulin Change -> CartridgeFilledHistoryLog")

                    runBlocking {
                        pumpSync.insertTherapyEventIfNewWithTimestamp(
                            timestamp = historyLog.pumpTimeSecInstant.toEpochMilli(),
                            type = TE.Type.INSULIN_CHANGE,
                            note = null,
                            pumpId = historyLog.sequenceNum,
                            pumpType = pumpStatus.pumpType,
                            pumpSerial = pumpStatus.serialNumber.toString()
                        )
                    }
                }

                is BolusCompletedHistoryLog -> {
                    runBlocking {

                        aapsLogger.debug(TAG, "${historyPrefix}PostProcess - Bolus - $historyLog")

                        pumpSync.syncBolusWithPumpId(
                            timestamp = historyLog.pumpTimeSecInstant.toEpochMilli(),
                            amount = PumpInsulin(historyLog.insulinDelivered.toDouble()),
                            pumpId = tandemPumpUtil.getPrefixedIdForDb(pumpEventId = historyLog.bolusId.toLong(), isBolus = true),
                            pumpType = pumpStatus.pumpType,
                            pumpSerial = pumpStatus.serialNumber.toString(),
                            type = null
                        )
                    }
                }

                is PumpingSuspendedHistoryLog,
                is PumpingResumedHistoryLog -> {
                    suspendResumeList.add(historyLog)
                }

                is TempRateActivatedHistoryLog -> {
                    tbrMap[historyLog.tempRateId] = Pair(historyLog, null)
                }

                is TempRateCompletedHistoryLog -> {
                    tbrMap[historyLog.tempRateId] = Pair(tbrMap[historyLog.tempRateId]?.first, historyLog)
                }

                else -> {
                            // only if needed for debugging
                            //aapsLogger.error(TAG, "${historyPrefix}Ignored Entry ${historyLog}")
                        }
            } // when
        }  // for

        processSuspendResume(suspendResumeList)
        processTBRs(tbrMap)

    }

    private fun processTBRs(tbrMap: MutableMap<Int, Pair<HistoryLog?, HistoryLog?>>) {

        if (tbrMap.isEmpty()) {
            aapsLogger.error(TAG, "No TBRs to process")
            return
        }

        var json = gson.toJson(
            tbrMap.mapValues { (_, pair) ->
                Pair(
                    pair.first?.let { toDebugJson(it) },
                    pair.second?.let { toDebugJson(it) }
                )
            }
        )

        aapsLogger.error(TAG, "processTBRs: ${json}")

        val tbrsWithStart: MutableList<Pair<HistoryLog?, HistoryLog?>> = mutableListOf()
        val tbrsWithoutStart: MutableList<Pair<HistoryLog?, HistoryLog?>> = mutableListOf()

        for (pair in tbrMap.values) {
            if (pair.first!=null) {
                tbrsWithStart.add(pair)
            } else {
                tbrsWithoutStart.add(pair)
            }
        }

        json = gson.toJson(
            tbrsWithStart.map { pair ->
                Pair(
                    pair.first?.let { toDebugJson(it) },
                    pair.second?.let { toDebugJson(it) }
                )
            }
        )

        aapsLogger.error(TAG, "processTBRs - tbrsWithStart:\n $json")

        for (tbrPair in tbrsWithStart) {
            addTbrEntry(tbrPair)
        }

        json = gson.toJson(
            tbrsWithoutStart.map { pair ->
                Pair(
                    pair.first?.let { toDebugJson(it) },
                    pair.second?.let { toDebugJson(it) }
                )
            }
        )

        aapsLogger.error(TAG, "processTBRs - tbrsWithoutStart:\n $json")

        for (tbrPair in tbrsWithoutStart) {
            val end: TempRateCompletedHistoryLog = tbrPair.second as TempRateCompletedHistoryLog
            var firstEntry: TandemHistoryRecordEntity? = null

            runBlocking {
                firstEntry = dbDataHandler.getTbrStartRecord(end.tempRateId)
            }

            if (firstEntry==null) {
                aapsLogger.error(TAG, "processTBRs - Couldn't find TempRateActivatedHistoryLog for tempRateId=${end.tempRateId} - Skipping record")
                continue
            }

            val startRecord = TempRateActivatedHistoryLog()
            startRecord.parse(firstEntry.payload)

            addTbrEntry(Pair(startRecord, end))
        }
    }


    private fun addTbrEntry(tbrPair: Pair<HistoryLog?, HistoryLog?>) {
        val start: TempRateActivatedHistoryLog = tbrPair.first as TempRateActivatedHistoryLog
        val end: TempRateCompletedHistoryLog? = tbrPair.second as TempRateCompletedHistoryLog?

        // No end record yet: the temp basal still runs, or its end is not in the pump's history yet
        val duration = if (end != null && end.timeLeft > 0) {
            start.duration - end.timeLeft
        } else {
            start.duration
        }

        runBlocking {
            pumpSync.syncTemporaryBasalWithPumpId(
                timestamp = start.pumpTimeSecInstant.toEpochMilli(),
                rate = PumpRate(start.percent.toDouble()),
                duration = duration.toLong(),
                isAbsolute = false,
                // null keeps the type AAPS stored (a new record gets NORMAL); the history does not know the type
                type = null,
                pumpId = tandemPumpUtil.getPrefixedIdForDb(pumpEventId = start.tempRateId.toLong(), isBolus = false),
                pumpType = pumpStatus.pumpType,
                pumpSerial = pumpStatus.serialNumber.toString()
            )
        }

    }


    private fun processSuspendResume(suspendResumeList: MutableList<HistoryLog>) {
        //TODO("Not yet implemented")
        // TODO process suspend resume

        if (suspendResumeList.isEmpty()) {
            aapsLogger.error(TAG, "No Suspend/Resume to process")
            return
        }

        // create Pairs
        //    X - resume         -> Db Download -> Straightforward process
        //                            found:
        //                            not found: not in history yet, ignore
        //    suspend - resume   -> Straightforward process
        //    suspend - X        -> Straightforward process with duration 80h


        aapsLogger.error(TAG, "processSuspendResume not implemented")

        val json = gson.toJson(suspendResumeList.map { toDebugJson(it) })


        aapsLogger.error(TAG, "processSuspendResume: ${json}")

        // runBlocking {
        //     pumpSync.syncTemporaryBasalWithPumpId(
        //         timestamp = historyLog.pumpTimeSecInstant.toEpochMilli(),
        //         rate = PumpRate(0.0),
        //         duration = T.hours(80).msecs(),   // no end known; the resume record ends it
        //         isAbsolute = true,
        //         type = PumpSync.TemporaryBasalType.PUMP_SUSPEND,
        //         pumpId = historyLog.sequenceNum,
        //         pumpType = pumpStatus.pumpType,
        //         pumpSerial = pumpStatus.serialNumber.toString()
        //     )
        // }


    }

    fun findSiteChangeNearestToHistory(targetTime: Long, items: List<TandemSiteChangeEntity>?): TandemSiteChangeEntity? {

        if (!items.isNullOrEmpty()) {
            val item = items
                .minByOrNull { abs(it.dateTime - targetTime) }
                ?.takeIf {
                    abs(it.dateTime - targetTime) <= 30_000L
                }

            return item
        }
        return null
    }

    val gson = GsonBuilder()
        .setPrettyPrinting()
        .create()

    private val tandemEpoch = Instant.parse("2008-01-01T00:00:00Z")

    private val dateFormatter = DateTimeFormatter
        .ofPattern("dd.MM.yyyy HH:mm:ss")
        .withZone(ZoneId.systemDefault())

    fun toDebugJson(obj: Any): JsonObject {
        val original = gson.toJsonTree(obj).asJsonObject
        original.addProperty("_class", obj.javaClass.simpleName)
        original.remove("cargo")

        if (original.has("pumpTimeSec")) {
            val seconds = original.get("pumpTimeSec").asLong

            if (seconds >= 0) {
                original.addProperty(
                    "pumpTimeSec",
                    dateFormatter.format(tandemEpoch.plusSeconds(seconds))
                )
            }
        }

        return JsonObject().apply {
            addProperty("_class", obj.javaClass.simpleName)

            original.entrySet().forEach { (key, value) ->
                add(key, value)
            }
        }
    }


}