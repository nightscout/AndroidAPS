package app.aaps.database.daos

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import androidx.room3.Update
import app.aaps.database.entities.DeviceStatus
import app.aaps.database.entities.TABLE_DEVICE_STATUS

@Dao
internal interface DeviceStatusDao {

    @Insert
    suspend fun insert(entry: DeviceStatus): Long

    @Update
    suspend fun update(entry: DeviceStatus)

    @Query("SELECT * FROM $TABLE_DEVICE_STATUS WHERE id = :id")
    suspend fun findById(id: Long): DeviceStatus?

    @Query("DELETE FROM $TABLE_DEVICE_STATUS")
    suspend fun deleteAllEntries()

    @Query("DELETE FROM $TABLE_DEVICE_STATUS WHERE timestamp < :than")
    suspend fun deleteOlderThan(than: Long): Int

    /** The time of the oldest device status, null when there is none. */
    @Query("SELECT MIN(timestamp) FROM $TABLE_DEVICE_STATUS")
    suspend fun getOldestTimestamp(): Long?

    @Query("SELECT id FROM $TABLE_DEVICE_STATUS ORDER BY id DESC limit 1")
    suspend fun getLastId(): Long?

    @Query("SELECT * FROM $TABLE_DEVICE_STATUS WHERE nightscoutId = :nsId")
    suspend fun findByNSId(nsId: String): DeviceStatus?

    // for WS we need 1 record only
    @Query("SELECT * FROM $TABLE_DEVICE_STATUS WHERE id > :id AND nightscoutId IS NULL ORDER BY id ASC limit 1")
    suspend fun getNextModifiedOrNewAfter(id: Long): DeviceStatus?
}