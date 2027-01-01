package app.aaps.pump.diaconn.di

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import app.aaps.core.interfaces.utils.applicationSupportPath
import app.aaps.pump.diaconn.database.DiaconnHistoryDatabase
import app.aaps.pump.diaconn.database.DiaconnHistoryRecordDao
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO

/**
 * The Diaconn history database on iOS, in Application Support ([applicationSupportPath] says why). The Android
 * counterpart is `DiaconnHistoryBindings`.
 */
@ContributesTo(AppScope::class)
@BindingContainer
object DiaconnHistoryIosBindings {

    @Provides
    @SingleIn(AppScope::class)
    fun provideDatabase(): DiaconnHistoryDatabase = openDiaconnHistoryDatabase(applicationSupportPath(DiaconnHistoryDatabase.FILE_NAME))

    @Provides
    @SingleIn(AppScope::class)
    fun provideHistoryRecordDao(diaconnHistoryDatabase: DiaconnHistoryDatabase): DiaconnHistoryRecordDao =
        diaconnHistoryDatabase.historyRecordDao()
}

/** Opens the database at [path]. The same driver as the AAPS database: SQLite built from source, the same on every platform. */
internal fun openDiaconnHistoryDatabase(path: String): DiaconnHistoryDatabase =
    Room.databaseBuilder<DiaconnHistoryDatabase>(name = path)
        .setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
        .fallbackToDestructiveMigration(false)
        .build()
