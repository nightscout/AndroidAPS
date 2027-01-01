package app.aaps.pump.medtronic.data

import app.aaps.core.data.model.TE
import app.aaps.core.data.pump.defs.PumpModel
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationLevel
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.keys.interfaces.LongNonPreferenceKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.utils.DateTimeUtil
import app.aaps.core.utils.StringUtil
import app.aaps.pump.common.sync.PumpDbEntry
import app.aaps.pump.common.sync.PumpDbEntryCarbs
import app.aaps.pump.common.sync.PumpDbEntryTBR
import app.aaps.pump.common.sync.PumpSyncStorage
import app.aaps.pump.medtronic.R
import app.aaps.pump.medtronic.comm.history.pump.MedtronicPumpHistoryDecoder
import app.aaps.pump.medtronic.comm.history.pump.PumpHistoryEntry
import app.aaps.pump.medtronic.comm.history.pump.PumpHistoryEntryType
import app.aaps.pump.medtronic.comm.history.pump.PumpHistoryResult
import app.aaps.pump.medtronic.data.dto.BasalProfile
import app.aaps.pump.medtronic.data.dto.BolusDTO
import app.aaps.pump.medtronic.data.dto.BolusWizardDTO
import app.aaps.pump.medtronic.data.dto.ClockDTO
import app.aaps.pump.medtronic.data.dto.DailyTotalsDTO
import app.aaps.pump.medtronic.data.dto.TempBasalPair
import app.aaps.pump.medtronic.data.dto.TempBasalProcessDTO
import app.aaps.pump.medtronic.defs.MedtronicDeviceType
import app.aaps.pump.medtronic.defs.PumpBolusType
import app.aaps.pump.medtronic.driver.MedtronicPumpStatus
import app.aaps.pump.medtronic.keys.MedtronicLongNonKey
import app.aaps.pump.medtronic.util.MedtronicUtil
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.runBlocking
import org.apache.commons.lang3.StringUtils
import org.joda.time.LocalDateTime
import java.util.GregorianCalendar
import java.util.IdentityHashMap
import java.util.Locale
import kotlin.math.abs

/**
 * Created by andy on 10/12/18.
 */
