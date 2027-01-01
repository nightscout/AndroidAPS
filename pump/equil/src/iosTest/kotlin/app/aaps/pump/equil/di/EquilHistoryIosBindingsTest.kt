package app.aaps.pump.equil.di

import app.aaps.core.interfaces.profile.Profile
import app.aaps.pump.equil.database.BolusType
import app.aaps.pump.equil.database.EquilBasalValuesRecord
import app.aaps.pump.equil.database.EquilBolusRecord
import app.aaps.pump.equil.database.EquilHistoryDatabase
import app.aaps.pump.equil.database.EquilHistoryPump
import app.aaps.pump.equil.database.EquilHistoryRecord
import app.aaps.pump.equil.database.EquilTempBasalRecord
import app.aaps.pump.equil.database.ResolvedResult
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
 * The Equil history database opened on iOS, with no pump. It proves that Room's processor wrote the constructor for
 * the iOS targets, that the builder works on the simulator, and that the converters (the basal segments as JSON, the
 * bolus type as text) read back what they wrote.
 */
@OptIn(ExperimentalForeignApi::class)
class EquilHistoryIosBindingsTest {

    private val opened = mutableListOf<Pair<EquilHistoryDatabase, String>>()

    private fun open(path: String = NSTemporaryDirectory() + "equil_history_${NSUUID().UUIDString}.db"): EquilHistoryDatabase =
        openEquilHistoryDatabase(path).also { opened += it to path }

    @AfterTest
    fun closeAndDelete() {
        opened.forEach { (database, path) ->
            database.close()
            SUFFIXES.forEach { NSFileManager.defaultManager.removeItemAtPath(path + it, null) }
        }
    }

    @Test
    fun eachKindOfRecordIsReadBackAsItWasWritten() = runBlocking {
        val dao = open().historyRecordDao()
        val bolus = EquilHistoryRecord(EquilHistoryRecord.EventType.SET_BOLUS, 1_000L, SERIAL).apply {
            bolusRecord = EquilBolusRecord(amount = 0.45, bolusType = BolusType.SMB, startTime = 1_000L)
            resolvedStatus = ResolvedResult.SUCCESS
        }
        val tempBasal = EquilHistoryRecord(EquilHistoryRecord.EventType.SET_TEMPORARY_BASAL, 2_000L, SERIAL).apply {
            tempBasalRecord = EquilTempBasalRecord(duration = 30, rate = 2.0, startTime = 2_000L)
        }
        val basal = EquilHistoryRecord(EquilHistoryRecord.EventType.SET_BASAL_PROFILE, 3_000L, SERIAL).apply {
            basalValuesRecord = EquilBasalValuesRecord(listOf(Profile.ProfileValue(0, 1.075), Profile.ProfileValue(21_600, 0.9)))
        }
        bolus.id = dao.insert(bolus)
        tempBasal.id = dao.insert(tempBasal)
        basal.id = dao.insert(basal)

        // Newest first.
        assertEquals(listOf(basal, tempBasal, bolus), dao.allSince(0L, 10_000L))
        assertEquals(listOf(tempBasal), dao.allSince(1_500L, 2_500L))
    }

    @Test
    fun anUpdateChangesTheStoredRecord() = runBlocking {
        val dao = open().historyRecordDao()
        val record = EquilHistoryRecord(EquilHistoryRecord.EventType.READ_DEVICES, 1_000L, SERIAL)
        record.id = dao.insert(record)

        record.resolvedStatus = ResolvedResult.CONNECT_ERROR
        record.resolvedAt = 1_500L
        assertEquals(1, dao.update(record))

        assertEquals(listOf(record), dao.allSince(0L, 10_000L))
    }

    /** The newest pump log entry of one pump since a time. It decides where the next history read starts. */
    @Test
    fun theNewestPumpEventOfAPumpIsFound() = runBlocking {
        val dao = open().historyPumpDao()
        dao.insert(pumpEvent(eventTimestamp = 1_000L, eventIndex = 10))
        dao.insert(pumpEvent(eventTimestamp = 3_000L, eventIndex = 12))
        dao.insert(pumpEvent(eventTimestamp = 2_000L, eventIndex = 11))
        dao.insert(pumpEvent(eventTimestamp = 4_000L, eventIndex = 99, serialNumber = "another pump"))

        assertEquals(12, dao.newestLoggedSince(SERIAL, 0L)?.eventIndex)
        assertEquals(listOf(10, 11, 12), dao.allFromByType(0L, 10_000L, SERIAL).map { it.eventIndex }.sorted())
        assertNull(dao.newestLoggedSince("a pump with no events", 0L))
    }

    /** "Reset databases" empties both tables. New records are taken after it, and no old id is given again. */
    @Test
    fun aResetEmptiesBothTables() = runBlocking {
        val database = open()
        val records = database.historyRecordDao()
        val events = database.historyPumpDao()
        val oldId = records.insert(EquilHistoryRecord(EquilHistoryRecord.EventType.SET_BOLUS, 1_000L, SERIAL))
        events.insert(pumpEvent(eventTimestamp = 1_000L, eventIndex = 10))

        records.deleteAll()
        events.deleteAll()

        assertEquals(emptyList(), records.allSince(0L, 10_000L))
        assertEquals(emptyList(), events.allFromByType(0L, 10_000L, SERIAL))
        assertEquals(oldId + 1, records.insert(EquilHistoryRecord(EquilHistoryRecord.EventType.SET_BOLUS, 2_000L, SERIAL)))
    }

    /** The records outlive the app: a second open of the same file reads what the first one wrote. */
    @Test
    fun theRecordsAreStillThereAfterTheDatabaseIsOpenedAgain() = runBlocking {
        val path = NSTemporaryDirectory() + "equil_history_${NSUUID().UUIDString}.db"
        val first = open(path)
        first.historyRecordDao().insert(EquilHistoryRecord(EquilHistoryRecord.EventType.SET_BOLUS, 1_000L, SERIAL))
        first.close()

        assertEquals(listOf(1_000L), open(path).historyRecordDao().allSince(0L, 10_000L).map { it.timestamp })
    }

    private fun pumpEvent(eventTimestamp: Long, eventIndex: Int, serialNumber: String = SERIAL) = EquilHistoryPump().apply {
        this.timestamp = eventTimestamp
        this.eventTimestamp = eventTimestamp
        this.eventIndex = eventIndex
        this.serialNumber = serialNumber
    }

    private companion object {

        const val SERIAL = "A0B1BD"

        /** The database and the two files SQLite keeps beside it. */
        val SUFFIXES = listOf("", "-wal", "-shm")
    }
}
