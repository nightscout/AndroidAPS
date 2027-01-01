package app.aaps.pump.omnipod.omnipod5.history.database

import android.content.Context
import androidx.room3.Room
import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL

/**
 * Opens the history file that the driver always had on Android, so the records of before stay.
 *
 * A test on the PC gives its own [driver]: the bundled SQLite for Android has no library for a PC.
 */
internal fun openO5HistoryDatabase(
    context: Context,
    name: String = O5HistoryDatabase.FILE_NAME,
    driver: SQLiteDriver = BundledSQLiteDriver()
): O5HistoryDatabase =
    Room.databaseBuilder(context.applicationContext, O5HistoryDatabase::class.java, name)
        .setDriver(driver)
        .addMigrations(MIGRATION_1_2)
        .build()

/** Version 1 had no `resolvedAt`. */
private val MIGRATION_1_2 = object : Migration(1, 2) {
    override suspend fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE historyrecords ADD COLUMN resolvedAt INTEGER")
    }
}
