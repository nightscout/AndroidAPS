package app.aaps.pump.omnipod.omnipod5.history.database

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.sqlite.driver.AndroidSQLiteDriver
import app.aaps.pump.omnipod.common.bledriver.pod.definition.BolusType
import app.aaps.pump.omnipod.common.definition.OmnipodCommandType
import app.aaps.pump.omnipod.common.history.data.InitialResult
import app.aaps.pump.omnipod.common.history.data.ResolvedResult
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The history file on Android, opened as the app opens it. A phone that ran an early build has a file of version 1: it
 * must open and keep its records.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class O5HistoryDatabaseAndroidTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test
    fun aFileOfVersion1IsMigratedAndKeepsItsRecords() = runBlocking {
        val name = "o5-history-version-1.db"
        val file = context.getDatabasePath(name)
        file.parentFile?.mkdirs()
        // The table of version 1: the table of today without resolvedAt.
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `historyrecords` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`createdAt` INTEGER NOT NULL, `date` INTEGER NOT NULL, `commandType` TEXT NOT NULL, " +
                    "`initialResult` TEXT NOT NULL, `totalAmountDelivered` REAL, `resolvedResult` TEXT, " +
                    "`tempBasal_duration` INTEGER, `tempBasal_rate` REAL, `bolus_amount` REAL, `bolus_bolusType` TEXT, " +
                    "`basal_segments` TEXT)"
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_historyrecords_createdAt` ON `historyrecords` (`createdAt`)")
            db.execSQL(
                "INSERT INTO historyrecords (id, createdAt, date, commandType, initialResult, totalAmountDelivered, " +
                    "resolvedResult, bolus_amount, bolus_bolusType) VALUES (7, 1000, 1000, 'SET_BOLUS', 'SENT', 0.5, 'SUCCESS', 0.5, 'BASAL_DRIFT_COMPENSATION')"
            )
            db.version = 1
        }

        val database = openO5HistoryDatabase(context, name, AndroidSQLiteDriver())
        try {
            val dao = database.historyRecordDao()
            val record = dao.allSince(0).single()
            assertThat(record.id).isEqualTo(7L)
            assertThat(record.commandType).isEqualTo(OmnipodCommandType.SET_BOLUS)
            assertThat(record.initialResult).isEqualTo(InitialResult.SENT)
            assertThat(record.resolvedResult).isEqualTo(ResolvedResult.SUCCESS)
            assertThat(record.resolvedAt).isNull()
            assertThat(record.bolusRecord!!.bolusType).isEqualTo(BolusType.BASAL_CORRECTION)

            dao.markResolved(7, ResolvedResult.FAILURE, 2000)
            assertThat(dao.allSince(0).single().resolvedAt).isEqualTo(2000L)
        } finally {
            database.close()
        }
    }
}
