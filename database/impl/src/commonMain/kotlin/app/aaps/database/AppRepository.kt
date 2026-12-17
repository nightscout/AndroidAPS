package app.aaps.database

import androidx.room.Transactor.SQLiteTransactionType
import androidx.room.useWriterConnection
import app.aaps.database.daos.ApsResultVariableSens
import app.aaps.database.entities.APSResult
import app.aaps.database.entities.Bolus
import app.aaps.database.entities.BolusCalculatorResult
import app.aaps.database.entities.CalibrationEntry
import app.aaps.database.entities.Carbs
import app.aaps.database.entities.DeviceStatus
import app.aaps.database.entities.EffectiveProfileSwitch
import app.aaps.database.entities.ExtendedBolus
import app.aaps.database.entities.Food
import app.aaps.database.entities.GlucoseValue
import app.aaps.database.entities.HeartRate
import app.aaps.database.entities.ProfileSwitch
import app.aaps.database.entities.RunningMode
import app.aaps.database.entities.StepsCount
import app.aaps.database.entities.TemporaryBasal
import app.aaps.database.entities.TemporaryTarget
import app.aaps.database.entities.TherapyEvent
import app.aaps.database.entities.TotalDailyDose
import app.aaps.database.entities.UserEntry
import app.aaps.database.entities.data.NewEntries
import app.aaps.database.entities.embedments.InterfaceIDs
import app.aaps.database.entities.interfaces.DBEntry
import app.aaps.database.transactions.Transaction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days

/** Module-local result of [AppRepository.vacuumDatabase]; mapped to `VacuumResult`, which explains each value. */
enum class VacuumOutcome { DONE, DONE_AFTER_TRIM, OUT_OF_MEMORY }

/**
 * The decision in [AppRepository.vacuumDatabase]: [vacuum], and if that runs out of memory, [trim] and
 * [vacuum] once more. Any other failure is thrown, and then nothing is trimmed.
 *
 * Kept apart from the database so a test can drive it. SQLite cannot be made to run out of memory on
 * purpose there: the bundled build has `DEFAULT_MEMSTATUS=0`, so `PRAGMA hard_heap_limit` is accepted
 * but never enforced.
 */
internal suspend fun vacuumOrTrim(vacuum: suspend () -> Unit, trim: suspend () -> Unit): VacuumOutcome {
    try {
        vacuum()
        return VacuumOutcome.DONE
    } catch (e: Exception) {
        if (!e.isOutOfMemory()) throw e
    }
    trim()
    return try {
        vacuum()
        VacuumOutcome.DONE_AFTER_TRIM
    } catch (e: Exception) {
        if (e.isOutOfMemory()) VacuumOutcome.OUT_OF_MEMORY else throw e
    }
}

/**
 * SQLITE_NOMEM. The bundled driver gives the code only in the text, as in the Crashlytics report this
 * was written for: "Error code: 7, message: out of memory". The comma keeps codes like 70 out.
 */
internal fun Exception.isOutOfMemory(): Boolean = message?.startsWith("Error code: 7,") == true

/**
 * Deletes the records with a timestamp before [than], one day at a time. For the tables with big rows.
 *
 * One delete needs about as much memory as the data that it deletes. Measured on a PC with a 1.1 GB
 * database: five months of APS results in one delete took about 1 GB of memory, one day at a time about
 * 30 MB, in about the same time. On a phone that can stop the whole process (#5697). Between two days
 * other writers get their turn too, which matters when the loop is running.
 *
 * Each step starts at the oldest record that is left, so a gap in the data costs nothing.
 *
 * @param oldest the timestamp of the oldest record, null when there is none
 * @param deleteOlderThan deletes the records with a timestamp before its argument and returns how many
 * @return how many records were deleted
 */
internal suspend fun deleteByDay(than: Long, oldest: suspend () -> Long?, deleteOlderThan: suspend (Long) -> Int): Int {
    var deleted = 0
    while (true) {
        val start = oldest() ?: return deleted
        if (start >= than) return deleted
        deleted += deleteOlderThan(minOf(start + 1.days.inWholeMilliseconds, than))
    }
}

/** Module-local carrier for [AppRepository.databaseMaintenanceInfo]; mapped to `DatabaseMaintenanceInfo`. */
data class DatabaseMaintenanceRaw(
    val dbSizeBytes: Long,
    val availableBytes: Long,
    val totalRows: Long,
    val deletableRows: Long,
    val changeRows: Long,
    val report: String
)

