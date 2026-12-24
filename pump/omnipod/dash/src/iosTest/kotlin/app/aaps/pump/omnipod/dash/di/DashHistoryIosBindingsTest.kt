package app.aaps.pump.omnipod.dash.di

import app.aaps.core.interfaces.profile.Profile
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BolusType
import app.aaps.pump.omnipod.common.definition.OmnipodCommandType
import app.aaps.pump.omnipod.common.history.data.BasalValuesRecord
import app.aaps.pump.omnipod.common.history.data.InitialResult
import app.aaps.pump.omnipod.common.history.data.ResolvedResult
import app.aaps.pump.omnipod.common.history.data.TempBasalRecord
import app.aaps.pump.omnipod.dash.history.database.DashBolusRecord
import app.aaps.pump.omnipod.dash.history.database.DashHistoryDatabase
import app.aaps.pump.omnipod.dash.history.database.HistoryRecordEntity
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
 * The Dash history database opened on iOS, with no pod. It proves that Room's processor wrote the constructor for the
 * iOS targets, that the type converters work there, and that the builder works on the simulator.
 */
@OptIn(ExperimentalForeignApi::class)
class DashHistoryIosBindingsTest {

    private val opened = mutableListOf<Pair<DashHistoryDatabase, String>>()

    private fun open(path: String = NSTemporaryDirectory() + "dash_history_${NSUUID().UUIDString}.db"): DashHistoryDatabase =
        openDashHistoryDatabase(path).also { opened += it to path }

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
        val bolusId = dao.save(record(1_000L, OmnipodCommandType.SET_BOLUS, bolus = DashBolusRecord(1.5, BolusType.SMB)))
        val tempBasalId = dao.save(record(2_000L, OmnipodCommandType.SET_TEMPORARY_BASAL, tempBasal = TempBasalRecord(30, 0.8)))
        val profileId = dao.save(record(3_000L, OmnipodCommandType.SET_BASAL_PROFILE, basal = BasalValuesRecord(SEGMENTS)))

        assertEquals(DashBolusRecord(1.5, BolusType.SMB), dao.byId(bolusId)?.bolusRecord)
        assertEquals(TempBasalRecord(30, 0.8), dao.byId(tempBasalId)?.tempBasalRecord)
        assertEquals(SEGMENTS, dao.byId(profileId)?.basalProfileRecord?.segments)
        assertEquals(listOf(profileId, tempBasalId), dao.allSince(2_000L).map { it.id })

        dao.deleteAll()
        assertEquals(emptyList(), dao.all())
    }

    /** What the plugin writes after the pod answered: the result, when it came, and what the pod gave. */
    @Test
    fun theResultOfACommandIsStored() = runBlocking {
        val dao = open().historyRecordDao()
        val id = dao.save(record(1_000L, OmnipodCommandType.SET_BOLUS, bolus = DashBolusRecord(2.0, BolusType.DEFAULT)))

        dao.setInitialResult(id, InitialResult.SENT)
        dao.markResolved(id, ResolvedResult.SUCCESS, 5_000L)
        dao.setTotalAmountDelivered(id, 1.95)

        val stored = dao.byId(id)
        assertEquals(InitialResult.SENT, stored?.initialResult)
        assertEquals(ResolvedResult.SUCCESS, stored?.resolvedResult)
        assertEquals(5_000L, stored?.resolvedAt)
        assertEquals(1.95, stored?.totalAmountDelivered)
        assertNull(dao.byId(id + 1))
    }

    /** The records outlive the app: a second open of the same file reads what the first one wrote. */
    @Test
    fun theRecordsAreStillThereAfterTheDatabaseIsOpenedAgain() = runBlocking {
        val path = NSTemporaryDirectory() + "dash_history_${NSUUID().UUIDString}.db"
        val first = open(path)
        first.historyRecordDao().save(record(1_000L, OmnipodCommandType.SET_BOLUS, bolus = DashBolusRecord(1.5, BolusType.SMB)))
        first.close()

        assertEquals(listOf(1.5), open(path).historyRecordDao().all().map { it.bolusRecord?.amout })
    }

    private fun record(
        createdAt: Long,
        type: OmnipodCommandType,
        bolus: DashBolusRecord? = null,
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
