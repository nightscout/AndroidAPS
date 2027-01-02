package app.aaps.pump.tandem.common.database.dao

import androidx.room3.Dao
import androidx.room3.Delete
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import app.aaps.pump.tandem.common.database.data.entity.TandemHistoryRecordEntity

@Dao
abstract class TandemHistoryRecordDao {

    @Query("SELECT * from history_records WHERE pumpSerial=:serialNo AND pumpTime >= :since order by sequenceId desc")
    abstract suspend fun allSinceWithSerialBlocking(serialNo: Int, since: Long): List<TandemHistoryRecordEntity>

    @Query("SELECT COUNT(*) FROM history_records")
    abstract suspend fun getHistoryCount(): Long

    @Query("SELECT sequenceId FROM history_records WHERE pumpSerial=:serialNo ORDER BY sequenceId DESC LIMIT :limit")
    abstract suspend fun getLatestSequenceIdsBlocking(serialNo: Int, limit: Int): List<Long>

    @Query("SELECT MAX(sequenceId) FROM history_records WHERE pumpSerial=:serialNo")
    abstract suspend fun getMaxSequenceIdBlocking(serialNo: Int): Long?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun saveAll(list: List<TandemHistoryRecordEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun save(tandemHistoryRecordEntity: TandemHistoryRecordEntity)

    @Query(""" SELECT * FROM history_records WHERE pumpSerial = :pumpSerial AND entitySubId = :entitySubId AND typeId IN (:typeIds) 
    ORDER BY sequenceId ASC """)
    abstract suspend fun findHistoryRecordsBySubIdBlocking(
        pumpSerial: Int,
        entitySubId: Int,
        typeIds: List<Int>
    ): List<TandemHistoryRecordEntity>

    @Query(""" SELECT * FROM history_records  WHERE pumpSerial = :pumpSerial AND sequenceId < :sequenceId AND typeId IN (:typeIds)
    ORDER BY sequenceId DESC LIMIT 1 """)
    abstract suspend fun findPreviousHistoryRecordBlocking(
        pumpSerial: Int,
        sequenceId: Long,
        typeIds: List<Int>
    ): TandemHistoryRecordEntity?

    @Delete
    abstract suspend fun delete(tandemHistoryRecordEntity: TandemHistoryRecordEntity)

}
