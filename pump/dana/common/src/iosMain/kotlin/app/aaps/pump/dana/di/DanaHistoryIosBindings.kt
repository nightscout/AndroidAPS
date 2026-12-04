package app.aaps.pump.dana.di

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import app.aaps.pump.dana.database.DanaHistoryDatabase
import app.aaps.pump.dana.database.DanaHistoryRecordDao
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSURL
import platform.Foundation.NSUserDomainMask

/**
 * The Dana history database on iOS. The Android counterpart is `DanaHistoryBindings`.
 *
 * The file is in Application Support, like the AAPS database (`IosAppDatabaseBuilder`), not in Documents: Documents
 * can be shown in the Files app, where a user could delete it, and Room would then quietly start an empty one. Application
 * Support is private to the app and still in the phone backup.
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

/**
 * A file in Application Support, making the directory if it is not there yet: iOS does not create it for the app, and
 * SQLite cannot create a file in a directory that does not exist.
 *
 * `IosAppDatabaseBuilder` has the same few lines. It is not shared, because `:database:impl` depends on no other module
 * and this one would be the first.
 */
@OptIn(ExperimentalForeignApi::class)
internal fun applicationSupportPath(fileName: String): String {
    val manager = NSFileManager.defaultManager
    val base = manager.URLsForDirectory(directory = NSApplicationSupportDirectory, inDomains = NSUserDomainMask).first() as NSURL
    base.path?.let { path ->
        if (!manager.fileExistsAtPath(path)) {
            manager.createDirectoryAtPath(path, withIntermediateDirectories = true, attributes = null, error = null)
        }
    }
    return requireNotNull(base.URLByAppendingPathComponent(fileName)?.path) { "could not place $fileName inside $base" }
}
