package app.aaps.pump.omnipod.omnipod5.history.database

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import app.aaps.pump.omnipod.common.history.data.InitialResult
import app.aaps.pump.omnipod.common.history.data.ResolvedResult

@Dao
abstract class HistoryRecordDao {

    @Query("SELECT * FROM historyrecords WHERE createdAt >= :since ORDER BY createdAt DESC")
    abstract suspend fun allSince(since: Long): List<HistoryRecordEntity>

    /** The highest id in the file, or null when there is no record. */
    @Query("SELECT MAX(id) FROM historyrecords")
    abstract suspend fun highestId(): Long?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun save(record: HistoryRecordEntity): Long

    @Query("UPDATE historyrecords SET resolvedResult = :resolvedResult, resolvedAt = :resolvedAt WHERE id = :id")
    abstract suspend fun markResolved(id: Long, resolvedResult: ResolvedResult, resolvedAt: Long)

    @Query("UPDATE historyrecords SET initialResult = :initialResult WHERE id = :id")
    abstract suspend fun setInitialResult(id: Long, initialResult: InitialResult)

    @Query("UPDATE historyrecords SET totalAmountDelivered = :totalAmountDelivered WHERE id = :id")
    abstract suspend fun setTotalAmountDelivered(id: Long, totalAmountDelivered: Double?)

    /** Every record. Room on iOS has no clearAllTables of the database, so the plugin clears the history here. */
    @Query("DELETE FROM historyrecords")
    abstract suspend fun deleteAll()
}
