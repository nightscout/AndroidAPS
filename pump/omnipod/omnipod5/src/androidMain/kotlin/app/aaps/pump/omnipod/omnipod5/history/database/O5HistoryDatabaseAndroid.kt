package app.aaps.pump.omnipod.omnipod5.history.database

import android.content.Context
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** Opens the history file that the driver always had on Android, so the records of before stay. */
internal fun openO5HistoryDatabase(context: Context, name: String = O5HistoryDatabase.FILE_NAME): O5HistoryDatabase =
    Room.databaseBuilder(context.applicationContext, O5HistoryDatabase::class.java, name)
        .addMigrations(MIGRATION_1_2)
        .build()

/** Version 1 had no `resolvedAt`. */
private val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(database: SupportSQLiteDatabase) {
        database.execSQL("ALTER TABLE historyrecords ADD COLUMN resolvedAt INTEGER")
    }
}
