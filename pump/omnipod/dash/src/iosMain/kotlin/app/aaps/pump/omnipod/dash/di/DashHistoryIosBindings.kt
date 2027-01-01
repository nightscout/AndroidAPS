package app.aaps.pump.omnipod.dash.di

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.utils.applicationSupportPath
import app.aaps.pump.omnipod.dash.history.DashHistory
import app.aaps.pump.omnipod.dash.history.database.DashHistoryDatabase
import app.aaps.pump.omnipod.dash.history.database.HistoryRecordDao
import app.aaps.pump.omnipod.dash.history.mapper.HistoryMapper
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO

/**
 * The Dash history database on iOS, in Application Support ([applicationSupportPath] says why). The Android
 * counterpart is `OmnipodDashHistoryBindings`.
 *
 * It is not contributed by itself. [DashIosRegistration] includes it, so the database is in the graph only where the
 * driver is registered, as [DashRegistration] asks.
 */
@BindingContainer
object DashHistoryIosBindings {

    @Provides
    @SingleIn(AppScope::class)
    fun provideDatabase(): DashHistoryDatabase = openDashHistoryDatabase(applicationSupportPath(DashHistoryDatabase.FILE_NAME))

    @Provides
    @SingleIn(AppScope::class)
    fun provideHistoryRecordDao(dashHistoryDatabase: DashHistoryDatabase): HistoryRecordDao =
        dashHistoryDatabase.historyRecordDao()

    // HistoryMapper holds no state, so one instance is enough, as on Android.
    @Provides
    @SingleIn(AppScope::class)
    fun provideHistoryMapper(): HistoryMapper = HistoryMapper()

    @Provides
    @SingleIn(AppScope::class)
    fun provideDashHistory(dao: HistoryRecordDao, historyMapper: HistoryMapper, logger: AAPSLogger): DashHistory =
        DashHistory(dao, historyMapper, logger)
}

/** Opens the database at [path]. The same driver as the AAPS database: SQLite built from source, the same on every platform. */
internal fun openDashHistoryDatabase(path: String): DashHistoryDatabase =
    Room.databaseBuilder<DashHistoryDatabase>(name = path)
        .setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
        .fallbackToDestructiveMigration(false)
        .build()
