package app.aaps.database.daos

import androidx.room3.Dao
import androidx.room3.Query
import app.aaps.database.entities.EffectiveProfileSwitch
import app.aaps.database.entities.TABLE_EFFECTIVE_PROFILE_SWITCHES

@Dao
internal interface EffectiveProfileSwitchDao : TraceableDao<EffectiveProfileSwitch> {

    @Query("SELECT * FROM $TABLE_EFFECTIVE_PROFILE_SWITCHES WHERE id = :id")
    override suspend fun findById(id: Long): EffectiveProfileSwitch?

    @Query("DELETE FROM $TABLE_EFFECTIVE_PROFILE_SWITCHES")
    override suspend fun deleteAllEntries()

    @Query("DELETE FROM $TABLE_EFFECTIVE_PROFILE_SWITCHES WHERE timestamp < :than")
    override suspend fun deleteOlderThan(than: Long): Int

    @Query("DELETE FROM $TABLE_EFFECTIVE_PROFILE_SWITCHES WHERE referenceId IS NOT NULL")
    override suspend fun deleteTrackedChanges(): Int

    @Query("SELECT id FROM $TABLE_EFFECTIVE_PROFILE_SWITCHES ORDER BY id DESC limit 1")
    suspend fun getLastId(): Long?

    @Query("SELECT * FROM $TABLE_EFFECTIVE_PROFILE_SWITCHES WHERE timestamp = :timestamp AND referenceId IS NULL")
    suspend fun findByTimestamp(timestamp: Long): EffectiveProfileSwitch?

    @Query("SELECT * FROM $TABLE_EFFECTIVE_PROFILE_SWITCHES WHERE nightscoutId = :nsId AND referenceId IS NULL")
    suspend fun findByNSId(nsId: String): EffectiveProfileSwitch?

    @Query("SELECT * FROM $TABLE_EFFECTIVE_PROFILE_SWITCHES WHERE isValid = 1 AND +referenceId IS NULL ORDER BY timestamp ASC LIMIT 1")
    suspend fun getOldestEffectiveProfileSwitchRecord(): EffectiveProfileSwitch?

    @Query("SELECT * FROM $TABLE_EFFECTIVE_PROFILE_SWITCHES WHERE :timestamp >= timestamp AND +referenceId IS NULL AND isValid = 1 ORDER BY timestamp DESC LIMIT 1")
    suspend fun getEffectiveProfileSwitchActiveAt(timestamp: Long): EffectiveProfileSwitch?

    @Query("SELECT * FROM $TABLE_EFFECTIVE_PROFILE_SWITCHES WHERE timestamp >= :timestamp AND isValid = 1 AND +referenceId IS NULL ORDER BY timestamp ASC")
    suspend fun getEffectiveProfileSwitchDataFromTime(timestamp: Long): List<EffectiveProfileSwitch>

    @Query("SELECT * FROM $TABLE_EFFECTIVE_PROFILE_SWITCHES WHERE timestamp BETWEEN :start AND :end AND isValid = 1 AND referenceId IS NULL ORDER BY timestamp ASC")
    suspend fun getEffectiveProfileSwitchDataFromTimeToTime(start: Long, end: Long): List<EffectiveProfileSwitch>

    @Query("SELECT * FROM $TABLE_EFFECTIVE_PROFILE_SWITCHES WHERE timestamp >= :timestamp AND +referenceId IS NULL ORDER BY timestamp ASC")
    suspend fun getEffectiveProfileSwitchDataIncludingInvalidFromTime(timestamp: Long): List<EffectiveProfileSwitch>

    @Query("SELECT * FROM $TABLE_EFFECTIVE_PROFILE_SWITCHES WHERE referenceId IS NULL AND isValid = 1 ORDER BY timestamp ASC")
    suspend fun getAllEffectiveProfileSwitches(): List<EffectiveProfileSwitch>

    // for WS we need 1 record only
    @Query("SELECT * FROM $TABLE_EFFECTIVE_PROFILE_SWITCHES WHERE id > :id ORDER BY id ASC limit 1")
    suspend fun getNextModifiedOrNewAfter(id: Long): EffectiveProfileSwitch?

    @Query("SELECT * FROM $TABLE_EFFECTIVE_PROFILE_SWITCHES WHERE id = :referenceId")
    suspend fun getCurrentFromHistoric(referenceId: Long): EffectiveProfileSwitch?

    @Query("SELECT * FROM $TABLE_EFFECTIVE_PROFILE_SWITCHES WHERE dateCreated > :since AND dateCreated <= :until LIMIT :limit OFFSET :offset")
    suspend fun getNewEntriesSince(since: Long, until: Long, limit: Int, offset: Int): List<EffectiveProfileSwitch>

    @Query("UPDATE $TABLE_EFFECTIVE_PROFILE_SWITCHES SET insulinLabel = :label, insulinEndTime = :end, insulinPeakTime = :peak, concentration = :conc WHERE insulinEndTime = -1 AND referenceId IS NULL")
    suspend fun bulkMigrateInsulinConfig(label: String, end: Long, peak: Long, conc: Double): Int

    /** Rows the migration to v33 left with their own DIA but no peak. Each keeps its DIA. */
    @Query("UPDATE $TABLE_EFFECTIVE_PROFILE_SWITCHES SET insulinLabel = :label, insulinPeakTime = :peak WHERE insulinEndTime > 0 AND insulinPeakTime = -1 AND referenceId IS NULL")
    suspend fun fillMissingInsulinPeak(label: String, peak: Long): Int
}
