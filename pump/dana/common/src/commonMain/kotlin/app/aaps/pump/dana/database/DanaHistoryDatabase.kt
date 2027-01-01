package app.aaps.pump.dana.database

import androidx.room3.ConstructedBy
import androidx.room3.Database
import androidx.room3.RoomDatabase
import androidx.room3.RoomDatabaseConstructor

/**
 * The Dana pump history, read from the pump and shown on its history screen.
 *
 * The class is shared so that Room can build it on every platform (`@ConstructedBy`). Each platform opens its own
 * file named [FILE_NAME]: Android in `DanaHistoryBindings`, iOS in `DanaHistoryIosBindings`.
 */
@Database(
    entities = [DanaHistoryRecord::class],
    exportSchema = true,
    version = DanaHistoryDatabase.VERSION
)
@ConstructedBy(DanaHistoryDatabaseConstructor::class)
abstract class DanaHistoryDatabase : RoomDatabase() {

    abstract fun historyRecordDao(): DanaHistoryRecordDao

    companion object {

        const val VERSION = 1
        const val FILE_NAME = "dana_database.db"
    }
}

// Room writes the actual for each target, so its processor runs for every target (build.gradle.kts).
@Suppress("NO_ACTUAL_FOR_EXPECT")
internal expect object DanaHistoryDatabaseConstructor : RoomDatabaseConstructor<DanaHistoryDatabase> {

    override fun initialize(): DanaHistoryDatabase
}
