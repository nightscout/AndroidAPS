package app.aaps.pump.omnipod.eros.history.database

import android.content.Context
import androidx.room3.Database
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver

@Database(
    entities = [ErosHistoryRecordEntity::class],
    exportSchema = false,
    version = ErosHistoryDatabase.VERSION
)
abstract class ErosHistoryDatabase : RoomDatabase() {

    abstract fun historyRecordDao(): ErosHistoryRecordDao

    companion object {

        const val VERSION = 1

        fun build(context: Context) =
            Room.databaseBuilder(
                context.applicationContext,
                ErosHistoryDatabase::class.java,
                "omnipod_eros_history_database.db"
            )
                .setDriver(BundledSQLiteDriver())
                .fallbackToDestructiveMigration(false)
                .build()
    }
}
