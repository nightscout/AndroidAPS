package app.aaps.pump.tandem.common.database

import android.content.Context
import androidx.room3.AutoMigration
import androidx.room3.Database
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.room3.migration.Migration
import androidx.room3.useWriterConnection
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import app.aaps.pump.tandem.common.database.dao.TandemCleanupDao
import app.aaps.pump.tandem.common.database.dao.TandemHistoryRecordDao
import app.aaps.pump.tandem.common.database.dao.TandemQualifyingEventsDao
import app.aaps.pump.tandem.common.database.dao.TandemSiteChangeDao
import app.aaps.pump.tandem.common.database.data.entity.TandemHistoryRecordEntity
import app.aaps.pump.tandem.common.database.data.entity.TandemQualifyingEventEntity
import app.aaps.pump.tandem.common.database.data.entity.TandemSiteChangeEntity


@Database(
    entities = [TandemHistoryRecordEntity::class,
                TandemQualifyingEventEntity::class,
                TandemSiteChangeEntity::class],
    exportSchema = true,
    version = TandemPumpDatabase.VERSION,
    autoMigrations = [AutoMigration(from = 1, to = 2),
        AutoMigration(from = 4, to = 5)]
)
abstract class TandemPumpDatabase : RoomDatabase() {

    abstract fun historyRecordDao(): TandemHistoryRecordDao

    abstract fun qualifyingEventsDao(): TandemQualifyingEventsDao

    abstract fun siteChangeDao() : TandemSiteChangeDao

    abstract fun cleanupDao(): TandemCleanupDao

    /** Moves the write-ahead log into the database file and makes the log file empty. Gets the space back after large deletes. */
    suspend fun truncateWal() {
        useWriterConnection { connection ->
            connection.usePrepared("PRAGMA wal_checkpoint(TRUNCATE)") { it.step() }
        }
    }

    companion object {

        const val VERSION = 5

        /** Makes the database. The file is opened by the first query, so nothing happens for a user with another pump. */
        fun build(context: Context, driver: SQLiteDriver = BundledSQLiteDriver()): TandemPumpDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                TandemPumpDatabase::class.java,
                "tandem_pump_database.db")
                .setDriver(driver)
                .addMigrations(MIGRATION_2_3, MIGRATION_3_4)
                .fallbackToDestructiveMigration(dropAllTables = true)
                .build()

        // 2 -> 3 added indexes for faster access and for easier cleanup
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override suspend fun migrate(connection: SQLiteConnection) {
                connection.execSQL("CREATE INDEX IF NOT EXISTS idx_history_records_pumpTime ON history_records(pumpTime)")
                connection.execSQL("CREATE INDEX IF NOT EXISTS idx_qualifying_events_dateTime ON qualifying_events(dateTime)")
            }
        }

        // New: idempotent, aligns runtime with Room’s EXPECTED schema for v4
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override suspend fun migrate(connection: SQLiteConnection) {
                connection.execSQL("CREATE INDEX IF NOT EXISTS idx_history_records_pumpTime ON history_records(pumpTime)")
                connection.execSQL("CREATE INDEX IF NOT EXISTS idx_qualifying_events_dateTime ON qualifying_events(dateTime)")
            }
        }

    }


}


