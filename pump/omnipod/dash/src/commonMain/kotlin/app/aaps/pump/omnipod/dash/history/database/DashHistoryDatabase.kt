package app.aaps.pump.omnipod.dash.history.database

import androidx.room.ConstructedBy
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.RoomDatabaseConstructor
import androidx.room.TypeConverters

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
@TypeConverters(Converters::class)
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
