package app.aaps.pump.omnipod.omnipod5.history.database

import androidx.room3.ConstructedBy
import androidx.room3.Database
import androidx.room3.RoomDatabase
import androidx.room3.RoomDatabaseConstructor
import androidx.room3.ColumnTypeConverters

/**
 * The history of the commands that AAPS sent to the pod, shown on the pod history screen.
 *
 * The class is shared so that Room can build it on every platform (`@ConstructedBy`). Each platform opens its own file
 * named [FILE_NAME], both of them in `openO5HistoryDatabase`: on Android with the migration from version 1, on iOS
 * without it, because the driver has never run there and so no version 1 file can exist.
 */
@Database(entities = [HistoryRecordEntity::class], version = O5HistoryDatabase.VERSION, exportSchema = false)
@ColumnTypeConverters(Converters::class)
@ConstructedBy(O5HistoryDatabaseConstructor::class)
abstract class O5HistoryDatabase : RoomDatabase() {

    abstract fun historyRecordDao(): HistoryRecordDao

    companion object {

        const val VERSION = 2
        const val FILE_NAME = "omnipod_o5_history_database.db"
    }
}

// Room writes the actual for each target, so its processor runs for every target (build.gradle.kts).
@Suppress("NO_ACTUAL_FOR_EXPECT")
internal expect object O5HistoryDatabaseConstructor : RoomDatabaseConstructor<O5HistoryDatabase> {

    override fun initialize(): O5HistoryDatabase
}
