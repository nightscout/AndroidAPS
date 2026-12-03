package app.aaps.pump.dana.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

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
