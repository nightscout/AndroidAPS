package app.aaps.pump.tandem.common.database.cleanup

import app.aaps.pump.tandem.common.database.TandemPumpDatabase
import app.aaps.pump.tandem.common.database.dao.TandemCleanupDao
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.junit.jupiter.MockitoSettings
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import org.mockito.quality.Strictness
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Tests for [PumpDbCleanup]: the one time delete of old history and old qualifying events.
 *
 * [PumpDbCleanup] is an object and remembers in a static flag that it ran.
 * The tests set the flag back before each test.
 *
 * The database is a mock. What the cleanup does to a real file is tested in `TandemPumpDatabaseFileTest`.
 */
@ExtendWith(MockitoExtension::class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PumpDbCleanupTest {

    @Mock lateinit var database: TandemPumpDatabase
    @Mock lateinit var cleanupDao: TandemCleanupDao

    @BeforeEach
    fun setUp() {
        resetRanFlag()
        whenever(database.cleanupDao()).thenReturn(cleanupDao)
    }

    @Test
    fun `the first run deletes history older than 44 days and events older than 4 days`(): Unit = runBlocking {
        val before = System.currentTimeMillis()
        PumpDbCleanup.runOnce(database)
        val after = System.currentTimeMillis()

        val historyCutoff = argumentCaptor<Long>()
        val qeCutoff = argumentCaptor<Long>()
        verify(cleanupDao).deleteOldHistory(historyCutoff.capture())
        verify(cleanupDao).deleteOldQualifying(qeCutoff.capture())
        assertThat(historyCutoff.firstValue).isAtLeast(before - TimeUnit.DAYS.toMillis(44))
        assertThat(historyCutoff.firstValue).isAtMost(after - TimeUnit.DAYS.toMillis(44))
        assertThat(qeCutoff.firstValue).isAtLeast(before - TimeUnit.DAYS.toMillis(4))
        assertThat(qeCutoff.firstValue).isAtMost(after - TimeUnit.DAYS.toMillis(4))
    }

    @Test
    fun `the first run makes the WAL file small after the deletes`(): Unit = runBlocking {
        PumpDbCleanup.runOnce(database)

        val order = inOrder(cleanupDao, database)
        order.verify(cleanupDao).deleteOldQualifying(any())
        order.verify(database).truncateWal()
    }

    @Test
    fun `the days to keep can be given`(): Unit = runBlocking {
        val before = System.currentTimeMillis()
        PumpDbCleanup.runOnce(database, historyDays = 10, qualifyingEventsDays = 1)

        val historyCutoff = argumentCaptor<Long>()
        val qeCutoff = argumentCaptor<Long>()
        verify(cleanupDao).deleteOldHistory(historyCutoff.capture())
        verify(cleanupDao).deleteOldQualifying(qeCutoff.capture())
        assertThat(historyCutoff.firstValue).isAtLeast(before - TimeUnit.DAYS.toMillis(10))
        assertThat(historyCutoff.firstValue).isLessThan(before - TimeUnit.DAYS.toMillis(9))
        assertThat(qeCutoff.firstValue).isAtLeast(before - TimeUnit.DAYS.toMillis(1))
    }

    @Test
    fun `a second run does nothing`(): Unit = runBlocking {
        PumpDbCleanup.runOnce(database)
        val otherDatabase: TandemPumpDatabase = mock()

        PumpDbCleanup.runOnce(otherDatabase)

        verifyNoInteractions(otherDatabase)
    }

    @Test
    fun `a failed history delete stops the cleanup`(): Unit = runBlocking {
        whenever(cleanupDao.deleteOldHistory(any())).thenThrow(IllegalStateException("locked"))

        assertThrows<IllegalStateException> { runBlocking { PumpDbCleanup.runOnce(database) } }

        verify(cleanupDao, never()).deleteOldQualifying(any())
        verify(database, never()).truncateWal()
    }

    companion object {

        /** Sets the private "ran" flag of the object back to false. */
        fun resetRanFlag() {
            val field = PumpDbCleanup::class.java.getDeclaredField("ran")
            field.isAccessible = true
            (field.get(null) as AtomicBoolean).set(false)
        }
    }
}
