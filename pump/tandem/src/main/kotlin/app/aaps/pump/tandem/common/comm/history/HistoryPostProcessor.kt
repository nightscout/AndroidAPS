package app.aaps.pump.tandem.common.comm.history

import app.aaps.core.data.model.TE
import app.aaps.core.data.time.T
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
        var DEBUG = false
    }


    fun setupHistoryPostProcessor(debugHistory: Boolean) {
        historyPrefix = if (debugHistory) "HST: " else ""
        DEBUG = debugHistory
    }


    suspend fun postProcessHistory(historyLogs: MutableCollection<HistoryLog>) {

        val sortedLogs = historyLogs.sortedBy { it.sequenceNum }

        if (DEBUG) {
            val json = gson.toJson(sortedLogs.map { toDebugJson(it) })
            aapsLogger.error(TAG, "${historyPrefix}postProcessHistory: ${json}")
        }

        val suspendResumeList: MutableList<HistoryLog> = mutableListOf()
        val tbrMap: MutableMap<Int, Pair<HistoryLog?, HistoryLog?>> = mutableMapOf()

        for (historyLog in sortedLogs) {

            when(historyLog) {

                is CannulaFilledHistoryLog -> {

                    aapsLogger.debug(TAG, "${historyPrefix}PostProcess - NS Cannula Change -> CannulaFilledHistoryLog")

                    val listSiteChanges = dbDataHandler.getUnassignedSiteChanges()
                    val timestamp = historyLog.pumpTimeSecInstant.toEpochMilli()
                    val siteChangeRecord = findSiteChangeNearestToHistory(timestamp, listSiteChanges)

                    //aapsLogger.debug(TAG, "TimeStamp Of History Log: ${historyLog.pumpTimeSecInstant}" )

                    pumpSync.insertTherapyEventIfNewWithTimestamp(
                        timestamp = timestamp,
                        type = TE.Type.CANNULA_CHANGE,
                        note = null,
                        pumpId = historyLog.sequenceNum,
                        pumpType = pumpStatus.pumpType,
                        pumpSerial = pumpStatus.serialNumber.toString()
                    )

                    if (siteChangeRecord!=null) {

                        aapsLogger.debug(TAG, "${historyPrefix}Site change Record found: $siteChangeRecord")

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
                            aapsLogger.warn(TAG, "${historyPrefix}No Therapy Event found for Cannula Change at $timestamp, site location not stored now.")
                        } else {
                            aapsLogger.debug(TAG, "${historyPrefix}Found Therapy Event and updating it: $te")

                            persistenceLayer.insertOrUpdateTherapyEvent(te.copy(location = location, arrow = arrow))

                            dbDataHandler.updateSiteChangeWithStoredTrue(siteChangeRecord)
                        }
                    }
                }

                is CartridgeFilledHistoryLog -> {

                    aapsLogger.debug(TAG, "${historyPrefix}PostProcess - NS Insulin Change -> CartridgeFilledHistoryLog")

                    pumpSync.insertTherapyEventIfNewWithTimestamp(
                        timestamp = historyLog.pumpTimeSecInstant.toEpochMilli(),
                        type = TE.Type.INSULIN_CHANGE,
                        note = null,
                        pumpId = historyLog.sequenceNum,
                        pumpType = pumpStatus.pumpType,
                        pumpSerial = pumpStatus.serialNumber.toString()
                    )

                }

                is BolusCompletedHistoryLog -> {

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

        processTBRs(tbrMap)
        processSuspendResume(suspendResumeList)

    }

    private fun processTBRs(tbrMap: MutableMap<Int, Pair<HistoryLog?, HistoryLog?>>) {

        if (tbrMap.isEmpty()) {
            aapsLogger.debug(TAG, "${historyPrefix}No TBRs to process")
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

        if (DEBUG) {
            aapsLogger.error(TAG, "${historyPrefix}processTBRs: $json")
        } else {
            aapsLogger.info(TAG, "${historyPrefix}processTBRs: $json")
        }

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

        aapsLogger.debug(TAG, "${historyPrefix}processTBRs - tbrsWithStart:\n $json")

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

        aapsLogger.debug(TAG, "${historyPrefix}processTBRs - tbrsWithoutStart:\n $json")

        for (tbrPair in tbrsWithoutStart) {
            val end: TempRateCompletedHistoryLog = tbrPair.second as TempRateCompletedHistoryLog
            var firstEntry: TandemHistoryRecordEntity? = null

            runBlocking {
                firstEntry = dbDataHandler.getTbrStartRecord(end.tempRateId)
            }

            if (firstEntry==null) {
                aapsLogger.warn(TAG, "${historyPrefix}processTBRs - Couldn't find TempRateActivatedHistoryLog for tempRateId=${end.tempRateId} - Skipping record")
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
        val duration = if (end != null) {

            var outDuration =  (start.duration - end.timeLeft).toLong()  // try timeLeft first

            if (outDuration==0L) {  // if timeLeft is 0 then duration must have been less that entry update time (we assume that pump updates timeLeft every minute or so)
                outDuration = ((end.pumpTimeSec - start.pumpTimeSec) * 1000L)

                if (outDuration <= 0) {  // if duration is 0 or less, then the TBR ran under 1 s, or maybe time was moved back, in such case we go with original value
                    outDuration = start.duration.toLong()
                    aapsLogger.warn(TAG, "${historyPrefix}Tried to determine TBR length with timeLeft which produced duration 0, so fallback was time difference between records, which produced negative value, which means that there was probably TZ or Winter/Summer time change, we had to default to original duration.")
                } else {
                    aapsLogger.warn(TAG, "${historyPrefix}Tried to determine TBR length with timeLeft which produced duration 0, so fallback was time difference between records ($outDuration ms).")
                }
            }

            outDuration

        } else {
            start.duration.toLong()
        }

        aapsLogger.info(TAG, "${historyPrefix}Add/Update Tbr Entry with Sync: rate=${start.percent.toDouble()}, duration=${duration/60000.0} min")

        runBlocking {
            pumpSync.syncTemporaryBasalWithPumpId(
                timestamp = start.pumpTimeSecInstant.toEpochMilli(),
                rate = PumpRate(start.percent.toDouble()),
                duration = duration, // ms
                isAbsolute = false,
                type = null,
                pumpId = tandemPumpUtil.getPrefixedIdForDb(pumpEventId = start.tempRateId.toLong(), isBolus = false),
                pumpType = pumpStatus.pumpType,
                pumpSerial = pumpStatus.serialNumber.toString()
            )
        }

    }


    private suspend fun processSuspendResume(suspendResumeList: MutableList<HistoryLog>) {

        if (suspendResumeList.isEmpty()) {
            aapsLogger.debug(TAG, "${historyPrefix}No Suspend/Resume to process")
            return
        }

        val json = gson.toJson(suspendResumeList.map { toDebugJson(it) })
        aapsLogger.debug(TAG, "${historyPrefix}processSuspendResume: $json")

        var startEntry: PumpingSuspendedHistoryLog? = null
        var endEntry: PumpingResumedHistoryLog? = null

        for (entry in suspendResumeList) {

            if (entry is PumpingSuspendedHistoryLog) {
                startEntry = entry
            } else {
                endEntry = entry as PumpingResumedHistoryLog
            }

            if (startEntry!=null && endEntry!=null) {
                val suspendResumePair = SuspendResumePair(start = startEntry,
                                                          end = endEntry)
                aapsLogger.debug("${historyPrefix}Found Suspend/Resume Pair: $suspendResumePair")
                addSuspendRecord(suspendResumePair = suspendResumePair, fromDb = false)
                startEntry = null
                endEntry = null
            } else if (endEntry!=null) {
                val previousSuspendResumeRecord = dbDataHandler.getPreviousSuspendResumeRecord(endEntry.sequenceNum)

                if (previousSuspendResumeRecord!=null) {
                    if (previousSuspendResumeRecord.typeId == DbDataHandler.PUMPING_SUSPENDED_TYPE_ID) {
                        val startRecord = PumpingSuspendedHistoryLog()
                        startRecord.parse(previousSuspendResumeRecord.payload)

                        val suspendResumePair = SuspendResumePair(start = startRecord,
                                                                  end = endEntry)
                        aapsLogger.debug("${historyPrefix}Found Suspend/Resume Pair (Suspend from Db): $suspendResumePair")
                        addSuspendRecord(suspendResumePair = suspendResumePair, fromDb = true)
                    } else if (previousSuspendResumeRecord.typeId == DbDataHandler.PUMPING_RESUMED_TYPE_ID) {
                        aapsLogger.warn(TAG, "Couldn't find Suspend Record, we will ignore this. Found in Db $previousSuspendResumeRecord, found in history records: $endEntry")
                    }
                } else {
                    aapsLogger.warn(TAG, "${historyPrefix}No Suspend or Resume Database Record found")
                }
                // This resume is done in all cases. If it stays, the next suspend is paired with it.
                endEntry = null
            }
        }

        if (startEntry!=null) {
            aapsLogger.debug(TAG, "${historyPrefix}Found only Suspend in History, creating Start Suspend with duration of 80 hrs: $startEntry, will be updated as soon as we get Resume event.")
            addSuspendRecord(suspendResumePair = SuspendResumePair(start = startEntry), fromDb = false)
        }
    }

    private suspend fun addSuspendRecord(suspendResumePair: SuspendResumePair, fromDb: Boolean) {

        var duration =  T.hours(80).msecs()

        if (suspendResumePair.end!=null) {
            duration = suspendResumePair.end.pumpTimeSecInstant.toEpochMilli() - suspendResumePair.start.pumpTimeSecInstant.toEpochMilli()

            if (duration<=0) {  // this could happen if time zone switched
                aapsLogger.warn(TAG, "${historyPrefix}Tried to determine Suspend/Resume length with time difference between records, which produced negative value, which means that there was probably TZ or Winter/Summer time change, so we defaulted to 1 minute.")
                duration = 60_000L
            }
        }

        aapsLogger.info(TAG, "${historyPrefix}Add/Update Tbr(Suspend) Entry with Sync: start=${suspendResumePair.start.pumpTimeSecInstant}, fromDb=$fromDb, duration=${duration/60000.0} min")

        pumpSync.syncTemporaryBasalWithPumpId(
            timestamp = suspendResumePair.start.pumpTimeSecInstant.toEpochMilli(),
            rate = PumpRate(0.0),
            duration = duration,
            isAbsolute = true,
            type = PumpSync.TemporaryBasalType.PUMP_SUSPEND,
            pumpId = tandemPumpUtil.getSuspendIdForDb(suspendResumePair.start.sequenceNum),
            pumpType = pumpStatus.pumpType,
            pumpSerial = pumpStatus.serialNumber.toString()
        )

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

private data class SuspendResumePair(
    val start: PumpingSuspendedHistoryLog,
    val end: PumpingResumedHistoryLog? = null
)