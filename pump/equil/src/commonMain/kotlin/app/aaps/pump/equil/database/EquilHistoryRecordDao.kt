package app.aaps.pump.equil.database

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Update

/** Every function is suspend: Room on iOS takes no blocking DAO function. */
@Dao
abstract class EquilHistoryRecordDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insert(equilHistoryRecord: EquilHistoryRecord): Long

    @Update
    abstract suspend fun update(equilHistoryRecord: EquilHistoryRecord): Int

    @Query("SELECT * from $TABLE_EQUIL_HISTORY_RECORD WHERE timestamp >= :startTime and timestamp<=:endTime ORDER BY timestamp DESC")
    abstract suspend fun allSince(startTime: Long, endTime: Long): List<EquilHistoryRecord>

    @Query("DELETE FROM $TABLE_EQUIL_HISTORY_RECORD")
    abstract suspend fun deleteAll()
}
