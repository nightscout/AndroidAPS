package app.aaps.pump.equil.database

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query

/** Every function is suspend: Room on iOS takes no blocking DAO function. */
@Dao
abstract class EquilHistoryPumpDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insert(equilHistoryRecord: EquilHistoryPump): Long

    @Query("SELECT * from $TABLE_EQUIL_HISTORY_PUMP WHERE serialNumber=:serialNumber and eventTimestamp >= :startTime and eventTimestamp<=:endTime ORDER BY eventTimestamp DESC")
    abstract suspend fun allFromByType(startTime: Long, endTime: Long, serialNumber: String): List<EquilHistoryPump>

    /** The stored record of the pump that the pump logged last, if it logged it at [since] or later; else null. */
    @Query("SELECT * from $TABLE_EQUIL_HISTORY_PUMP WHERE serialNumber=:serialNumber and eventTimestamp >= :since ORDER BY eventTimestamp DESC LIMIT 1")
    abstract suspend fun newestLoggedSince(serialNumber: String, since: Long): EquilHistoryPump?

    @Query("DELETE FROM $TABLE_EQUIL_HISTORY_PUMP")
    abstract suspend fun deleteAll()
}
