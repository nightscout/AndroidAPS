package app.aaps.pump.omnipod.omnipod5.di

import app.aaps.core.interfaces.utils.applicationSupportPath
import app.aaps.pump.omnipod.omnipod5.history.HistoryMapper
import app.aaps.pump.omnipod.omnipod5.history.O5History
import app.aaps.pump.omnipod.omnipod5.history.database.HistoryRecordDao
import app.aaps.pump.omnipod.omnipod5.history.database.O5HistoryDatabase
import app.aaps.pump.omnipod.omnipod5.history.database.openO5HistoryDatabase
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

/**
 * The Omnipod 5 history database on iOS, in Application Support ([applicationSupportPath] says why). The Android
 * counterpart is `O5HistoryBindings`, and this provides the same four things, so nothing the history screen asks for
 * is missing on one platform only.
 *
 * It is not contributed by itself. `O5IosRegistration` includes it, so the database is in the graph only where the
 * driver is registered, as [O5Registration] asks.
 */
@BindingContainer
object O5HistoryIosBindings {

    @Provides
    @SingleIn(AppScope::class)
    fun provideDatabase(): O5HistoryDatabase = openO5HistoryDatabase(applicationSupportPath(O5HistoryDatabase.FILE_NAME))

    @Provides
    @SingleIn(AppScope::class)
    fun provideDao(database: O5HistoryDatabase): HistoryRecordDao = database.historyRecordDao()

    // HistoryMapper holds no state, so one instance is enough, as on Android.
    @Provides
    @SingleIn(AppScope::class)
    fun provideMapper(): HistoryMapper = HistoryMapper()

    @Provides
    @SingleIn(AppScope::class)
    fun provideHistory(dao: HistoryRecordDao, mapper: HistoryMapper): O5History = O5History(dao, mapper)
}
