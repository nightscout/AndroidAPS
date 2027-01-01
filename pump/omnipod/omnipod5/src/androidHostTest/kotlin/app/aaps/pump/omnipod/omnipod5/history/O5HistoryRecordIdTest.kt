package app.aaps.pump.omnipod.omnipod5.history

import android.content.Context
import androidx.sqlite.driver.AndroidSQLiteDriver
import app.aaps.pump.omnipod.common.definition.OmnipodCommandType
import app.aaps.pump.omnipod.common.history.data.InitialResult
import app.aaps.pump.omnipod.omnipod5.history.database.HistoryRecordEntity
import app.aaps.pump.omnipod.omnipod5.history.database.O5HistoryDatabase
import app.aaps.pump.omnipod.omnipod5.history.database.openO5HistoryDatabase
import app.aaps.pump.omnipod.omnipod5.util.nowMillis
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The ids of the history records, with the real database. They are the pump ids of the AAPS records, so an id must not
 * come back after a new install or on a new phone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class O5HistoryRecordIdTest {

    private lateinit var database: O5HistoryDatabase
    private lateinit var history: O5History

    @Before
    fun setUp() {
        val context: Context = RuntimeEnvironment.getApplication()
        database = openO5HistoryDatabase(context, "o5-history-record-ids.db", AndroidSQLiteDriver())
        history = O5History(database.historyRecordDao(), HistoryMapper())
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun theFirstIdOfANewFileIsTheCurrentTime() = runBlocking<Unit> {
        val before = nowMillis()
        val first = history.createRecord(OmnipodCommandType.CANCEL_TEMPORARY_BASAL)
        val after = nowMillis()

        assertThat(first).isAtLeast(before)
        assertThat(first).isAtMost(after)
        assertThat(history.createRecord(OmnipodCommandType.CANCEL_TEMPORARY_BASAL)).isEqualTo(first + 1)
        assertThat(history.createRecord(OmnipodCommandType.CANCEL_TEMPORARY_BASAL)).isEqualTo(first + 2)
    }

    @Test
    fun aFileWithIdsFrom1GoesOnFromTheCurrentTimeAndKeepsItsRecords() = runBlocking<Unit> {
        val dao = database.historyRecordDao()
        dao.save(oldRecord(id = 573))
        dao.save(oldRecord(id = 574))
        val before = nowMillis()

        val next = history.createRecord(OmnipodCommandType.CANCEL_TEMPORARY_BASAL)

        assertThat(next).isAtLeast(before)
        assertThat(history.createRecord(OmnipodCommandType.CANCEL_TEMPORARY_BASAL)).isEqualTo(next + 1)
        assertThat(dao.allSince(0).map { it.id }).containsExactly(573L, 574L, next, next + 1)
    }

    @Test
    fun theIdsDoNotStartAt1AfterTheHistoryIsCleared() = runBlocking<Unit> {
        val first = history.createRecord(OmnipodCommandType.CANCEL_TEMPORARY_BASAL)
        database.historyRecordDao().deleteAll()

        assertThat(history.createRecord(OmnipodCommandType.CANCEL_TEMPORARY_BASAL)).isAtLeast(first)
    }

    private fun oldRecord(id: Long) = HistoryRecordEntity(
        id = id,
        createdAt = 1_000L + id,
        date = 1_000L + id,
        commandType = OmnipodCommandType.CANCEL_TEMPORARY_BASAL,
        initialResult = InitialResult.SENT,
        tempBasalRecord = null,
        bolusRecord = null,
        basalProfileRecord = null,
        totalAmountDelivered = null,
        resolvedResult = null,
        resolvedAt = null
    )
}
