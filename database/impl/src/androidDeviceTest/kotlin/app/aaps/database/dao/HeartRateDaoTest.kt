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
import app.aaps.database.entities.HeartRate
import app.aaps.database.entities.TABLE_HEART_RATE
import kotlinx.coroutines.test.runTest
import org.junit.Assert
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HeartRateDaoTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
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
        val hr1 = createHeartRate()
        val id = database.heartRateDao.insert(hr1)
        val hr2 = database.heartRateDao.findById(id)
        Assert.assertTrue(hr1.contentEqualsTo(hr2!!))
    }

    private fun HeartRate.contentEqualsTo(other: HeartRate): Boolean {
        return this === other || (
            duration == other.duration &&
                timestamp == other.timestamp &&
                beatsPerMinute == other.beatsPerMinute &&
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
        val startVersion = 22
        // Seed a DB at the old schema version (still missing the heartRate table)...
        helper.createDatabase(startVersion).use { connection ->
            Assert.assertFalse(getTableNames(connection).contains(TABLE_HEART_RATE))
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
                Assert.assertTrue(objects.contains("table" to TABLE_HEART_RATE))
                Assert.assertTrue(objects.contains("index" to "index_heartRate_timestamp"))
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
        // Create the database for version 22 (that's missing the heartRate table).
        helper.createDatabase(22).use { connection ->
            Assert.assertFalse(getTableNames(connection).contains(TABLE_HEART_RATE))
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
        createDatabase().also { db ->
            val dao = db.heartRateDao
            val timestamp = System.currentTimeMillis()
            val hr1 = createHeartRate(timestamp = timestamp, beatsPerMinute = 80.0)
            val hr2 = createHeartRate(timestamp = timestamp + 1, beatsPerMinute = 150.0)
            dao.insertNewEntry(hr1)
            dao.insertNewEntry(hr2)

            Assert.assertEquals(listOf(hr1, hr2), dao.getFromTime(timestamp))
            Assert.assertEquals(listOf(hr2), dao.getFromTime(timestamp + 1))
            Assert.assertTrue(dao.getFromTime(timestamp + 2).isEmpty())
            db.close()
        }
    }

    @Test
    fun getFromTimeToTime() = runTest {
        createDatabase().also { db ->
            val dao = db.heartRateDao
            val timestamp = System.currentTimeMillis()
            val hr1 = createHeartRate(timestamp = timestamp, beatsPerMinute = 80.0)
            val hr2 = createHeartRate(timestamp = timestamp + 1, beatsPerMinute = 150.0)
            val hr3 = createHeartRate(timestamp = timestamp + 2, beatsPerMinute = 160.0)
            dao.insertNewEntry(hr1)
            dao.insertNewEntry(hr2)
            dao.insertNewEntry(hr3)

            Assert.assertEquals(listOf(hr1, hr2, hr3), dao.getFromTimeToTime(timestamp, timestamp + 2))
            Assert.assertEquals(listOf(hr1, hr2), dao.getFromTimeToTime(timestamp, timestamp + 1))
            Assert.assertEquals(listOf(hr2), dao.getFromTimeToTime(timestamp + 1, timestamp + 1))
            Assert.assertTrue(dao.getFromTimeToTime(timestamp + 3, timestamp + 10).isEmpty())
            db.close()
        }
    }

    companion object {

        private const val TEST_DB_NAME = "testDatabase"

        fun createHeartRate(timestamp: Long? = null, beatsPerMinute: Double = 80.0) =
            HeartRate(
                timestamp = timestamp ?: System.currentTimeMillis(),
                duration = 60_0000L,
                beatsPerMinute = beatsPerMinute,
                device = "T",
            )

    }
}