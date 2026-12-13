package app.aaps.pump.diaconn.di

import app.aaps.pump.diaconn.common.RecordTypes
import app.aaps.pump.diaconn.database.DiaconnHistoryDatabase
import app.aaps.pump.diaconn.database.DiaconnHistoryRecord
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.runBlocking
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The Diaconn history database opened on iOS, with no pump. It proves that Room's processor wrote the constructor for
 * the iOS targets and that the builder works on the simulator.
 */
@OptIn(ExperimentalForeignApi::class)
class DiaconnHistoryIosBindingsTest {

    private val opened = mutableListOf<Pair<DiaconnHistoryDatabase, String>>()

    private fun open(path: String = NSTemporaryDirectory() + "diaconn_history_${NSUUID().UUIDString}.db"): DiaconnHistoryDatabase =
        openDiaconnHistoryDatabase(path).also { opened += it to path }

    @AfterTest
    fun closeAndDelete() {
        opened.forEach { (database, path) ->
            database.close()
            SUFFIXES.forEach { NSFileManager.defaultManager.removeItemAtPath(path + it, null) }
        }
    }

    @Test
    fun aRecordIsWrittenAndReadBackByItsTypeAndThenDeleted() = runBlocking {
        val dao = open().historyRecordDao()
        val bolus = DiaconnHistoryRecord(timestamp = 1_000L, code = BOLUS, value = 1.5, bolusType = "S", lognum = 7, pumpUid = PUMP)
        val refill = DiaconnHistoryRecord(timestamp = 2_000L, code = REFILL, value = 100.0, lognum = 8, pumpUid = PUMP)

        dao.createOrUpdate(bolus)
        dao.createOrUpdate(refill)
        assertEquals(listOf(bolus), dao.allFromByType(0L, BOLUS))

        dao.deleteAll()
        assertEquals(emptyList(), dao.allFromByType(0L, BOLUS))
        assertEquals(emptyList(), dao.allFromByType(0L, REFILL))
    }

    /** Where the next history read starts: the newest log entry of this pump, by wrapping count, then log number. */
    @Test
    fun theLastRecordOfAPumpIsItsNewestLogEntry() = runBlocking {
        val dao = open().historyRecordDao()
        dao.createOrUpdate(DiaconnHistoryRecord(timestamp = 1_000L, code = BOLUS, lognum = 9_998, wrappingCount = 0, pumpUid = PUMP))
        dao.createOrUpdate(DiaconnHistoryRecord(timestamp = 2_000L, code = BOLUS, lognum = 3, wrappingCount = 1, pumpUid = PUMP))
        dao.createOrUpdate(DiaconnHistoryRecord(timestamp = 3_000L, code = BOLUS, lognum = 2, wrappingCount = 1, pumpUid = PUMP))
        dao.createOrUpdate(DiaconnHistoryRecord(timestamp = 4_000L, code = BOLUS, lognum = 9, wrappingCount = 2, pumpUid = "another pump"))

        assertEquals(2_000L, dao.getLastRecord(PUMP)?.timestamp)
        assertNull(dao.getLastRecord("a pump with no records"))
    }

    /** The records outlive the app: a second open of the same file reads what the first one wrote. */
    @Test
    fun theRecordsAreStillThereAfterTheDatabaseIsOpenedAgain() = runBlocking {
        val path = NSTemporaryDirectory() + "diaconn_history_${NSUUID().UUIDString}.db"
        val first = open(path)
        first.historyRecordDao().createOrUpdate(DiaconnHistoryRecord(timestamp = 1_000L, code = BOLUS, value = 1.5, pumpUid = PUMP))
        first.close()

        assertEquals(listOf(1.5), open(path).historyRecordDao().allFromByType(0L, BOLUS).map { it.value })
    }

    private companion object {

        const val BOLUS = RecordTypes.RECORD_TYPE_BOLUS
        const val REFILL = RecordTypes.RECORD_TYPE_REFILL
        const val PUMP = "75-71-22-03-15-007-01234"

        /** The database and the two files SQLite keeps beside it. */
        val SUFFIXES = listOf("", "-wal", "-shm")
    }
}
