package app.aaps.pump.tandem.common.database.dao

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import app.aaps.pump.tandem.common.database.data.entity.TandemQualifyingEventEntity

@Dao
abstract class TandemQualifyingEventsDao {

    @Query("SELECT * from qualifying_events WHERE pumpSerial=:serialNo AND dateTime >= :since order by id desc")
    abstract suspend fun allSinceWithSerialBlocking(serialNo: Int, since: Long): List<TandemQualifyingEventEntity>

    @Query("SELECT * from qualifying_events WHERE pumpSerial=:serialNo order by id desc limit 30")
    abstract suspend fun getLast30ItemsWithSerialBlocking(serialNo: Int): List<TandemQualifyingEventEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun save(tandemHistoryRecordEntity: TandemQualifyingEventEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun saveAll(list: List<TandemQualifyingEventEntity>)

    @Query("SELECT COUNT(*) FROM qualifying_events")
    abstract suspend fun getEventsCount(): Long


}