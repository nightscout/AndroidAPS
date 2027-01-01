package app.aaps.pump.tandem.common.database

import android.content.Context
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteStatement
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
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
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import org.mockito.quality.Strictness

/**
 * Tests for the companion of [TandemPumpDatabase]: the manual migrations and [TandemPumpDatabase.build].
 *
 * There is no real Room database here. `Room.databaseBuilder` is a static mock and the builder
 * gives back a mocked database. `TandemPumpDatabaseFileTest` opens real files.
 */
@ExtendWith(MockitoExtension::class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TandemPumpDatabaseTest {

    @Mock lateinit var connection: SQLiteConnection
    @Mock lateinit var statement: SQLiteStatement
    @Mock lateinit var driver: SQLiteDriver
    @Mock lateinit var context: Context
    @Mock lateinit var database: TandemPumpDatabase

    private val historyIndex = "CREATE INDEX IF NOT EXISTS idx_history_records_pumpTime ON history_records(pumpTime)"
    private val qeIndex = "CREATE INDEX IF NOT EXISTS idx_qualifying_events_dateTime ON qualifying_events(dateTime)"

    @BeforeEach
    fun setUp() {
        whenever(context.applicationContext).thenReturn(context)
        whenever(connection.prepare(any())).thenReturn(statement)
    }

    private fun assertCreatesIndexes(migration: Migration, from: Int, to: Int) {
        assertThat(migration.startVersion).isEqualTo(from)
        assertThat(migration.endVersion).isEqualTo(to)

        runBlocking { migration.migrate(connection) }

        val order = inOrder(connection)
        order.verify(connection).prepare(historyIndex)
        order.verify(connection).prepare(qeIndex)
        verify(statement, times(2)).step()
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
    fun `build makes the database with the manual migrations and does not use it`(): Unit = runBlocking {
        val builder = mock<RoomDatabase.Builder<TandemPumpDatabase>>(defaultAnswer = RETURNS_SELF)
        whenever(builder.build()).thenReturn(database)

        mockStatic(Room::class.java).use { room ->
            room.`when`<RoomDatabase.Builder<TandemPumpDatabase>> {
                Room.databaseBuilder(any<Context>(), eq(TandemPumpDatabase::class.java), eq("tandem_pump_database.db"))
            }.thenReturn(builder)

            val result = TandemPumpDatabase.build(context, driver)

            assertThat(result).isSameInstanceAs(database)
        }

        val migrations = argumentCaptor<Migration>()
        verify(builder).addMigrations(migrations.capture(), migrations.capture())
        assertThat(migrations.allValues).containsExactly(TandemPumpDatabase.MIGRATION_2_3, TandemPumpDatabase.MIGRATION_3_4).inOrder()
        verify(builder).setDriver(driver)
        verify(builder).fallbackToDestructiveMigration(true)
        // The app makes this object for every user, also with another pump. Only the driver may open the file.
        verifyNoInteractions(database)
    }
}