class AppRepository internal constructor(
    databaseProvider: () -> AppDatabase
) : AutoCloseable {

    // Lazily: building the Room database is real work and the graph is resolved on a plain JVM in the
    // unit tests, where nothing ever queries it. Change observers only read the flow below.
    internal val database: AppDatabase by lazy(databaseProvider)

    /**
     * Coroutine scope for Flow emissions
     * Using SupervisorJob so failures don't cancel the entire scope
     */
    private val repositoryScope = CoroutineScope(SupervisorJob() + databaseDispatcher)

    /**
     * SharedFlow for broadcasting database changes
     * - replay = 0: No replay, only new changes
     * - extraBufferCapacity = 64: Buffer fast emissions
     * - onBufferOverflow = DROP_OLDEST: Drop old events if buffer full
     */
    private val _changeFlow = MutableSharedFlow<List<DBEntry>>(
        replay = 0,
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    private val _databaseClearedFlow = MutableSharedFlow<Unit>(
        replay = 0,
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    /**
     * Observe ALL database changes as Flow
     */
    fun changeFlow(): Flow<List<DBEntry>> = _changeFlow.asSharedFlow()

    fun databaseClearedFlow(): Flow<Unit> = _databaseClearedFlow.asSharedFlow()

    /**
     * Observe database changes filtered by entity type
     * Example: repository.changesOfType<TemporaryBasal>()
     */
    inline fun <reified T : DBEntry> changesOfType(): Flow<List<T>> =
        changeFlow()
            .map { changes -> changes.filterIsInstance<T>() }
            .filter { it.isNotEmpty() }

    /**
     * Executes a transaction ignoring its result (coroutine version)
     * Uses Room's suspend withTransaction API for proper coroutine support
     * Emits the changed entries to [changeFlow] observers.
     */
    suspend fun <T> runTransactionSuspend(transaction: Transaction<T>) {
        // The COMMIT and its change-notification must be one atomic, uninterruptible unit. If the
        // caller (e.g. a WorkManager worker being stopped by Doze/standby/resource pressure) is
        // cancelled in the window between the SQLite COMMIT and the emit below, the row would be
        // durably persisted while observers (loop/overview/sync via observeChanges) never fire —
        // a silently dropped reading with no loop run. NonCancellable closes that window.
        withContext(NonCancellable) {
            val changes = mutableListOf<DBEntry>()
            database.useWriterConnection { connection ->
                connection.withTransaction(SQLiteTransactionType.IMMEDIATE) {
                    transaction.database = DelegatedAppDatabase(changes, database)
                    transaction.run()
                }
            }
            // Notify observers
            if (changes.isNotEmpty()) {
                _changeFlow.emit(changes)
            }
        }
    }

    /**
     * Executes a transaction and returns its result (coroutine version)
     * Uses Room's suspend withTransaction API for proper coroutine support
     * Emits the changed entries to [changeFlow] observers.
     */
    suspend fun <T : Any> runTransactionForResultSuspend(transaction: Transaction<T>): T =
    // The COMMIT and its change-notification must be one atomic, uninterruptible unit. If the
    // caller (e.g. a WorkManager worker being stopped by Doze/standby/resource pressure) is
    // cancelled in the window between the SQLite COMMIT and the emit below, the row would be
    // durably persisted while observers (loop/overview/sync via observeChanges) never fire —
        // a silently dropped reading with no loop run. NonCancellable closes that window.
        withContext(NonCancellable) {
            val changes = mutableListOf<DBEntry>()
            val result = database.useWriterConnection { connection ->
                connection.withTransaction(SQLiteTransactionType.IMMEDIATE) {
                    transaction.database = DelegatedAppDatabase(changes, database)
                    transaction.run()
                }
            }
            // Notify observers
            if (changes.isNotEmpty()) {
                _changeFlow.emit(changes)
            }
            result
        }

    suspend fun clearDatabases() {
        database.clearAllTablesCompat()
        repositoryScope.launch { _databaseClearedFlow.emit(Unit) }
    }

    suspend fun clearApsResults() = database.apsResultDao.deleteAllEntries()

    /**
     * Delete records with a timestamp before [than] (epoch ms).
     *
     * Device statuses have their own, much shorter limit: [DEVICE_STATUS_KEEP_DAYS] days before now.
     */
    suspend fun cleanupDatabase(than: Long, deleteTrackedChanges: Boolean): String {
        database.useWriterConnection { connection -> connection.usePrepared("PRAGMA optimize") { it.step() } }
        val removed = mutableListOf<Pair<String, Int>>()
        removed.add(Pair("APSResult", deleteApsResultsOlderThan(than)))
        removed.add(Pair("GlucoseValue", database.glucoseValueDao.deleteOlderThan(than)))
        removed.add(Pair("TherapyEvent", database.therapyEventDao.deleteOlderThan(than)))
        removed.add(Pair("TemporaryBasal", database.temporaryBasalDao.deleteOlderThan(than)))
        removed.add(Pair("ExtendedBolus", database.extendedBolusDao.deleteOlderThan(than)))
        removed.add(Pair("Bolus", database.bolusDao.deleteOlderThan(than)))
        removed.add(Pair("TotalDailyDose", database.totalDailyDoseDao.deleteOlderThan(than)))
        removed.add(Pair("Carbs", database.carbsDao.deleteOlderThan(than)))
        removed.add(Pair("TemporaryTarget", database.temporaryTargetDao.deleteOlderThan(than)))
        removed.add(Pair("BolusCalculatorResult", database.bolusCalculatorResultDao.deleteOlderThan(than)))
        // An EPS runs until the next one, so any EPS after the cut keeps the profile known: keep at least one
        if (database.effectiveProfileSwitchDao.getEffectiveProfileSwitchDataFromTime(than + 1).isNotEmpty())
            removed.add(Pair("EffectiveProfileSwitch", database.effectiveProfileSwitchDao.deleteOlderThan(than)))
        // keep at least one permanent PS
        if (database.profileSwitchDao.getProfileSwitchDataFromTime(than + 1).any { it.duration == 0L })
            removed.add(Pair("ProfileSwitch", database.profileSwitchDao.deleteOlderThan(than)))
        // keep version history database.versionChangeDao.deleteOlderThan(than)
        removed.add(Pair("UserEntry", database.userEntryDao.deleteOlderThan(than)))
        removed.add(Pair("PreferenceChange", database.preferenceChangeDao.deleteOlderThan(than)))
        // keep foods database.foodDao.deleteOlderThan(than)
        // A device status is only queued for the Nightscout upload. Nothing reads it again after that, and
        // Nightscout shows only the newest one. At about 4 kB a row, six months of them were some 300 MB
        // and helped a database grow too big for its VACUUM. Taken from the real clock, not from [than]:
        // the clock-jump limit on [than] protects treatments, and losing old statuses costs nothing.
        val deviceStatusThan = maxOf(than, Clock.System.now().toEpochMilliseconds() - DEVICE_STATUS_KEEP_DAYS.days.inWholeMilliseconds)
        removed.add(Pair("DeviceStatus", deleteDeviceStatusesOlderThan(deviceStatusThan)))
        // keep at least one permanent RM (don't delete if only expired temporaries exist within window)
        if (database.runningModeDao.getRunningModeDataFromTime(than + 1).any { it.duration == 0L })
            removed.add(Pair("RunningMode", database.runningModeDao.deleteOlderThan(than)))
        removed.add(Pair("HeartRate", database.heartRateDao.deleteOlderThan(than)))
        removed.add(Pair("StepsCount", database.stepsCountDao.deleteOlderThan(than)))

        if (deleteTrackedChanges) {
            removed.add(Pair("CHANGES APSResult", database.apsResultDao.deleteTrackedChanges()))
            removed.add(Pair("CHANGES GlucoseValue", database.glucoseValueDao.deleteTrackedChanges()))
            removed.add(Pair("CHANGES TherapyEvent", database.therapyEventDao.deleteTrackedChanges()))
            removed.add(Pair("CHANGES TemporaryBasal", database.temporaryBasalDao.deleteTrackedChanges()))
            removed.add(Pair("CHANGES Bolus", database.bolusDao.deleteTrackedChanges()))
            removed.add(Pair("CHANGES ExtendedBolus", database.extendedBolusDao.deleteTrackedChanges()))
            removed.add(Pair("CHANGES TotalDailyDose", database.totalDailyDoseDao.deleteTrackedChanges()))
            removed.add(Pair("CHANGES Carbs", database.carbsDao.deleteTrackedChanges()))
            removed.add(Pair("CHANGES TemporaryTarget", database.temporaryTargetDao.deleteTrackedChanges()))
            removed.add(Pair("CHANGES BolusCalculatorResult", database.bolusCalculatorResultDao.deleteTrackedChanges()))
            removed.add(Pair("CHANGES EffectiveProfileSwitch", database.effectiveProfileSwitchDao.deleteTrackedChanges()))
            removed.add(Pair("CHANGES ProfileSwitch", database.profileSwitchDao.deleteTrackedChanges()))
            // keep food database.foodDao.deleteHistory()
            removed.add(Pair("CHANGES RunningMode", database.runningModeDao.deleteTrackedChanges()))
            removed.add(Pair("CHANGES HeartRate", database.heartRateDao.deleteTrackedChanges()))
            removed.add(Pair("CHANGES StepsCount", database.stepsCountDao.deleteTrackedChanges()))
        }
        val ret = StringBuilder()
        removed
            .filter { it.second > 0 }
            .forEach { ret.appendLine(it.first + " " + it.second) }
        // VACUUM is intentionally NOT run here. It is memory heavy and crashed (SQLITE_NOMEM) when
        // it overlapped live DB activity; defragmenting VACUUM now runs only at startup while the
        // DB is quiescent (see vacuumDatabase / MainApp.vacuumDatabaseIfDue).
        database.useWriterConnection { connection -> connection.usePrepared("PRAGMA wal_checkpoint(TRUNCATE)") { it.step() } }
        return ret.toString()
    }

    /**
     * Full VACUUM: defragments the DB file and returns free pages to the OS. Heavy and memory
     * intensive, so call only when nothing else is using the DB (e.g. at app startup before
     * plugins/loop/sync start). [cleanupDatabase] only deletes; this reclaims and defragments.
     * May throw if the DB is busy/locked; callers must handle that and treat only a clean return
     * as success.
     *
     * ## The database must fit in memory
     *
     * The bundled SQLite is built with `SQLITE_TEMP_STORE=3`, so VACUUM always builds its copy of the
     * database in memory, and `PRAGMA temp_store` cannot change that. Nearly all of a big database is
     * APS results: about 20 kB a row, so six months of a 5 minute loop are about 1 GB. A 1.6 GB
     * database ran out of memory. With a 1.2 GB one the whole process died. Nothing was thrown, so no
     * code here could make room, and the next try a month later would have died the same way (#5697).
     *
     * So APS results older than [VACUUM_KEEP_DAYS] days are deleted before every VACUUM, not only after
     * a failure. Only the history browser reads results that old.
     *
     * If VACUUM still runs out of memory, APS results older than [VACUUM_TRIM_KEEP_DAYS] days and device
     * statuses older than [DEVICE_STATUS_KEEP_DAYS] days are deleted, and it is tried once more.
     */
    suspend fun vacuumDatabase(): VacuumOutcome {
        deleteOldApsResults(VACUUM_KEEP_DAYS)
        return vacuumOrTrim(vacuum = ::vacuum, trim = ::trimForVacuum)
    }

    private suspend fun vacuum() {
        database.useWriterConnection { connection ->
            connection.usePrepared("PRAGMA wal_checkpoint(TRUNCATE)") { it.step() }
            connection.usePrepared("VACUUM") { it.step() }
        }
    }

    /** What [vacuumDatabase] deletes when VACUUM ran out of memory: the old part of the two biggest tables. */
    internal suspend fun trimForVacuum() {
        deleteOldApsResults(VACUUM_TRIM_KEEP_DAYS)
        deleteDeviceStatusesOlderThan(Clock.System.now().toEpochMilliseconds() - DEVICE_STATUS_KEEP_DAYS.days.inWholeMilliseconds)
    }

    /**
     * Keeps the last [keepDays] days of APS results, counted back from the newest one.
     *
     * Not counted from the clock alone: with a phone clock that is ahead by more than [keepDays] days,
     * that would delete every result, also the last 24 hours that the ISF for carbs is averaged from. The
     * count never starts later than now, because a result from the future would move it in the same way.
     */
    private suspend fun deleteOldApsResults(keepDays: Long) {
        val newest = database.apsResultDao.getNewestTimestamp() ?: return
        deleteApsResultsOlderThan(minOf(newest, Clock.System.now().toEpochMilliseconds()) - keepDays.days.inWholeMilliseconds)
    }

    private suspend fun deleteApsResultsOlderThan(than: Long): Int =
        deleteByDay(than, oldest = { database.apsResultDao.getOldestTimestamp() }, deleteOlderThan = { database.apsResultDao.deleteOlderThan(it) })

    private suspend fun deleteDeviceStatusesOlderThan(than: Long): Int =
        deleteByDay(than, oldest = { database.deviceStatusDao.getOldestTimestamp() }, deleteOlderThan = { database.deviceStatusDao.deleteOlderThan(it) })

    /**
     * Read-only diagnostics gathered before a startup VACUUM (sizes, free space, aggregate row
     * counts and a human-readable per-table report). Tables are discovered from `sqlite_master`, and
     * every count is independent and failure-tolerant (missing column → -1), so a schema quirk can
     * never break logging. Returned as a module-local type because `database:impl` does not depend on
     * `core:interfaces`; [app.aaps.database.persistence] maps it to `DatabaseMaintenanceInfo`.
     */
    suspend fun databaseMaintenanceInfo(retentionDays: Long): DatabaseMaintenanceRaw {
        val cutoff = Clock.System.now().toEpochMilliseconds() - retentionDays.days.inWholeMilliseconds
        return database.useWriterConnection { connection ->
            suspend fun count(sql: String): Long =
                try {
                    connection.usePrepared(sql) { if (it.step()) it.getLong(0) else 0L }
                } catch (_: Throwable) {
                    -1L
                }

            // Driver mode has no openHelper.path, so resolve the file from PRAGMA database_list.
            var path = ""
            connection.usePrepared("PRAGMA database_list") { stmt ->
                while (stmt.step()) if (stmt.getText(1) == "main") path = stmt.getText(2)
            }
            val fileStats = databaseFileStats(path)

            val tables = mutableListOf<String>()
            connection.usePrepared(
                "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' AND name NOT LIKE 'room_%' AND name != 'android_metadata' ORDER BY name"
            ) { stmt -> while (stmt.step()) tables.add(stmt.getText(0)) }

            val sb = StringBuilder()
            sb.append("file=${fileStats.name} size=${fileStats.sizeBytes / 1024}KB free=${if (fileStats.freeBytes < 0) "?" else "${fileStats.freeBytes / 1_048_576}MB"} tables=${tables.size}\n")
            var totRows = 0L
            var totOld = 0L
            var totChanges = 0L
            for (t in tables) {
                val all = count("SELECT COUNT(*) FROM `$t`")
                val old = count("SELECT COUNT(*) FROM `$t` WHERE timestamp < $cutoff")
                val changes = count("SELECT COUNT(*) FROM `$t` WHERE referenceId IS NOT NULL")
                if (all > 0) totRows += all
                if (old > 0) totOld += old
                if (changes > 0) totChanges += changes
                sb.append("  $t total=$all old=$old changes=$changes\n")
            }
            sb.append("TOTAL rows=$totRows deletable(>${retentionDays}d)=$totOld changes=$totChanges")
            DatabaseMaintenanceRaw(fileStats.sizeBytes, fileStats.freeBytes, totRows, totOld, totChanges, sb.toString())
        }
    }

    suspend fun clearCachedTddData(from: Long) = database.totalDailyDoseDao.deleteNewerThan(from, InterfaceIDs.PumpType.CACHE)

    //BG READINGS -- only valid records
    suspend fun compatGetBgReadingsDataFromTime(timestamp: Long, ascending: Boolean): List<GlucoseValue> =
        database.glucoseValueDao.compatGetBgReadingsDataFromTime(timestamp).reversedIf(!ascending)

    suspend fun compatGetBgReadingsDataFromTime(start: Long, end: Long, ascending: Boolean): List<GlucoseValue> =
        database.glucoseValueDao.compatGetBgReadingsDataFromTime(start, end).reversedIf(!ascending)

    //BG READINGS -- including invalid/history records
    suspend fun findBgReadingByNSId(nsId: String): GlucoseValue? =
        database.glucoseValueDao.findByNSId(nsId)

    suspend fun findBgReadingById(id: Long): GlucoseValue? =
        database.glucoseValueDao.findById(id)

    suspend fun getLastGlucoseValueId(): Long? =
        database.glucoseValueDao.getLastId()

    suspend fun getLastGlucoseValue(): GlucoseValue? =
        database.glucoseValueDao.getLast()

    /*
       * returns a Pair of the next entity to sync and the ID of the "update".
       * The update id might either be the entry id itself if it is a new entry - or the id
       * of the update ("historic") entry. The sync counter should be incremented to that id if it was synced successfully.
       *
       * It is a Maybe as there might be no next element.
       * */
    suspend fun getNextSyncElementGlucoseValue(id: Long): Pair<GlucoseValue, GlucoseValue>? {
        val nextIdElement = database.glucoseValueDao.getNextModifiedOrNewAfter(id) ?: return null
        val nextIdElemReferenceId = nextIdElement.referenceId
        return if (nextIdElemReferenceId == null) {
            nextIdElement to nextIdElement
        } else {
            val historic = database.glucoseValueDao.getCurrentFromHistoric(nextIdElemReferenceId) ?: return null
            historic to nextIdElement
        }
    }

    // CALIBRATION ENTRIES
    suspend fun getLastCalibrationEntryId(): Long? =
        database.calibrationEntryDao.getLastId()

    suspend fun getValidCalibrationEntriesSince(from: Long): List<CalibrationEntry> =
        database.calibrationEntryDao.getValidSince(from)

    suspend fun getAllValidCalibrationEntries(): List<CalibrationEntry> =
        database.calibrationEntryDao.getAllValid()

    suspend fun findCalibrationEntryByNSId(nsId: String): CalibrationEntry? =
        database.calibrationEntryDao.findByNSId(nsId)

    suspend fun findCalibrationEntryById(id: Long): CalibrationEntry? =
        database.calibrationEntryDao.findById(id)

    suspend fun getNextSyncElementCalibrationEntry(id: Long): Pair<CalibrationEntry, CalibrationEntry>? {
        val nextIdElement = database.calibrationEntryDao.getNextModifiedOrNewAfter(id) ?: return null
        val nextIdElemReferenceId = nextIdElement.referenceId
        return if (nextIdElemReferenceId == null) {
            nextIdElement to nextIdElement
        } else {
            val historic = database.calibrationEntryDao.getCurrentFromHistoric(nextIdElemReferenceId) ?: return null
            historic to nextIdElement
        }
    }

    // TEMP TARGETS
    suspend fun findTemporaryTargetByNSId(nsId: String): TemporaryTarget? =
        database.temporaryTargetDao.findByNSId(nsId)

    suspend fun findTemporaryTargetById(id: Long): TemporaryTarget? =
        database.temporaryTargetDao.findById(id)

    /*
       * returns a Pair of the next entity to sync and the ID of the "update".
       * The update id might either be the entry id itself if it is a new entry - or the id
       * of the update ("historic") entry. The sync counter should be incremented to that id if it was synced successfully.
       *
       * It is a Maybe as there might be no next element.
       * */
    suspend fun getNextSyncElementTemporaryTarget(id: Long): Pair<TemporaryTarget, TemporaryTarget>? {
        val nextIdElement = database.temporaryTargetDao.getNextModifiedOrNewAfter(id) ?: return null
        val nextIdElemReferenceId = nextIdElement.referenceId
        return if (nextIdElemReferenceId == null) {
            nextIdElement to nextIdElement
        } else {
            val historic = database.temporaryTargetDao.getCurrentFromHistoric(nextIdElemReferenceId)
            historic?.let { it to nextIdElement }
        }
    }

    suspend fun getTemporaryTargetDataFromTime(timestamp: Long, ascending: Boolean): List<TemporaryTarget> =
        database.temporaryTargetDao.getTemporaryTargetDataFromTime(timestamp).reversedIf(!ascending)

    suspend fun getTemporaryTargetDataIncludingInvalidFromTime(timestamp: Long, ascending: Boolean): List<TemporaryTarget> =
        database.temporaryTargetDao.getTemporaryTargetDataIncludingInvalidFromTime(timestamp).reversedIf(!ascending)

    suspend fun getTemporaryTargetActiveAt(timestamp: Long): TemporaryTarget? =
        database.temporaryTargetDao.getTemporaryTargetActiveAt(timestamp)

    suspend fun getTemporaryTargetsActiveAt(timestamp: Long): List<TemporaryTarget> =
        database.temporaryTargetDao.getTemporaryTargetsActiveAt(timestamp)

    suspend fun getLastTempTargetId(): Long? =
        database.temporaryTargetDao.getLastId()

    // USER ENTRY
    suspend fun getUserEntryDataFromTime(timestamp: Long): List<UserEntry> =
        database.userEntryDao.getUserEntryDataFromTime(timestamp)

    suspend fun getUserEntryFilteredDataFromTime(timestamp: Long): List<UserEntry> =
        database.userEntryDao.getUserEntryFilteredDataFromTime(UserEntry.Sources.Loop, timestamp)

    suspend fun insert(word: UserEntry) {
        database.userEntryDao.insert(word)
    }

    // PROFILE SWITCH

    suspend fun findProfileSwitchByNSId(nsId: String): ProfileSwitch? =
        database.profileSwitchDao.findByNSId(nsId)

    suspend fun findProfileSwitchById(id: Long): ProfileSwitch? =
        database.profileSwitchDao.findById(id)

    suspend fun getNextSyncElementProfileSwitch(id: Long): Pair<ProfileSwitch, ProfileSwitch>? {
        val nextIdElement = database.profileSwitchDao.getNextModifiedOrNewAfter(id) ?: return null
        val nextIdElemReferenceId = nextIdElement.referenceId
        return if (nextIdElemReferenceId == null) {
            nextIdElement to nextIdElement
        } else {
            val historic = database.profileSwitchDao.getCurrentFromHistoric(nextIdElemReferenceId)
            historic?.let { it to nextIdElement }
        }
    }

    suspend fun getProfileSwitchActiveAt(timestamp: Long): ProfileSwitch? {
        val tps = database.profileSwitchDao.getTemporaryProfileSwitchActiveAt(timestamp)
        val ps = database.profileSwitchDao.getPermanentProfileSwitchActiveAt(timestamp)
        if (tps != null && ps != null)
            return if (ps.timestamp > tps.timestamp) ps else tps
        if (ps == null) return tps
        return ps // if (tps == null)
    }

    suspend fun getPermanentProfileSwitchActiveAt(timestamp: Long): ProfileSwitch? =
        database.profileSwitchDao.getPermanentProfileSwitchActiveAt(timestamp)

    suspend fun getAllProfileSwitches(): List<ProfileSwitch> =
        database.profileSwitchDao.getAllProfileSwitches()

    suspend fun bulkMigrateProfileSwitchInsulinConfig(label: String, end: Long, peak: Long, conc: Double): Int =
        database.profileSwitchDao.bulkMigrateInsulinConfig(label, end, peak, conc)

    suspend fun fillMissingProfileSwitchInsulinPeak(label: String, peak: Long): Int =
        database.profileSwitchDao.fillMissingInsulinPeak(label, peak)

    suspend fun getProfileSwitchesFromTime(timestamp: Long, ascending: Boolean): List<ProfileSwitch> =
        database.profileSwitchDao.getProfileSwitchDataFromTime(timestamp).reversedIf(!ascending)

    suspend fun getProfileSwitchesIncludingInvalidFromTime(timestamp: Long, ascending: Boolean): List<ProfileSwitch> =
        database.profileSwitchDao.getProfileSwitchDataIncludingInvalidFromTime(timestamp).reversedIf(!ascending)

    suspend fun getLastProfileSwitchId(): Long? =
        database.profileSwitchDao.getLastId()

    // RUNNING MODE

    suspend fun findRunningModeByNSId(nsId: String): RunningMode? =
        database.runningModeDao.findByNSId(nsId)

    suspend fun findRunningModeById(id: Long): RunningMode? =
        database.runningModeDao.findById(id)

    suspend fun getNextSyncElementRunningMode(id: Long): Pair<RunningMode, RunningMode>? {
        val nextIdElement = database.runningModeDao.getNextModifiedOrNewAfter(id) ?: return null
        val nextIdElemReferenceId = nextIdElement.referenceId
        return if (nextIdElemReferenceId == null) {
            nextIdElement to nextIdElement
        } else {
            val historic = database.runningModeDao.getCurrentFromHistoric(nextIdElemReferenceId)
            historic?.let { it to nextIdElement }
        }
    }

    suspend fun getRunningModeActiveAt(timestamp: Long): RunningMode? {
        val trm = database.runningModeDao.getTemporaryRunningModeActiveAt(timestamp)
        val prm = database.runningModeDao.getPermanentRunningModeActiveAt(timestamp)
        if (trm != null && prm != null)
            return if (prm.timestamp > trm.timestamp) prm else trm
        if (prm == null) return trm
        return prm // if (trm == null)
    }

    suspend fun getPermanentRunningModeActiveAt(timestamp: Long): RunningMode? =
        database.runningModeDao.getPermanentRunningModeActiveAt(timestamp)

    suspend fun getAllRunningModes(): List<RunningMode> =
        database.runningModeDao.getAllRunningModes()

    suspend fun getRunningModesFromTime(timestamp: Long, ascending: Boolean): List<RunningMode> =
        database.runningModeDao.getRunningModeDataFromTime(timestamp).reversedIf(!ascending)

    suspend fun getRunningModesFromTimeToTime(startTime: Long, endTime: Long, ascending: Boolean): List<RunningMode> =
        database.runningModeDao.getRunningModeDataFromTimeToTime(startTime, endTime).reversedIf(!ascending)

    suspend fun getRunningModesIncludingInvalidFromTime(timestamp: Long, ascending: Boolean): List<RunningMode> =
        database.runningModeDao.getRunningModeDataIncludingInvalidFromTime(timestamp).reversedIf(!ascending)

    suspend fun getLastRunningModeId(): Long? =
        database.runningModeDao.getLastId()

    // EFFECTIVE PROFILE SWITCH
    suspend fun findEffectiveProfileSwitchByNSId(nsId: String): EffectiveProfileSwitch? =
        database.effectiveProfileSwitchDao.findByNSId(nsId)

    /*
       * returns a Pair of the next entity to sync and the ID of the "update".
       * The update id might either be the entry id itself if it is a new entry - or the id
       * of the update ("historic") entry. The sync counter should be incremented to that id if it was synced successfully.
       *
       * It is a Maybe as there might be no next element.
       * */
    suspend fun getNextSyncElementEffectiveProfileSwitch(id: Long): Pair<EffectiveProfileSwitch, EffectiveProfileSwitch>? {
        val nextIdElement = database.effectiveProfileSwitchDao.getNextModifiedOrNewAfter(id) ?: return null
        val nextIdElemReferenceId = nextIdElement.referenceId
        return if (nextIdElemReferenceId == null) {
            nextIdElement to nextIdElement
        } else {
            val historic = database.effectiveProfileSwitchDao.getCurrentFromHistoric(nextIdElemReferenceId)
            historic?.let { it to nextIdElement }
        }
    }

    suspend fun getOldestEffectiveProfileSwitchRecord(): EffectiveProfileSwitch? =
        database.effectiveProfileSwitchDao.getOldestEffectiveProfileSwitchRecord()

    suspend fun getEffectiveProfileSwitchActiveAt(timestamp: Long): EffectiveProfileSwitch? =
        database.effectiveProfileSwitchDao.getEffectiveProfileSwitchActiveAt(timestamp)

    suspend fun getEffectiveProfileSwitchesFromTime(timestamp: Long, ascending: Boolean): List<EffectiveProfileSwitch> =
        database.effectiveProfileSwitchDao.getEffectiveProfileSwitchDataFromTime(timestamp).reversedIf(!ascending)

    suspend fun getEffectiveProfileSwitchesIncludingInvalidFromTime(timestamp: Long, ascending: Boolean): List<EffectiveProfileSwitch> =
        database.effectiveProfileSwitchDao.getEffectiveProfileSwitchDataIncludingInvalidFromTime(timestamp).reversedIf(!ascending)

    suspend fun getEffectiveProfileSwitchesFromTimeToTime(start: Long, end: Long, ascending: Boolean): List<EffectiveProfileSwitch> =
        database.effectiveProfileSwitchDao.getEffectiveProfileSwitchDataFromTimeToTime(start, end).reversedIf(!ascending)

    suspend fun getLastEffectiveProfileSwitchId(): Long? =
        database.effectiveProfileSwitchDao.getLastId()

    suspend fun getAllEffectiveProfileSwitches(): List<EffectiveProfileSwitch> =
        database.effectiveProfileSwitchDao.getAllEffectiveProfileSwitches()

    suspend fun bulkMigrateEffectiveProfileSwitchInsulinConfig(label: String, end: Long, peak: Long, conc: Double): Int =
        database.effectiveProfileSwitchDao.bulkMigrateInsulinConfig(label, end, peak, conc)

    suspend fun fillMissingEffectiveProfileSwitchInsulinPeak(label: String, peak: Long): Int =
        database.effectiveProfileSwitchDao.fillMissingInsulinPeak(label, peak)

    // THERAPY EVENT
    /*
       * returns a Pair of the next entity to sync and the ID of the "update".
       * The update id might either be the entry id itself if it is a new entry - or the id
       * of the update ("historic") entry. The sync counter should be incremented to that id if it was synced successfully.
       *
       * It is a Maybe as there might be no next element.
       * */
    suspend fun findTherapyEventByNSId(nsId: String): TherapyEvent? =
        database.therapyEventDao.findByNSId(nsId)

    suspend fun findTherapyEventById(id: Long): TherapyEvent? =
        database.therapyEventDao.findById(id)

    suspend fun getNextSyncElementTherapyEvent(id: Long): Pair<TherapyEvent, TherapyEvent>? {
        val nextIdElement = database.therapyEventDao.getNextModifiedOrNewAfter(id) ?: return null
        val nextIdElemReferenceId = nextIdElement.referenceId
        return if (nextIdElemReferenceId == null) {
            nextIdElement to nextIdElement
        } else {
            val historic = database.therapyEventDao.getCurrentFromHistoric(nextIdElemReferenceId)
            historic?.let { it to nextIdElement }
        }
    }

    suspend fun getTherapyEventDataFromTime(timestamp: Long, ascending: Boolean): List<TherapyEvent> =
        database.therapyEventDao.getTherapyEventDataFromTime(timestamp).reversedIf(!ascending)

    suspend fun getTherapyEventDataFromTime(timestamp: Long, type: TherapyEvent.Type, ascending: Boolean): List<TherapyEvent> =
        database.therapyEventDao.getTherapyEventDataFromTime(timestamp, type).reversedIf(!ascending)

    suspend fun getTherapyEventDataIncludingInvalidFromTime(timestamp: Long, ascending: Boolean): List<TherapyEvent> =
        database.therapyEventDao.getTherapyEventDataIncludingInvalidFromTime(timestamp).reversedIf(!ascending)

    suspend fun getLastTherapyRecordUpToNow(type: TherapyEvent.Type): TherapyEvent? =
        database.therapyEventDao.getLastTherapyRecord(type, Clock.System.now().toEpochMilliseconds())

    suspend fun compatGetTherapyEventDataFromToTime(from: Long, to: Long): List<TherapyEvent> =
        database.therapyEventDao.compatGetTherapyEventDataFromToTime(from, to)

    suspend fun getLastTherapyEventId(): Long? =
        database.therapyEventDao.getLastId()

    // FOOD
    /*
       * returns a Pair of the next entity to sync and the ID of the "update".
       * The update id might either be the entry id itself if it is a new entry - or the id
       * of the update ("historic") entry. The sync counter should be incremented to that id if it was synced successfully.
       *
       * It is a Maybe as there might be no next element.
       * */
    suspend fun getNextSyncElementFood(id: Long): Pair<Food, Food>? {
        val nextIdElement = database.foodDao.getNextModifiedOrNewAfter(id) ?: return null
        val nextIdElemReferenceId = nextIdElement.referenceId
        return if (nextIdElemReferenceId == null) {
            nextIdElement to nextIdElement
        } else {
            val historic = database.foodDao.getCurrentFromHistoric(nextIdElemReferenceId) ?: return null
            historic to nextIdElement
        }
    }

    suspend fun getFoodData(): List<Food> {
        return database.foodDao.getFoodData()
    }

    suspend fun getLastFoodId(): Long? =
        database.foodDao.getLastId()

    // BOLUS
    suspend fun getBolusByNSId(nsId: String): Bolus? =
        database.bolusDao.getByNSId(nsId)

    suspend fun findBolusById(id: Long): Bolus? =
        database.bolusDao.findById(id)

    /*
      * returns a Pair of the next entity to sync and the ID of the "update".
      * The update id might either be the entry id itself if it is a new entry - or the id
      * of the update ("historic") entry. The sync counter should be incremented to that id if it was synced successfully.
      *
      * It is a Maybe as there might be no next element.
      * */
    suspend fun getNextSyncElementBolus(id: Long): Pair<Bolus, Bolus>? {
        val nextIdElement = database.bolusDao.getNextModifiedOrNewAfterExclude(id, Bolus.Type.PRIMING) ?: return null
        val nextIdElemReferenceId = nextIdElement.referenceId
        return if (nextIdElemReferenceId == null) {
            nextIdElement to nextIdElement
        } else {
            val historic = database.bolusDao.getCurrentFromHistoric(nextIdElemReferenceId)
            historic?.let { it to nextIdElement }
        }
    }

    suspend fun getNewestBolus(): Bolus? =
        database.bolusDao.getLastBolusRecord()

    suspend fun getLastBolusRecordOfType(type: Bolus.Type): Bolus? =
        database.bolusDao.getLastBolusRecordOfType(type)

    suspend fun getOldestBolus(): Bolus? =
        database.bolusDao.getOldestBolusRecord()

    suspend fun getBoluses(): List<Bolus> =
        database.bolusDao.getAllBoluses()

    suspend fun bulkMigrateBolusInsulinConfig(label: String, end: Long, peak: Long, conc: Double): Int =
        database.bolusDao.bulkMigrateInsulinConfig(label, end, peak, conc)

    suspend fun getBolusesDataFromTime(timestamp: Long, ascending: Boolean): List<Bolus> =
        database.bolusDao.getBolusesFromTime(timestamp).reversedIf(!ascending)

    suspend fun getBolusesDataFromTimeToTime(from: Long, to: Long, ascending: Boolean): List<Bolus> =
        database.bolusDao.getBolusesFromTime(from, to).reversedIf(!ascending)

    suspend fun getBolusesIncludingInvalidFromTime(timestamp: Long, ascending: Boolean): List<Bolus> =
        database.bolusDao.getBolusesIncludingInvalidFromTime(timestamp).reversedIf(!ascending)

    suspend fun getLastBolusId(): Long? =
        database.bolusDao.getLastId()
    // CARBS

    suspend fun getCarbsByNSId(nsId: String): Carbs? =
        database.carbsDao.getByNSId(nsId)

    suspend fun findCarbsById(id: Long): Carbs? =
        database.carbsDao.findById(id)

    private fun expandCarbs(carbs: Carbs): List<Carbs> =
        if (carbs.duration == 0L) {
            listOf(carbs)
        } else {
            var remainingCarbs = carbs.amount
            val ticks = (carbs.duration / 1000 / 60 / 15).coerceAtLeast(1L)
            (0 until ticks).map {
                val carbTime = carbs.timestamp + it * 15 * 60 * 1000
                val smallCarbAmount = (1.0 * remainingCarbs / (ticks - it)).roundToInt() //on last iteration (ticks-i) is 1 -> smallCarbAmount == remainingCarbs
                remainingCarbs -= smallCarbAmount.toLong()
                Carbs(timestamp = carbTime, amount = smallCarbAmount.toDouble(), duration = 0)
            }.filter { it.amount != 0.0 }
        }

    /*
      * returns a Pair of the next entity to sync and the ID of the "update".
      * The update id might either be the entry id itself if it is a new entry - or the id
      * of the update ("historic") entry. The sync counter should be incremented to that id if it was synced successfully.
      *
      * It is a Maybe as there might be no next element.
      * */
    suspend fun getNextSyncElementCarbs(id: Long): Pair<Carbs, Carbs>? {
        val nextIdElement = database.carbsDao.getNextModifiedOrNewAfter(id) ?: return null
        val nextIdElemReferenceId = nextIdElement.referenceId
        return if (nextIdElemReferenceId == null) {
            nextIdElement to nextIdElement
        } else {
            val historic = database.carbsDao.getCurrentFromHistoric(nextIdElemReferenceId)
            historic?.let { it to nextIdElement }
        }
    }

    suspend fun getLastCarbs(): Carbs? =
        database.carbsDao.getLastCarbsRecord()

    suspend fun getOldestCarbs(): Carbs? =
        database.carbsDao.getOldestCarbsRecord()

    suspend fun getCarbsDataFromTime(timestamp: Long, ascending: Boolean): List<Carbs> =
        database.carbsDao.getCarbsFromTime(timestamp).reversedIf(!ascending)

    suspend fun getCarbsDataFromTimeExpanded(timestamp: Long, ascending: Boolean): List<Carbs> {
        val data = database.carbsDao.getCarbsFromTimeExpandable(timestamp)
        val expanded = data.map(::expandCarbs).flatten()
        val filtered = expanded.filter { it.timestamp >= timestamp }
        return filtered.reversedIf(!ascending)
    }

    suspend fun getCarbsDataFromTimeNotExpanded(timestamp: Long, ascending: Boolean): List<Carbs> {
        return database.carbsDao.getCarbsFromTimeExpandable(timestamp).reversedIf(!ascending)
    }

    suspend fun getCarbsDataFromTimeToTimeExpanded(from: Long, to: Long, ascending: Boolean): List<Carbs> =
        database.carbsDao.getCarbsFromTimeToTimeExpandable(from, to)
            .map(::expandCarbs).flatten()
            .filter { it.timestamp in from..to }
            .sortedBy { it.timestamp }
            .reversedIf(!ascending)

    suspend fun getCarbsIncludingInvalidFromTime(timestamp: Long, ascending: Boolean): List<Carbs> =
        database.carbsDao.getCarbsIncludingInvalidFromTime(timestamp).reversedIf(!ascending)

    suspend fun getLastCarbsId(): Long? =
        database.carbsDao.getLastId()

    // BOLUS CALCULATOR RESULT
    suspend fun findBolusCalculatorResultByNSId(nsId: String): BolusCalculatorResult? =
        database.bolusCalculatorResultDao.findByNSId(nsId)

    suspend fun findBolusCalculatorResultById(id: Long): BolusCalculatorResult? =
        database.bolusCalculatorResultDao.findById(id)

    /*
      * returns a Pair of the next entity to sync and the ID of the "update".
      * The update id might either be the entry id itself if it is a new entry - or the id
      * of the update ("historic") entry. The sync counter should be incremented to that id if it was synced successfully.
      *
      * It is a Maybe as there might be no next element.
      * */
    suspend fun getNextSyncElementBolusCalculatorResult(id: Long): Pair<BolusCalculatorResult, BolusCalculatorResult>? {
        val nextIdElement = database.bolusCalculatorResultDao.getNextModifiedOrNewAfter(id) ?: return null
        val nextIdElemReferenceId = nextIdElement.referenceId
        return if (nextIdElemReferenceId == null) {
            nextIdElement to nextIdElement
        } else {
            val historic = database.bolusCalculatorResultDao.getCurrentFromHistoric(nextIdElemReferenceId) ?: return null
            historic to nextIdElement
        }
    }

    suspend fun getBolusCalculatorResultsDataFromTime(timestamp: Long, ascending: Boolean): List<BolusCalculatorResult> =
        database.bolusCalculatorResultDao.getBolusCalculatorResultsFromTime(timestamp).reversedIf(!ascending)

    suspend fun getBolusCalculatorResultsIncludingInvalidFromTime(timestamp: Long, ascending: Boolean): List<BolusCalculatorResult> =
        database.bolusCalculatorResultDao.getBolusCalculatorResultsIncludingInvalidFromTime(timestamp).reversedIf(!ascending)

    suspend fun getLastBolusCalculatorResultId(): Long? =
        database.bolusCalculatorResultDao.getLastId()

    // DEVICE STATUS
    suspend fun insert(deviceStatus: DeviceStatus) {
        database.deviceStatusDao.insert(deviceStatus)
        val changes = mutableListOf<DBEntry>(deviceStatus) // Not TraceableDao
        _changeFlow.tryEmit(changes)
    }

    /*
       * returns a Pair of the next entity to sync and the ID of the "update".
       * The update id might either be the entry id itself if it is a new entry - or the id
       * of the update ("historic") entry. The sync counter should be incremented to that id if it was synced successfully.
       *
       * It is a Maybe as there might be no next element.
       * */

    suspend fun getNextSyncElementDeviceStatus(id: Long): DeviceStatus? =
        database.deviceStatusDao.getNextModifiedOrNewAfter(id)

    suspend fun getLastDeviceStatusId(): Long? =
        database.deviceStatusDao.getLastId()

    // TEMPORARY BASAL
    suspend fun findTemporaryBasalByNSId(nsId: String): TemporaryBasal? =
        database.temporaryBasalDao.findByNSId(nsId)

    suspend fun findTemporaryBasalById(id: Long): TemporaryBasal? =
        database.temporaryBasalDao.findById(id)

    /*
        * returns a Pair of the next entity to sync and the ID of the "update".
        * The update id might either be the entry id itself if it is a new entry - or the id
        * of the update ("historic") entry. The sync counter should be incremented to that id if it was synced successfully.
        *
        * It is a Maybe as there might be no next element.
        * */

    suspend fun getNextSyncElementTemporaryBasal(id: Long): Pair<TemporaryBasal, TemporaryBasal>? {
        val nextIdElement = database.temporaryBasalDao.getNextModifiedOrNewAfter(id) ?: return null
        val nextIdElemReferenceId = nextIdElement.referenceId
        return if (nextIdElemReferenceId == null) {
            nextIdElement to nextIdElement
        } else {
            val historic = database.temporaryBasalDao.getCurrentFromHistoric(nextIdElemReferenceId)
            historic?.let { it to nextIdElement }
        }
    }

    suspend fun getTemporaryBasalActiveAt(timestamp: Long): TemporaryBasal? =
        database.temporaryBasalDao.getTemporaryBasalActiveAt(timestamp)

    suspend fun getTemporaryBasalsActiveAt(timestamp: Long): List<TemporaryBasal> =
        database.temporaryBasalDao.getTemporaryBasalsActiveAt(timestamp)

    suspend fun getTemporaryBasalsStartingFromTime(timestamp: Long, ascending: Boolean): List<TemporaryBasal> =
        database.temporaryBasalDao.getTemporaryBasalDataFromTime(timestamp).reversedIf(!ascending)

    suspend fun getTemporaryBasalsStartingFromTimeToTime(from: Long, to: Long, ascending: Boolean): List<TemporaryBasal> =
        database.temporaryBasalDao.getTemporaryBasalStartingFromTimeToTime(from, to).reversedIf(!ascending)

    suspend fun getTemporaryBasalsStartingFromTimeIncludingInvalid(timestamp: Long, ascending: Boolean): List<TemporaryBasal> =
        database.temporaryBasalDao.getTemporaryBasalDataIncludingInvalidFromTime(timestamp).reversedIf(!ascending)

    suspend fun getOldestTemporaryBasalRecord(): TemporaryBasal? =
        database.temporaryBasalDao.getOldestRecord()

    suspend fun getLastTemporaryBasalRecord(): TemporaryBasal? =
        database.temporaryBasalDao.getLastRecord()

    suspend fun getLastTemporaryBasalId(): Long? =
        database.temporaryBasalDao.getLastId()

    // EXTENDED BOLUS
    suspend fun findExtendedBolusByNSId(nsId: String): ExtendedBolus? =
        database.extendedBolusDao.findByNSId(nsId)

    suspend fun findExtendedBolusById(id: Long): ExtendedBolus? =
        database.extendedBolusDao.findById(id)

    /*
       * returns a Pair of the next entity to sync and the ID of the "update".
       * The update id might either be the entry id itself if it is a new entry - or the id
       * of the update ("historic") entry. The sync counter should be incremented to that id if it was synced successfully.
       *
       * It is a Maybe as there might be no next element.
       * */

    suspend fun getNextSyncElementExtendedBolus(id: Long): Pair<ExtendedBolus, ExtendedBolus>? {
        val nextIdElement = database.extendedBolusDao.getNextModifiedOrNewAfter(id) ?: return null
        val nextIdElemReferenceId = nextIdElement.referenceId
        return if (nextIdElemReferenceId == null) {
            nextIdElement to nextIdElement
        } else {
            val historic = database.extendedBolusDao.getCurrentFromHistoric(nextIdElemReferenceId)
            historic?.let { it to nextIdElement }
        }
    }

    suspend fun getExtendedBolusActiveAt(timestamp: Long): ExtendedBolus? =
        database.extendedBolusDao.getExtendedBolusActiveAt(timestamp)

    suspend fun getExtendedBolusesActiveAt(timestamp: Long): List<ExtendedBolus> =
        database.extendedBolusDao.getExtendedBolusesActiveAt(timestamp)

    suspend fun getExtendedBolusesStartingFromTime(timestamp: Long, ascending: Boolean): List<ExtendedBolus> =
        database.extendedBolusDao.getExtendedBolusesStartingFromTime(timestamp).reversedIf(!ascending)

    suspend fun getExtendedBolusesAfterTimeByEndTime(startTime: Long, oldest: Long, ascending: Boolean): List<ExtendedBolus> =
        database.extendedBolusDao.getExtendedBolusesAfterTimeByEndTime(startTime, oldest).reversedIf(!ascending)

    suspend fun getExtendedBolusesStartingFromTimeToTime(start: Long, end: Long, ascending: Boolean): List<ExtendedBolus> =
        database.extendedBolusDao.getExtendedBolusDataFromTimeToTime(start, end).reversedIf(!ascending)

    suspend fun getExtendedBolusStartingFromTimeIncludingInvalid(timestamp: Long, ascending: Boolean): List<ExtendedBolus> =
        database.extendedBolusDao.getExtendedBolusDataIncludingInvalidFromTime(timestamp).reversedIf(!ascending)

    suspend fun getOldestExtendedBolusRecord(): ExtendedBolus? =
        database.extendedBolusDao.getOldestRecord()

    suspend fun getNewestExtendedBolus(): ExtendedBolus? =
        database.extendedBolusDao.getLastExtendedBolusRecord()

    suspend fun getLastExtendedBolusId(): Long? =
        database.extendedBolusDao.getLastId()

    // TotalDailyDose
    suspend fun getLastTotalDailyDoses(count: Int, ascending: Boolean): List<TotalDailyDose> =
        database.totalDailyDoseDao.getLastTotalDailyDoses(count).reversedIf(!ascending)

    suspend fun getCalculatedTotalDailyDose(timestamp: Long): TotalDailyDose? =
        database.totalDailyDoseDao.findByTimestamp(timestamp, InterfaceIDs.PumpType.CACHE)

// HEART RATES

    suspend fun getHeartRatesFromTime(timeMillis: Long): List<HeartRate> =
        database.heartRateDao.getFromTime(timeMillis)

    suspend fun getHeartRatesFromTimeToTime(startMillis: Long, endMillis: Long): List<HeartRate> =
        database.heartRateDao.getFromTimeToTime(startMillis, endMillis)

    suspend fun getStepsCountFromTime(timeMillis: Long): List<StepsCount> =
        database.stepsCountDao.getFromTime(timeMillis)

    suspend fun getStepsCountFromTimeToTime(startMillis: Long, endMillis: Long): List<StepsCount> =
        database.stepsCountDao.getFromTimeToTime(startMillis, endMillis)

    suspend fun getLastStepsCountFromTimeToTime(startMillis: Long, endMillis: Long): StepsCount? =
        database.stepsCountDao.getLastStepsCountFromTimeToTime(startMillis, endMillis)

    suspend fun collectNewEntriesSince(since: Long, until: Long, limit: Int, offset: Int) = NewEntries(
        apsResults = database.apsResultDao.getNewEntriesSince(since, until, limit, offset),
        bolusCalculatorResults = database.bolusCalculatorResultDao.getNewEntriesSince(since, until, limit, offset),
        boluses = database.bolusDao.getNewEntriesSince(since, until, limit, offset),
        carbs = database.carbsDao.getNewEntriesSince(since, until, limit, offset),
        effectiveProfileSwitches = database.effectiveProfileSwitchDao.getNewEntriesSince(since, until, limit, offset),
        extendedBoluses = database.extendedBolusDao.getNewEntriesSince(since, until, limit, offset),
        glucoseValues = database.glucoseValueDao.getNewEntriesSince(since, until, limit, offset),
        runningModes = database.runningModeDao.getNewEntriesSince(since, until, limit, offset),
        preferencesChanges = database.preferenceChangeDao.getNewEntriesSince(since, until, limit, offset),
        profileSwitches = database.profileSwitchDao.getNewEntriesSince(since, until, limit, offset),
        temporaryBasals = database.temporaryBasalDao.getNewEntriesSince(since, until, limit, offset),
        temporaryTarget = database.temporaryTargetDao.getNewEntriesSince(since, until, limit, offset),
        therapyEvents = database.therapyEventDao.getNewEntriesSince(since, until, limit, offset),
        totalDailyDoses = database.totalDailyDoseDao.getNewEntriesSince(since, until, limit, offset),
        versionChanges = database.versionChangeDao.getNewEntriesSince(since, until, limit, offset),
        heartRates = database.heartRateDao.getNewEntriesSince(since, until, limit, offset),
        stepsCount = database.stepsCountDao.getNewEntriesSince(since, until, limit, offset),
    )

    suspend fun getApsResultCloseTo(timestamp: Long): APSResult? =
        database.apsResultDao.getApsResult(timestamp - 5 * 60 * 1000, timestamp)

    suspend fun getApsResults(start: Long, end: Long): List<APSResult> =
        database.apsResultDao.getApsResults(start, end)

    suspend fun getApsResultVariableSens(start: Long, end: Long): List<ApsResultVariableSens> =
        database.apsResultDao.getVariableSens(start, end)

    suspend fun getGlucoseValueByPumpIdAndSource(source: String, pumpId: Long): GlucoseValue? =
        database.glucoseValueDao.getGlucoseValueByPumpIdAndSource(source, pumpId)

    suspend fun getGlucoseValuesByPumpIdRange(source: String, startPumpId: Long, endPumpId: Long): List<GlucoseValue> =
        database.glucoseValueDao.getGlucoseValuesByPumpIdRange(source, startPumpId, endPumpId)

    /**
     * Clean up Flow scope and release resources
     *
     * NOTE: AppRepository is a singleton that typically lives for the entire app lifecycle.
     * This method is primarily useful for:
     * - Unit/integration tests to properly clean up between test runs
     * - Explicit app shutdown scenarios
     *
     * The scope will be automatically cleaned up when the app process terminates.
     *   @Test
     *   fun myTest() {
     *       repository.use { repo ->
     *           // test code
     *       } // automatically calls close()
     *   }
     */
    override fun close() {
        repositoryScope.cancel()
    }

    fun <T> Iterable<T>.reversedIf(reverse: Boolean): List<T> = if (reverse) this.reversed() else this.toList()

    companion object {

        /** How many days of device statuses [cleanupDatabase] keeps, whatever cutoff it is given. */
        const val DEVICE_STATUS_KEEP_DAYS = 2L

        /** How many days of APS results [vacuumDatabase] keeps. */
        const val VACUUM_KEEP_DAYS = 31L

        /**
         * How many days of APS results [vacuumDatabase] keeps when VACUUM ran out of memory.
         *
         * After a start the COB calculation reads the results of about the last 58 hours: it loads 34 hours
         * of BG readings, and the ISF for carbs of the oldest one needs the 24 hours before it.
         */
        const val VACUUM_TRIM_KEEP_DAYS = 3L
    }
}