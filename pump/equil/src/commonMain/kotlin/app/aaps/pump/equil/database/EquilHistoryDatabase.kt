package app.aaps.pump.equil.database

import androidx.room3.ConstructedBy
import androidx.room3.Database
import androidx.room3.RoomDatabase
import androidx.room3.RoomDatabaseConstructor
import androidx.room3.ColumnTypeConverters

const val TABLE_EQUIL_HISTORY_PUMP = "equilHistoryPump"
const val TABLE_EQUIL_HISTORY_RECORD = "equilHistoryRecord"

/**
 * The Equil history: the commands AAPS sent and the pump log it read.
 *
 * The class is shared so that Room can build it on every platform (`@ConstructedBy`). Android opens the file
 * [FILE_NAME] in `EquilHistoryBindings`.
 */
@Database(
    entities = [EquilHistoryPump::class, EquilHistoryRecord::class],
    exportSchema = true,
    version = EquilHistoryDatabase.VERSION
)
@ColumnTypeConverters(Converters::class)
@ConstructedBy(EquilHistoryDatabaseConstructor::class)
abstract class EquilHistoryDatabase : RoomDatabase() {

    abstract fun historyRecordDao(): EquilHistoryRecordDao
    abstract fun historyPumpDao(): EquilHistoryPumpDao

    companion object {

        const val VERSION = 11
        const val FILE_NAME = "equil_database.db"
    }
}

// Room writes the actual for each target, so its processor runs for every target (build.gradle.kts).
@Suppress("NO_ACTUAL_FOR_EXPECT")
internal expect object EquilHistoryDatabaseConstructor : RoomDatabaseConstructor<EquilHistoryDatabase> {
    override fun initialize(): EquilHistoryDatabase
}
