package app.aaps.pump.diaconn.di

import android.content.Context
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import app.aaps.pump.diaconn.database.DiaconnHistoryDatabase
import app.aaps.pump.diaconn.database.DiaconnHistoryRecordDao
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

/** The Diaconn history database on Android: the file the driver always had, so the records of before stay. */
@ContributesTo(AppScope::class)
@BindingContainer
object DiaconnHistoryBindings {

    @Provides
    @SingleIn(AppScope::class)
    fun provideDatabase(context: Context): DiaconnHistoryDatabase =
        Room.databaseBuilder(context.applicationContext, DiaconnHistoryDatabase::class.java, DiaconnHistoryDatabase.FILE_NAME)
            .setDriver(BundledSQLiteDriver())
            .fallbackToDestructiveMigration(false)
            .build()

    @Provides
    @SingleIn(AppScope::class)
    fun provideHistoryRecordDao(diaconnHistoryDatabase: DiaconnHistoryDatabase): DiaconnHistoryRecordDao =
        diaconnHistoryDatabase.historyRecordDao()
}
