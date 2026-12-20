package app.aaps.pump.omnipod.omnipod5.di

import app.aaps.core.interfaces.profile.Profile
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BolusType
import app.aaps.pump.omnipod.common.definition.OmnipodCommandType
import app.aaps.pump.omnipod.common.history.data.BasalValuesRecord
import app.aaps.pump.omnipod.common.history.data.BolusRecord
import app.aaps.pump.omnipod.common.history.data.InitialResult
import app.aaps.pump.omnipod.common.history.data.ResolvedResult
import app.aaps.pump.omnipod.common.history.data.TempBasalRecord
import app.aaps.pump.omnipod.omnipod5.history.database.HistoryRecordEntity
import app.aaps.pump.omnipod.omnipod5.history.database.O5HistoryDatabase
import app.aaps.pump.omnipod.omnipod5.history.database.openO5HistoryDatabase
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.runBlocking
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The Omnipod 5 history database opened on iOS, with no pod. It proves that Room's processor wrote the constructor for
 * the iOS targets, that the type converters work there, and that the builder works on the simulator. The Dash
 * counterpart is `DashHistoryIosBindingsTest`.
 */
@OptIn(ExperimentalForeignApi::class)
class O5HistoryIosBindingsTest {

    private val opened = mutableListOf<Pair<O5HistoryDatabase, String>>()

    private fun open(path: String = NSTemporaryDirectory() + "o5_history_${NSUUID().UUIDString}.db"): O5HistoryDatabase =
        openO5HistoryDatabase(path).also { opened += it to path }

    @AfterTest
    fun closeAndDelete() {
        opened.forEach { (database, path) ->
            database.close()
            SUFFIXES.forEach { NSFileManager.defaultManager.removeItemAtPath(path + it, null) }
        }
    }

    @Test
    fun eachKindOfRecordIsWrittenAndReadBackThenDeleted() = runBlocking {
        val dao = open().historyRecordDao()
        dao.save(record(1_000L, OmnipodCommandType.SET_BOLUS, bolus = BolusRecord(1.5, BolusType.SMB)))
        dao.save(record(2_000L, OmnipodCommandType.SET_TEMPORARY_BASAL, tempBasal = TempBasalRecord(30, 0.8)))
        dao.save(record(3_000L, OmnipodCommandType.SET_BASAL_PROFILE, basal = BasalValuesRecord(SEGMENTS)))

        // Newest first, which is the order the history screen shows.
        val all = dao.allSince(0L)
        assertEquals(listOf(3_000L, 2_000L, 1_000L), all.map { it.createdAt })
        assertEquals(BolusRecord(1.5, BolusType.SMB), all.last().bolusRecord)
        assertEquals(TempBasalRecord(30, 0.8), all[1].tempBasalRecord)
        assertEquals(SEGMENTS, all.first().basalProfileRecord?.segments)

        // Only the records from 2_000 on, so the index on createdAt is read the way the screen reads it.
        assertEquals(listOf(3_000L, 2_000L), dao.allSince(2_000L).map { it.createdAt })

        dao.deleteAll()
        assertEquals(emptyList(), dao.allSince(0L))
    }

    /** What the plugin writes after the pod answered: the result, when it came, and how much it gave. */
    @Test
    fun theResultOfACommandIsStored() = runBlocking {
        val dao = open().historyRecordDao()
        val id = dao.save(record(1_000L, OmnipodCommandType.SET_BOLUS, bolus = BolusRecord(2.0, BolusType.DEFAULT)))

        dao.setInitialResult(id, InitialResult.SENT)
        dao.markResolved(id, ResolvedResult.SUCCESS, 5_000L)
        dao.setTotalAmountDelivered(id, 1.95)

        val stored = dao.allSince(0L).single()
        assertEquals(InitialResult.SENT, stored.initialResult)
        assertEquals(ResolvedResult.SUCCESS, stored.resolvedResult)
        assertEquals(5_000L, stored.resolvedAt)
        assertEquals(1.95, stored.totalAmountDelivered)
    }

    /** The records outlive the app: a second open of the same file reads what the first one wrote. */
    @Test
    fun theRecordsAreStillThereAfterTheDatabaseIsOpenedAgain() = runBlocking {
        val path = NSTemporaryDirectory() + "o5_history_${NSUUID().UUIDString}.db"
        val first = open(path)
        first.historyRecordDao().save(record(1_000L, OmnipodCommandType.SET_BOLUS, bolus = BolusRecord(1.5, BolusType.SMB)))
        first.close()

        assertEquals(listOf(1.5), open(path).historyRecordDao().allSince(0L).map { it.bolusRecord?.amount })
    }

    private fun record(
        createdAt: Long,
        type: OmnipodCommandType,
        bolus: BolusRecord? = null,
        tempBasal: TempBasalRecord? = null,
        basal: BasalValuesRecord? = null
    ) = HistoryRecordEntity(
        createdAt = createdAt,
        date = createdAt,
        commandType = type,
        initialResult = InitialResult.NOT_SENT,
        tempBasalRecord = tempBasal,
        bolusRecord = bolus,
        basalProfileRecord = basal,
        totalAmountDelivered = null,
        resolvedResult = null,
        resolvedAt = null
    )

    private companion object {

        val SEGMENTS = listOf(Profile.ProfileValue(0, 0.5), Profile.ProfileValue(21_600, 1.25))

        /** The database and the two files SQLite keeps beside it. */
        val SUFFIXES = listOf("", "-wal", "-shm")
    }
}