// TODO: After release we need to refactor how data is retrieved from pump, each entry in history needs to be marked, and sorting
//  needs to happen according those markings, not on time stamp (since AAPS can change time anytime it drifts away). This
//  needs to include not returning any records if TZ goes into -x area. To fully support this AAPS would need to take note of
//  all times that time changed (TZ, DST, etc.). Data needs to be returned in batches (time_changed batches, so that we can
//  handle it. It would help to assign sort_ids to items (from oldest (1) to newest (x)
//
@SingleIn(AppScope::class)
@Inject
class MedtronicHistoryData(
    private val aapsLogger: AAPSLogger,
    private val preferences: Preferences,
    private val medtronicUtil: MedtronicUtil,
    private val medtronicPumpHistoryDecoder: MedtronicPumpHistoryDecoder,
    private val medtronicPumpStatus: MedtronicPumpStatus,
    private val pumpSync: PumpSync,
    private val pumpSyncStorage: PumpSyncStorage,
    private val notificationManager: NotificationManager,
    private val profileUtil: ProfileUtil
) {

    val allHistory: MutableList<PumpHistoryEntry> = mutableListOf()
    private var allPumpIds: MutableSet<Long> = mutableSetOf()
    private var newHistory: MutableList<PumpHistoryEntry> = mutableListOf()

    /** Boluses in [newHistory] that an earlier read already synced, read again because the amount changed. */
    private var changedBolusPumpIds: Set<Long> = emptySet()
    private var isInit = false

    private var pumpTime: ClockDTO? = null
    private var lastIdUsed: Long = 0
    private var gson: Gson = GsonBuilder().excludeFieldsWithoutExposeAnnotation().create()

    /**
     * Add New History entries
     *
     * @param result PumpHistoryResult instance
     */
    fun addNewHistory(result: PumpHistoryResult) {
        val validEntries: List<PumpHistoryEntry> = result.validEntries
        val newEntries: MutableList<PumpHistoryEntry> = mutableListOf()
        val changedBoluses = mutableSetOf<Long>()
        for (validEntry in validEntries) {
            if (!allPumpIds.contains(validEntry.pumpId)) {
                newEntries.add(validEntry)
            } else {
                val entryByPumpId = getEntryByPumpId(validEntry.pumpId)

                if (entryByPumpId != null && entryByPumpId.hasBolusChanged(validEntry)) {
                    newEntries.add(validEntry)
                    changedBoluses.add(validEntry.pumpId)
                    allHistory.remove(entryByPumpId)
                    allPumpIds.remove(validEntry.pumpId)
                }
            }
        }
        newHistory = newEntries
        changedBolusPumpIds = changedBoluses
        showLogs("List of history (before filtering): [" + newHistory.size + "]", gson.toJson(newHistory))
    }

    private fun getEntryByPumpId(pumpId: Long): PumpHistoryEntry? {
        val findFirst = this.allHistory.stream()
            .filter { f -> f.pumpId == pumpId }
            .findFirst()

        return if (findFirst.isPresent) findFirst.get() else null
    }

    private fun showLogs(header: String?, data: String) {
        if (header != null) {
            aapsLogger.debug(LTag.PUMP, header)
        }
        if (StringUtils.isNotBlank(data)) {
            for (token in StringUtil.splitString(data, 3500)) {
                aapsLogger.debug(LTag.PUMP, token)
            }
        } else {
            aapsLogger.debug(LTag.PUMP, "No data.")
        }
    }

    fun filterNewEntries() {
        val newHistory2: MutableList<PumpHistoryEntry> = mutableListOf()
        var tbrs: MutableList<PumpHistoryEntry> = mutableListOf()
        val bolusEstimates: MutableList<PumpHistoryEntry> = mutableListOf()
        val aTechDate = DateTimeUtil.toATechDate(GregorianCalendar())

        if (!isCollectionEmpty(newHistory)) {
            for (pumpHistoryEntry in newHistory) {
                if (!allPumpIds.contains(pumpHistoryEntry.pumpId)) {
                    val type = pumpHistoryEntry.entryType
                    if (type === PumpHistoryEntryType.TempBasalRate || type === PumpHistoryEntryType.TempBasalDuration) {
                        tbrs.add(pumpHistoryEntry)
                    } else if (type === PumpHistoryEntryType.BolusWizard || type === PumpHistoryEntryType.BolusWizard512) {
                        bolusEstimates.add(pumpHistoryEntry)
                        newHistory2.add(pumpHistoryEntry)
                    } else {
                        if (type === PumpHistoryEntryType.EndResultTotals) {
                            if (!DateTimeUtil.isSameDay(aTechDate, pumpHistoryEntry.atechDateTime)) {
                                newHistory2.add(pumpHistoryEntry)
                            }
                        } else {
                            newHistory2.add(pumpHistoryEntry)
                        }
                    }
                }
            }
            tbrs = preProcessTBRs(tbrs)
            if (bolusEstimates.isNotEmpty()) {
                extendBolusRecords(bolusEstimates, newHistory2)
            }
            newHistory2.addAll(tbrs)

            val newHistory3: MutableList<PumpHistoryEntry> = mutableListOf()

            for (pumpHistoryEntry in newHistory2) {
                if (!allPumpIds.contains(pumpHistoryEntry.pumpId)) {
                    newHistory3.add(pumpHistoryEntry)
                }
            }

            newHistory = newHistory3
            sort(newHistory)
        }
        aapsLogger.debug(LTag.PUMP, "New History entries found: " + newHistory.size)
        showLogs("List of history (after filtering): [" + newHistory.size + "]", gson.toJson(newHistory))
    }

    private fun extendBolusRecords(bolusEstimates: MutableList<PumpHistoryEntry>, newHistory2: MutableList<PumpHistoryEntry>) {
        val boluses: MutableList<PumpHistoryEntry> = getFilteredItems(newHistory2, PumpHistoryEntryType.Bolus)
        for (bolusEstimate in bolusEstimates) {
            for (bolus in boluses) {
                if (bolusEstimate.atechDateTime == bolus.atechDateTime) {
                    bolus.addDecodedData("Estimate", bolusEstimate.decodedData.getValue("Object"))
                }
            }
        }
    }

    fun finalizeNewHistoryRecords() {
        if (newHistory.isEmpty()) return
        var pheLast = newHistory[0]

        // find last entry
        for (pumpHistoryEntry in newHistory) {
            if (pumpHistoryEntry.atechDateTime != 0L && pumpHistoryEntry.isAfter(pheLast.atechDateTime)) {
                pheLast = pumpHistoryEntry
            }
        }

        // add new entries
        newHistory.reverse()
        for (pumpHistoryEntry in newHistory) {
            if (!allPumpIds.contains(pumpHistoryEntry.pumpId)) {
                lastIdUsed++
                pumpHistoryEntry.id = lastIdUsed
                allHistory.add(pumpHistoryEntry)
                allPumpIds.add(pumpHistoryEntry.pumpId)
            }
        }

        preferences.put(MedtronicLongNonKey.LastPumpHistoryEntry, pheLast.atechDateTime)
        var dt: LocalDateTime? = null
        try {
            dt = DateTimeUtil.toLocalDateTime(pheLast.atechDateTime)
        } catch (_: Exception) {
            aapsLogger.error("Problem decoding date from last record: $pheLast")
        }
        if (dt != null) {
            dt = dt.minusDays(1) // we keep 24 hours
            val dtRemove = DateTimeUtil.toATechDate(dt)
            val removeList: MutableList<PumpHistoryEntry?> = ArrayList()
            for (pumpHistoryEntry in allHistory) {
                if (!pumpHistoryEntry.isAfter(dtRemove)) {
                    removeList.add(pumpHistoryEntry)
                    allPumpIds.remove(pumpHistoryEntry.pumpId)
                }
            }
            allHistory.removeAll(removeList.toSet())
            this.sort(allHistory)
            aapsLogger.debug(
                LTag.PUMP, String.format(
                    Locale.ENGLISH, "All History records [afterFilterCount=%d, removedItemsCount=%d, newItemsCount=%d]",
                    allHistory.size, removeList.size, newHistory.size
                )
            )
        } else {
            aapsLogger.error("Since we couldn't determine date, we don't clean full history. This is just workaround.")
        }
        newHistory.clear()
    }

    fun hasRelevantConfigurationChanged(): Boolean {
        return getStateFromFilteredList( //
            setOf(
                PumpHistoryEntryType.ChangeBasalPattern,  //
                PumpHistoryEntryType.ClearSettings,  //
                PumpHistoryEntryType.SaveSettings,  //
                PumpHistoryEntryType.ChangeMaxBolus,  //
                PumpHistoryEntryType.ChangeMaxBasal,  //
                PumpHistoryEntryType.ChangeTempBasalType
            )
        )
    }

    private fun isCollectionEmpty(col: List<*>?): Boolean {
        return col.isNullOrEmpty()
    }

    private fun isCollectionNotEmpty(col: List<*>?): Boolean {
        return !col.isNullOrEmpty()
    }

    fun isPumpSuspended(): Boolean {
        val items = getDataForPumpSuspends()
        showLogs("isPumpSuspended: ", gson.toJson(items))
        return if (isCollectionNotEmpty(items)) {
            val pumpHistoryEntryType = items[0].entryType
            val isSuspended = !(pumpHistoryEntryType === PumpHistoryEntryType.TempBasalCombined || //
                pumpHistoryEntryType === PumpHistoryEntryType.BasalProfileStart || //
                pumpHistoryEntryType === PumpHistoryEntryType.Bolus || //
                pumpHistoryEntryType === PumpHistoryEntryType.ResumePump || //
                pumpHistoryEntryType === PumpHistoryEntryType.BatteryChange || //
                pumpHistoryEntryType === PumpHistoryEntryType.Prime)
            aapsLogger.debug(LTag.PUMP, String.format(Locale.ENGLISH, "isPumpSuspended. Last entry type=%s, isSuspended=%b", pumpHistoryEntryType, isSuspended))
            isSuspended
        } else false
    }

    private fun getDataForPumpSuspends(): MutableList<PumpHistoryEntry> {
        val newAndAll: MutableList<PumpHistoryEntry> = mutableListOf()
        if (isCollectionNotEmpty(allHistory)) {
            newAndAll.addAll(allHistory)
        }
        if (isCollectionNotEmpty(newHistory)) {
            for (pumpHistoryEntry in newHistory) {
                if (!newAndAll.contains(pumpHistoryEntry)) {
                    newAndAll.add(pumpHistoryEntry)
                }
            }
        }
        if (newAndAll.isEmpty()) return newAndAll
        this.sort(newAndAll)
        var newAndAll2: MutableList<PumpHistoryEntry> = getFilteredItems(
            newAndAll,  //
            setOf(
                PumpHistoryEntryType.Bolus,  //
                PumpHistoryEntryType.TempBasalCombined,  //
                PumpHistoryEntryType.Prime,  //
                PumpHistoryEntryType.SuspendPump,  //
                PumpHistoryEntryType.ResumePump,  //
                PumpHistoryEntryType.Rewind,  //
                PumpHistoryEntryType.NoDeliveryAlarm,  //
                PumpHistoryEntryType.BatteryChange,  //
                PumpHistoryEntryType.BasalProfileStart
            )
        )
        newAndAll2 = filterPumpSuspend(newAndAll2, 10)
        return newAndAll2
    }

    @Suppress("SameParameterValue")
    private fun filterPumpSuspend(newAndAll: MutableList<PumpHistoryEntry>, filterCount: Int): MutableList<PumpHistoryEntry> {
        if (newAndAll.size <= filterCount) {
            return newAndAll
        }
        val newAndAllOut: MutableList<PumpHistoryEntry> = ArrayList()
        for (i in 0 until filterCount) {
            newAndAllOut.add(newAndAll[i])
        }
        return newAndAllOut
    }

    /**
     * Process History Data: Boluses(Treatments), TDD, TBRs, Suspend-Resume (or other pump stops: battery, prime)
     */
    fun processNewHistoryData() {
        // Finger BG (for adding entry to careportal)
        val bgRecords: MutableList<PumpHistoryEntry> = getFilteredItems(setOf(PumpHistoryEntryType.BGReceived, PumpHistoryEntryType.BGReceived512))
        aapsLogger.debug(LTag.PUMP, String.format(Locale.ENGLISH, "ProcessHistoryData: BGReceived [count=%d, items=%s]", bgRecords.size, gson.toJson(bgRecords)))
        if (isCollectionNotEmpty(bgRecords)) {
            try {
                processBgReceived(bgRecords)
            } catch (ex: Exception) {
                aapsLogger.error(LTag.PUMP, "ProcessHistoryData: Error processing BGReceived entries: " + ex.message, ex)
                throw ex
            }
        }

        // Prime (for resetting autosense)
        val primeRecords: MutableList<PumpHistoryEntry> = getFilteredItems(PumpHistoryEntryType.Prime)
        aapsLogger.debug(LTag.PUMP, String.format(Locale.ENGLISH, "ProcessHistoryData: Prime [count=%d, items=%s]", primeRecords.size, gson.toJson(primeRecords)))
        if (isCollectionNotEmpty(primeRecords)) {
            try {
                processPrime(primeRecords)
            } catch (ex: Exception) {
                aapsLogger.error(LTag.PUMP, "ProcessHistoryData: Error processing Prime entries: " + ex.message, ex)
                throw ex
            }
        }

        // Rewind (for marking insulin change)
        val rewindRecords: MutableList<PumpHistoryEntry> = getFilteredItems(PumpHistoryEntryType.Rewind)
        aapsLogger.debug(LTag.PUMP, String.format(Locale.ENGLISH, "ProcessHistoryData: Rewind [count=%d, items=%s]", rewindRecords.size, gson.toJson(rewindRecords)))
        if (isCollectionNotEmpty(rewindRecords)) {
            try {
                processRewind(rewindRecords)
            } catch (ex: Exception) {
                aapsLogger.error(LTag.PUMP, "ProcessHistoryData: Error processing Rewind entries: " + ex.message, ex)
                throw ex
            }
        }

        // BatteryChange
        val batteryChangeRecords: MutableList<PumpHistoryEntry> = getFilteredItems(PumpHistoryEntryType.BatteryChange)
        aapsLogger.debug(LTag.PUMP, String.format(Locale.ENGLISH, "ProcessHistoryData: BatteryChange [count=%d, items=%s]", batteryChangeRecords.size, gson.toJson(batteryChangeRecords)))
        if (isCollectionNotEmpty(batteryChangeRecords)) {
            try {
                processBatteryChange(batteryChangeRecords)
            } catch (ex: Exception) {
                aapsLogger.error(LTag.PUMP, "ProcessHistoryData: Error processing BatteryChange entries: " + ex.message, ex)
                throw ex
            }
        }

        // TDD
        val tdds: MutableList<PumpHistoryEntry> = getFilteredItems(setOf(PumpHistoryEntryType.EndResultTotals, getTDDType()))
        aapsLogger.debug(LTag.PUMP, String.format(Locale.ENGLISH, "ProcessHistoryData: TDD [count=%d, items=%s]", tdds.size, gson.toJson(tdds)))
        if (tdds.isNotEmpty()) {
            try {
                processTDDs(tdds)
            } catch (ex: Exception) {
                aapsLogger.error("ProcessHistoryData: Error processing TDD entries: " + ex.message, ex)
                throw ex
            }
        }
        pumpTime = medtronicUtil.pumpTime

        // Bolus
        val treatments = getFilteredItems(PumpHistoryEntryType.Bolus)
        aapsLogger.debug(LTag.PUMP, String.format(Locale.ENGLISH, "ProcessHistoryData: Bolus [count=%d, items=%s]", treatments.size, gson.toJson(treatments)))
        if (treatments.isNotEmpty()) {
            try {
                processBolusEntries(treatments)
            } catch (ex: Exception) {
                aapsLogger.error(LTag.PUMP, "ProcessHistoryData: Error processing Bolus entries: " + ex.message, ex)
                throw ex
            }
        }

        // TBR
        val tbrs: MutableList<PumpHistoryEntry> = getFilteredItems(PumpHistoryEntryType.TempBasalCombined)
        aapsLogger.debug(LTag.PUMP, String.format(Locale.ENGLISH, "ProcessHistoryData: TBRs Processed [count=%d, items=%s]", tbrs.size, gson.toJson(tbrs)))
        if (tbrs.isNotEmpty()) {
            try {
                processTBREntries(tbrs)
            } catch (ex: Exception) {
                aapsLogger.error(LTag.PUMP, "ProcessHistoryData: Error processing TBR entries: " + ex.message, ex)
                throw ex
            }
        }

        // 'Delivery Suspend'
        val suspends: MutableList<TempBasalProcessDTO> = try {
            getSuspendRecords()
        } catch (ex: Exception) {
            aapsLogger.error("ProcessHistoryData: Error getting Suspend entries: " + ex.message, ex)
            throw ex
        }
        aapsLogger.debug(
            LTag.PUMP, String.format(
                Locale.ENGLISH, "ProcessHistoryData: 'Delivery Suspend' Processed [count=%d, items=%s]", suspends.size,
                gson.toJson(suspends)
            )
        )
        if (suspends.isNotEmpty()) {
            try {
                processSuspends(suspends)  // TODO not tested yet
            } catch (ex: Exception) {
                aapsLogger.error(LTag.PUMP, "ProcessHistoryData: Error processing Suspends entries: " + ex.message, ex)
                throw ex
            }
        }
    }

    fun processBgReceived(bgRecords: List<PumpHistoryEntry>) {
        for (bgRecord in bgRecords) {
            val glucoseMgdl = bgRecord.getDecodedDataEntry("GlucoseMgdl")
            if (glucoseMgdl == null || glucoseMgdl as Int == 0) {
                continue
            }

            val glucose = profileUtil.fromMgdlToUnits(glucoseMgdl.toDouble())
            val glucoseUnit = profileUtil.units

            val result = runBlocking {
                pumpSync.insertFingerBgIfNewWithTimestamp(
                    DateTimeUtil.toMillisFromATD(bgRecord.atechDateTime),
                    glucose, glucoseUnit, null,
                    bgRecord.pumpId,
                    medtronicPumpStatus.pumpType,
                    medtronicPumpStatus.serialNumber
                )
            }

            aapsLogger.debug(
                LTag.PUMP, String.format(
                    Locale.ROOT, "insertFingerBgIfNewWithTimestamp [date=%d, glucose=%f, glucoseUnit=%s, pumpId=%d, pumpSerial=%s] - Result: %b",
                    bgRecord.atechDateTime, glucose, glucoseUnit, bgRecord.pumpId,
                    medtronicPumpStatus.serialNumber, result
                )
            )
        }
    }

    private fun processPrime(primeRecords: List<PumpHistoryEntry>) {
        val maxAllowedTimeInPast = DateTimeUtil.getATDWithAddedMinutes(GregorianCalendar(), -30)
        var lastPrimeRecordTime = 0L
        var lastPrimeRecord: PumpHistoryEntry? = null
        for (primeRecord in primeRecords) {
            val fixedAmount = primeRecord.getDecodedDataEntry("FixedAmount")
            if (fixedAmount != null && fixedAmount as Float == 0.0f) {
                // non-fixed primes are used to prime the tubing
                // fixed primes are used to prime the cannula
                // so skip the prime entry if it was not a fixed prime
                continue
            }
            if (primeRecord.atechDateTime > maxAllowedTimeInPast) {
                if (lastPrimeRecordTime < primeRecord.atechDateTime) {
                    lastPrimeRecordTime = primeRecord.atechDateTime
                    lastPrimeRecord = primeRecord
                }
            }
        }
        if (lastPrimeRecord != null) {
            uploadCareportalEventIfFoundInHistory(
                lastPrimeRecord,
                MedtronicLongNonKey.LastPrime,
                TE.Type.CANNULA_CHANGE
            )
        }
    }

    private fun processRewind(rewindRecords: List<PumpHistoryEntry>) {
        val maxAllowedTimeInPast = DateTimeUtil.getATDWithAddedMinutes(GregorianCalendar(), -30)
        var lastRewindRecordTime = 0L
        var lastRewindRecord: PumpHistoryEntry? = null
        for (rewindRecord in rewindRecords) {
            if (rewindRecord.atechDateTime > maxAllowedTimeInPast) {
                if (lastRewindRecordTime < rewindRecord.atechDateTime) {
                    lastRewindRecordTime = rewindRecord.atechDateTime
                    lastRewindRecord = rewindRecord
                }
            }
        }
        if (lastRewindRecord != null) {
            uploadCareportalEventIfFoundInHistory(
                lastRewindRecord,
                MedtronicLongNonKey.LastRewind,
                TE.Type.INSULIN_CHANGE
            )
        }
    }

    private fun processBatteryChange(batteryChangeRecords: List<PumpHistoryEntry>) {
        val maxAllowedTimeInPast = DateTimeUtil.getATDWithAddedMinutes(GregorianCalendar(), -120)
        var lastBatteryChangeRecordTime = 0L
        var lastBatteryChangeRecord: PumpHistoryEntry? = null
        for (batteryChangeRecord in batteryChangeRecords) {
            val isRemoved = batteryChangeRecord.getDecodedDataEntry("isRemoved")

            if (isRemoved != null && isRemoved as Boolean) {
                // we're interested in battery replacements, not battery removals
                continue
            }

            if (batteryChangeRecord.atechDateTime > maxAllowedTimeInPast) {
                if (lastBatteryChangeRecordTime < batteryChangeRecord.atechDateTime) {
                    lastBatteryChangeRecordTime = batteryChangeRecord.atechDateTime
                    lastBatteryChangeRecord = batteryChangeRecord
                }
            }
        }
        if (lastBatteryChangeRecord != null) {
            uploadCareportalEventIfFoundInHistory(
                lastBatteryChangeRecord,
                MedtronicLongNonKey.LastBatteryChange,
                TE.Type.PUMP_BATTERY_CHANGE
            )
        }
    }

    private fun uploadCareportalEventIfFoundInHistory(historyRecord: PumpHistoryEntry, eventSP: LongNonPreferenceKey, eventType: TE.Type) {
        val lastPrimeFromAAPS = preferences.get(eventSP)
        if (historyRecord.atechDateTime != lastPrimeFromAAPS) {
            val result = runBlocking {
                pumpSync.insertTherapyEventIfNewWithTimestamp(
                    DateTimeUtil.toMillisFromATD(historyRecord.atechDateTime),
                    eventType, null,
                    historyRecord.pumpId,
                    medtronicPumpStatus.pumpType,
                    medtronicPumpStatus.serialNumber
                )
            }

            aapsLogger.debug(
                LTag.PUMP, String.format(
                    Locale.ROOT, "insertTherapyEventIfNewWithTimestamp [date=%d, eventType=%s, pumpId=%d, pumpSerial=%s] - Result: %b",
                    historyRecord.atechDateTime, eventType, historyRecord.pumpId,
                    medtronicPumpStatus.serialNumber, result
                )
            )

            preferences.put(eventSP, historyRecord.atechDateTime)
        }
    }

    private fun processTDDs(tddsIn: MutableList<PumpHistoryEntry>) {
        val tdds = filterTDDs(tddsIn)

        aapsLogger.debug(
            LTag.PUMP, String.format(
                Locale.ENGLISH, logPrefix + "TDDs found: %d.\n%s",
                tdds.size, gson.toJson(tdds)
            )
        )

        for (tdd in tdds) {
            val totalsDTO = tdd.decodedData["Object"] as DailyTotalsDTO

            runBlocking {
                pumpSync.createOrUpdateTotalDailyDose(
                    DateTimeUtil.toMillisFromATD(tdd.atechDateTime),
                    totalsDTO.insulinBolus,
                    totalsDTO.insulinBasal,
                    totalsDTO.insulinTotal,
                    tdd.pumpId,
                    medtronicPumpStatus.pumpType,
                    medtronicPumpStatus.serialNumber
                )
            }
        }
    }

    @Suppress("unused")
    private enum class ProcessHistoryRecord(val description: String) {

        Bolus("Bolus"),
        TBR("TBR"),
        Suspend("Suspend");
    }

    private fun processBolusEntries(entryList: MutableList<PumpHistoryEntry>) {

        // Only a normal bolus has a temp-id entry, and only one that was not synced before. A bolus read again with a
        // new amount lost its entry in the earlier read, and must not take the entry of another bolus.
        val tempIdEntries = pairWithTempIdEntries(
            records = entryList.filter { bolus ->
                val type = (bolus.decodedData["Object"] as BolusDTO).bolusType
                type != PumpBolusType.Extended && type != PumpBolusType.Multiwave && bolus.pumpId !in changedBolusPumpIds
            },
            entries = pumpSyncStorage.getBoluses(),
            timeOf = { bolus -> localTimeOf(bolus) },
            sameValue = { bolus, entry -> abs(entry.insulin - (bolus.decodedData["Object"] as BolusDTO).requestedAmount) < SAME_VALUE_TOLERANCE }
        )

        for (bolus in entryList) {

            val bolusDTO = bolus.decodedData["Object"] as BolusDTO
            //var type: BS.Type = BS.Type.NORMAL
            var multiWave = false

            if (bolusDTO.bolusType == PumpBolusType.Extended) {
                addExtendedBolus(bolus, bolusDTO, multiWave)
                continue
            } else if (bolusDTO.bolusType == PumpBolusType.Multiwave) {
                multiWave = true
                aapsLogger.debug(LTag.PUMP, String.format(Locale.ENGLISH, "Multiwave bolus from pump, extended bolus and normal bolus will be added."))
                addExtendedBolus(bolus, bolusDTO, multiWave)
            }

            val deliveredAmount: Double = if (multiWave) bolusDTO.immediateAmount!! else bolusDTO.deliveredAmount

            var temporaryId: Long? = null

            if (!multiWave) {
                val entryWithTempId = tempIdEntries[bolus]

                aapsLogger.debug(LTag.PUMP, "DD: entryWithTempId=$entryWithTempId")

                if (entryWithTempId != null) {
                    //aapsLogger.debug(LTag.PUMP, String.format("DD: entryWithTempId.bolusData=%s", if (entryWithTempId.bolusData == null) "null" else entryWithTempId.bolusData))

                    temporaryId = entryWithTempId.temporaryId
                    pumpSyncStorage.removeBolusWithTemporaryId(temporaryId)
                    //type = entryWithTempId.bolusType
                }
            }

            if (temporaryId != null) {
                val result = runBlocking {
                    pumpSync.syncBolusWithTempId(
                        timestamp = tryToGetByLocalTime(bolus.atechDateTime),
                        amount = PumpInsulin(deliveredAmount),
                        temporaryId = temporaryId,
                        type = null,
                        pumpId = bolus.pumpId,
                        pumpType = medtronicPumpStatus.pumpType,
                        pumpSerial = medtronicPumpStatus.serialNumber
                    )
                }

                aapsLogger.debug(
                    LTag.PUMP, String.format(
                        Locale.ENGLISH, "syncBolusWithTempId [date=%d, temporaryId=%d, pumpId=%d, insulin=%.2f, pumpSerial=%s] - Result: %b",
                        bolus.atechDateTime, temporaryId, bolus.pumpId, deliveredAmount,
                        medtronicPumpStatus.serialNumber, result
                    )
                )
            } else {
                val result = runBlocking {
                    pumpSync.syncBolusWithPumpId(
                        timestamp = tryToGetByLocalTime(bolus.atechDateTime),
                        amount = PumpInsulin(deliveredAmount),
                        type = null,
                        pumpId = bolus.pumpId,
                        pumpType = medtronicPumpStatus.pumpType,
                        pumpSerial = medtronicPumpStatus.serialNumber
                    )
                }

                aapsLogger.debug(
                    LTag.PUMP, String.format(
                        Locale.ENGLISH, "syncBolusWithPumpId [date=%d, pumpId=%d, insulin=%.2f, pumpSerial=%s] - Result: %b",
                        bolus.atechDateTime, bolus.pumpId, deliveredAmount,
                        medtronicPumpStatus.serialNumber, result
                    )
                )
            }

            addCarbs(bolus)
        }
    }

    private fun addExtendedBolus(bolus: PumpHistoryEntry, bolusDTO: BolusDTO, isMultiwave: Boolean) {
        val durationMs: Long = bolusDTO.duration * 60L * 1000L

        val result = runBlocking {
            pumpSync.syncExtendedBolusWithPumpId(
                tryToGetByLocalTime(bolus.atechDateTime),
                PumpRate(bolusDTO.deliveredAmount),
                durationMs,
                false,
                bolus.pumpId,
                medtronicPumpStatus.pumpType,
                medtronicPumpStatus.serialNumber
            )
        }

        aapsLogger.debug(
            LTag.PUMP, String.format(
                Locale.ENGLISH, "syncExtendedBolusWithPumpId [date=%d, amount=%.2f, duration=%d, pumpId=%d, pumpSerial=%s, multiwave=%b] - Result: %b",
                bolus.atechDateTime, bolusDTO.deliveredAmount, bolusDTO.duration, bolus.pumpId,
                medtronicPumpStatus.serialNumber, isMultiwave, result
            )
        )
    }

    private fun addCarbs(bolus: PumpHistoryEntry) {
        if (bolus.containsDecodedData("Estimate")) {
            val bolusWizard = bolus.decodedData["Estimate"] as BolusWizardDTO

            pumpSyncStorage.addCarbs(
                PumpDbEntryCarbs(
                    tryToGetByLocalTime(bolus.atechDateTime),
                    bolusWizard.carbs.toDouble(),
                    medtronicPumpStatus.pumpType,
                    medtronicPumpStatus.serialNumber,
                    bolus.pumpId
                )
            )
        }
    }

    private fun processTBREntries(entryList: MutableList<PumpHistoryEntry>) {
        entryList.reverse()
        val tbr = entryList[0].getDecodedDataEntry("Object") as TempBasalPair
//        var readOldItem = false

        val oneMoreEntryFromHistory = getOneMoreEntryFromHistory(PumpHistoryEntryType.TempBasalCombined, before = entryList[0].atechDateTime)
        // A TBR from an earlier read, added again only to be limited by what follows it. It was synced then.
        var alreadySynced: PumpHistoryEntry? = null

        if (tbr.isCancelTBR) { // if we have cancel we need to limit previous TBR with this cancel
            if (oneMoreEntryFromHistory != null) {
                entryList.add(0, oneMoreEntryFromHistory)
                alreadySynced = oneMoreEntryFromHistory
            } else {
                entryList.removeAt(0)
            }
        } else {
            if (oneMoreEntryFromHistory != null) {
                val tbrPrev = oneMoreEntryFromHistory.getDecodedDataEntry("Object") as TempBasalPair
                if (tbrPrev.isZeroTBR) {  // if we had Zero TBR in last previous TBR, then we need to limit it, so we need to process it too
                    entryList.add(0, oneMoreEntryFromHistory)
                    alreadySynced = oneMoreEntryFromHistory
                }
            }
        }

        val tbrRecords = pumpSyncStorage.getTBRs()

        val processList: MutableList<TempBasalProcessDTO> = createTBRProcessList(entryList)
        // The TBR that was synced before takes no entry and goes the pumpId path. Its own temp-id entry is gone, and
        // the match by time took the entry of the next TBR and wrote this TBR into that row (#5271).
        val tempIdEntries = pairWithTempIdEntries(
            records = processList.filter { it.itemOne !== alreadySynced },
            entries = tbrRecords,
            timeOf = { tbr -> localTimeOf(tbr.itemOne) },
            sameValue = { tbr, entry -> tbr.itemOneTbr?.let { abs(entry.rate - it.insulinRate) < SAME_VALUE_TOLERANCE } == true }
        )

        if (processList.isNotEmpty()) {
            for (tempBasalProcessDTO in processList) {

                aapsLogger.debug(LTag.PUMP, "DD: tempBasalProcessDTO: " + tempBasalProcessDTO.toTreatmentString())
                //aapsLogger.debug(LTag.PUMP, "DD: tempBasalProcessDTO.itemOne: " + gson.toJson(tempBasalProcessDTO.itemOne))
                //aapsLogger.debug(LTag.PUMP, "DD: tempBasalProcessDTO.itemTwo: " + (if (tempBasalProcessDTO.itemTwo == null) "null" else gson.toJson(tempBasalProcessDTO.itemTwo!!)))

                val entryWithTempId = tempIdEntries[tempBasalProcessDTO]

                aapsLogger.debug(LTag.PUMP, "DD: entryWithTempId: " + (entryWithTempId?.toString() ?: "null"))

                val tbrEntry = tempBasalProcessDTO.itemOneTbr

                aapsLogger.debug(LTag.PUMP, String.format("DD: tbrEntry=%s, tempBasalProcessDTO=%s", gson.toJson(tbrEntry), gson.toJson(tempBasalProcessDTO)))

                if (entryWithTempId != null) {

                    if (tbrEntry != null) {
                        aapsLogger.debug(
                            LTag.PUMP, "DD: tempIdEntry=${entryWithTempId}, tbrEntry=${tbrEntry}, " +
                                "tempBasalProcessDTO=${tempBasalProcessDTO}, " +
                                "pumpType=${medtronicPumpStatus.pumpType}, serial=${medtronicPumpStatus.serialNumber}"
                        )

                        aapsLogger.debug(
                            LTag.PUMP, "syncTemporaryBasalWithTempId " +
                                "[date=${tempBasalProcessDTO.atechDateTime}, dateProcess=${tryToGetByLocalTime(tempBasalProcessDTO.atechDateTime)},  " +
                                "tbrEntry.insulinRate=${tbrEntry.insulinRate}, " +
                                "duration=${tempBasalProcessDTO.durationAsSeconds} s, " +
                                "isAbsolute=${!tbrEntry.isPercent}, temporaryId=${entryWithTempId.temporaryId}, " +
                                "pumpId=${tempBasalProcessDTO.pumpId}, pumpType=${medtronicPumpStatus.pumpType}, " +
                                "pumpSerial=${medtronicPumpStatus.serialNumber}]"
                        )

                        if (tempBasalProcessDTO.durationAsSeconds <= 0) {
                            notificationManager.post(NotificationId.MDT_INVALID_HISTORY_DATA, TextRef.AndroidRes(R.string.invalid_history_data), level = NotificationLevel.IMPORTANT)
                            aapsLogger.debug(LTag.PUMP, "syncTemporaryBasalWithPumpId - Skipped")
                        } else {
                            val result = runBlocking {
                                pumpSync.syncTemporaryBasalWithTempId(
                                    tryToGetByLocalTime(tempBasalProcessDTO.atechDateTime),
                                    PumpRate(tbrEntry.insulinRate),
                                    tempBasalProcessDTO.durationAsSeconds * 1000L,
                                    isAbsolute = !tbrEntry.isPercent,
                                    entryWithTempId.temporaryId,
                                    PumpSync.TemporaryBasalType.NORMAL,
                                    tempBasalProcessDTO.pumpId,
                                    medtronicPumpStatus.pumpType,
                                    medtronicPumpStatus.serialNumber
                                )
                            }

                            aapsLogger.debug(LTag.PUMP, "syncTemporaryBasalWithTempId - Result: $result")
                            if (!result) {
                                // The entry with the temporary id is not there, or it is from before the pump was
                                // registered again: AAPS used another pump meanwhile, and that ended it. A temp basal
                                // that still runs on the pump is then recorded from the registration, by pump id.
                                val fallback = runBlocking {
                                    pumpSync.syncTemporaryBasalWithPumpId(
                                        tryToGetByLocalTime(tempBasalProcessDTO.atechDateTime),
                                        PumpRate(tbrEntry.insulinRate),
                                        tempBasalProcessDTO.durationAsSeconds * 1000L,
                                        !tbrEntry.isPercent,
                                        PumpSync.TemporaryBasalType.NORMAL,
                                        tempBasalProcessDTO.pumpId,
                                        medtronicPumpStatus.pumpType,
                                        medtronicPumpStatus.serialNumber
                                    )
                                }
                                aapsLogger.debug(LTag.PUMP, "syncTemporaryBasalWithPumpId (no entry with the temporary id) - Result: $fallback")
                            }
                        }

                        pumpSyncStorage.removeTemporaryBasalWithTemporaryId(entryWithTempId.temporaryId)

                        entryWithTempId.pumpId = tempBasalProcessDTO.pumpId
                        entryWithTempId.date = tryToGetByLocalTime(tempBasalProcessDTO.atechDateTime)
                        // The length from history: with the planned one, an ended temp basal was taken as running.
                        entryWithTempId.durationInSeconds = tempBasalProcessDTO.durationAsSeconds

                        if (isTBRActive(entryWithTempId)) {
                            medtronicPumpStatus.runningTBR = entryWithTempId
                        }
                    } else {
                        aapsLogger.warn(LTag.PUMP, "tbrEntry (itemOne) is null, shouldn't be.")
                    }

                } else {

                    if (tbrEntry != null) {

                        aapsLogger.debug(
                            LTag.PUMP, "syncTemporaryBasalWithPumpId [date=${tempBasalProcessDTO.atechDateTime}, " +
                                "pumpId=${tempBasalProcessDTO.pumpId}, rate=${tbrEntry.insulinRate} U, " +
                                "duration=${tempBasalProcessDTO.durationAsSeconds} s, pumpSerial=${medtronicPumpStatus.serialNumber}]"
                        )

                        if (tempBasalProcessDTO.durationAsSeconds <= 0) {
                            notificationManager.post(NotificationId.MDT_INVALID_HISTORY_DATA, TextRef.AndroidRes(R.string.invalid_history_data), level = NotificationLevel.IMPORTANT)
                            aapsLogger.debug(LTag.PUMP, "syncTemporaryBasalWithPumpId - Skipped")
                        } else {
                            val result = runBlocking {
                                pumpSync.syncTemporaryBasalWithPumpId(
                                    tryToGetByLocalTime(tempBasalProcessDTO.atechDateTime),
                                    PumpRate(tbrEntry.insulinRate),
                                    tempBasalProcessDTO.durationAsSeconds * 1000L,
                                    !tbrEntry.isPercent,
                                    PumpSync.TemporaryBasalType.NORMAL,
                                    tempBasalProcessDTO.pumpId,
                                    medtronicPumpStatus.pumpType,
                                    medtronicPumpStatus.serialNumber
                                )
                            }

                            aapsLogger.debug(LTag.PUMP, "syncTemporaryBasalWithPumpId - Result: $result")
                        }

                        if (medtronicPumpStatus.runningTBR != null) {
                            if (!isTBRActive(medtronicPumpStatus.runningTBR!!)) {
                                medtronicPumpStatus.runningTBR = null
                            }
                        }

                        if (isTBRActive(
                                startTimestamp = tryToGetByLocalTime(tempBasalProcessDTO.atechDateTime),
                                durationSeconds = tempBasalProcessDTO.durationAsSeconds
                            )
                        ) {
                            if (medtronicPumpStatus.runningTBR == null) {
                                medtronicPumpStatus.runningTBR = PumpDbEntryTBR(
                                    temporaryId = 0L,
                                    date = tryToGetByLocalTime(tempBasalProcessDTO.atechDateTime),
                                    pumpType = medtronicPumpStatus.pumpType,
                                    serialNumber = medtronicPumpStatus.serialNumber,
                                    rate = tbrEntry.insulinRate,
                                    isAbsolute = !tbrEntry.isPercent,
                                    durationInSeconds = tempBasalProcessDTO.durationAsSeconds,
                                    tbrType = PumpSync.TemporaryBasalType.NORMAL,
                                    pumpId = tempBasalProcessDTO.pumpId
                                )
                            }
                        }
                    } else {
                        aapsLogger.warn(LTag.PUMP, "tbrEntry (itemOne) is null, shouldn't be.")
                    }
                }
            } // for
        } // collection
    }

    fun createTBRProcessList(entryList: MutableList<PumpHistoryEntry>): MutableList<TempBasalProcessDTO> {

        aapsLogger.debug(LTag.PUMP, "${ProcessHistoryRecord.TBR.description}  List (before filter): ${gson.toJson(entryList)}")

        var processDTO: TempBasalProcessDTO? = null
        val processList: MutableList<TempBasalProcessDTO> = mutableListOf()
        for (treatment in entryList) {
            val tbr2 = treatment.getDecodedDataEntry("Object") as TempBasalPair
            if (tbr2.isCancelTBR) {
                if (processDTO != null) {
                    processDTO.itemTwo = treatment
                } else {
                    aapsLogger.warn(LTag.PUMP, "processDTO was null - shouldn't happen, ignoring item. ItemTwo=$treatment")
                }
            } else {
                if (processDTO != null) {
                    processList.add(processDTO)
                }
                processDTO = TempBasalProcessDTO(
                    itemOne = treatment,
                    aapsLogger = aapsLogger,
                    objectType = TempBasalProcessDTO.ObjectType.TemporaryBasal
                )
            }
        }
        if (processDTO != null) {
            processList.add(processDTO)
        }

        var previousItem: TempBasalProcessDTO? = null
        val removalList: MutableList<TempBasalProcessDTO> = arrayListOf()

        // fix for Zero TBRs
        for (tempBasalProcessDTO in processList) {
            if (previousItem != null) {

                val pheEnd = PumpHistoryEntry()
                pheEnd.atechDateTime = DateTimeUtil.getATDWithAddedSeconds(tempBasalProcessDTO.itemOne.atechDateTime, -2)
                pheEnd.addDecodedData("Object", TempBasalPair(0.0, false, 0))

                val initialDuration = previousItem.durationAsSeconds

                previousItem.itemTwo = pheEnd

                if (previousItem.durationAsSeconds <= 0) {
                    // if we have duration of 0 or less, then we have invalid entry which needs to be removed
                    removalList.add(previousItem)
                } else if (previousItem.durationAsSeconds > initialDuration) {
                    // if duration with last item is longer than planned TBR duration we remove previous item and leave original duration
                    previousItem.itemTwo = null
                }

                previousItem = null
            }
            if (tempBasalProcessDTO.itemOneTbr!!.isZeroTBR && tempBasalProcessDTO.itemTwo == null) {
                previousItem = tempBasalProcessDTO
            }
        }

        // removing previously tagged item
        if (removalList.isNotEmpty()) {
            for (tempBasalProcessDTO in removalList) {
                processList.remove(tempBasalProcessDTO)
            }
        }

        // TODO this solution needs to be overworked, commenting out for now
        // val suspendList = getFilteredItems(newHistory,  //
        //                                      setOf(PumpHistoryEntryType.SuspendPump))
        //
        // val stopList : MutableList<PumpHistoryEntry> = mutableListOf()
        // stopList.addAll(suspendList);
        // stopList.addAll(rewindList);
        //
        // // TODO remove see if rewind items, need to fix any of current tempBasalProcessDTO items (bug 1724)
        // if (rewindList.isNotEmpty()) {
        //     for (rewindEntry in rewindList) {
        //         for (tempBasalProcessDTO in processList) {
        //             if (tempBasalProcessDTO.itemTwo==null) {
        //                 val endTime: Long = DateTimeUtil.getATDWithAddedMinutes(tempBasalProcessDTO.itemOne.atechDateTime, tempBasalProcessDTO.itemOneTbr!!.durationMinutes)
        //
        //                 if ((rewindEntry.atechDateTime > tempBasalProcessDTO.itemOne.atechDateTime) &&
        //                     (rewindEntry.atechDateTime < endTime)) {
        //                     tempBasalProcessDTO.itemTwo = rewindEntry
        //                     continue
        //                 }
        //             }
        //         }
        //     }
        // }
        //
        // // see if have rewind/stop items that need to fix any of current tempBasalProcessDTO items (bug 1724)
        // if (stopList.isNotEmpty()) {
        //     for (tempBasalProcessDTO in processList) {
        //         if (tempBasalProcessDTO.itemTwo==null) {
        //             val endTime: Long = DateTimeUtil.getATDWithAddedMinutes(tempBasalProcessDTO.itemOne.atechDateTime, tempBasalProcessDTO.itemOneTbr!!.durationMinutes)
        //
        //             val findNearestEntry = findNearestEntry(tempBasalProcessDTO.itemOne.atechDateTime, endTime, stopList);
        //
        //             if (findNearestEntry!=null) {
        //                 tempBasalProcessDTO.itemTwo = findNearestEntry
        //                 stopList.remove(findNearestEntry)
        //             }
        //         }
        //     }
        // }

        return processList
    }

    fun isTBRActive(dbEntry: PumpDbEntryTBR): Boolean {
        return isTBRActive(
            startTimestamp = dbEntry.date,
            durationSeconds = dbEntry.durationInSeconds
        )
    }

    private fun isTBRActive(startTimestamp: Long, durationSeconds: Int): Boolean {
        val endDate = startTimestamp + (durationSeconds * 1000)

        return (endDate > System.currentTimeMillis())
    }

    /**
     * Ends the temp basal that AAPS has running, after the pump stopped it at [now]: by a cancel, or by a
     * new temp basal that replaced it. It only ends a temp basal that runs at [now], so it never makes one
     * longer.
     *
     * The cancel used to end [MedtronicPumpStatus.runningTBR], the last temp basal read from history.
     * When AAPS had set a newer one since, the older one was made longer than it ran, and the one that
     * really ran stayed open in AAPS until the next history read.
     */
    suspend fun endRunningTbr(now: Long) {
        val fromHistory = medtronicPumpStatus.runningTBR
        // The pump does not run that one any more.
        medtronicPumpStatus.runningTBR = null

        val running = pumpSync.expectedPumpState().temporaryBasal ?: return

        // Set by AAPS and not yet found in pump history, so it has only a temporary id. Its entry stays in
        // storage: the next history read still gives it the pump id and the end time from the pump.
        val pending = pumpSyncStorage.getTBRs().firstOrNull { it.date == running.timestamp }
        if (pending != null) {
            val result = pumpSync.syncTemporaryBasalWithTempId(
                timestamp = pending.date,
                rate = PumpRate(pending.rate),
                duration = now - pending.date,
                isAbsolute = pending.isAbsolute,
                temporaryId = pending.temporaryId,
                type = pending.tbrType,
                pumpId = null,
                pumpType = pending.pumpType,
                pumpSerial = pending.serialNumber
            )
            aapsLogger.debug(LTag.PUMP, "endRunningTbr: syncTemporaryBasalWithTempId [date=${pending.date}, temporaryId=${pending.temporaryId}, duration=${now - pending.date} ms] - Result: $result")
            return
        }

        // Already read from pump history, so it has a pump id.
        val pumpId = fromHistory?.pumpId
        if (fromHistory == null || pumpId == null || pumpId != running.pumpId) {
            aapsLogger.info(LTag.PUMP, "endRunningTbr: the temp basal from ${running.timestamp} is not known to the driver. The next history read ends it.")
            return
        }
        val result = pumpSync.syncTemporaryBasalWithPumpId(
            timestamp = running.timestamp,
            rate = PumpRate(fromHistory.rate),
            duration = now - running.timestamp,
            isAbsolute = fromHistory.isAbsolute,
            type = fromHistory.tbrType,
            pumpId = pumpId,
            pumpType = fromHistory.pumpType,
            pumpSerial = fromHistory.serialNumber
        )
        aapsLogger.debug(LTag.PUMP, "endRunningTbr: syncTemporaryBasalWithPumpId [date=${running.timestamp}, pumpId=$pumpId, duration=${now - running.timestamp} ms] - Result: $result")
    }

    private class TempIdCandidate<R, E>(val record: R, val entry: E, val sameValue: Boolean, val timeDiff: Long)

    /**
     * Pairs the records read from pump history (TBRs or boluses) with the temp-id entries AAPS stored when it sent
     * them to the pump. The pairs that fit best are taken first: the same rate or amount before a different one (the
     * pump may round, so a different value can still be the right entry), then the smaller time difference. An entry
     * 2 minutes away or more is not taken. A record without a pair goes the pumpId path.
     *
     * Looking at one record at a time failed in three ways. Two entries close together, or two that were both more
     * than a minute away, gave no entry at all: the record got a new row and its temp-id row stayed as it was, so two
     * basals overlapped (#1724) or a bolus was there twice. And a TBR set on the pump itself, which has no entry, took
     * the entry of a TBR that AAPS set less than 2 minutes later (#5271).
     */
    private fun <R, E : PumpDbEntry> pairWithTempIdEntries(
        records: List<R>,
        entries: List<E>,
        timeOf: (R) -> Long,
        sameValue: (R, E) -> Boolean
    ): Map<R, E> {
        val candidates = records.flatMap { record ->
            val time = timeOf(record)
            entries.mapNotNull { entry ->
                val timeDiff = abs(entry.date - time)
                if (timeDiff >= MAX_TEMP_ID_DISTANCE) null
                else TempIdCandidate(record, entry, sameValue(record, entry), timeDiff)
            }
        }.sortedWith(compareBy({ !it.sameValue }, { it.timeDiff }))

        // By identity: history entries are equal when their content is, and two records must not share a pair.
        val matches = IdentityHashMap<R, E>()
        val usedEntries = mutableSetOf<Long>()
        for (candidate in candidates) {
            if (matches.containsKey(candidate.record) || candidate.entry.temporaryId in usedEntries) continue
            matches[candidate.record] = candidate.entry
            usedEntries.add(candidate.entry.temporaryId)
        }
        return matches
    }

    /** The time of a pump history entry on the phone clock. */
    private fun localTimeOf(entry: PumpHistoryEntry): Long {
        val time = DateTimeUtil.toMillisFromATD(entry.atechDateTime)
        // pumpTime should never be null, but it can theoretically happen if reading of time from pump fails
        return pumpTime?.let { time + it.timeDifference * 1000 } ?: time
    }

    private fun processSuspends(tempBasalProcessList: List<TempBasalProcessDTO>) {
        for (tempBasalProcess in tempBasalProcessList) {

            aapsLogger.debug(
                LTag.PUMP, "processSuspends::syncTemporaryBasalWithPumpId [date=${tempBasalProcess.itemOne.atechDateTime}, " +
                    "rate=0.0, duration=${tempBasalProcess.durationAsSeconds} s, type=${PumpSync.TemporaryBasalType.PUMP_SUSPEND}, " +
                    "pumpId=${tempBasalProcess.itemOne.pumpId}, " +
                    "pumpSerial=${medtronicPumpStatus.serialNumber}]"
            )

            if (tempBasalProcess.durationAsSeconds <= 0) {
                notificationManager.post(NotificationId.MDT_INVALID_HISTORY_DATA, TextRef.AndroidRes(R.string.invalid_history_data), level = NotificationLevel.IMPORTANT)
                aapsLogger.debug(LTag.PUMP, "syncTemporaryBasalWithPumpId - Skipped")
            } else {
                val result = runBlocking {
                    pumpSync.syncTemporaryBasalWithPumpId(
                        tryToGetByLocalTime(tempBasalProcess.itemOne.atechDateTime),
                        PumpRate(0.0),
                        tempBasalProcess.durationAsSeconds * 1000L,
                        true,
                        PumpSync.TemporaryBasalType.PUMP_SUSPEND,
                        tempBasalProcess.itemOne.pumpId,
                        medtronicPumpStatus.pumpType,
                        medtronicPumpStatus.serialNumber
                    )
                }

                aapsLogger.debug(LTag.PUMP, "syncTemporaryBasalWithPumpId: Result: $result")
            }
        }
    }

    // suspend/resume
    // no_delivery/prime & rewind/prime
    private fun getSuspendRecords(): MutableList<TempBasalProcessDTO> {
        val outList: MutableList<TempBasalProcessDTO> = mutableListOf()

        // suspend/resume
        outList.addAll(getSuspendResumeRecordsList())
        // no_delivery/prime & rewind/prime
        outList.addAll(getNoDeliveryRewindPrimeRecordsList())
        return outList
    }

    private fun getSuspendResumeRecordsList(): List<TempBasalProcessDTO> {
        val filteredItems = getFilteredItems(
            newHistory,  //
            setOf(PumpHistoryEntryType.SuspendPump, PumpHistoryEntryType.ResumePump)
        )

        aapsLogger.debug(LTag.PUMP, "SuspendResume Records: $filteredItems")

        val outList: MutableList<TempBasalProcessDTO> = mutableListOf()
        if (filteredItems.isNotEmpty()) {
            val filtered2Items: MutableList<PumpHistoryEntry> = mutableListOf()
            if (filteredItems.size % 2 == 0 && filteredItems[0].entryType === PumpHistoryEntryType.ResumePump) {
                // full resume suspends (S R S R)
                filtered2Items.addAll(filteredItems)
            } else if (filteredItems.size % 2 == 0 && filteredItems[0].entryType === PumpHistoryEntryType.SuspendPump) {
                // not full suspends, need to retrieve one more record and discard first one (R S R S) -> ([S] R S R [xS])
                filteredItems.removeAt(0)
                // Newest first, so the last one is the oldest new entry
                val oneMoreEntryFromHistory = getOneMoreEntryFromHistory(PumpHistoryEntryType.SuspendPump, before = filteredItems.last().atechDateTime)
                if (oneMoreEntryFromHistory != null) {
                    filteredItems.add(oneMoreEntryFromHistory)
                } else {
                    filteredItems.removeAt(filteredItems.size - 1) // remove last (unpaired R)
                }
                filtered2Items.addAll(filteredItems)
            } else {
                if (filteredItems[0].entryType === PumpHistoryEntryType.ResumePump) {
                    // get one more from history (R S R) -> ([S] R S R)
                    val oneMoreEntryFromHistory = getOneMoreEntryFromHistory(PumpHistoryEntryType.SuspendPump, before = filteredItems.last().atechDateTime)
                    if (oneMoreEntryFromHistory != null) {
                        filteredItems.add(oneMoreEntryFromHistory)
                    } else {
                        filteredItems.removeAt(filteredItems.size - 1) // remove last (unpaired R)
                    }
                    filtered2Items.addAll(filteredItems)
                } else {
                    // remove last and have paired items
                    filteredItems.removeAt(0)
                    filtered2Items.addAll(filteredItems)
                }
            }
            if (filtered2Items.isNotEmpty()) {
                sort(filtered2Items)
                filtered2Items.reverse()
                var i = 0
                while (i < filtered2Items.size) {
                    val tbrProcess = TempBasalProcessDTO(
                        itemOne = filtered2Items[i],
                        aapsLogger = aapsLogger,
                        objectType = TempBasalProcessDTO.ObjectType.Suspend
                    )

                    tbrProcess.itemTwo = filtered2Items[i + 1]

                    if (tbrProcess.itemTwo != null)
                        outList.add(tbrProcess)

                    i += 2
                }
            }
        }
        return outList
    }

    private fun getNoDeliveryRewindPrimeRecordsList(): List<TempBasalProcessDTO> {
        val primeItems: MutableList<PumpHistoryEntry> = getFilteredItems(
            newHistory,  //
            setOf(PumpHistoryEntryType.Prime)
        )

        aapsLogger.debug(LTag.PUMP, "Prime Records: $primeItems")

        val outList: MutableList<TempBasalProcessDTO> = ArrayList()
        if (primeItems.isEmpty()) return outList
        val filteredItems: MutableList<PumpHistoryEntry> = getFilteredItems(
            newHistory,  //
            setOf(
                PumpHistoryEntryType.Prime,
                PumpHistoryEntryType.Rewind,
                PumpHistoryEntryType.NoDeliveryAlarm,
                PumpHistoryEntryType.Bolus,
                PumpHistoryEntryType.TempBasalCombined
            )
        )

        aapsLogger.debug(LTag.PUMP, "Filtered Records: $filteredItems")

        val tempData: MutableList<PumpHistoryEntry> = mutableListOf()
        var startedItems = false
        var finishedItems = false
        for (filteredItem in filteredItems) {
            if (filteredItem.entryType === PumpHistoryEntryType.Prime) {
                startedItems = true
            }
            if (startedItems) {
                if (filteredItem.entryType === PumpHistoryEntryType.Bolus ||
                    filteredItem.entryType === PumpHistoryEntryType.TempBasalCombined
                ) {
                    finishedItems = true
                    break
                }
                tempData.add(filteredItem)
            }
        }
        if (!finishedItems) {
            val filteredItemsOld: MutableList<PumpHistoryEntry> = getFilteredItems(
                allHistory,  //
                setOf(
                    PumpHistoryEntryType.Rewind,
                    PumpHistoryEntryType.NoDeliveryAlarm,
                    PumpHistoryEntryType.Bolus,
                    PumpHistoryEntryType.TempBasalCombined
                )
            )
            for (filteredItem in filteredItemsOld) {
                if (filteredItem.entryType === PumpHistoryEntryType.Bolus ||
                    filteredItem.entryType === PumpHistoryEntryType.TempBasalCombined
                ) {
                    finishedItems = true
                    break
                }
                tempData.add(filteredItem)
            }
        }
        if (!finishedItems) {
            showLogs("NoDeliveryRewindPrimeRecords: Not finished Items: ", gson.toJson(tempData))
            return outList
        }
        showLogs("NoDeliveryRewindPrimeRecords: Records to evaluate: ", gson.toJson(tempData))
        var items: MutableList<PumpHistoryEntry> = getFilteredItems(tempData, PumpHistoryEntryType.Prime)
        val itemTwo = items[0]

        items = getFilteredItems(tempData, PumpHistoryEntryType.NoDeliveryAlarm)
        if (items.isNotEmpty()) {
            val tbrProcess = TempBasalProcessDTO(
                itemOne = items[items.size - 1],
                aapsLogger = aapsLogger,
                objectType = TempBasalProcessDTO.ObjectType.Suspend
            )

            tbrProcess.itemTwo = itemTwo

            if (tbrProcess.itemTwo != null)
                outList.add(tbrProcess)

            return outList
        }

        items = getFilteredItems(tempData, PumpHistoryEntryType.Rewind)
        if (items.isNotEmpty()) {
            val tbrProcess = TempBasalProcessDTO(
                itemOne = items[0],
                aapsLogger = aapsLogger,
                objectType = TempBasalProcessDTO.ObjectType.Suspend
            )

            tbrProcess.itemTwo = itemTwo

            if (tbrProcess.itemTwo != null)
                outList.add(tbrProcess)

            return outList
        }

        return outList
    }

    /**
     * The newest entry of [entryType] from earlier reads that is older than [before], the oldest new entry: the one that
     * new entry ends. The newest of all is not always it, because a read can bring entries that are older than ones an
     * earlier read already processed. A temp basal was then ended by a cancel from before its start, which gave a
     * negative length and the "Invalid pump history data" notice, again and again on a 712 (#3755). A suspend was paired
     * with the wrong resume, and AAPS recorded the pump as stopped while it was running.
     */
    private fun getOneMoreEntryFromHistory(entryType: PumpHistoryEntryType, before: Long): PumpHistoryEntry? =
        getFilteredItems(allHistory, entryType).filter { it.atechDateTime < before }.maxByOrNull { it.atechDateTime }

    private fun filterTDDs(tdds: MutableList<PumpHistoryEntry>): MutableList<PumpHistoryEntry> {
        val tddsOut: MutableList<PumpHistoryEntry> = mutableListOf()
        for (tdd in tdds) {
            if (tdd.entryType !== PumpHistoryEntryType.EndResultTotals) {
                tddsOut.add(tdd)
            }
        }
        return if (tddsOut.isEmpty()) tdds else tddsOut
    }

    private fun tryToGetByLocalTime(aTechDateTime: Long): Long {
        return DateTimeUtil.toMillisFromATD(aTechDateTime)
    }

    private fun getTDDType(): PumpHistoryEntryType {
        return if (!medtronicUtil.isModelSet) {
            PumpHistoryEntryType.EndResultTotals
        } else when (medtronicUtil.medtronicPumpModel) {
            MedtronicDeviceType.Medtronic_515,
            MedtronicDeviceType.Medtronic_715     -> PumpHistoryEntryType.DailyTotals515

            MedtronicDeviceType.Medtronic_522,
            MedtronicDeviceType.Medtronic_722     -> PumpHistoryEntryType.DailyTotals522

            MedtronicDeviceType.Medtronic_523_Revel,
            MedtronicDeviceType.Medtronic_723_Revel,
            MedtronicDeviceType.Medtronic_554_Veo,
            MedtronicDeviceType.Medtronic_754_Veo -> PumpHistoryEntryType.DailyTotals523

            else                                  -> {
                PumpHistoryEntryType.EndResultTotals
            }
        }
    }

    fun hasBasalProfileChanged(): Boolean {
        val filteredItems: List<PumpHistoryEntry?> = getFilteredItems(PumpHistoryEntryType.ChangeBasalProfile_NewProfile)
        aapsLogger.debug(LTag.PUMP, "hasBasalProfileChanged. Items: " + gson.toJson(filteredItems))
        return filteredItems.isNotEmpty()
    }

    fun processLastBasalProfileChange(pumpType: PumpModel, mdtPumpStatus: MedtronicPumpStatus) {
        val filteredItems: List<PumpHistoryEntry> = getFilteredItems(PumpHistoryEntryType.ChangeBasalProfile_NewProfile)
        aapsLogger.debug(LTag.PUMP, "processLastBasalProfileChange. Items: $filteredItems")
        var newProfile: PumpHistoryEntry? = null
        var lastDate: Long? = null
        if (filteredItems.size == 1) {
            newProfile = filteredItems[0]
        } else if (filteredItems.size > 1) {
            for (filteredItem in filteredItems) {
                if (lastDate == null || lastDate < filteredItem.atechDateTime) {
                    newProfile = filteredItem
                    lastDate = newProfile.atechDateTime
                }
            }
        }
        if (newProfile != null) {
            aapsLogger.debug(LTag.PUMP, "processLastBasalProfileChange. item found, setting new basalProfileLocally: $newProfile")
            val basalProfile = newProfile.decodedData["Object"] as BasalProfile
            mdtPumpStatus.basalsByHour = basalProfile.getProfilesByHour(pumpType)
        }
    }

    fun hasPumpTimeChanged(): Boolean {
        return getStateFromFilteredList(
            setOf(
                PumpHistoryEntryType.NewTimeSet,  //
                PumpHistoryEntryType.ChangeTime
            )
        )
    }

    fun setIsInInit(init: Boolean) {
        isInit = init
    }

    // HELPER METHODS
    private fun sort(list: MutableList<PumpHistoryEntry>) {
        list.sortWith(PumpHistoryEntry.Comparator())
    }

    private fun preProcessTBRs(tbrsInput: MutableList<PumpHistoryEntry>): MutableList<PumpHistoryEntry> {
        val tbrs: MutableList<PumpHistoryEntry> = mutableListOf()
        val map: MutableMap<String, PumpHistoryEntry> = HashMap()
        for (pumpHistoryEntry in tbrsInput) {
            if (map.containsKey(pumpHistoryEntry.dt)) {
                medtronicPumpHistoryDecoder.decodeTempBasal(map.getValue(pumpHistoryEntry.dateTimeString), pumpHistoryEntry)
                pumpHistoryEntry.setEntryType(medtronicUtil.medtronicPumpModel, PumpHistoryEntryType.TempBasalCombined)
                tbrs.add(pumpHistoryEntry)
                map.remove(pumpHistoryEntry.dt)
            } else {
                map[pumpHistoryEntry.dateTimeString] = pumpHistoryEntry
            }
        }
        return tbrs
    }

    private fun getFilteredItems(entryTypes: Set<PumpHistoryEntryType>?): MutableList<PumpHistoryEntry> {
        return getFilteredItems(newHistory, entryTypes)
    }

    private fun getFilteredItems(entryType: PumpHistoryEntryType): MutableList<PumpHistoryEntry> {
        return getFilteredItems(newHistory, setOf(entryType))
    }

    private fun getStateFromFilteredList(entryTypes: Set<PumpHistoryEntryType>?): Boolean {
        return if (isInit) {
            false
        } else {
            val filteredItems: List<PumpHistoryEntry?> = getFilteredItems(entryTypes)
            aapsLogger.debug(LTag.PUMP, "Items: $filteredItems")
            filteredItems.isNotEmpty()
        }
    }

    fun getFilteredItems(inList: MutableList<PumpHistoryEntry>?, entryType: PumpHistoryEntryType): MutableList<PumpHistoryEntry> {
        return getFilteredItems(inList, setOf(entryType))
    }

    private fun getFilteredItems(inList: MutableList<PumpHistoryEntry>?, entryTypes: Set<PumpHistoryEntryType>?): MutableList<PumpHistoryEntry> {
        val outList: MutableList<PumpHistoryEntry> = mutableListOf()
        if (!inList.isNullOrEmpty()) {
            for (pumpHistoryEntry in inList) {
                if (entryTypes.isNullOrEmpty()) {
                    outList.add(pumpHistoryEntry)
                } else {
                    if (entryTypes.contains(pumpHistoryEntry.entryType)) {
                        outList.add(pumpHistoryEntry)
                    }
                }
            }
        }
        return outList
    }

    private val logPrefix: String
        get() = "MedtronicHistoryData::"

    companion object {

        /** A temp-id entry this far or more from a record in pump history is not its entry. */
        private const val MAX_TEMP_ID_DISTANCE = 2 * 60 * 1000L

        /**
         * Rates (U/h) or amounts (U) closer than this count as the same. A value can come back from the pump rounded to
         * its step, but two different values on the 0.05 step of a x22 pump are still told apart.
         */
        private const val SAME_VALUE_TOLERANCE = 0.025
    }

}
