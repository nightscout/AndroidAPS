package app.aaps.pump.omnipod.omnipod5.history.database

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO

/**
 * Opens the history file at [path]. The same driver as the AAPS database: SQLite built from source, the same on every
 * platform.
 *
 * There is no migration here, unlike the Android side. The driver has never run on an iPhone, so there can be no
 * version 1 file to migrate. `fallbackToDestructiveMigration(false)` makes a file that does not match fail loudly
 * rather than be dropped, which is what it must do for a file that holds pod history.
 */
internal fun openO5HistoryDatabase(path: String): O5HistoryDatabase =
    Room.databaseBuilder<O5HistoryDatabase>(name = path)
        .setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
        .fallbackToDestructiveMigration(false)
        .build()
