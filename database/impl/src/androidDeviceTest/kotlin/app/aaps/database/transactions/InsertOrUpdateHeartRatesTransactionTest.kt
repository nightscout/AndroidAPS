package app.aaps.database.transactions

import android.content.Context
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.aaps.database.AppDatabase
import app.aaps.database.AppRepository
import app.aaps.database.dao.HeartRateDaoTest
import app.aaps.database.entities.HeartRate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InsertOrUpdateHeartRatesTransactionTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var db: AppDatabase
    private lateinit var repo: AppRepository

    @Before
    fun setupUp() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .setDriver(BundledSQLiteDriver())
            .build()
        repo = AppRepository { db }
    }

    @After
    fun shutdown() {
        db.close()
    }

    @Test
    fun createNewEntry() = runBlocking {
        val hr1 = HeartRateDaoTest.createHeartRate()
        val result = repo.runTransactionForResultSuspend(InsertOrUpdateHeartRatesTransaction(listOf(hr1)))
        assertEquals(listOf(hr1), result.inserted)
        assertTrue(result.updated.isEmpty())
    }

    @Test
    fun updateEntry() = runBlocking {
        val hr1 = HeartRateDaoTest.createHeartRate()
        val id = db.heartRateDao.insertNewEntry(hr1)
        assertNotEquals(0, id)
        val hr2 = hr1.copy(id = id, beatsPerMinute = 181.0)
        val result = repo.runTransactionForResultSuspend(InsertOrUpdateHeartRatesTransaction(listOf(hr2)))
        assertEquals(listOf(hr2), result.updated)
        assertTrue(result.inserted.isEmpty())

        val hr3 = db.heartRateDao.findById(id)!!
        assertTrue(hr2.contentEqualsTo(hr3))
    }

    @Test
    fun createMultipleEntries() = runBlocking {
        val baseTs = System.currentTimeMillis()
        val hr1 = HeartRateDaoTest.createHeartRate(timestamp = baseTs, beatsPerMinute = 70.0)
        val hr2 = HeartRateDaoTest.createHeartRate(timestamp = baseTs + 60_000L, beatsPerMinute = 80.0)
        val result = repo.runTransactionForResultSuspend(InsertOrUpdateHeartRatesTransaction(listOf(hr1, hr2)))
        assertEquals(listOf(hr1, hr2), result.inserted)
        assertTrue(result.updated.isEmpty())
    }

    private fun HeartRate.contentEqualsTo(other: HeartRate): Boolean {
        return this === other || (
            duration == other.duration &&
                timestamp == other.timestamp &&
                beatsPerMinute == other.beatsPerMinute &&
                isValid == other.isValid)
    }
}
