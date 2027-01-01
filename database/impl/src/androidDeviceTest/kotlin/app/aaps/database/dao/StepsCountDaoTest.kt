package app.aaps.database.dao

import android.content.Context
import androidx.room3.Room
import androidx.room3.testing.MigrationTestHelper
import androidx.room3.useReaderConnection
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.aaps.database.AppDatabase
import app.aaps.database.di.databaseMigrations
import app.aaps.database.entities.StepsCount
import app.aaps.database.entities.TABLE_STEPS_COUNT
import kotlinx.coroutines.test.runTest
import org.junit.Assert
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StepsCountDaoTest {

    private val context: Context by lazy { ApplicationProvider.getApplicationContext() }
    private fun createDatabase() =
        Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .setDriver(BundledSQLiteDriver())
            .build()

    private fun getDbObjects(connection: SQLiteConnection, type: String): Set<String> =
        connection.prepare("SELECT name FROM sqlite_master WHERE type = '$type'").use { statement ->
            buildSet { while (statement.step()) add(statement.getText(0)) }
        }

    private fun getTableNames(db: SQLiteConnection) = getDbObjects(db, "table")

    private suspend fun insertAndFind(database: AppDatabase) {
        val sc1 = createStepsCount()
        val id = database.stepsCountDao.insert(sc1)
        val sc2 = database.stepsCountDao.findById(id)
        Assert.assertTrue(sc1.contentEqualsTo(sc2!!))
    }

    private fun StepsCount.contentEqualsTo(other: StepsCount): Boolean {
        return this === other || (
            duration == other.duration &&
                timestamp == other.timestamp &&
                steps5min == other.steps5min &&
                steps10min == other.steps10min &&
                steps15min == other.steps15min &&
                steps30min == other.steps30min &&
                steps60min == other.steps60min &&
                steps180min == other.steps180min &&
                isValid == other.isValid)
    }

    @Test
    fun new_insertAndFind() = runTest {
        createDatabase().also { db ->
            insertAndFind(db)
            db.close()
        }
    }

    @Test
    fun migrate_createsTableAndIndices() = runTest {
        val helper = MigrationTestHelper(
            instrumentation = InstrumentationRegistry.getInstrumentation(),
            file = context.getDatabasePath(TEST_DB_NAME),
            driver = BundledSQLiteDriver(),
            databaseClass = AppDatabase::class
        )
        // The helper does not remove an old file.
        context.deleteDatabase(TEST_DB_NAME)
        val startVersion = 24
        // Seed a DB at the old schema version (still missing the stepsCount table)...
        helper.createDatabase(startVersion).use { connection ->
            Assert.assertFalse(getTableNames(connection).contains(TABLE_STEPS_COUNT))
        }
        // ...then reopen through the production driver so the migration chain runs under the bundled driver.
        Room.databaseBuilder(context, AppDatabase::class.java, TEST_DB_NAME)
            .setDriver(BundledSQLiteDriver())
            .addMigrations(*databaseMigrations)
            .build().also { db ->
                val objects = db.useReaderConnection { connection ->
                    connection.usePrepared("SELECT type, name FROM sqlite_master") { statement ->
                        buildList { while (statement.step()) add(statement.getText(0) to statement.getText(1)) }
                    }
                }
                Assert.assertTrue(objects.contains("table" to TABLE_STEPS_COUNT))
                Assert.assertTrue(objects.contains("index" to "index_stepsCount_timestamp"))
                db.close()
            }
    }

    @Test
    fun migrate_insertAndFind() = runTest {
        val helper = MigrationTestHelper(
            instrumentation = InstrumentationRegistry.getInstrumentation(),
            file = context.getDatabasePath(TEST_DB_NAME),
            driver = BundledSQLiteDriver(),
            databaseClass = AppDatabase::class
        )
        // The helper does not remove an old file.
        context.deleteDatabase(TEST_DB_NAME)
        // Create the database for version 24 (that's missing the stepsCount table).
        helper.createDatabase(22).use { connection ->
            Assert.assertFalse(getTableNames(connection).contains(TABLE_STEPS_COUNT))
        }
        // Room.databaseBuilder will use the previously created db file that has version 22.
        Room.databaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java, TEST_DB_NAME)
            .setDriver(BundledSQLiteDriver())
            .addMigrations(*databaseMigrations)
            .build().also { db ->
                insertAndFind(db)
                db.close()
            }
    }

    @Test
    fun getFromTime() = runTest {
        val db = createDatabase()
        try {
            val dao = db.stepsCountDao
            val timestamp = System.currentTimeMillis()
            val sc1 = createStepsCount(timestamp = timestamp, steps5Min = 80)
            val sc2 = createStepsCount(timestamp = timestamp + 1, steps5Min = 150)
            dao.insertNewEntry(sc1)
            dao.insertNewEntry(sc2)

            Assert.assertEquals(listOf(sc1, sc2), dao.getFromTime(timestamp))
            Assert.assertEquals(listOf(sc2), dao.getFromTime(timestamp + 1))
            Assert.assertTrue(dao.getFromTime(timestamp + 2).isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun getFromTimeToTime() = runTest {
        val db = createDatabase()
        try {
            val dao = db.stepsCountDao
            val timestamp = System.currentTimeMillis()
            val hr1 = createStepsCount(timestamp = timestamp, steps5Min = 80)
            val hr2 = createStepsCount(timestamp = timestamp + 1, steps5Min = 150)
            val hr3 = createStepsCount(timestamp = timestamp + 2, steps5Min = 160)
            dao.insertNewEntry(hr1)
            dao.insertNewEntry(hr2)
            dao.insertNewEntry(hr3)

            Assert.assertEquals(listOf(hr1, hr2, hr3), dao.getFromTimeToTime(timestamp, timestamp + 2))
            Assert.assertEquals(listOf(hr1, hr2), dao.getFromTimeToTime(timestamp, timestamp + 1))
            Assert.assertEquals(listOf(hr2), dao.getFromTimeToTime(timestamp + 1, timestamp + 1))
            Assert.assertTrue(dao.getFromTimeToTime(timestamp + 3, timestamp + 10).isEmpty())
        } finally {
            db.close()
        }
    }

    companion object {

        private const val TEST_DB_NAME = "testDatabase"

        fun createStepsCount(timestamp: Long? = null, steps5Min: Int = 80) =
            StepsCount(
                timestamp = timestamp ?: System.currentTimeMillis(),
                duration = 60_0000L,
                steps5min = steps5Min,
                steps10min = steps5Min,
                steps15min = steps5Min,
                steps30min = steps5Min,
                steps60min = steps5Min,
                steps180min = steps5Min,
                device = "T"
            )

    }
}