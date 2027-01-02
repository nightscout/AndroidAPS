package app.aaps.pump.tandem.common.database.dao

import app.aaps.pump.tandem.common.database.TandemPumpDatabase
import app.aaps.pump.tandem.common.database.data.entity.TandemHistoryRecordEntity
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.mockito.Mockito.CALLS_REAL_METHODS
import org.mockito.kotlin.UseConstructor
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

/**
 * Tests for the Room DAO classes, with no database.
 *
 * Each DAO is made with its real constructor and with real calls for the methods that have a body.
 * The abstract Room queries are stubbed. A method with a body that is added to a DAO later (for
 * example a `@Transaction` method that calls two queries) can be tested here in the same way: stub the
 * queries it calls and check what it does with their results.
 */
class TandemDaoTest {

    private inline fun <reified T : Any> realDao(): T =
        mock(useConstructor = UseConstructor.parameterless(), defaultAnswer = CALLS_REAL_METHODS)

    @Test
    fun `history record dao is made with its constructor and gives what the query gives`(): Unit = runBlocking {
        val record = TandemHistoryRecordEntity(
            sequenceId = 10L, pumpSerial = 1234, typeId = 5, pumpTime = 1000L, payload = byteArrayOf(1, 2),
            createdAt = 1000L, updatedAt = 1000L
        )
        val dao: TandemHistoryRecordDao = realDao()
        doReturn(listOf(record)).whenever(dao).allSinceWithSerialBlocking(1234, 0L)

        assertThat(dao.allSinceWithSerialBlocking(1234, 0L)).containsExactly(record)
        verify(dao).allSinceWithSerialBlocking(1234, 0L)
    }

    @Test
    fun `qualifying events dao is made with its constructor and gives what the query gives`(): Unit = runBlocking {
        val dao: TandemQualifyingEventsDao = realDao()
        doReturn(3L).whenever(dao).getEventsCount()

        assertThat(dao.getEventsCount()).isEqualTo(3L)
    }

    @Test
    fun `site change dao is made with its constructor and gives what the query gives`(): Unit = runBlocking {
        val dao: TandemSiteChangeDao = realDao()
        doReturn(2L).whenever(dao).getSiteChangesCount()

        assertThat(dao.getSiteChangesCount()).isEqualTo(2L)
    }

    @Test
    fun `database is made with its constructor and gives its daos`() {
        val historyDao: TandemHistoryRecordDao = realDao()
        val database: TandemPumpDatabase = realDao()
        doReturn(historyDao).whenever(database).historyRecordDao()

        assertThat(database.historyRecordDao()).isSameInstanceAs(historyDao)
    }
}
