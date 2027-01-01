package app.aaps.database.daos

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import app.aaps.database.entities.TABLE_USER_ENTRY
import app.aaps.database.entities.UserEntry

@Dao
interface UserEntryDao {

    @Insert
    suspend fun insert(userEntry: UserEntry)

    @Query("DELETE FROM $TABLE_USER_ENTRY WHERE timestamp < :than")
    suspend fun deleteOlderThan(than: Long): Int

    @Query("SELECT * FROM $TABLE_USER_ENTRY WHERE timestamp >= :timestamp ORDER BY timestamp DESC")
    suspend fun getUserEntryDataFromTime(timestamp: Long): List<UserEntry>

    @Query("SELECT * FROM $TABLE_USER_ENTRY WHERE (timestamp >= :timestamp) AND (source != :excludeSource) ORDER BY timestamp DESC")
    suspend fun getUserEntryFilteredDataFromTime(excludeSource: String, timestamp: Long): List<UserEntry>
}
