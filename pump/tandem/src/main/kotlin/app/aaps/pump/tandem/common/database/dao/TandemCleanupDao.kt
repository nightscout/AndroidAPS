package app.aaps.pump.tandem.common.database.dao

import androidx.room3.Dao
import androidx.room3.Query

@Dao
interface TandemCleanupDao {
    @Query("DELETE FROM history_records WHERE pumpTime < :cutoffMs")
    suspend fun deleteOldHistory(cutoffMs: Long)

    @Query("DELETE FROM qualifying_events WHERE dateTime < :cutoffMs")
    suspend fun deleteOldQualifying(cutoffMs: Long)
}
