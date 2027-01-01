package app.aaps.pump.omnipod.dash.history.database

import androidx.room3.ConstructedBy
import androidx.room3.Database
import androidx.room3.RoomDatabase
import androidx.room3.RoomDatabaseConstructor
import androidx.room3.ColumnTypeConverters

/**
 * The history of the commands that AAPS sent to the pod, shown on the pod history screen.
 *
 * The class is shared so that Room can build it on every platform (`@ConstructedBy`). Each platform opens its own file
 * named [FILE_NAME]: Android in `OmnipodDashHistoryBindings`, iOS in `DashHistoryIosBindings`.
 */
@Database(
    entities = [HistoryRecordEntity::class],
    exportSchema = false,
    version = DashHistoryDatabase.VERSION
)
@ColumnTypeConverters(Converters::class)
@ConstructedBy(DashHistoryDatabaseConstructor::class)
abstract class DashHistoryDatabase : RoomDatabase() {

    abstract fun historyRecordDao(): HistoryRecordDao

    companion object {

        const val VERSION = 4
        const val FILE_NAME = "omnipod_dash_history_database.db"
    }
}

// Room writes the actual for each target, so its processor runs for every target (build.gradle.kts).
@Suppress("NO_ACTUAL_FOR_EXPECT")
internal expect object DashHistoryDatabaseConstructor : RoomDatabaseConstructor<DashHistoryDatabase> {

    override fun initialize(): DashHistoryDatabase
}
