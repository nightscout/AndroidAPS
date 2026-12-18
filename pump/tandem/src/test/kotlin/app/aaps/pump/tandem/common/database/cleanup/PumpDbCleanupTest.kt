package app.aaps.pump.tandem.common.database.cleanup

import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import app.aaps.pump.tandem.common.database.TandemPumpDatabase
import app.aaps.pump.tandem.common.database.dao.TandemCleanupDao
import app.aaps.shared.tests.rx.TestAapsSchedulers
import com.google.common.truth.Truth.assertThat
import io.reactivex.rxjava3.core.Completable
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.junit.jupiter.MockitoSettings
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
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
 */
@ExtendWith(MockitoExtension::class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PumpDbCleanupTest {

    @Mock lateinit var database: TandemPumpDatabase
    @Mock lateinit var cleanupDao: TandemCleanupDao
    @Mock lateinit var openHelper: SupportSQLiteOpenHelper
    @Mock lateinit var sqliteDatabase: SupportSQLiteDatabase
    @Mock lateinit var cursor: Cursor

    private val schedulers = TestAapsSchedulers()

    @BeforeEach
    fun setUp() {
        resetRanFlag()
        whenever(database.cleanupDao()).thenReturn(cleanupDao)
        whenever(database.openHelper).thenReturn(openHelper)
        whenever(openHelper.writableDatabase).thenReturn(sqliteDatabase)
        whenever(sqliteDatabase.query(any<String>())).thenReturn(cursor)
        whenever(cursor.moveToFirst()).thenReturn(true)
        whenever(cleanupDao.deleteOldHistory(any())).thenReturn(Completable.complete())
        whenever(cleanupDao.deleteOldQualifying(any())).thenReturn(Completable.complete())
    }

    @Test
    fun `the first run deletes history older than 44 days and events older than 4 days`() {
        val before = System.currentTimeMillis()
        PumpDbCleanup.runOnce(database, schedulers).blockingAwait()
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
    fun `the first run makes a WAL checkpoint and closes the cursor`() {
        PumpDbCleanup.runOnce(database, schedulers).blockingAwait()

        verify(sqliteDatabase).query("PRAGMA wal_checkpoint(TRUNCATE)")
        verify(cursor).moveToFirst()
        verify(cursor).close()
    }

    @Test
    fun `an empty checkpoint result still closes the cursor`() {
        whenever(cursor.moveToFirst()).thenReturn(false)

        PumpDbCleanup.runOnce(database, schedulers).blockingAwait()

        verify(cursor).close()
    }

    @Test
    fun `the days to keep can be given`() {
        val before = System.currentTimeMillis()
        PumpDbCleanup.runOnce(database, schedulers, historyDays = 10, qualifyingEventsDays = 1).blockingAwait()

        val historyCutoff = argumentCaptor<Long>()
        val qeCutoff = argumentCaptor<Long>()
        verify(cleanupDao).deleteOldHistory(historyCutoff.capture())
        verify(cleanupDao).deleteOldQualifying(qeCutoff.capture())
        assertThat(historyCutoff.firstValue).isAtLeast(before - TimeUnit.DAYS.toMillis(10))
        assertThat(historyCutoff.firstValue).isLessThan(before - TimeUnit.DAYS.toMillis(9))
        assertThat(qeCutoff.firstValue).isAtLeast(before - TimeUnit.DAYS.toMillis(1))
    }

    @Test
    fun `a second run does nothing`() {
        PumpDbCleanup.runOnce(database, schedulers).blockingAwait()
        val otherDatabase: TandemPumpDatabase = mock()

        PumpDbCleanup.runOnce(otherDatabase, schedulers).blockingAwait()

        verifyNoInteractions(otherDatabase)
    }

    @Test
    fun `a failed history delete stops the cleanup before the checkpoint`() {
        whenever(cleanupDao.deleteOldHistory(any())).thenReturn(Completable.error(IllegalStateException("locked")))

        PumpDbCleanup.runOnce(database, schedulers).test().assertError(IllegalStateException::class.java)

        verify(sqliteDatabase, never()).query(any<String>())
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
