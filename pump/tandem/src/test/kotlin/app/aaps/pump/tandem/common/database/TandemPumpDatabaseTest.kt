package app.aaps.pump.tandem.common.database

import android.content.Context
import android.database.Cursor
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import app.aaps.pump.tandem.common.database.cleanup.PumpDbCleanupTest
import app.aaps.pump.tandem.common.database.dao.TandemCleanupDao
import app.aaps.shared.tests.AAPSLoggerTest
import app.aaps.shared.tests.rx.TestAapsSchedulers
import com.google.common.truth.Truth.assertThat
import io.reactivex.rxjava3.core.Completable
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.Mockito.RETURNS_SELF
import org.mockito.Mockito.mockStatic
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.junit.jupiter.MockitoSettings
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.mockito.quality.Strictness

/**
 * Tests for the companion of [TandemPumpDatabase]: the manual migrations and [TandemPumpDatabase.build].
 *
 * There is no real Room database here. `Room.databaseBuilder` is a static mock and the builder
 * gives back a mocked database. The Room generated code is not tested.
 */
@ExtendWith(MockitoExtension::class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TandemPumpDatabaseTest {

    @Mock lateinit var sqliteDatabase: SupportSQLiteDatabase
    @Mock lateinit var context: Context
    @Mock lateinit var database: TandemPumpDatabase
    @Mock lateinit var cleanupDao: TandemCleanupDao
    @Mock lateinit var openHelper: SupportSQLiteOpenHelper
    @Mock lateinit var cursor: Cursor

    private val historyIndex = "CREATE INDEX IF NOT EXISTS idx_history_records_pumpTime ON history_records(pumpTime)"
    private val qeIndex = "CREATE INDEX IF NOT EXISTS idx_qualifying_events_dateTime ON qualifying_events(dateTime)"

    @BeforeEach
    fun setUp() {
        PumpDbCleanupTest.resetRanFlag()
        whenever(context.applicationContext).thenReturn(context)
        whenever(database.cleanupDao()).thenReturn(cleanupDao)
        whenever(database.openHelper).thenReturn(openHelper)
        whenever(openHelper.writableDatabase).thenReturn(sqliteDatabase)
        whenever(sqliteDatabase.query(any<String>())).thenReturn(cursor)
        whenever(cleanupDao.deleteOldHistory(any())).thenReturn(Completable.complete())
        whenever(cleanupDao.deleteOldQualifying(any())).thenReturn(Completable.complete())
    }

    private fun assertCreatesIndexes(migration: Migration, from: Int, to: Int) {
        assertThat(migration.startVersion).isEqualTo(from)
        assertThat(migration.endVersion).isEqualTo(to)

        migration.migrate(sqliteDatabase)

        val order = inOrder(sqliteDatabase)
        order.verify(sqliteDatabase).execSQL(historyIndex)
        order.verify(sqliteDatabase).execSQL(qeIndex)
    }

    @Test
    fun `migration 2 to 3 creates the time indexes of history and qualifying events`() {
        assertCreatesIndexes(TandemPumpDatabase.MIGRATION_2_3, 2, 3)
    }

    @Test
    fun `migration 3 to 4 creates the same indexes again so it can run on any v3 database`() {
        assertCreatesIndexes(TandemPumpDatabase.MIGRATION_3_4, 3, 4)
    }

    @Test
    fun `build makes the database with the manual migrations and runs the cleanup one time`() {
        val builder = mock<RoomDatabase.Builder<TandemPumpDatabase>>(defaultAnswer = RETURNS_SELF)
        whenever(builder.build()).thenReturn(database)

        mockStatic(Room::class.java).use { room ->
            room.`when`<RoomDatabase.Builder<TandemPumpDatabase>> {
                Room.databaseBuilder(any<Context>(), eq(TandemPumpDatabase::class.java), eq("tandem_pump_database.db"))
            }.thenReturn(builder)

            val result = TandemPumpDatabase.build(context, AAPSLoggerTest(), TestAapsSchedulers())

            assertThat(result).isSameInstanceAs(database)
        }

        val migrations = argumentCaptor<Migration>()
        verify(builder).addMigrations(migrations.capture(), migrations.capture())
        assertThat(migrations.allValues).containsExactly(TandemPumpDatabase.MIGRATION_2_3, TandemPumpDatabase.MIGRATION_3_4).inOrder()
        verify(builder).fallbackToDestructiveMigration(true)
        verify(cleanupDao).deleteOldHistory(any())
        verify(cleanupDao).deleteOldQualifying(any())
        verify(sqliteDatabase).query("PRAGMA wal_checkpoint(TRUNCATE)")
    }

    @Test
    fun `build still gives the database when the cleanup fails`() {
        whenever(cleanupDao.deleteOldHistory(any())).thenReturn(Completable.error(IllegalStateException("locked")))
        val builder = mock<RoomDatabase.Builder<TandemPumpDatabase>>(defaultAnswer = RETURNS_SELF)
        whenever(builder.build()).thenReturn(database)

        mockStatic(Room::class.java).use { room ->
            room.`when`<RoomDatabase.Builder<TandemPumpDatabase>> {
                Room.databaseBuilder(any<Context>(), eq(TandemPumpDatabase::class.java), any<String>())
            }.thenReturn(builder)

            assertThat(TandemPumpDatabase.build(context, AAPSLoggerTest(), TestAapsSchedulers())).isSameInstanceAs(database)
        }
    }
}
