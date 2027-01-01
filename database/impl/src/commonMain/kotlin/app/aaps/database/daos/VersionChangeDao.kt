package app.aaps.database.daos

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import app.aaps.database.entities.TABLE_VERSION_CHANGES
import app.aaps.database.entities.VersionChange

@Dao
interface VersionChangeDao {

    @Insert
    suspend fun insert(versionChange: VersionChange)

    @Query("DELETE FROM $TABLE_VERSION_CHANGES WHERE timestamp < :than")
    suspend fun deleteOlderThan(than: Long): Int

    @Query("SELECT * FROM $TABLE_VERSION_CHANGES ORDER BY id DESC LIMIT 1")
    suspend fun getMostRecentVersionChange(): VersionChange?

    @Query("SELECT * FROM $TABLE_VERSION_CHANGES WHERE timestamp > :since AND timestamp <= :until LIMIT :limit OFFSET :offset")
    suspend fun getNewEntriesSince(since: Long, until: Long, limit: Int, offset: Int): List<VersionChange>

}