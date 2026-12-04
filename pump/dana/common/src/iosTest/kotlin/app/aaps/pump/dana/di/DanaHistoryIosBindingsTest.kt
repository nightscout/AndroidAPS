package app.aaps.pump.dana.di

import app.aaps.pump.dana.comm.RecordTypes
import app.aaps.pump.dana.database.DanaHistoryDatabase
import app.aaps.pump.dana.database.DanaHistoryRecord
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.runBlocking
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The Dana history database opened on iOS, with no pump.
 *
 * This is what proves that Room's processor wrote the constructor for the iOS targets and that the builder works on
 * the simulator: before it, the database was built into the app but never opened on iOS.
 */
@OptIn(ExperimentalForeignApi::class)
class DanaHistoryIosBindingsTest {

    private val opened = mutableListOf<Pair<DanaHistoryDatabase, String>>()

    private fun open(path: String = NSTemporaryDirectory() + "dana_history_${NSUUID().UUIDString}.db"): DanaHistoryDatabase =
        openDanaHistoryDatabase(path).also { opened += it to path }

    @AfterTest
    fun closeAndDelete() {
        opened.forEach { (database, path) ->
            database.close()
            SUFFIXES.forEach { NSFileManager.defaultManager.removeItemAtPath(path + it, null) }
        }
    }

    @Test
    fun `a record is written and read back by its type and then deleted`() = runBlocking {
        val dao = open().historyRecordDao()
        val bolus = DanaHistoryRecord(timestamp = 1_000L, code = BOLUS, value = 1.5, bolusType = "S")
        val refill = DanaHistoryRecord(timestamp = 2_000L, code = REFILL, value = 100.0)

        dao.createOrUpdate(bolus)
        dao.createOrUpdate(refill)
        assertEquals(listOf(bolus), dao.allFromByType(0L, BOLUS))

        dao.deleteAll()
        assertEquals(emptyList(), dao.allFromByType(0L, BOLUS))
        assertEquals(emptyList(), dao.allFromByType(0L, REFILL))
    }

    @Test
    fun `only records from the time on are read and the newest comes first`() = runBlocking {
        val dao = open().historyRecordDao()
        listOf(1_000L, 3_000L, 2_000L).forEach { dao.createOrUpdate(DanaHistoryRecord(timestamp = it, code = BOLUS)) }

        assertEquals(listOf(3_000L, 2_000L), dao.allFromByType(2_000L, BOLUS).map { it.timestamp })
    }

    /** The pump sends a record again when its history is read again. The time is the key, so it is stored once. */
    @Test
    fun `a record with the same time replaces the one stored`() = runBlocking {
        val dao = open().historyRecordDao()
        dao.createOrUpdate(DanaHistoryRecord(timestamp = 1_000L, code = BOLUS, value = 1.0))
        dao.createOrUpdate(DanaHistoryRecord(timestamp = 1_000L, code = BOLUS, value = 2.0))

        assertEquals(listOf(2.0), dao.allFromByType(0L, BOLUS).map { it.value })
    }

    /** The records outlive the app: a second open of the same file reads what the first one wrote. */
    @Test
    fun `the records are still there after the database is opened again`() = runBlocking {
        val path = NSTemporaryDirectory() + "dana_history_${NSUUID().UUIDString}.db"
        val first = open(path)
        first.historyRecordDao().createOrUpdate(DanaHistoryRecord(timestamp = 1_000L, code = BOLUS, value = 1.5))
        first.close()

        assertEquals(listOf(1.5), open(path).historyRecordDao().allFromByType(0L, BOLUS).map { it.value })
    }

    /** The app's file is in Application Support, not in Documents, which the Files app can show. */
    @Test
    fun `the app's file is in Application Support`() {
        val path = applicationSupportPath(DanaHistoryDatabase.FILE_NAME)

        assertTrue(path.endsWith("/Library/Application Support/${DanaHistoryDatabase.FILE_NAME}"), path)
        assertTrue(NSFileManager.defaultManager.fileExistsAtPath(path.removeSuffix("/${DanaHistoryDatabase.FILE_NAME}")))
    }

    private companion object {

        const val BOLUS = RecordTypes.RECORD_TYPE_BOLUS
        const val REFILL = RecordTypes.RECORD_TYPE_REFILL

        /** The database and the two files SQLite keeps beside it. */
        val SUFFIXES = listOf("", "-wal", "-shm")
    }
}
