package app.aaps.pump.diaconn.database

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query

/** Every function is suspend: Room on iOS takes no blocking DAO function. */
@Dao
abstract class DiaconnHistoryRecordDao {

    @Query("SELECT * from $TABLE_DIACONN_HISTORY WHERE timestamp >= :timestamp AND code = :type")
    abstract suspend fun allFromByType(timestamp: Long, type: Byte): List<DiaconnHistoryRecord>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun createOrUpdate(diaconnHistoryRecord: DiaconnHistoryRecord)

    @Query("SELECT * from $TABLE_DIACONN_HISTORY WHERE pumpUid = :pumpUid ORDER BY wrappingCount DESC, lognum DESC LIMIT 1")
    abstract suspend fun getLastRecord(pumpUid: String): DiaconnHistoryRecord?

    /** The whole history, as the plugin clears its tables. */
    @Query("DELETE FROM $TABLE_DIACONN_HISTORY")
    abstract suspend fun deleteAll()
}
