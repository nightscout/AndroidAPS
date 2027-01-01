package app.aaps.pump.tandem.common.database

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.sqlite.driver.AndroidSQLiteDriver
import app.aaps.pump.tandem.common.database.cleanup.PumpDbCleanup
import app.aaps.pump.tandem.common.database.cleanup.PumpDbCleanupTest
import app.aaps.pump.tandem.common.database.data.entity.TandemHistoryRecordEntity
import app.aaps.pump.tandem.common.database.data.entity.TandemQualifyingEventEntity
import app.aaps.pump.tandem.common.database.data.entity.TandemSiteChangeEntity
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * The history file of the driver, opened as the app opens it. A file that an earlier build wrote must open and keep its
 * records: when a migration fails, Room makes the file empty ([TandemPumpDatabase.build]) and nobody sees an error.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TandemPumpDatabaseFileTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val file: File get() = context.getDatabasePath("tandem_pump_database.db")
    private val now = System.currentTimeMillis()

    private var database: TandemPumpDatabase? = null

    @Before
    fun setUp() {
        PumpDbCleanupTest.resetRanFlag()
        file.parentFile?.mkdirs()
    }

    @After
    fun tearDown() {
        database?.close()
    }

    /** Opens the file as the driver does at its start: the first thing it does is the cleanup of old records. */
    private suspend fun open(): TandemPumpDatabase =
        TandemPumpDatabase.build(context, AndroidSQLiteDriver())
            .also {
                database = it
                PumpDbCleanup.runOnce(it)
            }

    private fun writeOldFile(version: Int, identityHash: String, withIndexes: Boolean) {
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `history_records` (`sequenceId` INTEGER NOT NULL, `pumpSerial` INTEGER NOT NULL, " +
                    "`typeId` INTEGER NOT NULL, `pumpTime` INTEGER NOT NULL, `payload` BLOB NOT NULL, `entitySubId` INTEGER, " +
                    "`entitySubIdName` TEXT, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`sequenceId`, `pumpSerial`))"
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `qualifying_events` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`pumpSerial` INTEGER NOT NULL, `dateTime` INTEGER NOT NULL, `name` TEXT NOT NULL, `description` TEXT)"
            )
            if (withIndexes) {
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_history_records_pumpTime` ON `history_records` (`pumpTime`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `idx_qualifying_events_dateTime` ON `qualifying_events` (`dateTime`)")
            }
            db.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
            db.execSQL("INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, '$identityHash')")
            db.execSQL("INSERT INTO history_records VALUES (100, $SERIAL, 2, $now, x'0102', 9, 'tempRateId', $now, $now)")
            db.execSQL("INSERT INTO qualifying_events VALUES (3, $SERIAL, $now, 'BATTERY', 'low')")
            db.version = version
        }
    }

    private suspend fun checkOldRecords(db: TandemPumpDatabase) {
        val record = db.historyRecordDao().allSinceWithSerialBlocking(SERIAL, 0).single()
        assertThat(record.sequenceId).isEqualTo(100L)
        assertThat(record.typeId).isEqualTo(2)
        assertThat(record.pumpTime).isEqualTo(now)
        assertThat(record.payload).isEqualTo(byteArrayOf(1, 2))
        assertThat(record.entitySubId).isEqualTo(9)
        assertThat(db.qualifyingEventsDao().allSinceWithSerialBlocking(SERIAL, 0))
            .containsExactly(TandemQualifyingEventEntity(id = 3, pumpSerial = SERIAL, dateTime = now, name = "BATTERY", description = "low"))
        // the table that came with version 5
        db.siteChangeDao().save(TandemSiteChangeEntity(pumpSerial = SERIAL.toLong(), dateTime = now))
        assertThat(db.siteChangeDao().getSiteChangesCount()).isEqualTo(1L)
    }

    @Test
    fun aFileOfVersion1KeepsItsRecords(): Unit = runBlocking {
        writeOldFile(version = 1, identityHash = "92dea59c093c006b0b8ed77c209d171e", withIndexes = false)
        checkOldRecords(open())
    }

    @Test
    fun aFileOfVersion4KeepsItsRecords(): Unit = runBlocking {
        writeOldFile(version = 4, identityHash = "e76344418b3542caae8ae449a48b8626", withIndexes = true)
        checkOldRecords(open())
    }

    /** The file of the build before Room 3: the tables and the hash of `schemas/.../5.json`. */
    @Test
    fun aFileOfVersion5FromTheOldRoomKeepsItsRecords(): Unit = runBlocking {
        writeOldFile(version = 5, identityHash = "0bdcbcc1b129f62b1f5b1e288184ede8", withIndexes = true)
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `site_change` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `pumpSerial` INTEGER NOT NULL, " +
                    "`dateTime` INTEGER NOT NULL, `siteLocation` TEXT, `siteArrow` TEXT, `storedInEvent` INTEGER NOT NULL)"
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `idx_site_change_dateTime` ON `site_change` (`dateTime`)")
        }
        checkOldRecords(open())
    }

    @Test
    fun theStartDeletesOldRecordsAndMakesTheWalFileEmpty(): Unit = runBlocking {
        val db = open()
        val old = now - TimeUnit.DAYS.toMillis(45)
        db.historyRecordDao().saveAll(listOf(record(1, old), record(2, now)))
        db.qualifyingEventsDao().saveAll(listOf(event("OLD", now - TimeUnit.DAYS.toMillis(5)), event("NEW", now)))

        PumpDbCleanupTest.resetRanFlag()
        PumpDbCleanup.runOnce(db)

        assertThat(db.historyRecordDao().allSinceWithSerialBlocking(SERIAL, 0).map { it.sequenceId }).containsExactly(2L)
        assertThat(db.qualifyingEventsDao().allSinceWithSerialBlocking(SERIAL, 0).map { it.name }).containsExactly("NEW")
        assertThat(File(file.path + "-wal").length()).isEqualTo(0L)
    }

    @Test
    fun theHistoryQueriesGiveTheRecordsOfThisPumpInTheirOrder(): Unit = runBlocking {
        val dao = open().historyRecordDao()
        dao.saveAll(listOf(record(1, now - 3000, type = 11), record(2, now - 2000, type = 2, subId = 9), record(3, now - 1000, type = 12)))
        dao.save(record(4, now, type = 2, subId = 9))
        dao.save(record(50, now, serial = OTHER_SERIAL))

        assertThat(dao.allSinceWithSerialBlocking(SERIAL, now - 2000).map { it.sequenceId }).containsExactly(4L, 3L, 2L).inOrder()
        assertThat(dao.getLatestSequenceIdsBlocking(SERIAL, 2)).containsExactly(4L, 3L).inOrder()
        assertThat(dao.getMaxSequenceIdBlocking(SERIAL)).isEqualTo(4L)
        assertThat(dao.getMaxSequenceIdBlocking(1)).isNull()
        assertThat(dao.findHistoryRecordsBySubIdBlocking(SERIAL, 9, listOf(2)).map { it.sequenceId }).containsExactly(2L, 4L).inOrder()
        assertThat(dao.findPreviousHistoryRecordBlocking(SERIAL, 3, listOf(11, 12))?.sequenceId).isEqualTo(1L)
        assertThat(dao.findPreviousHistoryRecordBlocking(SERIAL, 1, listOf(11, 12))).isNull()

        // the same record again replaces the first one
        dao.save(record(4, now, type = 3))
        assertThat(dao.getHistoryCount()).isEqualTo(5L)
        dao.delete(record(4, now))
        assertThat(dao.getMaxSequenceIdBlocking(SERIAL)).isEqualTo(3L)
    }

    @Test
    fun aStoredSiteChangeIsNotGivenAgain(): Unit = runBlocking {
        val dao = open().siteChangeDao()
        dao.save(TandemSiteChangeEntity(pumpSerial = SERIAL.toLong(), dateTime = now))
        dao.save(TandemSiteChangeEntity(pumpSerial = SERIAL.toLong(), dateTime = now - 1000))

        val open = dao.allNotStoredWithSerialBlocking(SERIAL.toLong())
        assertThat(open.map { it.dateTime }).containsExactly(now - 1000, now).inOrder()

        dao.updateSiteChangeWithStoredInEventTrue(open.first().id)
        assertThat(dao.allNotStoredWithSerialBlocking(SERIAL.toLong()).map { it.dateTime }).containsExactly(now)
    }

    @Test
    fun theLastEventsAreReadNewestFirst(): Unit = runBlocking {
        val dao = open().qualifyingEventsDao()
        dao.saveAll((1..31).map { event("E$it", now) })
        dao.save(event("LAST", now))

        val last = dao.getLast30ItemsWithSerialBlocking(SERIAL)
        assertThat(last).hasSize(30)
        assertThat(last.first().name).isEqualTo("LAST")
        assertThat(dao.getEventsCount()).isEqualTo(32L)
    }

    private fun record(sequenceId: Long, time: Long, type: Int = 5, subId: Int? = null, serial: Int = SERIAL) =
        TandemHistoryRecordEntity(
            sequenceId = sequenceId, pumpSerial = serial, typeId = type, pumpTime = time, payload = byteArrayOf(1),
            entitySubId = subId, createdAt = now, updatedAt = now
        )

    private fun event(name: String, time: Long) = TandemQualifyingEventEntity(pumpSerial = SERIAL, dateTime = time, name = name)

    private companion object {

        const val SERIAL = 1234567
        const val OTHER_SERIAL = 7654321
    }
}
