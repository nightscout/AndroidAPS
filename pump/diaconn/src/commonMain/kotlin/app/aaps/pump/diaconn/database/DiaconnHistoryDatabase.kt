package app.aaps.pump.diaconn.database

import androidx.room3.ConstructedBy
import androidx.room3.Database
import androidx.room3.RoomDatabase
import androidx.room3.RoomDatabaseConstructor

const val TABLE_DIACONN_HISTORY = "diaconnHistory"

/**
 * The Diaconn G8 pump history, read from the pump log and shown on the history screen.
 *
 * The class is shared so that Room can build it on every platform (`@ConstructedBy`). Each platform opens its own file
 * named [FILE_NAME]: Android in `DiaconnHistoryBindings`, iOS in `DiaconnHistoryIosBindings`.
 */
@Database(
    entities = [DiaconnHistoryRecord::class],
    exportSchema = true,
    version = DiaconnHistoryDatabase.VERSION
)
@ConstructedBy(DiaconnHistoryDatabaseConstructor::class)
abstract class DiaconnHistoryDatabase : RoomDatabase() {

    abstract fun historyRecordDao(): DiaconnHistoryRecordDao

    companion object {

        const val VERSION = 2
        const val FILE_NAME = "diaconn_database.db"
    }
}

// Room writes the actual for each target, so its processor runs for every target (build.gradle.kts).
@Suppress("NO_ACTUAL_FOR_EXPECT")
internal expect object DiaconnHistoryDatabaseConstructor : RoomDatabaseConstructor<DiaconnHistoryDatabase> {

    override fun initialize(): DiaconnHistoryDatabase
}
