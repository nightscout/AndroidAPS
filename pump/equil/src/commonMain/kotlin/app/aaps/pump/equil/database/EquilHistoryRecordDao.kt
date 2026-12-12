package app.aaps.pump.equil.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update

/** Every function is suspend: Room on iOS takes no blocking DAO function. */
@Dao
abstract class EquilHistoryRecordDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insert(equilHistoryRecord: EquilHistoryRecord): Long

    @Update
    abstract suspend fun update(equilHistoryRecord: EquilHistoryRecord): Int

    @Query("SELECT * from $TABLE_EQUIL_HISTORY_RECORD WHERE timestamp >= :startTime and timestamp<=:endTime ORDER BY timestamp DESC")
    abstract suspend fun allSince(startTime: Long, endTime: Long): List<EquilHistoryRecord>
}
