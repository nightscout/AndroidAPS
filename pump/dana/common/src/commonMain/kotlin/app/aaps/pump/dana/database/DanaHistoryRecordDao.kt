package app.aaps.pump.dana.database

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query

/** Every function is suspend: Room on iOS takes no blocking DAO function. */
@Dao
abstract class DanaHistoryRecordDao {

    @Query("SELECT * from $TABLE_DANA_HISTORY WHERE timestamp >= :timestamp AND code = :type ORDER BY timestamp DESC")
    abstract suspend fun allFromByType(timestamp: Long, type: Byte): List<DanaHistoryRecord>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun createOrUpdate(danaHistoryRecord: DanaHistoryRecord)

    /** Deletes every record. The history database has only this table, so this clears the database. */
    @Query("DELETE FROM $TABLE_DANA_HISTORY")
    abstract suspend fun deleteAll()
}
