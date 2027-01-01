package app.aaps.pump.insight.database

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import app.aaps.pump.insight.database.InsightPumpID.EventType

@Dao
abstract class InsightDatabaseDao {

    @Query("SELECT * from $DATABASE_INSIGHT_BOLUS_IDS WHERE pumpSerial = :pumpSerial AND timestamp >= :timestamp - 259200000 AND timestamp <= :timestamp + 259200000 AND bolusID = :bolusID")
    abstract suspend fun getInsightBolusID(pumpSerial: String, bolusID: Int, timestamp: Long): InsightBolusID?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun createOrUpdate(insightBolusID: InsightBolusID)

    @Query("SELECT * from $DATABASE_INSIGHT_HISTORY_OFFSETS WHERE pumpSerial = :pumpSerial")
    abstract suspend fun getInsightHistoryOffset(pumpSerial: String): InsightHistoryOffset?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun createOrUpdate(insightHistoryOffset: InsightHistoryOffset)

    @Query("SELECT * from $DATABASE_INSIGHT_PUMP_IDS WHERE pumpSerial = :pumpSerial AND (eventType = :pumpStopped OR eventType = :pumpPaused) AND timestamp < :timestamp  ORDER BY timestamp DESC")
    abstract suspend fun getPumpStoppedEvent(pumpSerial: String, timestamp: Long, pumpStopped: EventType, pumpPaused: EventType): InsightPumpID?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun createOrUpdate(insightPumpID: InsightPumpID)
}
