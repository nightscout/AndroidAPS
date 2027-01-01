package app.aaps.pump.equil.di

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import app.aaps.core.interfaces.utils.applicationSupportPath
import app.aaps.pump.equil.database.EquilHistoryDatabase
import app.aaps.pump.equil.database.EquilHistoryPumpDao
import app.aaps.pump.equil.database.EquilHistoryRecordDao
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO

/**
 * The Equil history database on iOS, in Application Support ([applicationSupportPath] says why). Included by
 * [EquilIosRegistration]. The Android counterpart is `EquilHistoryBindings`.
 */
@BindingContainer
object EquilHistoryIosBindings {

    @Provides
    @SingleIn(AppScope::class)
    fun provideDatabase(): EquilHistoryDatabase = openEquilHistoryDatabase(applicationSupportPath(EquilHistoryDatabase.FILE_NAME))

    @Provides
    @SingleIn(AppScope::class)
    fun provideHistoryRecordDao(equilHistoryDatabase: EquilHistoryDatabase): EquilHistoryRecordDao =
        equilHistoryDatabase.historyRecordDao()

    @Provides
    @SingleIn(AppScope::class)
    fun provideHistoryPumpDao(equilHistoryDatabase: EquilHistoryDatabase): EquilHistoryPumpDao =
        equilHistoryDatabase.historyPumpDao()
}

/** Opens the database at [path]. The same driver as the AAPS database: SQLite built from source, the same on every platform. */
internal fun openEquilHistoryDatabase(path: String): EquilHistoryDatabase =
    Room.databaseBuilder<EquilHistoryDatabase>(name = path)
        .setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
        .fallbackToDestructiveMigration(false)
        .build()
