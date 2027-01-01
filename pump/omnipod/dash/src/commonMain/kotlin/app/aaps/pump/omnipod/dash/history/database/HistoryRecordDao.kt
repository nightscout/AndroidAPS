package app.aaps.pump.omnipod.dash.history.database

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import app.aaps.pump.omnipod.common.history.data.InitialResult
import app.aaps.pump.omnipod.common.history.data.ResolvedResult

@Dao
abstract class HistoryRecordDao {

    @Query("SELECT * from historyrecords")
    abstract suspend fun all(): List<HistoryRecordEntity>

    @Query("SELECT * from historyrecords ORDER BY id LIMIT 1")
    abstract suspend fun first(): HistoryRecordEntity?

    @Query("SELECT * from historyrecords WHERE createdAt >= :since ORDER BY createdAt DESC")
    abstract suspend fun allSince(since: Long): List<HistoryRecordEntity>

    @Query("SELECT * FROM historyrecords WHERE id = :id LIMIT 1")
    abstract suspend fun byId(id: Long): HistoryRecordEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun save(historyRecordEntity: HistoryRecordEntity): Long

    @Query("UPDATE historyrecords SET resolvedResult = :resolvedResult, resolvedAt = :resolvedAt WHERE id = :id ")
    abstract suspend fun markResolved(id: Long, resolvedResult: ResolvedResult, resolvedAt: Long)

    @Query("UPDATE historyrecords SET initialResult = :initialResult  WHERE id = :id ")
    abstract suspend fun setInitialResult(id: Long, initialResult: InitialResult)

    /** Every record. Room on iOS has no clearAllTables of the database, so the plugin clears the history here. */
    @Query("DELETE FROM historyrecords")
    abstract suspend fun deleteAll()

    @Query("UPDATE historyrecords SET totalAmountDelivered = :totalAmountDelivered WHERE id = :id ")
    abstract suspend fun setTotalAmountDelivered(id: Long, totalAmountDelivered: Double?)
}
