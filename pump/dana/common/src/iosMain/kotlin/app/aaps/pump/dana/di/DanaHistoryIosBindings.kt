package app.aaps.pump.dana.di

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import app.aaps.core.interfaces.utils.applicationSupportPath
import app.aaps.pump.dana.database.DanaHistoryDatabase
import app.aaps.pump.dana.database.DanaHistoryRecordDao
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO

/**
 * The Dana history database on iOS, in Application Support ([applicationSupportPath] says why). The Android counterpart
 * is `DanaHistoryBindings`.
 */
@ContributesTo(AppScope::class)
@BindingContainer
object DanaHistoryIosBindings {

    @Provides
    @SingleIn(AppScope::class)
    fun provideDatabase(): DanaHistoryDatabase = openDanaHistoryDatabase(applicationSupportPath(DanaHistoryDatabase.FILE_NAME))

    @Provides
    @SingleIn(AppScope::class)
    fun provideHistoryRecordDao(danaHistoryDatabase: DanaHistoryDatabase): DanaHistoryRecordDao =
        danaHistoryDatabase.historyRecordDao()
}

/** Opens the database at [path]. The same driver as the AAPS database: SQLite built from source, the same on every platform. */
internal fun openDanaHistoryDatabase(path: String): DanaHistoryDatabase =
    Room.databaseBuilder<DanaHistoryDatabase>(name = path)
        .setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
        .fallbackToDestructiveMigration(false)
        .build()
