package app.aaps.pump.tandem.common.database.dao

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import app.aaps.pump.tandem.common.database.data.entity.TandemSiteChangeEntity

@Dao
abstract class TandemSiteChangeDao {

    @Query("SELECT * from site_change WHERE pumpSerial=:serialNo AND storedInEvent = false order by dateTime")
    abstract suspend fun allNotStoredWithSerialBlocking(serialNo: Long): List<TandemSiteChangeEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun save(tandemSiteChangeEntity: TandemSiteChangeEntity)

    @Query("SELECT COUNT(*) FROM site_change")
    abstract suspend fun getSiteChangesCount(): Long

    @Query("UPDATE site_change SET storedInEvent=true WHERE id=:id")
    abstract suspend fun updateSiteChangeWithStoredInEventTrue(id: Long)

}